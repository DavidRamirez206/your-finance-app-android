package com.yourfinanceapp.app.ui.transactions

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.db.PreferencesEntity
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** The history and what is done with each movement from it, over the real database (FR-TRX-013 to FR-TRX-025, FR-TRX-030, FR-TRX-031). */
class HistoryRouteTest : RouteTest() {
    private fun spent(account: String, minor: Long, note: String) = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = minor, accountId = account, categoryId = groceries, paymentMethod = PaymentMethod.CASH, note = note)))
    }

    private fun stored(id: String) = runBlocking { db.ledger().transaction(id)!! }

    @Test
    fun `BR-SET-004 an earlier month that starts another day is named by its first and last day, and one that starts the 1st by its name`() {
        me()
        runBlocking { db.preferences().upsert((db.preferences().get() ?: PreferencesEntity()).copy(monthStartDay = 15)) }
        show { HistoryRoute() }
        tap("filter-handle")
        waitFor("the current month") { shown("This month") }
        tap("calendar-previous")
        val today = LocalDate.now()
        val start = (if (today.dayOfMonth < 15) today.minusMonths(1) else today).withDayOfMonth(15).minusMonths(1)
        val end = start.plusMonths(1).withDayOfMonth(14)
        fun month(date: LocalDate) = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH).format(date).uppercase()
        waitFor("its dates") { shown("15 ${month(start)} - 14 ${month(end)} ${end.year}") }
        runBlocking { db.preferences().upsert(db.preferences().get()!!.copy(monthStartDay = 1)) }
        val before = today.minusMonths(1)
        waitFor("its name") { shown("${month(before)} - ${before.year}") }
    }

    @Test
    fun `UI-TRX-002 an empty list says whether nothing is recorded, nothing is in the period or nothing fits the filters`() {
        me()
        show { HistoryRoute() }
        waitFor("nothing in the period") { shown("Nothing in this period") }
        tap("rolling-days_7")
        tap("rolling-days_7")
        waitFor("nothing recorded") { shown("Record the first one with +") }
        tap("history-search-toggle")
        type("history-search", "rent")
        waitFor("nothing that fits") { shown("Nothing matches these filters") }
    }

    @Test
    fun `FR-TRX-018 the calendar goes back and forward by day, week, month or year, and never past today`() {
        me()
        show { HistoryRoute() }
        tap("filter-handle")
        waitFor("the current month") { shown("This month") }
        tap("calendar-unit")
        tap("unit-year")
        waitFor("the current year") { shown("This year") }
        tap("calendar-previous")
        tap("calendar-previous")
        waitFor("two years before") { shown("${LocalDate.now().year - 2}") }
        tap("calendar-next")
        waitFor("the year before") { shown("${LocalDate.now().year - 1}") }
        tap("calendar-next")
        waitFor("the current year again") { shown("This year") }
        node("calendar-next").assertIsNotEnabled()
        tap("calendar-unit")
        tap("unit-week")
        waitFor("the current week") { shown("This week") }
    }

    @Test
    fun `AC-NOT-011-05 the week of the summary is on, by its dates, whatever period was on before`() {
        me()
        var week by mutableStateOf<LocalDate?>(null)
        show { HistoryRoute(week = week) }
        // The bar of the last days is on when the summary is opened.
        compose.onNodeWithTag("filter-bars").performScrollToIndex(0)
        tap("rolling-days_7")
        val monday = LocalDate.now().with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)).minusWeeks(1)
        val sunday = monday.plusDays(6)
        fun month(date: LocalDate) = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH).format(date).uppercase()
        val dates = if (monday.month == sunday.month) "${monday.dayOfMonth} - ${sunday.dayOfMonth} ${month(sunday)} ${sunday.year}"
            else "${monday.dayOfMonth} ${month(monday)} - ${sunday.dayOfMonth} ${month(sunday)} ${sunday.year}"
        week = monday
        waitFor("the dates of that week") { shown(dates) }
        // Out of it, the period the user had.
        week = null
        waitFor("the last days again") { !shown(dates) }
        node("rolling-days_7").assertIsSelected()
    }

    @Test
    fun `BR-TRX-019 a range between two dates lists that day, from the calendar`() {
        me()
        val wallet = account("Wallet", AccountType.CASH, 10_000_00)
        val lunch = spent(wallet, 1_000_00, "Lunch")
        show { HistoryRoute() }
        waitFor("it is listed") { exists("history-$lunch") }
        compose.onNodeWithTag("filter-bars").performScrollToIndex(2)
        tap("custom-start")
        // Today by the calendar of the computer, months after the movement.
        tap("day-save")
        waitFor("nothing that day") { !exists("history-$lunch") && shown("Nothing in this period") }
        tap("custom-end")
        tap("day-save")
        assertTrue(notices.isEmpty())
    }

    @Test
    fun `FR-TRX-020 an account that is gone stops filtering`() {
        me()
        val wallet = account("Wallet", AccountType.CASH, 10_000_00)
        val shared = account("Shared", AccountType.SAVINGS, 10_000_00)
        val lunch = spent(wallet, 1_000_00, "Lunch")
        show { HistoryRoute() }
        tap("filter-handle")
        tap("filter-accounts")
        tap("filter-account-$shared")
        waitFor("only that account") { !exists("history-$lunch") }
        runBlocking { db.ledger().deleteAccount(shared) }
        waitFor("everything again") { exists("history-$lunch") }
    }

    @Test
    fun `AC-TRX-023-03 opened from an account it only lists that account, and a new movement starts with it`() {
        me()
        val wallet = account("Wallet", AccountType.CASH, 10_000_00)
        val savings = account("Savings", AccountType.SAVINGS, 10_000_00)
        val lunch = spent(wallet, 1_000_00, "Lunch")
        val dinner = spent(savings, 1_000_00, "Dinner")
        show { HistoryRoute(wallet) }
        waitFor("its movement") { exists("history-$lunch") && !exists("history-$dinner") }
        tap("history-new")
        assertEquals(Route.NewTransaction(wallet), opened.last())
    }

    @Test
    fun `BR-TRX-011 of an older movement the note changes after confirming, and nothing else is offered`() {
        me()
        val wallet = account("Wallet", AccountType.CASH, 10_000_00)
        val lunch = spent(wallet, 1_000_00, "Lunch")
        spent(wallet, 500_00, "Bus")
        val restore = showRestorable { HistoryRoute() }
        tap("history-$lunch")
        node("transaction-older")
        assertEquals(false, exists("transaction-delete"))
        tap("transaction-edit")
        type("reclassify-note", "Lunch with Ana")
        // Android closes the app in the background: the sheet is still open with what was typed.
        restore()
        node("reclassify-note")
        // DEC-192: the phone's back asks before it is lost.
        compose.runOnUiThread { @Suppress("DEPRECATION") org.robolectric.shadows.ShadowDialog.getShownDialogs().last { it.isShowing }.onBackPressed() }
        tap("confirm-no")
        declined("reclassify-save", "reclassify-sheet")
        assertEquals("Lunch", stored(lunch).note)
        tap("reclassify-save")
        confirm(Action.TRANSACTION_RECLASSIFIED.done)
        assertEquals("Lunch with Ana" to 1_000_00L, stored(lunch).let { it.note to it.amountMinor })
        assertEquals(8_500_00L, balance(wallet))
    }

    @Test
    fun `BR-TRX-010 the latest movement is deleted after confirming and its money comes back`() {
        me()
        val wallet = account("Wallet", AccountType.CASH, 10_000_00)
        val lunch = spent(wallet, 1_000_00, "Lunch")
        show { HistoryRoute() }
        tap("history-$lunch")
        tap("transaction-delete")
        tap("confirm-no")
        assertEquals(9_000_00L, balance(wallet))
        tap("transaction-delete")
        confirm(Action.TRANSACTION_DELETED.done)
        assertEquals(10_000_00L, balance(wallet))
        waitFor("it leaves the list") { !exists("history-$lunch") }
    }

    @Test
    fun `FR-TRX-031 a part that came back is recorded from the expense, leads to it, and can be taken back`() {
        me()
        val wallet = account("Wallet", AccountType.CASH, 10_000_00)
        val lunch = spent(wallet, 1_000_00, "Lunch")
        val restore = showRestorable { HistoryRoute() }
        tap("history-$lunch")
        tap("transaction-refund")
        amount("refund-amount", "400")
        restore()
        tap("refund-save")
        told(Action.EXPENSE_REFUNDED.done, error = false)
        assertEquals(9_400_00L, balance(wallet))
        val back = runBlocking { db.ledger().latestEntry(wallet)!!.transactionId }
        tap("history-$back")
        tap("transaction-refund-of")
        waitFor("its expense") { shown("600,00 COP") || shown("600 COP") }
        tap("transaction-close")
        assertEquals(false, runBlocking { undo!!() }.second)
        assertEquals(10_000_00L - 1_000_00L, balance(wallet))
    }

    @Test
    fun `FR-TRX-030 repeating, correcting and splitting open where each one is done`() {
        me()
        val wallet = account("Wallet", AccountType.CASH, 10_000_00)
        val lunch = spent(wallet, 1_000_00, "Lunch")
        show { HistoryRoute() }
        tap("history-$lunch")
        tap("transaction-repeat")
        assertEquals(Route.NewTransaction(repeatId = lunch), opened.last())
        tap("history-$lunch")
        tap("transaction-edit")
        assertEquals(Route.EditTransaction(lunch), opened.last())
        assertTrue(!exists("transaction-dialog"))
    }

    @Test
    fun `FR-CAT-005 a movement still names its category once it is hidden, and keeps it when its note changes`() {
        me()
        val wallet = account("Wallet", AccountType.CASH, 10_000_00)
        val lunch = spent(wallet, 1_000_00, "Lunch")
        spent(wallet, 500_00, "Bus")
        runBlocking { ok(categories.setVisibility(groceries, false)) }
        show { HistoryRoute() }
        tap("history-$lunch")
        tap("transaction-edit")
        node("reclassify-category")
        assertEquals(false, shown("Category"))
        type("reclassify-note", "Dinner")
        tap("reclassify-save")
        confirm(Action.TRANSACTION_RECLASSIFIED.done)
        assertEquals("Dinner" to groceries, stored(lunch).let { it.note to it.categoryId })
    }
}
