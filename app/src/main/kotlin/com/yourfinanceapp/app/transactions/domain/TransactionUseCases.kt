package com.yourfinanceapp.app.transactions.domain

import com.yourfinanceapp.app.accounts.domain.CardBooks
import com.yourfinanceapp.app.accounts.domain.CardExpense
import com.yourfinanceapp.app.pockets.domain.AccountIncome
import com.yourfinanceapp.app.pockets.domain.PocketIncome
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.debt.DebtAction
import com.yourfinanceapp.rules.debt.DebtStatus
import com.yourfinanceapp.rules.debt.DebtState
import com.yourfinanceapp.rules.debt.Debts
import com.yourfinanceapp.app.core.db.checkEnabled
import com.yourfinanceapp.app.core.db.insertTransaction
import com.yourfinanceapp.app.core.db.updateTransaction
import com.yourfinanceapp.app.core.safely
import com.yourfinanceapp.app.core.dryRun
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.rules.group.SharedExpenses
import com.yourfinanceapp.rules.ledger.History
import com.yourfinanceapp.rules.ledger.TransactionActions
import com.yourfinanceapp.app.core.RuleStop as Rejection
import com.yourfinanceapp.app.core.sync.requireAuthor
import com.yourfinanceapp.app.core.sync.requireWritable
import com.yourfinanceapp.app.core.sync.OnlineCommands
import com.yourfinanceapp.app.core.sync.throughJoint
import java.time.ZoneId
import com.yourfinanceapp.rules.planned.PlannedConfirmation
import com.yourfinanceapp.app.planned.domain.PlannedSchedules
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import androidx.room.withTransaction
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.TransactionOperatingCostEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.SyncState
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.app.core.db.TransactionTagEntity
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.time.RecordedTime
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.app.planned.domain.InstallmentSchedules
import com.yourfinanceapp.app.planned.domain.PendingInstallments
import com.yourfinanceapp.rules.interest.PrepaidPlan
import com.yourfinanceapp.rules.interest.PrepayMode
import com.yourfinanceapp.rules.interest.Prepayment
import com.yourfinanceapp.rules.interest.InstallmentPayment
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.CardPay
import com.yourfinanceapp.rules.account.CardPaymentIds
import com.yourfinanceapp.rules.account.CardPayments
import com.yourfinanceapp.rules.currency.Conversion
import com.yourfinanceapp.rules.ledger.AccountRole
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.LatestTransaction
import com.yourfinanceapp.rules.ledger.LedgerEntry
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.OccurredOn
import com.yourfinanceapp.rules.ledger.OriginalAmount
import com.yourfinanceapp.rules.ledger.RefundableExpense
import com.yourfinanceapp.rules.ledger.Refunds
import com.yourfinanceapp.rules.ledger.TransactionDraft
import com.yourfinanceapp.rules.ledger.TransactionOrigin
import com.yourfinanceapp.rules.ledger.CardCashback
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.ledger.Transactions
import com.yourfinanceapp.rules.text.TextLimits
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.Instant
import java.util.UUID

/** A transaction as the user filled it. The system sets when it is recorded (BR-TRX-007); [occurredOn] is the day it happened, when it was another (BR-TRX-030). */
data class TransactionInput(
    val id: String = UUID.randomUUID().toString(),
    val type: TransactionType,
    val amountMinor: Long,
    val accountId: String? = null,
    val sourceAccountId: String? = null,
    val destinationAccountId: String? = null,
    val destinationAmountMinor: Long? = null,
    val categoryId: String? = null,
    val note: String? = null,
    val tagIds: List<String> = emptyList(),
    val counterpartyId: String? = null,
    val paymentMethod: PaymentMethod? = null,
    val warrantyMonths: Int? = null,
    val warrantyProduct: String? = null,
    val grossAmountMinor: Long? = null,
    val installments: Int = 1,
    /** DEC-190: the operating costs between the gross and the net amount. */
    val operatingCosts: List<com.yourfinanceapp.rules.ledger.OperatingCost> = emptyList(),
    /** BR-TRX-027: what the user typed, when it was in another currency than the account's. */
    val original: OriginalAmount? = null,
    val occurredOn: java.time.LocalDate? = null,
    /** BR-TRX-032: the installments have no interest. */
    val interestFree: Boolean = false,
    /** BR-TRX-032: paid in one installment, with a month of interest. */
    val interestInOne: Boolean = false,
    /** BR-TRX-028: the debit card it is paid with. */
    val debitCardId: String? = null,
)

/**
 * A payment of the credit card [cardId] from [payingAccountId], as the user [said] (FR-ACC-042). [askedMinor] is the minimum
 * payment that they saw, and the last two, what leaves an account in another currency for the card and for the interest (BR-PLN-010).
 */
data class CardPaymentInput(
    val cardId: String, val payingAccountId: String, val said: CardPay, val askedMinor: Long, val paidTransferMinor: Long? = null, val paidInterestMinor: Long? = null,
)

/**
 * Transaction changes (FR-TRX-001 to FR-TRX-003, FR-TRX-025 to FR-TRX-029). Each one is checked with
 * the shared rules against the device's data and written with its command in one local transaction;
 * the server checks it again on upload (BR-XCT-008).
 */
