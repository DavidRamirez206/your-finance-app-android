package com.yourfinanceapp.app.device

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.auth.PendingRegistration
import com.yourfinanceapp.app.auth.SharedPreferencesAuthStore
import com.yourfinanceapp.app.notifications.push.PreferencesDeviceMemo
import com.yourfinanceapp.app.notifications.push.ResourceUnsyncedTexts
import java.time.Instant
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the device keeps in its private preferences, and the texts of the unsynced notification. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class DeviceStoresTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun `FR-AUT-002 a registration waiting for its email survives a restart, and a damaged one is forgotten`() {
        val prefs = app.getSharedPreferences("auth-test", Context.MODE_PRIVATE)
        val store = SharedPreferencesAuthStore(prefs)
        assertNull(store.pending())
        val pending = PendingRegistration("ana@x.co", "Ana", "Pérez", "CO", "COP")
        store.savePending(pending)
        assertEquals(pending, SharedPreferencesAuthStore(prefs).pending())
        store.savePending(null)
        assertNull(store.pending())
        prefs.edit().putString("pending_registration", "{broken").commit()
        prefs.all.keys.filter { it.contains("pending", ignoreCase = true) }.forEach { prefs.edit().putString(it, "{broken").commit() }
        assertNull(store.pending())
        // BR-AUT-005: the resends of the verification email.
        assertEquals(emptyList(), store.resends())
        val times = listOf(Instant.parse("2026-03-10T15:00:00Z"), Instant.parse("2026-03-10T15:01:00Z"))
        store.saveResends(times)
        assertEquals(times, store.resends())
        prefs.all.keys.filter { it.contains("resend", ignoreCase = true) }.forEach { prefs.edit().putString(it, "not json").commit() }
        assertEquals(emptyList(), store.resends())
    }

    @Test
    fun `ADR-0012 the installation id is made once and the last registration is remembered`() {
        val memo = PreferencesDeviceMemo(app)
        val id = memo.installationId()
        assertEquals(id, PreferencesDeviceMemo(app).installationId())
        assertNull(memo.lastRegistration())
        memo.rememberRegistration("token|zone")
        assertEquals("token|zone", PreferencesDeviceMemo(app).lastRegistration())
    }

    @Test
    fun `FR-XCT-007 the unsynced notification speaks plainly, also of a refusal`() {
        val texts = ResourceUnsyncedTexts(app)
        assertTrue(texts.title().isNotBlank())
        assertTrue(texts.body().isNotBlank())
        assertTrue(texts.refused("BR-ACC-004", null).isNotBlank())
    }
}
