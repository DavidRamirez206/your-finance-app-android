package com.yourfinanceapp.app.home.domain

import android.content.Context
import com.yourfinanceapp.app.core.db.AppDatabase

/** What a new user needs once to get something out of the app (FR-HOM-016), in this order. */
enum class FirstStep(val code: String) { ACCOUNT("account"), TRANSACTION("transaction"), PLANNED("planned"), BUDGET("budget") }

/** Which first steps the user already took, from what is on the device; hiding them stays on it. */
class FirstSteps(context: Context, private val db: AppDatabase) {
    private val prefs = context.getSharedPreferences("first_steps", Context.MODE_PRIVATE)

    /** Null when there is nothing left to guide: every step taken, or hidden by the user. */
    suspend fun view(): Set<FirstStep>? {
        if (prefs.getBoolean(HIDDEN, false)) return null
        val done = buildSet {
            if (db.ledger().observeAccountsOnce().isNotEmpty()) add(FirstStep.ACCOUNT)
            if (db.ledger().anyTransaction()) add(FirstStep.TRANSACTION)
            if (db.plans().payments().isNotEmpty()) add(FirstStep.PLANNED)
            if (db.planning().budgets().isNotEmpty()) add(FirstStep.BUDGET)
        }
        return done.takeIf { it.size < FirstStep.entries.size }
    }

    fun hide() = prefs.edit().putBoolean(HIDDEN, true).apply()

    private companion object { const val HIDDEN = "hidden" }
}
