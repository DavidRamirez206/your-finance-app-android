package com.yourfinanceapp.app.core.db

import kotlinx.coroutines.flow.Flow

/**
 * Emits once now and again after any write to the tables behind the finance screens, whatever wrote it:
 * the user, the download after signing in, a push or the safety sync. A screen that computes from several
 * tables listens here, so it never stays on what it read before the data arrived.
 */
object DataChanges {
    val FINANCE = arrayOf(
        "account", "account_entry", "category", "tag", "counterparty", "transaction", "transaction_tag", "planned_payment", "occurrence",
        "currency", "exchange_rate", "debt", "debt_record", "debt_due_date_change", "budget", "budget_scope", "goal", "goal_account",
        "home_layout", "preferences", "credit_limit_change", "shared_account", "profile",
    )

    fun observe(db: AppDatabase): Flow<Set<String>> = db.invalidationTracker.createFlow(*FINANCE, emitInitialState = true)
}
