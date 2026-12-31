package com.yourfinanceapp.app.planned.domain

import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.notification.PlannedReminders
import com.yourfinanceapp.rules.notification.ReminderOffset
import com.yourfinanceapp.rules.planned.PlannedPayments
import com.yourfinanceapp.rules.planned.RecurrenceSpec
import com.yourfinanceapp.rules.recurrence.Recurrences
import com.yourfinanceapp.rules.statistics.OccurrenceState
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** DEC-311: when a planned payment being written would remind next, so the user knows it before saving, as with an alarm. */
object NextReminder {
    /** Its next dates that are enough to find it: the reminder farthest from a date comes a week before. */
    private const val DATES = 10

    /** Null when none would come: it has no reminders, or the time of all of them had passed by [now]. */
    fun of(reminders: List<String>, paymentDate: LocalDate, recurrence: RecurrenceSpec?, time: LocalTime, now: Instant, zone: ZoneId): Instant? {
        val chosen = reminders.map(ReminderOffset::fromCode)
        val repeats = recurrence?.let { PlannedPayments.build(PlannedPayments.complete(it, paymentDate)) as? RuleResult.Ok }?.value
        val today = now.atZone(zone).toLocalDate()
        val dates = if (repeats == null) sequenceOf(paymentDate) else Recurrences.dates(repeats, paymentDate).dropWhile { it < today }.take(DATES)
        return dates.flatMap { PlannedReminders.moments(chosen, it, OccurrenceState.PENDING, time, zone, setAt = now) }.minOrNull()
    }
}
