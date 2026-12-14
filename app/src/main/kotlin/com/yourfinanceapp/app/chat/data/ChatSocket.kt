package com.yourfinanceapp.app.chat.data

import com.yourfinanceapp.rules.chat.ChatMessages
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.core.sync.TokenSource
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** ADR-0028: 1 s after a lost connection, doubling up to 60 s, with up to a fifth of random spread. */
object ReconnectDelay {
    const val FIRST_MS = 1_000L
    const val MAX_MS = 60_000L

    fun next(attempt: Int, random: Random = Random.Default): Long {
        val base = (FIRST_MS shl attempt.coerceIn(0, 6)).coerceAtMost(MAX_MS)
        return base + random.nextLong(base / 5 + 1)
    }
}

/**
 * The live socket (ADR-0028, ADR-0039, DEC-118): open while the app is in the foreground. It tells the server
 * which chat is shown, pings every 30 seconds, hands every chat message that arrives to [received] and every
 * change notice to [changed], so friends and shared things update at once. A lost connection comes back with
 * growing waits, and then [reconnected] lets the device download what it missed through the change feed.
 */
class ChatSocket(
    private val client: OkHttpClient,
    private val endpoint: ApiEndpoint,
    private val tokens: TokenSource,
    private val scope: CoroutineScope,
    private val received: suspend (JsonObject) -> Unit,
    private val reconnected: suspend () -> Unit,
    private val random: Random = Random.Default,
    private val pingMs: Long = PING_MS,
    private val changed: suspend () -> Unit = {},
) {
    @Volatile private var socket: WebSocket? = null
    @Volatile private var shown: String? = null
    /** ADR-0039: the app is in the foreground. */
    @Volatile private var live = false
    private var keeper: Job? = null
    private var attempts = 0

    /** The app came to the foreground: the socket opens and stays open. */
    @Synchronized
    fun start() {
        live = true
        if (keeper?.isActive != true) keeper = scope.launch { keep() }
    }

    /** The app went to the background: the socket closes. */
    @Synchronized
    fun stop() {
        live = false
        shown = null
        close()
    }

    /** The chat on screen: connects when needed and tells the server. */
    @Synchronized
    fun show(conversationId: String) {
        shown = conversationId
        if (keeper?.isActive != true) keeper = scope.launch { keep() }
        socket?.send(showMessage(conversationId))
    }

    /** The user left the chat: the server stops sending its messages; the socket stays while the app is open. */
    @Synchronized
    fun hide() {
        shown = null
        if (live) socket?.send(HIDE) else close()
    }

    private fun close() {
        keeper?.cancel()
        keeper = null
        socket?.let { it.send(HIDE); it.close(NORMAL, null) }
        socket = null
    }

    /** Connects (waiting more after each failure) and then pings every 30 seconds. */
    private suspend fun keep() {
        // stop() cancels this job, which ends both loops at their next wait.
        while (socket == null) {
            if (connect()) break
            delay(ReconnectDelay.next(attempts++, random))
        }
        while (true) {
            delay(pingMs)
            (socket ?: return).send(PING)
        }
    }

    private suspend fun connect(): Boolean {
        val token = tokens.idToken() ?: return false
        val request = try {
            Request.Builder().url(endpoint.url() + PATH).header("Authorization", "Bearer $token").build()
        } catch (e: IllegalArgumentException) {
            return false
        }
        val again = attempts > 0
        val opened = client.newWebSocket(request, Listener())
        socket = opened
        opened.send(showMessage(shown ?: return true))
        if (again) scope.launch { runCatching { reconnected() } }
        return true
    }

    private inner class Listener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            attempts = 0
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val json = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
            val type = (json["type"] as? JsonPrimitive)?.content
            // ADR-0039: something changed for this user; the device downloads it.
            if (type == CHANGES) { scope.launch { runCatching { changed() } }; return }
            // Anything else but a message (a refusal, or a shape this version does not know) is left alone.
            if (type != "message") return
            val message = json["message"] as? JsonObject ?: return
            scope.launch { runCatching { received(message) } }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = lost(webSocket)

        // The server closes (an instance stops): answer the close and come back.
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(NORMAL, null)
            lost(webSocket)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = lost(webSocket)
    }

    /** A lost connection comes back after the next wait, while a chat is still on screen. */
    private fun lost(webSocket: WebSocket) {
        if (socket !== webSocket) return
        socket = null
        // After stop() the app is in the background and no chat is on screen: nothing comes back.
        if (!live && shown == null) return
        val wait = ReconnectDelay.next(attempts++, random)
        keeper?.cancel()
        keeper = scope.launch {
            delay(wait)
            keep()
        }
    }

    companion object {
        const val PATH = "/v1/chat/socket"
        /** DEC-157: the presence of the chat on screen is refreshed every 30 seconds. */
        val PING_MS = ChatMessages.PRESENCE_REFRESH.toMillis()
        private const val NORMAL = 1000
        private const val HIDE = """{"type":"hide"}"""
        private const val PING = """{"type":"ping"}"""
        const val CHANGES = "changes"

        private fun showMessage(conversationId: String) = """{"type":"show","conversationId":"$conversationId"}"""
    }
}
