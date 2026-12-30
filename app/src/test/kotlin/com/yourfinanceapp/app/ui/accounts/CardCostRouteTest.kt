package com.yourfinanceapp.app.ui.accounts

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.shell.Route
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
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test

/** What a card asks for and what its debt costs, whole and by purchase (FR-ACC-035, FR-ACC-036, UI-ACC-008), with the card of the specification. */
class CardCostRouteTest : RouteTest() {
    private lateinit var checking: String

    @Before
    fun start() {
        me()
        runBlocking { db.ledger().upsertCategory(CategoryEntity("cat-interest", null, "expense", null, "financial_expenses_loans_interest", "must", "cat_finance_loan_interest")) }
        on("2026-10-10")
        checking = account("Checking", AccountType.CHECKING, 900_000_000)
    }

    private fun on(day: String) { deviceNow = Instant.parse("${day}T15:00:00Z") }

    private fun card(cutoffDay: Int? = 15, paymentDay: Int? = 5): String = runBlocking {
        ok(accounts.create(AccountInput(name = "Visa", description = "Visa", type = AccountType.CREDIT_CARD, currency = "COP", color = "#2E7D32", creditLimitMinor = 5_000_000_000,
            interestRate = BigDecimal("2"), rateType = RateType.MV, cashAdvanceRate = BigDecimal("2.5"), cutoffDay = cutoffDay, paymentDay = paymentDay)))
    }

