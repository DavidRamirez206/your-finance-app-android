package com.yourfinanceapp.app.ui.accounts

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.planned.PlannedDetailRoute
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.transactions.HistoryRoute
import com.yourfinanceapp.rules.account.CardCharging
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.interest.PrepayMode
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test

/** How the user changes the installments of something in a credit card (FR-ACC-039, UI-ACC-010), with the figures of the specification. */
class ChangeInstallmentsRouteTest : RouteTest() {
    private lateinit var checking: String

    @Before
    fun start() {
        me()
        runBlocking { db.ledger().upsertCategory(CategoryEntity("cat-interest", null, "expense", null, "financial_expenses_loans_interest", "must", "cat_finance_loan_interest")) }
        on("2026-10-10")
        checking = account("Checking", AccountType.CHECKING, 900_000_000)
    }

    private fun on(day: String) { deviceNow = Instant.parse("${day}T15:00:00Z") }

    private fun card(charging: CardCharging = CardCharging()): String = runBlocking {
        ok(accounts.create(AccountInput(name = "Visa", description = "Visa", type = AccountType.CREDIT_CARD, currency = "COP", color = "#2E7D32", creditLimitMinor = 5_000_000_000,
            interestRate = BigDecimal("2"), rateType = RateType.MV, cutoffDay = 15, paymentDay = 5))).also { ok(accounts.setCharging(it, charging)) }
    }

