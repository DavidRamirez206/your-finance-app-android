package com.yourfinanceapp.app.streaks.domain

import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.streaks.data.StreakApi
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * DEC-158: tells the server of a real opening of the app, once per visit to the foreground, when the user is
 * signed in and, with the PIN or fingerprint lock on, after unlocking. An opening without a connection is told
 * when the connection comes while the app is still in the foreground. Nothing in the background calls it: the
 * safety sync, change notices and scheduled work never count for the streak.
 */
/** A streak that just went up: the personal one, or the one shared with [friend] in a chat (FR-STK-001, FR-STK-002). */
/** A streak shown big: a rise counts up to [count]; a [replay] (the user touched the streak) shows the day's number as it is. */
data class StreakRise(val count: Int, val friend: String? = null, val replay: Boolean = false)

/** The last streak number this device saw, kept between runs so a rise is noticed also on the first answer of a run. */
interface StreakMemory {
    fun last(): Int?
    fun remember(count: Int)

    /** Kept only while the app runs; for tests. */
    class InMemory : StreakMemory {
        private var value: Int? = null
        override fun last() = value
        override fun remember(count: Int) { value = count }
    }
}

class StreakReporter(
    private val api: StreakApi,
    private val isOnline: () -> Boolean,
    /** The signed-in account, null when nobody is signed in. */
    private val account: () -> Any?,
    private val isLocked: () -> Boolean,
    private val memory: StreakMemory = StreakMemory.InMemory(),
    /** Today in the device's time zone (the server counts the day in the user's zone, sent by the device). */
    private val today: () -> java.time.LocalDate = { java.time.LocalDate.now() },
) {
    private val lock = Mutex()
    @Volatile private var foreground = false
    @Volatile private var told = false
    /** The local day the last opening was told; a new day while the app stays open is told again. */
    @Volatile private var toldDay: java.time.LocalDate? = null

    /**
     * The personal streak as last answered by the server. Until the first answer of this run it is the last
     * number this device knew, so the streak shows without a connection; null when there is none.
     */
    val current = kotlinx.coroutines.flow.MutableStateFlow(memory.last()?.takeIf { it > 0 })

    /** Each rise of a streak, for the big celebration; a rise nobody is showing is dropped, never queued for later. */
    val rises = kotlinx.coroutines.flow.MutableSharedFlow<StreakRise>(extraBufferCapacity = 4)

    /** A chat's streak with [friend] went up (the chat screen tells it when the server answers a higher number). */
    fun chatRose(friend: String, count: Int) {
        rises.tryEmit(StreakRise(count, friend))
    }

    /** The server answered [count] for the personal streak: shown, remembered, and celebrated if it went up. */
    private fun answered(count: Int) {
        val before = memory.last() ?: 0
        current.value = count
        memory.remember(count)
        if (count > before) rises.tryEmit(StreakRise(count))
    }

    /** The user asked to see the celebration of the personal streak again. */
    fun celebrate() {
        current.value?.takeIf { it > 0 }?.let { rises.tryEmit(StreakRise(it, replay = true)) }
    }

    /** Signing out forgets the number, so the next account starts from its own. */
    fun forget() = memory.remember(0).also { current.value = null }

    /** The app came to the foreground. */
    suspend fun foreground() {
        foreground = true
        told = false
        tell()
    }

    /** The app went to the background: until the next visit, nothing is told. */
    fun background() {
        foreground = false
    }

    /** The user unlocked the app with the PIN or the fingerprint. */
    suspend fun unlocked() = tell()

    /** The connection came back. */
    suspend fun connected() = tell()

    /**
     * Checked often while the app is open: the first moment of a new local day counts as that day's opening,
     * even when the app was never closed (DEC-158).
     */
    suspend fun tick() {
        if (foreground && toldDay != null && toldDay != today()) { told = false; tell() }
    }

    /** The user just signed in: the opening counts now, not only at the next visit (DEC-158). */
    suspend fun signedIn() = tell()

    /** Asks the number again, without counting an opening (the home's refresh). */
    suspend fun refresh() {
        if (account() == null || !isOnline()) return
        val answer = guardedSuspend("streak read", null) { api.mine() }
        if (answer is SocialAnswer.Done) answered(answer.value.current)
    }

    private suspend fun tell() = lock.withLock {
        if (!foreground || told || account() == null || isLocked() || !isOnline()) return@withLock
        val answer = guardedSuspend("streak opening", null) { api.opened() }
        told = answer is SocialAnswer.Done
        if (answer is SocialAnswer.Done) { toldDay = today(); answered(answer.value.current) }
    }
}
