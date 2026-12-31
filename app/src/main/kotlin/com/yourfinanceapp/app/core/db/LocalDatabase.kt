package com.yourfinanceapp.app.core.db

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.room.RoomDatabase
import com.yourfinanceapp.app.notifications.domain.LocalPush
import com.yourfinanceapp.app.notifications.domain.Notice
import com.yourfinanceapp.app.notifications.domain.UnsyncedNotifier
import java.io.File
import net.zetetic.database.DatabaseErrorHandler
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

/** The local database and whether it had to start again empty (BR-XCT-021). */
class OpenedDatabase(val database: AppDatabase, val startedAgain: Boolean)

/**
 * Opens the encrypted local database (ADR-0011, BR-XCT-021). When the key of the database can no longer be
 * read, or the database does not open with the key the device has (it was encrypted with another one), the
 * app does not close: the database is deleted and created again empty, so everything is downloaded again;
 * changes waiting in the outbox are lost. [OpenedDatabase.startedAgain] then says the user must be told.
 */
class LocalDatabase(
    private val context: Context,
    private val key: DatabaseKey = DatabaseKey(context),
    private val name: String = AppDatabase.NAME,
    private val configure: (RoomDatabase.Builder<AppDatabase>, ByteArray) -> Unit = { _, _ -> },
) {
    fun open(): OpenedDatabase {
        System.loadLibrary("sqlcipher")
        val existed = context.getDatabasePath(name).exists()
        val secret = key.secret()
        if (secret.replaced) context.deleteDatabase(name)
        val first = build(secret.password)
        if (opens(first)) return OpenedDatabase(first, startedAgain = existed && secret.replaced)
        first.close()
        // The passphrase of an older install opens its database when the key derived from it does not (ADR-0046).
        key.older()?.takeUnless { it.contentEquals(secret.password) }?.let { passphrase ->
            val older = build(passphrase)
            if (opens(older)) return OpenedDatabase(older, startedAgain = false).also { key.forgetDerived() }
            older.close()
        }
        Log.w(TAG, "the local database does not open with its key and starts again")
        context.deleteDatabase(name)
        val fresh = build(key.renew().password)
        fresh.openHelper.writableDatabase
        return OpenedDatabase(fresh, startedAgain = true)
    }

    /**
     * ADR-0046: an install older than the key without rounds keeps the one its passphrase comes out as, once it is proved to open
     * the database; the next start opens at once. It takes a second or more, so never on the thread that draws nor while starting.
     */
    fun prepareNextStart() {
        val file = context.getDatabasePath(name)
        val derived = key.derived(file) ?: return
        if (reads(file, DatabaseKey.asKey(derived))) key.keep(derived)
    }

    /** Only a question: a key that is not the one leaves the file as it is, whatever the library does with a database it cannot read. */
    private fun reads(file: File, password: ByteArray): Boolean = try {
        SQLiteDatabase.openDatabase(file.path, password, null, SQLiteDatabase.OPEN_READWRITE, DatabaseErrorHandler { }, null).use { database ->
            database.rawQuery("select count(*) from sqlite_master", emptyArray<String>()).use { it.moveToFirst() }
        }
    } catch (e: android.database.sqlite.SQLiteException) {
        false
    }

    private fun build(password: ByteArray): AppDatabase {
        val builder = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .openHelperFactory(SupportOpenHelperFactory(password.copyOf()))
            // Every build migrates from the beta on; nothing is deleted on a version change.
            .addMigrations(*Migrations.ALL)
        configure(builder, password.copyOf())
        return builder.build()
    }

    /**
     * SQLCipher refuses a database encrypted with another key the first time it is opened ("file is not a
     * database"). Any other failure, a migration for example, is not hidden by starting again.
     */
    private fun opens(database: AppDatabase): Boolean = try {
        database.openHelper.writableDatabase
        true
    } catch (e: android.database.sqlite.SQLiteException) {
        false
    }

    private companion object {
        const val TAG = "YourFinanceApp"
    }
}

/**
 * BR-XCT-021: after the local database started again the user is told, in the inbox and with a notification,
 * that the data of this device was downloaded again and that changes not yet uploaded were lost; then
 * everything is downloaded. The inbox entry is of the unsynced-changes type, so its preference applies.
 */
class DataRestart(
    private val db: AppDatabase,
    private val notifications: LocalPush,
    private val title: String,
    private val body: String,
    private val sync: () -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun announce() {
        val type = UnsyncedNotifier.TYPE
        val enabled = db.notifications().preference(type.code)?.enabled ?: type.enabledByDefault
        if (com.yourfinanceapp.rules.notification.Delivery.shouldDeliver(enabled)) {
            val notice = Notice(ID, type.code, title, body, at = now())
            db.notifications().upsert(NotificationEntity(id = ID, type = type.code, title = title, body = body, targetType = null, targetId = null, createdAt = notice.at))
            com.yourfinanceapp.app.core.guarded("data restart notice", Unit) { notifications.show(notice) }
        }
        com.yourfinanceapp.app.core.guarded("data restart sync", Unit) { sync() }
    }

    companion object {
        /** One entry: a second restart replaces the first one's. */
        const val ID = "local-data-restarted"
    }
}
