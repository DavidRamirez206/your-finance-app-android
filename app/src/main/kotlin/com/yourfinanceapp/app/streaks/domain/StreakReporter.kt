package com.yourfinanceapp.app.streaks.domain

import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.streaks.data.StreakApi
import com.yourfinanceapp.rules.streak.Streaks
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * What this phone knows of the personal streak: the last answer of the server with the [day] it counted, the last day
 * [celebrated] here, and the date of the phone when it was [told]. Both dates differ while the profile is in another time zone.
 */
data class StreakNote(val count: Int, val best: Int, val day: LocalDate? = null, val celebrated: LocalDate? = null, val told: LocalDate? = day)

/** Kept between runs, so the streak shows without a connection and each day is celebrated once. */
interface StreakMemory {
    fun read(): StreakNote?
    fun write(note: StreakNote?)

    /** Kept only while the app runs; for tests. */
    class InMemory(private var note: StreakNote? = null) : StreakMemory {
        override fun read() = note
        override fun write(note: StreakNote?) { this.note = note }
    }
}

/** The streak as it stands today, the longest ever, and whether today [counted] already. */
data class StreakStanding(val count: Int, val best: Int, val counted: Boolean)

/** A day that counted, to celebrate; [special] on the days of BR-STK-004. */
data class StreakRise(val count: Int, val day: LocalDate, val special: Boolean = Streaks.isSpecial(count))

/**
 * DEC-158: tells the server of a real opening of the app, when the user is signed in and, with the PIN or fingerprint lock
 * on, after unlocking. An opening without a connection is told when the connection comes while the app is still in the
 * foreground. Nothing in the background calls it: the safety sync, change notices and scheduled work never count.
 *
 * DEC-317: once the day counted there is nothing more to tell until the next one. An answer that did not come is asked for
 * again a few times, further and further apart, and only while the app is open. Each day is celebrated once on this phone,
 * and the celebration waits until the home can show it.
 */
class StreakReporter(
    private val api: StreakApi,
    private val isOnline: () -> Boolean,
    /** The signed-in account, null when nobody is signed in. */
    private val account: () -> Any?,
    private val isLocked: () -> Boolean,
    private val memory: StreakMemory,
    /** Now by the server's clock, in the time zone of the phone. */
    private val now: suspend () -> ZonedDateTime,
    /** One thing at a time: what follows a signal, the waits to tell again and the one for the next day. */
    private val scope: CoroutineScope,
) {
    private val calling = Mutex()
    @Volatile private var foreground = false
    private var again: Job? = null
    private var nextDay: Job? = null

    private val shown = MutableStateFlow<StreakStanding?>(null)
    private val waiting = MutableStateFlow<StreakRise?>(null)

    /** The personal streak today; null until the server answers for the first time. Without a connection, what this phone knows. */
    val standing: StateFlow<StreakStanding?> = shown.asStateFlow()

    /** The day that counted, until it was celebrated on this phone. */
    val celebration: StateFlow<StreakRise?> = waiting.asStateFlow()

    /** The app came to the foreground. */
    fun foreground() {
        foreground = true
        step { show(); waitForNextDay() }
        tell()
    }

    /** The app went to the background: until the next visit nothing is told. */
    fun background() {
        foreground = false
        step { again?.cancel(); nextDay?.cancel() }
    }

    /** The user unlocked the app with the PIN or the fingerprint. */
    fun unlocked() = tell()

    /** The connection came back: the system says so before it answers the same when asked. */
    fun connected() = tell(online = true)

    /** The user just signed in: the opening counts now, not only at the next visit (DEC-158). */
    fun signedIn() = tell()

    /** The celebration of [day] was seen: it is not shown again on this phone. */
    fun celebrated(day: LocalDate) = synchronized(memory) {
        memory.read()?.takeIf { it.day == day }?.let { memory.write(it.copy(celebrated = day)) }
        waiting.value = waiting.value?.takeIf { it.day != day }
    }

    /** Signing out forgets it, so the next account starts from its own. */
    fun forget() = synchronized(memory) {
        memory.write(null)
        shown.value = null
        waiting.value = null
    }

    /** Asks now and, while nobody answers, after each of [WAITS_MS]; a new signal asks at once and starts them over. */
    private fun tell(failed: Int = 0, online: Boolean = false): Unit = step {
        again?.cancel()
        if (told(online)) return@step
        val wait = WAITS_MS.getOrNull(failed) ?: return@step
        again?.cancel()
        again = scope.launch { delay(wait); tell(failed + 1) }
    }

    /** Whether nothing is left to tell for now: it cannot be told, today counted already, or the server just answered. */
    private suspend fun told(online: Boolean): Boolean = calling.withLock {
        val who = account()
        if (!foreground || who == null || isLocked() || !(online || isOnline()) || settled()) return true
        val answer = guardedSuspend("streak opening", null) { api.opened() } as? SocialAnswer.Done ?: return false
        // The answer of a session that ended meanwhile is of another account.
        if (account() != who) return true
        val today = today()
        synchronized(memory) { memory.write(StreakNote(answer.value.current, answer.value.best, answer.value.day ?: today, memory.read()?.celebrated, today)) }
        show()
        true
    }

    /** Today counted, and the server and this phone agree on which day it is: until the next one there is nothing to tell. */
    private suspend fun settled(): Boolean {
        val today = today()
        return memory.read()?.let { it.told == today && it.day == today } == true
    }

    /** One wait for the moment the day changes, so a day that starts with the app open counts as soon as it does. */
    private fun waitForNextDay() {
        nextDay?.cancel()
        nextDay = scope.launch {
            while (true) {
                val now = now()
                delay(Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay(now.zone)).toMillis() + MARGIN_MS)
                show()
                tell()
            }
        }
    }

    /** BR-STK-001: a streak whose last day is before yesterday is lost, also when the server cannot be asked. */
    private suspend fun show() {
        val today = today()
        synchronized(memory) {
            val note = memory.read()
            val lost = note?.told != null && note.told < today.minusDays(1)
            shown.value = note?.let { StreakStanding(if (lost) 0 else it.count, it.best, counted = it.told == today) }
            waiting.value = note?.takeIf { it.told == today && it.day != null && it.celebrated != it.day }?.let { StreakRise(it.count, it.day!!) }
        }
    }

    private suspend fun today(): LocalDate = now().toLocalDate()

    private fun step(what: suspend () -> Unit) {
        scope.launch { guardedSuspend("streak", Unit) { what() } }
    }

    private companion object {
        /** Between an unanswered call and the next one; after the last it waits for a signal: the connection, unlocking or the next visit. */
        val WAITS_MS = listOf(5_000L, 15_000L, 45_000L, 120_000L)

        /** The day has changed for sure, whatever the clocks round. */
        const val MARGIN_MS = 1_000L
    }
}
