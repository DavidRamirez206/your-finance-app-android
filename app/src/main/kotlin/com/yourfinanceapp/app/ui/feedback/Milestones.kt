package com.yourfinanceapp.app.ui.feedback

import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.DataChanges
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.goals.domain.GoalUseCases
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge

/**
 * ADR-0034: the celebrations that are not a message: a debt that becomes closed and a goal that reaches its
 * target, whatever did it (a repayment, a balance that grew, a download). What was already closed or reached when
 * the watch started, or when the data of the account finished arriving on this phone, is never celebrated.
 */
class Milestones(private val db: AppDatabase, private val progress: suspend (String) -> Boolean?) {
    constructor(db: AppDatabase, goals: GoalUseCases) : this(db, { id -> goals.progress(id)?.reached })

    fun watch(): Flow<SoundEvent> = flow {
        var closed: Set<String>? = null
        var reached: Set<String>? = null
        // Asked when something changed and not taken with it: the data and what is known of its download are told apart.
        merge(DataChanges.observe(db).map { }, db.sync().observe().map { it?.arriving() != null }.distinctUntilChanged().map { }).collect {
            if (guardedSuspend("milestones.download", null) { db.sync().get() }?.arriving() != null) {
                closed = null
                reached = null
                return@collect
            }
            val nowClosed = guardedSuspend("milestones.debts", null) { db.debts().observeAll().first().filter { it.status == "closed" }.map { it.id }.toSet() }
            val nowReached = guardedSuspend("milestones.goals", null) { db.planning().goals().filter { progress(it.id) == true }.map { it.id }.toSet() }
            if (nowClosed != null) {
                if (closed != null && (nowClosed - closed!!).isNotEmpty()) emit(SoundEvent.DEBT_CLOSED)
                closed = nowClosed
            }
            if (nowReached != null) {
                if (reached != null && (nowReached - reached!!).isNotEmpty()) emit(SoundEvent.GOAL_REACHED)
                reached = nowReached
            }
        }
    }
}
