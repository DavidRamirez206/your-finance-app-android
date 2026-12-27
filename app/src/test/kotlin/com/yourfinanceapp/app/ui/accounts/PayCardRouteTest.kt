package com.yourfinanceapp.app.ui.accounts

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import com.yourfinanceapp.app.accounts.domain.CardToPay
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.statistics.domain.StatisticsSource
import com.yourfinanceapp.app.statistics.domain.StatisticsUseCases
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.transactions.NewTransactionRoute
import com.yourfinanceapp.rules.account.CardDebt
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.time.PeriodOption
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** Paying a credit card: what was bought with it is the expense, and paying it only moves money (DEC-236). */
class PayCardRouteTest : RouteTest() {
    private val statistics by lazy { StatisticsUseCases(StatisticsSource(db, DeviceRates(db), clock)) }

    private fun bought(card: String, amountMinor: Long, installments: Int = 1): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amountMinor, accountId = card, categoryId = restaurant,
            paymentMethod = PaymentMethod.CREDIT_CARD, installments = installments)))
    }

    private fun paid(from: String, card: String, amountMinor: Long, arrives: Long? = null) = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = amountMinor, sourceAccountId = from, destinationAccountId = card,
            destinationAmountMinor = arrives, paymentMethod = PaymentMethod.BANK_TRANSFER)))
        later()
    }

    private fun toPay(card: String): CardToPay? = runBlocking { accounts.cardToPay(card) }

    @Test
    fun `AC-ACC-023-01 a card says what it owes, what goes by installments and what is left to pay`() {
        me()
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        val card = visa()
        bought(card, 40_000_000, installments = 4)
        bought(card, 20_000_000)
        show { AccountDetailRoute(card) }
        node("card-owed-total").assert(hasAnyDescendant(hasText("600.000 COP")))
        node("card-in-installments").assert(hasAnyDescendant(hasText("400.000 COP")))
        node("card-to-pay").assert(hasAnyDescendant(hasText("200.000 COP")))
        node("card-once").assertTextEquals("Paying it is not an expense: what you bought with it is")
        tap("card-installments")
        tap("card-pay")
        assertEquals(listOf(Route.PlannedPayments, Route.NewTransaction(checking, type = "transfer", toAccountId = card, amountMinor = 20_000_000)), opened)
    }

    @Test
    fun `AC-ACC-023-02 paying the card moves the money and adds no expense`() {
        me()
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        val card = visa()
        bought(card, 60_000_000)
        later()
        show { NewTransactionRoute(checking, "transfer", toAccountId = card, amountMinor = 60_000_000) }
        waitFor("the card and what it owes") { shown("Visa") && shown("600.000,00") }
        node("pays-debt").assertTextEquals("This pays what you owe: it is not a new expense")
        // The amount is there to be read, not to be typed over.
        assertFalse(exists("key-save"))
        saved()
        assertEquals(listOf(40_000_000L, 0L), listOf(balance(checking), balance(card)))
        assertEquals(60_000_000L, runBlocking { statistics.cashFlow(PeriodOption.THIS_MONTH).expensesMinor })
        assertNull(toPay(card))
    }

    @Test
    fun `AC-ACC-023-03 the account that paid it last is proposed while it has enough money`() {
        me()
        val checking = account("Checking", AccountType.CHECKING, 500_000_000)
        val savings = account("Savings", AccountType.SAVINGS, 30_000_000)
        val card = visa()
        bought(card, 50_000_000)
        assertEquals(checking, toPay(card)!!.payFrom)
        paid(savings, card, 10_000_000)
        // 400,000.00 are left to pay and Savings has 200,000.00.
        assertEquals(CardToPay(CardDebt(40_000_000, 0), checking, 40_000_000), toPay(card))
        paid(checking, card, 25_000_000)
        paid(savings, card, 5_000_000)
        assertEquals(CardToPay(CardDebt(10_000_000, 0), savings, 10_000_000), toPay(card))
    }

    @Test
    fun `AC-ACC-023-04 paid from an account in another currency, that account is proposed without an amount`() {
        me()
        currencies("USD" to "1", "COP" to "4000")
        account("Checking", AccountType.CHECKING, 500_000_000)
        val dollars = account("Dollars", AccountType.SAVINGS, 100_000, currency = "USD")
        val card = visa()
        bought(card, 50_000_000)
        paid(dollars, card, 2_500, arrives = 10_000_000)
        assertEquals(CardToPay(CardDebt(40_000_000, 0), dollars, null), toPay(card))
    }

    @Test
    fun `AC-ACC-023-05 a purchase all in installments is paid from the planned payments, and a card without debt has nothing to pay`() {
        me()
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        val card = visa()
        assertNull(toPay(card))
        assertNull(toPay(checking))
        bought(card, 40_000_000, installments = 4)
        show { AccountDetailRoute(card) }
        node("card-installments")
        assertFalse(exists("card-pay"))
    }

    @Test
    fun `BR-SET-002 with hidden amounts what a card owes is not shown`() {
        me()
        val card = visa(balance = -30_000_000)
        show(hide = true) { AccountDetailRoute(card) }
        node("card-owed-total")
        assertFalse(shown("300.000", substring = true))
    }

    @Test
    fun `AC-ACC-030-03 the last statement is proposed first, and what was bought after the cut waits`() {
        me()
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        val card = visa()
        val today = runBlocking { clock.now().let { it.instant.atZone(java.time.ZoneId.of(it.zone)).toLocalDate() } }
        // Cut yesterday, so what is bought today is in the next statement.
        val cut = today.minusDays(1)
        runBlocking { db.ledger().updateAccount(db.ledger().account(card)!!.copy(cutoffDay = cut.dayOfMonth, paymentDay = 5)) }
        runBlocking {
            later()
            ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 30_000_000, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD, occurredOn = cut)))
            later()
            ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 10_000_000, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD)))
        }
        val owed = toPay(card)!!
        assertEquals(CardDebt(40_000_000, 0), owed.debt)
        assertEquals(30_000_000L to 30_000_000L, owed.statement!!.billedMinor to owed.amountMinor)
        assertEquals(checking, owed.payFrom)
        show { AccountDetailRoute(card) }
        node("card-billed")
        node("card-pay-by")
        node("card-next-cut")
    }
}
