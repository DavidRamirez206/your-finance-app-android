package com.yourfinanceapp.app.streaks

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.streaks.data.SharedStreakMemory
import com.yourfinanceapp.app.streaks.data.StreakApi
import com.yourfinanceapp.app.streaks.data.StreakNumbers
import com.yourfinanceapp.app.streaks.domain.StreakMemory
import com.yourfinanceapp.app.streaks.domain.StreakNote
import com.yourfinanceapp.app.streaks.domain.StreakReporter
import com.yourfinanceapp.app.streaks.domain.StreakRise
import com.yourfinanceapp.app.streaks.domain.StreakStanding
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals

/** What counts for the personal streak on the device, when it is told and what is left to celebrate (FR-STK-001, FR-STK-003, DEC-158, DEC-317). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class StreakReporterTest {
    private val today = LocalDate.of(2026, 12, 12)

    /** The server: counts the calls and, unless it does not [answer], one more day for each new one. */
    private inner class Server(var current: Int = 4, var best: Int = 5) : StreakApi {
        val calls = mutableListOf<Long>()
        var answers = true
        var day = today
        private var counted: LocalDate? = null
        lateinit var time: () -> Long
        var held: CompletableDeferred<Unit>? = null

        override suspend fun opened(): SocialAnswer<StreakNumbers> {
            calls += time()
            held?.await()
            if (!answers) return SocialAnswer.NoConnection
            if (counted != day) { counted = day; current++; best = maxOf(best, current) }
            return SocialAnswer.Done(StreakNumbers(current, best, day))
        }
    }

    private val server = Server()
    private var online = true
    private var account: String? = "ana"
    private var locked = false
    private val memory = StreakMemory.InMemory()
    private var opened = ZonedDateTime.parse("2026-12-12T10:00:00-05:00[America/Bogota]")

    private fun TestScope.reporter(memory: StreakMemory = this@StreakReporterTest.memory): StreakReporter {
        server.time = { currentTime }
        return StreakReporter(server, { online }, { account }, { locked }, memory, { opened.plus(Duration.ofMillis(currentTime)) }, backgroundScope)
    }

    @Test
    fun `AC-STK-001-06 only a visit to the foreground, signed in, counts, and once a day`() = runTest {
        val reporter = reporter()
        // Unlocking or the connection coming back in the background count for nothing.
        reporter.unlocked(); reporter.connected(); runCurrent()
        assertEquals(0, server.calls.size)
        account = null
        reporter.foreground(); runCurrent()
        assertEquals(0, server.calls.size)
        reporter.background()
        account = "ana"
        reporter.foreground(); runCurrent()
        assertEquals(1, server.calls.size)
        // Today counted: nothing else is told, whatever happens today.
        reporter.connected(); reporter.unlocked(); reporter.background(); reporter.foreground(); runCurrent()
        assertEquals(1, server.calls.size)
        assertEquals(StreakStanding(5, 5, counted = true), reporter.standing.value)
    }

    @Test
    fun `AC-STK-001-06 signing in while open counts the day, and with the lock on only unlocking does`() = runTest {
        val reporter = reporter()
        account = null
        reporter.foreground(); runCurrent()
        assertEquals(null, reporter.standing.value)
        account = "ana"; locked = true
        reporter.signedIn(); runCurrent()
        assertEquals(0, server.calls.size)
        locked = false
        reporter.unlocked(); runCurrent()
        assertEquals(1, server.calls.size)
        assertEquals(5, reporter.standing.value?.count)
    }

    @Test
    fun `AC-STK-001-08 AC-STK-001-04 the connection comes while open and counts, but not after leaving`() = runTest {
        val reporter = reporter()
        online = false
        reporter.foreground(); runCurrent()
        reporter.background()
        online = true
        reporter.connected(); runCurrent()
        assertEquals(0, server.calls.size)
        online = false
        reporter.foreground(); runCurrent()
        // The signal is enough: asked at that moment, the system may still say there is none.
        reporter.connected(); runCurrent()
        assertEquals(1, server.calls.size)
    }

    @Test
    fun `AC-STK-003-05 without an answer it is told again a few times, further apart, and then with the next signal`() = runTest {
        val reporter = reporter()
        server.answers = false
        reporter.foreground()
        advanceTimeBy(3_600_000)
        assertEquals(listOf(0L, 5_000L, 20_000L, 65_000L, 185_000L), server.calls)
        // The connection comes back: it asks at once, and starts over.
        reporter.connected()
        advanceTimeBy(4_000)
        server.answers = true
        advanceTimeBy(3_600_000)
        assertEquals(listOf(3_600_000L, 3_605_000L), server.calls.drop(5))
        assertEquals(5, reporter.standing.value?.count)
    }

    @Test
    fun `AC-STK-003-05 two signals at once make one call, and leaving the app ends the waits`() = runTest {
        val reporter = reporter()
        reporter.foreground(); reporter.connected(); reporter.signedIn(); runCurrent()
        assertEquals(1, server.calls.size)
        val away = StreakReporter(server, { true }, { "luis" }, { false }, StreakMemory.InMemory(), { opened }, backgroundScope)
        server.answers = false
        away.foreground(); runCurrent()
        away.background()
        advanceTimeBy(3_600_000)
        assertEquals(2, server.calls.size)
    }

    @Test
    fun `AC-STK-003-06 the day that starts with the app open counts, and nothing is asked before`() = runTest {
        opened = ZonedDateTime.parse("2026-12-12T20:00:00-05:00[America/Bogota]")
        val reporter = reporter()
        reporter.foreground(); runCurrent()
        reporter.celebrated(today)
        val midnight = Duration.ofHours(4).toMillis()
        advanceTimeBy(midnight - 1)
        assertEquals(1, server.calls.size)
        server.day = today.plusDays(1)
        advanceTimeBy(2_000)
        assertEquals(listOf(0L, midnight + 1_000), server.calls)
        assertEquals(StreakRise(6, today.plusDays(1), special = false), reporter.celebration.value)
        // And the next one too, without entering again; away from the app nobody waits for it.
        server.day = today.plusDays(2)
        advanceTimeBy(Duration.ofDays(1).toMillis())
        assertEquals(3, server.calls.size)
        reporter.background()
        advanceTimeBy(Duration.ofDays(2).toMillis())
        assertEquals(3, server.calls.size)
    }

    @Test
    fun `AC-STK-003-01 a day is celebrated once on this phone, also when it was not seen before the app closed`() = runTest {
        val first = reporter()
        first.foreground(); runCurrent()
        assertEquals(StreakRise(5, today, special = false), first.celebration.value)
        // The app closed before the home was seen: it is still waiting, without asking the server again.
        val second = reporter()
        online = false
        second.foreground(); runCurrent()
        assertEquals(StreakRise(5, today, special = false), second.celebration.value)
        second.celebrated(today)
        assertEquals(null, second.celebration.value)
        second.background(); second.foreground(); runCurrent()
        assertEquals(null, second.celebration.value)
        val third = reporter()
        third.foreground(); runCurrent()
        assertEquals(null, third.celebration.value)
        assertEquals(1, server.calls.size)
        // Seeing another day changes nothing of this one.
        third.celebrated(today.minusDays(1))
        assertEquals(today, memory.read()?.celebrated)
    }

    @Test
    fun `AC-STK-003-02 the first day after a lost streak is celebrated too`() = runTest {
        memory.write(StreakNote(5, 5, today.minusDays(4), today.minusDays(4)))
        server.current = 0
        val reporter = reporter()
        reporter.foreground(); runCurrent()
        assertEquals(StreakRise(1, today, special = false), reporter.celebration.value)
        assertEquals(StreakStanding(1, 5, counted = true), reporter.standing.value)
    }

    @Test
    fun `AC-STK-003-04 the special days are told apart`() = runTest {
        for ((count, special) in listOf(6 to true, 7 to false, 99 to true, 364 to true)) {
            server.current = count; server.day = server.day.plusDays(1); opened = opened.plusDays(1)
            val reporter = reporter(StreakMemory.InMemory())
            reporter.foreground(); runCurrent()
            assertEquals(StreakRise(count + 1, server.day, special), reporter.celebration.value)
        }
    }

    @Test
    fun `AC-STK-003-07 without a connection a streak that is still alive shows, and a lost one is at zero`() = runTest {
        online = false
        val known = listOf(null to StreakStanding(5, 9, counted = false), today.minusDays(1) to StreakStanding(5, 9, counted = false), today.minusDays(2) to StreakStanding(0, 9, counted = false))
        for ((day, standing) in known) {
            val reporter = reporter(StreakMemory.InMemory(StreakNote(5, 9, day, day)))
            reporter.foreground(); runCurrent()
            assertEquals(standing, reporter.standing.value)
            assertEquals(null, reporter.celebration.value)
        }
    }

    @Test
    fun `AC-STK-003-01 with the profile in another time zone each day of the server is celebrated once, and no visit goes untold`() = runTest {
        // It is already the 13th in the time zone of the profile.
        server.day = today.plusDays(1)
        val reporter = reporter()
        reporter.foreground(); runCurrent()
        assertEquals(StreakRise(5, today.plusDays(1), special = false), reporter.celebration.value)
        assertEquals(StreakStanding(5, 5, counted = true), reporter.standing.value)
        reporter.celebrated(today.plusDays(1))
        reporter.background(); reporter.foreground(); runCurrent()
        assertEquals(2 to null, server.calls.size to reporter.celebration.value)
        // Later, still the 12th here, its 14th begins: the next visit counts it.
        server.day = today.plusDays(2)
        reporter.background(); reporter.foreground(); runCurrent()
        assertEquals(StreakRise(6, today.plusDays(2), special = false), reporter.celebration.value)
    }

    @Test
    fun `DEC-159 signing out forgets the streak, and an answer that comes after belongs to nobody`() = runTest {
        val reporter = reporter()
        reporter.foreground(); runCurrent()
        reporter.forget()
        assertEquals(null, reporter.standing.value)
        assertEquals(null, reporter.celebration.value)
        assertEquals(null, memory.read())
        server.held = CompletableDeferred()
        reporter.signedIn(); runCurrent()
        account = "luis"
        reporter.forget()
        server.held?.complete(Unit); runCurrent()
        assertEquals(null, memory.read())
        assertEquals(null, reporter.standing.value)
    }

    @Test
    fun `DEC-317 a server that does not say the day yet, or a call that fails, does not break it`() = runTest {
        val old = object : StreakApi { override suspend fun opened(): SocialAnswer<StreakNumbers> = SocialAnswer.Done(StreakNumbers(3, 3)) }
        val reporter = StreakReporter(old, { true }, { "ana" }, { false }, memory, { opened }, backgroundScope)
        reporter.foreground(); runCurrent()
        assertEquals(StreakRise(3, today, special = true), reporter.celebration.value)
        val broken = object : StreakApi { override suspend fun opened(): SocialAnswer<StreakNumbers> = error("not today") }
        val second = StreakReporter(broken, { true }, { "ana" }, { false }, StreakMemory.InMemory(), { opened }, backgroundScope)
        second.foreground()
        advanceTimeBy(600_000)
        assertEquals(null, second.standing.value)
    }

    @Test
    fun `DEC-317 what the phone knows survives closing the app, also what an earlier version kept`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val kept = SharedStreakMemory(context)
        assertEquals(null, kept.read())
        context.getSharedPreferences("streak", Context.MODE_PRIVATE).edit().putInt("last", 6).commit()
        assertEquals(StreakNote(6, 6), kept.read())
        val note = StreakNote(7, 9, today, today.minusDays(1), today.plusDays(1))
        kept.write(note)
        assertEquals(note, SharedStreakMemory(context).read())
        kept.write(null)
        assertEquals(null, SharedStreakMemory(context).read())
    }
}
