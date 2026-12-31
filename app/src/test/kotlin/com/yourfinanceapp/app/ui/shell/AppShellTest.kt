package com.yourfinanceapp.app.ui.shell

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class AppShellTest {
    @get:Rule
    val compose = createComposeRule()

    private val changes = mutableListOf<String>()
    private lateinit var back: OnBackPressedDispatcher
    private val stack = NavBackStack<NavKey>(Route.Home)
    private var settled by mutableStateOf(true)

    /** Options of the side menu are clicked through their semantics: the drawer takes injected touches in Robolectric. */
    private fun androidx.compose.ui.test.SemanticsNodeInteraction.tapInMenu() {
        performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun show(unread: Int = 0, language: String = "en") = compose.setContent {
        back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
        Localized(language) {
            AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
                AppShell(
                    ShellState("Ana Pérez", "avatar_fox", unread, dark = false, hideAmounts = false),
                    ShellActions({ changes += "dark=$it" }, { changes += "hide=$it" }),
                    stack, settled = settled,
                )
            }
        }
    }

    @Test
    fun `UI-XCT-003 the side menu opens a screen over Home and back returns`() {
        show()
        compose.onNodeWithTag("open-menu").performClick()
        compose.onNodeWithText("Ana Pérez").assertIsDisplayed()
        compose.onNodeWithTag("menu-nav_goals").tapInMenu()
        compose.waitForIdle()
        assertEquals(listOf(Route.Home, Route.Goals), stack.toList())
        compose.onNodeWithTag("back").performClick()
        compose.waitForIdle()
        assertEquals(listOf(Route.Home), stack.toList())
    }

    @Test
    fun `NFR-PERF-001 the closed side menu is made once the first screen is still`() {
        settled = false
        show()
        compose.onNodeWithTag("menu-nav_goals").assertDoesNotExist()
        settled = true
        compose.onNodeWithTag("menu-nav_goals").assertExists()
        compose.onNodeWithText("Ana Pérez").assertIsNotDisplayed()
        compose.onNodeWithTag("open-menu").performClick()
        compose.onNodeWithText("Ana Pérez").assertIsDisplayed()
    }

    @Test
    fun `NFR-PERF-001 the side menu asked for before that is made then`() {
        settled = false
        show()
        compose.onNodeWithTag("open-menu").performClick()
        compose.onNodeWithText("Ana Pérez").assertIsDisplayed()
        compose.onNodeWithTag("menu-nav_goals").tapInMenu()
        assertEquals(listOf(Route.Home, Route.Goals), stack.toList())
    }

    @Test
    fun `UI-XCT-003 a horizontal swipe on a screen never opens the side menu`() {
        show()
        compose.onRoot().performTouchInput { swipeRight(startX = 2f, endX = width * 0.9f) }
        compose.waitForIdle()
        compose.onNodeWithText("Ana Pérez").assertIsNotDisplayed()
        compose.onNodeWithTag("open-menu").performClick()
        compose.onNodeWithText("Ana Pérez").assertIsDisplayed()
    }

    @Test
    fun `UI-XCT-003 the phone's back closes the open menu and stays in the app`() {
        show()
        compose.onNodeWithTag("open-menu").performClick()
        compose.onNodeWithText("Ana Pérez").assertIsDisplayed()
        assertTrue(back.hasEnabledCallbacks())
        compose.runOnUiThread { back.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithText("Ana Pérez").assertIsNotDisplayed()
        assertEquals(listOf(Route.Home), stack.toList())
    }

    @Test
    fun `UI-XCT-003 statistics unfolds its sections in the menu`() {
        show()
        compose.onNodeWithTag("open-menu").performClick()
        compose.onNodeWithTag("menu-nav_statistics").tapInMenu()
        compose.onNodeWithTag("menu-nav_cash_flow").tapInMenu()
        compose.waitForIdle()
        assertEquals(listOf(Route.Home, Route.Statistics(StatisticsSection.CASH_FLOW)), stack.toList())
    }

    @Test
    fun `UI-XCT-002 the bell shows a dot for unread notifications and opens them`() {
        show(unread = 2)
        compose.onNodeWithTag("unread-dot", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("bell").performClick()
        compose.waitForIdle()
        assertEquals(Route.Notifications, stack.last())
    }

    @Test
    fun `FR-SET-001 FR-SET-003 DEC-229 the menu switches the dark mode and the amounts, and leaves the feminine theme to the profile`() {
        show()
        compose.onNodeWithTag("open-menu").performClick()
        compose.onNodeWithTag("switch-dark").tapInMenu()
        compose.onNodeWithTag("switch-feminine").assertDoesNotExist()
        compose.onNodeWithTag("switch-hide").tapInMenu()
        assertEquals(listOf("dark=true", "hide=true"), changes)
    }

    @Test
    fun `ADR-0013 the shell speaks the user's language`() {
        show(language = "es")
        compose.onAllNodesWithText("Inicio").onFirst().assertExists()
        compose.onNodeWithTag("open-menu").performClick()
        compose.onNodeWithText("Ocultar cantidades").assertExists()
    }

    @Test
    fun `UI-XCT-003 a touch outside the open menu closes it and touches nothing behind`() {
        show()
        compose.onNodeWithTag("open-menu").performClick()
        compose.onNodeWithText("Ana Pérez").assertIsDisplayed()
        compose.onRoot().performTouchInput { click(Offset(width - 4f, height / 2f)) }
        compose.waitForIdle()
        compose.onNodeWithText("Ana Pérez").assertIsNotDisplayed()
        assertEquals(listOf(Route.Home), stack.toList())
    }

    @Test
    fun `UI-XCT-003 touching statistics again folds its sections`() {
        show()
        compose.onNodeWithTag("open-menu").performClick()
        compose.onNodeWithTag("menu-nav_statistics").tapInMenu()
        compose.onNodeWithTag("menu-nav_cash_flow").assertExists()
        // The first of its sections shares its icon.
        compose.onAllNodesWithTag("menu-nav_statistics").onFirst().tapInMenu()
        compose.onNodeWithTag("menu-nav_cash_flow").assertDoesNotExist()
        assertEquals(listOf(Route.Home), stack.toList())
    }

    @Test
    fun `UI-XCT-002 the bell has no dot when everything was read, and opens all the same`() {
        show(unread = 0)
        compose.onNodeWithTag("unread-dot", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("bell").performClick()
        compose.waitForIdle()
        assertEquals(Route.Notifications, stack.last())
    }
}
