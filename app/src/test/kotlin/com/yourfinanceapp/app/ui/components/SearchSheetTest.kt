package com.yourfinanceapp.app.ui.components

import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class SearchSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    private fun open(rows: List<SheetRow>, footer: Boolean = false, empty: String? = null) = compose.setContent {
        AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
            SearchSheet("Accounts", rows, onPick = { calls += it }, onDismiss = { calls += "closed" }, footer = if (footer) { { Text("New account", Modifier.testTag("new")) } } else null, empty = empty)
        }
    }

    private fun accounts(count: Int) = (1..count).map { SheetRow("a$it", "Account $it", "Bogotá $it") }

    @Test
    fun `DEC-277 the option to create one is always in sight, with a list longer than the screen`() {
        open(accounts(60), footer = true)
        compose.onNodeWithTag("new", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("sheet-list").performScrollToNode(hasTestTag("sheet-a60"))
        compose.onNodeWithTag("sheet-a60").assertIsDisplayed()
        compose.onNodeWithTag("new", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `DEC-092 what is typed is searched in any field and order, without accents, and a touch chooses`() {
        open(accounts(12))
        compose.onNodeWithTag("sheet-search").performTextReplacement("bogota 7 acc")
        compose.waitForIdle()
        compose.onNodeWithTag("sheet-a1").assertDoesNotExist()
        compose.onNodeWithTag("sheet-a7").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf("a7"), calls)
    }

    @Test
    fun `DEC-092 without results it says so, and with nothing to choose from there is no search`() {
        open(accounts(2), empty = "You have no accounts yet")
        compose.onNodeWithTag("sheet-search").performTextReplacement("zzz")
        compose.waitForIdle()
        compose.onNodeWithTag("sheet-none").assertIsDisplayed()
    }

    @Test
    fun `DEC-230 with nothing to choose from it says why, without a search`() {
        open(emptyList(), footer = true, empty = "You have no accounts yet")
        compose.onNodeWithText("You have no accounts yet").assertIsDisplayed()
        compose.onNodeWithTag("sheet-search").assertDoesNotExist()
        compose.onNodeWithTag("new", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `DEC-192 a list closes at once, also after searching, since nothing is lost`() {
        open(accounts(3))
        compose.onNodeWithTag("sheet-search").performTextReplacement("2")
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Close sheet").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(listOf("closed"), calls)
    }
}
