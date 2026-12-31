package com.yourfinanceapp.app.notifications.domain

import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.safely
import androidx.room.withTransaction
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.NotificationEntity
import com.yourfinanceapp.app.core.db.NotificationPreferenceEntity
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.notification.NotificationType
import com.yourfinanceapp.rules.notification.ReminderTimes
import java.time.LocalTime
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** What opening an inbox entry leads to; [targetExists] is false when that record was deleted meanwhile. */
data class OpenedNotification(val targetType: String?, val targetId: String?, val targetExists: Boolean)

/**
 * The inbox and the notification settings (FR-NOT-001 to FR-NOT-003), all usable without a connection:
 * each change is written here and uploaded through the outbox.
 */
class NotificationUseCases(private val db: AppDatabase, private val outbox: Outbox, private val clock: ServerClock) {
    /** FR-NOT-001: newest first. */
    fun inbox(): Flow<List<NotificationEntity>> = db.notifications().observeInbox()

    /** FR-NOT-002: the indicator is shown while this is above 0. */
    fun unreadCount(): Flow<Int> = db.notifications().observeUnreadCount()

    /** BR-NOT-004: opening an entry marks it read. Null when the entry no longer exists. */
    suspend fun open(id: String): OpenedNotification? = guardedSuspend("notifications.open", null) {
        val time = clock.now()
        return@guardedSuspend db.withTransaction {
            val entry = db.notifications().notification(id) ?: return@withTransaction null
            if (!entry.read) {
                db.notifications().markRead(id)
                // What only this phone tells is not on the server (BR-NOT-006, BR-NOT-012): nothing to upload.
                if (entry.type !in ONLY_HERE) outbox.enqueue("MarkNotificationsRead", id, buildJsonObject { putJsonArray("ids") { add(id) } }, time)
            }
            OpenedNotification(entry.targetType, entry.targetId, targetExists(entry))
        }
    }

    /** BR-NOT-004: "mark all as read". */
    suspend fun markAllRead() = guardedSuspend("notifications.markAllRead", Unit) {
        val time = clock.now()
        db.withTransaction {
            if (db.notifications().markAllRead() > 0) {
                outbox.enqueue("MarkNotificationsRead", ALL, buildJsonObject { put("all", true) }, time)
            }
        }
    }

    /**
     * FR-NOT-007 (DEC-212): clears the inbox here at once and uploads the moment of clearing; the server marks the
     * same entries cleared on every device. A notification created after that moment stays.
     */
    suspend fun clear() = guardedSuspend("notifications.clear", Unit) {
        val time = clock.now()
        db.withTransaction {
            db.notifications().clear(time.instant.toEpochMilli())
            db.notices().clear()
            outbox.enqueue(CLEAR, ALL, buildJsonObject { put("until", time.instant.toString()) }, time)
        }
    }

    /** FR-NOT-003: every type with its state and, for reminder types, its time. */
    fun preferences(): Flow<List<NotificationPreferenceEntity>> = db.notifications().observePreferences()

    suspend fun setEnabled(type: String, enabled: Boolean): RuleResult<Unit> = safely("notifications.setEnabled") {
        val known = NotificationType.entries.firstOrNull { it.code == type } ?: return RuleResult.rejected("BR-NOT-001", "unknown type")
        val time = clock.now()
        db.withTransaction {
            keep(known)
            db.notifications().setEnabled(type, enabled)
            outbox.enqueue("UpdateNotificationPreferences", PREFERENCES, buildJsonObject { putJsonObject("preferences") { put(type, enabled) } }, time)
        }
        return RuleResult.ok(Unit)
    }

    /** BR-NOT-006: only scheduled types have a time; BR-NOT-005: to the minute. */
    suspend fun setReminderTime(type: String, reminderTime: LocalTime): RuleResult<Unit> = safely("notifications.setReminderTime") {
        val known = NotificationType.entries.firstOrNull { it.code == type } ?: return RuleResult.rejected("BR-NOT-001", "unknown type")
        when (val checked = ReminderTimes.check(known, reminderTime)) {
            is RuleResult.Rejected -> return checked
            is RuleResult.Ok -> Unit
        }
        val text = reminderTime.toString().take(5)
        val time = clock.now()
        db.withTransaction {
            keep(known)
            db.notifications().setReminderTime(type, text)
            outbox.enqueue("UpdateNotificationPreferences", PREFERENCES, buildJsonObject { putJsonObject("reminderTimes") { put(type, text) } }, time)
        }
        return RuleResult.ok(Unit)
    }

    /** DEC-204: one to three warranty reminders, each equal to or fewer days than the one before. */
    suspend fun setWarrantyReminders(days: List<Int>): RuleResult<Unit> = safely("notifications.setWarrantyReminders") {
        val chosen = when (val checked = com.yourfinanceapp.rules.warranty.Warranties.checkReminderDays(days)) {
            is RuleResult.Rejected -> return checked
            is RuleResult.Ok -> checked.value
        }
        val type = NotificationType.WARRANTIES.code
        val time = clock.now()
        db.withTransaction {
            keep(NotificationType.WARRANTIES)
            db.notifications().setReminderDays(type, chosen.joinToString(","))
            outbox.enqueue("UpdateNotificationPreferences", PREFERENCES, buildJsonObject { putJsonObject("reminderDays") { putJsonArray(type) { chosen.forEach { add(it) } } } }, time)
        }
        return RuleResult.ok(Unit)
    }

    /** A choice made before the first download is kept on the defaults of its type. */
    private suspend fun keep(type: NotificationType) {
        if (db.notifications().preference(type.code) == null) db.notifications().savePreferences(listOf(defaultsOf(type)))
    }

    private suspend fun targetExists(entry: NotificationEntity): Boolean = when (entry.targetType) {
        UnsyncedNotifier.TARGET -> db.outbox().all().any { it.commandId == entry.targetId }
        else -> com.yourfinanceapp.app.ui.notifications.NotificationTargets.of(db, entry.targetType, entry.targetId) is com.yourfinanceapp.app.ui.notifications.Target.Open
    }

    companion object {
        /** BR-NOT-001, BR-NOT-005: what a type has until the user changes it. */
        fun defaultsOf(type: NotificationType) = NotificationPreferenceEntity(type.code, type.enabledByDefault, type.defaultTime?.toString(), type.ordinal)

        /** The types whose entries exist only on this phone. */
        private val ONLY_HERE = setOf(UnsyncedNotifier.TYPE.code, NotificationType.WEEKLY_SUMMARY.code)

        /** Outbox entity ids of the changes that are not about one entry. */
        const val ALL = "notifications"
        const val PREFERENCES = "notification-preferences"
        const val CLEAR = "ClearNotifications"
    }
}