    private fun bought(card: String, amount: Long, installments: Int = 1, note: String? = null, interestInOne: Boolean = false): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD,
            installments = installments, note = note, interestInOne = interestInOne)))
    }

    private fun advance(card: String, amount: Long, installments: Int): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = amount, sourceAccountId = card, destinationAccountId = checking, paymentMethod = PaymentMethod.BANK_TRANSFER, installments = installments)))
    }

    private fun planOf(origin: String) = PlanIds.payment(PlanIds.forTransaction(origin))

    private fun pay(origin: String) = runBlocking { later(); ok(transactions.confirmInstallment(db.plans().occurrencesOf(planOf(origin)).first { it.state == "pending" }.id, checking)) }

    private fun visa(): Pair<String, String> {
        val card = card()
        val laptop = bought(card, 528_767_06, 12, "Laptop")
        on("2026-11-05"); pay(laptop)
        on("2026-12-05"); pay(laptop)
        on("2026-12-14")
        return card to laptop
    }

    private fun says(tag: String, amount: String) { node(tag).assert(hasAnyDescendant(hasText(amount))) }

    @Test
    fun `AC-ACC-035-02 the card says its payments, what it owes and what that costs`() {
        val (card, _) = visa()
        bought(card, 100_000_00)
        on("2026-12-20")
        show { AccountDetailRoute(card) }
        says("card-minimum", "150.000 COP")
        node("card-pay-by").assertTextEquals("Pay it until Jan 5, 2027")
        node("card-next").assertTextEquals("The next one will be 50.000 COP")
        says("card-owed-total", "549.129,25 COP")
        says("card-in-installments", "449.129,25 COP")
        says("card-to-pay", "100.000 COP")
        says("card-interest-expected", "71.232,94 COP")
        says("card-interest-paid", "20.362,19 COP")
        says("card-total", "600.000 COP")
        node("card-next-cut").assertTextEquals("Next cut-off: Jan 15, 2027. What you buy later is paid in the following statement")
        assertFalse(exists("card-interest-saved") || exists("card-late") || exists("card-no-days"))
        tap("card-purchases")
        assertEquals(Route.CardPurchases(card), opened.last())
    }

    @Test
    fun `AC-ACC-035-01 a card that owes nothing says 0 and asks for nothing`() {
        val card = card()
        show { AccountDetailRoute(card) }
        for (tag in listOf("card-minimum", "card-owed-total", "card-interest-expected", "card-interest-paid", "card-total")) says(tag, "0 COP")
        for (tag in listOf("card-pay-by", "card-next", "card-once", "card-pay", "card-purchases", "card-cost-hint", "card-in-installments")) assertFalse(exists(tag), tag)
    }

    @Test
    fun `AC-ACC-035-05 AC-ACC-035-06 what was saved and what is late are told while there is something`() {
        val (card, laptop) = visa()
        runBlocking { later(); ok(transactions.prepayInstallments(planOf(laptop), checking, 100_000_00, PrepayMode.FEWER)) }
        on("2027-01-08")
        show { AccountDetailRoute(card) }
        says("card-interest-saved", "20.087,88 COP")
        node("card-pay-by").assertTextEquals("It was due on Jan 5, 2027")
        assertFalse(exists("card-late"))
    }

    @Test
    fun `AC-ACC-035-06 after the next cut the payment has a new date and says how much of it is late`() {
        val (card, _) = visa()
        on("2027-01-20")
        show { AccountDetailRoute(card) }
        says("card-minimum", "100.000 COP")
        node("card-pay-by").assertTextEquals("Pay it until Feb 5, 2027")
        node("card-late").assertTextEquals("50.000 COP of it is late")
    }

    @Test
    fun `AC-ACC-035-08 a card without its days says that they are missing, and one no longer used says nothing`() {
        val card = card(cutoffDay = null, paymentDay = null)
        bought(card, 30_000_00)
        show { AccountDetailRoute(card) }
        says("card-minimum", "30.000 COP")
        node("card-no-days").assertTextEquals("Edit the card and add its cut-off and payment days to know until when to pay")
        assertFalse(exists("card-pay-by") || exists("card-next-cut"))
        runBlocking {
            later()
            ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 30_000_00, sourceAccountId = checking, destinationAccountId = card, paymentMethod = PaymentMethod.BANK_TRANSFER)))
            later()
            ok(accounts.disable(card))
        }
        waitFor("a disabled card") { !exists("card-cost") }
    }

    @Test
    fun `AC-ACC-035-10 with hidden amounts no figure of what a card costs is shown`() {
        val (card, laptop) = visa()
        bought(card, 100_000_00)
        show(hide = true) { AccountDetailRoute(card); CardPurchasesRoute(card) }
        node("card-next")
        node("purchase-${planOf(laptop)}-next")
        for (figure in listOf("50.000", "549.129", "71.232", "20.362", "600.000", "528.767")) assertFalse(shown(figure, substring = true), figure)
    }

    @Test
    fun `AC-ACC-036-01 each purchase and cash advance says what is left of it and what it costs`() {
        val (card, laptop) = visa()
        val cash = advance(card, 100_000_00, 36)
        val shoes = bought(card, 100_000_00, 1, interestInOne = true)
        bought(card, 30_000_00)
        on("2026-12-20")
        show { CardPurchasesRoute(card) }
        val first = "purchase-${planOf(laptop)}"
        reach("card-purchases-list", first)
        node("$first-name").assertTextEquals("Laptop")
        node("$first-left").assertTextEquals("10 of 12 installments left")
        node("$first-next").assertTextEquals("Next: 50.000 COP on Jan 5, 2027")
        node("$first-last").assertTextEquals("Last: Oct 5, 2027")
        says("$first-owed", "449.129,25 COP")
        says("$first-interest-expected", "71.232,94 COP")
        says("$first-interest-paid", "20.362,19 COP")
        says("$first-total", "500.000 COP")
        val second = "purchase-${planOf(cash)}"
        reach("card-purchases-list", second)
        node("$second-name").assertTextEquals("Cash advance")
        node("$second-left").assertTextEquals("36 of 36 installments left")
        says("$second-interest-expected", "52.825,59 COP")
        // One in a single installment expects nothing, and its interest is part of what is left to pay.
        val one = "purchase-${planOf(shoes)}"
        reach("card-purchases-list", one)
        node("$one-name").assertTextEquals("food_drinks_restaurant")
        node("$one-left").assertTextEquals("1 of 1 installments left")
        says("$one-interest", "2.000 COP")
        says("$one-total", "102.000 COP")
        assertFalse(exists("$one-interest-expected") || exists("$one-last"))
        reach("card-purchases-list", "card-without-installments")
        says("card-without-installments-total", "30.000 COP")
        reach("card-purchases-list", first)
        tap(first)
        assertEquals(Route.PlannedDetail(planOf(laptop)), opened.last())
    }

    @Test
    fun `AC-ACC-036-04 one paid whole is no longer listed, and without any there is nothing to pay`() {
        val card = card()
        val tv = bought(card, 100_000_00, 2)
        show { CardPurchasesRoute(card) }
        node("purchase-${planOf(tv)}")
        repeat(2) { pay(tv) }
        waitFor("nothing to pay") { exists("card-purchases-empty") }
        assertFalse(exists("purchase-${planOf(tv)}") || exists("card-without-installments"))
    }
}
