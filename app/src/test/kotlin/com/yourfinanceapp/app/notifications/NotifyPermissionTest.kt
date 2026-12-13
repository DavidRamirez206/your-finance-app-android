package com.yourfinanceapp.app.notifications

import android.Manifest
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.notifications.push.NotifyPermission
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class NotifyPermissionTest {
    @Test
    @Config(sdk = [33])
    fun `FR-NOT-004 on Android 13 the app asks to notify until the user allows it`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        assertTrue(NotifyPermission.needed(app))
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertFalse(NotifyPermission.needed(app))
    }

    @Test
    @Config(sdk = [32])
    fun `FR-NOT-004 before Android 13 nothing is asked`() {
        assertFalse(NotifyPermission.needed(ApplicationProvider.getApplicationContext<Application>()))
    }
}
