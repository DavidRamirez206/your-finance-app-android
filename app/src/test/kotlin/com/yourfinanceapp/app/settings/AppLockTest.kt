package com.yourfinanceapp.app.settings

import com.yourfinanceapp.app.settings.domain.DeviceLock
import com.yourfinanceapp.app.settings.domain.SecretStore
import com.yourfinanceapp.app.settings.domain.SecretUnreadable
import com.yourfinanceapp.rules.RuleResult
import java.time.Instant
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The app lock of the device (FR-SET-006, BR-SET-005, ADR-0011). */
class AppLockTest {
    private class MemoryStore : SecretStore {
        val values = mutableMapOf<String, ByteArray>()
        override fun get(key: String) = values[key]
        override fun put(key: String, value: ByteArray) { values[key] = value }
        override fun remove(key: String) { values.remove(key) }
    }

    private var now = Instant.parse("2026-03-10T15:00:00Z")
    private val store = MemoryStore()
    private fun lock(fingerprintHardware: Boolean = true) = DeviceLock(store, { fingerprintHardware }, { now })

    @Test
    fun `AC-SET-006-01 PIN length`() {
        val lock = lock()
        assertIs<RuleResult.Rejected>(lock.turnOn("123", "123", fingerprint = false))
        assertFalse(lock.enabled)
        assertIs<RuleResult.Ok<*>>(lock.turnOn("1234", "1234", fingerprint = false))
        assertIs<RuleResult.Ok<*>>(lock.turnOn("123456", "123456", fingerprint = false))
        assertIs<RuleResult.Rejected>(lock.turnOn("1234", "4321", fingerprint = false))
    }

    @Test
    fun `NFR-SEC the PIN is never stored in clear`() {
        lock().turnOn("482915", "482915", fingerprint = false)
        assertTrue(store.values.values.none { it.decodeToString().contains("482915") })
        // A new start of the app is locked and only the right PIN opens it.
        val restarted = lock()
        assertTrue(restarted.locked)
        assertFalse(restarted.unlock("482916"))
        assertTrue(restarted.unlock("482915"))
        assertFalse(restarted.locked)
    }

    @Test
    fun `AC-SET-006-02 background timeout`() {
        val lock = lock()
        lock.turnOn("1234", "1234", fingerprint = false)
        lock.onBackground()
        now = now.plusSeconds(30)
        lock.onForeground()
        assertFalse(lock.locked)
        lock.onBackground()
        now = now.plusSeconds(61)
        lock.onForeground()
        assertTrue(lock.locked)
    }

    @Test
    fun `AC-SET-006-05 the chosen time is kept on the device and decides when it asks again`() {
        val lock = lock()
        lock.turnOn("1234", "1234", fingerprint = false)
        assertEquals(com.yourfinanceapp.rules.settings.LockAfter.ONE_MINUTE, lock.lockAfter)
        lock.lockAfter = com.yourfinanceapp.rules.settings.LockAfter.IMMEDIATELY
        assertTrue(lock.unlock("1234"))
        lock.onBackground()
        now = now.plusSeconds(1)
        lock.onForeground()
        assertTrue(lock.locked)
        lock.lockAfter = com.yourfinanceapp.rules.settings.LockAfter.FIVE_MINUTES
        assertTrue(lock.unlock("1234"))
        lock.onBackground()
        now = now.plusSeconds(299)
        lock.onForeground()
        assertFalse(lock.locked)
        // Turning the lock off forgets the choice.
        lock.turnOff()
        assertEquals(com.yourfinanceapp.rules.settings.LockAfter.ONE_MINUTE, lock.lockAfter)
    }

    @Test
    fun `AC-SET-006-03 no fingerprint hardware`() {
        val lock = lock(fingerprintHardware = false)
        assertFalse(lock.offersFingerprint)
        lock.turnOn("1234", "1234", fingerprint = true)
        assertFalse(lock.fingerprintAllowed)
        val withHardware = DeviceLock(MemoryStore(), { true }, { now })
        withHardware.turnOn("1234", "1234", fingerprint = true)
        assertTrue(withHardware.fingerprintAllowed)
    }

    @Test
    fun `BR-SET-005 a forgotten PIN is solved by signing in again`() {
        val lock = lock()
        lock.turnOn("1234", "1234", fingerprint = true)
        // Signing in again with email and password turns the lock off.
        lock.turnOff()
        assertFalse(lock.enabled)
        assertFalse(lock().locked)
        assertEquals(0, store.values.size)
    }

    @Test
    fun `AC-SET-006-04 a PIN the device can no longer read keeps the lock until the user signs in again`() {
        val lock = lock()
        lock.turnOn("482915", "482915", fingerprint = true)
        val unreadable = object : SecretStore {
            override fun get(key: String): ByteArray? = if (key in store.values) throw SecretUnreadable() else null
            override fun put(key: String, value: ByteArray) = store.put(key, value)
            override fun remove(key: String) = store.remove(key)
        }
        // The app starts again on a device that lost the key.
        val restarted = DeviceLock(unreadable, { true }, { now })
        assertTrue(restarted.enabled)
        assertTrue(restarted.locked)
        assertTrue(restarted.needsSignIn)
        assertFalse(restarted.unlock("482915"))
        assertFalse(restarted.fingerprintAllowed)
        restarted.unlockedWithFingerprint()
        assertTrue(restarted.locked)
        // Signing in again turns the lock off and says it was lost, so the user is told to set it again.
        assertTrue(restarted.signedInAgain())
        assertFalse(restarted.enabled)
        assertFalse(restarted.locked)
        assertFalse(restarted.needsSignIn)
        // A forgotten PIN that was still readable is not a lost lock.
        val again = lock()
        again.turnOn("1234", "1234", fingerprint = false)
        assertFalse(again.needsSignIn)
        assertFalse(again.signedInAgain())
    }

    @Test
    fun `DEC-158 unlocking tells the streak, a fingerprint that is not allowed does not`() {
        val lock = lock()
        var told = 0
        lock.onUnlocked = { told++ }
        lock.unlockedWithFingerprint()
        assertEquals(0, told)
        lock.turnOn("1234", "1234", fingerprint = true)
        lock.unlock("0000")
        assertEquals(0, told)
        lock.unlock("1234")
        lock.unlockedWithFingerprint()
        assertEquals(2, told)
    }
}
