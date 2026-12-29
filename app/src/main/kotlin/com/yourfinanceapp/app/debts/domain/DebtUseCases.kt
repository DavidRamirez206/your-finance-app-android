package com.yourfinanceapp.app.debts.domain

import com.yourfinanceapp.app.core.db.checkEnabled
import com.yourfinanceapp.app.core.db.insertTransaction
import com.yourfinanceapp.app.core.db.updateTransaction
import androidx.room.withTransaction
import com.yourfinanceapp.app.core.RuleStop
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.DebtDueDateChangeEntity
import com.yourfinanceapp.app.core.db.DebtEntity
import com.yourfinanceapp.app.core.db.DebtRecordEntity
import com.yourfinanceapp.app.core.db.SyncState
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.app.core.db.TransactionTagEntity
import com.yourfinanceapp.app.core.orStop
import com.yourfinanceapp.app.core.safely
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.time.RecordedTime
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.app.transactions.domain.LedgerWriter
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.debt.DebtAction
import com.yourfinanceapp.rules.debt.DebtInterest
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.debt.DebtListItem
import com.yourfinanceapp.rules.debt.DebtMovement
import com.yourfinanceapp.rules.debt.DebtSource
import com.yourfinanceapp.rules.debt.DebtState
import com.yourfinanceapp.rules.debt.DebtStatus
import com.yourfinanceapp.app.core.sync.OnlineWrite
import com.yourfinanceapp.rules.debt.Debts
import com.yourfinanceapp.rules.debt.LinkedDebts
import kotlinx.coroutines.currentCoroutineContext
import com.yourfinanceapp.rules.debt.DueDates
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.OriginalAmount
import com.yourfinanceapp.rules.ledger.TransactionOrigin
import com.yourfinanceapp.rules.money.Money
import com.yourfinanceapp.app.core.db.SearchSql
import com.yourfinanceapp.rules.text.TextLimits
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** A debt with a person as the user filled it (FR-DBT-001, FR-DBT-002); there is no date: the system sets it. */
data class DebtInput(
    val id: String = UUID.randomUUID().toString(),
    val transactionId: String = UUID.randomUUID().toString(),
    val kind: DebtKind,
    val counterpartyId: String?,
    val accountId: String,
    val amountMinor: Long,
    /** The debt's currency; the account's when null. */
    val currency: String? = null,
    /** What moves in the account when its currency differs from the debt's (BR-DBT-003). */
    val accountAmountMinor: Long? = null,
    val dueDate: LocalDate?,
    val note: String? = null,
    val tagIds: List<String> = emptyList(),
    /** FR-DBT-010: offered to the friend the counterparty is linked to; sent online by [LinkedDebtUseCases]. */
    val linked: Boolean = false,
    /** DEC-172: a bank loan, owed to a saved bank, with its terms; its due date is that of its last installment. */
    val source: DebtSource = DebtSource.PERSON,
    val interestRate: java.math.BigDecimal? = null,
    val rateType: com.yourfinanceapp.rules.interest.RateType? = null,
    val termMonths: Int? = null,
    /** BR-DBT-021: what the bank charges each month for the insurance of the loan; 0 without one. */
    val insuranceMinor: Long = 0,
    /** BR-DBT-018: what each month costs, in percent; null without interest. */
    val monthlyRate: java.math.BigDecimal? = null,
    /** BR-DBT-020: it was owed before the user records it: no balance changes and there is no movement, note or tags. */
    val existed: Boolean = false,
)

/** A repayment or an increase (FR-DBT-004); [amountMinor] is in the debt's currency. */
data class DebtRecordInput(
    val id: String = UUID.randomUUID().toString(),
    val transactionId: String = UUID.randomUUID().toString(),
    val debtId: String,
    val action: DebtAction,
    val accountId: String,
    val amountMinor: Long,
    val accountAmountMinor: Long? = null,
    val note: String? = null,
    val tagIds: List<String> = emptyList(),
)

/** A debt in the lists, with its person's name (FR-DBT-005, FR-DBT-006). */
data class DebtListEntry(
    val debt: DebtEntity, val counterpartyName: String,
    /** The planned payment of a bank loan with installments pending: it is paid there (BR-ACC-029). */
    val installments: String? = null,
)

