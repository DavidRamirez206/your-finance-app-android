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
 * The chat socket (ADR-0028, DEC-118): open while a chat is on screen, one connection for every kind of
 * chat. It tells the server which chat is shown, repeats it every 30 seconds, and hands every message that
 * arrives to [received]. A lost connection comes back with growing waits, and then [reconnected] lets the
 * device download what it missed through the change feed.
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
) {
    @Volatile private var socket: WebSocket? = null
    @Volatile private var shown: String? = null
    private var keeper: Job? = null
    private var attempts = 0

    /** The chat on screen: connects when needed and tells the server. */
    fun show(conversationId: String) {
        shown = conversationId
        if (keeper?.isActive != true) keeper = scope.launch { keep() }
        socket?.send(showMessage(conversationId))
    }

    /** The user left the chat or the app went to the background: the socket closes. */
    fun hide() {
        shown = null
        keeper?.cancel()
        keeper = null
        socket?.let { it.send(HIDE); it.close(NORMAL, null) }
        socket = null
    }

    /** Connects (waiting more after each failure) and then repeats the chat shown every minute. */
    private suspend fun keep() {
        // hide() cancels this job, which ends both loops at their next wait.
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
            // Anything but a message (a refusal, or a shape this version does not know) is left alone.
            if ((json["type"] as? JsonPrimitive)?.content != "message") return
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
        // After hide() there is no chat on screen: keep() then ends at once.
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

        private fun showMessage(conversationId: String) = """{"type":"show","conversationId":"$conversationId"}"""
    }
}
