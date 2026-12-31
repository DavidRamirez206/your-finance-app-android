package com.yourfinanceapp.app.streaks

import android.app.Application
import android.net.ConnectivityManager
import android.os.Build
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.streaks.data.StreakApi
import com.yourfinanceapp.app.streaks.data.StreakNumbers
import com.yourfinanceapp.app.streaks.data.StreakOpenings
import com.yourfinanceapp.app.streaks.domain.StreakMemory
import com.yourfinanceapp.app.streaks.domain.StreakReporter
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** The device's signals of a real opening reach the streak (DEC-158). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class StreakOpeningsTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    private class Counting : StreakApi {
        @Volatile var opened = 0
        override suspend fun opened(): SocialAnswer<StreakNumbers> = SocialAnswer.Done(StreakNumbers(1, 1)).also { opened++ }
    }

    @Test
    fun `DEC-158 the foreground and the connection coming back reach the reporter, and a connection in the background does not`() {
        val api = Counting()
        var online = false
        var now = ZonedDateTime.parse("2026-12-12T10:00:00-05:00[America/Bogota]")
        val reporter = StreakReporter(api, { online }, { "ana" }, { false }, StreakMemory.InMemory(), { now }, CoroutineScope(Dispatchers.Unconfined))
        val asked = mutableListOf<String>()
        StreakOpenings.watch(app) { asked += "reporter"; reporter }
        val lifecycle = ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry
        val manager = app.getSystemService(ConnectivityManager::class.java)
        fun connection() = shadowOf(manager).networkCallbacks.forEach { it.onAvailable(manager.activeNetwork ?: return@forEach) }
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        // A process started only to work in the background does not even build it.
        connection()
        assertEquals(0, asked.size)
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_START)
        assertEquals(0, api.opened)
        connection()
        assertEquals(1, api.opened)
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        online = true; now = now.plusDays(1)
        connection()
        assertEquals(1, api.opened)
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_START)
        assertEquals(2, api.opened)
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
    }
}
