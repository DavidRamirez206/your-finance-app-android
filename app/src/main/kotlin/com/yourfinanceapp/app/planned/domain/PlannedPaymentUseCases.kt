package com.yourfinanceapp.app.planned.domain

import com.yourfinanceapp.rules.text.Search
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.safely
import androidx.room.withTransaction
import com.yourfinanceapp.app.core.db.checkEnabled
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.core.db.PlannedPaymentTagEntity
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.time.RecordedTime
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.app.transactions.domain.TransactionUseCases
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.RuleViolation
import com.yourfinanceapp.rules.card.CardKind
import com.yourfinanceapp.rules.card.Cards
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.planned.CheckedPlanned
import com.yourfinanceapp.rules.planned.PlannedDraft
import com.yourfinanceapp.rules.planned.PlannedPayments
import com.yourfinanceapp.rules.planned.RecurrenceSpec
import com.yourfinanceapp.rules.planned.PlanSplit
import com.yourfinanceapp.rules.planned.SharedPlans
import com.yourfinanceapp.rules.account.JointAccounts
import com.yourfinanceapp.rules.notification.ReminderOffset
import com.yourfinanceapp.rules.notification.ReminderTimes
import com.yourfinanceapp.app.core.RuleStop as Rejection
import com.yourfinanceapp.app.core.sync.OnlineCommands
import com.yourfinanceapp.app.core.sync.OnlineWrite
import com.yourfinanceapp.app.core.sync.requireWritable
import com.yourfinanceapp.app.core.sync.throughJoint
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

/** A planned payment as the user filled it (FR-PLN-001, FR-PLN-003). */
data class PlannedPaymentInput(
    val id: String = UUID.randomUUID().toString(),
    val type: TransactionType,
    val name: String,
    val description: String? = null,
    /** Null on a planned transfer (BR-PLN-019). */
    val categoryId: String? = null,
    val accountId: String,
    val amountMinor: Long,
    val currency: String,
    val paymentMethod: PaymentMethod? = null,
    val counterpartyId: String? = null,
    val tagIds: List<String> = emptyList(),
    val paymentDate: LocalDate,
    val reminder: String = "none",
    /** Null for a one-time planned payment. */
    val recurrence: RecurrenceSpec? = null,
    /** DEC-206: one to three reminders, or none; null keeps the single [reminder]. */
    val reminders: List<String>? = null,
    /** DEC-311: the time of its reminders; null, the one of planned payments in the notification settings. */
    val remindAt: LocalTime? = null,
    /** FR-PLN-009: the split of a shared fixed expense charged to a joint account; null otherwise. */
    val split: PlanSplit? = null,
    /** BR-PLN-015: member id to amount, when [split] is per person. */
    val perPerson: Map<String, Long>? = null,
    /** BR-ACC-030: the card a new planned payment is the handling fee of; an existing one keeps its own. */
    val cardId: String? = null,
    /** BR-PLN-019: where a planned transfer goes; [accountId] is where it leaves from. */
    val destinationAccountId: String? = null,
    /** BR-TRX-028: the debit card it is paid with. */
    val debitCardId: String? = null,
)

/** A planned payment as the list shows it, with its next pending date (FR-PLN-002). */
data class PlannedListItem(val payment: PlannedPaymentEntity, val nextDue: LocalDate?, val amountMinor: Long)

/**
 * Planned payments on the device (FR-PLN-001, FR-PLN-003, FR-PLN-004, FR-PLN-005, FR-PLN-008): checked
 * with the shared rules, written with their command in one local transaction, with the same occurrences
 * and ids the server creates (ADR-0024).
 */
