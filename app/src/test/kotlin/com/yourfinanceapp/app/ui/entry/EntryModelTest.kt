package com.yourfinanceapp.app.ui.entry

import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.auth.GoogleSignInResult
import com.yourfinanceapp.app.auth.PasswordAuthState
import com.yourfinanceapp.app.auth.SignInState
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EntryModelTest {
    private val backend = FakeEntryBackend()
    private fun model(country: String? = "CO") = EntryModel(backend, CoroutineScope(UnconfinedTestDispatcher()), country)

    private fun EntryModel.fillRegistration() {
        go(EntryStep.Register(0))
        firstName = "Ana"; lastName = "Pérez"; next()
        email = "ana@example.com"; password = "secreto12"; confirmation = "secreto12"; next()
    }

    @Test
    fun `DEC-163 the device's country is preselected and suggests its currency`() {
        val m = model("co")
        assertEquals("CO", m.country)
        assertEquals("COP", m.currency)
        m.chooseCountry("PE")
        assertEquals("", m.currency)
        m.chooseCountry("ES")
        assertEquals("EUR", m.currency)
        assertEquals("", model(null).country)
        assertEquals("", model("XYZ").country)
    }

    @Test
    fun `AC-AUT-001-01 registration in three steps ends in the verification notice`() {
        val m = model()
        m.fillRegistration()
        assertEquals(EntryStep.Register(2), m.step)
        m.next()
        assertEquals(EntryStep.Verify, m.step)
        assertEquals("CO", backend.registered!!.country)
        assertEquals("COP", backend.registered!!.localCurrency)
        assertEquals(R.string.msg_aut_verification_sent, m.message!!.text)
        assertFalse(m.message!!.error)
    }

    @Test
    fun `BR-AUT-002 BR-AUT-004 BR-AUT-003 each step is checked before the next one opens`() {
        val m = model()
        m.go(EntryStep.Register(0))
        m.next()
        assertEquals(EntryStep.Register(0), m.step)
        assertEquals(EntryField.FIRST_NAME, m.message!!.field)
        m.firstName = "Ana"; m.lastName = "Pérez"; m.next()
        m.email = "not an email"; m.next()
        assertEquals(EntryField.EMAIL, m.message!!.field)
        m.email = "ana@example.com"; m.password = "short"; m.next()
        assertEquals(EntryField.PASSWORD, m.message!!.field)
        m.password = "secreto12"; m.confirmation = "secreto13"; m.next()
        assertEquals(EntryField.CONFIRMATION, m.message!!.field)
        assertEquals(EntryStep.Register(1), m.step)
        m.clear(EntryField.EMAIL)
        assertEquals(EntryField.CONFIRMATION, m.message!!.field)
        m.clear(EntryField.CONFIRMATION)
        assertNull(m.message)
    }

    @Test
    fun `BR-AUT-001 country and local currency are required`() {
        val m = model(null)
        m.fillRegistration()
        m.next()
        assertEquals(EntryField.COUNTRY, m.message!!.field)
        m.chooseCountry("PE")
        m.next()
        assertEquals(EntryField.CURRENCY, m.message!!.field)
        assertTrue(backend.calls.none { it == "register" })
    }

    @Test
    fun `FR-AUT-001 A1 an email that cannot be used goes back to its step`() {
        backend.registerAnswer = PasswordAuthState.EmailUnavailable
        val m = model()
        m.fillRegistration()
        m.next()
        assertEquals(EntryStep.Register(1), m.step)
        assertEquals(R.string.msg_aut_email_unavailable, m.message!!.text)
        backend.registerAnswer = PasswordAuthState.Rejected("BR-AUT-002", "lastName")
        m.go(EntryStep.Register(2))
        m.next()
        assertEquals(EntryStep.Register(0), m.step)
    }

    @Test
    fun `BR-AUT-006 a wrong email or password gets one answer, and a missing password is told first`() {
        val m = model()
        m.signIn()
        assertEquals(EntryField.EMAIL, m.message!!.field)
        m.email = "ana@example.com"
        m.signIn()
        assertEquals(R.string.entry_password_missing, m.message!!.text)
        m.password = "secreto12"
        m.signIn()
        assertTrue(m.message!!.error)
        assertEquals(EntryStep.SignIn, m.step)
    }

    @Test
    fun `FR-AUT-004 signing in opens the app after the first sync`() {
        backend.signInAnswer = PasswordAuthState.SignedIn(ANA)
        val m = model()
        m.email = "ana@example.com"; m.password = "secreto12"
        m.signIn()
        assertEquals(EntryStep.Preparing, m.step)
        assertTrue("signedIn" in backend.calls)
        assertEquals("u1", backend.entered)
        assertFalse(m.back())
    }

    @Test
    fun `AC-AUT-016-03 nobody enters when the previous account's data could not be removed`() {
        backend.enters = false
        backend.signInAnswer = PasswordAuthState.SignedIn(ANA)
        val m = model()
        m.email = "ana@example.com"; m.password = "secreto12"
        m.signIn()
        assertEquals(EntryStep.SignIn, m.step)
        assertEquals(R.string.entry_previous_data, m.message!!.text)
        assertTrue(m.message!!.error)
        assertEquals("signOut", backend.calls.last())
    }

    @Test
    fun `AC-AUT-003-01 BR-AUT-005 resending waits when asked too soon`() {
        backend.signInAnswer = PasswordAuthState.NotVerified
        backend.email = "ana@example.com"
        val m = model()
        m.email = "ANA@example.com"; m.password = "secreto12"
        m.signIn()
        assertEquals(EntryStep.Verify, m.step)
        assertEquals("ana@example.com", m.verifyingEmail)
        val later = Instant.parse("2026-12-09T12:01:00Z")
        backend.resendAnswer = PasswordAuthState.TryLater(later)
        backend.retryAt = later
        m.resend()
        assertEquals(later, m.resendAt)
        assertEquals(R.string.msg_aut_try_later, m.message!!.text)
        m.verified()
        assertEquals(R.string.msg_aut_not_verified, m.message!!.text)
        backend.verifiedAnswer = PasswordAuthState.SignedIn(ANA)
        m.verified()
        assertEquals(EntryStep.Preparing, m.step)
    }

    @Test
    fun `UI-AUT-002 leaving the verification signs out`() {
        backend.resumed = PasswordAuthState.NotVerified
        val m = model()
        assertEquals(EntryStep.Verify, m.step)
        assertTrue(m.back())
        assertEquals(EntryStep.SignIn, m.step)
        assertTrue("signOut" in backend.calls)
    }

    @Test
    fun `AC-AUT-015-01 the first Google sign-in asks country and currency with the names from Google`() {
        backend.googleAnswer = SignInState.NeedsProfile("Ana", "Pérez")
        val m = model()
        var chosen = false
        m.google { chosen = true; GoogleSignInResult.Cancelled }
        assertTrue(chosen)
        assertEquals(EntryStep.Complete, m.step)
        assertEquals("Ana", m.firstName)
        m.complete()
        assertEquals("complete Ana Pérez CO COP", backend.calls.last { it.startsWith("complete") })
        assertEquals(EntryStep.Preparing, m.step)
    }

    @Test
    fun `AC-AUT-015-02 completing without a currency is refused`() {
        backend.googleAnswer = SignInState.NeedsProfile("Ana", "")
        val m = model("PE")
        m.google { GoogleSignInResult.Cancelled }
        m.complete()
        assertEquals(EntryField.LAST_NAME, m.message!!.field)
        m.lastName = "Pérez"
        m.complete()
        assertEquals(EntryField.CURRENCY, m.message!!.field)
        m.chooseCountry("")
        m.complete()
        assertEquals(EntryField.COUNTRY, m.message!!.field)
    }

    @Test
    fun `AC-AUT-015-09 Google signs in an existing account, and its failures are told`() {
        backend.googleAnswer = SignInState.SignedIn(ANA, passwordReplaced = true)
        val m = model()
        m.google { GoogleSignInResult.Cancelled }
        assertEquals(EntryStep.Preparing, m.step)
        assertEquals(R.string.auth_password_replaced, m.message!!.text)
        assertFalse(m.message!!.error)
        backend.googleAnswer = SignInState.NotConfigured
        val other = model()
        other.google { GoogleSignInResult.Cancelled }
        assertEquals(R.string.msg_aut_google_unavailable, other.message!!.text)
        backend.googleAnswer = SignInState.Cancelled
        val cancelled = model()
        cancelled.google { GoogleSignInResult.Cancelled }
        assertNull(cancelled.message)
    }

    @Test
    fun `FR-AUT-005 recovery gives the same answer, and tells when it could not ask`() {
        val m = model()
        m.go(EntryStep.Recover)
        m.recover()
        assertEquals(EntryField.EMAIL, m.message!!.field)
        m.email = "ana@example.com"
        m.recover()
        assertEquals(R.string.entry_recovery_sent, m.message!!.text)
        backend.recoverAnswer = false
        m.recover()
        assertEquals(R.string.msg_aut_unavailable, m.message!!.text)
        assertTrue(m.back())
        assertEquals(EntryStep.SignIn, m.step)
    }

    @Test
    fun `AC-AUT-011-02 the language can be chosen before signing in`() {
        val m = model()
        m.setLanguage("es")
        assertEquals("language es", backend.calls.last())
    }

    @Test
    fun `AC-AUT-017-07 what was there while signing in stays until the account is on the phone, 2 seconds at most`() {
        backend.signInAnswer = PasswordAuthState.SignedIn(ANA)
        val time = TestCoroutineScheduler()
        val m = EntryModel(backend, CoroutineScope(UnconfinedTestDispatcher(time)), "CO")
        fun signIn() { m.email = "ana@example.com"; m.password = "secreto12"; m.signIn() }
        val account = CompletableDeferred<Unit>().also { backend.account = it }
        signIn()
        assertEquals(EntryStep.SignIn, m.step)
        assertTrue(m.busy)
        account.complete(Unit)
        assertEquals(EntryStep.Preparing, m.step)
        assertFalse(m.busy)
        // The server does not answer.
        backend.account = CompletableDeferred()
        m.forget()
        signIn()
        time.advanceTimeBy(1_999)
        assertEquals(EntryStep.SignIn, m.step)
        time.advanceTimeBy(2)
        assertEquals(EntryStep.Preparing, m.step)
    }

    @Test
    fun `BR-AUT-012 an account verified elsewhere completes its profile`() {
        backend.resumed = PasswordAuthState.NeedsProfile
        val m = model()
        assertEquals(EntryStep.Complete, m.step)
        backend.resumed = PasswordAuthState.SignedIn(ANA)
        assertEquals(EntryStep.Preparing, model().step)
    }

    @Test
    fun `DEC-163 back walks the registration steps and returns to sign in`() {
        val m = model()
        m.fillRegistration()
        m.back(); assertEquals(EntryStep.Register(1), m.step)
        m.back(); m.back()
        assertEquals(EntryStep.SignIn, m.step)
        assertFalse(m.back())
        assertEquals(EntryField.EMAIL, EntryModel.fieldOf("email"))
        assertNull(EntryModel.fieldOf("other"))
    }

    @Test
    fun `BR-AUT-002 BR-AUT-004 each problem of a field gets its own short message`() {
        val m = model()
        fun said(): Int = m.message!!.text
        m.go(EntryStep.Register(0))
        m.next(); assertEquals(R.string.entry_first_name_missing, said())
        m.firstName = "a".repeat(51); m.next(); assertEquals(R.string.entry_name_too_long, said())
        m.firstName = "Ana"; m.next(); assertEquals(R.string.entry_last_name_missing, said())
        m.lastName = "Pérez"; m.next()
        m.next(); assertEquals(R.string.entry_email_missing, said())
        m.email = "a".repeat(250) + "@x.co"; m.next(); assertEquals(R.string.entry_email_too_long, said())
        m.email = "ana@"; m.next(); assertEquals(R.string.entry_email_invalid, said())
        m.email = "ana@example.com"; m.next(); assertEquals(R.string.entry_password_missing, said())
        m.password = "abc1"; m.next(); assertEquals(R.string.entry_password_short, said())
        m.password = "a1".repeat(33); m.next(); assertEquals(R.string.entry_password_long, said())
        m.password = "abcdefgh"; m.next(); assertEquals(R.string.entry_password_digit, said())
        m.password = "secreto12"; m.next(); assertEquals(R.string.entry_confirmation_missing, said())
        m.confirmation = "secreto1"; m.next(); assertEquals(R.string.entry_password_mismatch, said())
        m.confirmation = "secreto12"; m.next()
        m.chooseCountry(""); m.next(); assertEquals(R.string.entry_country_missing, said())
        m.chooseCountry("PE"); m.next(); assertEquals(R.string.entry_currency_missing, said())
    }

    @Test
    fun `BR-SET-001 NFR-SEC-005 a registration Android closed comes back with what was typed, except the password`() {
        val m = model()
        m.fillRegistration()
        m.chooseCountry("ES")
        m.numberFormat = com.yourfinanceapp.rules.money.NumberFormat.DOT_COMMA
        val kept = m.keep()
        assertTrue(kept.none { "secreto12" in it })
        val back = EntryModel(backend, CoroutineScope(UnconfinedTestDispatcher()), "CO", kept)
        // The password has to be given again, so it is at that step.
        assertEquals(EntryStep.Register(1), back.step)
        assertEquals(listOf("Ana", "Pérez", "ana@example.com", "ES", "EUR", "dot_comma", ""),
            listOf(back.firstName, back.lastName, back.email, back.country, back.currency, back.numberFormat.code, back.password))
        m.go(EntryStep.Recover)
        assertEquals(EntryStep.Recover, EntryModel(backend, CoroutineScope(UnconfinedTestDispatcher()), "CO", m.keep()).step)
        // Whoever is waiting for the verification is taken there by the account, not by what was kept.
        backend.resumed = PasswordAuthState.NotVerified
        assertEquals(EntryStep.Verify, EntryModel(backend, CoroutineScope(UnconfinedTestDispatcher()), "CO", kept).step)
    }

    @Test
    fun `UI-AUT-002 leaving while the verification is being checked never opens the account left`() {
        backend.resumed = PasswordAuthState.NotVerified
        val m = model()
        backend.verifiedAnswer = PasswordAuthState.SignedIn(ANA)
        backend.onItsWay = kotlinx.coroutines.CompletableDeferred()
        m.verified()
        assertTrue(m.busy)
        assertTrue(m.back())
        assertFalse(m.busy)
        backend.onItsWay!!.complete(Unit)
        assertEquals(EntryStep.SignIn, m.step)
        assertNull(backend.entered)
        // Another account can sign in at once.
        m.email = "luis@example.com"; m.password = "secreto12"; m.signIn()
        assertTrue("signIn luis@example.com" in backend.calls)
        assertFalse(m.busy)
    }

    @Test
    fun `DEC-159 after signing out nothing the previous user typed is left`() {
        val m = model()
        m.fillRegistration()
        m.forget()
        assertEquals(EntryStep.SignIn, m.step)
        assertEquals(List(5) { "" }, listOf(m.firstName, m.lastName, m.email, m.password, m.confirmation))
    }
}
