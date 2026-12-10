package com.yourfinanceapp.app.auth

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.support.DatabaseTest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Sign in with Google on the device (FR-AUT-015), with the identity provider and the backend replaced. */
class GoogleSignInTest : DatabaseTest() {
    private val server = MockWebServer()
    private lateinit var flow: GoogleSignInFlow

    private val ana = GoogleSignInResult.SignedIn(SignedInIdentity("ana@gmail.com", "Ana Pérez"))
    private val profile =
        """{"id":"u-1","username":"ana.perez","firstName":"Ana","lastName":"Pérez","email":"ana@gmail.com","country":"CO","localCurrency":"COP"}"""

    @Before
    fun start() {
        server.start()
        flow = GoogleSignInFlow(ProfileApi(ApiClient(OkHttpClient(), ApiEndpoint(server.url("/").toString().trimEnd('/')), { "google-token" }, clock)))
    }

    @After
    fun stop() = server.shutdown()

    @Test
    fun `AC-AUT-015-01 first sign-in creates the account`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"profile_required"}"""))
        server.enqueue(MockResponse().setResponseCode(201).setBody(profile))
        // No account yet: the names from Google are proposed and country and local currency are asked.
        val first = flow.start { ana }
        assertEquals(SignInState.NeedsProfile("Ana", "Pérez"), first)
        assertEquals("/v1/profile", server.takeRequest().path)

        val done = flow.complete("Ana", "Pérez", "CO", "COP")
        assertEquals("ana.perez", (done as SignInState.SignedIn).profile.username)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("Bearer google-token", request.getHeader("Authorization"))
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("CO", body.getValue("country").jsonPrimitive.content)
        assertEquals("COP", body.getValue("localCurrency").jsonPrimitive.content)
        assertEquals("Pérez", body.getValue("lastName").jsonPrimitive.content)
    }

    @Test
    fun `AC-AUT-015-02 country and local currency required`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(422).setBody("""{"ruleId":"BR-AUT-012","messageKey":"error.br_aut_012.localCurrency","field":"localCurrency"}"""))
        assertEquals(SignInState.Rejected("BR-AUT-012", "localCurrency"), flow.complete("Ana", "Pérez", "CO", ""))
    }

    @Test
    fun `AC-AUT-015-03 existing email is linked, not duplicated`() = runBlocking {
        // The backend already has the account of that person: she enters it, nothing is asked or created.
        server.enqueue(MockResponse().setBody(profile))
        val state = flow.start { ana }
        assertEquals("u-1", (state as SignInState.SignedIn).profile.id)
        assertEquals(1, server.requestCount)
        assertEquals("GET", server.takeRequest().method)
    }

    @Test
    fun `FR-AUT-015 a Google account without a family name leaves the last name to be asked`() {
        assertEquals("Ana" to "", GoogleSignInFlow.proposedNames("Ana"))
        assertEquals("Ana" to "Pérez Gómez", GoogleSignInFlow.proposedNames("  Ana  Pérez Gómez "))
        assertEquals("" to "", GoogleSignInFlow.proposedNames(null))
    }

    @Test
    fun `FR-AUT-015 cancelling or a missing configuration signs nobody in and calls nothing`() = runBlocking {
        assertEquals(SignInState.Cancelled, flow.start { GoogleSignInResult.Cancelled })
        assertEquals(SignInState.NotConfigured, flow.start { GoogleSignInResult.NotConfigured })
        assertEquals(SignInState.GoogleFailed("network"), flow.start { GoogleSignInResult.Failed("network") })
        assertEquals(0, server.requestCount)
        // BR-XCT-009: signing in needs the server.
        server.enqueue(MockResponse().setResponseCode(503))
        assertEquals(SignInState.Unavailable, flow.start { ana })
    }

    @Test
    fun `ADR-0009 only a debug build can point the app at another backend`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val debug = ApiEndpoint("http://10.0.2.2:8080", context.getSharedPreferences(ApiEndpoint.PREFERENCES, Context.MODE_PRIVATE))
        assertEquals("http://10.0.2.2:8080", debug.url())
        assertTrue(debug.override(" https://192.168.1.20:8443/ "))
        assertEquals("https://192.168.1.20:8443", debug.url())
        assertFalse(debug.override("192.168.1.20"))
        assertEquals("https://192.168.1.20:8443", debug.url())
        assertTrue(debug.override(""))
        assertEquals("http://10.0.2.2:8080", debug.url())
        // Without the debug settings the address of the build cannot be replaced.
        val release = ApiEndpoint("https://api.example.test")
        assertFalse(release.override("http://192.168.1.20:8080"))
        assertEquals("https://api.example.test", release.url())
    }
    @Test
    fun `AC-AUT-015-05 a registration kept on the device is completed, also when it fails or is someone else's`() = runBlocking {
        val store = MemoryAuthStore()
        val google = GoogleSignInFlow(ProfileApi(ApiClient(OkHttpClient(), ApiEndpoint(server.url("/").toString().trimEnd('/')), { "google-token" }, clock)), store)
        val returning = GoogleSignInResult.SignedIn(SignedInIdentity("ana@gmail.com", "Ana Pérez", isNewUser = false, hasPassword = false))
        val withPassword = GoogleSignInResult.SignedIn(SignedInIdentity("ana@gmail.com", "Ana Pérez", isNewUser = false, hasPassword = true))
        val noEmail = GoogleSignInResult.SignedIn(SignedInIdentity(null, null))
        // Nothing kept: the names are proposed; the password was replaced only for an old account without one.
        server.enqueue(MockResponse().setResponseCode(403))
        assertEquals(SignInState.NeedsProfile("Ana", "Pérez", passwordReplaced = true), google.start { returning })
        server.enqueue(MockResponse().setResponseCode(403))
        assertEquals(SignInState.NeedsProfile("Ana", "Pérez", passwordReplaced = false), google.start { withPassword })
        server.enqueue(MockResponse().setResponseCode(403))
        assertEquals(SignInState.NeedsProfile("", ""), google.start { noEmail })
        // Kept for this email: completed at once; a refusal or no answer is told.
        store.pendingRegistration = PendingRegistration("ANA@gmail.com", "Ana", "Pérez", "CO", "COP")
        server.enqueue(MockResponse().setResponseCode(403))
        server.enqueue(MockResponse().setResponseCode(422).setBody("""{"ruleId":"BR-AUT-001","field":"country"}"""))
        assertEquals(SignInState.Rejected("BR-AUT-001", "country"), google.start { returning })
        server.enqueue(MockResponse().setResponseCode(403))
        server.enqueue(MockResponse().setResponseCode(500))
        assertEquals(SignInState.Unavailable, google.start { returning })
        server.enqueue(MockResponse().setResponseCode(403))
        server.enqueue(MockResponse().setResponseCode(201).setBody(profile))
        assertEquals(true, (google.start { returning } as SignInState.SignedIn).passwordReplaced)
        // Kept for another email: not used.
        store.pendingRegistration = PendingRegistration("luis@gmail.com", "Luis", "Gómez", "CO", "COP")
        server.enqueue(MockResponse().setResponseCode(403))
        assertEquals(SignInState.NeedsProfile("Ana", "Pérez", passwordReplaced = true), google.start { returning })
        // The profile refused or not answered at the start.
        server.enqueue(MockResponse().setResponseCode(422).setBody("""{"ruleId":"BR-AUT-006"}"""))
        assertEquals(SignInState.Rejected("BR-AUT-006", null), google.start { ana })
        server.enqueue(MockResponse().setResponseCode(503))
        assertEquals(SignInState.Unavailable, google.start { ana })
        server.enqueue(MockResponse().setResponseCode(403))
        assertEquals(SignInState.Unavailable, google.complete("Ana", "Pérez", "CO", "COP"))
    }

}
