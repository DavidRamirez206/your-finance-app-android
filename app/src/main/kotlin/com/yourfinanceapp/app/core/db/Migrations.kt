package com.yourfinanceapp.app.core.db

import androidx.room.migration.Migration

/**
 * Migrations of the local database (ADR-0011). Version [BETA] is the first that reaches testers: from it on,
 * every new version keeps the user's data and comes with its migration here and its test
 * (`MigrationsTest`). A version change without its migration fails that test, never on a phone.
 */
object Migrations {
    /** The schema of the beta; older versions only ever existed on developers' debug builds. */
    const val BETA = 22

    /** From [BETA] to [AppDatabase.VERSION], one step each. */
    val ALL: Array<Migration> = arrayOf()

    /** Debug builds only: a database from before the beta starts again empty (its data is on the server). */
    val BEFORE_BETA: IntArray = (1 until BETA).toList().toIntArray()
}
