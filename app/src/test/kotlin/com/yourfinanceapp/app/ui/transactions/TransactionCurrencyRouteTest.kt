package com.yourfinanceapp.app.ui.transactions

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.OriginalAmount
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** Movements typed in one currency and recorded in another, from the form to what is kept and shown (DEC-227, BR-TRX-027). */
class TransactionCurrencyRouteTest : RouteTest() {
    private fun keys(digits: String) = digits.forEach { tap("key-$it") }

    private fun typeIn(currency: String) {
        tap("amount-currency")
        tap("amount-currency-list-$currency")
    }

    private fun latest(account: String): TransactionEntity = runBlocking { db.ledger().transaction(db.ledger().latestEntry(account)!!.transactionId)!! }

    @Test
    fun `AC-TRX-001-07 an income paid in another currency is recorded in the account's and keeps what was paid`() {
        me()
        currencies("USD" to "1", "COP" to "4100")
        val checking = account("Checking", AccountType.CHECKING)
        show { NewTransactionRoute(checking, "income") }
        keys("100")
        typeIn("USD")
        node("amount-converted-amount").assertTextEquals("Recorded as 410.000,00 COP")
        node("amount-converted-rate").assertTextContains("1 USD = 4.100,00 COP", substring = true)
        tap("choose-category")
        tap("pick-$salary")
        tap("method-${PaymentMethod.BANK_TRANSFER.code}")
        tap("save-transaction")
        confirm(Action.TRANSACTION_RECORDED.done)
        assertEquals(41_000_000L, balance(checking))
        assertEquals(listOf<Any?>(41_000_000L, "COP", 10_000L, "USD"), latest(checking).let { listOf(it.amountMinor, it.currency, it.originalAmountMinor, it.originalCurrency) })
        assertEquals(1, backs)
    }

    @Test
    fun `AC-TRX-002-11 an expense in the local currency from a foreign account counts as exactly what was paid`() {
        me()
        currencies("USD" to "1", "COP" to "4100")
        val dollars = account("Dollars", AccountType.SAVINGS, 10_000, currency = "USD")
        show { NewTransactionRoute(dollars) }
        keys("13000")
        typeIn("COP")
        node("amount-converted-amount").assertTextEquals("Recorded as 3,17 USD")
        tap("choose-category")
        tap("pick-$restaurant")
        tap("method-${PaymentMethod.CASH.code}")
        tap("save-transaction")
        confirm(Action.TRANSACTION_RECORDED.done)
        assertEquals(9_683L, balance(dollars))
        val recorded = latest(dollars)
        assertEquals(1_300_000L to "COP", recorded.originalAmountMinor to recorded.originalCurrency)
        // Not 12,997.00, which 3.17 USD would be at the rate of the day.
        assertEquals(1_300_000L, runBlocking { DeviceRates(db).toLocal(recorded.amountMinor, recorded.currency, LocalDate.parse("2026-03-10"), recorded.localRate) })
    }

    @Test
    fun `AC-TRX-002-12 what an account holds is compared in its own currency`() {
        me()
        currencies("USD" to "1", "COP" to "4100")
        val dollars = account("Dollars", AccountType.SAVINGS, 1_000, currency = "USD")
        show { NewTransactionRoute(dollars) }
        keys("50000")
        typeIn("COP")
        node("amount-over-balance").assertTextEquals("More than the account holds: 10,00 USD")
        tap("choose-category")
        tap("pick-$restaurant")
        tap("method-${PaymentMethod.CASH.code}")
        tap("save-transaction")
        told(R.string.msg_c_insufficient_balance)
        assertEquals(1_000L, balance(dollars))
    }

    @Test
    fun `AC-TRX-003-04 a transfer between currencies arrives converted at the rate of the day`() {
        me()
        currencies("USD" to "1", "COP" to "4000")
        val dollars = account("Dollars", AccountType.SAVINGS, 50_000, currency = "USD")
        val checking = account("Checking", AccountType.CHECKING)
        show { NewTransactionRoute(dollars, "transfer") }
        keys("100")
        tap("choose-to-account")
        tap("to-account-$checking")
        node("amount-converted-amount").assertTextEquals("400.000,00 COP arrive")
        tap("method-${PaymentMethod.BANK_TRANSFER.code}")
        tap("save-transaction")
        confirm(Action.TRANSACTION_RECORDED.done)
        assertEquals(40_000L to 40_000_000L, balance(dollars) to balance(checking))
    }

