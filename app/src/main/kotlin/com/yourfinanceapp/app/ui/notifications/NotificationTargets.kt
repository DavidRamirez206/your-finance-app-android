package com.yourfinanceapp.app.ui.notifications

import com.yourfinanceapp.app.notifications.domain.OpenedNotification
import com.yourfinanceapp.app.notifications.domain.PushAnswer
import com.yourfinanceapp.app.notifications.domain.PushHandler
import com.yourfinanceapp.app.notifications.domain.Reminders
import com.yourfinanceapp.app.ui.shell.PushTarget
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.ui.shell.Route
import java.time.LocalDate

/**
 * BR-NOT-004: where an inbox entry leads. [Target.Gone] when the record it is about no longer exists on the
 * device; [Target.Nowhere] when it is about something without a screen of its own (a chat, for now).
 */
sealed interface Target {
    data class Open(val route: Route) : Target
    data object Gone : Target
    data object Nowhere : Target
}

object NotificationTargets {
    suspend fun of(db: AppDatabase, type: String?, id: String?, social: Boolean = com.yourfinanceapp.app.core.Features.social): Target {
        if (type == null || id == null) return Target.Nowhere
        fun open(route: Route?) = route?.let { Target.Open(it) } ?: Target.Gone
        return when (type) {
            "account" -> open(db.ledger().account(id)?.let { Route.AccountDetail(id) })
            "occurrence" -> open(db.plans().occurrence(id)?.let { Route.PlannedDetail(it.plannedPaymentId) })
            "planned_payment" -> open(db.plans().payment(id)?.let { Route.PlannedDetail(id) })
            "debt" -> open(db.debts().debt(id)?.let { Route.DebtDetail(id) })
            "budget" -> open(db.planning().budget(id)?.let { Route.EditBudget(id) })
            "goal" -> open(db.planning().goal(id)?.let { Route.EditGoal(id) })
            "list" -> open(db.shopping().list(id)?.let { Route.ShoppingListDetail(id) })
            "transaction" -> Target.Open(Route.Warranties)
            // FR-NOT-011: the transactions of the week that the summary tells.
            Reminders.WEEK -> open(runCatching { LocalDate.parse(id) }.getOrNull()?.let { Route.WeekHistory(it.toString()) })
            // The shares to answer and the debts a split made are in Debts; a linked debt too.
            // DEC-214: without social features their notifications open nothing.
            "split", "challenge", "friend_request", "invitation", "group", "shared_plan" -> if (!social) Target.Nowhere else socialTarget(db, type, id)
            "debt_link" -> Target.Open(Route.Debts)
            else -> Target.Nowhere
        }
    }

    /**
     * FR-NOT-004: the screen of a touched notification: by its inbox entry, [opened], or by what the push itself
     * said when the entry is not here yet. An answer chosen on it opens its question (BR-NOT-009). Null opens nothing.
     */
    suspend fun follow(db: AppDatabase, opened: OpenedNotification?, pushed: PushTarget?): Route? {
        if (pushed?.type == PushHandler.OCCURRENCE && pushed.answer != null) {
            db.plans().occurrence(pushed.id)?.let { return Route.PlannedDetail(it.plannedPaymentId, it.id, skip = pushed.answer == PushAnswer.SKIP) }
        }
        val type = opened?.targetType ?: pushed?.type
        val id = opened?.targetId ?: pushed?.id
        if (opened == null && type == null) return null
        return (of(db, type, id) as? Target.Open)?.route ?: Route.Notifications
    }

    private suspend fun socialTarget(db: AppDatabase, type: String, id: String): Target {
        return when (type) {
            "split" -> Target.Open(Route.Debts)
            "challenge" -> Target.Open(Route.Challenges)
            "group" -> if (db.groups().group(id) != null) Target.Open(Route.GroupDetail(id)) else Target.Gone
            "shared_plan" -> if (db.plans().payment(id) != null) Target.Open(Route.PlannedDetail(id)) else Target.Gone
            // A request answered or cancelled meanwhile still leads to the friends, where its outcome shows.
            "friend_request" -> Target.Open(Route.GroupSharing)
            "invitation" -> Target.Open(if (db.sharing().invitation(id)?.kind == "challenge") Route.Challenges else Route.GroupSharing)
            else -> Target.Nowhere
        }
    }
}
