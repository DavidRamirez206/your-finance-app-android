package com.yourfinanceapp.app.core

import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext

/**
 * What figures computed together read from the database, read once (NFR-PERF-001). Each figure asks for its data as if it were
 * alone; inside [reading] the first one reads it and the others get the same, so all of them tell the same moment too. Outside
 * of it nothing is kept.
 */
class Reading private constructor() : AbstractCoroutineContextElement(Reading) {
    private val known = ConcurrentHashMap<Any, CompletableDeferred<Any?>>()

    private suspend fun once(key: Any, read: suspend () -> Any?): Any? {
        val mine = CompletableDeferred<Any?>()
        known.putIfAbsent(key, mine)?.let { return it.await() }
        return try {
            read().also(mine::complete)
        } catch (e: Throwable) {
            mine.completeExceptionally(e)
            throw e
        }
    }

    companion object Key : CoroutineContext.Key<Reading> {
        /** Computes [block] away from the thread that draws, reading once whatever its figures share; one inside another is the same one. */
        suspend fun <T> reading(block: suspend CoroutineScope.() -> T): T = withContext(Dispatchers.Default + (currentCoroutineContext()[Reading] ?: Reading()), block)

        /** What [read] gives, the same for every figure of the reading under way that asks for [key]. */
        @Suppress("UNCHECKED_CAST")
        suspend fun <T> once(key: Any, read: suspend () -> T): T =
            (currentCoroutineContext()[Reading] ?: return read()).once(key) { read() } as T
    }
}