    @Test
    fun `AC-CUR-002-05 a currency is added from the amount without losing it`() {
        me()
        currencies("COP" to "4000")
        currencies("EUR" to "0.8", owned = false)
        val wallet = account("Wallet", balance = 100_000_000)
        show { NewTransactionRoute(wallet) }
        keys("25")
        typeIn("EUR")
        confirm(Action.CURRENCY_ADDED.done)
        node("amount-text").assertTextEquals("25")
        node("amount-converted-amount").assertTextEquals("Recorded as 125.000,00 COP")
        assertEquals(listOf("COP", "EUR"), runBlocking { db.currencies().owned().map { it.code } })
    }

    @Test
    fun `AC-TRX-025-08 editing another field of an amount in another currency does not convert it again`() {
        me()
        currencies("USD" to "1", "COP" to "5000")
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        val id = runBlocking {
            later()
            // Recorded when the dollar was at 4,000.00.
            ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 4_000_000, accountId = checking, categoryId = restaurant,
                paymentMethod = PaymentMethod.CASH, original = OriginalAmount.of(1_000, "USD"))))
        }
        show { NewTransactionRoute(null, editId = id) }
        node("amount-converted-amount").assertTextEquals("Recorded as 40.000,00 COP")
        type("note", "Book")
        tap("save-transaction")
        confirm(Action.TRANSACTION_EDITED.done)
        val edited = runBlocking { db.ledger().transaction(id)!! }
        assertEquals(listOf<Any?>(4_000_000L, 1_000L, "USD", "Book"), listOf(edited.amountMinor, edited.originalAmountMinor, edited.originalCurrency, edited.note))
        assertEquals(96_000_000L, balance(checking))
    }

    @Test
    fun `AC-TRX-013-05 the history and the detail show the amount as it was typed, and what it is worth`() {
        me()
        currencies("USD" to "1", "COP" to "4000")
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        val dollars = account("Dollars", AccountType.SAVINGS, 100_000, currency = "USD")
        fun expense(account: String, minor: Long, original: OriginalAmount? = null) = runBlocking {
            later()
            ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = minor, accountId = account, categoryId = restaurant, paymentMethod = PaymentMethod.CASH, original = original)))
        }
        val book = expense(checking, 4_000_000, OriginalAmount.of(1_000, "USD"))
        val hotel = expense(dollars, 2_500)
        show { HistoryRoute() }
        node("trx-original-$book").assertTextEquals("10,00 USD")
        node("trx-worth-$hotel").assertTextEquals("≈ 100.000,00 COP")
        assertEquals(false, exists("trx-worth-$book"))
        tap("history-$hotel")
        node("transaction-worth").assertTextEquals("≈ 100.000,00 COP")
        tap("transaction-close")
        tap("history-$book")
        node("transaction-dialog")
        assertEquals(false, exists("transaction-worth"))
        listOf("Original amount", "10,00 USD", "Exchange rate").forEach { text -> waitFor(text) { shown(text) } }
        assertNull(latest(dollars).originalCurrency)
    }

    @Test
    fun `AC-SET-003-01 with hidden amounts neither the history nor the detail shows a figure in any currency`() {
        me()
        currencies("USD" to "1", "COP" to "4000")
        val dollars = account("Dollars", AccountType.SAVINGS, 100_000, currency = "USD")
        val hotel = runBlocking {
            later()
            ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 2_500, accountId = dollars, categoryId = restaurant, paymentMethod = PaymentMethod.CASH)))
        }
        show(hide = true) { HistoryRoute() }
        tap("history-$hotel")
        node("transaction-dialog")
        assertEquals(false, exists("trx-worth-$hotel"))
        assertEquals(false, shown("25,00", substring = true))
        assertEquals(false, shown("100.000,00", substring = true))
    }
}
