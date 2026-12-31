package com.yourfinanceapp.app.notifications.domain

import androidx.room.withTransaction
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.NotificationEntity
import com.yourfinanceapp.app.core.db.RaisedNotificationEntity
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.notification.Delivery
import com.yourfinanceapp.rules.notification.NotificationType
import com.yourfinanceapp.rules.statistics.OccurrenceState
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** BR-NOT-009: what a reminder of a planned payment can be answered with, from the notification itself. */
enum class PushAnswer(val code: String) {
    PAY("pay"), RECEIVE("receive"), SKIP("skip");

    companion object {
        fun listOf(codes: String?): List<PushAnswer> = codes?.split(',')?.mapNotNull { code -> entries.firstOrNull { it.code == code.trim() } }?.distinct().orEmpty()

        /** An occurrence of the user alone is paid, or received, or skipped; a shared one is answered in the app. */
        fun of(type: TransactionType, shared: Boolean): List<PushAnswer> = when {
            shared -> emptyList()
            type == TransactionType.INCOME -> listOf(RECEIVE, SKIP)
            else -> listOf(PAY, SKIP)
        }
    }
}

/** One notification: what it says, what it is about and what it can be answered with. */
data class Notice(
    val id: String,
    /** The code of its type (BR-NOT-001); one the app does not know is shown all the same. */
    val type: String,
    val title: String,
    val body: String,
    val targetType: String? = null,
    val targetId: String? = null,
    val answers: List<PushAnswer> = emptyList(),
    /** When what it tells happened (UTC milliseconds). */
    val at: Long = System.currentTimeMillis(),
)

/** An amount stays with its symbol, and a number with its percent sign, when the text needs another line. */
fun String.unbroken(): String = replace(BREAKS, "\u00A0")
private val BREAKS = Regex("""(?<=\p{Sc}) (?=\d)|(?<=\d) (?=%)""")

/** Shows a notification on this device. */
fun interface LocalPush {
    /** False when the phone does not let the app show it (FR-NOT-008). */
    fun show(notice: Notice): Boolean

    /** What it told is no longer true: it leaves the notifications the phone shows. */
    fun withdraw(id: String) = Unit

    /** DEC-159: removes every notification this app shows. */
    fun clearAll() = Unit
}

/**
 * Every notification of this phone goes through here: what the phone raises by itself and what the server sends
 * (ADR-0044). Both write the same entry in the inbox, with the same id, and it is shown once (BR-NOT-010): whichever
 * comes second finds it already there.
 */
