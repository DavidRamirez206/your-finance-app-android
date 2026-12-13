package com.yourfinanceapp.app.planned.domain

import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.OccurrenceEntity
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.planned.Horizon
import com.yourfinanceapp.rules.planned.OccurrenceIds
import com.yourfinanceapp.rules.planned.PlannedPayments
import com.yourfinanceapp.rules.planned.RecurrenceSpec
import java.time.LocalDate

/** The recurrence of a stored planned payment, or null when it is one-time. */
fun PlannedPaymentEntity.recurrenceSpec(): RecurrenceSpec? = recUnit?.let { unit ->
    RecurrenceSpec(
        unit = unit, every = recEvery ?: 1, weekdays = recWeekdays, monthlyMode = recMonthlyMode, monthDay = recMonthDay,
        ordinal = recOrdinal, weekday = recWeekday, end = recEnd ?: "never", untilDate = recUntil?.let(LocalDate::parse), count = recCount,
    )
}

/**
 * ADR-0024 on the device: the same occurrences, with the same ids, as the server creates. Installment
 * plans keep theirs (BR-PLN-011).
 */
class PlannedSchedules(private val db: AppDatabase) {
    /** Creates the missing occurrences; regenerating first removes the pending ones from [today] on. */
    suspend fun extend(payment: PlannedPaymentEntity, today: LocalDate, regenerate: Boolean = false): Int {
        if (payment.installmentPlanId != null) return 0
        // DEC-194: a disabled account produces no more occurrences.
        if (db.ledger().account(payment.accountId)?.disabled == true) return 0
        if (regenerate) db.plans().deleteFuturePending(payment.id, today.toString())
        val existing = db.plans().occurrenceDates(payment.id).map(LocalDate::parse)
        val recurrence = payment.recurrenceSpec()?.let { spec ->
            when (val built = PlannedPayments.build(spec)) {
                is RuleResult.Ok -> built.value
                is RuleResult.Rejected -> return 0
            }
        }
        val dates = Horizon.dueDates(recurrence, LocalDate.parse(payment.paymentDate), today, existing, regenerate)
        return dates.count { date ->
            db.plans().insertOccurrenceIfMissing(OccurrenceEntity(OccurrenceIds.of(payment.id, date), payment.id, date.toString())) != -1L
        }
    }

    /** Completes every recurring planned payment, as the server's daily job does. */
    suspend fun extendAll(today: LocalDate): Int = db.plans().recurringPayments().sumOf { extend(it, today) }
}
