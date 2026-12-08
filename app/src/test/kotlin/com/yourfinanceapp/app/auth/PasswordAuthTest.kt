package com.yourfinanceapp.app.auth

import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.rules.auth.Registration
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Stands in for the identity provider: accounts by email, with their password and verification. */
class FakePasswordAccounts : PasswordAccounts {
    data class Account(val password: String, var verified: Boolean = false)

    val accounts = mutableMapOf<String, Account>()
    var signedIn: String? = null
    var verificationEmails = 0
    var emailChangeLinks = mutableListOf<String>()
    var reachable = true

    override suspend fun create(email: String, password: String): IdentityOutcome {
        if (!reachable) return IdentityOutcome.OFFLINE
        if (email.lowercase() in accounts) return IdentityOutcome.EMAIL_IN_USE
        accounts[email.lowercase()] = Account(password)
        signedIn = email.lowercase()
        return IdentityOutcome.OK
    }

    override suspend fun sendVerification(): IdentityOutcome {
        if (signedIn == null) return IdentityOutcome.FAILED
        verificationEmails++
        return IdentityOutcome.OK
    }

    override suspend fun signIn(email: String, password: String): IdentityOutcome {
        val account = accounts[email.lowercase()]
        if (account == null || account.password != password) return IdentityOutcome.WRONG_CREDENTIALS
        signedIn = email.lowercase()
        return IdentityOutcome.OK
    }

    /** What the identity provider's recovery page does with the link, with its password policy (DEC-102). */
    fun resetPassword(email: String, newPassword: String): Boolean {
        if (com.yourfinanceapp.rules.auth.Credentials.checkPassword(newPassword) is com.yourfinanceapp.rules.RuleResult.Rejected) return false
        accounts[email.lowercase()] = accounts.getValue(email.lowercase()).copy(password = newPassword)
        return true
    }

    override suspend fun refreshVerified(): Boolean? = signedIn?.let { accounts.getValue(it).verified }

    override suspend fun changeEmail(newEmail: String): IdentityOutcome {
        if (!reachable) return IdentityOutcome.OFFLINE
        emailChangeLinks += newEmail
        return IdentityOutcome.OK
    }

    override fun signedInEmail(): String? = signedIn

    override fun signOut() {
        signedIn = null
    }
}

class MemoryAuthStore : AuthDeviceStore {
    var pendingRegistration: PendingRegistration? = null
    var sends = listOf<Instant>()

    override fun pending() = pendingRegistration
    override fun savePending(registration: PendingRegistration?) {
        pendingRegistration = registration
    }
    override fun resends() = sends
    override fun saveResends(times: List<Instant>) {
        sends = times
    }
}

/** Registration, verification, sign-in and recovery with email and password (FR-AUT-001 to FR-AUT-005). */
class PasswordAuthTest : DatabaseTest() {
    private val server = MockWebServer()
    private val identity = FakePasswordAccounts()
    private val store = MemoryAuthStore()
    private var now = Instant.parse("2026-03-10T15:00:00Z")
    private var online = true
    private val language = com.yourfinanceapp.app.settings.domain.AppLanguage()
    private lateinit var auth: PasswordAuth
    private lateinit var recovery: PasswordRecovery

    private val profile =
        """{"id":"u-1","username":"ana.perez","firstName":"Ana","lastName":"Pérez","email":"ana@example.com","country":"CO","localCurrency":"COP"}"""

    private val ana = Registration("Ana", "Pérez", "ana@example.com", "Secret123", "Secret123", "CO", "COP")

    @Before
    fun start() {
        server.start()
        val endpoint = ApiEndpoint(server.url("/").toString().trimEnd('/'))
        val movingClock = object : Clock() {
            override fun getZone() = ZoneOffset.UTC
            override fun withZone(zone: java.time.ZoneId?) = this
            override fun instant() = now
        }
        auth = PasswordAuth(identity, ProfileApi(ApiClient(OkHttpClient(), endpoint, { "token" }, clock)) { language.current }, store, movingClock) { online }
        recovery = PasswordRecovery(OkHttpClient(), endpoint) { online }
    }

    @After
    fun stop() = server.shutdown()

