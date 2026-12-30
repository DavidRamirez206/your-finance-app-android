package com.yourfinanceapp.app.ui.accounts

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.robolectric.shadows.ShadowDialog

/** How the user saves another rate or other days of a credit card that has something in installments (FR-ACC-041, UI-ACC-012). */
class CardFollowRouteTest : RouteTest() {
    private lateinit var checking: String

    @Before
    fun start() {
        me()
        runBlocking { db.ledger().upsertCategory(CategoryEntity("cat-interest", null, "expense", null, "financial_expenses_loans_interest", "must", "cat_finance_loan_interest")) }
        on("2026-10-10")
        checking = account("Checking", AccountType.CHECKING, 900_000_000)
    }

    private fun on(day: String) { deviceNow = Instant.parse("${day}T15:00:00Z") }

    private fun card(): String = runBlocking {
        ok(accounts.create(AccountInput(name = "Visa", description = "Visa", type = AccountType.CREDIT_CARD, currency = "COP", color = "#2E7D32", creditLimitMinor = 5_000_000_000,
            interestRate = BigDecimal("2"), rateType = RateType.MV, cashAdvanceRate = BigDecimal("2.5"), cutoffDay = 15, paymentDay = 5)))
    }

    private fun bought(card: String, amount: Long, installments: Int, free: Boolean = false): String = runBlocking {
        later()
        PlanIds.payment(PlanIds.forTransaction(ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD, installments = installments, interestFree = free, note = "Laptop")))))
    }

    private fun left(payment: String) = runBlocking { db.plans().occurrencesOf(payment).filter { it.state == "pending" }.map { it.dueDate to it.principalMinor!! + it.interestMinor!! } }

    /** The laptop of the specification with its first two installments paid: 449,129.25 are owed in 10 of 50,000.00. */
    private fun laptop(card: String): String = bought(card, 528_767_06, 12).also { payment ->
        on("2026-12-05")
        repeat(2) { runBlocking { later(); ok(transactions.confirmInstallment(db.plans().occurrencesOf(payment).first { it.state == "pending" }.id, checking)) } }
    }

    /** The day of the month on the calendar of [which] day of the card. */
    private fun day(which: String, day: Int) {
        tap("acc-$which-day")
        node("day-dialog")
        val shown = DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH).format(LocalDate.now().withDayOfMonth(day))
        compose.onNode(hasText(shown, substring = true) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        tap("day-save")
        closed("day-dialog")
    }

    private fun monthly(from: String, count: Int) = (0L until count).map { "${LocalDate.parse(from).plusMonths(it)}" }

    @Test
    fun `AC-ACC-041-01 the new rate is also for what is owed when the user says so, seeing what changes`() {
        val card = card()
        val laptop = laptop(card)
        on("2026-12-14")
        show { EditAccountRoute(card) }
        type("acc-rate", "2,3")
        tap("acc-save")
        node("follow-new").assertIsSelected()
        node("follow-too").assertIsNotSelected()
        assertFalse(exists("follow-days") || exists("follow-interest") || exists("payment-first"))
        tap("follow-too")
        node("follow-interest").assertTextEquals("7.880,33 COP more of interest")
        node("payment-first").assertTextEquals("Your payment of Jan 5, 2027 goes from 50.000 COP to 50.788,03 COP")
        assertFalse(exists("follow-others"), "all of it had the rate that changes")
        assertEquals(50_000_00, left(laptop).first().second)
        tap("follow-save")
        told(Action.ACCOUNT_UPDATED.done, error = false)
        closed("follow")
        assertEquals(1, backs)
        assertEquals(List(9) { 50_788_03L } + 50_788_06, left(laptop).map { it.second })
    }

    @Test
    fun `AC-ACC-041-02 only what is new is proposed, and closing the sheet saves nothing`() {
        val card = card()
        val laptop = laptop(card)
        on("2026-12-14")
        val before = left(laptop)
        show { EditAccountRoute(card) }
        type("acc-rate", "1,9")
        tap("acc-save")
        tap("follow-too")
        node("follow-interest").assertTextEquals("You save 2.612,44 COP of interest")
        compose.runOnUiThread { @Suppress("DEPRECATION") ShadowDialog.getShownDialogs().last { it.isShowing }.onBackPressed() }
        closed("follow")
        assertEquals("2" to 0, runBlocking { db.ledger().account(card)!!.interestRate } to backs)
        tap("acc-save")
        tap("follow-save")
        told(Action.ACCOUNT_UPDATED.done, error = false)
        assertEquals("1.9" to before, runBlocking { db.ledger().account(card)!!.interestRate } to left(laptop))
    }

    @Test
    fun `AC-ACC-041-06 AC-ACC-041-03 with other days it says from when they are paid, and that what was charged stays`() {
        val card = card()
        val laptop = laptop(card)
        on("2026-12-20")
        show { EditAccountRoute(card) }
        day("cutoff", 25)
        day("payment", 10)
        tap("acc-save")
        node("follow-days").assertTextEquals("The installments left are paid on day 10 of each month, from Feb 10, 2027")
        node("follow-charged").assertTextEquals("What was already charged is paid on its date")
        assertFalse(exists("follow-new") || exists("follow-too"), "the rate is the same")
        tap("follow-save")
        told(Action.ACCOUNT_UPDATED.done, error = false)
        assertEquals((listOf("2027-01-05") + monthly("2027-02-10", 9)).map { it to 50_000_00L }, left(laptop).map { (date, amount) -> date to (if (amount == 50_000_01L) 50_000_00L else amount) })
    }

    @Test
    fun `AC-ACC-041-04 AC-ACC-041-11 the rate and the days at once, and what keeps its own rate`() {
        val card = card()
        val laptop = laptop(card)
        on("2026-12-14")
        val phone = bought(card, 100_000_00, 4, free = true)
        show { EditAccountRoute(card) }
        type("acc-rate", "2,3")
        day("cutoff", 25)
        day("payment", 10)
        tap("acc-save")
        node("follow-days").assertTextEquals("The installments left are paid on day 10 of each month, from Jan 10, 2027")
        assertFalse(exists("follow-charged"), "nothing was charged yet")
        tap("follow-too")
        node("follow-others").assertTextEquals("What has another rate or no interest stays the same")
        // What changes is told against the new days: only the rate makes a difference.
        node("payment-first").assertTextEquals("Your payment of Jan 10, 2027 goes from 75.000 COP to 75.788,03 COP")
        tap("follow-save")
        told(Action.ACCOUNT_UPDATED.done, error = false)
        assertEquals(monthly("2027-01-10", 10).zip(List(9) { 50_788_03L } + 50_788_06), left(laptop))
        assertEquals(monthly("2027-01-10", 4).map { it to 25_000_00L }, left(phone))
    }

    @Test
    fun `AC-ACC-041-13 when nothing in installments follows the change, the usual question is asked`() {
        val card = card()
        on("2026-12-14")
        bought(card, 100_000_00, 4, free = true)
        show { EditAccountRoute(card) }
        type("acc-rate", "2,3")
        tap("acc-save")
        waitFor("the usual question") { shown("Save the changes?") }
        assertFalse(exists("follow"))
        confirm(Action.ACCOUNT_UPDATED.done)
        assertEquals("2.3", runBlocking { db.ledger().account(card)!!.interestRate })
    }
}
