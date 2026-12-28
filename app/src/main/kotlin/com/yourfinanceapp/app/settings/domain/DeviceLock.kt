package com.yourfinanceapp.app.settings.domain

import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.settings.AppLock
import com.yourfinanceapp.rules.settings.LockAfter
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** A secret is stored but can no longer be read: its key was invalidated or deleted by the device (BR-SET-011). */
class SecretUnreadable(cause: Throwable? = null) : Exception("a stored secret can no longer be read", cause)

/** Small secrets of this device, encrypted with a key of the platform keystore (ADR-0011). */
interface SecretStore {
    /** The value, or null when none is stored; [SecretUnreadable] when one is stored but cannot be read. */
    @Throws(SecretUnreadable::class)
    fun get(key: String): ByteArray?
    fun put(key: String, value: ByteArray)
    fun remove(key: String)
}

/** Whether the device can check a fingerprint (BR-SET-005). */
fun interface BiometricSupport {
    fun available(): Boolean
}

/**
 * The app lock of this device (FR-SET-006, BR-SET-005, ADR-0011): a PIN of 4 digits, kept only as a
 * slow salted hash, and optionally the fingerprint. Locked at start and after a minute in the background.
 * A forgotten PIN is solved by signing in again, which turns the lock off ([LockRecovery]). A PIN this
 * device can no longer read keeps the lock on until the user signs in again (BR-SET-011). Several wrong
 * PINs in a row make the next one wait, also after the app starts again (BR-SET-012).
 */
