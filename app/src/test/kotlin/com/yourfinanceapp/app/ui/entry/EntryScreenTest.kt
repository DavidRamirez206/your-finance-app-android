package com.yourfinanceapp.app.ui.entry

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performTextInput
import com.yourfinanceapp.app.auth.GoogleSignInResult
import com.yourfinanceapp.app.auth.PasswordAuthState
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class EntryScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val backend = FakeEntryBackend()
    private val model = EntryModel(backend, CoroutineScope(UnconfinedTestDispatcher()), "CO")
    private var errors = 0
    private var language by mutableStateOf("en")

    private fun show(dark: Boolean = false, feminine: Boolean = false, waitingChanges: Int? = null) = compose.setContent {
        Localized(language) {
            AppTheme(ThemeChoice(feminine = feminine, dark = dark, reduceMotion = true)) {
                EntryScreen(model, language, { GoogleSignInResult.Cancelled }, waitingChanges, { errors++ })
            }
        }
    }

    /** Scrolls to the node when it is inside a scrolling column (the top row and the sheets do not scroll). */
    private fun node(tag: String) = compose.onNodeWithTag(tag).also { n -> runCatching { n.performScrollTo() } }

    /** Through the click action: Robolectric does not deliver injected touches inside a bottom sheet. */
    private fun tap(tag: String) {
        node(tag).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun type(tag: String, text: String) = node(tag).performTextInput(text)

    @Test
    fun `AC-AUT-001-01 UI-AUT-001 registering walks three steps to the verification notice`() {
        show()
        tap("create-account")
        compose.onNodeWithText("Step 1 of 3").assertIsDisplayed()
        type("first-name", "Ana"); type("last-name", "Pérez"); tap("next")
        type("email", "ana@example.com"); type("password", "secreto12"); type("confirmation", "secreto12"); tap("next")
        compose.onNodeWithText("Colombia").assertExists()
        compose.onNodeWithText("COP · Colombian peso").assertExists()
        tap("next")
        compose.onNodeWithText("Check your email").assertIsDisplayed()
        compose.onNodeWithTag("entry-info").assertExists()
    }

    @Test
    fun `DEC-207 the number format is chosen with the country and sent with the registration`() {
        show()
        tap("create-account")
        type("first-name", "Ana"); type("last-name", "Pérez"); tap("next")
        type("email", "ana@example.com"); type("password", "secreto12"); type("confirmation", "secreto12"); tap("next")
        compose.onNodeWithText("How amounts are written and typed. You can change it in Settings").assertExists()
        tap("entry-format-dot_comma")
        tap("next")
        assertEquals("dot_comma", backend.format)
    }

    @Test
    fun `AC-XCT-011-01 an invalid email is told next to the email, without a code`() {
        show()
        tap("create-account")
        type("first-name", "Ana"); type("last-name", "Pérez"); tap("next")
        type("email", "ana@"); type("password", "secreto12"); type("confirmation", "secreto12"); tap("next")
        compose.onAllNodesWithText("This email is not valid")[0].assertExists()
        compose.onAllNodesWithText("BR-", substring = true).assertCountEquals(0)
        assertEquals(emptyList<String>(), backend.calls.filter { it == "register" })
    }

    @Test
    fun `BR-AUT-003 a different confirmation is told on its field with the error sound`() {
        show()
        tap("create-account")
        type("first-name", "Ana"); type("last-name", "Pérez"); tap("next")
        type("email", "ana@example.com"); type("password", "secreto12"); type("confirmation", "secreto13"); tap("next")
        compose.onNodeWithTag("entry-error").assertExists()
        assertEquals(1, errors)
    }

    @Test
    fun `DEC-163 the country is searched and chosen, and suggests the currency`() {
        show()
        model.go(EntryStep.Register(2))
        tap("pick-country")
        type("pick-search", "spa")
        tap("pick-ES")
        compose.onNodeWithText("Spain").assertExists()
        compose.onNodeWithText("EUR · Euro").assertExists()
        tap("pick-currency")
        type("pick-search", "us dollar")
        tap("pick-USD")
        compose.onNodeWithText("USD · US dollar").assertExists()
    }

    @Test
    fun `UI-AUT-002 the verification notice waits before resending`() {
        backend.resumed = PasswordAuthState.NotVerified
        backend.email = "ana@example.com"
        backend.retryAt = Instant.now().plusSeconds(42)
        val waiting = EntryModel(backend, CoroutineScope(UnconfinedTestDispatcher()), "CO")
        compose.setContent { AppTheme(ThemeChoice(false, false, reduceMotion = true)) { EntryScreen(waiting, "en", { GoogleSignInResult.Cancelled }) } }
        compose.onNodeWithText("ana@example.com", substring = true).assertExists()
        compose.onNodeWithTag("resend").assertIsNotEnabled()
        tap("another-account")
        assertEquals(EntryStep.SignIn, waiting.step)
    }

    @Test
    fun `AC-AUT-016-01 the sign-in says the session ended and what happens with the waiting changes`() {
        var waiting by mutableStateOf<Int?>(2)
        compose.setContent { Localized(language) { AppTheme(ThemeChoice(false, false, reduceMotion = true)) { EntryScreen(model, language, { GoogleSignInResult.Cancelled }, waiting) } } }
        compose.onNodeWithText("Your session has expired with 2 changes not sent. Sign in with the same account to send them; with another one they are discarded").assertExists()
        waiting = 1
        language = "es"
        compose.waitForIdle()
        compose.onNodeWithText("Tu sesión venció con 1 cambio sin subir. Entra con la misma cuenta para subirlo; con otra se descarta").assertExists()
        waiting = 0
        compose.waitForIdle()
        compose.onNodeWithText("Tu sesión venció. Inicia sesión de nuevo para continuar").assertExists()
        // Nobody was signed in: nothing to say.
        waiting = null
        compose.waitForIdle()
        compose.onNodeWithTag("session-ended").assertDoesNotExist()
    }

    @Test
    fun `AC-AUT-011-02 BR-SET-001 switching the language keeps what was typed`() {
        show()
        type("email", "ana@example.com")
        tap("language-es")
        language = "es"
        compose.waitForIdle()
        compose.onNodeWithText("Iniciar sesión").assertExists()
        compose.onNodeWithText("ana@example.com").assertExists()
        assertEquals("language es", backend.calls.last())
    }

    @Test
    fun `DEC-228 every language is at sight before signing in, by its own name and with the current one chosen`() {
        show()
        compose.onNodeWithTag("language-en").assertTextEquals("English").assertIsSelected()
        compose.onNodeWithTag("language-es").assertTextEquals("Español").assertIsNotSelected()
        // The current one again changes nothing.
        tap("language-en")
        assertTrue(backend.calls.none { it.startsWith("language") })
    }

    @Test
    fun `FR-AUT-005 the recovery screen answers in words`() {
        show(dark = true, feminine = true)
        tap("forgot")
        type("email", "ana@example.com")
        tap("recover")
        compose.onNodeWithTag("entry-info").assertExists()
        tap("entry-back")
        compose.onNodeWithTag("sign-in").assertExists()
    }

    @Test
    fun `FR-AUT-015 Google and signing in reach the preparing screen`() {
        backend.signInAnswer = PasswordAuthState.SignedIn(ANA)
        show(dark = true)
        tap("google")
        assertEquals("google", backend.calls.last())
        type("email", "ana@example.com"); type("password", "secreto12")
        tap("sign-in")
        compose.onNodeWithTag("preparing").assertExists()
        // Nothing has arrived yet (AC-AUT-017-02).
        compose.onNodeWithTag("preparing-percent").assertTextEquals("0 %")
    }

    /** With the animations of the app, moment by moment. */
    private fun moving(first: Download?): (Download?) -> Unit {
        var download by mutableStateOf(first)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Localized("en") { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = false)) { EntryScreen(model, "en", { GoogleSignInResult.Cancelled }, download = download) } }
        }
        compose.mainClock.advanceTimeByFrame()
        return { download = it; compose.waitForIdle(); compose.mainClock.advanceTimeBy(32) }
    }

    @Test
    fun `AC-AUT-017-02 who has just signed in sees the bar from 0, whatever the first part brings`() {
        backend.signInAnswer = PasswordAuthState.SignedIn(ANA)
        val arrives = moving(null)
        compose.onNodeWithTag("sign-in").assertExists()
        model.email = "ana@example.com"; model.password = "secreto12"
        model.signIn()
        arrives(Download(0.5f))
        compose.onNodeWithTag("preparing-percent").assertTextEquals("0 %")
        // The screen that leaves does not offer again what is already done.
        compose.onNodeWithTag("sign-in").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(1_500)
        compose.onNodeWithTag("preparing-percent").assertTextEquals("50 %")
    }

    @Test
    fun `AC-AUT-017-05 who opens the app halfway sees the bar from where it was`() {
        moving(Download(0.4f))
        compose.onNodeWithTag("preparing-percent").assertTextEquals("40 %")
    }

    @Test
    fun `AC-AUT-016-02 who comes back to their data has it on the phone, and is told of no download`() {
        backend.signInAnswer = PasswordAuthState.SignedIn(ANA)
        show(waitingChanges = 2)
        type("email", "ana@example.com"); type("password", "secreto12")
        tap("sign-in")
        compose.onNodeWithTag("returning").assertExists()
        compose.onNodeWithTag("preparing").assertDoesNotExist()
    }
}
