package com.yourfinanceapp.app.streaks

import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.streaks.data.HttpStreakApi
import com.yourfinanceapp.app.streaks.data.StreakApi
import com.yourfinanceapp.app.streaks.data.StreakNumbers
import com.yourfinanceapp.app.streaks.domain.StreakReporter
import com.yourfinanceapp.app.streaks.domain.StreakUseCases
import com.yourfinanceapp.app.support.DatabaseTest
import java.io.File
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What counts for the personal streak on the device, and reading streaks (FR-STK-001, FR-STK-002, DEC-158). */
class StreaksTest : DatabaseTest() {
    private class FakeStreaks : StreakApi {
        var opened = 0
        var answer: SocialAnswer<StreakNumbers> = SocialAnswer.Done(StreakNumbers(3, 5))
        override suspend fun opened(): SocialAnswer<StreakNumbers> = answer.also { opened++ }
        override suspend fun mine() = answer
        override suspend fun chat(conversationId: String) = answer
    }

    private val api = FakeStreaks()
    private var online = true
    private var signedIn = true
    private var locked = false
    private val reporter = StreakReporter(api, { online }, { if (signedIn) "ana" else null }, { locked })

    @Test
    fun `AC-STK-001-06 only a visit to the foreground, signed in, counts`() = runBlocking {
        // Unlocking or the connection coming back in the background count for nothing.
        reporter.unlocked()
        reporter.connected()
        assertEquals(0, api.opened)
        reporter.foreground()
        assertEquals(1, api.opened)
        // Once per visit.
        reporter.connected()
        reporter.unlocked()
        assertEquals(1, api.opened)
        reporter.background()
        reporter.foreground()
        assertEquals(2, api.opened)
        reporter.background()
        signedIn = false
        reporter.foreground()
        assertEquals(2, api.opened)
    }

    @Test
    fun `AC-STK-001-06 signing in while open counts the day and the number reaches the home at once`() = runBlocking {
        signedIn = false
        reporter.foreground()
        assertEquals(0, api.opened)
        assertEquals(null, reporter.current.value)
        signedIn = true
        reporter.signedIn()
        assertEquals(1, api.opened)
        assertEquals(3, reporter.current.value)
        // Reading again never counts another opening.
        api.answer = SocialAnswer.Done(StreakNumbers(4, 5))
        reporter.refresh()
        assertEquals(1, api.opened)
        assertEquals(4, reporter.current.value)
    }

    @Test
    fun `AC-STK-001-06 with the lock on, an opening counts only after unlocking`() = runBlocking {
        locked = true
        reporter.foreground()
        assertEquals(0, api.opened)
        locked = false
        reporter.unlocked()
        assertEquals(1, api.opened)
    }

    @Test
    fun `AC-STK-001-08 the connection comes while open and counts, but not after leaving`() = runBlocking {
        online = false
        reporter.foreground()
        assertEquals(0, api.opened)
        online = true
        reporter.connected()
        assertEquals(1, api.opened)
        reporter.background()
        online = false
        reporter.foreground()
        reporter.background()
        online = true
        reporter.connected()
        assertEquals(1, api.opened)
        // An answer that did not arrive is tried again with the next connection while still open.
        api.answer = SocialAnswer.NoConnection
        reporter.foreground()
        api.answer = SocialAnswer.Done(StreakNumbers(1, 1))
        reporter.connected()
        assertEquals(3, api.opened)
        // Told once, the visit is over for the streak.
        reporter.connected()
        assertEquals(3, api.opened)
    }

    @Test
    fun `DEC-158 nothing in the background calls the opening`() {
        // Only the reporter calls it, and only the device's foreground, unlock and network signals reach the reporter.
        val sources = File("src/main/kotlin").walk().filter { it.extension == "kt" }.toList()
        assertTrue(sources.isNotEmpty())
        val opening = sources.filter { file -> file.readText().contains(HttpStreakApi.OPENED) || file.readText().contains(".opened()") }.map { it.name }.toSet()
        assertEquals(setOf("StreakApi.kt", "StreakReporter.kt"), opening)
        val reporting = sources.filter { file -> Regex("""reporter(\(\))?\.(foreground|unlocked|connected)\(""").containsMatchIn(file.readText()) }.map { it.name }.toSet()
        assertEquals(setOf("StreakOpenings.kt", "AppModule.kt"), reporting)
        for (background in listOf("UploadWorker.kt", "SyncTriggers.kt", "HorizonWorker.kt", "PushDelivery.kt", "PushHandler.kt", "ChangeDownloader.kt")) {
            val text = sources.single { it.name == background }.readText()
            assertTrue("Streak" !in text, "$background must not touch the streak")
        }
    }

