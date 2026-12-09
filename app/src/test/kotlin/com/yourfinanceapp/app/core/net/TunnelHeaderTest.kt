package com.yourfinanceapp.app.core.net

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TunnelHeaderTest {
    @Test
    fun `the ngrok header goes only to ngrok domains`() {
        assertEquals(true, TunnelHeader.applies("my-name.ngrok-free.dev"))
        assertEquals(true, TunnelHeader.applies("abc.ngrok-free.app"))
        assertEquals(false, TunnelHeader.applies("api.example.com"))
        assertEquals(false, TunnelHeader.applies("localhost"))
        // A request elsewhere goes out untouched.
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("ok"))
            val client = OkHttpClient.Builder().addInterceptor(TunnelHeader()).build()
            client.newCall(Request.Builder().url(server.url("/v1/changes")).build()).execute().close()
            assertNull(server.takeRequest().getHeader(TunnelHeader.HEADER))
        }
    }

    @Test
    fun `a request to the tunnel carries the header`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("ok"))
            // The tunnel's name, resolved to the local mock server.
            val client = OkHttpClient.Builder()
                .addInterceptor(TunnelHeader())
                .dns(object : okhttp3.Dns { override fun lookup(hostname: String) = listOf(java.net.InetAddress.getByName(server.hostName)) })
                .build()
            client.newCall(Request.Builder().url("http://test.ngrok-free.dev:${server.port}/v1/changes").build()).execute().close()
            assertEquals("true", server.takeRequest().getHeader(TunnelHeader.HEADER))
        }
    }
}
