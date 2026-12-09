package com.yourfinanceapp.app.auth

import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.rules.auth.Registration
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** Registration and sign-in when the provider or the backend fails, and every answer about the profile (FR-AUT-001 to FR-AUT-005). */
class PasswordAuthEdgesTest : DatabaseTest() {
    /** Answers what each test sets. */
    private class Scripted : PasswordAccounts {
        var create = IdentityOutcome.OK
        var verification = IdentityOutcome.OK
        var signIn = IdentityOutcome.OK
        var verified: Boolean? = true
        var email: String? = "ana@example.com"
        override suspend fun create(email: String, password: String) = create
        override suspend fun sendVerification() = verification
        override suspend fun signIn(email: String, password: String) = signIn
        override suspend fun refreshVerified() = verified
        override suspend fun changeEmail(newEmail: String) = IdentityOutcome.OK
        override fun signedInEmail() = email
        override fun signOut() = Unit
    }

    private val server = MockWebServer()
    private val identity = Scripted()
    private val store = MemoryAuthStore()
    private var online = true
    private lateinit var auth: PasswordAuth
    private val ana = Registration("Ana", "Pérez", "ana@example.com", "Secret123", "Secret123", "CO", "COP")
    private val profile = """{"id":"u-1","username":"ana.perez","firstName":"Ana","lastName":"Pérez","email":"ana@example.com","country":"CO","localCurrency":"COP"}"""

    @Before
    fun start() {
        server.start()
        val fixed = Clock.fixed(Instant.parse("2026-03-10T15:00:00Z"), ZoneOffset.UTC)
        auth = PasswordAuth(identity, ProfileApi(ApiClient(OkHttpClient(), ApiEndpoint(server.url("/").toString().trimEnd('/')), { "token" }, clock)), store, fixed) { online }
    }

    @After
    fun stop() = runCatching { server.shutdown() }.let { }

    private fun answer(code: Int, body: String = "") = server.enqueue(MockResponse().setResponseCode(code).setBody(body))

    @Test
    fun `FR-AUT-001 registering without a connection, with the provider down or without the email sent`() = runBlocking {
        online = false
        assertEquals(PasswordAuthState.Unavailable, auth.register(ana))
        online = true
        identity.create = IdentityOutcome.OFFLINE
        assertEquals(PasswordAuthState.Unavailable, auth.register(ana))
        identity.create = IdentityOutcome.FAILED
        assertEquals(PasswordAuthState.Unavailable, auth.register(ana))
        identity.create = IdentityOutcome.OK
        identity.verification = IdentityOutcome.FAILED
        assertEquals(PasswordAuthState.NotVerified, auth.register(ana))
        assertEquals(true, auth.resendCheck().allowed)
        assertEquals(PasswordAuthState.Unavailable, auth.resendVerification())
        online = false
        assertEquals(PasswordAuthState.Unavailable, auth.resendVerification())
    }

    @Test
    fun `FR-AUT-004 signing in without a connection or with the provider failing`() = runBlocking {
        online = false
        assertEquals(PasswordAuthState.Unavailable, auth.signIn("ana@example.com", "Secret123"))
        online = true
        identity.signIn = IdentityOutcome.OFFLINE
        assertEquals(PasswordAuthState.Unavailable, auth.signIn("ana@example.com", "Secret123"))
        identity.signIn = IdentityOutcome.EMAIL_IN_USE
        assertEquals(PasswordAuthState.WrongCredentials, auth.signIn("ana@example.com", "Secret123"))
        identity.signIn = IdentityOutcome.OK
        identity.verified = null
        assertEquals(PasswordAuthState.Unavailable, auth.signIn("ana@example.com", "Secret123"))
    }

    @Test
    fun `FR-AUT-004 every answer about the profile after signing in`() = runBlocking {
        answer(422, """{"ruleId":"BR-AUT-007","field":"username"}""")
        answer(500)
        assertEquals(PasswordAuthState.Rejected("BR-AUT-007", "username"), auth.afterSignIn())
        assertEquals(PasswordAuthState.Unavailable, auth.afterSignIn())
        // Missing, with the registration of another email on the device: the names are asked.
        store.pendingRegistration = PendingRegistration("other@example.com", "Otra", "Persona", "CO", "COP")
        answer(403)
        assertEquals(PasswordAuthState.NeedsProfile, auth.afterSignIn())
        assertNull(auth.completeFromDevice())
        // Completing the profile: invalid names, and every answer of the backend.
        kotlin.test.assertIs<PasswordAuthState.Rejected>(auth.completeProfile(" ", "Pérez", "CO", "COP"))
        answer(422, """{"ruleId":"BR-AUT-007"}"""); answer(403); answer(500); answer(201, profile)
        assertEquals(PasswordAuthState.Rejected("BR-AUT-007", null), auth.completeProfile("Ana", "Pérez", "CO", "COP"))
        assertEquals(PasswordAuthState.NotVerified, auth.completeProfile("Ana", "Pérez", "CO", "COP"))
        assertEquals(PasswordAuthState.Unavailable, auth.completeProfile("Ana", "Pérez", "CO", "COP"))
        assertEquals("u-1", (auth.completeProfile("Ana", "Pérez", "CO", "COP") as PasswordAuthState.SignedIn).profile.id)
    }

    @Test
    fun `FR-AUT-005 recovery without a usable server answers that it did not reach it`() = runBlocking {
        val recovery = PasswordRecovery(OkHttpClient(), ApiEndpoint(server.url("/").toString().trimEnd('/'))) { online }
        assertFalse(recovery.request("not an email"))
        server.shutdown()
        assertFalse(recovery.request("ana@example.com"))
    }
}
