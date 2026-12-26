package com.yourfinanceapp.app.ui.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import com.yourfinanceapp.app.support.PlayedRates
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.rules.money.NumberFormat
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RatesScreenTest {
    @get:Rule val compose = createComposeRule()
    private val calls = mutableListOf<String>()
    private val actions = RatesActions({ calls += "refresh" }, { calls += "local" }, { calls += "add" }, { calls += "remove $it" })

    private fun show(rows: List<RateRow>, local: String = "COP", lastFetch: Long? = null, refreshing: Boolean = false) = compose.setContent {
        CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.COMMA_DOT, false, local, "en")) {
            AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { RatesScreen(rows, actions, lastFetch, refreshing) }
        }
    }

    private fun tap(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)

    @Test
    fun `DEC-179 UI-CUR-002 each currency shows its rate against the local one, and they can be changed, added and removed`() {
        val rates = PlayedRates("COP" to "4100")
        show(
            listOf(RateRow("COP", "Colombian peso", null), RateRow("EUR", "Euro", rates.exchange("EUR", "COP")), RateRow("USD", "US dollar", rates.exchange("USD", "COP"))),
            lastFetch = Instant.parse("2026-12-12T15:30:00Z").toEpochMilli(),
        )
        compose.onNodeWithText("Local currency").assertExists()
        compose.onNodeWithText("COP · Colombian peso").assertExists()
        compose.onNodeWithText("1 USD = 4,100.00 COP").assertExists()
        // The euro has no stored rate.
        compose.onNodeWithText("No rate stored yet").assertExists()
        // DEC-200: the date and time of the last update are always shown.
        compose.onNodeWithText("Last update").assertExists()
        assertTrue(compose.onNodeWithTag("rates-updated-at").fetchSemanticsNode().config[SemanticsProperties.Text].first().text.contains("2026"))
        listOf("rates-refresh", "rates-change-local", "rates-add", "rate-remove-USD").forEach(::tap)
        assertEquals(listOf("refresh", "local", "add", "remove USD"), calls)
    }

    @Test
    fun `AC-CUR-005-03 the rate is written with the currency worth more, whichever is the local one`() {
        show(listOf(RateRow("USD", "US dollar", null), RateRow("COP", "Colombian peso", PlayedRates("COP" to "4100").exchange("COP", "USD"))), local = "USD")
        // Never "1 COP = 0.00 USD".
        compose.onNodeWithText("1 USD = 4,100.00 COP").assertExists()
    }

    @Test
    fun `UI-CUR-002 with the local currency alone the screen says what the others are for`() {
        show(listOf(RateRow("COP", "Colombian peso", null)), refreshing = true)
        compose.onNodeWithText("Add the ones you are paid in or pay with").assertExists()
        compose.onNodeWithText("Not updated yet").assertExists()
        compose.onNodeWithText("Refreshing").assertExists()
    }
}
