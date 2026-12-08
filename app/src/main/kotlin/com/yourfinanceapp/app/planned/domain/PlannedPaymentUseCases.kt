package com.yourfinanceapp.app.planned.domain

import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.safely
import androidx.room.withTransaction
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.core.db.PlannedPaymentTagEntity
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.time.RecordedTime
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.app.transactions.domain.TransactionUseCases
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.RuleViolation
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.planned.CheckedPlanned
import com.yourfinanceapp.rules.planned.PlannedDraft
import com.yourfinanceapp.rules.planned.PlannedPayments
import com.yourfinanceapp.rules.planned.RecurrenceSpec
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** A planned payment as the user filled it (FR-PLN-001, FR-PLN-003). */
data class PlannedPaymentInput(
    val id: String = UUID.randomUUID().toString(),
    val type: TransactionType,
    val name: String,
    val description: String? = null,
    val categoryId: String,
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
)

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
) {
    private val schedules = PlannedSchedules(db)

    private class Rejection(val result: RuleResult.Rejected) : RuntimeException()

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
        val category = db.ledger().category(input.categoryId) ?: stop("BR-XCT-008", "the category no longer exists")
        val tags = input.tagIds.distinct()
        if (tags.isNotEmpty() && db.ledger().tagsFound(tags) != tags.size) stop("BR-XCT-008", "a tag no longer exists")
        return PlannedPayments.check(
            PlannedDraft(
                type = input.type, name = input.name, description = input.description, amountMinor = input.amountMinor,
                accountType = AccountType.fromCode(account.type), categoryType = TransactionType.fromCode(category.type),
                paymentMethod = input.paymentMethod, tagIds = input.tagIds, hasCounterparty = input.counterpartyId != null,
                paymentDate = input.paymentDate, reminder = input.reminder, recurrence = input.recurrence,
            ),
            today, paymentDateChanged,
        ).orStop()
    }

    private fun entity(input: PlannedPaymentInput, checked: CheckedPlanned, current: PlannedPaymentEntity?): PlannedPaymentEntity {
        val draft = checked.draft
        val r = draft.recurrence
        return PlannedPaymentEntity(
            id = input.id, type = draft.type.code, name = draft.name, categoryId = input.categoryId, accountId = input.accountId,
            amountMinor = draft.amountMinor, currency = input.currency, paymentMethod = draft.paymentMethod!!.code,
            frequency = if (r == null) "one_time" else "recurring", paymentDate = draft.paymentDate.toString(),
            description = draft.description, counterpartyId = input.counterpartyId, reminder = draft.reminder,
            recUnit = r?.unit, recEvery = r?.every, recWeekdays = r?.weekdays, recMonthlyMode = r?.monthlyMode, recMonthDay = r?.monthDay,
            recOrdinal = r?.ordinal, recWeekday = r?.weekday, recEnd = r?.end, recUntil = r?.untilDate?.toString(), recCount = r?.count,
            version = current?.version ?: 0,
        )
    }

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
        put("counterpartyId", p.counterpartyId)
        putJsonArray("tagIds") { tagIds.forEach { add(JsonPrimitive(it)) } }
        put("paymentDate", p.paymentDate)
        put("reminder", p.reminder)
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

    /** FR-PLN-001: a one-time or recurring planned payment and its occurrences. */
    suspend fun create(input: PlannedPaymentInput): RuleResult<String> = change { time, today ->
        val checked = check(input, today, paymentDateChanged = true)
        val payment = entity(input, checked, null)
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
    suspend fun update(input: PlannedPaymentInput): RuleResult<String> = change { time, today ->
        val current = db.plans().payment(input.id) ?: stop("BR-XCT-008", "the planned payment no longer exists")
        val scheduleChanged = input.paymentDate.toString() != current.paymentDate ||
            input.recurrence?.let { PlannedPayments.complete(it, input.paymentDate) } != current.recurrenceSpec()
        if (current.installmentPlanId != null) {
            val locked = scheduleChanged || input.type.code != current.type || input.amountMinor != current.amountMinor ||
                input.accountId != current.accountId || input.currency != current.currency
            if (locked) stop("BR-PLN-011", "amount, account and schedule of an installment are fixed")
            val category = db.ledger().category(input.categoryId) ?: stop("BR-XCT-008", "the category no longer exists")
            val (name, description) = PlannedPayments.checkInstallmentEdit(
                input.name, input.description, TransactionType.fromCode(category.type), input.reminder, input.tagIds,
            ).orStop()
            val changed = current.copy(
                name = name, nameAuto = current.nameAuto && name == current.name, description = description,
                categoryId = input.categoryId, counterpartyId = input.counterpartyId, reminder = input.reminder,
            )
            db.plans().upsertPayment(changed)
            replaceTags(input.id, input.tagIds)
            outbox.enqueue("UpdatePlannedPayment", input.id, payload(changed, input.tagIds.distinct()), time)
            return@change input.id
        }
        val checked = check(input, today, paymentDateChanged = input.paymentDate.toString() != current.paymentDate)
        val payment = entity(input, checked, current)
        db.plans().upsertPayment(payment)
        replaceTags(input.id, checked.draft.tagIds)
        if (scheduleChanged) schedules.extend(payment, today, regenerate = true)
        outbox.enqueue("UpdatePlannedPayment", input.id, payload(payment, checked.draft.tagIds), time)
        input.id
    }

    /** FR-PLN-004: the planned payment and its occurrences go; transactions of confirmed ones stay (BR-PLN-008). */
    suspend fun delete(id: String): RuleResult<String> = change { time, _ ->
        val current = db.plans().payment(id) ?: stop("BR-XCT-008", "the planned payment no longer exists")
        if (current.installmentPlanId != null) stop("BR-PLN-011", "an installment plan's planned payment lives with its plan")
        db.plans().deleteTags(id)
        db.plans().deleteOccurrencesOf(id)
        db.plans().deletePayment(id)
        outbox.enqueue("DeletePlannedPayment", id, buildJsonObject { put("id", id) }, time)
        id
    }

    /** FR-PLN-008: skipped, no transaction; it counts toward the end (BR-PLN-012); the horizon is completed. */
    suspend fun skip(occurrenceId: String): RuleResult<String> = change { time, today ->
        val occurrence = db.plans().occurrence(occurrenceId) ?: stop("BR-XCT-008", "the occurrence no longer exists")
        if (occurrence.state != "pending") stop("FR-PLN-008", "the occurrence is not pending")
        val payment = db.plans().payment(occurrence.plannedPaymentId) ?: stop("BR-XCT-008", "the planned payment no longer exists")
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

    /** FR-PLN-005; an installment is confirmed with the account that pays it (BR-ACC-016). */
    suspend fun confirm(occurrenceId: String, amountMinor: Long? = null): RuleResult<String> = transactions.confirmPlanned(occurrenceId, amountMinor)
}
