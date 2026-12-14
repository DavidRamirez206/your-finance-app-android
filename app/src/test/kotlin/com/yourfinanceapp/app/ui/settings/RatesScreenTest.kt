package com.yourfinanceapp.app.ui.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.rules.money.NumberFormat
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RatesScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `DEC-179 each currency shows its rate against the local one and the rates can be updated`() {
        var refreshed = 0
        compose.setContent {
            CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.COMMA_DOT, false, "COP", "en")) {
                AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
                    RatesScreen(
                        listOf(
                            RateRow("COP", "Colombian peso", true, null, null),
                            RateRow("USD", "US dollar", false, 410_000, LocalDate.of(2026, 12, 12)),
                            RateRow("EUR", "Euro", false, null, null),
                        ),
                        "COP", onRefresh = { refreshed++ }, lastFetch = java.time.Instant.parse("2026-12-12T15:30:00Z").toEpochMilli(),
                    )
                }
            }
        }
        compose.onNodeWithText("1 USD = 4,100.00 COP").assertExists()
        compose.onNodeWithText("Local currency").assertExists()
        compose.onNodeWithText("No rate stored yet").assertExists()
        // DEC-200: the date and time of the last update are always shown.
        compose.onNodeWithText("Last update").assertExists()
        assert(compose.onNodeWithTag("rates-updated-at").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].first().text.contains("2026"))
        compose.onNodeWithTag("rates-refresh").performClick()
        assertEquals(1, refreshed)
    }
}
