package com.yourfinanceapp.app.core.db

import android.content.Context
import android.util.Log
import net.zetetic.database.sqlcipher.SQLiteDatabase

/**
 * Debug builds start from an empty database when the schema version changes. Before that happens, this
 * says in the log whether changes that were never uploaded are about to be lost.
 */
object SchemaReset {
    private const val TAG = "SchemaReset"

    fun warnIfChangesWillBeLost(context: Context, passphrase: ByteArray, currentVersion: Int = AppDatabase.VERSION) {
        val file = context.getDatabasePath(AppDatabase.NAME)
        if (!file.exists()) return
        try {
            SQLiteDatabase.openDatabase(file.path, passphrase, null, SQLiteDatabase.OPEN_READONLY, null, null).use { database ->
                val stored = database.version
                if (stored == currentVersion) return
                val waiting = database.rawQuery("select count(*) from outbox", emptyArray<String>()).use { if (it.moveToFirst()) it.getInt(0) else 0 }
                Log.w(TAG, message(stored, currentVersion, waiting))
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "The local database could not be inspected before its schema reset: ${e.javaClass.simpleName}")
        }
    }

    fun message(storedVersion: Int, currentVersion: Int, waitingCommands: Int): String =
        "Schema $storedVersion -> $currentVersion: the local database is deleted and downloaded again." +
            if (waitingCommands > 0) " $waitingCommands change(s) that were never uploaded are LOST." else " No change was waiting to be uploaded."
}
