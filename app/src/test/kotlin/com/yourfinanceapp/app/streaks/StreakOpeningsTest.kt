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
import com.yourfinanceapp.app.streaks.domain.StreakReporter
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
        override suspend fun mine(): SocialAnswer<StreakNumbers> = SocialAnswer.NoConnection
        override suspend fun chat(conversationId: String): SocialAnswer<StreakNumbers> = SocialAnswer.NoConnection
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(20)
    }

    @Test
    fun `DEC-158 the foreground and the connection coming back reach the reporter`() {
        val api = Counting()
        var online = false
        val reporter = StreakReporter(api, { online }, { "ana" }, { false })
        StreakOpenings.watch(app) { reporter }
        val lifecycle = ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_START)
        Thread.sleep(200)
        assertEquals(0, api.opened)
        online = true
        val manager = app.getSystemService(ConnectivityManager::class.java)
        shadowOf(manager).networkCallbacks.forEach { it.onAvailable(manager.activeNetwork ?: return@forEach) }
        waitFor { api.opened == 1 }
        assertEquals(1, api.opened)
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        Thread.sleep(200)
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_START)
        waitFor { api.opened == 2 }
        assertEquals(2, api.opened)
    }
}
