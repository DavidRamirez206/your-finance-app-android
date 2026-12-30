package com.yourfinanceapp.app.ui.accounts

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.statistics.domain.StatisticsSource
import com.yourfinanceapp.app.statistics.domain.StatisticsUseCases
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.time.PeriodOption
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** What a credit card owes and its payment (FR-ACC-023): what was bought with it is the expense, and paying it only moves money (DEC-236). */
class PayCardRouteTest : RouteTest() {
    private val statistics by lazy { StatisticsUseCases(StatisticsSource(db, DeviceRates(db), clock)) }

    private fun bought(card: String, amountMinor: Long, installments: Int = 1, on: LocalDate? = null): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amountMinor, accountId = card, categoryId = restaurant,
            paymentMethod = PaymentMethod.CREDIT_CARD, installments = installments, occurredOn = on)))
    }

    private fun paid(from: String, card: String, amountMinor: Long, arrives: Long? = null) = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = amountMinor, sourceAccountId = from, destinationAccountId = card,
            destinationAmountMinor = arrives, paymentMethod = PaymentMethod.BANK_TRANSFER)))
        later()
    }

    private fun owed(card: String) = runBlocking { accounts.cardBook(card)!!.cost.owedMinor }
    private fun says(tag: String, text: String) { node(tag).assert(hasAnyDescendant(hasText(text))) }
    /** What the sheet proposes, which follows the card while it is open. */
    private fun proposes(amount: String, from: String) = waitFor("$amount from $from") { shown("Minimum: $amount COP") && shown("Account that pays: $from") }

    private fun openSheet(card: String) {
        show { AccountDetailRoute(card) }
        tap("card-pay")
        node("pay-card")
    }

    @Test
    fun `AC-ACC-023-01 a card says what it owes, what goes by installments and what is left to pay`() {
        me()
        val card = visa()
        bought(card, 40_000_000, installments = 4)
        bought(card, 20_000_000)
        show { AccountDetailRoute(card) }
        says("card-owed-total", "600.000 COP")
        says("card-in-installments", "400.000 COP")
        says("card-to-pay", "200.000 COP")
        node("card-once").assertTextEquals("Paying it is not an expense: what you bought with it is")
        tap("card-purchases")
        assertEquals(listOf<Route>(Route.CardPurchases(card)), opened)
    }

    @Test
    fun `AC-ACC-023-02 paying the card moves the money and adds no expense`() {
        me()
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        val card = visa()
        bought(card, 60_000_000)
        later()
        openSheet(card)
        says("pay-amount", "600.000,00")
        node("pay-interest").assertTextEquals("This pays what you owe: it is not a new expense")
        node("pay-nothing-left").assertTextEquals("You will owe nothing")
        assertFalse(exists("pay-everything") || exists("payment-first"), "the minimum is everything")
        val before = notices.size
        tap("pay-confirm")
        told(Action.CARD_PAID.done, error = false, before)
        closed("pay-card")
        assertEquals(listOf(40_000_000L, 0L), listOf(balance(checking), balance(card)))
        assertEquals(60_000_000L, runBlocking { statistics.cashFlow(PeriodOption.THIS_MONTH).expensesMinor })
        waitFor("nothing to pay") { !exists("card-pay") }
    }

    @Test
    fun `AC-ACC-023-03 the account that paid it last is proposed while it has enough money`() {
        me()
        val checking = account("Checking", AccountType.CHECKING, 500_000_000)
        val savings = account("Savings", AccountType.SAVINGS, 30_000_000)
        val card = visa()
        bought(card, 50_000_000)
        openSheet(card)
        proposes("500.000", from = "Checking")
        // 400,000.00 are left to pay and Savings has 200,000.00.
        paid(savings, card, 10_000_000)
        proposes("400.000", from = "Checking")
        paid(checking, card, 25_000_000)
        paid(savings, card, 5_000_000)
        proposes("100.000", from = "Savings")
    }

    @Test
    fun `AC-ACC-023-04 paid from an account in another currency, that account is proposed`() {
        me()
        currencies("USD" to "1", "COP" to "4000")
        account("Checking", AccountType.CHECKING, 500_000_000)
        val dollars = account("Dollars", AccountType.SAVINGS, 100_000, currency = "USD")
        val card = visa()
        bought(card, 50_000_000)
        openSheet(card)
        proposes("500.000", from = "Checking")
        assertFalse(exists("pay-converted"))
        paid(dollars, card, 2_500, arrives = 10_000_000)
        proposes("400.000", from = "Dollars")
        node("pay-converted-amount").assertTextEquals("100,00 USD leave the account")
    }

    @Test
    fun `AC-ACC-023-05 a card with only installments asks for the first one, and one without debt has nothing to pay`() {
        me()
        runBlocking { db.ledger().upsertCategory(CategoryEntity("cat-interest", null, "expense", null, "financial_expenses_loans_interest", "must", "cat_finance_loan_interest")) }
        val card = visa()
        show { AccountDetailRoute(card) }
        node("card-cost")
        assertFalse(exists("card-pay"))
        bought(card, 40_000_000, installments = 4)
        waitFor("its first installment") { shown("105.049,50 COP") }
        tap("card-pay")
        node("pay-interest").assertTextEquals("Only 8.000 COP of interest is an expense: the rest pays what you owe")
    }

    @Test
    fun `BR-SET-002 with hidden amounts what a card owes is not shown`() {
        me()
        val card = visa(balance = -30_000_000)
        show(hide = true) { AccountDetailRoute(card) }
        node("card-owed-total")
        assertFalse(shown("300.000", substring = true))
        tap("card-pay")
        node("pay-minimum")
        assertFalse(shown("300.000 COP", substring = true))
    }

    @Test
    fun `AC-ACC-030-03 the last statement is proposed first, and what was bought after the cut waits`() {
        me()
        account("Checking", AccountType.CHECKING, 100_000_000)
        val card = visa()
        val today = runBlocking { clock.now().let { it.instant.atZone(java.time.ZoneId.of(it.zone)).toLocalDate() } }
        // Cut yesterday, so what is bought today is in the next statement.
        val cut = today.minusDays(1)
        runBlocking { db.ledger().updateAccount(db.ledger().account(card)!!.copy(cutoffDay = cut.dayOfMonth, paymentDay = 5)) }
        bought(card, 30_000_000, on = cut)
        bought(card, 10_000_000)
        assertEquals(40_000_000L, owed(card))
        show { AccountDetailRoute(card) }
        says("card-minimum", "300.000 COP")
        node("card-pay-by")
        node("card-next-cut")
        tap("card-pay")
        proposes("300.000", from = "Checking")
        says("pay-everything", "Everything today: 400.000 COP")
    }

    @Test
    fun `AC-TRX-034-01 the cashback of a card is an income that lowers what it owes, and goes while it is the latest`() {
        me()
        runBlocking { db.ledger().upsertCategory(CategoryEntity("cat-refunds", null, "income", null, "income_refunds", icon = "cat_income_refund")) }
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        val card = visa()
        bought(card, 30_000_000)
        later()
        show { AccountDetailRoute(card) }
        tap("card-cashback")
        amount("cashback-amount", "35000")
        tap("cashback-save")
        assertEquals(-26_500_000L, balance(card))
        assertEquals(26_500_000L, owed(card))
        val made = runBlocking { db.ledger().transaction(db.ledger().latestEntry(card)!!.transactionId)!! }
        assertEquals(listOf("income", "card_cashback", null, "bank_transfer", "cat-refunds"), listOf(made.type, made.origin, made.originRef, made.paymentMethod, made.categoryId))
        assertEquals("RecordCardCashback", outbox().last().type)
        runBlocking {
            // Neither fully edited nor repeated; deleted while it is the latest.
            assertEquals(listOf(false, true, true), transactions.actions(made.id).let { listOf(it.fullEdit, it.reclassify, it.delete) })
            assertEquals("BR-TRX-034", rule(transactions.cardCashback(checking, 100)))
            assertEquals("BR-TRX-001", rule(transactions.cardCashback(card, 0)))
            ok(transactions.delete(made.id))
        }
        assertEquals(-30_000_000L, balance(card))
    }

    @Test
    fun `BR-TRX-034 only a credit card has where to record its cashback`() {
        me()
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        show { AccountDetailRoute(checking) }
        node("account-detail")
        assertFalse(exists("card-cashback"))
    }
}
