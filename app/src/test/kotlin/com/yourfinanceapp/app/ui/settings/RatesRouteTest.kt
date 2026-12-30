package com.yourfinanceapp.app.ui.settings

import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.currencies.data.CurrencySnapshot
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

/** The user's currencies from their screen to the server and the message (FR-CUR-002, FR-CUR-007, DEC-227). */
class RatesRouteTest : RouteTest() {
    private fun local() = runBlocking { db.currencies().local()!!.code }
    private fun owned() = runBlocking { db.currencies().owned().map { it.code } }

    @Test
    fun `AC-CUR-007-03 the local currency is changed after confirming, and the old one stays among the user's`() {
        me()
        currencies("USD" to "1", "COP" to "4000")
        val wallet = account("Wallet", balance = 10_000_000)
        val lunch = runBlocking { later(); ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 4_000_000, accountId = wallet, categoryId = restaurant, paymentMethod = PaymentMethod.CASH))) }
        ready(wallet)
        show { RatesRoute() }
        tap("rates-change-local")
        tap("rates-local-list-USD")
        assertTrue(api.types().isEmpty())
        confirm(Action.LOCAL_CURRENCY_CHANGED.done)
        assertEquals("UpdatePreferences" to "USD", api.types().single() to api.payload().getValue("localCurrency").jsonPrimitive.content)
        assertEquals("USD", local())
        assertEquals(listOf("COP", "USD"), owned())
        // AC-CUR-007-01: the expense and the account are what they were.
        assertEquals(6_000_000L, balance(wallet))
        assertEquals(4_000_000L to "COP", runBlocking { db.ledger().transaction(lunch)!!.let { it.amountMinor to it.currency } })
    }

    @Test
    fun `AC-CUR-007-04 without rates of the new currency the change is not made, and it is said why`() {
        me()
        currencies("EUR" to null)
        runBlocking { snapshot = CurrencySnapshot("COP", listOf("COP", "EUR"), db.currencies().owned(), emptyList()) }
        show { RatesRoute() }
        tap("rates-change-local")
        tap("rates-local-list-EUR")
        confirm(R.string.msg_c_currency_no_rates, error = true)
        assertTrue(api.types().isEmpty())
        assertEquals("COP", local())
    }

    @Test
    fun `BR-XCT-009 without a connection the local currency stays and the user is told`() {
        me()
        currencies("USD" to "1", "COP" to "4000")
        api.willAnswer(CommandResult.TechnicalFailure("network"))
        show { RatesRoute() }
        tap("rates-change-local")
        // The one it already is changes nothing.
        tap("rates-local-list-COP")
        tap("rates-change-local")
        tap("rates-local-list-USD")
        confirm(R.string.msg_no_answer, error = true)
        assertEquals("COP", local())
    }

    @Test
    fun `AC-CUR-002-03 AC-CUR-002-04 a currency in use is not removed, naming what uses it, and an unused one is`() {
        me()
        currencies("USD" to "1", "COP" to "4000")
        currencies("EUR" to "0.92")
        ready(account("Dollars", currency = "USD"))
        show { RatesRoute() }
        tap("rate-remove-USD")
        confirm(R.string.cur_used_by_account, error = true)
        assertEquals(listOf("Dollars"), named)
        tap("rate-remove-EUR")
        confirm(Action.CURRENCY_REMOVED.done)
        assertEquals(listOf("COP", "USD"), owned())
    }

    @Test
    fun `FR-CUR-002 a currency is added from the screen and appears with its rate`() {
        me()
        currencies("COP" to "4000")
        currencies("EUR" to "0.8", owned = false)
        show { RatesRoute() }
        tap("rates-add")
        tap("rates-add-list-EUR")
        confirm(Action.CURRENCY_ADDED.done)
        node("rate-EUR")
        assertEquals(listOf("COP", "EUR"), owned())
    }

    @Test
    fun `DEC-200 the rates are updated from the screen, and an answer without a provider or a connection is told`() {
        me()
        currencies("USD" to "1", "COP" to "4000")
        show { RatesRoute() }
        tap("rates-refresh")
        told(R.string.rates_offline)
        runBlocking { snapshot = CurrencySnapshot("COP", listOf("COP", "USD"), db.currencies().owned(), emptyList()) }
        providerAnswers = false
        tap("rates-refresh")
        told(R.string.rates_provider_down, before = 1)
        providerAnswers = true
        tap("rates-refresh")
        told(R.string.rates_refreshed, error = false, before = 2)
    }

    @Test
    fun `BR-XCT-010 saying no leaves the local currency and the others as they were`() {
        me()
        currencies("USD" to "1", "COP" to "4000")
        show { RatesRoute() }
        tap("rates-change-local")
        tap("rates-local-list-USD")
        tap("confirm-no")
        tap("rate-remove-USD")
        tap("confirm-no")
        assertTrue(api.types().isEmpty() && notices.isEmpty())
        assertEquals("COP" to listOf("COP", "USD"), local() to owned())
    }

    @Test
    fun `BR-XCT-009 the wait for the server is left, and the currency stays`() {
        me()
        currencies("USD" to "1", "COP" to "4000")
        api.neverAnswers = true
        show { RatesRoute() }
        tap("rate-remove-USD")
        tap("confirm-yes")
        tap("wait-cancel")
        waitFor("the wait to end") { !exists("wait-dialog") }
        assertTrue(notices.isEmpty())
        assertEquals(listOf("COP", "USD"), owned())
        // It can be asked again.
        api.neverAnswers = false
        tap("rate-remove-USD")
        confirm(Action.CURRENCY_REMOVED.done)
        assertEquals(listOf("COP"), owned())
    }
}