    private fun bought(card: String, amount: Long, installments: Int, free: Boolean = false): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD, installments = installments, interestFree = free, note = "Laptop")))
    }

    /** The planned payment of the installments of [purchase]. */
    private fun planOf(purchase: String) = PlanIds.payment(PlanIds.forTransaction(purchase))
    private fun due(purchase: String) = runBlocking { db.plans().occurrencesOf(planOf(purchase)).filter { it.state == "pending" }.map { it.principalMinor!! + it.interestMinor!! } }
    private fun pay(purchase: String) = runBlocking { later(); ok(transactions.confirmInstallment(db.plans().occurrencesOf(planOf(purchase)).first { it.state == "pending" }.id, checking)) }
    private fun says(tag: String, text: String) { node(tag).assert(hasAnyDescendant(hasText(text, substring = true))) }

    /** The laptop of the specification with its first two installments paid: 449,129.25 are owed in 10 of 50,000.00. */
    private fun laptop(charging: CardCharging = CardCharging()): String = bought(card(charging), 528_767_06, 12).also { on("2026-12-05"); repeat(2) { _ -> pay(it) } }

    @Test
    fun `AC-ACC-039-01 AC-ACC-039-02 AC-ACC-039-12 it opens with what it has and says what changes before it does`() {
        val laptop = laptop()
        on("2026-12-14")
        show { PlannedDetailRoute(planOf(laptop)) }
        tap("planned-installments")
        node("change-left").assert(hasText("10"))
        says("change-interest", "2 % a month")
        says("installments-first", "Every month from Jan 5, 2027")
        says("installments-interest", "50.870,75 COP")
        assertFalse(exists("change-stays") || exists("change-difference") || exists("payment-first") || exists("change-take-back"), "nothing changes yet, and two were paid")
        tap("change-confirm")
        told(R.string.chg_same)

        type("change-left", "5")
        node("change-difference").assertTextEquals("You save 23.567,29 COP of interest")
        type("change-left", "61")
        assertFalse(exists("installments-first"))
        tap("change-confirm")
        told(R.string.msg_c_installments_range, before = 1)
        type("change-left", "")
        tap("change-confirm")
        told(R.string.msg_c_installments_range, before = 2)

        type("change-left", "20")
        says("installments-first", "27.467,27 COP")
        says("installments-last", "Last, Aug 5, 2028")
        node("change-difference").assertTextEquals("49.345,42 COP more of interest")
        node("payment-first").assertTextEquals("Your payment of Jan 5, 2027 goes from 50.000 COP to 27.467,27 COP")
        assertEquals(10, due(laptop).size)
        tap("change-confirm")
        told(Action.CARD_INSTALLMENTS_CHANGED.done, error = false, before = 3)
        closed("change")
        assertEquals(List(19) { 27_467_27L } + 27_467_29, due(laptop))
        assertEquals(0, backs)
    }

    @Test
    fun `AC-ACC-039-03 AC-ACC-039-06 what was charged does not change, and the rest takes another rate`() {
        val laptop = laptop()
        on("2026-12-20")
        show { PlannedDetailRoute(planOf(laptop)) }
        tap("planned-installments")
        node("change-stays").assertTextEquals("The one of Jan 5, 2027 was already charged and does not change")
        node("change-left").assert(hasText("9"))
        says("installments-first", "Every month from Feb 5, 2027")
        tap("change-more")
        type("change-rate", "120")
        tap("change-confirm")
        told(R.string.rate_too_high)
        type("change-rate", "1,2")
        says("installments-first", "48.109,77 COP")
        says("installments-interest", "24.876,08 COP")
        tap("change-interest")
        assertFalse(exists("change-rate"), "without interest it has no rate")
        says("installments-interest", "0 COP")
        tap("change-interest")
        says("installments-first", "48.109,77 COP")
        tap("change-confirm")
        told(Action.CARD_INSTALLMENTS_CHANGED.done, error = false, before = 1)
        assertEquals(50_000_00, due(laptop).first())
        assertEquals(10, due(laptop).size)
        assertEquals(0, BigDecimal("0.012").compareTo(runBlocking { db.plans().payment(planOf(laptop))!!.terms!!.monthlyRate }))
    }

    @Test
    fun `AC-ACC-039-04 AC-ACC-039-13 from the detail of a purchase to its installments, with interest and then without any`() {
        on("2026-12-14")
        val table = bought(card(), 400_000_00, 4, free = true)
        show { HistoryRoute(); PlannedDetailRoute(planOf(table)) }
        tap("history-$table")
        tap("transaction-installments")
        assertEquals(listOf<Route>(Route.PlannedDetail(planOf(table))), opened)
        tap("planned-installments")
        assertFalse(exists("change-more"), "without interest it has no rate")
        says("installments-interest", "0 COP")
        tap("change-interest")
        says("change-interest", "2 % a month, that of your card")
        node("change-difference").assertTextEquals("20.198 COP more of interest")
        type("change-left", "12")
        says("installments-first", "37.823,84 COP")
        tap("change-confirm")
        told(Action.CARD_INSTALLMENTS_CHANGED.done, error = false)
        closed("change")
        assertEquals(12 to false, runBlocking { db.ledger().transaction(table)!!.let { it.installments to it.interestFree } })

        tap("planned-installments")
        type("change-left", "1")
        tap("change-interest")
        node("change-none").assertTextEquals("Without installments: you pay all of it")
        node("change-difference").assertTextEquals("You save 53.886,06 COP of interest")
        node("payment-first").assertTextEquals("Your payment of Jan 5, 2027 goes from 37.823,84 COP to 400.000 COP")
        tap("change-confirm")
        told(Action.CARD_INSTALLMENTS_CHANGED.done, error = false, before = 1)
        waitFor("it leaves its detail") { backs == 1 }
        assertTrue(due(table).isEmpty())
    }

    @Test
    fun `AC-ACC-039-07 the first one with the interest that was waiting is told apart`() {
        on("2026-10-20")
        val laptop = bought(card(CardCharging(firstInterestFree = true)), 600_000_00, 6)
        on("2026-12-05")
        pay(laptop)
        on("2026-12-14")
        show { PlannedDetailRoute(planOf(laptop)) }
        tap("planned-installments")
        type("change-left", "12")
        says("installments-first", "First, Jan 5, 2027")
        says("installments-first", "59.741,68 COP")
        says("installments-last", "The others, until Dec 5, 2027")
        says("installments-last", "47.741,68 COP")
        node("installments-why").assertTextEquals("The first one also has the interest that was waiting")
        assertFalse(exists("installments-second"))
    }

    @Test
    fun `AC-ACC-039-09 after a payment ahead that took installments away, only the last one is lower`() {
        val laptop = laptop()
        on("2026-12-14")
        runBlocking { later(); ok(transactions.prepayInstallments(planOf(laptop), checking, 100_000_00, PrepayMode.FEWER)) }
        show { PlannedDetailRoute(planOf(laptop)) }
        tap("planned-installments")
        node("change-left").assert(hasText("8"))
        says("installments-first", "Every month from Jan 5, 2027")
        says("installments-last", "Last, Aug 5, 2027")
        says("installments-last", "29.912,12 COP")
        assertFalse(exists("installments-second"))
        node("installments-why").assertTextEquals("You pay the same every month, and each time less of it is interest")
    }

    @Test
    fun `AC-ACC-039-11 with nothing left to change it only says so, and can be taken out while none was paid`() {
        on("2026-10-20")
        val visa = card()
        val paid = bought(visa, 100_000_00, 2)
        val kept = bought(visa, 80_000_00, 2)
        on("2026-12-20")
        pay(paid)
        var plan by mutableStateOf(planOf(paid))
        show { key(plan) { PlannedDetailRoute(plan) } }
        tap("planned-installments")
        told(R.string.msg_c_change_nothing_left)
        assertFalse(exists("change"))
        plan = planOf(kept)
        waitFor("the other one") { exists("occurrence-${runBlocking { db.plans().occurrencesOf(plan).first().id }}") }
        tap("planned-installments")
        node("change-nothing").assertTextEquals("What is left was already charged and does not change")
        assertFalse(exists("change-left") || exists("change-confirm"))
        tap("change-take-back")
        confirm(Action.CARD_DEFER_TAKEN_BACK.done)
        assertTrue(due(kept).isEmpty())
        assertEquals(1, runBlocking { db.ledger().transaction(kept)!!.installments })
    }

    @Test
    fun `BR-ACC-042 a loan offers no other installments`() {
        val loan = runBlocking {
            ok(accounts.create(AccountInput(name = "Loan", description = "Loan", type = AccountType.LOAN, currency = "COP", color = "#2E7D32", initialBalanceMinor = -1_000_000_00, creditLimitMinor = 1_000_000_00, interestRate = BigDecimal("1"), rateType = RateType.MV, termMonths = 12)))
        }
        show { PlannedDetailRoute(PlanIds.payment(PlanIds.forAccount(loan))) }
        node("planned-prepay")
        assertFalse(exists("planned-installments"))
    }
}
