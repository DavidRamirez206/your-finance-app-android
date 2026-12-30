package com.yourfinanceapp.app.ui.settings

import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.settings.domain.AppLanguage
import com.yourfinanceapp.app.settings.domain.DeviceLock
import com.yourfinanceapp.app.settings.domain.SecretStore
import com.yourfinanceapp.app.settings.domain.SettingsUseCases
import com.yourfinanceapp.app.support.RouteTest
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Test

/** The settings as the user changes them: what is kept on the device, what is sent and what is told. */
class SettingsRouteTest : RouteTest() {
    private class Memory : SecretStore {
        private val values = mutableMapOf<String, ByteArray>()
        override fun get(key: String) = values[key]
        override fun put(key: String, value: ByteArray) { values[key] = value }
        override fun remove(key: String) { values.remove(key) }
    }

    private val lock = DeviceLock(Memory(), { false })
    private val model by lazy { OtherSettingsViewModel(SettingsUseCases(db, Outbox(db.outbox()), clock, AppLanguage(), names), lock) }

    private fun preferences() = runBlocking { db.preferences().get()!! }
    private fun sent() = outbox().map { Json.parseToJsonElement(it.payload).jsonObject.toString() }

    @Test
    fun `FR-SET-005 the month start day is saved after confirming, and declining keeps the one it had`() {
        me()
        show { AdvancedSettingsRoute(model) }
        tap("set-day-1")
        assertTrue(!exists("confirm-yes"))
        tap("set-day-25")
        tap("confirm-no")
        assertTrue(outbox().isEmpty())
        tap("set-day-25")
        confirm(R.string.msg_done_set_saved)
        assertEquals(25, preferences().monthStartDay)
        assertEquals(listOf("""{"monthStartDay":25}"""), sent())
    }

    @Test
    fun `FR-SET-004 the number format is saved at once, and touching the chosen one saves nothing`() {
        me()
        show { AdvancedSettingsRoute(model) }
        tap("set-format-comma_dot")
        assertTrue(outbox().isEmpty())
        tap("set-format-dot_comma")
        told(R.string.msg_done_set_saved, error = false)
        assertEquals("dot_comma", preferences().numberFormat)
        assertEquals(listOf("""{"numberFormat":"dot_comma"}"""), sent())
    }

    @Test
    fun `AC-XCT-002-07 the sounds are turned off at once, and on again`() {
        me()
        show { AppearanceSettingsRoute(model) }
        tap("appearance-sounds")
        told(R.string.msg_done_set_saved, error = false)
        waitFor("the sounds off") { !preferences().soundsEnabled }
        assertTrue(!exists("confirm-yes"))
        tap("appearance-sounds")
        waitFor("the sounds on") { preferences().soundsEnabled }
        assertEquals(listOf("""{"soundsEnabled":false}""", """{"soundsEnabled":true}"""), sent())
    }

    @Test
    fun `BR-SET-001 the question of the month start day is still there when Android restores the app`() {
        me()
        val restore = showRestorable { AdvancedSettingsRoute(model) }
        tap("set-day-25")
        node("confirm-yes")
        restore()
        confirm(R.string.msg_done_set_saved)
        assertEquals(25, preferences().monthStartDay)
    }

    @Test
    fun `NFR-SEC-005 the PIN being typed is not kept by Android, and the sheet comes back empty`() {
        me()
        val restore = showRestorable { SecuritySettingsRoute(model) }
        tap("set-lock")
        type("pin", "1234")
        type("pin-again", "1234")
        restore()
        tap("pin-save")
        // Nothing was typed after coming back.
        waitFor("the refusal") { notices.singleOrNull()?.second == true }
        assertTrue(!exists("confirm-yes") && !lock.enabled)
    }

    @Test
    fun `FR-SET-006 the lock is turned on, its time chosen, and turned off, each one told`() {
        me()
        show { SecuritySettingsRoute(model) }
        tap("set-lock")
        type("pin", "1234")
        type("pin-again", "4321")
        tap("pin-save")
        waitFor("the refusal") { notices.singleOrNull()?.second == true }
        type("pin-again", "1234")
        tap("pin-save")
        confirm(R.string.msg_done_set_lock_on)
        closed("pin-sheet")
        assertTrue(lock.enabled)
        tap("lock-after-one_minute")
        assertTrue(!exists("confirm-yes"))
        tap("lock-after-five_minutes")
        confirm(R.string.msg_done_set_saved)
        tap("set-lock")
        confirm(R.string.msg_done_set_lock_off)
        assertTrue(!lock.enabled)
    }
}
