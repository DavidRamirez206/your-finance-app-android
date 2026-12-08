package com.yourfinanceapp.app.settings.domain

import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.settings.AppLock
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Small secrets of this device, encrypted with a key of the platform keystore (ADR-0011). */
interface SecretStore {
    fun get(key: String): ByteArray?
    fun put(key: String, value: ByteArray)
    fun remove(key: String)
}

/** Whether the device can check a fingerprint (BR-SET-005). */
fun interface BiometricSupport {
    fun available(): Boolean
}

/**
 * The app lock of this device (FR-SET-006, BR-SET-005, ADR-0011): a PIN of 4 to 6 digits, kept only as a
 * slow salted hash, and optionally the fingerprint. Locked at start and after a minute in the background.
 * A forgotten PIN is solved by signing in again, which turns the lock off ([turnOff]).
 */
class DeviceLock(
    private val store: SecretStore,
    private val biometrics: BiometricSupport,
    private val now: () -> Instant = Instant::now,
) {
    private var backgroundSince: Instant? = null
    private var unlocked = false

    val enabled: Boolean get() = store.get(HASH) != null

    /** The fingerprint is offered only where the device supports it (AC-SET-006-03). */
    val offersFingerprint: Boolean get() = AppLock.offersFingerprint(biometrics.available())

    val fingerprintAllowed: Boolean get() = enabled && offersFingerprint && store.get(FINGERPRINT) != null

    /** BR-SET-005: the PIN typed twice; the fingerprint is kept only where the device supports it. */
    fun turnOn(pin: String, confirmation: String, fingerprint: Boolean): RuleResult<Unit> {
        val checked = AppLock.checkPin(pin, confirmation)
        if (checked is RuleResult.Rejected) return checked
        val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
        store.put(SALT, salt)
        store.put(HASH, hash(pin, salt))
        if (fingerprint && offersFingerprint) store.put(FINGERPRINT, byteArrayOf(1)) else store.remove(FINGERPRINT)
        unlocked = true
        return RuleResult.ok(Unit)
    }

    /** The user turns the lock off, or signs in again after forgetting the PIN. */
    fun turnOff() {
        store.remove(HASH)
        store.remove(SALT)
        store.remove(FINGERPRINT)
        unlocked = false
    }

    /** True while the PIN or the fingerprint must be given before showing anything. */
    val locked: Boolean get() = enabled && !unlocked

    fun onBackground() {
        backgroundSince = now()
    }

    fun onForeground() {
        if (unlocked && AppLock.isRequired(enabled, backgroundSince, now())) unlocked = false
        backgroundSince = null
    }

    /** The PIN typed to unlock; compared in constant time. */
    fun unlock(pin: String): Boolean {
        val salt = store.get(SALT) ?: return false
        val expected = store.get(HASH) ?: return false
        val ok = MessageDigest.isEqual(expected, hash(pin, salt))
        if (ok) unlocked = true
        return ok
    }

    /** The system confirmed the fingerprint. */
    fun unlockedWithFingerprint() {
        if (fingerprintAllowed) unlocked = true
    }

    private fun hash(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, HASH_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private companion object {
        const val HASH = "lock.pin_hash"
        const val SALT = "lock.pin_salt"
        const val FINGERPRINT = "lock.fingerprint"
        const val SALT_BYTES = 16
        const val ITERATIONS = 120_000
        const val HASH_BITS = 256
    }
}
