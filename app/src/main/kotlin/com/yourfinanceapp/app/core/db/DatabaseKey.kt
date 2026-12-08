package com.yourfinanceapp.app.core.db

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Passphrase of the encrypted database (ADR-0011): random, created on first use and kept in app-private
 * storage, encrypted with a key that never leaves the Android Keystore.
 *
 * Some devices lose Keystore keys (a changed screen lock, a system restore, a vendor bug). Then the stored
 * passphrase cannot be decrypted and the local database cannot be opened again: instead of failing at every
 * start, [onLost] removes that database and a new passphrase is made. What was synced comes back with the
 * next download; changes not yet uploaded are lost, which is the price of not keeping the key elsewhere.
 */
class DatabaseKey(private val context: Context, private val onLost: () -> Unit = {}) {
    fun passphrase(): ByteArray {
        val file = File(context.noBackupFilesDir, FILE)
        if (file.exists()) {
            try {
                val stored = file.readBytes()
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, keystoreKey(), GCMParameterSpec(TAG_BITS, stored, 0, IV_BYTES))
                return cipher.doFinal(stored, IV_BYTES, stored.size - IV_BYTES)
            } catch (e: GeneralSecurityException) {
                lost(file, e)
            } catch (e: IOException) {
                lost(file, e)
            } catch (e: IllegalArgumentException) {
                // A key file shorter than its IV.
                lost(file, e)
            }
        }
        return create(file)
    }

    private fun lost(file: File, e: Exception) {
        Log.w(TAG, "database key lost, the local database starts again: ${e.javaClass.name}")
        file.delete()
        runCatching { KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(ALIAS) }
        onLost()
    }

    private fun create(file: File): ByteArray {
        val passphrase = ByteArray(PASSPHRASE_BYTES).also(SecureRandom()::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keystoreKey())
        file.writeBytes(cipher.iv + cipher.doFinal(passphrase))
        return passphrase
    }

    private fun keystoreKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(ALIAS, null) as SecretKey?)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val TAG = "YourFinanceApp"
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "yfa-database-key"
        const val FILE = "database.key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val PASSPHRASE_BYTES = 32
    }
}
