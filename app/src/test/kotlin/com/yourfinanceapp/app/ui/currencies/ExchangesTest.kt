package com.yourfinanceapp.app.ui.currencies

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.currencies.domain.Exchange
import com.yourfinanceapp.app.currencies.domain.between
import com.yourfinanceapp.app.support.PlayedRates
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.money.NumberFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The one conversion every form uses, and how it is told (DEC-227, BR-TRX-027, BR-CUR-007). */
@RunWith(RobolectricTestRunner::class)
class ExchangesTest {
    @get:Rule
    val compose = createComposeRule()

    private val rates = PlayedRates("COP" to "4100", "EUR" to "0.8")

    private fun show(hide: Boolean = false, local: String = "COP", body: @Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.COMMA_DOT, hide, local, "en"), LocalRates provides rates) {
            AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { body() }
        }
    }

    private fun text(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)
    private fun refusal(result: RuleResult<Long>) = (result as RuleResult.Rejected).violation.let { it.ruleId to it.detail }

    @Test
    fun `BR-TRX-027 an amount is recorded converted, and what cannot be recorded says why`() {
        val exchange = rates.exchange("USD", "COP")
        assertEquals(RuleResult.ok(41_000_000L), exchange.record(10_000))
        assertNull(exchange.missing)
        // 13,000.00 COP is 3.17 USD; 10.00 COP is not a cent.
        assertEquals(RuleResult.ok(317L), rates.exchange("COP", "USD").record(1_300_000))
        assertEquals("BR-TRX-027" to "less_than_a_cent", refusal(rates.exchange("COP", "USD").record(1_000)))
        assertEquals("BR-TRX-027" to "no_rate", refusal(Exchange("USD", "JPY", null).record(1_000)))
        assertEquals("BR-TRX-001", refusal(exchange.record(99_999_999_999)).first)
    }

    @Test
    fun `BR-TRX-027 an exchange is only used between its own currencies`() {
        val exchange = rates.exchange("USD", "COP")
        assertEquals(exchange, exchange.between("USD", "COP"))
        assertNull(exchange.between("COP", "USD").rate)
        assertNull(exchange.between("USD", "EUR").rate)
        assertNull((null as Exchange?).between("USD", "COP").rate)
    }

    @Test
    fun `AC-CUR-005-03 the note says what is recorded and the rate with the currency worth more first`() {
        show { ExchangeNote(rememberExchange("COP", "USD"), 1_300_000, R.string.cur_recorded_as) }
        text("exchange-amount").assertTextEquals("Recorded as 3.17 USD")
        text("exchange-rate").assertTextEquals("1 USD = 4,100.00 COP · Dec 12, 2026")
    }

    @Test
    fun `BR-TRX-027 without an amount only the rate shows, and nothing between equal currencies or while the rate loads`() {
        var typed by mutableStateOf<Long?>(null)
        var to by mutableStateOf<String?>("COP")
        var loading by mutableStateOf(false)
        show { ExchangeNote(if (loading) Exchange("USD", "COP", null, loading = true) else rememberExchange("USD", to), typed, R.string.cur_recorded_as) }
        text("exchange-rate").assertExists()
        text("exchange-amount").assertDoesNotExist()
        text("exchange-problem").assertDoesNotExist()
        typed = 0
        compose.waitForIdle()
        text("exchange-problem").assertDoesNotExist()
        listOf("USD", null).forEach { other ->
            to = other
            compose.waitForIdle()
            text("exchange").assertDoesNotExist()
        }
        to = "COP"
        loading = true
        compose.waitForIdle()
        text("exchange").assertDoesNotExist()
    }

    @Test
    fun `BR-TRX-027 the note says when there is no rate and when the amount is less than a cent`() {
        var from by mutableStateOf("JPY")
        show { ExchangeNote(rememberExchange(from, "USD"), 100, R.string.cur_recorded_as) }
        text("exchange-problem").assertTextEquals("There is no stored rate for these currencies yet. Connect to get it")
        text("exchange-rate").assertDoesNotExist()
        from = "COP"
        compose.waitForIdle()
        text("exchange-problem").assertTextEquals("It is less than a cent in the account's currency")
        text("exchange-rate").assertExists()
    }

    @Test
    fun `AC-CUR-006-04 an amount in another currency says what it is worth in the local one`() {
        show { LocalWorth(10_000, "USD") }
        text("local-worth").assertTextEquals("≈ 410,000.00 COP")
    }

    @Test
    fun `BR-SET-002 the local value of nothing hidden, of the local currency or without a rate is not shown`() {
        var hide by mutableStateOf(true)
        var currency by mutableStateOf("USD")
        compose.setContent {
            CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.COMMA_DOT, hide, "COP", "en"), LocalRates provides rates) {
                AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { LocalWorth(10_000, currency) }
            }
        }
        text("local-worth").assertDoesNotExist()
        hide = false
        listOf("COP", "JPY").forEach { code ->
            currency = code
            compose.waitForIdle()
            text("local-worth").assertDoesNotExist()
        }
        currency = "USD"
        compose.waitForIdle()
        text("local-worth").assertExists()
    }
}
