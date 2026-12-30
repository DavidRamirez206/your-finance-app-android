package com.yourfinanceapp.app.ui.components

import androidx.compose.material3.Text
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import org.robolectric.shadows.ShadowDialog
import com.yourfinanceapp.app.ui.common.LocalNoticeHost
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FormSheetTest {
    @get:Rule val compose = createComposeRule()

    private fun open(dirty: Boolean, onDismiss: () -> Unit) = compose.setContent {
        AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { FormSheet(onDismiss, dirty) { Text("Sheet body") } }
    }

    @Test
    fun `DEC-192 a sheet with something typed asks before closing when dragged down`() {
        var closed = 0
        open(dirty = true) { closed++ }
        compose.onNodeWithText("Sheet body").assertExists()
        compose.onNodeWithText("Sheet body").performTouchInput { swipeDown(startY = top, endY = top + 2000f, durationMillis = 300) }
        compose.waitForIdle()
        compose.onNodeWithText("Discard unsaved changes?").assertExists()
        assertEquals(0, closed)
        compose.onNodeWithText("Discard").performClick()
        compose.waitForIdle()
        assertEquals(1, closed)
    }

    @Test
    fun `DEC-192 a sheet with nothing typed closes when dragged down without asking`() {
        var closed = 0
        open(dirty = false) { closed++ }
        compose.onNodeWithText("Sheet body").performTouchInput { swipeDown(startY = top, endY = top + 2000f, durationMillis = 300) }
        compose.waitForIdle()
        compose.onNodeWithText("Discard unsaved changes?").assertDoesNotExist()
        assertEquals(1, closed)
    }

    /** The phone's back goes to the window in front, the one of the sheet. */
    private fun press() { compose.runOnUiThread { @Suppress("DEPRECATION") ShadowDialog.getShownDialogs().last { it.isShowing }.onBackPressed() }; compose.waitForIdle() }

    @Test
    fun `DEC-192 the phone's back asks when something is typed, and "Keep editing" leaves the sheet as it was`() {
        var closed = 0
        open(dirty = true) { closed++ }
        press()
        compose.onNodeWithText("Discard unsaved changes?").assertExists()
        compose.onNodeWithTag("confirm-no").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Discard unsaved changes?").assertDoesNotExist()
        compose.onNodeWithText("Sheet body").assertIsDisplayed()
        assertEquals(0, closed)
    }

    @Test
    fun `DEC-192 the phone's back closes at once a sheet with nothing typed`() {
        var closed = 0
        open(dirty = false) { closed++ }
        press()
        assertEquals(1, closed)
    }

    private fun touchOutside() {
        compose.onNodeWithContentDescription("Close sheet").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    @Test
    fun `DEC-192 a touch outside asks when something is typed, and discarding closes once`() {
        var closed = 0
        open(dirty = true) { closed++ }
        touchOutside()
        compose.onNodeWithText("Discard unsaved changes?").assertExists()
        assertEquals(0, closed)
        compose.onNodeWithTag("confirm-yes").performClick()
        compose.waitForIdle()
        assertEquals(1, closed)
    }

    @Test
    fun `DEC-192 a touch outside closes at once a sheet with nothing typed`() {
        var closed = 0
        open(dirty = false) { closed++ }
        touchOutside()
        assertEquals(1, closed)
    }

    @Test
    fun `DEC-192 any value the sheet holds counts, until it is back as it opened`() {
        var closed = 0
        var account by mutableStateOf("Wallet")
        compose.setContent {
            AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { FormSheet({ closed++ }, holds = listOf("", account)) { Text("Sheet body") } }
        }
        account = "Bank"
        compose.waitForIdle()
        press()
        compose.onNodeWithText("Discard unsaved changes?").assertExists()
        compose.onNodeWithTag("confirm-no").performClick()
        account = "Wallet"
        compose.waitForIdle()
        press()
        assertEquals(1, closed)
    }

    @Test
    fun `DEC-192 turning the phone keeps what counts as changed and the open question`() {
        var closed = 0
        val turned = StateRestorationTester(compose)
        var name by mutableStateOf("")
        turned.setContent {
            AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { FormSheet({ closed++ }, holds = listOf(name)) { Text("Sheet body") } }
        }
        name = "Trip"
        compose.waitForIdle()
        press()
        turned.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Discard unsaved changes?").assertExists()
        compose.onNodeWithTag("confirm-no").performClick()
        compose.waitForIdle()
        press()
        compose.onNodeWithText("Discard unsaved changes?").assertExists()
        assertEquals(0, closed)
    }

    @Test
    fun `BR-XCT-017 a message told while the sheet is open shows inside it`() {
        val host = SnackbarHostState()
        compose.setContent {
            AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
                CompositionLocalProvider(LocalNoticeHost provides host) { FormSheet({}) { Text("Sheet body") } }
                LaunchedEffect(Unit) { host.showSnackbar("The PIN has 4 digits") }
            }
        }
        compose.waitForIdle()
        compose.onNode(hasText("The PIN has 4 digits") and hasAnyAncestor(hasTestTag("sheet-notice")), useUnmergedTree = true).assertIsDisplayed()
    }
}
