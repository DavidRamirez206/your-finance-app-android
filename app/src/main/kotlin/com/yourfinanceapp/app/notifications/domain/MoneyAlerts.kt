package com.yourfinanceapp.app.notifications.domain

import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.FiredAlertEntity
import com.yourfinanceapp.app.core.db.pocketedByAccount
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.rules.goal.GoalProgress
import com.yourfinanceapp.rules.goal.Goals
import com.yourfinanceapp.rules.ledger.AccountLimits
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.notification.AlertKind
import com.yourfinanceapp.rules.notification.AlertedBy
import com.yourfinanceapp.rules.notification.BalanceAlerts
import com.yourfinanceapp.rules.notification.NotificationKeys
import com.yourfinanceapp.rules.notification.NotificationTexts
import com.yourfinanceapp.rules.notification.NotificationType
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Where a budget with an alert stands in its current period (BR-BUD-008). */
data class BudgetStanding(val id: String, val name: String, val periodStart: LocalDate, val atRisk: Boolean, val exceeded: Boolean, val tendencyAlert: Boolean, val exceededAlert: Boolean)

/**
 * ADR-0044: the alerts of the user's money that the phone raises by itself, with or without a connection: the minimum and
 * maximum balance of an account (BR-ACC-006, BR-ACC-007), a budget at risk or exceeded (FR-BUD-006, FR-BUD-007) and a goal
 * that got to its half or was reached (FR-GOL-006). It compares what is true now with what was true the last time. What a
 * change of the user made here
 * has just made true is told with the identity of that change, the same the server gives it (BR-NOT-010). What became true
 * without one, because it was downloaded or because the day changed, is only noted: the server tells it.
 */