    @Test
    fun `FR-STK-002 reading streaks needs a connection, and the answers are read`() = runBlocking {
        val streaks = StreakUseCases(api) { online }
        assertEquals(SocialAnswer.Done(StreakNumbers(3, 5)), streaks.mine())
        assertEquals(SocialAnswer.Done(StreakNumbers(3, 5)), streaks.chat("c-1"))
        online = false
        assertEquals(SocialAnswer.Offline, streaks.chat("c-1"))
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"current":2,"best":7}"""))
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setBody("not json"))
        val http = HttpStreakApi(ApiClient(OkHttpClient(), ApiEndpoint(server.url("/").toString().trimEnd('/')), { "token" }, clock))
        assertEquals(SocialAnswer.Done(StreakNumbers(2, 7)), http.opened())
        assertEquals("POST /v1/streak/opened", server.takeRequest().let { "${it.method} ${it.path}" })
        assertEquals(SocialAnswer.Refused("BR-STK-002", "unavailable"), http.chat("c-1"))
        assertEquals("/v1/chat/c-1/streak", server.takeRequest().path)
        assertEquals(SocialAnswer.NoConnection, http.mine())
        assertEquals(SocialAnswer.NoConnection, http.mine())
        server.shutdown()
    }

    @Test
    fun `AC-SOC-002-01 another user's profile brings the current and best personal streak`() = runBlocking {
        val server = MockWebServer()
        val profile = """{"id":"u-1","username":"luis","firstName":"Luis","lastName":"Gómez","profileIcon":"avatar_fox","relation":"friend""""
        server.enqueue(MockResponse().setBody("$profile,\"currentStreak\":12,\"bestStreak\":40}"))
        server.enqueue(MockResponse().setBody("$profile}"))
        val http = com.yourfinanceapp.app.social.data.HttpSocialApi(ApiClient(OkHttpClient(), ApiEndpoint(server.url("/").toString().trimEnd('/')), { "token" }, clock))
        val shown = (http.profile("u-1") as SocialAnswer.Done).value
        assertEquals(12 to 40, shown.currentStreak to shown.bestStreak)
        // A server that does not send them yet: no streak.
        val older = (http.profile("u-1") as SocialAnswer.Done).value
        assertEquals(0 to 0, older.currentStreak to older.bestStreak)
        server.shutdown()
    }

    @Test
    fun `DEC-158 the app's wiring tells the streak when the lock opens, and nobody signed in counts nothing`() = runBlocking {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val server = MockWebServer()
        val api = ApiClient(OkHttpClient(), ApiEndpoint(server.url("/").toString().trimEnd('/')), { "token" }, clock)
        val store = object : com.yourfinanceapp.app.settings.domain.SecretStore {
            val values = mutableMapOf<String, ByteArray>()
            override fun get(key: String) = values[key]
            override fun put(key: String, value: ByteArray) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
        }
        val lock = com.yourfinanceapp.app.settings.domain.DeviceLock(store, { false })
        val reporter = com.yourfinanceapp.app.core.di.AppModule.streakReporter(context, api, com.yourfinanceapp.app.auth.FirebaseIdentity(context), lock)
        reporter.foreground()
        lock.onUnlocked()
        Thread.sleep(200)
        assertEquals(0, server.requestCount)
        // Reading goes through the same client.
        assertTrue(com.yourfinanceapp.app.core.di.AppModule.streaks(context, api) is StreakUseCases)
        server.shutdown()
    }

    @Test
    fun `AC-STK-001-04 an opening without a connection, left before it came, does not count`() = runBlocking {
        online = false
        reporter.foreground()
        reporter.background()
        online = true
        reporter.connected()
        assertEquals(0, api.opened)
    }

    @Test
    fun `UI-STK-001 a streak that goes up is celebrated once, also on the first answer of a run, and not when it stays`() = runBlocking {
        val memory = com.yourfinanceapp.app.streaks.domain.StreakMemory.InMemory().apply { remember(2) }
        val reporter = StreakReporter(api, { true }, { "ana" }, { false }, memory)
        val rises = mutableListOf<com.yourfinanceapp.app.streaks.domain.StreakRise>()
        val watch = launch(kotlinx.coroutines.Dispatchers.Unconfined) { reporter.rises.collect { rises += it } }
        reporter.foreground()
        assertEquals(listOf(com.yourfinanceapp.app.streaks.domain.StreakRise(3)), rises)
        // The same number again (another visit the same day) is not a rise.
        reporter.background(); reporter.foreground()
        assertEquals(1, rises.size)
        reporter.chatRose("Luis", 7)
        assertEquals(com.yourfinanceapp.app.streaks.domain.StreakRise(7, "Luis"), rises.last())
        // A touch on the streak plays the celebration again with the current number.
        reporter.celebrate()
        assertEquals(com.yourfinanceapp.app.streaks.domain.StreakRise(3, replay = true), rises.last())
        // Signing out forgets the number: the next account's first answer is its own rise.
        reporter.forget()
        assertEquals(null, reporter.current.value)
        assertEquals(0, memory.last())
        watch.cancel()
    }


    @Test
    fun `AC-STK-001-06 without an answer yet the streak shows the last number this device knew`() {
        val memory = com.yourfinanceapp.app.streaks.domain.StreakMemory.InMemory().apply { remember(5) }
        val reporter = StreakReporter(api, { false }, { "ana" }, { false }, memory)
        assertEquals(5, reporter.current.value)
    }

    @Test
    fun `DEC-158 a new local day counts while the app stays open, once`() = runBlocking {
        var day = java.time.LocalDate.of(2026, 12, 12)
        val open = StreakReporter(api, { true }, { "ana" }, { false }, com.yourfinanceapp.app.streaks.domain.StreakMemory.InMemory()) { day }
        open.foreground()
        val first = api.opened
        open.tick()
        assertEquals(first, api.opened)
        day = day.plusDays(1)
        open.tick()
        assertEquals(first + 1, api.opened)
        open.tick()
        assertEquals(first + 1, api.opened)
    }
}

