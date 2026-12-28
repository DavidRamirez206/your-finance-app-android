package com.yourfinanceapp.app.settings

import com.yourfinanceapp.app.settings.domain.DeviceLock
import com.yourfinanceapp.app.settings.domain.LockRecovery
import com.yourfinanceapp.app.settings.domain.SecretStore
import com.yourfinanceapp.app.settings.domain.SecretUnreadable
import com.yourfinanceapp.app.settings.domain.SignInAgain
import com.yourfinanceapp.rules.RuleResult
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The app lock of the device (FR-SET-006, BR-SET-005, ADR-0011). */
@RunWith(RobolectricTestRunner::class)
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
        assertIs<RuleResult.Rejected>(lock.turnOn("12345", "12345", fingerprint = false))
        assertIs<RuleResult.Rejected>(lock.turnOn("1234", "4321", fingerprint = false))
    }

    @Test
    fun `NFR-SEC the PIN is never stored in clear`() {
        lock().turnOn("4829", "4829", fingerprint = false)
        assertTrue(store.values.values.none { it.decodeToString().contains("4829") })
        // A new start of the app is locked and only the right PIN opens it.
        val restarted = lock()
        assertTrue(restarted.locked)
        assertFalse(restarted.unlock("4826"))
        assertTrue(restarted.unlock("4829"))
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
    fun `AC-SET-006-06 a forgotten PIN is solved by signing in again, and only by that`() = runBlocking {
        lock().turnOn("1234", "1234", fingerprint = true)
        val restarted = lock()
        var online = false
        var asked = 0
        val recovery = LockRecovery(restarted) { online }
        suspend fun answer(outcome: SignInAgain) = recovery.open { asked++; outcome }
        assertEquals(SignInAgain.OFFLINE, answer(SignInAgain.OK))
        assertEquals(0, asked)
        online = true
        listOf(SignInAgain.WRONG_PASSWORD, SignInAgain.OTHER_ACCOUNT, SignInAgain.CANCELLED).forEach { assertEquals(it, answer(it)) }
        assertEquals(SignInAgain.FAILED, recovery.open { error("no answer") })
        assertTrue(restarted.locked)
        assertEquals(SignInAgain.OK, answer(SignInAgain.OK))
        assertFalse(restarted.locked)
        assertFalse(lock().locked)
        assertEquals(0, store.values.size)
    }

    @Test
    fun `AC-SET-006-07 five wrong PINs in a row make the next one wait, also after a restart`() {
        val lock = lock()
        lock.turnOn("1234", "1234", fingerprint = true)
        lock.onBackground(); now = now.plusSeconds(61); lock.onForeground()
        repeat(4) { assertFalse(lock.unlock("0000")) }
        assertEquals(Duration.ZERO, lock.waitLeft())
        assertFalse(lock.unlock("0000"))
        assertEquals(Duration.ofSeconds(30), lock.waitLeft())
        // The right PIN is not even looked at while waiting, nor after the app starts again.
        assertFalse(lock.unlock("1234"))
        val restarted = lock()
        now = now.plusSeconds(20)
        assertEquals(Duration.ofSeconds(10), restarted.waitLeft())
        assertFalse(restarted.unlock("1234"))
        now = now.plusSeconds(10)
        assertTrue(restarted.unlock("1234"))
        // The right one starts the count again.
        restarted.onBackground(); now = now.plusSeconds(61); restarted.onForeground()
        assertFalse(restarted.unlock("0000"))
        assertEquals(Duration.ZERO, restarted.waitLeft())
        assertTrue(restarted.unlock("1234"))
    }

    @Test
    fun `BR-SET-012 moving the clock of the phone back neither skips the wait nor makes it endless`() {
        val lock = lock()
        lock.turnOn("1234", "1234", fingerprint = true)
        repeat(10) { lock.unlock("0000"); now = now.plusSeconds(30) }
        assertEquals(Duration.ofMinutes(4).plusSeconds(30), lock.waitLeft())
        now = now.minusSeconds(86_400)
        assertEquals(Duration.ofMinutes(5), lock.waitLeft())
        now = now.plusSeconds(300)
        assertEquals(Duration.ZERO, lock.waitLeft())
        // The fingerprint opens it meanwhile and starts the count again.
        lock.unlock("0000")
        assertEquals(Duration.ofMinutes(5), lock.waitLeft())
        lock.unlockedWithFingerprint()
        assertEquals(Duration.ZERO, lock.waitLeft())
    }

    @Test
    fun `DEC-221 a PIN of six digits set before keeps opening the app, and its length is learnt then`() {
        val before = lock()
        before.turnOn("1234", "1234", fingerprint = false)
        assertEquals(4, before.pinLength)
        // The stored PIN of an earlier version: six digits, without its length.
        val salt = store.values.getValue("lock.pin_salt")
        val spec = javax.crypto.spec.PBEKeySpec("482915".toCharArray(), salt, 120_000, 256)
        store.values["lock.pin_hash"] = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        store.values.remove("lock.pin_length")
        val updated = lock()
        assertNull(updated.pinLength)
        assertFalse(updated.unlock("4829"))
        assertTrue(updated.unlock("482915"))
        assertEquals(6, updated.pinLength)
    }

    @Test
    fun `AC-SET-006-04 a PIN the device can no longer read keeps the lock until the user signs in again`() {
        val lock = lock()
        lock.turnOn("4829", "4829", fingerprint = true)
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
        assertFalse(restarted.unlock("4829"))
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
