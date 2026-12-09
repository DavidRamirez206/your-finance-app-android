package com.yourfinanceapp.app.core.net

import okhttp3.Interceptor
import okhttp3.Response

/**
 * Debug builds only: a request to an ngrok development domain carries `ngrok-skip-browser-warning`, so the
 * tunnel of the local test server never answers the app with its browser warning page.
 */
class TunnelHeader : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!applies(request.url.host)) return chain.proceed(request)
        return chain.proceed(request.newBuilder().header(HEADER, "true").build())
    }

    companion object {
        const val HEADER = "ngrok-skip-browser-warning"
        private val DOMAINS = listOf(".ngrok-free.dev", ".ngrok-free.app", ".ngrok.app", ".ngrok.dev")

        fun applies(host: String): Boolean = DOMAINS.any { host.endsWith(it) }
    }
}
