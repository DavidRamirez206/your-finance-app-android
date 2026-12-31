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

    /** The key itself, and the passphrase only an older install has (ADR-0046). */
    private val ready get() = File(context.noBackupFilesDir, "$keyFile.ready")
    private val passphrase get() = File(context.noBackupFilesDir, keyFile)

    private fun key() = DatabaseKey(context, alias, keyFile)
    private fun local() = LocalDatabase(context, key(), name)
    private fun open() = local().open()

    /** What an install before 1.2.0 leaves: a passphrase, and its database with a change waiting. */
    private fun olderInstall() {
        passphrase.writeBytes(key().sealed(ByteArray(32) { (it * 7).toByte() }))
        open().database.also(::write).close()
        assertFalse(ready.exists())
    }

    private fun keystore() = KeyStore.getInstance(DatabaseKey.KEYSTORE).apply { load(null) }

    @Before
    @After
    fun clean() {
        context.deleteDatabase(name)
        passphrase.delete()
        ready.delete()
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
        assertTrue(ready.exists())
        assertFalse(passphrase.exists())
        write(opened.database)
        assertEquals(1, waiting(opened.database))
        opened.database.close()
        // What is stored is encrypted: it is not the key the database uses.
        val secret = key().secret()
        assertFalse(secret.replaced)
        assertFalse(String(ready.readBytes(), Charsets.ISO_8859_1).contains(String(secret.password, Charsets.ISO_8859_1)))
    }

    @Test
    fun ADR_0011_a_new_start_reads_the_same_key_and_opens_the_existing_database() {
        val first = key().secret()
        val second = key().secret()
        assertContentEquals(first.password, second.password)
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
        ready.writeBytes(ByteArray(5))
        val again = open()
        assertTrue(again.startedAgain)
        assertEquals(0, waiting(again.database))
        again.database.close()
    }

    @Test
    fun AC_XCT_005_06_a_database_encrypted_with_another_key_starts_again() {
        open().database.also(::write).close()
        // The key file is gone but the database stays: the new key does not open it.
        ready.delete()
        val again = open()
        assertTrue(again.startedAgain)
        assertEquals(0, waiting(again.database))
        again.database.close()
    }

    @Test
    fun ADR_0046_an_older_install_keeps_its_data_and_from_the_next_start_opens_with_the_key_itself() {
        olderInstall()
        // As the app does it: while the database is open and in use.
        val now = open()
        local().prepareNextStart()
        assertTrue(ready.exists())
        runBlocking { now.database.sync().save(SyncStateEntity(cursor = 43)) }
        now.database.close()
        // With the passphrase out of reach: the key opens it by itself.
        passphrase.renameTo(File(passphrase.path + ".away"))
        val next = open()
        File(passphrase.path + ".away").renameTo(passphrase)
        assertFalse(next.startedAgain)
        assertEquals(1, waiting(next.database))
        assertEquals(43L, runBlocking { next.database.sync().get()!!.cursor })
        next.database.close()
        // Prepared once.
        assertEquals(null, key().derived(context.getDatabasePath(name)))
    }

    @Test
    fun ADR_0046_a_key_that_is_not_the_one_of_an_older_install_never_costs_its_data() {
        olderInstall()
        ready.writeBytes(key().sealed(ByteArray(32) { 1 }))
        val next = open()
        assertFalse(next.startedAgain)
        assertEquals(1, waiting(next.database))
        next.database.close()
        assertFalse(ready.exists())
        // A damaged one, the same.
        ready.writeBytes(ByteArray(5))
        val another = open()
        assertFalse(another.startedAgain)
        assertEquals(1, waiting(another.database))
        another.database.close()
        local().prepareNextStart()
        assertTrue(ready.length() > 5, "a damaged one is made again")
    }

    @Test
    fun AC_XCT_005_05_an_older_install_that_loses_its_keystore_key_starts_again_and_is_not_an_older_install_any_more() {
        olderInstall()
        keystore().deleteEntry(alias)
        val again = open()
        assertTrue(again.startedAgain)
        assertEquals(0, waiting(again.database))
        again.database.close()
        assertTrue(ready.exists())
        assertFalse(passphrase.exists())
    }

    @Test
    fun NFR_PERF_001_opening_with_the_key_itself_takes_a_part_of_what_deriving_it_takes() {
        olderInstall()
        fun opening(): Long {
            val from = System.nanoTime()
            val opened = open()
            waiting(opened.database)
            return (System.nanoTime() - from).also { opened.database.close() } / 1_000_000
        }
        val before = List(3) { opening() }.min()
        local().prepareNextStart()
        val after = List(3) { opening() }.min()
        android.util.Log.i("LocalDataKeysTest", "opening the database: $before ms with the passphrase, $after ms with the key")
        assertTrue(after < before, "$after ms, before $before ms")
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