class NoticeBoard(
    private val db: AppDatabase,
    private val push: LocalPush,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val one = Mutex()

    /**
     * Writes [notice] in the inbox and shows it, unless its type is off (BR-NOT-002), it already came, or what it asks was
     * answered on this phone meanwhile. True when it is new here.
     */
    suspend fun raise(notice: Notice): Boolean = one.withLock {
        val fresh = db.withTransaction {
            if (!wanted(notice.type) || db.notices().raised(notice.id) != null || answered(notice)) return@withTransaction false
            // The download may have brought it before anything showed it.
            val here = db.notifications().notification(notice.id)
            if (here == null) {
                db.notifications().upsert(
                    NotificationEntity(
                        id = notice.id, type = notice.type, title = notice.title, body = notice.body, targetType = notice.targetType, targetId = notice.targetId,
                        createdAt = notice.at,
                    ),
                )
            }
            db.notices().raise(RaisedNotificationEntity(notice.id, now(), shown = here?.read == true))
            here?.read != true
        }
        if (fresh) show(notice)
        fresh
    }

    /** FR-NOT-008: what came today while the phone did not let the app show it, now that it does. */
    suspend fun showWaiting() = one.withLock {
        for (entry in db.notices().waiting(startOfToday())) {
            show(
                Notice(
                    entry.id, entry.type, entry.title, entry.body, entry.targetType, entry.targetId,
                    answers = entry.targetId?.takeIf { entry.targetType == PushHandler.OCCURRENCE }?.let { answersTo(it) }.orEmpty(), at = entry.createdAt,
                ),
            )
        }
    }

    /**
     * BR-NOT-013: the reminder [id] of the payment [occurrenceId] leaves the notifications of the phone and comes again
     * [POSTPONED_MS] later ([Reminders] brings it). Answers when, or null when the phone could not note it: then it stays there.
     */
    suspend fun postpone(id: String, occurrenceId: String): Long? = one.withLock {
        guardedSuspend("postpone notification", null) {
            val at = now() + POSTPONED_MS
            db.withTransaction {
                val raised = db.notices().raised(id) ?: RaisedNotificationEntity(id, now(), shown = true)
                db.notices().raise(raised.copy(shown = true, againAt = at, occurrenceId = occurrenceId))
                push.withdraw(id)
            }
            at
        }
    }

    /** BR-NOT-013: a postponed one, as it is said now, unless its type was turned off meanwhile. The inbox keeps the entry it had. */
    suspend fun again(notice: Notice) = one.withLock {
        when {
            !wanted(notice.type) -> db.notices().notAgain(notice.id)
            push.show(notice) -> { db.notices().cameAgain(notice.id, now()); replaceEarlier(notice) }
            else -> db.notices().held(notice.id)
        }
    }

    /** What was told and is no longer true leaves the phone's notifications: a payment made or skipped, a debt paid. */
    suspend fun withdrawSettled() = one.withLock { db.notices().settled(startOfToday() - DAY_MS).forEach(push::withdraw) }

    /** What nobody can raise again is forgotten: every notification is raised within days of its fact. */
    suspend fun forgetOld() = db.notices().forget(now() - KEPT_DAYS * DAY_MS)

    private suspend fun show(notice: Notice) {
        if (!push.show(notice)) return
        db.notices().markShown(notice.id)
        replaceEarlier(notice)
    }

    /** BR-NOT-014: the earlier one about the same thing leaves the phone's notifications: "due today" is not true the day after. */
    private suspend fun replaceEarlier(notice: Notice) {
        val earlier = when {
            notice.type in ONE_OF_ITS_TYPE -> db.notices().shownBefore(notice.id, notice.type)
            notice.targetId != null && ONE_ABOUT_EACH[notice.type] == notice.targetType -> db.notices().shownBefore(notice.id, notice.type, notice.targetId)
            else -> return
        }
        earlier.forEach(push::withdraw)
    }

    private suspend fun wanted(type: String): Boolean {
        val known = NotificationType.entries.firstOrNull { it.code == type } ?: return true
        return Delivery.shouldDeliver(db.notifications().preference(type)?.enabled ?: known.enabledByDefault)
    }

    private suspend fun answered(notice: Notice): Boolean =
        notice.answers.isNotEmpty() && notice.targetId?.let { db.plans().occurrence(it) }?.let { it.state != OccurrenceState.PENDING.code } == true

    private suspend fun answersTo(occurrenceId: String): List<PushAnswer> {
        val occurrence = db.plans().occurrence(occurrenceId)?.takeIf { it.state == OccurrenceState.PENDING.code } ?: return emptyList()
        val payment = db.plans().payment(occurrence.plannedPaymentId) ?: return emptyList()
        return PushAnswer.of(TransactionType.fromCode(payment.type), shared = payment.split != null)
    }

    private fun startOfToday(): Long = Instant.ofEpochMilli(now()).atZone(zone()).toLocalDate().atStartOfDay(zone()).toInstant().toEpochMilli()

    companion object {
        /** BR-NOT-013. */
        const val POSTPONED_MS = 2 * 3_600_000L
        private const val DAY_MS = 86_400_000L
        private const val KEPT_DAYS = 60

        /** BR-NOT-014: what tells how something stands, with what it is about. Of the others, each one tells something that happened. */
        private val ONE_ABOUT_EACH = mapOf(
            NotificationType.PLANNED_PAYMENTS.code to PushHandler.OCCURRENCE, NotificationType.WARRANTIES.code to "transaction",
            NotificationType.ACCOUNTS.code to "account", NotificationType.BUDGETS.code to "budget", NotificationType.GOALS.code to "goal",
        )
        private val ONE_OF_ITS_TYPE = setOf(NotificationType.USAGE_REMINDER.code, NotificationType.WEEKLY_SUMMARY.code)
    }
}
