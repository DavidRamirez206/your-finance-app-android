package com.yourfinanceapp.app.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * NFR-PERF-001: what the app does beside its screens (bringing what changed, raising notifications, loading sounds) waits for the
 * first screen to be whole and still, so the phone gives all it has to what the user is looking at. A process the phone starts
 * without a screen, for an alarm or a push, has nothing to wait for.
 */
class Opening(private val screenMs: Long = SCREEN_MS, private val limitMs: Long = LIMIT_MS) {
    private val begun = CompletableDeferred<Unit>()
    private val whole = CompletableDeferred<Unit>()

    /** A screen is on its way. */
    fun begin() {
        begun.complete(Unit)
    }

    /** The first screen has everything in its place. */
    fun end() {
        begun.complete(Unit)
        whole.complete(Unit)
    }

    /** Returns when the first screen is whole; at the latest after the limit, or shortly after the start when there is no screen. */
    suspend fun over() {
        withTimeoutOrNull(screenMs) { begun.await() } ?: return
        withTimeoutOrNull(limitMs) { whole.await() }
    }

    companion object {
        /** From the start of the process to its first activity, on a slow phone. */
        private const val SCREEN_MS = 1_000L

        /** A home that takes longer than this waits together with the rest. */
        private const val LIMIT_MS = 5_000L

        /** The opening of this process. */
        val app = Opening()
    }
}
