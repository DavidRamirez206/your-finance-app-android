package com.yourfinanceapp.app.device

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yourfinanceapp.app.settings.data.KeystoreSecretStore
import com.yourfinanceapp.app.settings.domain.DeviceLock
import com.yourfinanceapp.app.settings.domain.SecretUnreadable
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The secrets of the app lock in the real Android Keystore (ADR-0011, BR-SET-011), under aliases of their own. */
@RunWith(AndroidJUnit4::class)
class SecretStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val alias = "yfa_test_device_secrets"
    private val file = "test_device_secrets"

    private fun store() = KeystoreSecretStore(context, alias, file)
    private fun keystore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    @Before
    @After
    fun clean() {
        context.deleteSharedPreferences(file)
        keystore().deleteEntry(alias)
    }

    @Test
    fun ADR_0011_a_secret_is_kept_encrypted_and_read_back_after_a_new_start() {
        store().put("lock.pin_hash", byteArrayOf(1, 2, 3))
        assertTrue(keystore().containsAlias(alias))
        assertContentEquals(byteArrayOf(1, 2, 3), store().get("lock.pin_hash"))
        val raw = context.getSharedPreferences(file, Context.MODE_PRIVATE).getString("lock.pin_hash", null)!!
        assertFalse(raw.contains("AQID"))
        assertNull(store().get("missing"))
        store().remove("lock.pin_hash")
        assertNull(store().get("lock.pin_hash"))
    }

    @Test
    fun AC_SET_006_04_a_secret_whose_key_was_deleted_is_unreadable_never_absent() {
        store().put("lock.pin_hash", byteArrayOf(1, 2, 3))
        keystore().deleteEntry(alias)
        assertFailsWith<SecretUnreadable> { store().get("lock.pin_hash") }
        // Damaged values are unreadable too.
        context.getSharedPreferences(file, Context.MODE_PRIVATE).edit().putString("other", "not base64 !").commit()
        assertFailsWith<SecretUnreadable> { store().get("other") }
        // A new value is stored under a new key.
        store().put("lock.pin_hash", byteArrayOf(4))
        assertContentEquals(byteArrayOf(4), store().get("lock.pin_hash"))
    }

    @Test
    fun AC_SET_006_04_the_app_lock_stays_on_until_the_user_signs_in_again() {
        val lock = DeviceLock(store(), { false })
        lock.turnOn("482915", "482915", fingerprint = false)
        keystore().deleteEntry(alias)
        val restarted = DeviceLock(store(), { false })
        assertTrue(restarted.locked)
        assertTrue(restarted.needsSignIn)
        assertFalse(restarted.unlock("482915"))
        assertTrue(restarted.signedInAgain())
        assertFalse(restarted.locked)
        // The lock can be set again.
        assertTrue(DeviceLock(store(), { false }).turnOn("1234", "1234", fingerprint = false) is com.yourfinanceapp.rules.RuleResult.Ok)
    }
}
