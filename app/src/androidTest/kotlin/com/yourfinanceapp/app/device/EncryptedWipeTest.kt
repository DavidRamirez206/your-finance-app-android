package com.yourfinanceapp.app.device

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yourfinanceapp.app.auth.SignOut
import com.yourfinanceapp.app.auth.SignOutResult
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.DatabaseKey
import com.yourfinanceapp.app.core.db.LocalDatabase
import com.yourfinanceapp.app.core.db.NotificationEntity
import com.yourfinanceapp.app.core.db.OutboxEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * On a phone, with the real Keystore and SQLCipher (ADR-0011, DEC-159): the file on disk never holds
 * readable text, and signing out leaves no rows and no free pages behind.
 */
@RunWith(AndroidJUnit4::class)
class EncryptedWipeTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val alias = "yfa-test-wipe-key"
    private val keyFile = "test-wipe.key"
    private val name = "test-wipe.db"
    private val marker = "MarkerOfAnaPerezAtExampleCom"

    @Before
    @After
    fun clean() {
        context.deleteDatabase(name)
        listOf(keyFile, "$keyFile.ready").forEach { File(context.noBackupFilesDir, it).delete() }
        KeyStore.getInstance(DatabaseKey.KEYSTORE).apply { load(null) }.deleteEntry(alias)
    }

    private fun open(): AppDatabase = LocalDatabase(context, DatabaseKey(context, alias, keyFile), name).open().database

    /** The bytes of the database and its write-ahead log, as anyone with the phone's files would read them. */
    private fun onDisk(): String {
        val main = context.getDatabasePath(name)
        return listOf(main, File(main.path + "-wal"), File(main.path + "-journal"))
            .filter { it.exists() }.joinToString("") { String(it.readBytes(), Charsets.ISO_8859_1) }
    }

    private fun AppDatabase.single(sql: String): Long = openHelper.writableDatabase.query(sql).use { it.moveToFirst(); it.getLong(0) }

    @Test
    fun ADR_0011_the_file_on_disk_holds_no_readable_text() = runBlocking {
        val db = open()
        repeat(200) { i ->
            db.notifications().upsert(NotificationEntity("n-$i", "accounts", marker, "$marker body $i", createdAt = i.toLong()))
        }
        db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() }
        assertFalse(onDisk().contains(marker), "the marker is readable in the file")
        assertFalse(onDisk().contains("SQLite format 3"), "the file is a plain SQLite database")
        db.close()
    }

    @Test
    fun DEC_159_signing_out_leaves_no_rows_and_no_free_pages() = runBlocking {
        val db = open()
        repeat(500) { i ->
            db.notifications().upsert(NotificationEntity("n-$i", "accounts", marker, "$marker ${"x".repeat(200)} $i", createdAt = i.toLong()))
        }
        db.outbox().insert(OutboxEntity(commandId = "c-1", type = "CreateTag", entityId = "t-1", payload = "{}", recordedAt = 1, recordedZone = "UTC"))
        val pagesBefore = db.single("PRAGMA page_count")
        assertEquals(SignOutResult.SignedOut, SignOut(db) { }.request(confirmed = true))
        assertEquals(0L, db.single("select count(*) from notification"))
        assertEquals(0L, db.single("select count(*) from outbox"))
        // VACUUM rewrote the file: no free page may still hold a removed row.
        assertEquals(0L, db.single("PRAGMA freelist_count"))
        assert(db.single("PRAGMA page_count") < pagesBefore) { "the file did not shrink" }
        assertFalse(onDisk().contains(marker))
        db.close()
    }
}
