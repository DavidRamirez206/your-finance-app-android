package com.yourfinanceapp.app.core.db

import kotlinx.coroutines.flow.Flow

/**
 * Emits once now and again after any write to the tables behind the finance screens, whatever wrote it:
 * the user, the download after signing in, a push or the safety sync. A screen that computes from several
 * tables listens here, so it never stays on what it read before the data arrived.
 */
object DataChanges {
    val FINANCE = arrayOf(
        "account", "card", "account_entry", "category", "tag", "counterparty", "transaction", "transaction_tag", "planned_payment", "occurrence",
        "currency", "exchange_rate", "debt", "debt_record", "debt_due_date_change", "budget", "budget_scope", "goal", "goal_account", "pocket", "goal_pocket",
        "home_layout", "preferences", "credit_limit_change", "shared_account", "profile",
    )

    /** What the user shares with others: members, invitations and what each shared thing holds. */
    val SHARED = arrayOf(
        "membership", "invitation", "friend", "conversation", "activity", "account_member_setting", "shopping_list", "shopping_item",
        "grp", "grp_shared_account", "grp_budget", "grp_activity", "shared_transaction", "split", "split_share",
        "plan_member", "share_payment", "debt_link", "debt_link_event",
    )

    fun observeShared(db: AppDatabase): Flow<Set<String>> = db.invalidationTracker.createFlow(*FINANCE, *SHARED, emitInitialState = true)

    /** The planned payments and their dates, which the installments of a card are. */
    fun observePlans(db: AppDatabase): Flow<Set<String>> = db.invalidationTracker.createFlow("planned_payment", "occurrence", emitInitialState = true)

    fun observe(db: AppDatabase): Flow<Set<String>> = db.invalidationTracker.createFlow(*FINANCE, emitInitialState = true)
}
