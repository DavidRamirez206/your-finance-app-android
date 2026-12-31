package com.yourfinanceapp.app.planned

import com.yourfinanceapp.app.planned.domain.NextReminder
import com.yourfinanceapp.rules.planned.RecurrenceSpec
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.assertEquals
import org.junit.Test

/** DEC-311, AC-PLN-006-08: when a planned payment being written would remind next, as an alarm says it. */
class NextReminderTest {
    private val zone = ZoneId.of("America/Bogota")
    private val nine = LocalTime.of(9, 0)

    private fun next(date: String, vararg reminders: String, now: String = "2026-03-10T10:00", time: LocalTime = nine, recurrence: RecurrenceSpec? = null): String? =
        NextReminder.of(reminders.toList(), LocalDate.parse(date), recurrence, time, LocalDateTime.parse(now).atZone(zone).toInstant(), zone)?.atZone(zone)?.toLocalDateTime()?.toString()

    @Test
    fun `AC-PLN-006-08 the earliest of its reminders that is still to come`() {
        assertEquals("2026-03-13T09:00", next("2026-03-20", "one_week", "same_day"))
        assertEquals("2026-03-20T09:00", next("2026-03-20", "same_day"))
        // The one of a week before had passed: the next one counts.
        assertEquals("2026-03-11T09:00", next("2026-03-12", "one_week", "one_day", "same_day"))
        assertEquals("2026-03-10T10:01", next("2026-03-10", "same_day", time = LocalTime.of(10, 1)))
    }

    @Test
    fun `AC-PLN-006-08 none when it has no reminders or the time of all of them had passed`() {
        assertEquals(null, next("2026-03-20"))
        assertEquals(null, next("2026-03-10", "same_day"))
        assertEquals(null, next("2026-03-10", "one_day", "same_day", time = LocalTime.of(10, 0)))
    }

    @Test
    fun `AC-PLN-006-08 of a recurring payment, the one of the next date that still reminds`() {
        val monthly = RecurrenceSpec("month")
        assertEquals("2026-04-10T09:00", next("2026-03-10", "same_day", recurrence = monthly))
        // Begun long ago, every day: only what is ahead counts.
        assertEquals("2026-03-11T09:00", next("2025-01-01", "same_day", recurrence = RecurrenceSpec("day")))
        assertEquals("2026-03-10T11:00", next("2025-01-01", "same_day", recurrence = RecurrenceSpec("day"), time = LocalTime.of(11, 0)))
        // It ended, or its recurrence is not finished yet: the payment date.
        assertEquals(null, next("2026-01-10", "same_day", recurrence = RecurrenceSpec("month", end = "after_count", count = 2)))
        assertEquals("2026-03-20T09:00", next("2026-03-20", "same_day", recurrence = RecurrenceSpec("week", weekdays = 0)))
    }
}
