package com.yourfinanceapp.app.accounts.domain

import com.yourfinanceapp.app.core.db.CreditLimitChangeEntity
import com.yourfinanceapp.rules.notification.AlertKind
import com.yourfinanceapp.rules.notification.BalanceAlerts
import com.yourfinanceapp.rules.statistics.CreditLimits
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.SyncState
import java.time.Instant
import com.yourfinanceapp.rules.account.DayMovement
import com.yourfinanceapp.rules.account.BalanceChart
import com.yourfinanceapp.rules.account.AccountChart
import com.yourfinanceapp.app.core.dryRun
import com.yourfinanceapp.app.core.safely
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.planned.domain.InstallmentSchedules
import com.yourfinanceapp.app.core.time.RecordedTime
import java.time.LocalDate
import java.time.ZoneId
import androidx.room.withTransaction
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.CardEntity
import com.yourfinanceapp.app.core.db.removeOf
import com.yourfinanceapp.app.core.sync.OnlineCommands
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.sync.inOnlineWrite
import com.yourfinanceapp.app.core.sync.throughJoint
import com.yourfinanceapp.rules.account.JointAccounts
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.card.CardKind
import com.yourfinanceapp.rules.account.AccountDefinition
import com.yourfinanceapp.rules.account.Accounts
import com.yourfinanceapp.rules.account.Billed
import com.yourfinanceapp.rules.account.CardCharging
import com.yourfinanceapp.rules.account.CardCycle
import com.yourfinanceapp.rules.account.CardBook
import com.yourfinanceapp.rules.account.CardStatement
import com.yourfinanceapp.rules.account.CardTerms
import com.yourfinanceapp.rules.account.PlanInCourse
import com.yourfinanceapp.rules.account.Pockets
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.text.TextKey
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.math.BigDecimal
import java.util.UUID

/** An account as the user filled it. */
data class AccountInput(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String,
    val type: AccountType,
    val currency: String,
    val color: String,
    val initialBalanceMinor: Long = 0,
    val excludedFromStatistics: Boolean = false,
    val minAlertEnabled: Boolean = false,
    val minAlertThresholdMinor: Long? = null,
    val maxAlertEnabled: Boolean = false,
    val maxAlertThresholdMinor: Long? = null,
    val creditLimitMinor: Long? = null,
    val interestRate: BigDecimal? = null,
    val rateType: RateType? = null,
    val termMonths: Int? = null,
    /** DEC-173: a credit card's cash advance rate. */
    val cashAdvanceRate: BigDecimal? = null,
    /** BR-ACC-034: the days a credit card is cut and paid on. */
    val cutoffDay: Int? = null,
    val paymentDay: Int? = null,
)

/**
 * Account changes (FR-ACC-001, FR-ACC-009, FR-ACC-010). Each one is checked with the shared rules and
 * written together with its command in one local transaction; the server checks it again on upload.
 */
