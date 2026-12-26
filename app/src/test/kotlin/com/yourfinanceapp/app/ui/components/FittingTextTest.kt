package com.yourfinanceapp.app.ui.components

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.statistics.Named
import com.yourfinanceapp.app.ui.statistics.StatCardBody
import com.yourfinanceapp.app.ui.statistics.StatContent
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.rules.money.NumberFormat
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** BR-XCT-022: an amount never goes past the place it is written in. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp")
class FittingTextTest {
    @get:Rule
    val compose = createComposeRule()

    private val display = Display(NumberFormat.DOT_COMMA, false, "COP", "en")

    private fun show(letters: Float = 1f, display: Display = this.display, body: @androidx.compose.runtime.Composable () -> Unit) = compose.setContent {
        Localized("en") {
            CompositionLocalProvider(LocalDisplay provides display, LocalDensity provides Density(LocalDensity.current.density, letters)) {
                AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { body() }
            }
        }
    }

    private fun written(vararg versions: String) = versions.first { compose.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun `BR-XCT-022 a figure is written whole while it fits`() {
        show { FittingText(display.shorter(1_234_500), Modifier.width(72.dp)) }
        compose.onNodeWithText("12.345,00").assertExists()
    }

    @Test
    fun `BR-XCT-022 a longer one loses its decimals or goes to millions, and stays inside`() {
        show { FittingText(display.shorter(99_999_999_999_00), Modifier.width(72.dp).testTag("figure")) }
        compose.onNodeWithText("99.999.999.999,00").assertDoesNotExist()
        val text = written("100.000,0 M", "99.999.999.999")
        assertTrue(compose.onNodeWithText(text).getUnclippedBoundsInRoot().width <= 72.dp)
    }

    @Test
    fun `BR-XCT-022 with large letters it still stays inside`() {
        show(letters = 2f) { FittingText(display.shorter(99_999_999_999_00), Modifier.width(72.dp)) }
        assertTrue(compose.onNodeWithText("100.000,0 M").getUnclippedBoundsInRoot().width <= 72.dp)
    }

    @Test
    fun `BR-XCT-022 UI-STA-001 the total of a ring stays inside it and is written whole beside it`() {
        val rows = listOf(Named("Rent", 98_765_432_100), Named("Food", 1_234_567_800))
        show { StatCardBody(StatContent.Spending(byTag = false, rows = rows)) }
        val ring = compose.onNodeWithTag("donut-chart").getUnclippedBoundsInRoot()
        val total = compose.onNodeWithTag("sta-donut-total").getUnclippedBoundsInRoot()
        assertTrue("$total inside $ring", total.left >= ring.left + ring.width * 0.16f && total.right <= ring.right - ring.width * 0.16f)
        compose.onNodeWithText("999.999.999,00 COP").assertExists()
    }

    @Test
    fun `AC-SET-003-01 the total of a ring is masked while amounts are hidden`() {
        show(display = display.copy(hideAmounts = true)) { StatCardBody(StatContent.Spending(byTag = false, rows = listOf(Named("Rent", 98_765_432_100)))) }
        compose.onNodeWithText("987.654.321,00").assertDoesNotExist()
        compose.onNodeWithText("987,7 M").assertDoesNotExist()
    }
}
