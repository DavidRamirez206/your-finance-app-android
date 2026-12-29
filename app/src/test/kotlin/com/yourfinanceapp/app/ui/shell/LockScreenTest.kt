package com.yourfinanceapp.app.ui.shell

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.yourfinanceapp.app.auth.SignOutResult
import com.yourfinanceapp.app.settings.domain.SignInAgain
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.settings.AppLock
import java.time.Duration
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
    private var wait = Duration.ZERO
    private val signIns = mutableListOf<String?>()
    private var answer = SignInAgain.OK
    private var opened = 0
    private val signOuts = mutableListOf<Boolean>()
    private val pins = mutableListOf<String>()

    private fun show(state: LockState, hasPassword: Boolean = true, language: String = "en") = compose.setContent { Locked(state, hasPassword, language) }

    @androidx.compose.runtime.Composable
    private fun Locked(state: LockState, hasPassword: Boolean = true, language: String = "en") {
        Localized(language) {
            AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
                LockScreen(state, onPin = { tried += it; it == "2468" }, onFingerprint = { fingerprints++ }, waitLeft = { wait }, exits = LockExits(
                    hasPassword = hasPassword,
                    signInAgain = { signIns += it; answer },
                    newPin = { pin, again, _ -> AppLock.checkPin(pin, again).let { if (it is RuleResult.Ok) { pins += pin; RuleResult.ok(Unit) } else RuleResult.rejected("BR-SET-005", (it as RuleResult.Rejected).violation.detail) } },
                    // One change waits to be uploaded: losing it is asked apart.
                    signOut = { confirmed, done -> signOuts += confirmed; done(if (confirmed) SignOutResult.SignedOut else SignOutResult.ConfirmLoss(1)) },
                    onOpen = { opened++ },
                ))
            }
        }
    }

    private fun type(pin: String) = pin.forEach { compose.onNodeWithTag("key-$it").performClick() }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    @Test
    fun `FR-SET-006 a wrong PIN is told and cleared, the right one opens with its last digit`() {
        show(LockState(fingerprint = false, needsSignIn = false))
        compose.onNodeWithTag("key-ok").assertDoesNotExist()
        type("1357")
        compose.onNodeWithText("Wrong PIN").assertExists()
        type("246")
        compose.onNodeWithTag("key-delete").performClick()
        type("68")
        assertEquals(listOf("1357", "2468"), tried)
    }

    @Test
    fun `DEC-221 a PIN set before, whose length is not known, is sent with OK or with six digits`() {
        show(LockState(fingerprint = false, needsSignIn = false, pinLength = null))
        compose.onNodeWithTag("key-ok").assertIsNotEnabled()
        type("1357")
        compose.onNodeWithTag("key-ok").performClick()
        type("1234567")
        assertEquals(listOf("1357", "123456"), tried)
    }

    @Test
    fun `BR-SET-005 the fingerprint is asked at once and on request where allowed`() {
        show(LockState(fingerprint = true, needsSignIn = false))
        compose.waitForIdle()
        compose.onNodeWithTag("fingerprint").performClick()
        assertEquals(2, fingerprints)
    }

    @Test
    fun `AC-SET-006-07 while the wait lasts the keypad takes nothing and says how long is left`() {
        wait = Duration.ofSeconds(27)
        show(LockState(fingerprint = false, needsSignIn = false))
        compose.onNodeWithText("Too many tries. Wait 0:27").assertExists()
        compose.onNodeWithTag("key-1").assertIsNotEnabled()
        wait = Duration.ZERO
        compose.mainClock.advanceTimeBy(1_100)
        compose.onNodeWithText("Too many tries. Wait 0:27").assertDoesNotExist()
        type("2468")
        assertEquals(listOf("2468"), tried)
    }

    @Test
    fun `AC-SET-006-06 the password opens the app to who forgot the PIN, and a new one is offered`() {
        show(LockState(fingerprint = false, needsSignIn = false))
        tap("lock-forgot")
        compose.onNodeWithTag("forgot-confirm").assertIsNotEnabled()
        compose.onNodeWithTag("forgot-password").performTextInput("wrong")
        answer = SignInAgain.WRONG_PASSWORD
        tap("forgot-confirm")
        compose.onNodeWithText("Wrong password", useUnmergedTree = true).assertExists()
        assertEquals(0, opened)
        answer = SignInAgain.OK
        tap("forgot-confirm")
        assertEquals(listOf<String?>("wrong", "wrong"), signIns)
        // The new PIN is checked like the first one.
        compose.onNodeWithTag("pin").performTextInput("1111")
        compose.onNodeWithTag("pin-again").performTextInput("2222")
        tap("pin-save")
        assertEquals(0, opened)
        compose.onNodeWithTag("pin-again").performTextReplacement("1111")
        tap("pin-save")
        assertEquals(listOf("1111"), pins)
        assertEquals(1, opened)
    }

    @Test
    fun `AC-SET-006-06 who has no password signs in again with Google`() {
        show(LockState(fingerprint = false, needsSignIn = false), hasPassword = false, language = "es")
        tap("lock-forgot")
        compose.onNodeWithTag("forgot-password").assertDoesNotExist()
        answer = SignInAgain.OTHER_ACCOUNT
        tap("forgot-google")
        compose.onNodeWithText("Esa no es la cuenta de Google de este perfil").assertExists()
        assertEquals(listOf<String?>(null), signIns)
    }

    @Test
    fun `AC-SET-006-08 signing out is the way out for who forgot the password too, and losing changes is asked`() {
        show(LockState(fingerprint = false, needsSignIn = false))
        tap("lock-forgot")
        tap("forgot-sign-out")
        tap("confirm-no")
        assertEquals(emptyList<Boolean>(), signOuts)
        tap("forgot-sign-out")
        tap("confirm-yes")
        assertEquals(listOf(false), signOuts)
        compose.onNodeWithText("Unsent changes will be lost").assertExists()
        tap("confirm-yes")
        assertEquals(listOf(false, true), signOuts)
        assertEquals(1, opened)
    }

    @Test
    fun `AC-SET-006-04 a PIN the phone lost offers no keypad, only signing in again`() {
        show(LockState(fingerprint = false, needsSignIn = true))
        compose.onNodeWithTag("key-1").assertDoesNotExist()
        compose.onNodeWithText("Your PIN can no longer be read").assertExists()
        tap("lock-sign-in")
        compose.onNodeWithTag("forgot-password").performTextInput("secret")
        tap("forgot-confirm")
        compose.onNodeWithTag("pin-sheet").assertExists()
        assertEquals(listOf<String?>("secret"), signIns)
    }

    @Test
    fun `NFR-SEC-005 the new PIN offered after signing in again never comes back over the lock when Android restores the app`() {
        val tester = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        tester.setContent { Locked(LockState(fingerprint = false, needsSignIn = false)) }
        tap("lock-forgot")
        compose.onNodeWithTag("forgot-password").performTextInput("secret")
        tap("forgot-confirm")
        compose.onNodeWithTag("pin-sheet").assertExists()
        tester.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("lock").assertExists()
        compose.onNodeWithTag("pin-sheet").assertDoesNotExist()
        assertEquals(emptyList<String>(), pins)
    }
}
