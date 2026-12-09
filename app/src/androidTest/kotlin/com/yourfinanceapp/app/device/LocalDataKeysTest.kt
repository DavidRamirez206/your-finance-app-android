package com.yourfinanceapp.app.device

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.DatabaseKey
import com.yourfinanceapp.app.core.db.LocalDatabase
import com.yourfinanceapp.app.core.db.OutboxEntity
import com.yourfinanceapp.app.core.db.SyncStateEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The key of the local database in the real Android Keystore, on a phone or an emulator (ADR-0011,
 * BR-XCT-021). Each test uses its own Keystore alias, key file and database, never the app's.
 */
@RunWith(AndroidJUnit4::class)
class LocalDataKeysTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val alias = "yfa-test-database-key"
    private val keyFile = "test-database.key"
    private val name = "test-local.db"

    private fun key() = DatabaseKey(context, alias, keyFile)
    private fun open() = LocalDatabase(context, key(), name).open()

    private fun keystore() = KeyStore.getInstance(DatabaseKey.KEYSTORE).apply { load(null) }

    @Before
    @After
    fun clean() {
        context.deleteDatabase(name)
        File(context.noBackupFilesDir, keyFile).delete()
        keystore().deleteEntry(alias)
    }

    /** Something only this database has: a change waiting to be uploaded and a sync cursor. */
    private fun write(db: AppDatabase) = runBlocking {
        db.sync().save(SyncStateEntity(cursor = 42))
        db.outbox().insert(OutboxEntity(commandId = "c-1", type = "RecordTransaction", entityId = "t-1", payload = "{}", recordedAt = 1, recordedZone = "UTC"))
    }

    private fun waiting(db: AppDatabase) = runBlocking { db.outbox().count() }

    @Test
    fun ADR_0011_the_first_start_makes_the_key_keeps_it_in_the_keystore_and_opens_the_database() {
        val opened = open()
        assertFalse(opened.startedAgain)
        assertTrue(keystore().containsAlias(alias))
        assertTrue(File(context.noBackupFilesDir, keyFile).exists())
        write(opened.database)
        assertEquals(1, waiting(opened.database))
        opened.database.close()
        // The stored passphrase is encrypted: it is not the one the database uses.
        val passphrase = key().passphrase()
        assertFalse(passphrase.replaced)
        assertFalse(File(context.noBackupFilesDir, keyFile).readBytes().contentEquals(passphrase.bytes))
    }

    @Test
    fun ADR_0011_a_new_start_reads_the_same_key_and_opens_the_existing_database() {
        val first = key().passphrase()
        val second = key().passphrase()
        assertContentEquals(first.bytes, second.bytes)
        assertFalse(second.replaced)
        open().database.also(::write).close()
        val again = open()
        assertFalse(again.startedAgain)
        assertEquals(1, waiting(again.database))
        assertEquals(42L, runBlocking { again.database.sync().get()!!.cursor })
        again.database.close()
    }

    @Test
    fun AC_XCT_005_05_a_key_deleted_from_the_keystore_starts_the_database_again_without_closing_the_app() {
        open().database.also(::write).close()
        keystore().deleteEntry(alias)
        val again = open()
        assertTrue(again.startedAgain)
        // Empty and openable: what waited is lost, the cursor starts from zero so everything is downloaded.
        assertEquals(0, waiting(again.database))
        assertEquals(null, runBlocking { again.database.sync().get() })
        again.database.close()
        // The next start is normal again.
        val next = open()
        assertFalse(next.startedAgain)
        next.database.close()
    }

    @Test
    fun AC_XCT_005_05_a_damaged_key_file_starts_the_database_again() {
        open().database.also(::write).close()
        File(context.noBackupFilesDir, keyFile).writeBytes(ByteArray(5))
        val again = open()
        assertTrue(again.startedAgain)
        assertEquals(0, waiting(again.database))
        again.database.close()
    }

    @Test
    fun AC_XCT_005_06_a_database_encrypted_with_another_key_starts_again() {
        open().database.also(::write).close()
        // The key file is gone but the database stays: the new key does not open it.
        File(context.noBackupFilesDir, keyFile).delete()
        val again = open()
        assertTrue(again.startedAgain)
        assertEquals(0, waiting(again.database))
        again.database.close()
    }

    @Test
    fun BR_XCT_021_a_device_without_a_database_never_says_it_started_again() {
        open().database.close()
        context.deleteDatabase(name)
        keystore().deleteEntry(alias)
        val again = open()
        assertFalse(again.startedAgain)
        again.database.close()
    }
}
