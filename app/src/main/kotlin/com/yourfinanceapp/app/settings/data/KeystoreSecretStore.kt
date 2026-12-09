package com.yourfinanceapp.app.settings.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.yourfinanceapp.app.settings.domain.SecretStore
import com.yourfinanceapp.app.settings.domain.SecretUnreadable
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * [SecretStore] in app-private preferences, each value encrypted with AES-GCM under a key that never
 * leaves the Android Keystore (ADR-0011). Excluded from backups with the rest of the app's data.
 */
class KeystoreSecretStore(
    context: Context,
    private val alias: String = ALIAS,
    fileName: String = FILE,
) : SecretStore {
    private val preferences = context.getSharedPreferences(fileName, Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    /**
     * BR-SET-011: a value whose key was invalidated (KeyPermanentlyInvalidatedException) or deleted, or that
     * was damaged, is [SecretUnreadable]; it stays stored until it is removed, so it never reads as absent.
     */
    override fun get(key: String): ByteArray? {
        val stored = preferences.getString(key, null) ?: return null
        return try {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
            cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES)
        } catch (e: GeneralSecurityException) {
            throw SecretUnreadable(e)
        } catch (e: IllegalArgumentException) {
            // Not Base64, or shorter than its IV.
            throw SecretUnreadable(e)
        }
    }

    override fun put(key: String, value: ByteArray) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        try {
            cipher.init(Cipher.ENCRYPT_MODE, key())
        } catch (e: java.security.InvalidKeyException) {
            // The key was invalidated (KeyPermanentlyInvalidatedException): a new one protects what is stored from now on.
            KeyStore.getInstance(PROVIDER).apply { load(null) }.deleteEntry(alias)
            cipher.init(Cipher.ENCRYPT_MODE, key())
        }
        val sealed = cipher.iv + cipher.doFinal(value)
        preferences.edit().putString(key, Base64.encodeToString(sealed, Base64.NO_WRAP)).apply()
    }

    override fun remove(key: String) {
        preferences.edit().remove(key).apply()
    }

    companion object {
        private const val FILE = "device_secrets"
        private const val PROVIDER = "AndroidKeyStore"
        private const val ALIAS = "yfa_device_secrets"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
    }
}
