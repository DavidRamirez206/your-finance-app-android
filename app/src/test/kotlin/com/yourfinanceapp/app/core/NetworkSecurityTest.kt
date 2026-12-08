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
}