class TransactionUseCases(
    private val db: AppDatabase,
    private val outbox: Outbox,
    private val clock: ServerClock,
    names: DefaultCategoryNames = DefaultCategoryNames { null },
    /** ADR-0027: sends the changes of joint accounts; without it they are refused. */
    private val online: OnlineCommands? = null,
) {
    private val schedules = InstallmentSchedules(db, names)
    private val writer = LedgerWriter(db)
    private val pocketIncome = PocketIncome(db)
    private val pendingInstallments = PendingInstallments(db)


    private fun <T> RuleResult<T>.orStop(): T = when (this) {
        is RuleResult.Ok -> value
        is RuleResult.Rejected -> throw Rejection(this)
    }

    private fun stop(ruleId: String, detail: String): Nothing = throw Rejection(RuleResult.Rejected(com.yourfinanceapp.rules.RuleViolation(ruleId, detail)))

    /** Runs [block] in one local transaction; a rejection leaves nothing written. */
    private suspend fun change(block: suspend (RecordedTime) -> String): RuleResult<String> {
        val time = clock.now()
        return try {
            RuleResult.ok(db.withTransaction { block(time) })
        } catch (e: Rejection) {
            e.result
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // Never thrown to the caller: see safely().
            safely<String>("transactions") { throw e }
        }
    }

    /** [exactLocalRate]: the rate that gives back what was typed in the local currency (BR-CUR-002); null when it was not. */
    private class Prepared(val draft: TransactionDraft, val accounts: Map<String, AccountEntity>, val deltas: Map<String, Long>, val product: String?, val exactLocalRate: String?) {
        fun currency(input: TransactionInput): String = accounts.getValue((input.accountId ?: input.sourceAccountId)!!).currency
    }

    private suspend fun prepare(input: TransactionInput): Prepared {
        val transfer = input.type == TransactionType.TRANSFER
        val ids = if (transfer) listOfNotNull(input.sourceAccountId, input.destinationAccountId) else listOfNotNull(input.accountId)
        val accounts = ids.distinct().associateWith { db.ledger().account(it) ?: stop("BR-XCT-008", "the account no longer exists") }
        val account = if (transfer) null else input.accountId?.let(accounts::get)
        val source = if (transfer) input.sourceAccountId?.let(accounts::get) else null
        val destination = if (transfer) input.destinationAccountId?.let(accounts::get) else null
        val categoryType = input.categoryId?.let { id -> (db.ledger().category(id) ?: stop("BR-XCT-008", "the category no longer exists")).typeIn(input.type) }
        val tags = input.tagIds.distinct()
        if (tags.isNotEmpty() && db.ledger().tagsFound(tags) != tags.size) stop("BR-XCT-008", "a tag no longer exists")

        val draft = Transactions.check(
            TransactionDraft(
                type = input.type,
                amountMinor = input.amountMinor,
                accountType = account?.let { AccountType.fromCode(it.type) },
                categoryType = categoryType,
                sourceType = source?.let { AccountType.fromCode(it.type) },
                destinationType = destination?.let { AccountType.fromCode(it.type) },
                sameAccount = source != null && source.id == destination?.id,
                crossCurrency = source != null && destination != null && source.currency != destination.currency,
                destinationAmountMinor = input.destinationAmountMinor,
                paymentMethod = input.paymentMethod,
                note = input.note,
                tagIds = input.tagIds,
                hasCounterparty = input.counterpartyId != null,
                warrantyMonths = input.warrantyMonths,
                grossAmountMinor = input.grossAmountMinor,
                installments = input.installments,
                operatingCosts = input.operatingCosts,
                currency = (account ?: source)?.currency,
                original = input.original,
                interestFree = input.interestFree,
                interestInOne = input.interestInOne,
            ),
        ).orStop()
        // FR-WAR-005: the product is named only on an expense with a warranty.
        val product = TextLimits.checkOptional(input.warrantyProduct, TextLimits.NAME, "FR-WAR-005", com.yourfinanceapp.rules.text.TextKind.NAME).orStop()
        if (product != null && draft.warrantyMonths == null) stop("FR-WAR-005", "a product needs a warranty")

        val deltas = Transactions.effects(draft).associate { effect ->
            when (effect.role) {
                AccountRole.ACCOUNT -> account!!.id
                AccountRole.SOURCE -> source!!.id
                AccountRole.DESTINATION -> destination!!.id
            } to effect.deltaMinor
        }
        val local = db.currencies().local()?.code
        return Prepared(draft, accounts, deltas, product, local?.let { OriginalAmount.exactRate(draft.amountMinor, draft.original, it) }?.toPlainString())
    }

    private fun TransactionInput.accounts(): List<String?> = listOf(accountId, sourceAccountId, destinationAccountId)

    private fun TransactionEntity.accounts(): List<String?> = listOf(accountId, sourceAccountId, destinationAccountId)

    private suspend fun accountsOf(transactionId: String): List<String?> = db.ledger().transaction(transactionId)?.accounts().orEmpty()

    /** What is deleted with [movement]: everything that paying an installment, or a whole credit card, recorded (BR-PLN-013, BR-ACC-045). */
    private suspend fun deletedWith(movement: TransactionEntity): List<TransactionEntity> =
        movement.originRef?.takeIf { movement.origin == TransactionOrigin.INSTALLMENT.code }?.let { db.ledger().installmentTransactions(it) } ?: listOf(movement)

    private suspend fun plannedAccount(occurrenceId: String): String? =
        db.plans().occurrence(occurrenceId)?.let { db.plans().payment(it.plannedPaymentId) }?.accountId

    private suspend fun stored(id: String): TransactionEntity {
        val transaction = db.ledger().transaction(id)?.takeIf { !it.deleted } ?: stop("BR-XCT-008", "the transaction no longer exists")
        // ADR-0027: in a joint account, only its author changes it, and only online.
        requireAuthor(transaction)
        db.requireWritable(listOf(transaction.accountId, transaction.sourceAccountId, transaction.destinationAccountId))
        return transaction
    }

    /**
     * Transactions created by debts or installments change through those features; those of confirmed
     * planned payments follow the rules of any transaction (BR-TRX-015).
     */
    private fun requireManual(transaction: TransactionEntity) {
        if (transaction.origin != TransactionOrigin.MANUAL.code && transaction.origin != TransactionOrigin.PLANNED_PAYMENT.code) {
            stop("BR-XCT-008", "changed through the feature that created it")
        }
    }

    private suspend fun replaceOperatingCosts(transactionId: String, costs: List<com.yourfinanceapp.rules.ledger.OperatingCost>) {
        db.ledger().deleteOperatingCosts(transactionId)
        if (costs.isNotEmpty()) db.ledger().insertOperatingCosts(costs.mapIndexed { i, c -> TransactionOperatingCostEntity(transactionId, i + 1, c.concept.trim(), c.amountMinor) })
    }

    private suspend fun replaceTags(transactionId: String, tagIds: List<String>) {
        db.ledger().deleteTags(transactionId)
        if (tagIds.isNotEmpty()) db.ledger().insertTags(tagIds.map { TransactionTagEntity(transactionId, it) })
    }

    private fun entity(input: TransactionInput, prepared: Prepared, recordedAt: Long, zone: String, version: Long): TransactionEntity {
        val draft = prepared.draft
        val transfer = draft.type == TransactionType.TRANSFER
        val day = OccurredOn.check(input.occurredOn, Instant.ofEpochMilli(recordedAt), zone).orStop()
        return TransactionEntity(
            id = input.id, type = draft.type.code, amountMinor = draft.amountMinor, currency = prepared.currency(input),
            accountId = if (transfer) null else input.accountId,
            sourceAccountId = if (transfer) input.sourceAccountId else null,
            destinationAccountId = if (transfer) input.destinationAccountId else null,
            destinationAmountMinor = draft.destinationAmountMinor,
            effectiveRate = draft.destinationAmountMinor?.let { Conversion.effectiveRate(draft.amountMinor, it).toPlainString() },
            categoryId = input.categoryId, note = draft.note, counterpartyId = input.counterpartyId,
            paymentMethod = draft.paymentMethod!!.code, warrantyMonths = draft.warrantyMonths, warrantyProduct = prepared.product,
            grossAmountMinor = draft.grossAmountMinor, installments = draft.installments,
            recordedAt = recordedAt, recordedZone = zone, version = version, syncState = SyncState.PENDING,
            originalAmountMinor = draft.original?.amountMinor, originalCurrency = draft.original?.currency, localRate = prepared.exactLocalRate,
            occurredOn = day?.toString(), happenedAt = OccurredOn.instant(day, Instant.ofEpochMilli(recordedAt), zone).toEpochMilli(),
            interestFree = draft.interestFree, interestInOne = draft.interestInOne, warrantySetAt = recordedAt.takeIf { draft.warrantyMonths != null },
        )
    }

    /** The payload of `RecordTransaction` and `EditTransaction`: the whole transaction, as stored. */
    private fun payload(t: TransactionEntity, tagIds: List<String>, costs: List<com.yourfinanceapp.rules.ledger.OperatingCost> = emptyList()): JsonObject = buildJsonObject {
        put("id", t.id)
        put("type", t.type)
        put("amountMinor", t.amountMinor)
        put("accountId", t.accountId)
        put("sourceAccountId", t.sourceAccountId)
        put("destinationAccountId", t.destinationAccountId)
        put("destinationAmountMinor", t.destinationAmountMinor)
        put("categoryId", t.categoryId)
        put("note", t.note)
        putJsonArray("tagIds") { tagIds.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
        put("counterpartyId", t.counterpartyId)
        put("paymentMethod", t.paymentMethod)
        put("warrantyMonths", t.warrantyMonths)
        put("warrantyProduct", t.warrantyProduct)
        put("grossAmountMinor", t.grossAmountMinor)
        put("installments", t.installments)
        put("originalAmountMinor", t.originalAmountMinor)
        put("originalCurrency", t.originalCurrency)
        put("occurredOn", t.occurredOn)
        put("interestFree", t.interestFree)
        put("interestInOne", t.interestInOne)
        t.debitCardId?.let { put("debitCardId", it) }
        putJsonArray("operatingCosts") { costs.forEach { c -> add(buildJsonObject { put("concept", c.concept.trim()); put("amountMinor", c.amountMinor) }) } }
    }

    // ---- checks before asking to confirm (BR-XCT-010): every check, nothing written ----

    suspend fun checkRecord(input: TransactionInput): RuleResult<String> = db.dryRun { record(input) }

    suspend fun checkEdit(input: TransactionInput): RuleResult<String> = db.dryRun { edit(input) }

    suspend fun checkReclassify(id: String, note: String?, categoryId: String?, tagIds: List<String>): RuleResult<String> =
        db.dryRun { reclassify(id, note, categoryId, tagIds) }

    suspend fun checkDelete(id: String): RuleResult<String> = db.dryRun { delete(id) }

    /**
     * FR-TRX-024: full editing and deletion only while it is the latest of every account it affects
     * (BR-TRX-010); note, category and tags always (BR-TRX-011). Transactions of debts and installments are
     * fully edited only through those features.
     */
    suspend fun actions(id: String): TransactionActions = guardedSuspend("transactions.actions", TransactionActions(false, false, false)) {
        val transaction = db.ledger().transaction(id) ?: return@guardedSuspend TransactionActions(false, false, false)
        // BR-ACC-021, BR-ACC-024: only its author changes a transaction of a joint account.
        if (transaction.recordedBy != null || !transaction.authorKnown) return@guardedSuspend TransactionActions(false, false, false)
        val together = deletedWith(transaction).map { it.id }
        val accounts = together.flatMap { db.ledger().activeEntries(it) }.map { it.accountId }.distinct()
        val latest = accounts.isNotEmpty() && accounts.all { db.ledger().latestEntry(it)?.transactionId in together }
        val allowed = History.actions(latest, transaction.deleted)
        val manual = transaction.origin == TransactionOrigin.MANUAL.code || transaction.origin == TransactionOrigin.PLANNED_PAYMENT.code
        // DEC-175: the movement of a debt is deleted like any latest movement, through its debt (DebtUseCases).
        // BR-TRX-031: what came back is described by its expense; it is only deleted.
        val back = TransactionOrigin.fromCode(transaction.origin).givesBack
        allowed.copy(fullEdit = allowed.fullEdit && manual, reclassify = allowed.reclassify && !back)
    }

    /** Records an income, an expense, a transfer or a cash advance. */
    suspend fun record(input: TransactionInput): RuleResult<String> = online.throughJoint(db, { input.accounts() }) { recordHere(input) }

    /**
     * BR-TRX-033: a transfer and what the bank charged for it, both or none. The cost is an expense of its own on the
     * source account, in the category of fees, recorded first: so the transfer stays the latest of its accounts and
     * can still be corrected (BR-TRX-009). Answers with the transfer and the cost, in the order they are taken back.
     */
    suspend fun recordTransfer(input: TransactionInput, costMinor: Long): RuleResult<List<String>> {
        val cost = TransactionInput(
            type = TransactionType.EXPENSE, amountMinor = costMinor, accountId = input.sourceAccountId, occurredOn = input.occurredOn,
            categoryId = db.ledger().feesCategory(), note = input.note,
            paymentMethod = if (input.sourceAccountId?.let { db.ledger().account(it) }?.type == AccountType.CREDIT_CARD.code) PaymentMethod.CREDIT_CARD else PaymentMethod.BANK_TRANSFER,
        )
        // A transfer that is refused undoes its cost: nothing of it was recorded nor queued.
        val done = change {
            for (part in listOf(cost, input)) (record(part) as? RuleResult.Rejected)?.let { throw Rejection(it) }
            input.id
        }
        return when (done) { is RuleResult.Rejected -> done; is RuleResult.Ok -> RuleResult.ok(listOf(input.id, cost.id)) }
    }

    private suspend fun recordHere(input: TransactionInput): RuleResult<String> = change { now ->
        db.ledger().checkEnabled(input.accountId, input.sourceAccountId, input.destinationAccountId).orStop()
        val prepared = prepare(input)
        // BR-XCT-007: never earlier than the latest transaction of an affected account, even if the device
        // clock went back; the order of recording stays the order by time (BR-TRX-009).
        val time = writer.notBeforeLatest(now, prepared.deltas.keys)
        val recordedAt = time.instant.toEpochMilli()
        val entity = entity(input, prepared, recordedAt, time.zone, version = 0).let { it.copy(debitCardId = db.cards().debitCard(input.debitCardId, it.accountId, it.paymentMethod)) }
        db.ledger().insertTransaction(entity)
        pocketIncome.share(input.id, recordedAt, before = null, after = AccountIncome.of(entity))
        writer.replaceEffects(input.id, recordedAt, emptyMap(), prepared.deltas)
        replaceTags(input.id, prepared.draft.tagIds)
        replaceOperatingCosts(input.id, prepared.draft.operatingCosts)
        schedules.replaceForTransaction(entity)
        outbox.enqueue("RecordTransaction", input.id, payload(entity, prepared.draft.tagIds, prepared.draft.operatingCosts), time)
        input.id
    }

    /** FR-TRX-025: every field except the time, only while it is the latest of every account it affects. */
    suspend fun edit(input: TransactionInput): RuleResult<String> =
        online.throughJoint(db, { accountsOf(input.id) + input.accounts() }) { editHere(input) }

    private suspend fun editHere(input: TransactionInput): RuleResult<String> = change { now ->
        val current = stored(input.id)
        requireManual(current)
        val old = db.ledger().activeEntries(input.id).associate { it.accountId to it.deltaMinor }
        writer.requireLatest(input.id, old.keys)
        val prepared = prepare(input)
        requireParts(current, prepared.draft.type, prepared.draft.amountMinor, prepared.currency(input))
        // BR-TRX-012: it moves to an account only if it would also be the latest there.
        db.ledger().checkEnabled(*(prepared.deltas.keys - old.keys).toTypedArray()).orStop()
        for (accountId in prepared.deltas.keys - old.keys) {
            if (db.ledger().hasNewerEntry(accountId, current.recordedAt)) stop("BR-TRX-012", "the account has newer transactions")
        }
        val entity = entity(input, prepared, current.recordedAt, current.recordedZone, current.version).let { edited ->
            // BR-CUR-002: the rate of its date stays while it is in the same currency; one that only gave back what was typed does not.
            val kept = current.localRate.takeIf { current.currency == edited.currency && current.originalCurrency == null && current.occurredOn == edited.occurredOn }
            edited.copy(
                localRate = edited.localRate ?: kept, origin = current.origin, originRef = current.originRef,
                debitCardId = db.cards().debitCard(input.debitCardId, edited.accountId, edited.paymentMethod, kept = current.debitCardId.takeIf { edited.accountId == current.accountId }),
                // DEC-152: another period is a warranty set now; the same one keeps its reminders.
                warrantySetAt = if (edited.warrantyMonths == current.warrantyMonths) current.warrantySetAt else edited.warrantyMonths?.let { now.instant.toEpochMilli() },
            )
        }
        pocketIncome.share(input.id, now.instant.toEpochMilli(), before = AccountIncome.of(current), after = AccountIncome.of(entity))
        writer.replaceEffects(input.id, current.recordedAt, old, prepared.deltas)
        db.ledger().updateTransaction(entity)
        replaceTags(input.id, prepared.draft.tagIds)
        replaceOperatingCosts(input.id, prepared.draft.operatingCosts)
        // BR-ACC-013: only what its installments are made of calculates them again.
        if (entity.hasPlanOf(current)) schedules.renameForTransaction(entity) else schedules.replaceForTransaction(entity)
        // BR-XCT-005: a recording the server rejected is corrected where it waits, ready to be retried.
        val payload = payload(entity, prepared.draft.tagIds, prepared.draft.operatingCosts)
        if (outbox.amendRejected("RecordTransaction", input.id, payload)) pocketIncome.asOne(input.id) else outbox.enqueue("EditTransaction", input.id, payload, now)
        input.id
    }

    /** Whether everything the installments of a movement are made of is as it was in [before], so they stay: the user may have put it in them another day (BR-ACC-041). */
    private fun TransactionEntity.hasPlanOf(before: TransactionEntity) = type == before.type && (accountId ?: sourceAccountId) == (before.accountId ?: before.sourceAccountId) &&
        amountMinor == before.amountMinor && installments == before.installments && interestFree == before.interestFree && interestInOne == before.interestInOne && occurredOn == before.occurredOn

    /** BR-GRP-006: what others owe of the expense, or were asked for, still fits in it. */
    private suspend fun requireParts(current: TransactionEntity, type: TransactionType, amountMinor: Long, currency: String) {
        val others = db.debts().partsOf(current.id).sumOf { it.sharedMinor ?: 0 } + db.groups().pendingSharesOf(current.id).filter { it.userId != db.profile().myId() }.sumOf { it.amountMinor }
        if (others == 0L) return
        if (type == TransactionType.EXPENSE && currency == current.currency) SharedExpenses.checkFits(amountMinor, others).orStop() else SharedExpenses.checkRemove(others).orStop()
    }

    /** FR-TRX-026: note, category and tags of any transaction; balances never change. */
    suspend fun reclassify(id: String, note: String?, categoryId: String?, tagIds: List<String>): RuleResult<String> =
        online.throughJoint(db, { accountsOf(id) }) { reclassifyHere(id, note, categoryId, tagIds) }

    private suspend fun reclassifyHere(id: String, note: String?, categoryId: String?, tagIds: List<String>): RuleResult<String> = change { now ->
        val current = stored(id)
        if (TransactionOrigin.fromCode(current.origin).givesBack) stop(Refunds.RULE, "follows")
        val type = TransactionType.fromCode(current.type)
        val categoryType = categoryId?.let { (db.ledger().category(it) ?: stop("BR-XCT-008", "the category no longer exists")).typeIn(type) }
        val wanted = tagIds.distinct()
        if (wanted.isNotEmpty() && db.ledger().tagsFound(wanted) != wanted.size) stop("BR-XCT-008", "a tag no longer exists")
        val (cleanNote, tags) = Transactions.checkReclassification(type, categoryType, note, tagIds, TransactionOrigin.fromCode(current.origin)).orStop()
        val changed = current.copy(note = cleanNote, categoryId = categoryId, syncState = SyncState.PENDING)
        db.ledger().updateTransaction(changed)
        replaceTags(id, tags)
        db.ledger().refundsOf(id).forEach { db.ledger().updateTransaction(it.copy(note = cleanNote, categoryId = categoryId)) }
        schedules.renameForTransaction(changed)
        outbox.enqueue(
            "ReclassifyTransaction", id,
            buildJsonObject {
                put("id", id)
                put("note", cleanNote)
                put("categoryId", categoryId)
                putJsonArray("tagIds") { tags.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
            },
            now,
        )
        id
    }

    /** FR-TRX-027: soft delete, only while it is the latest of every account it affects. */
    suspend fun delete(id: String): RuleResult<String> =
        online.throughJoint(db, { db.ledger().transaction(id)?.let { deletedWith(it) }.orEmpty().flatMap { it.accounts() } }) { deleteHere(id) }

    private suspend fun deleteHere(id: String): RuleResult<String> = change { now ->
        val current = stored(id)
        if (current.origin == TransactionOrigin.INSTALLMENT.code) {
            // A payment ahead of one plan is alone; what pays an installment, or a whole card, goes together.
            if (current.originRef == null) deletePrepayment(current) else deleteTogether(deletedWith(current))
            outbox.enqueue("DeleteTransaction", id, buildJsonObject { put("id", id) }, now)
            return@change id
        }
        if (TransactionOrigin.fromCode(current.origin).givesBack || current.origin == TransactionOrigin.CARD_CASHBACK.code) {
            deletePrepayment(current)
            current.originRef?.let { db.ledger().transaction(it) }?.let { db.ledger().updateTransaction(it.copy(refundedMinor = it.refundedMinor - current.amountMinor)) }
            outbox.enqueue("DeleteTransaction", id, buildJsonObject { put("id", id) }, now)
            return@change id
        }
        requireManual(current)
        val old = db.ledger().activeEntries(id).associate { it.accountId to it.deltaMinor }
        writer.requireLatest(id, old.keys)
        SharedExpenses.checkRemove(db.debts().partsOf(id).sumOf { it.sharedMinor ?: 0 }).orStop()
        pocketIncome.share(id, now.instant.toEpochMilli(), before = AccountIncome.of(current), after = null)
        writer.replaceEffects(id, current.recordedAt, old, emptyMap())
        db.ledger().updateTransaction(current.copy(deleted = true, syncState = SyncState.PENDING))
        // BR-PLN-011: the planned payment of its plan disappears with the purchase.
        schedules.removeForTransaction(id)
        // FR-PLN-005: the occurrence it confirmed is pending again.
        pendingInstallments.giveBack(current)
        outbox.enqueue("DeleteTransaction", id, buildJsonObject { put("id", id) }, now)
        id
    }

    /**
     * DEC-172, BR-DBT-015: the principal repays the bank loan from the paying account (a debt record, its
     * movement of origin debt), the interest is an expense in "Loans, interest" and its insurance another one in
     * "Insurance" (BR-DBT-021); all or none.
     */
    private suspend fun confirmLoanInstallment(
        now: com.yourfinanceapp.app.core.time.RecordedTime, occurrence: com.yourfinanceapp.app.core.db.OccurrenceEntity, principal: Long,
        loan: com.yourfinanceapp.app.core.db.DebtEntity, paying: com.yourfinanceapp.app.core.db.AccountEntity, categoryId: String?,
    ): String {
        if (paying.currency != loan.currency) stop("BR-DBT-003", "currency")
        val next = Debts.applyRecord(DebtState(loan.outstandingMinor, DebtStatus.fromCode(loan.status)), DebtAction.REPAY, principal).orStop()
        val time = writer.notBeforeLatest(now, listOf(paying.id))
        val recordedAt = time.instant.toEpochMilli()
        val recordId = java.util.UUID.randomUUID().toString()
        val interestId = java.util.UUID.randomUUID().toString()
        val insuranceId = java.util.UUID.randomUUID().toString()
        val occurrenceId = occurrence.id
        db.ledger().insertTransaction(
            TransactionEntity(
                id = recordId, type = "expense", amountMinor = principal, currency = paying.currency, accountId = paying.id, counterpartyId = loan.counterpartyId,
                paymentMethod = null, origin = TransactionOrigin.DEBT.code, originRef = loan.id, recordedAt = recordedAt, recordedZone = time.zone,
            ),
        )
        writer.replaceEffects(recordId, recordedAt, emptyMap(), mapOf(paying.id to -principal))
        db.debts().upsertRecord(com.yourfinanceapp.app.core.db.DebtRecordEntity(recordId, loan.id, DebtAction.REPAY.code, paying.id, principal, null, recordId, recordedAt))
        db.debts().upsert(loan.copy(outstandingMinor = next.outstandingMinor, status = next.status.code))
        suspend fun charge(id: String, amountMinor: Long, category: String?) {
            val expense = TransactionInput(
                id = id, type = TransactionType.EXPENSE, amountMinor = amountMinor, accountId = paying.id, categoryId = category,
                paymentMethod = Transactions.paymentMethods(TransactionType.EXPENSE, AccountType.fromCode(paying.type)).let { m -> m.firstOrNull { it == PaymentMethod.BANK_TRANSFER } ?: m.first() },
            )
            val prepared = prepare(expense)
            db.ledger().insertTransaction(entity(expense, prepared, recordedAt, time.zone, version = 0).copy(origin = TransactionOrigin.INSTALLMENT.code, originRef = occurrenceId))
            writer.replaceEffects(id, recordedAt, emptyMap(), prepared.deltas)
        }
        val interest = occurrence.interestMinor ?: 0
        if (interest > 0) charge(interestId, interest, categoryId ?: db.ledger().categoryIdByKey(InstallmentSchedules.INTEREST_CATEGORY))
        if (occurrence.insuranceMinor > 0) charge(insuranceId, occurrence.insuranceMinor, db.ledger().categoryIdByKey(InstallmentSchedules.INSURANCE_CATEGORY))
        db.plans().occurrence(occurrenceId)?.let { db.plans().upsertOccurrence(it.copy(state = "confirmed", transactionId = recordId)) }
        outbox.enqueue(
            "ConfirmOccurrence", occurrenceId,
            buildJsonObject {
                put("occurrenceId", occurrenceId)
                put("payingAccountId", paying.id)
                put("transferId", recordId)
                put("interestId", interestId)
                if (occurrence.insuranceMinor > 0) put("insuranceId", insuranceId)
            },
            time,
        )
        return occurrenceId
    }

    /**
     * FR-PLN-005 for an installment (BR-ACC-016): the principal is a transfer from the paying account to
     * the debt account and the interest an expense of the paying account in "Loans, interest". Both are
     * checked as any transaction (BR-PLN-007) and written together, or nothing is.
     */
    suspend fun confirmInstallment(
        occurrenceId: String,
        payingAccountId: String,
        paidPrincipalMinor: Long? = null,
        paidInterestMinor: Long? = null,
    ): RuleResult<String> = online.throughJoint(db, { listOf(payingAccountId, plannedAccount(occurrenceId)) }) {
        confirmInstallmentHere(occurrenceId, payingAccountId, paidPrincipalMinor, paidInterestMinor)
    }

    private suspend fun confirmInstallmentHere(
        occurrenceId: String, payingAccountId: String, paidPrincipalMinor: Long?, paidInterestMinor: Long?,
    ): RuleResult<String> = change { now ->
        val occurrence = db.plans().occurrence(occurrenceId) ?: stop("BR-XCT-008", "the occurrence no longer exists")
        val payment = db.plans().payment(occurrence.plannedPaymentId) ?: stop("BR-XCT-008", "the planned payment no longer exists")
        val principal = occurrence.principalMinor
        if (occurrence.state != "pending" || principal == null || payment.installmentPlanId == null) stop("FR-PLN-005", "the occurrence is not pending")
        val paying = db.ledger().account(payingAccountId) ?: stop("BR-XCT-008", "the account no longer exists")
        db.ledger().checkEnabled(payingAccountId).orStop()
        // DEC-172: an installment of a bank loan repays the loan and pays its interest.
        val loan = pendingInstallments.loanOf(payment)
        if (loan != null) return@change confirmLoanInstallment(now, occurrence, principal, loan, paying, payment.categoryId)
        // BR-PLN-010: in another currency the caller gives the converted amounts, proposed with the current rate.
        val sameCurrency = paying.currency == payment.currency
        val paid = InstallmentPayment.amounts(sameCurrency, principal, occurrence.interestMinor ?: 0, paidPrincipalMinor, paidInterestMinor).orStop()
        val time = writer.notBeforeLatest(now, listOf(payingAccountId, payment.accountId))
        val recordedAt = time.instant.toEpochMilli()

        suspend fun write(input: TransactionInput) {
            val prepared = prepare(input)
            val row = entity(input, prepared, recordedAt, time.zone, version = 0).copy(origin = TransactionOrigin.INSTALLMENT.code, originRef = occurrenceId)
            db.ledger().insertTransaction(row)
            writer.replaceEffects(input.id, recordedAt, emptyMap(), prepared.deltas)
        }

        val transfer = TransactionInput(
            type = TransactionType.TRANSFER, amountMinor = paid.principalMinor, sourceAccountId = payingAccountId,
            destinationAccountId = payment.accountId, destinationAmountMinor = principal.takeIf { !sameCurrency },
            paymentMethod = PaymentMethod.BANK_TRANSFER,
        )
        // BR-ACC-029: after paying everything ahead, only interest that was already owed can be left.
        val repays = principal > 0
        if (repays) write(transfer)
        val interest = TransactionInput(
            type = TransactionType.EXPENSE, amountMinor = paid.interestMinor, accountId = payingAccountId,
            categoryId = payment.categoryId ?: db.ledger().categoryIdByKey(InstallmentSchedules.INTEREST_CATEGORY),
            paymentMethod = Transactions.paymentMethods(TransactionType.EXPENSE, AccountType.fromCode(paying.type))
                .let { methods -> methods.firstOrNull { it == PaymentMethod.BANK_TRANSFER } ?: methods.first() },
            original = OriginalAmount.of(occurrence.interestMinor, payment.currency),
        )
        if (interest.amountMinor > 0) write(interest)

        // BR-PLN-010: the rate of the interest paid in another currency; the transfer keeps its own.
        val interestRate = if (!sameCurrency && paid.interestMinor > 0) Conversion.effectiveRate(paid.interestMinor, occurrence.interestMinor!!).toPlainString() else null
        db.plans().upsertOccurrence(occurrence.copy(state = "confirmed", transactionId = if (repays) transfer.id else interest.id, effectiveRate = interestRate))
        outbox.enqueue(
            "ConfirmOccurrence", occurrenceId,
            buildJsonObject {
                put("occurrenceId", occurrenceId)
                put("payingAccountId", payingAccountId)
                put("transferId", transfer.id)
                put("interestId", interest.id)
                if (!sameCurrency) {
                    put("paidPrincipalMinor", paid.principalMinor)
                    put("paidInterestMinor", paid.interestMinor)
                }
            },
            time,
        )
        occurrenceId
    }

    /**
     * FR-ACC-042: a credit card is paid whole, and what is beyond what it asks for lowers its debt (BR-ACC-044), exactly as the
     * server does. It is recorded as one transfer to the card and one expense for the interest, and another one for late
     * interest, all or nothing, and deleted together (BR-ACC-045). Answers with the first of them.
     */
    suspend fun payCard(input: CardPaymentInput): RuleResult<String> = online.throughJoint(db, { listOf(input.payingAccountId, input.cardId) }) { payCardHere(input) }

    private suspend fun payCardHere(input: CardPaymentInput): RuleResult<String> = change { now ->
        val card = db.ledger().account(input.cardId) ?: stop("BR-XCT-008", "the account no longer exists")
        val paying = db.ledger().account(input.payingAccountId) ?: stop("BR-XCT-008", "the account no longer exists")
        db.ledger().checkEnabled(paying.id, card.id).orStop()
        if (AccountType.fromCode(paying.type).isDebt) stop(CardPayments.RECORDING, "paying_account")
        val time = writer.notBeforeLatest(now, listOf(paying.id, card.id))
        val recordedAt = time.instant.toEpochMilli()
        val zone = ZoneId.of(time.zone)
        val book = CardBooks(db).of(card, time.instant.atZone(zone).toLocalDate(), zone) ?: stop(CardPayments.RULE, "credit_card_only")
        // Something changed since the user saw it: what they accepted would not be what is recorded.
        if (book.payments.firstOrNull()?.amountMinor != input.askedMinor) stop(CardPayments.RULE, "changed")
        val paid = CardPayments.pay(book, input.said).orStop()
        val sameCurrency = paying.currency == card.currency
        val owedInterest = paid.interestMinor + paid.lateInterestMinor
        val out = InstallmentPayment.amounts(sameCurrency, paid.transferMinor, owedInterest, input.paidTransferMinor, input.paidInterestMinor).orStop()
        val lateOut = paid.lateOf(out.interestMinor)
        // What of the late interest has no amount of its own in the other currency is part of the interest.
        val late = if (lateOut > 0) paid.lateInterestMinor else 0

        val id = UUID.randomUUID().toString()
        fun interest(id: String, account: AccountEntity, amountMinor: Long, owedMinor: Long, categoryId: String?) = TransactionInput(
            id = id, type = TransactionType.EXPENSE, amountMinor = amountMinor, accountId = account.id, categoryId = categoryId,
            paymentMethod = Transactions.paymentMethods(TransactionType.EXPENSE, AccountType.fromCode(account.type)).let { methods -> methods.firstOrNull { it == PaymentMethod.BANK_TRANSFER } ?: methods.first() },
            original = OriginalAmount.of(owedMinor, card.currency),
        )
        val category = db.ledger().categoryIdByKey(InstallmentSchedules.INTEREST_CATEGORY)
        val movements = listOfNotNull(
            TransactionInput(
                id = CardPaymentIds.transfer(id), type = TransactionType.TRANSFER, amountMinor = out.principalMinor, sourceAccountId = paying.id, destinationAccountId = card.id,
                destinationAmountMinor = paid.transferMinor.takeIf { !sameCurrency }, paymentMethod = PaymentMethod.BANK_TRANSFER,
            ).takeIf { paid.transferMinor > 0 },
            interest(CardPaymentIds.interest(id), paying, out.interestMinor - lateOut, owedInterest - late, category).takeIf { out.interestMinor > lateOut },
            interest(CardPaymentIds.lateInterest(id), paying, lateOut, late, category).takeIf { lateOut > 0 },
            interest(CardPaymentIds.cardInterest(id), card, paid.cardInterestMinor, paid.cardInterestMinor, category).takeIf { paid.cardInterestMinor > 0 },
        )
        val first = movements.first().id
        // BR-PLN-010: the rate of the interest paid in another currency; the transfer keeps its own.
        val interestRate = if (!sameCurrency && out.interestMinor > 0) Conversion.effectiveRate(out.interestMinor, owedInterest).toPlainString() else null
        val kept = PrepaidPlan.encode(
            paid.charges.flatMap { pendingInstallments.pay(it, first, interestRate) } +
                listOfNotNull(
                    PrepaidPlan.aside(card.id, paid.asideMinor), paid.unpaid?.let { PrepaidPlan.unpaid(card.id, it.on, it.amountMinor) },
                    PrepaidPlan.said(card.id, card.statement?.on, paid.said.moreInterestMinor, paid.said.lateInterestMinor),
                ),
        )
        for (movement in movements) {
            val prepared = prepare(movement)
            db.ledger().insertTransaction(
                entity(movement, prepared, recordedAt, time.zone, version = 0).copy(origin = TransactionOrigin.INSTALLMENT.code, originRef = id, prepaidPlan = kept.takeIf { movement.id == first }),
            )
            writer.replaceEffects(movement.id, recordedAt, emptyMap(), prepared.deltas)
        }
        outbox.enqueue(
            "PayCard", id,
            buildJsonObject {
                put("id", id)
                put("accountId", card.id)
                put("payingAccountId", paying.id)
                put("amountMinor", input.said.amountMinor)
                put("askedMinor", input.askedMinor)
                put("mode", input.said.mode.code)
                put("first", input.said.first)
                input.said.billed?.let {
                    put("moreInterestMinor", it.moreInterestMinor)
                    put("lateInterestMinor", it.lateInterestMinor)
                    put("interestOnly", it.interestOnly)
                }
                if (!sameCurrency) {
                    put("paidTransferMinor", out.principalMinor)
                    put("paidInterestMinor", out.interestMinor)
                }
            },
            time,
        )
        first
    }

    // ---- money that comes back (FR-TRX-031) ----

    /** What [Refunds] needs to know of the expense [id]; null when it is not the user's. */
    suspend fun refundable(id: String): RefundableExpense? {
        val expense = db.ledger().transaction(id)?.takeIf { !it.deleted && it.recordedBy == null && it.authorKnown } ?: return null
        val others = db.debts().partsOf(id).isNotEmpty() || db.groups().pendingSharesOf(id).any { it.userId != db.profile().myId() }
        return RefundableExpense(TransactionType.fromCode(expense.type), TransactionOrigin.fromCode(expense.origin), expense.categoryId != null, expense.amountMinor, expense.refundedMinor, others)
    }

    /** FR-ACC-037: the expense [expenseId] of a credit card, to see what money that comes back of it does to the card; null when it is of another account. */
    suspend fun refunding(expenseId: String): CardExpense? = clock.now().let { now -> ZoneId.of(now.zone).let { zone -> CardBooks(db).expense(expenseId, now.instant.atZone(zone).toLocalDate(), zone) } }

    /**
     * FR-TRX-031, BR-TRX-031: [amountMinor] of the expense [expenseId] returns to its account now, as the newest transaction
     * there, and the debts of a credit card go down, exactly as the server does.
     */
    suspend fun refund(expenseId: String, amountMinor: Long, cashback: Boolean = false): RuleResult<String> =
        online.throughJoint(db, { accountsOf(expenseId) }) { refundHere(expenseId, amountMinor, cashback) }

    private suspend fun refundHere(expenseId: String, amountMinor: Long, cashback: Boolean): RuleResult<String> = change { now ->
        val expense = stored(expenseId)
        Refunds.check(refundable(expenseId) ?: stop("BR-XCT-008", "the transaction no longer exists"), amountMinor).orStop()
        val account = db.ledger().account(expense.accountId!!) ?: stop("BR-XCT-008", "the account no longer exists")
        db.ledger().checkEnabled(account.id).orStop()
        // The newest of its account in the order of recording: the expense stops being the latest (BR-TRX-009).
        val time = writer.notBeforeLatest(now, listOf(account.id))
        val recordedAt = time.instant.toEpochMilli()
        val id = UUID.randomUUID().toString()
        val zone = ZoneId.of(time.zone)
        val refund = CardBooks(db).expense(expenseId, time.instant.atZone(zone).toLocalDate(), zone)?.back(amountMinor)?.orStop()
        val shown = refund?.charges.orEmpty().associate { it.id to db.plans().payment(it.id)!!.amountMinor }
        db.ledger().insertTransaction(
            TransactionEntity(
                id = id, type = TransactionType.INCOME.code, amountMinor = amountMinor, currency = expense.currency, accountId = account.id, categoryId = expense.categoryId, note = expense.note,
                paymentMethod = Refunds.method(AccountType.fromCode(account.type)).code, origin = (if (cashback) TransactionOrigin.CASHBACK else TransactionOrigin.REFUND).code, originRef = expenseId,
                recordedAt = recordedAt, recordedZone = time.zone, prepaidPlan = refund?.kept(account.id, shown),
            ),
        )
        writer.replaceEffects(id, recordedAt, emptyMap(), mapOf(account.id to amountMinor))
        db.ledger().updateTransaction(expense.copy(refundedMinor = expense.refundedMinor + amountMinor))
        for (charge in refund?.charges.orEmpty()) pendingInstallments.replace(charge.id, charge.left.firstOrNull()?.amountMinor ?: shown.getValue(charge.id), charge.left)
        outbox.enqueue(
            "RefundExpense", id,
            buildJsonObject {
                put("id", id)
                put("expenseId", expenseId)
                put("amountMinor", amountMinor)
                put("cashback", cashback)
            },
            time,
        )
        id
    }

    /** FR-TRX-034, BR-TRX-034: what the bank credits to the card [accountId] for its purchases, as its newest transaction, exactly as the server does. */
    suspend fun cardCashback(accountId: String, amountMinor: Long): RuleResult<String> =
        online.throughJoint(db, { listOf(accountId) }) { cardCashbackHere(accountId, amountMinor) }

    private suspend fun cardCashbackHere(accountId: String, amountMinor: Long): RuleResult<String> = change { now ->
        val card = db.ledger().account(accountId) ?: stop("BR-XCT-008", "the account no longer exists")
        db.ledger().checkEnabled(card.id).orStop()
        CardCashback.check(AccountType.fromCode(card.type), amountMinor).orStop()
        val time = writer.notBeforeLatest(now, listOf(card.id))
        val recordedAt = time.instant.toEpochMilli()
        val id = UUID.randomUUID().toString()
        db.ledger().insertTransaction(
            TransactionEntity(
                id = id, type = TransactionType.INCOME.code, amountMinor = amountMinor, currency = card.currency, accountId = card.id,
                categoryId = db.ledger().categoryIdByKey(CardCashback.CATEGORY) ?: stop("BR-XCT-008", "the category no longer exists"),
                paymentMethod = Refunds.method(AccountType.CREDIT_CARD).code, origin = TransactionOrigin.CARD_CASHBACK.code, recordedAt = recordedAt, recordedZone = time.zone,
            ),
        )
        writer.replaceEffects(id, recordedAt, emptyMap(), mapOf(card.id to amountMinor))
        outbox.enqueue("RecordCardCashback", id, buildJsonObject { put("id", id); put("accountId", card.id); put("amountMinor", amountMinor) }, time)
        id
    }

    /** BR-ACC-029: a payment ahead goes while it is the latest of both accounts, and the installments it replaced return. */
    private suspend fun deletePrepayment(current: TransactionEntity) {
        val old = db.ledger().activeEntries(current.id).associate { it.accountId to it.deltaMinor }
        writer.requireLatest(current.id, old.keys)
        writer.replaceEffects(current.id, current.recordedAt, old, emptyMap())
        db.ledger().updateTransaction(current.copy(deleted = true, syncState = SyncState.PENDING))
        pendingInstallments.giveBack(current)
    }

    /**
     * FR-ACC-024, BR-ACC-029: pays installments of [paymentId] ahead. [amountMinor], in the currency of the debt, goes
     * whole to it, as a transfer to its account or a repayment of the bank loan; what is pending is calculated again,
     * with fewer installments or lower ones. [paidMinor] is what leaves an account in another currency.
     */
    suspend fun prepayInstallments(paymentId: String, payingAccountId: String, amountMinor: Long, mode: PrepayMode, paidMinor: Long? = null): RuleResult<String> =
        online.throughJoint(db, { listOf(payingAccountId, db.plans().payment(paymentId)?.accountId) }) { prepayHere(paymentId, payingAccountId, amountMinor, mode, paidMinor) }

    private suspend fun prepayHere(paymentId: String, payingAccountId: String, amountMinor: Long, mode: PrepayMode, paidMinor: Long?): RuleResult<String> = change { now ->
        val payment = db.plans().payment(paymentId) ?: stop("BR-XCT-008", "the planned payment no longer exists")
        val paying = db.ledger().account(payingAccountId) ?: stop("BR-XCT-008", "the account no longer exists")
        val pending = pendingInstallments.of(paymentId)
        db.ledger().checkEnabled(payingAccountId).orStop()
        Prepayment.check(pending, amountMinor, now.instant.atZone(ZoneId.of(now.zone)).toLocalDate()).orStop()
        val terms = payment.terms ?: stop(Prepayment.RULE, "not_downloaded")
        val loan = pendingInstallments.loanOf(payment)
        val id = UUID.randomUUID().toString()
        val replaced = PrepaidPlan(paymentId, payment.amountMinor, pending).encode()
        val sameCurrency = paying.currency == payment.currency
        val time = if (loan != null) {
            if (!sameCurrency) stop("BR-DBT-003", "currency")
            val next = Debts.applyRecord(DebtState(loan.outstandingMinor, DebtStatus.fromCode(loan.status)), DebtAction.REPAY, amountMinor).orStop()
            val time = writer.notBeforeLatest(now, listOf(paying.id))
            val recordedAt = time.instant.toEpochMilli()
            db.ledger().insertTransaction(
                TransactionEntity(
                    id = id, type = "expense", amountMinor = amountMinor, currency = paying.currency, accountId = paying.id, counterpartyId = loan.counterpartyId,
                    paymentMethod = null, origin = TransactionOrigin.DEBT.code, originRef = loan.id, recordedAt = recordedAt, recordedZone = time.zone, prepaidPlan = replaced,
                ),
            )
            writer.replaceEffects(id, recordedAt, emptyMap(), mapOf(paying.id to -amountMinor))
            db.debts().upsertRecord(com.yourfinanceapp.app.core.db.DebtRecordEntity(id, loan.id, DebtAction.REPAY.code, paying.id, amountMinor, null, id, recordedAt))
            db.debts().upsert(loan.copy(outstandingMinor = next.outstandingMinor, status = next.status.code))
            time
        } else {
            val paid = InstallmentPayment.amounts(sameCurrency, amountMinor, 0, paidMinor, null).orStop()
            val transfer = TransactionInput(
                id = id, type = TransactionType.TRANSFER, amountMinor = paid.principalMinor, sourceAccountId = paying.id, destinationAccountId = payment.accountId,
                destinationAmountMinor = amountMinor.takeIf { !sameCurrency }, paymentMethod = PaymentMethod.BANK_TRANSFER,
            )
            val prepared = prepare(transfer)
            val time = writer.notBeforeLatest(now, listOf(paying.id, payment.accountId))
            val recordedAt = time.instant.toEpochMilli()
            db.ledger().insertTransaction(entity(transfer, prepared, recordedAt, time.zone, version = 0).copy(origin = TransactionOrigin.INSTALLMENT.code, prepaidPlan = replaced))
            writer.replaceEffects(id, recordedAt, emptyMap(), prepared.deltas)
            time
        }
        val left = Prepayment.apply(pending, amountMinor, mode, terms).installments
        pendingInstallments.replace(paymentId, left.firstOrNull()?.amountMinor ?: payment.amountMinor, left)
        outbox.enqueue(
            "PrepayOccurrences", id,
            buildJsonObject {
                put("plannedPaymentId", paymentId)
                put("transactionId", id)
                put("payingAccountId", paying.id)
                put("amountMinor", amountMinor)
                put("mode", mode.code)
                if (!sameCurrency) put("paidMinor", paidMinor)
            },
            time,
        )
        id
    }

    /**
     * BR-PLN-013, BR-ACC-045: [recorded], what paying an installment or a whole credit card recorded, in that order, is deleted
     * together, while together it is the latest of every account it affects; the installments that it paid are pending again.
     */
    private suspend fun deleteTogether(recorded: List<TransactionEntity>) {
        val effects = recorded.associate { t -> t.id to db.ledger().activeEntries(t.id).associate { it.accountId to it.deltaMinor } }
        val entries = effects.values.flatMap { it.keys }.distinct().associateWith { accountId ->
            db.ledger().entries(accountId).map { LedgerEntry(accountId, it.sequence, it.transactionId, it.deleted) }
        }
        LatestTransaction.checkGroupDelete(recorded.map { it.id }.toSet(), entries).orStop()
        for (transaction in recorded.reversed()) {
            writer.replaceEffects(transaction.id, transaction.recordedAt, effects.getValue(transaction.id), emptyMap())
            db.ledger().updateTransaction(transaction.copy(deleted = true, syncState = SyncState.PENDING))
            pendingInstallments.giveBack(transaction)
            // BR-DBT-015: the principal of a bank loan is owed again.
            val record = db.debts().recordOf(transaction.id) ?: continue
            val debt = db.debts().debt(record.debtId) ?: continue
            db.debts().deleteRecord(record.id)
            val before = Debts.revertRecord(DebtState(debt.outstandingMinor, DebtStatus.fromCode(debt.status)), DebtAction.fromCode(record.action), record.amountMinor)
            db.debts().upsert(debt.copy(outstandingMinor = before.outstandingMinor, status = before.status.code))
        }
    }

    /**
     * FR-PLN-005: records the planned income, expense or transfer now (BR-TRX-007) with every rule of a new
     * transaction (BR-PLN-007) and origin "planned payment" (BR-TRX-015). [amountMinor] is in the account's
     * currency: optional in the planned currency, required in another one (BR-PLN-010). The horizon of
     * occurrences is completed (ADR-0024).
     */
    suspend fun confirmPlanned(
        occurrenceId: String, amountMinor: Long? = null, plannedMinor: Long? = null, from: String? = null, method: PaymentMethod? = null, arrivesMinor: Long? = null, debitCardId: String? = null,
    ): RuleResult<String> = online.throughJoint(db, { listOf(from ?: plannedAccount(occurrenceId), plannedDestination(occurrenceId)) }) {
        confirmPlannedHere(occurrenceId, amountMinor, plannedMinor, from, method, arrivesMinor, debitCardId)
    }

    private suspend fun plannedDestination(occurrenceId: String): String? =
        db.plans().occurrence(occurrenceId)?.let { db.plans().payment(it.plannedPaymentId) }?.destinationAccountId

    private suspend fun confirmPlannedHere(
        occurrenceId: String, amountMinor: Long?, plannedMinor: Long?, from: String?, method: PaymentMethod?, arrivesMinor: Long?, debitCardId: String?,
    ): RuleResult<String> = change { now ->
        val occurrence = db.plans().occurrence(occurrenceId) ?: stop("BR-XCT-008", "the occurrence no longer exists")
        val payment = db.plans().payment(occurrence.plannedPaymentId) ?: stop("BR-XCT-008", "the planned payment no longer exists")
        if (payment.installmentPlanId != null) stop("BR-ACC-016", "an installment is paid from an account")
        // DEC-126: the payment of a shared fixed expense has its own step, open to every member.
        if (payment.split != null) stop(com.yourfinanceapp.rules.planned.SharedPlans.PAY_RULE, "shared")
        if (occurrence.state != "pending") stop("FR-PLN-005", "the occurrence is not pending")
        val account = db.ledger().account(from ?: payment.accountId) ?: stop("BR-XCT-008", "the account no longer exists")
        db.ledger().checkEnabled(account.id, payment.destinationAccountId).orStop()
        val type = TransactionType.fromCode(payment.type)
        val transfer = type == TransactionType.TRANSFER
        // BR-PLN-018: from another account it is paid in a way that account offers.
        var paidBy = PaymentMethod.fromCode(payment.paymentMethod)
        if (account.id != payment.accountId) {
            val accountType = AccountType.fromCode(account.type)
            PlannedConfirmation.checkAccount(payment.cardId != null, transfer, accountType).orStop()
            paidBy = if (transfer) PlannedConfirmation.transferMethod(accountType, payment.destinationAccountId?.let { db.ledger().account(it) }?.let { AccountType.fromCode(it.type) })
            else method ?: PlannedConfirmation.method(type, accountType, debitCard = db.cards().all().any { it.accountId == account.id && it.name != null }, planned = paidBy)
        }
        val planned = plannedMinor ?: payment.amountMinor
        val amount = PlannedConfirmation.amount(account.currency == payment.currency, planned, amountMinor).orStop()
        val input = TransactionInput(
            type = type, amountMinor = amount.paidMinor, accountId = account.id.takeUnless { transfer },
            sourceAccountId = account.id.takeIf { transfer }, destinationAccountId = payment.destinationAccountId, destinationAmountMinor = arrivesMinor,
            categoryId = payment.categoryId, note = PlannedConfirmation.note(payment.name, payment.description),
            tagIds = db.plans().tagsOf(payment.id), counterpartyId = payment.counterpartyId,
            paymentMethod = paidBy,
            // BR-PLN-010, BR-TRX-027: paid in the account's currency, it keeps the amount in the planned one.
            original = if (transfer) null else OriginalAmount.of(planned, payment.currency),
        )
        val prepared = prepare(input)
        val time = writer.notBeforeLatest(now, prepared.deltas.keys)
        val recordedAt = time.instant.toEpochMilli()
        val row = entity(input, prepared, recordedAt, time.zone, version = 0).let {
            it.copy(origin = TransactionOrigin.PLANNED_PAYMENT.code, originRef = occurrenceId, debitCardId = db.cards().debitCard(debitCardId ?: payment.debitCardId, it.accountId, it.paymentMethod))
        }
        db.ledger().insertTransaction(row)
        // BR-ACC-013: a planned transfer out of a credit card is a cash advance too.
        schedules.replaceForTransaction(row)
        pocketIncome.share(input.id, recordedAt, before = null, after = AccountIncome.of(row))
        writer.replaceEffects(input.id, recordedAt, emptyMap(), prepared.deltas)
        replaceTags(input.id, prepared.draft.tagIds)
        db.plans().upsertOccurrence(occurrence.copy(state = "confirmed", transactionId = input.id, effectiveRate = amount.effectiveRate?.toPlainString()))
        PlannedSchedules(db).extend(payment, time.instant.atZone(ZoneId.of(time.zone)).toLocalDate())
        outbox.enqueue(
            "ConfirmOccurrence", occurrenceId,
            buildJsonObject {
                put("occurrenceId", occurrenceId)
                put("transactionId", input.id)
                put("amountMinor", amount.paidMinor)
                if (account.currency != payment.currency) put("originalAmountMinor", planned)
                if (account.id != payment.accountId) {
                    put("payingAccountId", account.id)
                    put("paymentMethod", prepared.draft.paymentMethod!!.code)
                }
                prepared.draft.destinationAmountMinor?.let { put("destinationAmountMinor", it) }
                debitCardId?.let { put("debitCardId", it) }
            },
            time,
        )
        occurrenceId
    }
}

/** The category of what a bank charges: the one of charges and fees, while the user keeps it, or the first expense one. */
suspend fun com.yourfinanceapp.app.core.db.LedgerDao.feesCategory(): String? =
    categoryIdByKey("financial_expenses_fees") ?: categoryIdByKey("financial_expenses") ?: categories().firstOrNull { it.type == "expense" }?.id