class MoneyAlerts(
    private val db: AppDatabase,
    private val board: NoticeBoard,
    /** The user's budgets that have an alert on. */
    private val budgets: suspend () -> List<BudgetStanding>,
    /** What a goal has of what it needs; null when it is gone. */
    private val progress: suspend (goalId: String) -> GoalProgress?,
    private val active: () -> Boolean = { true },
    private val now: () -> Instant = Instant::now,
) {
    private val one = Mutex()
    private val writer = NoticeWriter(db)

    /** An alert whose condition is true, and what it says when the change [command] made it so. */
    private class Alert(val by: Set<String>, val notice: suspend (command: String) -> Notice)

    suspend fun look() = one.withLock {
        if (db.profile().myId().isEmpty() || !active()) return@withLock
        for (attempt in 1..TRIES) {
            val queued = db.outbox().all()
            val holding = holding()
            // A change saved meanwhile may be in what was read and not in the queue, or the other way round: again.
            if (db.outbox().all().lastOrNull()?.position != queued.lastOrNull()?.position && attempt < TRIES) continue
            tell(holding, queued.map { it.position to (it.type to it.commandId) })
            return@withLock
        }
    }

    private suspend fun tell(holding: Map<String, Alert>, queued: List<Pair<Long, Pair<String, String>>>) {
        val until = db.notices().state()?.alertedUntil
        val before = db.notices().fired().toSet()
        // The first time there is nothing to compare with: it only notes where everything stands.
        val changes = if (until == null) emptyList() else queued.filter { it.first > until }.map { it.second }
        for ((key, alert) in holding) {
            if (key in before) continue
            val command = changes.lastOrNull { (type, _) -> type in alert.by }?.second ?: continue
            guardedSuspend("alert", Unit) { board.raise(alert.notice(command)) }
        }
        val over = before.filter { it !in holding && !it.startsWith(GOAL) }
        db.notices().alerted(over, holding.keys.filter { it !in before }.map(::FiredAlertEntity), maxOf(until ?: 0, queued.lastOrNull()?.first ?: 0))
    }

    private suspend fun holding(): Map<String, Alert> = balances() + budgetAlerts() + goals()

    /** Of the user's own accounts. A joint account changes online: the server tells its members (BR-ACC-020). */
    private suspend fun balances(): Map<String, Alert> = buildMap {
        val inPockets = db.pockets().pocketedByAccount()
        for (account in db.planning().accounts()) {
            if (account.ownerId != null) continue
            for ((kind, threshold) in thresholds(account)) {
                val limits = AccountLimits(AccountType.fromCode(account.type), account.creditLimitMinor, inPockets[account.id] ?: 0)
                if (threshold == null || !BalanceAlerts.offered(kind, limits.type)) continue
                val watched = BalanceAlerts.watchedMinor(kind, limits, account.balanceMinor)
                if (!BalanceAlerts.evaluate(kind, enabled = true, thresholdMinor = threshold, watchedMinor = watched, armed = true).notify) continue
                put("$BALANCE${kind.code}:${account.id}", Alert(AlertedBy.BALANCE) { command -> balanceNotice(kind, account, limits, watched, command) })
            }
        }
    }

    private fun thresholds(account: AccountEntity): Map<AlertKind, Long?> = mapOf(
        AlertKind.MINIMUM to account.minAlertThresholdMinor.takeIf { account.minAlertEnabled },
        AlertKind.MAXIMUM to account.maxAlertThresholdMinor.takeIf { account.maxAlertEnabled },
    )

    private suspend fun balanceNotice(kind: AlertKind, account: AccountEntity, limits: AccountLimits, watched: Long, command: String): Notice {
        val reader = writer.reader()
        val amount = writer.money(reader, watched, account.currency)
        val text = when (kind) {
            AlertKind.MINIMUM -> NotificationTexts.minimumBalance(reader, account.name, amount, credit = limits.type == AccountType.CREDIT_CARD, pocketed = limits.pocketedMinor > 0)
            AlertKind.MAXIMUM -> NotificationTexts.maximumBalance(reader, account.name, amount)
        }
        return writer.notice(NotificationType.ACCOUNTS, NotificationKeys.balance(kind, account.id, command), text, now(), "account", account.id)
    }

    private suspend fun budgetAlerts(): Map<String, Alert> = buildMap {
        for (budget in budgets()) {
            fun alert(exceeded: Boolean) = Alert(AlertedBy.BUDGETS) { command ->
                writer.notice(
                    NotificationType.BUDGETS, NotificationKeys.budget(exceeded, budget.id, command), NotificationTexts.budgetAlert(writer.reader(), budget.name, exceeded), now(),
                    "budget", budget.id,
                )
            }
            if (budget.exceededAlert && budget.exceeded) put("${BUDGET}exceeded:${budget.id}:${budget.periodStart}", alert(exceeded = true))
            if (budget.tendencyAlert && budget.atRisk) put("${BUDGET}tendency:${budget.id}:${budget.periodStart}", alert(exceeded = false))
        }
    }

    /** Of the user's own goals; one of a joint account grows online. */
    private suspend fun goals(): Map<String, Alert> = buildMap {
        for (goal in db.planning().goals()) {
            val progress = if (goal.ownerId != null) null else progress(goal.id)
            if (progress == null || !Goals.hasHalf(goal.targetMinor, progress.savedMinor)) continue
            // BR-GOL-010: what reaches the target tells only that; its half is noted all the same, so it is not told later.
            put("${GOAL}half:${goal.id}", Alert(if (progress.reached) emptySet() else AlertedBy.GOAL_HALFWAY) { command ->
                writer.notice(NotificationType.GOALS, NotificationKeys.goalHalfway(goal.id, command), NotificationTexts.goalHalfway(writer.reader(), goal.name), now(), "goal", goal.id)
            })
            if (progress.reached) put("$GOAL${goal.id}", Alert(AlertedBy.GOALS) { command ->
                writer.notice(NotificationType.GOALS, NotificationKeys.goal(goal.id, command), NotificationTexts.goalReached(writer.reader(), goal.name), now(), "goal", goal.id)
            })
        }
    }

    private companion object {
        const val TRIES = 5
        const val BALANCE = "balance:"
        const val BUDGET = "budget:"
        const val GOAL = "goal:"
    }
}
