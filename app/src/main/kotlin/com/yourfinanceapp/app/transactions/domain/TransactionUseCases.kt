package com.yourfinanceapp.app.transactions.domain

import com.yourfinanceapp.app.core.safely
import java.time.ZoneId
import com.yourfinanceapp.rules.planned.PlannedConfirmation
import com.yourfinanceapp.app.planned.domain.PlannedSchedules
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import androidx.room.withTransaction
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.AccountEntryEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.SyncState
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.app.core.db.TransactionTagEntity
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.time.RecordedTime
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.app.planned.domain.InstallmentSchedules
import com.yourfinanceapp.rules.interest.InstallmentPayment
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.currency.Conversion
import com.yourfinanceapp.rules.ledger.AccountLimits
import com.yourfinanceapp.rules.ledger.AccountRole
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.LatestTransaction
import com.yourfinanceapp.rules.ledger.LedgerEntry
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionDraft
import com.yourfinanceapp.rules.ledger.TransactionOrigin
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.ledger.Transactions
import com.yourfinanceapp.rules.text.TextLimits
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.Instant
import java.util.UUID

/** A transaction as the user filled it. There is no date: the system sets it (BR-TRX-007). */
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
) {
    private val schedules = InstallmentSchedules(db, names)

    private class Rejection(val result: RuleResult.Rejected) : RuntimeException()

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

    private class Prepared(val draft: TransactionDraft, val accounts: Map<String, AccountEntity>, val deltas: Map<String, Long>, val product: String?) {
        fun currency(input: TransactionInput): String = accounts.getValue((input.accountId ?: input.sourceAccountId)!!).currency
    }

    private suspend fun prepare(input: TransactionInput): Prepared {
        val transfer = input.type == TransactionType.TRANSFER
        val ids = if (transfer) listOfNotNull(input.sourceAccountId, input.destinationAccountId) else listOfNotNull(input.accountId)
        val accounts = ids.distinct().associateWith { db.ledger().account(it) ?: stop("BR-XCT-008", "the account no longer exists") }
        val account = if (transfer) null else input.accountId?.let(accounts::get)
        val source = if (transfer) input.sourceAccountId?.let(accounts::get) else null
        val destination = if (transfer) input.destinationAccountId?.let(accounts::get) else null
        val categoryType = input.categoryId?.let { id ->
            TransactionType.fromCode((db.ledger().category(id) ?: stop("BR-XCT-008", "the category no longer exists")).type)
        }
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
            ),
        ).orStop()
        // FR-WAR-005: the product is named only on an expense with a warranty.
        val product = TextLimits.checkOptional(input.warrantyProduct, TextLimits.NAME, "FR-WAR-005").orStop()
        if (product != null && draft.warrantyMonths == null) stop("FR-WAR-005", "a product needs a warranty")

        val deltas = Transactions.effects(draft).associate { effect ->
            when (effect.role) {
                AccountRole.ACCOUNT -> account!!.id
                AccountRole.SOURCE -> source!!.id
                AccountRole.DESTINATION -> destination!!.id
            } to effect.deltaMinor
        }
        return Prepared(draft, accounts, deltas, product)
    }

    private fun limits(account: AccountEntity) = AccountLimits(AccountType.fromCode(account.type), account.creditLimitMinor)

    /**
     * Replaces the effect [old] of a transaction with [new] in one operation (BR-TRX-012); every
     * resulting balance respects its account's bound (BR-TRX-008, BR-ACC-004).
     */
    private suspend fun replaceEffects(transactionId: String, recordedAt: Long, old: Map<String, Long>, new: Map<String, Long>) {
        val accounts = (old.keys + new.keys).sorted().associateWith { db.ledger().account(it) ?: stop("BR-XCT-008", "the account no longer exists") }
        val balances = accounts.mapValues { (id, account) ->
            val balance = Math.addExact(Math.subtractExact(account.balanceMinor, old[id] ?: 0L), new[id] ?: 0L)
            if (balance != account.balanceMinor) limits(account).checkBalance(balance).orStop()
            balance
        }
        for ((id, account) in accounts) {
            val balance = balances.getValue(id)
            val newDelta = new[id]
            var lastSequence = account.lastSequence
            when {
                id in old && newDelta != null -> db.ledger().updateEntry(id, transactionId, newDelta, balance)
                id in old -> db.ledger().deleteEntry(id, transactionId)
                else -> {
                    lastSequence += 1
                    db.ledger().insertEntry(AccountEntryEntity(id, lastSequence, transactionId, newDelta!!, balance, recordedAt))
                }
            }
            db.ledger().setBalance(id, balance, lastSequence)
        }
    }

    /** BR-TRX-010: the transaction is the latest of every account it affects. */
    private suspend fun requireLatest(transactionId: String, accountIds: Collection<String>) {
        val latest = accountIds.associateWith { accountId ->
            listOfNotNull(db.ledger().latestEntry(accountId)?.let { LedgerEntry(accountId, it.sequence, it.transactionId) })
        }
        LatestTransaction.checkFullEdit(transactionId, latest).orStop()
    }

    private suspend fun stored(id: String): TransactionEntity =
        db.ledger().transaction(id)?.takeIf { !it.deleted } ?: stop("BR-XCT-008", "the transaction no longer exists")

    /**
     * Transactions created by debts or installments change through those features; those of confirmed
     * planned payments follow the rules of any transaction (BR-TRX-015).
     */
    private fun requireManual(transaction: TransactionEntity) {
        if (transaction.origin != TransactionOrigin.MANUAL.code && transaction.origin != TransactionOrigin.PLANNED_PAYMENT.code) {
            stop("BR-XCT-008", "changed through the feature that created it")
        }
    }

    private suspend fun replaceTags(transactionId: String, tagIds: List<String>) {
        db.ledger().deleteTags(transactionId)
        if (tagIds.isNotEmpty()) db.ledger().insertTags(tagIds.map { TransactionTagEntity(transactionId, it) })
    }

    private fun entity(input: TransactionInput, prepared: Prepared, recordedAt: Long, zone: String, version: Long): TransactionEntity {
        val draft = prepared.draft
        val transfer = draft.type == TransactionType.TRANSFER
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
        )
    }

    /** The payload of `RecordTransaction` and `EditTransaction`: the whole transaction, as stored. */
    private fun payload(t: TransactionEntity, tagIds: List<String>): JsonObject = buildJsonObject {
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
    }

    /** Records an income, an expense, a transfer or a cash advance. */
    suspend fun record(input: TransactionInput): RuleResult<String> = change { now ->
        val prepared = prepare(input)
        // BR-XCT-007: never earlier than the latest transaction of an affected account, even if the device
        // clock went back; the order of recording stays the order by time (BR-TRX-009).
        val time = notBeforeLatest(now, prepared.deltas.keys)
        val recordedAt = time.instant.toEpochMilli()
        val entity = entity(input, prepared, recordedAt, time.zone, version = 0)
        db.ledger().insertTransaction(entity)
        replaceEffects(input.id, recordedAt, emptyMap(), prepared.deltas)
        replaceTags(input.id, prepared.draft.tagIds)
        schedules.replaceForTransaction(entity)
        outbox.enqueue("RecordTransaction", input.id, payload(entity, prepared.draft.tagIds), time)
        input.id
    }

    /** FR-TRX-025: every field except the time, only while it is the latest of every account it affects. */
    suspend fun edit(input: TransactionInput): RuleResult<String> = change { now ->
        val current = stored(input.id)
        requireManual(current)
        val old = db.ledger().activeEntries(input.id).associate { it.accountId to it.deltaMinor }
        requireLatest(input.id, old.keys)
        val prepared = prepare(input)
        // BR-TRX-012: it moves to an account only if it would also be the latest there.
        for (accountId in prepared.deltas.keys - old.keys) {
            if (db.ledger().hasNewerEntry(accountId, current.recordedAt)) stop("BR-TRX-012", "the account has newer transactions")
        }
        replaceEffects(input.id, current.recordedAt, old, prepared.deltas)
        val entity = entity(input, prepared, current.recordedAt, current.recordedZone, current.version)
            .copy(localRate = current.localRate, origin = current.origin, originRef = current.originRef)
        db.ledger().updateTransaction(entity)
        replaceTags(input.id, prepared.draft.tagIds)
        schedules.replaceForTransaction(entity)
        outbox.enqueue("EditTransaction", input.id, payload(entity, prepared.draft.tagIds), now)
        input.id
    }

    /** FR-TRX-026: note, category and tags of any transaction; balances never change. */
    suspend fun reclassify(id: String, note: String?, categoryId: String?, tagIds: List<String>): RuleResult<String> = change { now ->
        val current = stored(id)
        val categoryType = categoryId?.let { TransactionType.fromCode((db.ledger().category(it) ?: stop("BR-XCT-008", "the category no longer exists")).type) }
        val wanted = tagIds.distinct()
        if (wanted.isNotEmpty() && db.ledger().tagsFound(wanted) != wanted.size) stop("BR-XCT-008", "a tag no longer exists")
        val (cleanNote, tags) = Transactions.checkReclassification(TransactionType.fromCode(current.type), categoryType, note, tagIds, TransactionOrigin.fromCode(current.origin)).orStop()
        val changed = current.copy(note = cleanNote, categoryId = categoryId, syncState = SyncState.PENDING)
        db.ledger().updateTransaction(changed)
        replaceTags(id, tags)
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
    suspend fun delete(id: String): RuleResult<String> = change { now ->
        val current = stored(id)
        if (current.origin == TransactionOrigin.INSTALLMENT.code) {
            deleteInstallment(current)
            outbox.enqueue("DeleteTransaction", id, buildJsonObject { put("id", id) }, now)
            return@change id
        }
        requireManual(current)
        val old = db.ledger().activeEntries(id).associate { it.accountId to it.deltaMinor }
        requireLatest(id, old.keys)
        replaceEffects(id, current.recordedAt, old, emptyMap())
        db.ledger().updateTransaction(current.copy(deleted = true, syncState = SyncState.PENDING))
        // BR-PLN-011: the planned payment of its plan disappears with the purchase.
        schedules.removeForTransaction(id)
        // FR-PLN-005: the occurrence it confirmed is pending again.
        db.plans().occurrenceOfTransaction(id)?.let { db.plans().upsertOccurrence(it.copy(state = "pending", transactionId = null, effectiveRate = null)) }
        outbox.enqueue("DeleteTransaction", id, buildJsonObject { put("id", id) }, now)
        id
    }

    /** The recorded time of a new transaction on [accountIds]: never before their latest one (BR-XCT-007). */
    private suspend fun notBeforeLatest(now: RecordedTime, accountIds: Collection<String>): RecordedTime {
        val latest = accountIds.mapNotNull { db.ledger().latestEntry(it)?.recordedAt }.maxOrNull()
        return if (latest != null && now.instant.toEpochMilli() < latest) now.copy(instant = Instant.ofEpochMilli(latest)) else now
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
    ): RuleResult<String> = change { now ->
        val occurrence = db.plans().occurrence(occurrenceId) ?: stop("BR-XCT-008", "the occurrence no longer exists")
        val payment = db.plans().payment(occurrence.plannedPaymentId) ?: stop("BR-XCT-008", "the planned payment no longer exists")
        val principal = occurrence.principalMinor
        if (occurrence.state != "pending" || principal == null || payment.installmentPlanId == null) stop("FR-PLN-005", "the occurrence is not pending")
        val paying = db.ledger().account(payingAccountId) ?: stop("BR-XCT-008", "the account no longer exists")
        // BR-PLN-010: in another currency the caller gives the converted amounts, proposed with the current rate.
        val sameCurrency = paying.currency == payment.currency
        val paid = InstallmentPayment.amounts(sameCurrency, principal, occurrence.interestMinor ?: 0, paidPrincipalMinor, paidInterestMinor).orStop()
        val time = notBeforeLatest(now, listOf(payingAccountId, payment.accountId))
        val recordedAt = time.instant.toEpochMilli()

        suspend fun write(input: TransactionInput) {
            val prepared = prepare(input)
            val row = entity(input, prepared, recordedAt, time.zone, version = 0).copy(origin = TransactionOrigin.INSTALLMENT.code, originRef = occurrenceId)
            db.ledger().insertTransaction(row)
            replaceEffects(input.id, recordedAt, emptyMap(), prepared.deltas)
        }

        val transfer = TransactionInput(
            type = TransactionType.TRANSFER, amountMinor = paid.principalMinor, sourceAccountId = payingAccountId,
            destinationAccountId = payment.accountId, destinationAmountMinor = principal.takeIf { !sameCurrency },
            paymentMethod = PaymentMethod.BANK_TRANSFER,
        )
        write(transfer)
        val interest = TransactionInput(
            type = TransactionType.EXPENSE, amountMinor = paid.interestMinor, accountId = payingAccountId,
            categoryId = payment.categoryId ?: db.ledger().categoryIdByKey(InstallmentSchedules.INTEREST_CATEGORY),
            paymentMethod = Transactions.paymentMethods(TransactionType.EXPENSE, AccountType.fromCode(paying.type))
                .let { methods -> methods.firstOrNull { it == PaymentMethod.BANK_TRANSFER } ?: methods.first() },
        )
        if (interest.amountMinor > 0) write(interest)

        // BR-PLN-010: the rate of the interest paid in another currency; the transfer keeps its own.
        val interestRate = if (!sameCurrency && paid.interestMinor > 0) Conversion.effectiveRate(paid.interestMinor, occurrence.interestMinor!!).toPlainString() else null
        db.plans().upsertOccurrence(occurrence.copy(state = "confirmed", transactionId = transfer.id, effectiveRate = interestRate))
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
     * BR-PLN-013: the transfer and the interest expense of a confirmed installment are deleted together,
     * while together they are the latest of every account they affect; the occurrence is pending again.
     */
    private suspend fun deleteInstallment(current: TransactionEntity) {
        val occurrenceId = current.originRef ?: stop("BR-XCT-008", "the installment is not known")
        // In the order they were recorded: the transfer, then the interest.
        val pair = db.ledger().installmentTransactions(occurrenceId)
        val effects = pair.associate { t -> t.id to db.ledger().activeEntries(t.id).associate { it.accountId to it.deltaMinor } }
        val entries = effects.values.flatMap { it.keys }.distinct().associateWith { accountId ->
            db.ledger().entries(accountId).map { LedgerEntry(accountId, it.sequence, it.transactionId, it.deleted) }
        }
        LatestTransaction.checkGroupDelete(pair.map { it.id }.toSet(), entries).orStop()
        for (transaction in pair.reversed()) {
            replaceEffects(transaction.id, transaction.recordedAt, effects.getValue(transaction.id), emptyMap())
            db.ledger().updateTransaction(transaction.copy(deleted = true, syncState = SyncState.PENDING))
        }
        db.plans().occurrence(occurrenceId)?.let { db.plans().upsertOccurrence(it.copy(state = "pending", transactionId = null, effectiveRate = null)) }
    }

    /**
     * FR-PLN-005: records the planned income or expense now (BR-TRX-007) with every rule of a new
     * transaction (BR-PLN-007) and origin "planned payment" (BR-TRX-015). [amountMinor] is in the account's
     * currency: optional in the planned currency, required in another one (BR-PLN-010). The horizon of
     * occurrences is completed (ADR-0024).
     */
    suspend fun confirmPlanned(occurrenceId: String, amountMinor: Long? = null): RuleResult<String> = change { now ->
        val occurrence = db.plans().occurrence(occurrenceId) ?: stop("BR-XCT-008", "the occurrence no longer exists")
        val payment = db.plans().payment(occurrence.plannedPaymentId) ?: stop("BR-XCT-008", "the planned payment no longer exists")
        if (payment.installmentPlanId != null) stop("BR-ACC-016", "an installment is paid from an account")
        if (occurrence.state != "pending") stop("FR-PLN-005", "the occurrence is not pending")
        val account = db.ledger().account(payment.accountId) ?: stop("BR-XCT-008", "the account no longer exists")
        val amount = PlannedConfirmation.amount(account.currency == payment.currency, payment.amountMinor, amountMinor).orStop()
        val input = TransactionInput(
            type = TransactionType.fromCode(payment.type), amountMinor = amount.paidMinor, accountId = payment.accountId,
            categoryId = payment.categoryId, note = PlannedConfirmation.note(payment.name, payment.description),
            tagIds = db.plans().tagsOf(payment.id), counterpartyId = payment.counterpartyId,
            paymentMethod = PaymentMethod.fromCode(payment.paymentMethod),
        )
        val prepared = prepare(input)
        val time = notBeforeLatest(now, prepared.deltas.keys)
        val recordedAt = time.instant.toEpochMilli()
        db.ledger().insertTransaction(
            entity(input, prepared, recordedAt, time.zone, version = 0).copy(origin = TransactionOrigin.PLANNED_PAYMENT.code, originRef = occurrenceId),
        )
        replaceEffects(input.id, recordedAt, emptyMap(), prepared.deltas)
        replaceTags(input.id, prepared.draft.tagIds)
        db.plans().upsertOccurrence(occurrence.copy(state = "confirmed", transactionId = input.id, effectiveRate = amount.effectiveRate?.toPlainString()))
        PlannedSchedules(db).extend(payment, time.instant.atZone(ZoneId.of(time.zone)).toLocalDate())
        outbox.enqueue(
            "ConfirmOccurrence", occurrenceId,
            buildJsonObject {
                put("occurrenceId", occurrenceId)
                put("transactionId", input.id)
                put("amountMinor", amount.paidMinor)
            },
            time,
        )
        occurrenceId
    }
}