class PlannedPaymentUseCases(
    private val db: AppDatabase,
    private val outbox: Outbox,
    private val clock: ServerClock,
    private val transactions: TransactionUseCases,
    /** DEC-147: sends the changes of shared fixed expenses; without it they are refused. */
    private val online: OnlineCommands? = null,
) {
    private val schedules = PlannedSchedules(db)

    private fun stop(ruleId: String, detail: String): Nothing = throw Rejection(RuleResult.Rejected(RuleViolation(ruleId, detail)))

    private fun <T> RuleResult<T>.orStop(): T = when (this) {
        is RuleResult.Ok -> value
        is RuleResult.Rejected -> throw Rejection(this)
    }

    private suspend fun change(block: suspend (RecordedTime, LocalDate) -> String): RuleResult<String> {
        val time = clock.now()
        val today = time.instant.atZone(ZoneId.of(time.zone)).toLocalDate()
        return try {
            RuleResult.ok(db.withTransaction { block(time, today) })
        } catch (e: Rejection) {
            e.result
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // Never thrown to the caller: see safely().
            safely<String>("planned payments") { throw e }
        }
    }

    private suspend fun check(input: PlannedPaymentInput, today: LocalDate, paymentDateChanged: Boolean): CheckedPlanned {
        val account = db.ledger().account(input.accountId) ?: stop("BR-XCT-008", "the account no longer exists")
        val category = input.categoryId?.let { db.ledger().category(it) ?: stop("BR-XCT-008", "the category no longer exists") }
        val destination = input.destinationAccountId?.let { db.ledger().account(it) ?: stop("BR-XCT-008", "the account no longer exists") }
        val tags = input.tagIds.distinct()
        if (tags.isNotEmpty() && db.ledger().tagsFound(tags) != tags.size) stop("BR-XCT-008", "a tag no longer exists")
        return PlannedPayments.check(
            PlannedDraft(
                type = input.type, name = input.name, description = input.description, amountMinor = input.amountMinor,
                accountType = AccountType.fromCode(account.type), categoryType = category?.typeIn(input.type),
                paymentMethod = input.paymentMethod, tagIds = input.tagIds, hasCounterparty = input.counterpartyId != null,
                paymentDate = input.paymentDate, reminder = input.reminder, recurrence = input.recurrence, reminders = input.reminders,
                destinationType = destination?.let { AccountType.fromCode(it.type) }, sameAccount = destination?.id == account.id, inAccountCurrency = input.currency == account.currency,
            ),
            today, paymentDateChanged,
        ).orStop()
    }

    /**
     * FR-PLN-009, BR-PLN-015 to BR-PLN-017: a shared fixed expense is an expense of the joint account's owner
     * in the account's currency, written online; its amounts per person add up; it stays shared and on its
     * account. Returns the input as it is stored: its reminder reaches every member on the date, at the time each one
     * chose for theirs (DEC-145, DEC-311).
     */
    private suspend fun shared(input: PlannedPaymentInput, current: PlannedPaymentEntity?): PlannedPaymentInput {
        if (current == null) return if (input.split == null) input else checkShared(input, creating = true)
        if (current.ownerId != null) SharedPlans.checkOwner(false).orStop()
        if (current.split == null && input.split == null) return input
        if (current.split == null || input.split == null) stop(SharedPlans.CHANGE_RULE, "shared")
        if (input.accountId != current.accountId) stop(SharedPlans.CHANGE_RULE, "account")
        return checkShared(input, creating = false)
    }

    private suspend fun checkShared(input: PlannedPaymentInput, creating: Boolean): PlannedPaymentInput {
        if (input.type != TransactionType.EXPENSE) stop(SharedPlans.SHARE_RULE, "expense")
        val account = db.ledger().account(input.accountId) ?: stop("BR-XCT-008", "the account no longer exists")
        if (creating) SharedPlans.checkCreate(db.sharing().isJoint(input.accountId), account.ownerId == null).orStop()
        if (input.currency != account.currency) stop(SharedPlans.SHARE_RULE, "currency")
        if (currentCoroutineContext()[OnlineWrite.Key] == null) stop(JointAccounts.ONLINE_RULE, "online_only")
        val members = db.sharing().members("account", input.accountId).map { it.userId }.toSet()
        val perPerson = if (input.split == PlanSplit.PER_PERSON) SharedPlans.checkPerPerson(input.amountMinor, input.perPerson.orEmpty(), members).orStop() else null
        return input.copy(perPerson = perPerson, reminder = ReminderOffset.SAME_DAY.code, reminders = null, remindAt = null)
    }

    /** DEC-147: a shared fixed expense changes on the server first; any other planned payment, here. */
    private suspend fun sharedOnline(shared: Boolean, accountId: String?, change: suspend () -> RuleResult<String>): RuleResult<String> =
        if (shared) online.throughJoint(db, { listOf(accountId) }, change) else change()

    /** BR-ACC-030: the fee of a card is one, charged where the card spends; it stays so when it is edited. */
    private suspend fun checkFee(input: PlannedPaymentInput, cardId: String, creating: Boolean) {
        val card = db.cards().card(cardId) ?: stop("BR-XCT-008", "the card no longer exists")
        if (creating && db.cards().fee(cardId) != null) stop("BR-ACC-030", "has_fee_already")
        if (input.accountId != (if (card.kind == CardKind.CREDIT.code) card.id else card.accountId) || input.split != null) stop("BR-ACC-030", "account")
        val account = db.ledger().account(input.accountId) ?: stop("BR-XCT-008", "the account no longer exists")
        Cards.checkFee(input.type, input.paymentDate, input.recurrence, input.currency, account.currency).orStop()
    }

    /** DEC-311: when its dates, its reminders or their time were last set: what had passed by then is not reminded. */
    private fun PlannedPaymentEntity.remindersSet(current: PlannedPaymentEntity?, time: RecordedTime): PlannedPaymentEntity {
        val same = current != null && paymentDate == current.paymentDate && recurrenceSpec() == current.recurrenceSpec() && reminder == current.reminder &&
            reminders == current.reminders && remindAt == current.remindAt
        return copy(remindSetAt = if (same) current!!.remindSetAt else time.instant.toEpochMilli())
    }

    private suspend fun entity(input: PlannedPaymentInput, checked: CheckedPlanned, current: PlannedPaymentEntity?): PlannedPaymentEntity {
        val draft = checked.draft
        val r = draft.recurrence
        return PlannedPaymentEntity(
            id = input.id, type = draft.type.code, name = draft.name, categoryId = input.categoryId, accountId = input.accountId,
            amountMinor = draft.amountMinor, currency = input.currency, paymentMethod = draft.paymentMethod!!.code,
            frequency = if (r == null) "one_time" else "recurring", paymentDate = draft.paymentDate.toString(),
            description = draft.description, counterpartyId = input.counterpartyId, reminder = earliest(input) ?: draft.reminder, reminders = stored(input),
            remindAt = time(input), recUnit = r?.unit, recEvery = r?.every, recWeekdays = r?.weekdays, recMonthlyMode = r?.monthlyMode, recMonthDay = r?.monthDay,
            recOrdinal = r?.ordinal, recWeekday = r?.weekday, recEnd = r?.end, recUntil = r?.untilDate?.toString(), recCount = r?.count,
            version = current?.version ?: 0, cardId = if (current == null) input.cardId else current.cardId, destinationAccountId = input.destinationAccountId,
            debitCardId = db.cards().debitCard(input.debitCardId, input.accountId, draft.paymentMethod!!.code, kept = current?.takeIf { it.accountId == input.accountId }?.debitCardId), split = input.split?.code, perPerson = input.perPerson?.let { amounts -> JsonObject(amounts.mapValues { JsonPrimitive(it.value) }).toString() },
        )
    }

    /** DEC-206: the reminders as stored, earliest first ("" for none); null when the input keeps a single one. */
    private fun stored(input: PlannedPaymentInput): String? = input.reminders?.let { codes ->
        com.yourfinanceapp.rules.notification.PlannedReminders.check(codes).orStop().joinToString(",") { it.code }
    }

    /** DEC-311: the time of its own as it is stored, `HH:mm`. */
    private fun time(input: PlannedPaymentInput): String? = input.remindAt?.let { ReminderTimes.check(it).orStop().toString() }

    /** DEC-206: the earliest reminder, also kept as the single one older app versions read. */
    private fun earliest(input: PlannedPaymentInput): String? = input.reminders?.let { stored(input)?.split(',')?.firstOrNull()?.ifEmpty { null } ?: "none" }

    private suspend fun replaceTags(id: String, tagIds: List<String>) {
        db.plans().deleteTags(id)
        if (tagIds.isNotEmpty()) db.plans().insertTags(tagIds.distinct().map { PlannedPaymentTagEntity(id, it) })
    }

    /** The payload of `CreatePlannedPayment` and `UpdatePlannedPayment`: the whole planned payment. */
    private fun payload(p: PlannedPaymentEntity, tagIds: List<String>): JsonObject = buildJsonObject {
        put("id", p.id)
        put("type", p.type)
        put("name", p.name)
        put("description", p.description)
        put("categoryId", p.categoryId)
        put("accountId", p.accountId)
        put("amountMinor", p.amountMinor)
        put("currency", p.currency)
        put("paymentMethod", p.paymentMethod)
        p.debitCardId?.let { put("debitCardId", it) }
        put("counterpartyId", p.counterpartyId)
        putJsonArray("tagIds") { tagIds.forEach { add(JsonPrimitive(it)) } }
        put("paymentDate", p.paymentDate)
        put("reminder", p.reminder)
        p.reminders?.let { list -> putJsonArray("reminders") { list.split(',').filter { it.isNotEmpty() }.forEach { add(JsonPrimitive(it)) } } }
        put("remindAt", p.remindAt.orEmpty())
        put("split", p.split)
        put("cardId", p.cardId)
        put("destinationAccountId", p.destinationAccountId)
        p.perPerson?.let { put("perPerson", Json.parseToJsonElement(it)) }
        p.recurrenceSpec()?.let { r ->
            putJsonObject("recurrence") {
                put("unit", r.unit)
                put("every", r.every)
                r.weekdays?.let { mask -> putJsonArray("weekdays") { (0..6).filter { mask and (1 shl it) != 0 }.forEach { add(it) } } }
                put("monthlyMode", r.monthlyMode)
                put("monthDay", r.monthDay)
                put("ordinal", r.ordinal)
                put("weekday", r.weekday)
                put("end", r.end)
                put("untilDate", r.untilDate?.toString())
                put("count", r.count)
            }
        }
    }

    /**
     * FR-PLN-002: every planned payment by its next pending date, with the amount of that date (BR-PLN-020), those without
     * one last by name; searched by name, description, category, account or counterparty (BR-XCT-012).
     */
    suspend fun list(query: String = ""): List<PlannedListItem> = guardedSuspend("planned.list", emptyList()) {
        val next = db.plans().pending().groupBy { it.plannedPaymentId }.mapValues { (_, o) -> o.first() }
        db.plans().payments()
            .filter { payment ->
                val category = payment.categoryId?.let { db.ledger().category(it) }
                val counterparty = payment.counterpartyId?.let { db.counterparties().counterparty(it) }
                Search.matches(
                    query,
                    listOf(
                        payment.name, payment.description, category?.nameKey ?: category?.name, db.ledger().account(payment.accountId)?.name,
                        payment.destinationAccountId?.let { db.ledger().account(it)?.name },
                        counterparty?.let { "${it.firstName} ${it.lastName}".trim() },
                    ),
                )
            }
            .map { PlannedListItem(it, next[it.id]?.let { o -> LocalDate.parse(o.dueDate) }, next[it.id]?.amountMinor(it) ?: it.amountMinor) }
            .sortedWith(compareBy<PlannedListItem>({ it.nextDue == null }, { it.nextDue }, { it.payment.name }))
    }

    /** FR-PLN-001: a one-time or recurring planned payment and its occurrences. */
    suspend fun create(raw: PlannedPaymentInput): RuleResult<String> = sharedOnline(raw.split != null, raw.accountId) { createHere(raw) }

    private suspend fun createHere(raw: PlannedPaymentInput): RuleResult<String> = change { time, today ->
        val input = shared(raw, null)
        input.cardId?.let { checkFee(input, it, creating = true) }
        db.ledger().checkEnabled(input.accountId, input.destinationAccountId).orStop()
        val checked = check(input, today, paymentDateChanged = true)
        val payment = entity(input, checked, null).remindersSet(null, time)
        db.plans().upsertPayment(payment)
        replaceTags(input.id, checked.draft.tagIds)
        schedules.extend(payment, today)
        outbox.enqueue("CreatePlannedPayment", input.id, payload(payment, checked.draft.tagIds), time)
        input.id
    }

    /**
     * FR-PLN-003: changes apply to pending and future occurrences (BR-PLN-009); a new schedule replaces
     * the pending occurrences from today on. On an installment plan's planned payment, amount, account,
     * currency and schedule are fixed (BR-PLN-011) and a name the user writes stays (BR-PLN-014).
     */
    suspend fun update(raw: PlannedPaymentInput): RuleResult<String> = db.plans().payment(raw.id).let { current ->
        sharedOnline(current?.split != null, current?.accountId) { updateHere(raw) }
    }

    private suspend fun updateHere(raw: PlannedPaymentInput): RuleResult<String> = change { time, today ->
        val current = db.plans().payment(raw.id) ?: stop("BR-XCT-008", "the planned payment no longer exists")
        db.ledger().checkEnabled(raw.accountId, raw.destinationAccountId).orStop()
        val input = shared(raw, current)
        val scheduleChanged = input.paymentDate.toString() != current.paymentDate ||
            input.recurrence?.let { PlannedPayments.complete(it, input.paymentDate) } != current.recurrenceSpec()
        if (current.installmentPlanId != null) {
            val locked = scheduleChanged || input.type.code != current.type || input.amountMinor != current.amountMinor ||
                input.accountId != current.accountId || input.currency != current.currency
            if (locked) stop("BR-PLN-011", "amount, account and schedule of an installment are fixed")
            val category = input.categoryId?.let { db.ledger().category(it) } ?: stop("BR-XCT-008", "the category no longer exists")
            val (name, description) = PlannedPayments.checkInstallmentEdit(
                input.name, input.description, category.typeIn(TransactionType.EXPENSE), input.reminder, input.tagIds,
            ).orStop()
            val changed = current.copy(
                name = name, nameAuto = current.nameAuto && name == current.name, description = description,
                categoryId = input.categoryId, counterpartyId = input.counterpartyId, reminder = earliest(input) ?: input.reminder, reminders = stored(input), remindAt = time(input),
            ).remindersSet(current, time)
            db.plans().upsertPayment(changed)
            replaceTags(input.id, input.tagIds)
            outbox.enqueue("UpdatePlannedPayment", input.id, payload(changed, input.tagIds.distinct()), time)
            return@change input.id
        }
        current.cardId?.let { checkFee(input, it, creating = false) }
        val checked = check(input, today, paymentDateChanged = input.paymentDate.toString() != current.paymentDate)
        val payment = entity(input, checked, current).remindersSet(current, time)
        db.plans().upsertPayment(payment)
        replaceTags(input.id, checked.draft.tagIds)
        if (scheduleChanged) schedules.extend(payment, today, regenerate = true)
        outbox.enqueue("UpdatePlannedPayment", input.id, payload(payment, checked.draft.tagIds), time)
        input.id
    }

    /** FR-PLN-004: the planned payment and its occurrences go; transactions of confirmed ones stay (BR-PLN-008). */
    suspend fun delete(id: String): RuleResult<String> = db.plans().payment(id).let { current ->
        sharedOnline(current?.split != null, current?.accountId) { deleteHere(id) }
    }

    private suspend fun deleteHere(id: String): RuleResult<String> = change { time, _ ->
        val current = db.plans().payment(id) ?: stop("BR-XCT-008", "the planned payment no longer exists")
        if (current.installmentPlanId != null) stop("BR-PLN-011", "an installment plan's planned payment lives with its plan")
        // BR-PLN-017: only the owner deletes a shared fixed expense, online.
        if (current.ownerId != null) SharedPlans.checkOwner(false).orStop()
        if (current.split != null && currentCoroutineContext()[OnlineWrite.Key] == null) stop(JointAccounts.ONLINE_RULE, "online_only")
        db.plans().deleteTags(id)
        db.plans().deleteOccurrencesOf(id)
        db.plans().deletePayment(id)
        outbox.enqueue("DeletePlannedPayment", id, buildJsonObject { put("id", id) }, time)
        id
    }

    /** FR-PLN-008: skipped, no transaction; it counts toward the end (BR-PLN-012); the horizon is completed. */
    suspend fun skip(occurrenceId: String): RuleResult<String> =
        db.plans().occurrence(occurrenceId)?.let { db.plans().payment(it.plannedPaymentId) }.let { current ->
            sharedOnline(current?.split != null, current?.accountId) { skipHere(occurrenceId) }
        }

    private suspend fun skipHere(occurrenceId: String): RuleResult<String> = change { time, today ->
        val occurrence = db.plans().occurrence(occurrenceId) ?: stop("BR-XCT-008", "the occurrence no longer exists")
        if (occurrence.state != "pending") stop("FR-PLN-008", "the occurrence is not pending")
        val payment = db.plans().payment(occurrence.plannedPaymentId) ?: stop("BR-XCT-008", "the planned payment no longer exists")
        if (payment.ownerId != null) SharedPlans.checkOwner(false).orStop()
        // BR-PLN-012: another member may have paid it meanwhile, so a shared one is never skipped from the queue.
        if (payment.split != null) db.requireWritable(listOf(payment.accountId))
        db.plans().upsertOccurrence(occurrence.copy(state = "skipped"))
        schedules.extend(payment, today)
        outbox.enqueue("SkipOccurrence", occurrenceId, buildJsonObject { put("occurrenceId", occurrenceId) }, time)
        occurrenceId
    }

    /**
     * ADR-0024: completes the horizon of every recurring planned payment, as the server's daily job does;
     * called when the app opens. The derived ids make it safe to repeat. Returns how many were created.
     */
    suspend fun completeHorizon(): Int = guardedSuspend("planned.horizon", 0) {
        val time = clock.now()
        return@guardedSuspend db.withTransaction { schedules.extendAll(time.instant.atZone(ZoneId.of(time.zone)).toLocalDate()) }
    }

    /**
     * FR-PLN-005: [amountMinor] in the account's currency when it is not the planned amount; planned in another currency
     * it is required, and [plannedMinor] is what the user adjusted the planned amount to (BR-PLN-010). [from] is another
     * account to charge it to, paid by [method] (BR-PLN-018); [arrivesMinor], what reaches the destination of a
     * transfer in another currency.
     */
    suspend fun confirm(occurrenceId: String, amountMinor: Long? = null, plannedMinor: Long? = null, from: String? = null, method: PaymentMethod? = null, arrivesMinor: Long? = null, debitCardId: String? = null): RuleResult<String> =
        transactions.confirmPlanned(occurrenceId, amountMinor, plannedMinor, from, method, arrivesMinor, debitCardId)

    /** BR-ACC-016: an installment is confirmed with the account that pays it; the amounts only when that is in another currency. */
    suspend fun payInstallment(occurrenceId: String, payingAccountId: String, principalMinor: Long? = null, interestMinor: Long? = null): RuleResult<String> =
        transactions.confirmInstallment(occurrenceId, payingAccountId, principalMinor, interestMinor)

    suspend fun today(): LocalDate = clock.now().let { it.instant.atZone(java.time.ZoneId.of(it.zone)).toLocalDate() }

    /** FR-ACC-024: pays installments ahead, to end sooner or to pay less in each. */
    suspend fun prepay(paymentId: String, payingAccountId: String, amountMinor: Long, mode: com.yourfinanceapp.rules.interest.PrepayMode, paidMinor: Long? = null): RuleResult<String> =
        transactions.prepayInstallments(paymentId, payingAccountId, amountMinor, mode, paidMinor)
}
