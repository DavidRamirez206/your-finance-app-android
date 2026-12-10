package com.yourfinanceapp.app.core.db

import androidx.room.migration.Migration
import androidx.sqlite.execSQL

/**
 * Migrations of the local database (ADR-0011). Version [BETA] is the first that reaches testers: from it on,
 * every new version keeps the user's data and comes with its migration here and its test
 * (`MigrationsTest`). A version change without its migration fails that test, never on a phone.
 */
object Migrations {
    /** The schema of the beta; older versions only ever existed on developers' debug builds. */
    const val BETA = 22

    /** From [BETA] to [AppDatabase.VERSION], one step each. */
    val ALL: Array<Migration> = arrayOf(
        // DEC-160, ADR-0034: two preferences of the profile.
        migration(
            22, 23,
            "ALTER TABLE `preferences` ADD COLUMN `whiteText` INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE `preferences` ADD COLUMN `soundsEnabled` INTEGER NOT NULL DEFAULT 1",
        ),
        // DEC-161: the colors of the feminine icons in dark mode.
        migration(23, 24, "ALTER TABLE `preferences` ADD COLUMN `darkIconColors` TEXT NOT NULL DEFAULT 'orchid_lavender'"),
    )

    /** A migration made of SQL statements, the same on the app's database and on the test driver. */
    private fun migration(from: Int, to: Int, vararg statements: String) = object : Migration(from, to) {
        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) = statements.forEach(db::execSQL)

        override fun migrate(connection: androidx.sqlite.SQLiteConnection) = statements.forEach { connection.execSQL(it) }
    }

    /** Debug builds only: a database from before the beta starts again empty (its data is on the server). */
    val BEFORE_BETA: IntArray = (1 until BETA).toList().toIntArray()
}
