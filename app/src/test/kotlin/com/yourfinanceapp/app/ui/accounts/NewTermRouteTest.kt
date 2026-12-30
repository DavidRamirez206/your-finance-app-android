package com.yourfinanceapp.app.ui.accounts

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
import com.yourfinanceapp.rules.interest.PlanIds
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

/** How the user puts all that a credit card owes in a new term (FR-ACC-040, UI-ACC-011), with the figures of the specification. */
class NewTermRouteTest : RouteTest() {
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
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD, installments = installments, interestFree = free, note = "Laptop")))
    }

    private fun planOf(movement: String) = PlanIds.payment(PlanIds.forTransaction(movement))
    private fun due(payment: String) = runBlocking { db.plans().occurrencesOf(payment).filter { it.state == "pending" }.map { it.principalMinor!! + it.interestMinor!! } }
    private fun pay(purchase: String) = runBlocking { later(); ok(transactions.confirmInstallment(db.plans().occurrencesOf(planOf(purchase)).first { it.state == "pending" }.id, checking)) }
    private fun says(tag: String, text: String) { node(tag).assert(hasAnyDescendant(hasText(text, substring = true))) }

    /** The laptop of the specification with its first two installments paid: 449,129.25 are owed in 10 of 50,000.00. */
    private fun laptop(card: String): String = bought(card, 528_767_06, 12).also { on("2026-12-05"); repeat(2) { _ -> pay(it) } }

    private fun open(card: String) {
        show { CardPurchasesRoute(card) }
        reach("card-purchases-list", "card-new-term")
        tap("card-new-term")
    }

    @Test
    fun `AC-ACC-040-02 AC-ACC-040-11 it says the average rate and what changes, and asks before doing it`() {
        val card = card()
        val laptop = laptop(card)
        on("2026-12-14")
        runBlocking { later(); ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 100_000_00, sourceAccountId = card, destinationAccountId = checking, paymentMethod = PaymentMethod.BANK_TRANSFER, installments = 36))) }
        bought(card, 100_000_00, 1)
        open(card)
        node("term-owed").assertTextEquals("You owe 649.129,25 COP in total")
        node("term-average").assertTextEquals("2,077 % a month, the average of what you owe")
        assertFalse(exists("installments-first") || exists("payment-first"), "nothing was said yet")
        tap("term-confirm")
        told(R.string.msg_c_new_term_range)
        for ((i, count) in listOf("1", "61").withIndex()) {
            type("term-count", count)
            assertFalse(exists("installments-first"))
            tap("term-confirm")
            told(R.string.msg_c_new_term_range, before = i + 1)
        }

        tap("term-36")
        node("term-count").assert(hasText("36"))
        says("installments-first", "Every month from Jan 5, 2027")
        says("installments-first", "25.783,29 COP")
        says("installments-last", "Last, Dec 5, 2029")
        says("installments-interest", "279.069,15 COP")
        node("installments-why").assertTextEquals("You pay the same every month, and each time less of it is interest")
        node("term-difference").assertTextEquals("175.372,81 COP more of interest")
        node("term-starts-interest").assertTextEquals("What had no interest starts to pay it")
        node("payment-first").assertTextEquals("Your payment of Jan 5, 2027 goes from 154.245,16 COP to 25.783,29 COP")
        declined("term-confirm", "term")
        assertEquals(10, due(planOf(laptop)).size)
        tap("term-confirm")
        assertTrue(shown("All you owe will be in 36 installments. This cannot be undone"))
        confirm(Action.CARD_NEW_TERM.done)
        closed("term")
        assertEquals(17_839_33L to 36, due(planOf(laptop)).let { it.first() to it.size })
        // What had no installments is one more part of what the card owes.
        waitFor("nothing without installments") { !exists("card-without-installments") }
        assertEquals("DeferCardDebt", outbox().last().type)
    }

    @Test
    fun `AC-ACC-040-05 the rate that the bank gave takes the place of the average`() {
        val card = card()
        val laptop = laptop(card)
        on("2026-12-14")
        open(card)
        node("term-average").assertTextEquals("2 % a month, the average of what you owe")
        tap("term-24")
        assertFalse(exists("term-starts-interest"), "all of it had interest")
        tap("term-more")
        type("term-rate", "120")
        assertFalse(exists("term-average") || exists("installments-first"))
        tap("term-confirm")
        told(R.string.rate_too_high)
        type("term-rate", "1,2")
        says("installments-first", "21.648,96 COP")
        says("installments-interest", "70.445,73 COP")
        node("term-difference").assertTextEquals("19.574,98 COP more of interest")
        type("term-rate", "0")
        says("installments-first", "18.713,72 COP")
        node("term-difference").assertTextEquals("You save 50.870,75 COP of interest")
        assertFalse(exists("installments-why"))
        type("term-rate", "1,2")
        tap("term-confirm")
        confirm(Action.CARD_NEW_TERM.done)
        assertEquals(List(23) { 21_648_96L } + 21_648_90, due(planOf(laptop)))
    }

    @Test
    fun `AC-ACC-040-06 what is free of interest stays so`() {
        on("2026-12-14")
        val card = card()
        bought(card, 600_000_00, 6, free = true)
        open(card)
        node("term-average").assertTextEquals("Without interest, like what you owe")
        tap("term-12")
        says("installments-first", "50.000 COP")
        assertFalse(exists("term-difference") || exists("term-starts-interest"))
    }

    @Test
    fun `AC-ACC-040-07 when a part starts a month later the first one, the others and the last one are told apart`() {
        val card = card()
        laptop(card)
        on("2026-12-18")
        bought(card, 120_000_00, 1)
        on("2026-12-20")
        open(card)
        tap("term-12")
        says("installments-first", "First, Jan 5, 2027")
        says("installments-first", "42.469,48 COP")
        says("installments-rest", "The others, until Dec 5, 2027")
        says("installments-rest", "53.816,63 COP")
        says("installments-last", "Last, Jan 5, 2028")
        says("installments-last", "11.347,18 COP")
        assertFalse(exists("installments-second"))
        node("installments-why").assertTextEquals("The first one is lower because a part starts a month later")
        node("payment-after").assertTextEquals("The one after it goes from 170.000 COP to 53.816,63 COP")
    }

    @Test
    fun `AC-ACC-040-04 what is overdue goes in the first one`() {
        val card = card()
        val laptop = bought(card, 528_767_06, 12)
        on("2026-11-05")
        pay(laptop)
        on("2026-12-20")
        open(card)
        tap("term-24")
        says("installments-first", "First, Jan 5, 2027")
        says("installments-first", "35.658,92 COP")
        says("installments-last", "The others, until Dec 5, 2028")
        says("installments-last", "25.872,07 COP")
        node("installments-why").assertTextEquals("The first one also has the interest that was waiting")
    }

    @Test
    fun `AC-ACC-040-11 a card that owes nothing has nothing to put in a new term`() {
        val card = card()
        show { CardPurchasesRoute(card); NewTermRoute(card, onDone = { backs++ }) }
        told(R.string.msg_c_new_term_nothing)
        waitFor("it closes") { backs == 1 }
        node("card-purchases-empty")
        assertFalse(exists("card-new-term") || exists("term"))
    }
}
