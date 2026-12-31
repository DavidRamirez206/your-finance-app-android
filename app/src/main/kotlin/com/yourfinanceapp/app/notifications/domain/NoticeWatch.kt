package com.yourfinanceapp.app.notifications.domain

import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.guardedSuspend
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge

/**
 * ADR-0044: keeps the notifications that the phone raises by itself up to date with its data. The database says when
 * something they depend on was written, whoever wrote it, the user or a download, and the phone when the user let the app
 * notify or stopped it. Nothing is asked at intervals.
 */
class NoticeWatch(
    private val db: AppDatabase,
    private val board: NoticeBoard,
    private val reminders: Reminders,
    private val alerts: MoneyAlerts,
    /** What the phone lets the app notify, each time it changes (FR-NOT-008). */
    private val access: Flow<Any>,
) {
    @OptIn(FlowPreview::class)
    suspend fun run() = merge(
        db.invalidationTracker.createFlow(*TABLES, emitInitialState = true).map { }, access.map { },
        db.sync().observe().map { it?.arriving() != null }.distinctUntilChanged().map { },
    ).debounce(TOGETHER_MS).collect { look() }

    /**
     * What could not be shown before is shown, what came due is raised, what the last changes made true is told, and the alarm of
     * the next reminder is set. While the data of the account is still arriving nothing is told of the part that is here (DEC-322).
     */
    suspend fun look() {
        if (guardedSuspend("first download", null) { db.sync().get() }?.arriving() != null) return
        guardedSuspend("waiting notifications", Unit) { board.showWaiting() }
        guardedSuspend("reminders", Unit) { reminders.refresh() }
        guardedSuspend("alerts", Unit) { alerts.look() }
    }

    companion object {
        /** The writes of one change, or of one page of a download, are looked at together. */
        const val TOGETHER_MS = 300L

        val TABLES = arrayOf(
            "planned_payment", "occurrence", "share_payment", "membership", "debt", "transaction", "notification_preference", "profile",
            "account", "budget", "budget_scope", "goal", "goal_account", "goal_pocket", "pocket", "exchange_rate",
        )
    }
}
