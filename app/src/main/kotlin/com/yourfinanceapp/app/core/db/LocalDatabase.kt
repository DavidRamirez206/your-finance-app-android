package com.yourfinanceapp.app.core.db

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.room.RoomDatabase
import com.yourfinanceapp.app.notifications.domain.LocalPush
import com.yourfinanceapp.app.notifications.domain.Notice
import com.yourfinanceapp.app.notifications.domain.UnsyncedNotifier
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
        val passphrase = key.passphrase()
        if (passphrase.replaced) context.deleteDatabase(name)
        val first = build(passphrase.bytes)
        if (opens(first)) return OpenedDatabase(first, startedAgain = existed && passphrase.replaced)
        Log.w(TAG, "the local database does not open with its key and starts again")
        first.close()
        context.deleteDatabase(name)
        val fresh = build(passphrase.bytes)
        fresh.openHelper.writableDatabase
        return OpenedDatabase(fresh, startedAgain = true)
    }

    private fun build(passphrase: ByteArray): AppDatabase {
        val builder = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .openHelperFactory(SupportOpenHelperFactory(passphrase.copyOf()))
            // Every build migrates from the beta on; nothing is deleted on a version change.
            .addMigrations(*Migrations.ALL)
        configure(builder, passphrase.copyOf())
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