class AccountUseCases(
    private val db: AppDatabase,
    private val outbox: Outbox,
    private val clock: ServerClock,
    names: DefaultCategoryNames = DefaultCategoryNames { null },
    /** DEC-220: closes a joint account on the server first; without it, it is refused. */
    private val online: OnlineCommands? = null,
) {
    private val schedules = InstallmentSchedules(db, names)

    /** DEC-220: another member may move money meanwhile, so closing a joint account never waits in the queue. */
    private suspend fun onlineOnly(id: String): RuleResult<String>? =
        if (!inOnlineWrite() && db.sharing().isJoint(id)) RuleResult.rejected(JointAccounts.ONLINE_RULE, "online_only") else null

    private fun RecordedTime.date(): LocalDate = instant.atZone(ZoneId.of(zone)).toLocalDate()

    suspend fun create(input: AccountInput): RuleResult<String> = safely("accounts.create") {
        val definition = when (val checked = Accounts.check(input.definition())) {
            is RuleResult.Rejected -> return checked
            is RuleResult.Ok -> checked.value
        }
        val time = clock.now()
        return db.withTransaction {
            if (db.ledger().accountsNamed(TextKey.of(definition.name), input.id) > 0) return@withTransaction duplicateName()
            val account = entity(input, definition, balanceMinor = definition.initialBalanceMinor, lastSequence = 0, version = 0)
                .copy(createdAt = time.instant.toEpochMilli()).savedAfter(null, time.date())
            db.ledger().insertAccount(account)
            if (input.type == AccountType.CREDIT_CARD) db.cards().upsert(CardEntity(input.id, CardKind.CREDIT.code))
            // FR-ACC-015: a loan or mortgage created with a debt has its plan from the start.
            schedules.replaceForAccount(account, time.date())
            recordLimit(input.id, definition.creditLimitMinor, time)
            outbox.enqueue("CreateAccount", input.id, payload(input, definition), time)
            RuleResult.ok(input.id)
        }
    }

    /** FR-ACC-009; [pendingToo], whether the new rate of a credit card is also for what it already has in installments (FR-ACC-041). */
    suspend fun update(input: AccountInput, pendingToo: Boolean = false): RuleResult<String> = safely("accounts.update") {
        val time = clock.now()
        return db.withTransaction {
            val current = db.ledger().account(input.id) ?: return@withTransaction RuleResult.rejected("BR-XCT-008", "the account no longer exists")
            // AC-ACC-021-01: only the owner edits a joint account.
            if (current.ownerId != null) return@withTransaction RuleResult.rejected("BR-SHR-001", "not_owner")
            // BR-ACC-008: any transaction, even a deleted one, locks currency, type and initial balance.
            val locked = db.ledger().entryCount(input.id) > 0
            val lockedFieldChanged = input.type.code != current.type || input.currency != current.currency ||
                input.initialBalanceMinor != current.initialBalanceMinor
            if (locked && lockedFieldChanged) return@withTransaction RuleResult.rejected("BR-ACC-008", "currency, type and initial balance are locked")
            // DEC-195: while disabled only the name and the description change.
            val onlyText = input.type.code == current.type && input.currency == current.currency && input.color.equals(current.color, ignoreCase = true) &&
                input.initialBalanceMinor == current.initialBalanceMinor && input.excludedFromStatistics == current.excludedFromStatistics &&
                input.minAlertEnabled == (current.minAlertEnabled && BalanceAlerts.offered(AlertKind.MINIMUM, input.type)) &&
                input.maxAlertEnabled == (current.maxAlertEnabled && BalanceAlerts.offered(AlertKind.MAXIMUM, input.type)) && input.creditLimitMinor == current.creditLimitMinor
            if (current.disabled && !onlyText) {
                return@withTransaction RuleResult.rejected("BR-ACC-026", "disabled")
            }
            // BR-ACC-027, BR-ACC-030: a card needs an account that has cards, and its fee the currency it was set in.
            if (input.type.code != current.type && !input.type.acceptsDebitCard && db.cards().of(input.id).isNotEmpty()) return@withTransaction RuleResult.rejected("BR-ACC-027", "linked")
            if (input.currency != current.currency && db.cards().feesOf(input.id) > 0) return@withTransaction RuleResult.rejected("BR-ACC-030", "currency")
            // DEC-177: a linked goal locks the type and the initial balance too.
            if (db.ledger().goalLinks(input.id) > 0 && (input.type.code != current.type || input.initialBalanceMinor != current.initialBalanceMinor)) {
                return@withTransaction RuleResult.rejected("BR-ACC-008", "type and initial balance are locked while a goal is linked")
            }
            // BR-ACC-032: the pockets keep needing the type, the currency and the money of the account.
            val pockets = db.pockets().of(input.id)
            Pockets.checkAccountChange(pockets.size, pockets.sumOf { it.amountMinor }, input.type, input.currency == current.currency, if (locked) current.balanceMinor else input.initialBalanceMinor)
                .let { if (it is RuleResult.Rejected) return@withTransaction it }
            // A locked initial balance is history: only the current balance is held against a new credit limit.
            val toCheck = if (locked) input.definition().copy(initialBalanceMinor = 0) else input.definition()
            val definition = when (val checked = Accounts.check(toCheck)) {
                is RuleResult.Rejected -> return@withTransaction checked
                is RuleResult.Ok -> checked.value.copy(initialBalanceMinor = input.initialBalanceMinor)
            }
            val balance = if (locked) current.balanceMinor else definition.initialBalanceMinor
            definition.creditLimitMinor?.let { limit ->
                Accounts.checkCreditLimitChange(limit, balance).let { if (it is RuleResult.Rejected) return@withTransaction it }
            }
            if (db.ledger().accountsNamed(TextKey.of(definition.name), input.id) > 0) return@withTransaction duplicateName()
            val account = entity(input, definition, balance, current.lastSequence, current.version).copy(createdAt = current.createdAt, disabled = current.disabled)
                // BR-ACC-037, BR-ACC-047: only a credit card says how it charges, and has a statement.
                .with(if (input.type == AccountType.CREDIT_CARD) current.charging else CardCharging())
                .with(current.statement.takeIf { input.type == AccountType.CREDIT_CARD })
                .savedAfter(current, time.date())
            db.ledger().updateAccount(account)
            if (input.type.code != current.type) followType(input.id, input.type)
            // Until the account has transactions its debt, rate and term can change, and the plan with them. What a credit card
            // has in installments stays while its debt is the same (BR-ACC-041).
            if (!locked && (input.type != AccountType.CREDIT_CARD || lockedFieldChanged)) schedules.replaceForAccount(account, time.date())
            // FR-ACC-041: what a credit card has in installments follows its new days and, when the user says so, its new rate.
            val before = current.ofCreditCard
            val now = account.ofCreditCard
            if (before != null && now != null) schedules.follow(input.id, before, now, pendingToo, time.date())
            if (definition.creditLimitMinor != current.creditLimitMinor) recordLimit(input.id, definition.creditLimitMinor, time)
            outbox.enqueue("UpdateAccount", input.id, JsonObject(payload(input, definition) + ("pendingToo" to JsonPrimitive(pendingToo))), time)
            RuleResult.ok(input.id)
        }
    }

    /**
     * FR-ACC-033, FR-ACC-034: how the credit card [id] charges what is paid in installments from now on and, with
     * [pendingToo], also what is pending (BR-ACC-037). No balance and no transaction changes.
     */
    suspend fun setCharging(id: String, charging: CardCharging, pendingToo: Boolean = false): RuleResult<String> = safely("accounts.charging") {
        val time = clock.now()
        return db.withTransaction {
            val account = db.ledger().account(id) ?: return@withTransaction RuleResult.rejected("BR-XCT-008", "the account no longer exists")
            if (account.disabled) return@withTransaction RuleResult.rejected("BR-ACC-026", "disabled")
            charging.check(AccountType.fromCode(account.type)).let { if (it is RuleResult.Rejected) return@withTransaction it }
            db.ledger().updateAccount(account.with(charging).copy(syncState = SyncState.PENDING))
            if (pendingToo) schedules.chargeAgain(id, charging)
            outbox.enqueue(
                "SetCardCharging", id,
                buildJsonObject {
                    put("id", id)
                    put("method", charging.method?.code)
                    put("firstInterestFree", charging.firstInterestFree)
                    put("advanceInstallments", charging.advanceInstallments)
                    put("abroadInstallments", charging.abroadInstallments)
                    put("purchaseInstallments", charging.purchaseInstallments)
                    put("interestInOne", charging.interestInOne)
                    put("pendingToo", pendingToo)
                },
                time,
            )
            RuleResult.ok(id)
        }
    }

    /**
     * FR-ACC-044, BR-ACC-048: the credit card [id] charges as [charging] says from now on and for what is pending, with nothing
     * left of what the user had said of its last statement, and [then] is done with it so. When it is refused nothing changes.
     */
    suspend fun learnCharging(id: String, charging: CardCharging, then: suspend () -> RuleResult<String>): RuleResult<String> {
        suspend fun learn(): RuleResult<String> {
            setCharging(id, charging, pendingToo = true).let { if (it is RuleResult.Rejected) return it }
            if (db.ledger().account(id)?.statement != null) sayStatement(id, null, 0).let { if (it is RuleResult.Rejected) return it }
            return then()
        }
        // A payment from a joint account is only made by the server, so this is not one local transaction.
        return db.dryRun { learn() }.let { if (it is RuleResult.Rejected) it else learn() }
    }

    /**
     * FR-ACC-043, BR-ACC-047: what the last closed statement of the credit card [id] asks for, before paying it: what the bank
     * [billed] besides [askedMinor], the minimum payment that the user saw calculated, or null for nothing else. No balance and
     * no transaction changes.
     */
    suspend fun sayStatement(id: String, billed: Billed?, askedMinor: Long): RuleResult<String> = safely("accounts.statement") {
        val time = clock.now()
        return db.withTransaction {
            val card = db.ledger().account(id) ?: return@withTransaction RuleResult.rejected("BR-XCT-008", "the account no longer exists")
            if (card.disabled) return@withTransaction RuleResult.rejected("BR-ACC-026", "disabled")
            val books = CardBooks(db)
            val book = books.of(card, time.date(), ZoneId.of(time.zone)) ?: return@withTransaction RuleResult.rejected(CardStatement.RULE, "credit_card_only")
            val statement = when (val said = CardStatement.say(book, billed, askedMinor, books.paidOfStatement(card, time.date()))) {
                is RuleResult.Rejected -> return@withTransaction said
                is RuleResult.Ok -> said.value
            }
            db.ledger().updateAccount(card.with(statement).copy(syncState = SyncState.PENDING))
            outbox.enqueue(
                "SayCardStatement", id,
                buildJsonObject {
                    put("id", id)
                    put("askedMinor", askedMinor)
                    billed?.let {
                        put("moreInterestMinor", it.moreInterestMinor)
                        put("lateInterestMinor", it.lateInterestMinor)
                        put("interestOnly", it.interestOnly)
                    }
                },
                time,
            )
            RuleResult.ok(id)
        }
    }

    /** FR-ACC-041: what a credit card has in installments, if it were saved as [input]; null when none of it would change. */
    suspend fun following(input: AccountInput): CardFollow? {
        val card = db.ledger().account(input.id) ?: return null
        // With another debt, that debt is no longer in installments (BR-ACC-041).
        if (input.initialBalanceMinor != card.initialBalanceMinor) return null
        val time = clock.now()
        val saved = entity(input, input.definition(), card.balanceMinor, card.lastSequence, card.version).with(card.charging).with(card.statement).savedAfter(card, time.date())
        val before = card.ofCreditCard ?: return null
        val now = saved.ofCreditCard?.takeIf { it != before } ?: return null
        val book = CardBooks(db).of(saved, time.date(), ZoneId.of(time.zone)) ?: return null
        return CardFollow(card.currency, before, now, book, schedules.inCourse(card.id).associate { it.payment.id to it.plan }).takeUnless { it.changesNothing }
    }

    /** BR-ACC-034: it as it is saved [today], with since when it has its days; [before] is what it was, or null for a new one. */
    private fun AccountEntity.savedAfter(before: AccountEntity?, today: LocalDate): AccountEntity =
        copy(cycleSince = CardCycle.since(before?.cycle, cycle, before?.cycleSince?.let(LocalDate::parse), before == null || before.initialBalanceMinor == initialBalanceMinor, today)?.toString())

    /** What the installments of a credit card are calculated with; null for another account. */
    private val AccountEntity.ofCreditCard: CardTerms? get() = cardTerms.takeIf { type == AccountType.CREDIT_CARD.code }

    /** What charging the credit card [id] in another way would change: its plans with interest that have something pending, by the id of their planned payment. */
    suspend fun chargeable(id: String): Map<String, PlanInCourse> = schedules.inCourse(id).associate { it.payment.id to it.plan }.filterValues { it.terms.monthlyRate.signum() > 0 && it.pending.isNotEmpty() }

    /** BR-ACC-009: an account with transactions, even deleted ones, cannot be deleted. */
    suspend fun delete(id: String): RuleResult<String> = online.throughJoint(db, { listOf(id) }) { deleteHere(id) }

    private suspend fun deleteHere(id: String): RuleResult<String> = safely("accounts.delete") {
        val time = clock.now()
        return db.withTransaction {
            val account = db.ledger().account(id) ?: return@withTransaction RuleResult.rejected("BR-XCT-008", "the account no longer exists")
            if (account.ownerId != null) return@withTransaction RuleResult.rejected("BR-SHR-001", "not_owner")
            onlineOnly(id)?.let { return@withTransaction it }
            if (db.ledger().entryCount(id) > 0) return@withTransaction RuleResult.rejected("BR-ACC-009", "the account has transactions")
            // Nothing is deleted here that the server would refuse: a budget, goal, planned payment or debt keeps it.
            if (db.ledger().accountUses(id) > 0) return@withTransaction RuleResult.rejected("BR-ACC-009", "the account is in use")
            schedules.removeForAccount(id)
            db.ledger().deleteAccount(id)
            db.cards().delete(id)
            db.cards().deleteDebitOf(id)
            db.cards().forgetInMovements()
            db.cards().forgetInPlans()
            db.cards().unlink(id)
            db.pockets().removeOf(id)
            db.creditLimits().deleteOf(id)
            outbox.enqueue("DeleteAccount", id, buildJsonObject { put("id", id) }, time)
            RuleResult.ok(id)
        }
    }

    /**
     * DEC-177, DEC-194: disables an account whose balance is exactly 0. Its planned payments that never became
     * a transaction are deleted; the others lose their pending occurrences. History stays.
     */
    suspend fun disable(id: String): RuleResult<String> = online.throughJoint(db, { listOf(id) }) { disableHere(id) }

    private suspend fun disableHere(id: String): RuleResult<String> = safely("accounts.disable") {
        val time = clock.now()
        return db.withTransaction {
            val account = db.ledger().account(id) ?: return@withTransaction RuleResult.rejected("BR-XCT-008", "the account no longer exists")
            if (account.ownerId != null) return@withTransaction RuleResult.rejected("BR-SHR-001", "not_owner")
            onlineOnly(id)?.let { return@withTransaction it }
            if (account.balanceMinor != 0L) return@withTransaction RuleResult.rejected("BR-ACC-026", "balance_not_zero")
            for (plan in db.plans().paymentsOfAccount(id)) {
                if (plan.installmentPlanId == null && db.plans().confirmedCount(plan.id) == 0) {
                    db.plans().deleteOccurrencesOf(plan.id); db.plans().deleteTags(plan.id); db.plans().deletePayment(plan.id)
                } else db.plans().deletePending(plan.id)
            }
            db.ledger().updateAccount(account.copy(disabled = true, syncState = SyncState.PENDING))
            outbox.enqueue("DisableAccount", id, buildJsonObject { put("id", id) }, time)
            RuleResult.ok(id)
        }
    }

    /** DEC-177: a disabled account is offered again. */
    suspend fun enable(id: String): RuleResult<String> = safely("accounts.enable") {
        val time = clock.now()
        return db.withTransaction {
            val account = db.ledger().account(id) ?: return@withTransaction RuleResult.rejected("BR-XCT-008", "the account no longer exists")
            if (account.ownerId != null) return@withTransaction RuleResult.rejected("BR-SHR-001", "not_owner")
            db.ledger().updateAccount(account.copy(disabled = false, syncState = SyncState.PENDING))
            outbox.enqueue("EnableAccount", id, buildJsonObject { put("id", id) }, time)
            RuleResult.ok(id)
        }
    }

    /** BR-ACC-028: the account proposed to pay the credit card [cardId]: the one the user said it is paid from (DEC-247), or the last one that paid it. */
    suspend fun usualPayer(cardId: String): String? = db.cards().card(cardId)?.accountId ?: db.ledger().lastPayer(cardId)

    /** FR-ACC-035: what the credit card [accountId] owes today, to know its payments and what it costs; null for any other account. */
    suspend fun cardBook(accountId: String): CardBook? {
        val now = clock.now()
        return CardBooks(db).of(accountId, now.date(), ZoneId.of(now.zone))
    }

    /** FR-ACC-008, BR-ACC-017: the account's balance at the end of each of the last 30 days, in the device's time zone. */
    suspend fun chart(accountId: String): BalanceChart? {
        val account = db.ledger().account(accountId) ?: return null
        val now = clock.now()
        val zone = ZoneId.of(now.zone)
        fun day(millis: Long) = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
        val movements = db.ledger().datedEntries(accountId).map { DayMovement(day(it.happenedAt), it.deltaMinor) }
        return AccountChart.of(now.date(), account.createdAt?.let(::day), account.balanceMinor, movements)
    }

    /** DEC-164: the limit from now on, under the id the server gives it too (CreditLimits.changeId). */
    private suspend fun recordLimit(accountId: String, limitMinor: Long?, time: RecordedTime) {
        if (limitMinor == null) return
        db.creditLimits().upsert(CreditLimitChangeEntity(CreditLimits.changeId(accountId, time.instant), accountId, limitMinor, time.instant.toEpochMilli()))
    }

    /** DEC-247: an account that becomes a credit card has its card, and one that stops being it loses it with its fee, as on the server. */
    private suspend fun followType(id: String, type: AccountType) {
        if (type == AccountType.CREDIT_CARD) return db.cards().insertIfMissing(CardEntity(id, CardKind.CREDIT.code))
        db.cards().fee(id)?.let { fee -> db.plans().deleteOccurrencesOf(fee.id); db.plans().deleteTags(fee.id); db.plans().deletePayment(fee.id) }
        db.cards().delete(id)
    }

    private fun duplicateName(): RuleResult<Nothing> = RuleResult.rejected("BR-ACC-001", "another account has this name")

    private fun AccountInput.definition() = AccountDefinition(
        name = name, description = description, type = type, color = color, initialBalanceMinor = initialBalanceMinor,
        creditLimitMinor = creditLimitMinor, interestRate = interestRate, rateType = rateType, termMonths = termMonths, cashAdvanceRate = cashAdvanceRate, cutoffDay = cutoffDay, paymentDay = paymentDay,
        minAlertEnabled = minAlertEnabled, minAlertThresholdMinor = minAlertThresholdMinor,
        maxAlertEnabled = maxAlertEnabled, maxAlertThresholdMinor = maxAlertThresholdMinor,
    )

    private fun entity(input: AccountInput, d: AccountDefinition, balanceMinor: Long, lastSequence: Long, version: Long) = AccountEntity(
        id = input.id, name = d.name, nameKey = TextKey.of(d.name), description = d.description, type = d.type.code,
        currency = input.currency, color = d.color, initialBalanceMinor = d.initialBalanceMinor, balanceMinor = balanceMinor,
        excludedFromStatistics = input.excludedFromStatistics, minAlertEnabled = d.minAlertEnabled,
        minAlertThresholdMinor = d.minAlertThresholdMinor, maxAlertEnabled = d.maxAlertEnabled,
        maxAlertThresholdMinor = d.maxAlertThresholdMinor, creditLimitMinor = d.creditLimitMinor,
        interestRate = d.interestRate?.toPlainString(), rateType = d.rateType?.code, termMonths = d.termMonths, cashAdvanceRate = d.cashAdvanceRate?.toPlainString(), cutoffDay = d.cutoffDay, paymentDay = d.paymentDay,
        lastSequence = lastSequence, version = version,
    )

    /** The payload of `CreateAccount` and `UpdateAccount`: the whole account, as stored. */
    private fun payload(input: AccountInput, d: AccountDefinition): JsonObject = buildJsonObject {
        put("id", input.id)
        put("name", d.name)
        put("description", d.description)
        put("type", d.type.code)
        put("currency", input.currency)
        put("color", d.color)
        put("initialBalanceMinor", d.initialBalanceMinor)
        put("excludedFromStatistics", input.excludedFromStatistics)
        put("minAlertEnabled", d.minAlertEnabled)
        put("minAlertThresholdMinor", d.minAlertThresholdMinor)
        put("maxAlertEnabled", d.maxAlertEnabled)
        put("maxAlertThresholdMinor", d.maxAlertThresholdMinor)
        put("creditLimitMinor", d.creditLimitMinor)
        put("interestRate", d.interestRate?.toPlainString())
        put("cashAdvanceRate", d.cashAdvanceRate?.toPlainString())
        put("cutoffDay", d.cutoffDay)
        put("paymentDay", d.paymentDay)
        put("rateType", d.rateType?.code)
        put("termMonths", d.termMonths)
    }
}
