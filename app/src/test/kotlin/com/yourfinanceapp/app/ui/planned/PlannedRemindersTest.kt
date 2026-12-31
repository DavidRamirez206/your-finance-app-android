package com.yourfinanceapp.app.ui.planned

import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.notifications.domain.NotificationUseCases
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.support.typeTime
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.rules.ledger.AccountType
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** DEC-311: the reminders of a planned payment, with the time of an alarm and when the next one comes. */
class PlannedRemindersTest : RouteTest() {
    private val settings by lazy { NotificationUseCases(db, Outbox(db.outbox()), clock) }
    private val zone = ZoneId.systemDefault()
    private val tomorrow = LocalDate.now().plusDays(1)

    private fun payment(id: String) = runBlocking { db.plans().payment(id)!! }

    @Test
    fun `AC-PLN-006-07 AC-PLN-006-08 a payment gets a time of its own on the clock, says when it reminds next, and can go back to the general one`() {
        me()
        account("Checking", AccountType.CHECKING, 100_000_000)
        runBlocking { ok(settings.setReminderTime("planned_payments", LocalTime.of(8, 30))) }
        show { EditPlannedRoute(null) }
        // The general time until the user chooses another.
        waitFor("the general time") { shown("8:30 AM · general time") }
        tap("pln-remind-at")
        assertTrue(!exists("time-other"))
        compose.typeTime("7", "5")
        tap("time-save")
        waitFor("its own time") { shown("7:05 AM") }
        tap("pln-reminder-none")
        assertTrue(!exists("pln-remind-at") && !exists("pln-next-reminder"))
        tap("pln-reminder-one_day")
        waitFor("its own time again") { shown("7:05 AM") }
        // Back to the general one.
        tap("pln-remind-at")
        tap("time-other")
        waitFor("the general time again") { shown("8:30 AM · general time") }
    }

    @Test
    fun `AC-PLN-006-08 the next reminder is said as an alarm says it, and that none comes when their time has passed`() {
        val at = LocalDateTime.of(LocalDate.of(2026, 3, 10), LocalTime.of(10, 0)).atZone(zone).toInstant()
        val form = PlannedForm(com.yourfinanceapp.rules.money.NumberFormat.DOT_COMMA).apply { paymentDate = LocalDate.of(2026, 3, 10); remindAt = LocalTime.of(10, 5) }
        show {
            EditPlannedScreen(form, com.yourfinanceapp.app.ui.transactions.TransactionOptions(), onSave = {}, tags = com.yourfinanceapp.app.support.PlayedTags(),
                people = com.yourfinanceapp.app.support.PlayedPeople(), cards = com.yourfinanceapp.app.support.PlayedCards(), reminding = Reminding(now = { at }))
        }
        waitFor("today") { shown("Next reminder: today · 10:05 AM") }
        compose.runOnIdle { form.remindAt = LocalTime.of(9, 0) }
        waitFor("none") { shown("The time of its reminders has already passed: none will arrive") }
        compose.runOnIdle { form.payOn(LocalDate.of(2026, 3, 11)) }
        waitFor("tomorrow") { shown("Next reminder: tomorrow · 9:00 AM") }
        compose.runOnIdle { form.payOn(LocalDate.of(2026, 3, 20)) }
        waitFor("a date") { shown("Next reminder: Mar 20, 2026 · 9:00 AM") }
    }

    @Test
    fun `BR-NOT-002 with the reminders of planned payments off the payment says so and leads to turn them on`() {
        me()
        account("Checking", AccountType.CHECKING, 100_000_000)
        runBlocking { ok(settings.setEnabled("planned_payments", false)) }
        show { EditPlannedRoute(null) }
        tap("pln-reminders-off-act")
        assertEquals(listOf<Route>(Route.NotificationSettings), opened)
        assertTrue(!exists("pln-next-reminder"))
    }

    @Test
    fun `AC-PLN-006-07 the time is saved with the payment, and its page says it`() {
        me()
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        val id = "10000000-0000-4000-8000-000000000002"
        runBlocking {
            ok(planned.create(com.yourfinanceapp.app.planned.domain.PlannedPaymentInput(id = id, type = com.yourfinanceapp.rules.ledger.TransactionType.EXPENSE, name = "Gym", categoryId = groceries,
                accountId = checking, amountMinor = 5_000_000, currency = "COP", paymentMethod = com.yourfinanceapp.rules.ledger.PaymentMethod.BANK_TRANSFER, paymentDate = tomorrow, reminders = listOf("same_day"))))
        }
        val editing = androidx.compose.runtime.mutableStateOf(true)
        show { if (editing.value) EditPlannedRoute(id) else PlannedDetailRoute(id) }
        waitFor("its name") { shown("Gym") }
        tap("pln-remind-at")
        compose.typeTime("6", "45")
        tap("time-save")
        tap("pln-save")
        confirm(Action.PLANNED_UPDATED.done)
        assertEquals("06:45", payment(id).remindAt)
        compose.runOnIdle { editing.value = false }
        waitFor("its time on its page") { shown("6:45 AM", substring = true) }
    }
}
