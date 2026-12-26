package com.yourfinanceapp.app.ui.shell

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.app.ui.transactions.AccountOption
import com.yourfinanceapp.app.ui.transactions.NewTransactionScreen
import com.yourfinanceapp.app.ui.transactions.TransactionForm
import com.yourfinanceapp.app.ui.transactions.TransactionOptions
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.money.NumberFormat
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * BR-SET-001: switching dark mode, the feminine theme, hidden amounts or the language recomposes the screen
 * in place: the user stays where they were and what they typed stays (SRC L267-269, L448).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class PreferenceSwitchTest {
    @get:Rule
    val compose = createComposeRule()

    private var dark by mutableStateOf(false)
    private var feminine by mutableStateOf(false)
    private var hide by mutableStateOf(false)
    private var language by mutableStateOf("en")

    private val options = TransactionOptions(accounts = listOf(AccountOption("a1", "Wallet", AccountType.CASH, "COP", "#2e7d32", 0)))

    private fun show(vararg routes: Route) {
        val stack = NavBackStack<NavKey>(*routes)
        compose.setContent {
            Localized(language) {
                CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.DOT_COMMA, hide, "COP", language)) {
                    AppTheme(ThemeChoice(feminine = feminine, dark = dark, reduceMotion = true)) {
                        AppShell(
                            ShellState("Ana Pérez", "avatar_fox", 0, dark = dark, hideAmounts = hide),
                            ShellActions({ dark = it }, { hide = it }),
                            stack,
                            screen = { route ->
                                when (route) {
                                    // The form lives in the screen, as in the app: losing the screen would lose it.
                                    is Route.NewTransaction -> {
                                        val form = remember { TransactionForm(NumberFormat.DOT_COMMA) }
                                        NewTransactionScreen(form, options, onSave = {}, onNewAccount = {}, tags = com.yourfinanceapp.app.support.PlayedTags(), people = com.yourfinanceapp.app.support.PlayedPeople(), cards = com.yourfinanceapp.app.support.PlayedCards())
                                    }
                                    else -> Text("screen $route")
                                }
                            },
                        )
                    }
                }
            }
        }
        this.stack = stack
    }

    private lateinit var stack: NavBackStack<NavKey>

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).also { runCatching { it.performScrollTo() } }.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    /** The preference changes as the settings change it, from wherever the user is. */
    private fun switch(change: () -> Unit) {
        change()
        compose.waitForIdle()
    }

    @Test
    fun `AC-SET-001-01 a half-filled expense keeps its data in dark mode`() {
        show(Route.Home, Route.NewTransaction())
        listOf("1", "2").forEach { tap("key-$it") }
        switch { dark = true }
        compose.onNodeWithText("12").assertExists()
        assertEquals(listOf(Route.Home, Route.NewTransaction()), stack.toList())
    }

    @Test
    fun `AC-XCT-009-02 switching to Spanish keeps a half-filled expense, now in Spanish`() {
        show(Route.Home, Route.NewTransaction())
        listOf("1", "2").forEach { tap("key-$it") }
        language = "es"
        compose.waitForIdle()
        compose.onNodeWithText("12").assertExists()
        compose.onNodeWithText("GASTO").assertExists()
        compose.onNodeWithText("Cuenta").assertExists()
    }

    @Test
    fun `AC-SET-002-03 switching to feminine in statistics stays in statistics`() {
        val statistics = Route.Statistics(StatisticsSection.CASH_FLOW)
        show(Route.Home, statistics)
        switch { feminine = true }
        assertEquals(listOf(Route.Home, statistics), stack.toList())
        compose.onNodeWithText("screen $statistics").assertExists()
    }

    @Test
    fun `AC-SET-003-04 hiding amounts twice in the account detail stays there`() {
        val detail = Route.AccountDetail("a1")
        show(Route.Home, detail)
        switch { hide = true }
        switch { hide = false }
        assertEquals(listOf(Route.Home, detail), stack.toList())
        compose.onNodeWithText("screen $detail").assertExists()
    }
}
