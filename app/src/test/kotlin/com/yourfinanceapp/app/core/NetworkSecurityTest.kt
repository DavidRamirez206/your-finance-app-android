package com.yourfinanceapp.app.core

import com.yourfinanceapp.app.core.net.ApiAnswer
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.support.DatabaseTest
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** NFR-SEC: a release build talks to the backend over HTTPS only, and a call never throws. */
class NetworkSecurityTest : DatabaseTest() {
    @Test
    fun `NFR-SEC a release build refuses an address that is not https`() = runBlocking {
        val server = MockWebServer().apply { enqueue(MockResponse().setBody("{}")) }
        val endpoint = ApiEndpoint(server.url("/").toString().trimEnd('/'), httpsOnly = true)
        assertFalse(endpoint.usable())
        val client = ApiClient(OkHttpClient(), endpoint, { "token-1" }, clock)
        assertEquals(ApiAnswer.NETWORK, client.get("/v1/changes").code)
        // Nothing left the device.
        assertEquals(0, server.requestCount)
        assertTrue(ApiEndpoint("https://api.example.com", httpsOnly = true).usable())
        assertTrue(ApiEndpoint("http://10.0.2.2:8080").usable())
    }

    @Test
    fun `NFR-SEC an unusable address is a failed call, not a crash`() = runBlocking {
        val client = ApiClient(OkHttpClient(), ApiEndpoint("not an address"), { "token-1" }, clock)
        assertEquals(ApiAnswer.NETWORK, client.get("/v1/changes").code)
    }

    @Test
    fun `NFR-SEC a debug build uses plain HTTP only with the developer's machine`() = runBlocking {
        for (local in listOf("http://localhost:8080", "http://127.0.0.1:8080", "http://10.0.2.2:8080", "http://localhost", "https://staging.example.com")) {
            assertTrue(ApiEndpoint(local).usable(), local)
        }
        for (other in listOf("http://192.168.1.20:8080", "http://example.com", "http://localhost.evil.com:8080", "http://10.0.2.20:8080", "ftp://localhost", "")) {
            assertFalse(ApiEndpoint(other).usable(), other)
        }
        // Nothing is sent to an address that is not allowed, and the token is never asked for.
        var asked = false
        val client = ApiClient(OkHttpClient(), ApiEndpoint("http://192.168.1.20:8080"), { asked = true; "token-1" }, clock)
        assertEquals(ApiAnswer.NETWORK, client.get("/v1/changes").code)
        assertFalse(asked)
        // The network security configuration of the debug variant names the same hosts and nothing else.
        val config = java.io.File("src/debug/res/xml/network_security_config.xml").readText()
        assertTrue(config.contains("""<base-config cleartextTrafficPermitted="false" />"""))
        assertEquals(ApiEndpoint.LOCAL_HOSTS, Regex("<domain[^>]*>([^<]+)</domain>").findAll(config).map { it.groupValues[1] }.toList())
        // The main manifest, used by release builds, allows no plain HTTP at all.
        assertFalse(java.io.File("src/main/AndroidManifest.xml").readText().contains("usesCleartextTraffic=\"true\""))
    }

    @Test
    fun `NFR-SEC the address entered in a debug build follows the same rule and is kept until cleared`() {
        val prefs = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getSharedPreferences("t", 0)
        val endpoint = ApiEndpoint("http://10.0.2.2:8080", prefs)
        assertTrue(endpoint.override(" http://localhost:8080/ "))
        assertEquals("http://localhost:8080", endpoint.url())
        assertFalse(endpoint.override("http://192.168.1.20:8080"))
        assertFalse(endpoint.override("not an address"))
        assertEquals("http://localhost:8080", endpoint.url())
        assertTrue(endpoint.override("https://staging.example.com"))
        assertTrue(endpoint.override(null))
        assertEquals("http://10.0.2.2:8080", endpoint.url())
        // A release build has nothing to override.
        assertFalse(ApiEndpoint("https://api.example.com", httpsOnly = true).override("https://other.example.com"))
    }

}
