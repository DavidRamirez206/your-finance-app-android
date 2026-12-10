package com.yourfinanceapp.app.ui.shell

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class LockScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val tried = mutableListOf<String>()
    private var fingerprints = 0

    private fun show(state: LockState) = compose.setContent {
        AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
            LockScreen(state, onPin = { tried += it; it == "2468" }, onFingerprint = { fingerprints++ })
        }
    }

    private fun type(pin: String) = pin.forEach { compose.onNodeWithTag("key-$it").performClick() }

    @Test
    fun `FR-SET-006 a wrong PIN is told and cleared, the right one opens`() {
        show(LockState(fingerprint = false, needsSignIn = false))
        compose.onNodeWithTag("key-ok").assertIsNotEnabled()
        type("1357")
        compose.onNodeWithTag("key-ok").performClick()
        compose.onNodeWithText("Wrong PIN. Try again.").assertExists()
        type("2469")
        compose.onNodeWithTag("key-delete").performClick()
        type("8")
        compose.onNodeWithTag("key-ok").performClick()
        assertEquals(listOf("1357", "2468"), tried)
    }

    @Test
    fun `BR-SET-005 six digits are sent without pressing OK`() {
        show(LockState(fingerprint = false, needsSignIn = false))
        type("1234567")
        assertEquals(listOf("123456"), tried)
    }

    @Test
    fun `BR-SET-005 the fingerprint is asked at once and on request where allowed`() {
        show(LockState(fingerprint = true, needsSignIn = false))
        compose.waitForIdle()
        compose.onNodeWithTag("fingerprint").performClick()
        assertEquals(2, fingerprints)
    }

    @Test
    fun `BR-SET-011 an unreadable PIN asks to sign in again and offers no keypad`() {
        show(LockState(fingerprint = false, needsSignIn = true))
        compose.onNodeWithTag("key-1").assertDoesNotExist()
        compose.onNodeWithText("This phone can no longer read your PIN. Sign in again to open the app.").assertExists()
    }
}
