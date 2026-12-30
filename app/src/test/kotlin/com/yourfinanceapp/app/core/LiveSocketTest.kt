package com.yourfinanceapp.app.core

import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.core.sync.LiveSocket
import com.yourfinanceapp.app.core.sync.ReconnectDelay
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Test

/** The live socket of the device against a server that speaks WebSocket (ADR-0039). */
class LiveSocketTest {
    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fromServer = LinkedBlockingQueue<String>()
    private val changes = LinkedBlockingQueue<Boolean>()
    private val sides = mutableListOf<ServerSide>()

    @After
    fun stop() {
        scope.cancel()
        sides.forEach { it.socket?.close(1000, null) }
        // The server waits for its sockets to end; a test does not wait for that.
        runCatching { server.shutdown() }
    }

    /** The server side of one connection: records what the device says and can send or close. */
    private inner class ServerSide : WebSocketListener() {
        init {
            sides += this
        }

        @Volatile var socket: WebSocket? = null
        val opened = LinkedBlockingQueue<Boolean>()
        override fun onOpen(webSocket: WebSocket, response: Response) {
            socket = webSocket
            opened += true
        }
        override fun onMessage(webSocket: WebSocket, text: String) {
            fromServer += text
        }
    }

    private fun socket(token: String? = "token", pingMs: Long = 60_000) =
        LiveSocket(OkHttpClient(), ApiEndpoint(server.url("").toString().trimEnd('/')), { token }, scope, Random(1), pingMs) { changes += true }

    @Test
    fun `ADR-0039 open while the app is in the foreground, a change notice starts a download`() {
        val side = ServerSide()
        server.enqueue(MockResponse().withWebSocketUpgrade(side))
        val socket = socket()
        socket.start()
        socket.start()
        assertTrue(side.opened.poll(20, TimeUnit.SECONDS) == true)
        val request = server.takeRequest()
        assertEquals("/v1/chat/socket", request.path)
        assertEquals("Bearer token", request.getHeader("Authorization"))
        // What is not a change notice is left alone.
        listOf("not json", "[]", """{"type":"message"}""", """{"type":{"nested":true}}""", """{"other":1}""").forEach { side.socket!!.send(it) }
        side.socket!!.send("""{"type":"changes"}""")
        assertEquals(true, changes.poll(20, TimeUnit.SECONDS))
        assertNull(changes.poll(200, TimeUnit.MILLISECONDS))
        // The background closes it, and it does not come back.
        socket.stop()
        Thread.sleep(1_500)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `ADR-0039 a lost connection comes back and the device downloads what it missed`() {
        val first = ServerSide()
        val second = ServerSide()
        server.enqueue(MockResponse().withWebSocketUpgrade(first))
        server.enqueue(MockResponse().withWebSocketUpgrade(second))
        val socket = socket()
        socket.start()
        assertTrue(first.opened.poll(20, TimeUnit.SECONDS) == true)
        assertNull(changes.poll(200, TimeUnit.MILLISECONDS))
        first.socket!!.close(1001, "going away")
        assertTrue(second.opened.poll(20, TimeUnit.SECONDS) == true)
        assertEquals(true, changes.poll(20, TimeUnit.SECONDS))
        socket.stop()
    }

    @Test
    fun `ADR-0039 without a token or a usable address it keeps trying, and the background stops it`() {
        val socket = socket(token = null)
        socket.start()
        Thread.sleep(200)
        socket.stop()
        assertEquals(0, server.requestCount)
        // AC-AUT-016-06: no connection to renew the session is one more reason to wait, never a crash.
        var asked = 0
        val offline = LiveSocket(OkHttpClient(), ApiEndpoint(server.url("").toString().trimEnd('/')), { asked++; throw java.io.IOException("offline") }, scope, Random(1)) { }
        offline.start()
        Thread.sleep(200)
        offline.stop()
        assertEquals(1, asked)
        assertEquals(0, server.requestCount)
        val broken = LiveSocket(OkHttpClient(), ApiEndpoint("not a url"), { "t" }, scope, Random(1)) { }
        broken.start()
        Thread.sleep(200)
        broken.stop()
        broken.stop()
    }

    @Test
    fun `ADR-0039 waits double from one second up to a minute, with a fifth of spread`() {
        val random = Random(7)
        assertTrue(ReconnectDelay.next(0, random) in 1_000L..1_200L)
        assertTrue(ReconnectDelay.next(1, random) in 2_000L..2_400L)
        assertTrue(ReconnectDelay.next(5, random) in 32_000L..38_400L)
        assertTrue(ReconnectDelay.next(6, random) in 60_000L..72_000L)
        assertTrue(ReconnectDelay.next(40, random) in 60_000L..72_000L)
    }

    @Test
    fun `ADR-0039 it pings so the connection stays open`() {
        val side = ServerSide()
        server.enqueue(MockResponse().withWebSocketUpgrade(side))
        val socket = socket(pingMs = 50)
        socket.start()
        assertTrue(side.opened.poll(20, TimeUnit.SECONDS) == true)
        assertEquals("""{"type":"ping"}""", fromServer.poll(20, TimeUnit.SECONDS))
        socket.stop()
    }
}
