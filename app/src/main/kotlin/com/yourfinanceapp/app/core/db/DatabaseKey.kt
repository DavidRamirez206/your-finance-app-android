package com.yourfinanceapp.app.core.db

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** What opens the local database, as SQLCipher takes it; [replaced] when the previous one could no longer be read. */
class DatabaseSecret(val password: ByteArray, val replaced: Boolean)

/**
 * The key of the encrypted database (ADR-0011, ADR-0046): 32 random bytes made on first use and kept in app-private storage,
 * encrypted with a key that never leaves the Android Keystore. SQLCipher takes them as the key itself. Nobody chose them and
 * nobody can guess them, so deriving a key from them protected nothing, and cost 256,000 rounds at every start and connection.
 *
 * An install older than that has a passphrase instead, from which SQLCipher derives its key. It keeps opening the database until
 * [derived] is kept beside it; the database is not written again for that.
 *
 * Some devices lose Keystore keys (a changed screen lock, a system restore, a vendor bug). Then what is stored cannot be
 * decrypted: a new key is made and [DatabaseSecret.replaced] says so, and [LocalDatabase] starts the local database again
 * (BR-XCT-021).
 */
class DatabaseKey(
    context: Context,
    private val alias: String = ALIAS,
    fileName: String = FILE,
) {
    private val passphrase = File(context.noBackupFilesDir, fileName)
    private val key = File(context.noBackupFilesDir, "$fileName.ready")

    fun secret(): DatabaseSecret {
        val stored = key.exists() || passphrase.exists()
        unsealed(key)?.let { return DatabaseSecret(asKey(it), replaced = false) }
        older()?.let { return DatabaseSecret(it, replaced = false) }
        return renew(replaced = stored)
    }

    /** The passphrase of an older install, which opens its database whatever happens to the key derived from it. */
    fun older(): ByteArray? = unsealed(passphrase)

    /** A new key for a database that starts again; nothing of the previous ones is left. */
    fun renew(replaced: Boolean = true): DatabaseSecret {
        key.delete()
        passphrase.delete()
        if (replaced) runCatching { KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(alias) }
        val bytes = ByteArray(KEY_BYTES).also(SecureRandom()::nextBytes)
        key.writeBytes(sealed(bytes))
        return DatabaseSecret(asKey(bytes), replaced)
    }

    /** The key SQLCipher derives from the passphrase of an older install for the [database] it has; null when there is none to derive. */
    fun derived(database: File): ByteArray? {
        val from = older() ?: return null
        if (unsealed(key) != null) return null
        val salt = ByteArray(SALT_BYTES)
        DataInputStream(database.inputStream()).use { it.readFully(salt) }
        return DerivedKey.of(from, salt)
    }

    /** Keeps [bytes], proved to open the database, for the next start. */
    fun keep(bytes: ByteArray) {
        // Whole or not at all: a start in the middle of the writing finds the passphrase alone.
        val writing = File(key.path + ".writing")
        writing.writeBytes(sealed(bytes))
        if (!writing.renameTo(key)) writing.delete()
    }

    /** The next start opens with the passphrase again: the key beside it was not the one. */
    fun forgetDerived() { key.delete() }

    private fun unsealed(file: File): ByteArray? {
        if (!file.exists()) return null
        try {
            val stored = file.readBytes()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, keystoreKey(), GCMParameterSpec(TAG_BITS, stored, 0, IV_BYTES))
            return cipher.doFinal(stored, IV_BYTES, stored.size - IV_BYTES)
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "${file.extension} of the database cannot be read: ${e.javaClass.name}")
        } catch (e: IOException) {
            Log.w(TAG, "${file.extension} of the database cannot be read: ${e.javaClass.name}")
        } catch (e: IllegalArgumentException) {
            // Shorter than its IV.
            Log.w(TAG, "${file.extension} of the database cannot be read: ${e.javaClass.name}")
        }
        return null
    }

    internal fun sealed(bytes: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keystoreKey())
        return cipher.iv + cipher.doFinal(bytes)
    }

    private fun keystoreKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(alias, null) as SecretKey?)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    companion object {
        private const val TAG = "YourFinanceApp"
        const val KEYSTORE = "AndroidKeyStore"
        private const val ALIAS = "yfa-database-key"
        private const val FILE = "database.key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
        private const val KEY_BYTES = 32

        /** SQLCipher keeps its salt at the start of the database file. */
        private const val SALT_BYTES = 16

        /** How SQLCipher is told that [bytes] are the key, not a passphrase: `x'…'` in hexadecimal. */
        internal fun asKey(bytes: ByteArray): ByteArray = "x'${bytes.joinToString("") { "%02x".format(it) }}'".toByteArray(Charsets.US_ASCII)
    }
}

/** The key SQLCipher 4 derives from a passphrase: PBKDF2 with HMAC-SHA512, 256,000 rounds, of 32 bytes. */
internal object DerivedKey {
    const val ROUNDS = 256_000
    private const val BYTES = 32
    private const val HMAC = "HmacSHA512"

    // By hand: the platform's PBKDF2 takes text, and a passphrase of random bytes is not text.
    fun of(passphrase: ByteArray, salt: ByteArray, rounds: Int = ROUNDS): ByteArray {
        val mac = Mac.getInstance(HMAC).apply { init(SecretKeySpec(passphrase, HMAC)) }
        mac.update(salt)
        val round = mac.doFinal(byteArrayOf(0, 0, 0, 1))
        val out = round.copyOf()
        repeat(rounds - 1) {
            mac.update(round)
            mac.doFinal(round, 0)
            for (i in out.indices) out[i] = (out[i].toInt() xor round[i].toInt()).toByte()
        }
        return out.copyOf(BYTES)
    }
}
