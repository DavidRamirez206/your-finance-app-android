package com.yourfinanceapp.app.streaks

import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.streaks.data.HttpStreakApi
import com.yourfinanceapp.app.streaks.data.StreakNumbers
import com.yourfinanceapp.app.support.DatabaseTest
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The call of the personal streak, who makes it, and the streaks of other users (FR-STK-001, DEC-158, FR-SOC-002). */
class StreaksTest : DatabaseTest() {
    @Test
    fun `DEC-158 nothing in the background calls the opening`() {
        // Only the reporter calls it, and only the device's foreground, unlock and network signals reach the reporter.
        val sources = File("src/main/kotlin").walk().filter { it.extension == "kt" }.toList()
        assertTrue(sources.isNotEmpty())
        val opening = sources.filter { file -> file.readText().contains(HttpStreakApi.OPENED) || file.readText().contains(".opened()") }.map { it.name }.toSet()
        assertEquals(setOf("StreakApi.kt", "StreakReporter.kt"), opening)
        val reporting = sources.filter { file -> Regex("""reporter(\(\))?(\.|::)(foreground|unlocked|connected)\b""").containsMatchIn(file.readText()) }.map { it.name }.toSet()
        assertEquals(setOf("StreakOpenings.kt", "AppModule.kt"), reporting)
        for (background in listOf("UploadWorker.kt", "SyncTriggers.kt", "HorizonWorker.kt", "PushDelivery.kt", "PushHandler.kt", "ChangeDownloader.kt")) {
            val text = sources.single { it.name == background }.readText()
            assertTrue("Streak" !in text, "$background must not touch the streak")
        }
    }

    @Test
    fun `FR-STK-001 the answer to an opening is read, with the day that counted, and what cannot be read is no answer`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"current":2,"best":7,"day":"2026-12-12"}"""))
        server.enqueue(MockResponse().setBody("""{"current":2,"best":7}"""))
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setBody("not json"))
        server.enqueue(MockResponse().setBody("""{"current":2,"best":7,"day":"soon"}"""))
        val http = HttpStreakApi(ApiClient(OkHttpClient(), ApiEndpoint(server.url("/").toString().trimEnd('/')), { "token" }, clock))
        assertEquals(SocialAnswer.Done(StreakNumbers(2, 7, LocalDate.of(2026, 12, 12))), http.opened())
        assertEquals("POST /v1/streak/opened", server.takeRequest().let { "${it.method} ${it.path}" })
        assertEquals(SocialAnswer.Done(StreakNumbers(2, 7)), http.opened())
        repeat(3) { assertEquals(SocialAnswer.NoConnection, http.opened()) }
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
        val reporter = com.yourfinanceapp.app.core.di.AppModule.streakReporter(context, api, com.yourfinanceapp.app.auth.FirebaseIdentity(context), lock, clock)
        reporter.foreground()
        lock.onUnlocked()
        Thread.sleep(200)
        assertEquals(0, server.requestCount)
        assertEquals(null, reporter.standing.value)
        server.shutdown()
    }
}
