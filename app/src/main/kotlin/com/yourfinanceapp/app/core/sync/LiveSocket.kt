package com.yourfinanceapp.app.core.sync

import com.yourfinanceapp.app.core.net.ApiEndpoint
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** ADR-0039: 1 s after a lost connection, doubling up to 60 s, with up to a fifth of random spread. */
object ReconnectDelay {
    const val FIRST_MS = 1_000L
    const val MAX_MS = 60_000L

    fun next(attempt: Int, random: Random = Random.Default): Long {
        val base = (FIRST_MS shl attempt.coerceIn(0, 6)).coerceAtMost(MAX_MS)
        return base + random.nextLong(base / 5 + 1)
    }
}

/**
 * The live socket (ADR-0039): open while the app is in the foreground, so friends and shared things update at
 * once. It only hears that something changed, and [changed] downloads it. It pings every 30 seconds to stay
 * open. A lost connection comes back with growing waits, and then [changed] runs too, for what was missed.
 */
class LiveSocket(
    private val client: OkHttpClient,
    private val endpoint: ApiEndpoint,
    private val tokens: TokenSource,
    private val scope: CoroutineScope,
    private val random: Random = Random.Default,
    private val pingMs: Long = PING_MS,
    private val changed: suspend () -> Unit,
) {
    @Volatile private var socket: WebSocket? = null
    /** The app is in the foreground. */
    @Volatile private var live = false
    /** A connection was lost and none has opened since. */
    @Volatile private var missed = false
    private var keeper: Job? = null
    private var attempts = 0

    /** The app came to the foreground: the socket opens and stays open. */
    @Synchronized
    fun start() {
        live = true
        if (keeper?.isActive != true) keeper = scope.launch { keep() }
    }

    /** The app went to the background, or the user signed out: the socket closes and does not come back. */
    @Synchronized
    fun stop() {
        live = false
        missed = false
        keeper?.cancel()
        keeper = null
        socket?.close(NORMAL, null)
        socket = null
    }

    /** Connects (waiting more after each failure) and then pings; stop() cancels it at its next wait. */
    private suspend fun keep() {
        while (socket == null && !connect()) delay(ReconnectDelay.next(attempts++, random))
        while (true) {
            delay(pingMs)
            (socket ?: return).send(PING)
        }
    }

    private suspend fun connect(): Boolean {
        val token = try {
            tokens.idToken()
        } catch (e: java.io.IOException) {
            // No connection to renew it: tried again after the next wait.
            null
        } ?: return false
        val request = try {
            Request.Builder().url(endpoint.url() + PATH).header("Authorization", "Bearer $token").build()
        } catch (e: IllegalArgumentException) {
            return false
        }
        socket = client.newWebSocket(request, Listener())
        return true
    }

    private fun download() {
        scope.launch { runCatching { changed() } }
    }

    private inner class Listener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            attempts = 0
            if (missed) download()
            missed = false
        }

        // Anything else but a change notice is of a version this app does not know, and is left alone.
        override fun onMessage(webSocket: WebSocket, text: String) {
            val type = runCatching { (Json.parseToJsonElement(text).jsonObject["type"] as? JsonPrimitive)?.content }.getOrNull()
            if (type == CHANGES) download()
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = lost(webSocket)

        // The server closes (an instance stops): answer the close and come back.
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(NORMAL, null)
            lost(webSocket)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = lost(webSocket)
    }

    /** A lost connection comes back after the next wait, while the app is still in the foreground. */
    @Synchronized
    private fun lost(webSocket: WebSocket) {
        if (socket !== webSocket) return
        socket = null
        if (!live) return
        missed = true
        val wait = ReconnectDelay.next(attempts++, random)
        keeper?.cancel()
        keeper = scope.launch {
            delay(wait)
            keep()
        }
    }

    companion object {
        /** The path of the first published version of the server; it stays so every version works with it. */
        const val PATH = "/v1/chat/socket"
        const val PING_MS = 30_000L
        private const val NORMAL = 1000
        private const val PING = """{"type":"ping"}"""
        const val CHANGES = "changes"
    }
}