class DeviceLock(
    private val store: SecretStore,
    private val biometrics: BiometricSupport,
    private val now: () -> Instant = Instant::now,
) {
    private var backgroundSince: Instant? = null
    private var unlocked = false

    /** The stored value, null when absent; [SecretUnreadable] is passed on. */
    private fun read(key: String): ByteArray? = store.get(key)

    /** BR-SET-011: true while a PIN is stored, readable or not, so an unreadable one never opens the app. */
    val enabled: Boolean get() = try {
        read(HASH) != null
    } catch (e: SecretUnreadable) {
        true
    }

    /** BR-SET-011: the stored PIN can no longer be read; only signing in again opens the app. */
    val needsSignIn: Boolean get() = try {
        read(HASH)
        read(SALT)
        false
    } catch (e: SecretUnreadable) {
        true
    }

    /** The fingerprint is offered only where the device supports it (AC-SET-006-03). */
    val offersFingerprint: Boolean get() = AppLock.offersFingerprint(biometrics.available())

    val fingerprintAllowed: Boolean get() = enabled && !needsSignIn && offersFingerprint && readOrNull(FINGERPRINT) != null

    private fun readOrNull(key: String): ByteArray? = try {
        read(key)
    } catch (e: SecretUnreadable) {
        null
    }

    /** BR-SET-005: the PIN typed twice; the fingerprint is kept only where the device supports it. */
    fun turnOn(pin: String, confirmation: String, fingerprint: Boolean): RuleResult<Unit> {
        val checked = AppLock.checkPin(pin, confirmation)
        if (checked is RuleResult.Rejected) return checked
        val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
        store.put(SALT, salt)
        store.put(HASH, hash(pin, salt))
        store.put(LENGTH, byteArrayOf(pin.length.toByte()))
        store.remove(TRIES)
        if (fingerprint && offersFingerprint) store.put(FINGERPRINT, byteArrayOf(1)) else store.remove(FINGERPRINT)
        unlocked = true
        return RuleResult.ok(Unit)
    }

    /**
     * BR-SET-005, BR-SET-011: the user signed in again after forgetting the PIN, or after the device lost it.
     * The lock is turned off; true when it had been lost, so the user is told to set it again.
     */
    fun signedInAgain(): Boolean {
        val lost = needsSignIn
        turnOff()
        return lost
    }

    /** The user turns the lock off, or signs in again after forgetting the PIN. */
    fun turnOff() {
        store.remove(HASH)
        store.remove(SALT)
        store.remove(FINGERPRINT)
        store.remove(AFTER)
        store.remove(LENGTH)
        store.remove(TRIES)
        unlocked = false
    }

    /** The digits of the stored PIN; null for one set before DEC-221, until it opens the app once. */
    val pinLength: Int? get() = readOrNull(LENGTH)?.firstOrNull()?.toInt()

    /** The wrong PINs in a row and when the last one was typed. */
    private fun tries(): Pair<Int, Instant?> = readOrNull(TRIES)?.toString(Charsets.UTF_8)?.split(':')
        ?.let { (count, at) -> count.toInt() to Instant.ofEpochMilli(at.toLong()) } ?: (0 to null)

    private fun remember(count: Int) = store.put(TRIES, "$count:${now().toEpochMilli()}".toByteArray(Charsets.UTF_8))

    /** BR-SET-012: how long until a PIN is accepted again; zero when it can be typed now. */
    fun waitLeft(): Duration {
        val (count, last) = tries()
        // The clock went back: the wait starts again from now, so it neither shortens nor lasts for ever.
        if (last != null && now().isBefore(last)) remember(count)
        return AppLock.waitLeft(count, last, now())
    }

    /** True while the PIN or the fingerprint must be given before showing anything. */
    val locked: Boolean get() = enabled && !unlocked

    fun onBackground() {
        backgroundSince = now()
    }

    /** DEC-170: how long the app may stay in the background; kept on this device with the PIN. */
    var lockAfter: LockAfter
        get() = LockAfter.fromCode(readOrNull(AFTER)?.toString(Charsets.UTF_8))
        set(value) = store.put(AFTER, value.code.toByteArray(Charsets.UTF_8))

    fun onForeground() {
        if (unlocked && AppLock.isRequired(enabled, backgroundSince, now(), lockAfter)) unlocked = false
        backgroundSince = null
    }

    /** The PIN typed to unlock; compared in constant time. Refused while [waitLeft] lasts. */
    fun unlock(pin: String): Boolean {
        if (waitLeft() > Duration.ZERO) return false
        val salt = readOrNull(SALT) ?: return false
        val expected = readOrNull(HASH) ?: return false
        val ok = MessageDigest.isEqual(expected, hash(pin, salt))
        if (ok) {
            store.remove(TRIES)
            if (pinLength == null) store.put(LENGTH, byteArrayOf(pin.length.toByte()))
            opened()
        } else {
            remember(tries().first + 1)
        }
        return ok
    }

    /** Called after each unlock (the streak counts an opening only once unlocked, DEC-158). */
    @Volatile var onUnlocked: () -> Unit = {}

    private fun opened() {
        unlocked = true
        onUnlocked()
    }

    /** The system confirmed the fingerprint. */
    fun unlockedWithFingerprint() {
        if (!fingerprintAllowed) return
        store.remove(TRIES)
        opened()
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
        const val AFTER = "lock.after"
        const val LENGTH = "lock.pin_length"
        const val TRIES = "lock.tries"
        const val SALT_BYTES = 16
        const val ITERATIONS = 120_000
        const val HASH_BITS = 256
    }
}

/**
 * The way in for who forgot the PIN or whose PIN the phone lost (BR-SET-005, BR-SET-011): signing in again
 * with the same account turns the lock off. Nothing of the user's data is touched.
 */
class LockRecovery(private val lock: DeviceLock, private val isOnline: () -> Boolean) {
    /** What signing in again answered; with [SignInAgain.OK] the lock is already off. */
    suspend fun open(signInAgain: suspend () -> SignInAgain): SignInAgain = guardedSuspend("lock.recovery", SignInAgain.FAILED) {
        if (!isOnline()) return@guardedSuspend SignInAgain.OFFLINE
        signInAgain().also { if (it == SignInAgain.OK) lock.signedInAgain() }
    }
}
