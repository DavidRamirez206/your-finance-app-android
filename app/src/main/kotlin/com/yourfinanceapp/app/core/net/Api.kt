package com.yourfinanceapp.app.core.net

import android.content.SharedPreferences
import com.yourfinanceapp.app.core.sync.TokenSource
import com.yourfinanceapp.app.core.time.ServerClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.time.Instant

/**
 * Where the backend is. The address comes from the build (`yfa.apiBaseUrl` in local.properties for a debug
 * build); a debug build can replace it at run time. Plain HTTP is only for the developer's own machine:
 * `localhost` and `127.0.0.1` (a phone with `adb reverse`) and `10.0.2.2` (the emulator). Anything else
 * is HTTPS, in every build.
 */
class ApiEndpoint(private val default: String, private val overrides: SharedPreferences? = null, private val httpsOnly: Boolean = false) {
    fun url(): String = overrides?.getString(KEY, null)?.takeIf { it.isNotBlank() } ?: default

    /**
     * A release build talks to the backend over HTTPS only (NFR-SEC); a debug build also over plain HTTP to
     * the developer's machine. Any other address is refused before anything leaves the device.
     */
    fun usable(): Boolean = allowed(url())

    private fun allowed(url: String): Boolean =
        url.startsWith("https://") || (!httpsOnly && LOCAL_HTTP.matches(url))

    /** Sets the address used instead of the build's, or removes it with null. False when it is not an address. */
    fun override(url: String?): Boolean {
        val prefs = overrides ?: return false
        val clean = url?.trim()?.trimEnd('/')
        if (clean.isNullOrEmpty()) {
            prefs.edit().remove(KEY).apply()
            return true
        }
        if (!ADDRESS.matches(clean) || !allowed(clean)) return false
        prefs.edit().putString(KEY, clean).apply()
        return true
    }

    companion object {
        const val PREFERENCES = "debug-settings"
        private const val KEY = "api-url"
        private val ADDRESS = Regex("https?://[A-Za-z0-9.\\-]+(:\\d{1,5})?(/.*)?")

        /** Hosts a debug build may reach over plain HTTP; the same list as the debug network security configuration. */
        val LOCAL_HOSTS = listOf("localhost", "127.0.0.1", "10.0.2.2")
        private val LOCAL_HTTP = Regex("http://(localhost|127\\.0\\.0\\.1|10\\.0\\.2\\.2)(:\\d{1,5})?(/.*)?")
    }
}

/** Answer of the backend, or why there is none. */
data class ApiAnswer(val code: Int, val body: String) {
    companion object {
        const val NETWORK = -1
        const val SIGNED_OUT = -2
    }
}

/** Authenticated calls to the backend. Every answer also measures the server clock (ADR-0004). */
class ApiClient(
    private val client: OkHttpClient,
    private val endpoint: ApiEndpoint,
    private val tokens: TokenSource,
    private val clock: ServerClock,
) {
    suspend fun get(path: String): ApiAnswer = call(path, null, "GET")

    suspend fun post(path: String, json: String): ApiAnswer = call(path, json.toRequestBody(JSON), "POST")

    suspend fun put(path: String, json: String): ApiAnswer = call(path, json.toRequestBody(JSON), "PUT")

    /** A binary body, such as the profile photo. */
    suspend fun put(path: String, bytes: ByteArray, mediaType: String): ApiAnswer = call(path, bytes.toRequestBody(mediaType.toMediaType()), "PUT")

    suspend fun delete(path: String): ApiAnswer = call(path, null, "DELETE")

    // Any failure here, the token and the clock included, is a call without an answer: never an exception.
    private suspend fun call(path: String, body: RequestBody?, method: String): ApiAnswer = try {
        attempt(path, body, method)
    } catch (e: kotlin.coroutines.cancellation.CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.w("YourFinanceApp", "call failed: ${e.javaClass.name}")
        ApiAnswer(ApiAnswer.NETWORK, "")
    }

    private suspend fun attempt(path: String, body: RequestBody?, method: String): ApiAnswer {
        if (!endpoint.usable()) return ApiAnswer(ApiAnswer.NETWORK, "")
        val token = tokens.idToken() ?: return ApiAnswer(ApiAnswer.SIGNED_OUT, "")
        val answer = send(path, body, method, token)
        if (answer.code != UNAUTHORIZED) return answer
        // FR-AUT-016: the server refuses an ended session at once, while the token kept here still looks good for
        // up to an hour. Asking for another one tells which it is; a good one sends the same call once more.
        return tokens.renewed()?.let { send(path, body, method, it) } ?: answer
    }

    private suspend fun send(path: String, body: RequestBody?, method: String, token: String): ApiAnswer {
        // An address that is not a URL is a failed call, never an exception.
        val url = (endpoint.url() + path).toHttpUrlOrNull() ?: return ApiAnswer(ApiAnswer.NETWORK, "")
        val request = Request.Builder().url(url).header("Authorization", "Bearer $token")
            .method(method, body)
            .build()
        return withContext(Dispatchers.IO) {
            try {
                val sentAt = Instant.now()
                // Cancelling the coroutine cancels the call too: a slow server never holds the caller past its limit.
                val call = client.newCall(request)
                val cancel = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.invokeOnCompletion { if (it != null) call.cancel() }
                try { call.execute() } finally { cancel?.dispose() }.use { response ->
                    response.header(SERVER_TIME)?.let { header ->
                        runCatching { Instant.parse(header) }.getOrNull()?.let { clock.measured(it, sentAt) }
                    }
                    ApiAnswer(response.code, response.body?.string().orEmpty())
                }
            } catch (e: IOException) {
                ApiAnswer(ApiAnswer.NETWORK, "")
            } catch (e: IllegalArgumentException) {
                // The configured address is not usable.
                ApiAnswer(ApiAnswer.NETWORK, "")
            } catch (e: IllegalStateException) {
                // A closed client or an answer read twice: a failed call, tried again later.
                ApiAnswer(ApiAnswer.NETWORK, "")
            }
        }
    }

    companion object {
        const val SERVER_TIME = "Server-Time"
        private const val UNAUTHORIZED = 401
        private val JSON = "application/json".toMediaType()
    }
}
