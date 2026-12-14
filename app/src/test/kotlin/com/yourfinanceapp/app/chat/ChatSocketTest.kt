package com.yourfinanceapp.app.chat

import com.yourfinanceapp.app.chat.data.ChatSocket
import com.yourfinanceapp.app.chat.data.ReconnectDelay
import com.yourfinanceapp.app.core.net.ApiEndpoint
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The chat socket of the device against a server that speaks WebSocket (ADR-0028, DEC-118). */
class ChatSocketTest {
    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fromServer = LinkedBlockingQueue<String>()
    private val received = LinkedBlockingQueue<JsonObject>()
    private var reconnections = 0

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

    private val changes = LinkedBlockingQueue<Boolean>()

    private fun socket(token: String? = "token", pingMs: Long = 60_000) = ChatSocket(
        OkHttpClient(), ApiEndpoint(server.url("").toString().trimEnd('/')), { token }, scope,
        { received += it }, { reconnections++ }, Random(1), pingMs, changed = { changes += true },
    )

    @Test
    fun `ADR-0039 open while the app is in the foreground, a change notice starts a download`() {
        val side = ServerSide()
        server.enqueue(MockResponse().withWebSocketUpgrade(side))
        val socket = socket()
        socket.start()
        assertTrue(side.opened.poll(5, TimeUnit.SECONDS) == true)
        side.socket!!.send("""{"type":"changes"}""")
        assertEquals(true, changes.poll(5, TimeUnit.SECONDS))
        // A chat shown and left keeps the same connection while the app is open.
        socket.show("c-1")
        assertEquals("""{"type":"show","conversationId":"c-1"}""", fromServer.poll(5, TimeUnit.SECONDS))
        socket.hide()
        assertEquals("""{"type":"hide"}""", fromServer.poll(5, TimeUnit.SECONDS))
        side.socket!!.send("""{"type":"changes"}""")
        assertEquals(true, changes.poll(5, TimeUnit.SECONDS))
        // The background closes it, and it does not come back.
        socket.stop()
        assertEquals("""{"type":"hide"}""", fromServer.poll(5, TimeUnit.SECONDS))
        Thread.sleep(1_500)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `AC-CHT-006-03 one connection shows each chat and brings its messages`() {
        val side = ServerSide()
        server.enqueue(MockResponse().withWebSocketUpgrade(side))
        val socket = socket()
        socket.show("c-1")
        assertTrue(side.opened.poll(5, TimeUnit.SECONDS) == true)
        assertEquals("""{"type":"show","conversationId":"c-1"}""", fromServer.poll(5, TimeUnit.SECONDS))
        val request = server.takeRequest()
        assertEquals("/v1/chat/socket", request.path)
        assertEquals("Bearer token", request.getHeader("Authorization"))
        side.socket!!.send("""{"type":"message","message":{"id":"m-1","body":"Hi"}}""")
        assertEquals("Hi", received.poll(5, TimeUnit.SECONDS)!!["body"]!!.jsonPrimitive.content)
        // Something else from the server is ignored.
        side.socket!!.send("""{"type":"refused","ruleId":"BR-CHT-004"}""")
        side.socket!!.send("not json")
        side.socket!!.send("""{"type":"message"}""")
        side.socket!!.send("""{"message":{"id":"m-2"}}""")
        side.socket!!.send("""{"type":{"nested":true},"message":{"id":"m-3"}}""")
        // The next chat goes over the same connection; leaving closes it.
        socket.show("c-2")
        assertEquals("""{"type":"show","conversationId":"c-2"}""", fromServer.poll(5, TimeUnit.SECONDS))
        socket.hide()
        assertEquals("""{"type":"hide"}""", fromServer.poll(5, TimeUnit.SECONDS))
        assertEquals(1, server.requestCount)
        assertEquals(0, received.size)
    }

    @Test
    fun `ADR-0028 a lost connection comes back and the device downloads what it missed`() {
        val first = ServerSide()
        val second = ServerSide()
        server.enqueue(MockResponse().withWebSocketUpgrade(first))
        server.enqueue(MockResponse().withWebSocketUpgrade(second))
        val socket = socket()
        socket.show("c-1")
        assertTrue(first.opened.poll(5, TimeUnit.SECONDS) == true)
        fromServer.poll(5, TimeUnit.SECONDS)
        first.socket!!.close(1001, "going away")
        assertTrue(second.opened.poll(10, TimeUnit.SECONDS) == true)
        assertEquals("""{"type":"show","conversationId":"c-1"}""", fromServer.poll(5, TimeUnit.SECONDS))
        val deadline = System.currentTimeMillis() + 5_000
        while (reconnections == 0 && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertEquals(1, reconnections)
        socket.hide()
    }

    @Test
    fun `ADR-0028 without a token or a usable address it keeps trying, and hiding stops it`() {
        val socket = socket(token = null)
        socket.show("c-1")
        Thread.sleep(200)
        socket.hide()
        assertEquals(0, server.requestCount)
        val broken = ChatSocket(OkHttpClient(), ApiEndpoint("not a url"), { "t" }, scope, { }, { }, Random(1))
        broken.show("c-1")
        Thread.sleep(200)
        broken.hide()
        broken.hide()
    }

    @Test
    fun `ADR-0028 waits double from one second up to a minute, with a fifth of spread`() {
        val random = Random(7)
        assertTrue(ReconnectDelay.next(0, random) in 1_000L..1_200L)
        assertTrue(ReconnectDelay.next(1, random) in 2_000L..2_400L)
        assertTrue(ReconnectDelay.next(5, random) in 32_000L..38_400L)
        assertTrue(ReconnectDelay.next(6, random) in 60_000L..72_000L)
        assertTrue(ReconnectDelay.next(40, random) in 60_000L..72_000L)
    }

    @Test
    fun `ADR-0028 the chat on screen is repeated every minute`() {
        val side = ServerSide()
        server.enqueue(MockResponse().withWebSocketUpgrade(side))
        val socket = socket(pingMs = 50)
        socket.show("c-1")
        assertTrue(side.opened.poll(5, TimeUnit.SECONDS) == true)
        assertEquals("""{"type":"show","conversationId":"c-1"}""", fromServer.poll(5, TimeUnit.SECONDS))
        assertEquals("""{"type":"ping"}""", fromServer.poll(5, TimeUnit.SECONDS))
        socket.hide()
    }
}