/**
 * Debts with persons on the device (FR-DBT-001 to FR-DBT-009). Every movement is a transaction of origin
 * `debt`, without category or payment method (BR-DBT-010), that changes its account under the same rules
 * as any transaction (BR-DBT-006). Changes work offline through the outbox; the server checks them again.
 *
 * Each change has a `check…` twin that applies the same checks and writes nothing, so the user is asked
 * to confirm only a change that would be saved, and declining leaves no trace (BR-XCT-010).
 */
class DebtUseCases(
    private val db: AppDatabase,
    private val outbox: Outbox,
    private val clock: ServerClock,
) {
    private val writer = LedgerWriter(db)

    /** Thrown at the end of a check, so its local transaction writes nothing. */
    private class DryRun : RuntimeException()

    private suspend fun run(where: String, dryRun: Boolean, block: suspend (RecordedTime) -> String): RuleResult<String> = safely(where) {
        val time = clock.now()
        try {
            val id = db.withTransaction {
                val id = block(time)
                if (dryRun) throw DryRun()
                id
            }
            RuleResult.ok(id)
        } catch (e: DryRun) {
            RuleResult.ok("")
        } catch (e: RuleStop) {
            e.result
        }
    }

    // ---- lists ----

    /**
     * FR-DBT-005, FR-DBT-006: debts of [status], of one [kind] or both, newest first, whose person's name
     * contains [query] (BR-XCT-012). [recentOnly] keeps the 10 most recent active debts (BR-DBT-008).
     */
    fun observe(status: DebtStatus, kind: DebtKind? = null, query: String = "", recentOnly: Boolean = false): Flow<List<DebtListEntry>> =
        db.debts().observeQuery(
            SearchSql.query(
                "select d.* from debt d join counterparty c on c.id = d.counterpartyId", query,
                listOf(SearchSql.like("c.firstNameKey"), SearchSql.like("c.lastNameKey")),
            ),
        ).combine(db.counterparties().observeAll()) { debts, counterparties ->
            val names = counterparties.associate { it.id to "${it.firstName} ${it.lastName}".trim() }
            val byId = debts.associateBy { it.id }
            val items = debts.map { DebtListItem(it.id, DebtKind.fromCode(it.kind), DebtStatus.fromCode(it.status), localTime(it.createdAt)) }
            val listed = if (recentOnly && status == DebtStatus.ACTIVE) Debts.recentActive(items.filter { kind == null || it.kind == kind }) else Debts.filter(items, status, kind)
            listed.map { byId.getValue(it.id).let { debt -> DebtListEntry(debt, names[debt.counterpartyId].orEmpty(), installmentsOf(debt)) } }
        }

    private fun localTime(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDateTime()

    // ---- create ----

    suspend fun checkCreate(input: DebtInput): RuleResult<String> = run("debts.check", dryRun = true) { now -> create(input, now) }

    /** FR-DBT-001, FR-DBT-002. */
    suspend fun create(input: DebtInput): RuleResult<String> = run("debts.create", dryRun = false) { now -> create(input, now) }

    private suspend fun create(input: DebtInput, now: RecordedTime): String {
        val account = account(input.accountId)
        db.ledger().checkEnabled(account.id).orStop()
        val bankLoan = input.source == DebtSource.BANK_LOAN
        if (input.source == DebtSource.CREDIT_CARD) throw RuleStop("BR-DBT-009", "source")
        val party = input.counterpartyId?.let { db.counterparties().counterparty(it) }
        val hasCounterparty = party != null && (party.kind == "bank") == bankLoan
        // BR-DBT-015: a bank loan's installments start one month after today; its due date is the last one.
        val schedule = if (bankLoan) Debts.bankLoanPlan(input.amountMinor, input.interestRate, input.rateType, input.termMonths, today(now), input.insuranceMinor).orStop() else null
        if (!bankLoan) Debts.checkInsurance(false, input.insuranceMinor).orStop()
        val dueDate = schedule?.last()?.dueDate ?: input.dueDate
        Debts.checkDefinition(input.kind, input.source, input.amountMinor, dueDate, today(now), hasCounterparty, hasAccount = true, needsDueDate = input.linked, existed = input.existed).orStop()
        DebtInterest.check(input.monthlyRate, input.linked).orStop()
        if (bankLoan && input.currency != null && input.currency.uppercase() != account.currency) throw RuleStop("BR-DBT-003", "a bank loan is in its account's currency")
        // Lending from a credit card is a cash advance, recorded as such and then lent from the receiving account.
        if (input.kind == DebtKind.LENT && account.type == AccountType.CREDIT_CARD.code) throw RuleStop("BR-DBT-009", "credit_card")
        val currency = input.currency?.trim()?.uppercase() ?: account.currency
        if (currency != account.currency && db.currencies().currency(currency)?.owned != true) throw RuleStop("BR-DBT-003", "currency")
        // BR-DBT-020: what a debt that existed puts in and takes out is the same amount, whatever it is in the account's currency.
        val accountAmount = if (input.existed) input.amountMinor else accountAmount(currency, account, input.amountMinor, input.accountAmountMinor)
        val time = if (input.existed) now else movement(input.transactionId, input.id, account, Debts.openingDelta(input.kind, accountAmount, existed = false), input.counterpartyId, input.note, input.tagIds, now,
            OriginalAmount.of(input.amountMinor, currency))
        val opened = Debts.open(input.amountMinor)
        db.debts().upsert(
            DebtEntity(
                id = input.id, kind = input.kind.code, counterpartyId = input.counterpartyId!!, accountId = account.id, currency = currency,
                principalMinor = input.amountMinor, outstandingMinor = opened.outstandingMinor, dueDate = dueDate?.toString(),
                status = opened.status.code, originTransactionId = input.transactionId.takeIf { !input.existed }, existed = input.existed, createdAt = time.instant.toEpochMilli(),
                source = input.source.code, interestRate = input.interestRate?.toPlainString().takeIf { bankLoan }, rateType = input.rateType?.code.takeIf { bankLoan },
                termMonths = input.termMonths.takeIf { bankLoan }, monthlyRate = input.monthlyRate?.toPlainString(),
            ),
        )
        // DEC-172: the installments of a bank loan, under the ids the server gives them too.
        if (schedule != null) {
            com.yourfinanceapp.app.planned.domain.InstallmentSchedules(db, com.yourfinanceapp.app.categories.domain.DefaultCategoryNames { null })
                .writeForDebt(com.yourfinanceapp.rules.interest.PlanIds.forTransaction(if (input.existed) input.id else input.transactionId), account, party!!.firstName, schedule,
                    com.yourfinanceapp.rules.interest.Rates.monthly(input.interestRate!!, input.rateType!!))
        }
        outbox.enqueue(
            "CreateDebt", if (input.existed) input.id else input.transactionId,
            buildJsonObject {
                put("id", input.id)
                put("transactionId", input.transactionId)
                put("kind", input.kind.code)
                put("source", input.source.code)
                put("counterpartyId", input.counterpartyId)
                put("accountId", account.id)
                put("currency", currency)
                put("amountMinor", input.amountMinor)
                put("accountAmountMinor", accountAmount.takeIf { currency != account.currency && !input.existed })
                put("dueDate", dueDate?.toString())
                put("existed", input.existed)
                put("monthlyRate", input.monthlyRate?.toPlainString())
                if (bankLoan) {
                    put("interestRate", input.interestRate!!.toPlainString())
                    put("rateType", input.rateType!!.code)
                    put("termMonths", input.termMonths!!)
                    put("insuranceMinor", input.insuranceMinor)
                }
                put("note", input.note)
                put("linked", input.linked)
                putJsonArray("tagIds") { input.tagIds.forEach { add(JsonPrimitive(it)) } }
            },
            time,
        )
        return input.id
    }

    // ---- records ----

    suspend fun checkRecord(input: DebtRecordInput): RuleResult<String> = run("debts.check", dryRun = true) { now -> addRecord(input, now) }

    /** FR-DBT-004: a repayment closes the debt when nothing is left (FR-DBT-009). */
    suspend fun addRecord(input: DebtRecordInput): RuleResult<String> = run("debts.record", dryRun = false) { now -> addRecord(input, now) }

    private suspend fun addRecord(input: DebtRecordInput, now: RecordedTime): String {
        val debt = debt(input.debtId)
        // BR-DBT-014, DEC-252: in a linked debt either of them records a repayment, online; its amount changes by adjustments (DEC-142).
        db.links().linkOf(debt.id)?.let { link ->
            if (input.action == DebtAction.INCREASE) throw RuleStop(LinkedDebts.CHANGE_RULE, "adjust")
            if (link.borrowerDebtId == null) throw RuleStop(LinkedDebts.LINK_RULE, "pending")
            if (currentCoroutineContext()[OnlineWrite.Key] == null) throw RuleStop(LinkedDebts.REPAY_RULE, "online_only")
        }
        val state = DebtState(debt.outstandingMinor, DebtStatus.fromCode(debt.status))
        val next = when (val applied = Debts.applyRecord(state, input.action, input.amountMinor)) {
            is RuleResult.Ok -> applied.value
            is RuleResult.Rejected ->
                if (applied.violation.ruleId == "BR-DBT-004") {
                    throw RuleStop("BR-DBT-004", if (state.status == DebtStatus.CLOSED) "closed" else "above_outstanding")
                } else {
                    throw RuleStop(applied)
                }
        }
        val account = account(input.accountId)
        val kind = DebtKind.fromCode(debt.kind)
        // Lending more from a credit card is a cash advance too, as when the debt is created.
        if (kind == DebtKind.LENT && input.action == DebtAction.INCREASE && account.type == AccountType.CREDIT_CARD.code) throw RuleStop("BR-DBT-009", "credit_card")
        val accountAmount = accountAmount(debt.currency, account, input.amountMinor, input.accountAmountMinor)
        val movement = if (input.action == DebtAction.REPAY) DebtMovement.REPAY else DebtMovement.INCREASE
        val time = movement(input.transactionId, debt.id, account, Debts.accountDelta(kind, movement, accountAmount), debt.counterpartyId, input.note, input.tagIds, now,
            OriginalAmount.of(input.amountMinor, debt.currency))
        db.debts().upsertRecord(
            DebtRecordEntity(
                input.id, debt.id, input.action.code, account.id, input.amountMinor, accountAmount.takeIf { debt.currency != account.currency },
                input.transactionId, time.instant.toEpochMilli(),
            ),
        )
        db.debts().upsert(debt.copy(outstandingMinor = next.outstandingMinor, status = next.status.code))
        outbox.enqueue(
            "AddDebtRecord", input.transactionId,
            buildJsonObject {
                put("id", input.id)
                put("debtId", debt.id)
                put("transactionId", input.transactionId)
                put("action", input.action.code)
                put("accountId", account.id)
                put("amountMinor", input.amountMinor)
                put("accountAmountMinor", accountAmount.takeIf { debt.currency != account.currency })
                put("note", input.note)
                putJsonArray("tagIds") { input.tagIds.forEach { add(JsonPrimitive(it)) } }
            },
            time,
        )
        return input.id
    }

    private suspend fun installmentsOf(debt: DebtEntity): String? {
        if (debt.source != DebtSource.BANK_LOAN.code) return null
        val payment = com.yourfinanceapp.rules.interest.PlanIds.payment(com.yourfinanceapp.rules.interest.PlanIds.forTransaction(debt.planOrigin))
        return payment.takeIf { com.yourfinanceapp.app.planned.domain.PendingInstallments(db).of(payment).isNotEmpty() }
    }

    // ---- due date ----

    suspend fun checkExtend(debtId: String, dueDate: LocalDate): RuleResult<String> = run("debts.check", dryRun = true) { now -> extend(debtId, dueDate, now) }

    /** FR-DBT-007: a later due date; the previous one stays in the history (BR-DBT-005). Not a transaction. */
    suspend fun extend(debtId: String, dueDate: LocalDate): RuleResult<String> = run("debts.extend", dryRun = false) { now -> extend(debtId, dueDate, now) }

    private suspend fun extend(debtId: String, dueDate: LocalDate, now: RecordedTime): String {
        val debt = debt(debtId)
        if (debt.status != DebtStatus.ACTIVE.code) throw RuleStop("BR-DBT-005", "closed")
        // BR-DBT-013: the date of a linked debt changes only when both agree.
        if (db.links().linkOf(debt.id) != null) throw RuleStop(LinkedDebts.CHANGE_RULE, "both_agree")
        val dates = Debts.extendDueDate(DueDates(debt.dueDate?.let(LocalDate::parse)), dueDate, today(now)).orStop()
        // The first date of a debt that had none changes nothing before it.
        if (debt.dueDate != null) db.debts().upsertDueDateChange(DebtDueDateChangeEntity(UUID.randomUUID().toString(), debt.id, debt.dueDate, dates.current.toString()))
        db.debts().upsert(debt.copy(dueDate = dates.current.toString()))
        outbox.enqueue(
            "ExtendDebtDueDate", debt.id,
            buildJsonObject {
                put("debtId", debt.id)
                put("dueDate", dates.current.toString())
            },
            now,
        )
        return debt.id
    }

    // ---- forgiving ----

    suspend fun checkForgive(debtId: String, undo: Boolean = false): RuleResult<String> = run("debts.check", dryRun = true) { now -> forgive(debtId, undo, now) }

    /** FR-DBT-018, BR-DBT-019: what is still owed is given up, or with [undo] owed again; no account moves. */
    suspend fun forgive(debtId: String, undo: Boolean = false): RuleResult<String> = run("debts.forgive", dryRun = false) { now -> forgive(debtId, undo, now) }

    private suspend fun forgive(debtId: String, undo: Boolean, now: RecordedTime): String {
        val debt = debt(debtId)
        val state = DebtState(debt.outstandingMinor, DebtStatus.fromCode(debt.status))
        val next = (if (undo) Debts.unforgive(state, debt.forgivenMinor)
        else Debts.forgive(state, DebtSource.fromCode(debt.source), linked = db.links().linkOf(debt.id) != null, part = debt.sharedMinor != null)).orStop()
        db.debts().upsert(debt.copy(outstandingMinor = next.outstandingMinor, status = next.status.code, forgivenMinor = if (undo) 0 else debt.forgivenMinor + debt.outstandingMinor))
        outbox.enqueue("ForgiveDebt", debt.id, buildJsonObject { put("debtId", debt.id); put("undo", undo) }, now)
        return debt.id
    }

    // ---- deletion ----

    suspend fun checkDelete(transactionId: String): RuleResult<String> = run("debts.check", dryRun = true) { now -> deleteMovement(transactionId, now) }

    /**
     * BR-DBT-001, FR-DBT-009: deletes a debt movement while it is the latest of its account. Deleting a
     * record undoes it, reopening a debt it closed; deleting the creation deletes a debt without records.
     */
    suspend fun deleteMovement(transactionId: String): RuleResult<String> = run("debts.delete", dryRun = false) { now -> deleteMovement(transactionId, now) }

    private suspend fun deleteMovement(transactionId: String, now: RecordedTime): String {
        val stored = db.ledger().transaction(transactionId)?.takeIf { !it.deleted && it.origin == TransactionOrigin.DEBT.code }
            ?: throw RuleStop("BR-XCT-008", "not_found")
        val debt = debt(stored.originRef ?: throw RuleStop("BR-XCT-008", "not_found"))
        // Q-DBT-005: the movements of a linked debt change only through its own steps.
        if (db.links().linkOf(debt.id) != null) throw RuleStop(LinkedDebts.LINK_RULE, "linked")
        val old = db.ledger().activeEntries(transactionId).associate { it.accountId to it.deltaMinor }
        writer.requireLatest(transactionId, old.keys)
        val record = db.debts().recordOf(transactionId)
        if (record == null && db.debts().records(debt.id).isNotEmpty()) throw RuleStop("BR-DBT-001", "has_records")
        writer.replaceEffects(transactionId, stored.recordedAt, old, emptyMap())
        db.ledger().updateTransaction(stored.copy(deleted = true, syncState = SyncState.PENDING))
        if (record != null) {
            db.debts().deleteRecord(record.id)
            val reverted = Debts.revertRecord(DebtState(debt.outstandingMinor, DebtStatus.fromCode(debt.status)), DebtAction.fromCode(record.action), record.amountMinor)
            db.debts().upsert(debt.copy(outstandingMinor = reverted.outstandingMinor, status = reverted.status.code))
            // BR-ACC-029: one that paid installments of a bank loan ahead gives them back, with its due date.
            com.yourfinanceapp.rules.interest.PrepaidPlan.decode(stored.prepaidPlan)?.let { com.yourfinanceapp.app.planned.domain.PendingInstallments(db).restore(it) }
            // BR-PLN-013: one that paid an installment, without interest or insurance after it, leaves it pending again.
            db.plans().occurrenceOfTransaction(transactionId)?.let { db.plans().upsertOccurrence(it.copy(state = "pending", transactionId = null, effectiveRate = null)) }
        } else {
            forget(debt)
        }
        outbox.enqueue("DeleteDebtMovement", transactionId, buildJsonObject { put("transactionId", transactionId) }, now)
        return transactionId
    }

    private suspend fun forget(debt: DebtEntity) {
        if (debt.source == DebtSource.BANK_LOAN.code) {
            com.yourfinanceapp.app.planned.domain.InstallmentSchedules(db, com.yourfinanceapp.app.categories.domain.DefaultCategoryNames { null }).removeForDebt(debt)
        }
        db.debts().deleteDueDateChangesOf(debt.id)
        db.debts().delete(debt.id)
    }

    suspend fun checkDeleteDebt(debtId: String): RuleResult<String> = run("debts.check", dryRun = true) { now -> deleteDebt(debtId, now) }

    /** FR-DBT-019: a debt that existed has no movement to delete, so it is deleted itself; no account moves. */
    suspend fun deleteDebt(debtId: String): RuleResult<String> = run("debts.deleteDebt", dryRun = false) { now -> deleteDebt(debtId, now) }

    private suspend fun deleteDebt(debtId: String, now: RecordedTime): String {
        val debt = debt(debtId)
        Debts.checkDelete(debt.existed, db.debts().records(debt.id).size).orStop()
        forget(debt)
        outbox.enqueue("DeleteDebt", debt.id, buildJsonObject { put("debtId", debt.id) }, now)
        return debt.id
    }

    // ---- shared ----

    private suspend fun account(id: String): AccountEntity = db.ledger().account(id) ?: throw RuleStop("BR-XCT-008", "the account no longer exists")

    private suspend fun debt(id: String): DebtEntity = db.debts().debt(id) ?: throw RuleStop("BR-XCT-008", "not_found")

    private fun today(now: RecordedTime): LocalDate = now.instant.atZone(runCatching { ZoneId.of(now.zone) }.getOrDefault(ZoneId.systemDefault())).toLocalDate()

    /** BR-DBT-003: the amount in the account, computed on the device with the rate of the day. */
    private fun accountAmount(debtCurrency: String, account: AccountEntity, amountMinor: Long, accountAmountMinor: Long?): Long =
        if (debtCurrency == account.currency) {
            amountMinor
        } else {
            (accountAmountMinor ?: throw RuleStop("BR-DBT-003", "account_amount")).also { Money.checkAmount(it).orStop() }
        }

    /**
     * Records the movement of a debt as a transaction of origin `debt` (BR-DBT-001, BR-DBT-010); returns its time.
     * [inDebt] is the amount of the debt, kept when the account is in another currency (BR-TRX-027).
     */
    private suspend fun movement(
        transactionId: String,
        debtId: String,
        account: AccountEntity,
        delta: Long,
        counterpartyId: String?,
        note: String?,
        tagIds: List<String>,
        now: RecordedTime,
        inDebt: OriginalAmount?,
    ): RecordedTime {
        Debts.checkArrives(AccountType.fromCode(account.type), delta).orStop()
        val cleanNote = TextLimits.checkOptional(note, TextLimits.NOTE, "BR-XCT-004").orStop()
        val tags = tagIds.distinct()
        if (tags.isNotEmpty() && db.ledger().tagsFound(tags) != tags.size) throw RuleStop("BR-XCT-008", "a tag no longer exists")
        val time = writer.notBeforeLatest(now, listOf(account.id))
        val recordedAt = time.instant.toEpochMilli()
        val original = inDebt?.takeIf { it.currency != account.currency }
        val localRate = db.currencies().local()?.code?.let { OriginalAmount.exactRate(kotlin.math.abs(delta), original, it) }
        db.ledger().insertTransaction(
            TransactionEntity(
                id = transactionId, type = if (delta < 0) "expense" else "income", amountMinor = kotlin.math.abs(delta), currency = account.currency,
                accountId = account.id, note = cleanNote, counterpartyId = counterpartyId, paymentMethod = null,
                origin = TransactionOrigin.DEBT.code, originRef = debtId, recordedAt = recordedAt, recordedZone = time.zone,
                originalAmountMinor = original?.amountMinor, originalCurrency = original?.currency, localRate = localRate?.toPlainString(),
            ),
        )
        writer.replaceEffects(transactionId, recordedAt, emptyMap(), mapOf(account.id to delta))
        if (tags.isNotEmpty()) db.ledger().insertTags(tags.map { TransactionTagEntity(transactionId, it) })
        return time
    }
}