    @Test
    fun `AC-AUT-001-01 register`() = runBlocking {
        assertEquals(PasswordAuthState.VerificationSent, auth.register(ana))
        assertEquals(1, identity.verificationEmails)
        // The data waits on the device, never the password; nothing reached the backend yet.
        assertEquals(PendingRegistration("ana@example.com", "Ana", "Pérez", "CO", "COP"), store.pendingRegistration)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `AC-AUT-001-02 country required`() = runBlocking {
        assertEquals(PasswordAuthState.Rejected("BR-AUT-001", "country"), auth.register(ana.copy(country = null)))
        assertTrue(identity.accounts.isEmpty())
    }

    @Test
    fun `AC-AUT-001-04 passwords differ`() = runBlocking {
        assertEquals(PasswordAuthState.Rejected("BR-AUT-003", "confirmation"), auth.register(ana.copy(confirmation = "Secret124")))
        assertTrue(identity.accounts.isEmpty())
    }

    @Test
    fun `AC-AUT-001-05 weak password`() = runBlocking {
        assertEquals(PasswordAuthState.Rejected("BR-AUT-004", "digit"), auth.register(ana.copy(password = "abcdefgh", confirmation = "abcdefgh")))
    }

    @Test
    fun `FR-AUT-001 an email already registered says only that it cannot be used`() = runBlocking {
        identity.accounts["ana@example.com"] = FakePasswordAccounts.Account("Other123", verified = true)
        assertEquals(PasswordAuthState.EmailUnavailable, auth.register(ana))
        online = false
        assertEquals(PasswordAuthState.Unavailable, auth.register(ana.copy(email = "luis@example.com")))
    }

    @Test
    fun `AC-AUT-002-01 login blocked until verified`() = runBlocking {
        auth.register(ana)
        identity.signOut()
        assertEquals(PasswordAuthState.NotVerified, auth.signIn("ana@example.com", "Secret123"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `AC-AUT-002-02 verified`() = runBlocking {
        auth.register(ana)
        identity.accounts.getValue("ana@example.com").verified = true
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"profile_required"}"""))
        server.enqueue(MockResponse().setResponseCode(201).setBody(profile))
        // The profile is created with the data kept since the registration.
        val state = auth.afterSignIn()
        assertEquals("ana.perez", (state as PasswordAuthState.SignedIn).profile.username)
        server.takeRequest()
        val body = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertEquals("CO" to "Pérez", body.getValue("country").jsonPrimitive.content to body.getValue("lastName").jsonPrimitive.content)
        assertNull(store.pendingRegistration)
    }

    @Test
    fun `FR-AUT-002 verified on another device the names, country and currency are asked`() = runBlocking {
        identity.accounts["ana@example.com"] = FakePasswordAccounts.Account("Secret123", verified = true)
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"profile_required"}"""))
        assertEquals(PasswordAuthState.NeedsProfile, auth.signIn("ana@example.com", "Secret123"))
        server.enqueue(MockResponse().setResponseCode(201).setBody(profile))
        assertTrue(auth.completeProfile("Ana", "Pérez", "CO", "COP") is PasswordAuthState.SignedIn)
    }

    @Test
    fun `AC-AUT-003-01 60 seconds`() = runBlocking {
        auth.register(ana)
        now = now.plusSeconds(30)
        assertEquals(PasswordAuthState.TryLater(Instant.parse("2026-03-10T15:01:00Z")), auth.resendVerification())
        assertEquals(1, identity.verificationEmails)
        now = now.plusSeconds(30)
        assertEquals(PasswordAuthState.VerificationSent, auth.resendVerification())
        assertEquals(2, identity.verificationEmails)
    }

    @Test
    fun `AC-AUT-003-02 five per hour`() = runBlocking {
        auth.register(ana) // 10:00
        repeat(4) {
            now = now.plusSeconds(750)
            assertEquals(PasswordAuthState.VerificationSent, auth.resendVerification())
        }
        now = Instant.parse("2026-03-10T15:55:00Z")
        assertEquals(PasswordAuthState.TryLater(Instant.parse("2026-03-10T16:00:00Z")), auth.resendVerification())
        assertEquals(5, identity.verificationEmails)
        now = Instant.parse("2026-03-10T16:00:00Z")
        assertEquals(PasswordAuthState.VerificationSent, auth.resendVerification())
    }

    @Test
    fun `AC-AUT-004-01 same message`() = runBlocking {
        identity.accounts["ana@example.com"] = FakePasswordAccounts.Account("Secret123", verified = true)
        val wrongPassword = auth.signIn("ana@example.com", "Wrong1234")
        val unknown = auth.signIn("nobody@example.com", "Secret123")
        assertEquals(PasswordAuthState.WrongCredentials, wrongPassword)
        assertEquals(wrongPassword, unknown)
    }

    @Test
    fun `AC-AUT-004-02 success`() = runBlocking {
        identity.accounts["ana@example.com"] = FakePasswordAccounts.Account("Secret123", verified = true)
        server.enqueue(MockResponse().setResponseCode(200).setBody(profile))
        val state = auth.signIn(" ana@example.com ", "Secret123")
        assertEquals("ana.perez", (state as PasswordAuthState.SignedIn).profile.username)
    }

    @Test
    fun `FR-AUT-005 recovery asks the backend without a session`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(204))
        assertTrue(recovery.request(" ana@example.com "))
        val request = server.takeRequest()
        assertEquals("/v1/password-recovery" to null, request.path to request.getHeader("Authorization"))
        assertEquals("ana@example.com", Json.parseToJsonElement(request.body.readUtf8()).jsonObject.getValue("email").jsonPrimitive.content)
        // An address that is not an email, or no connection: nothing is sent.
        assertFalse(recovery.request("ana"))
        online = false
        assertFalse(recovery.request("ana@example.com"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `AC-AUT-005-01 reset`() = runBlocking {
        identity.accounts["ana@example.com"] = FakePasswordAccounts.Account("Secret123", verified = true)
        server.enqueue(MockResponse().setResponseCode(204))
        assertTrue(recovery.request("ana@example.com"))
        // She opens the link and sets the new password on the identity provider's page.
        assertTrue(identity.resetPassword("ana@example.com", "NewPass2026"))
        assertEquals(PasswordAuthState.WrongCredentials, auth.signIn("ana@example.com", "Secret123"))
        server.enqueue(MockResponse().setResponseCode(200).setBody(profile))
        assertTrue(auth.signIn("ana@example.com", "NewPass2026") is PasswordAuthState.SignedIn)
    }

    @Test
    fun `AC-AUT-005-02 policy applies`() {
        identity.accounts["ana@example.com"] = FakePasswordAccounts.Account("Secret123", verified = true)
        assertEquals(false, identity.resetPassword("ana@example.com", "short1"))
        assertEquals("Secret123", identity.accounts.getValue("ana@example.com").password)
    }

    @Test
    fun `AC-AUT-011-02 before login`() = runBlocking {
        val settings = com.yourfinanceapp.app.settings.domain.SettingsUseCases(db, com.yourfinanceapp.app.core.sync.Outbox(db.outbox()), clock, language, com.yourfinanceapp.app.categories.domain.DefaultCategoryNames { null })
        // A fresh installation: the visitor switches to Spanish on the login.
        assertTrue(settings.setLanguageBeforeSignIn("es") is com.yourfinanceapp.rules.RuleResult.Ok)
        assertEquals("es", language.current)
        assertEquals(0, db.outbox().count())
        // Still Spanish after the app restarts.
        val restarted = com.yourfinanceapp.app.settings.domain.AppLanguage()
        com.yourfinanceapp.app.settings.domain.SettingsUseCases(db, com.yourfinanceapp.app.core.sync.Outbox(db.outbox()), clock, restarted, com.yourfinanceapp.app.categories.domain.DefaultCategoryNames { null }).restore()
        assertEquals("es", restarted.current)
        // The texts of the sign-in flows exist in Spanish.
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals("Tu cuenta ahora entra con Google; la contraseña anterior ya no sirve.", spanish(context).getString(AuthNotice.PASSWORD_REPLACED.text))
        // Registering sends it as the language of the new profile.
        auth.register(ana)
        identity.accounts.getValue("ana@example.com").verified = true
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"profile_required"}"""))
        server.enqueue(MockResponse().setResponseCode(201).setBody(profile))
        auth.afterSignIn()
        server.takeRequest()
        assertEquals("es", Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject.getValue("language").jsonPrimitive.content)
    }

    @Test
    fun `AC-AUT-015-09 told that the password no longer works`() = runBlocking {
        val google = GoogleSignInFlow(ProfileApi(ApiClient(OkHttpClient(), ApiEndpoint(server.url("/").toString().trimEnd('/')), { "google-token" }, clock)), store)
        // On another phone: no registration data here; the account existed and lost its password.
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"profile_required"}"""))
        val state = google.start { GoogleSignInResult.SignedIn(SignedInIdentity("ana@gmail.com", "Ana Pérez", isNewUser = false, hasPassword = false)) }
        assertEquals(SignInState.NeedsProfile("Ana", "Pérez", passwordReplaced = true), state)
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals("Your account now signs in with Google; the previous password no longer works.", context.getString(AuthNotice.PASSWORD_REPLACED.text))
        // A first Google sign-in, or a verified account that keeps its password, is not told anything.
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"profile_required"}"""))
        assertEquals(false, (google.start { GoogleSignInResult.SignedIn(SignedInIdentity("luis@gmail.com", "Luis", isNewUser = true)) } as SignInState.NeedsProfile).passwordReplaced)
        server.enqueue(MockResponse().setResponseCode(200).setBody(profile))
        assertEquals(false, (google.start { GoogleSignInResult.SignedIn(SignedInIdentity("ana@example.com", "Ana", isNewUser = false, hasPassword = true)) } as SignInState.SignedIn).passwordReplaced)
    }

    @Test
    fun `AC-AUT-015-05 linking verifies an unverified registration`() = runBlocking {
        auth.register(ana.copy(email = "ana@gmail.com"))
        // She never verified; signing in with Google verifies the email, and the data kept here completes it.
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"profile_required"}"""))
        server.enqueue(MockResponse().setResponseCode(201).setBody(profile.replace("ana@example.com", "ana@gmail.com")))
        val google = GoogleSignInFlow(ProfileApi(ApiClient(OkHttpClient(), ApiEndpoint(server.url("/").toString().trimEnd('/')), { "google-token" }, clock)), store)
        val state = google.start { GoogleSignInResult.SignedIn(SignedInIdentity("ana@gmail.com", "Ana Pérez", isNewUser = false, hasPassword = false)) }
        assertEquals("ana.perez", (state as SignInState.SignedIn).profile.username)
        assertTrue(state.passwordReplaced)
        server.takeRequest()
        val body = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertEquals("CO", body.getValue("country").jsonPrimitive.content)
        assertNull(store.pendingRegistration)
    }
}
