package com.yourfinanceapp.app.core.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction

/** BR-NOT-010: a notification this phone already raised or received, by itself or from the server: it is never shown twice. */
@Entity(tableName = "raised_notification")
data class RaisedNotificationEntity(
    @PrimaryKey val id: String,
    val raisedAt: Long,
    /** False while the phone did not let the app show it (FR-NOT-008). */
    val shown: Boolean,
    /** The user cleared the inbox with it in: a later download does not bring it back (FR-NOT-007). */
    val cleared: Boolean = false,
    /** The user postponed it: when it comes again (BR-NOT-013). */
    val againAt: Long? = null,
    /** The payment that a postponed one asks for. */
    val occurrenceId: String? = null,
)

/**
 * ADR-0044: an alert whose condition is true now, by its [key]: the kind, the item and, for a budget, its period. It
 * notifies when it becomes true, and again only after it was false (BR-NOT-006); a goal, only the first time (FR-GOL-006).
 */
@Entity(tableName = "fired_alert")
data class FiredAlertEntity(@PrimaryKey val key: String)

/** ADR-0044: until when this phone looked for what to raise; one row. */
@Entity(tableName = "notice_state")
data class NoticeStateEntity(
    @PrimaryKey val id: Int = 0,
    /** The last moment whose reminders were raised (UTC milliseconds); null before the first time. */
    val remindedUntil: Long? = null,
    /** The position in the outbox of the last change whose alerts were looked at; null before the first time. */
    val alertedUntil: Long? = null,
)

/** What the notification n tells is over: a payment that is not pending any more (a shared one, each member answers in the app) or a debt that is not owed. */
private const val SETTLED = """((n.type = 'planned_payments' and n.targetType = 'occurrence' and not exists
    (select 1 from occurrence o join planned_payment p on p.id = o.plannedPaymentId where o.id = n.targetId and (o.state = 'pending' or p.split is not null)))
    or (n.type = 'debts' and n.targetType = 'debt' and not exists (select 1 from debt d where d.id = n.targetId and d.status = 'active')))"""

/** The memory of the notifications that this phone raises (ADR-0044). */
@Dao
interface NoticeDao {
    @Query("select * from raised_notification where id = :id") suspend fun raised(id: String): RaisedNotificationEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun raise(notification: RaisedNotificationEntity)
    @Query("update raised_notification set shown = 1 where id = :id") suspend fun markShown(id: String)

    /** What is in the inbox, unread, still true and never shown since [since]: the phone did not let the app show it then. */
    @Query("select n.* from notification n join raised_notification r on r.id = n.id where not r.shown and r.againAt is null and not n.read and r.raisedAt >= :since and not $SETTLED order by r.raisedAt, n.id")
    suspend fun waiting(since: Long): List<NotificationEntity>

    /** What was shown since [since] and is no longer true. */
    @Query("select n.id from notification n join raised_notification r on r.id = n.id where r.shown and r.raisedAt >= :since and $SETTLED")
    suspend fun settled(since: Long): List<String>

    /** The last ones of this [type] that were shown before [id], about [targetId] when it is given. A few are enough: each one took out the one before it. */
    @Query("""select n.id from notification n join raised_notification r on r.id = n.id
        where r.shown and n.id <> :id and n.type = :type and (:targetId is null or n.targetId = :targetId) order by r.raisedAt desc limit 5""")
    suspend fun shownBefore(id: String, type: String, targetId: String? = null): List<String>
    @Query("update raised_notification set cleared = 1 where not cleared") suspend fun clear()

    /** BR-NOT-013: what the user postponed, the next one first. */
    @Query("select * from raised_notification where againAt is not null order by againAt, id") suspend fun postponed(): List<RaisedNotificationEntity>

    /** It came again at [at]. */
    @Query("update raised_notification set againAt = null, shown = 1, raisedAt = :at where id = :id") suspend fun cameAgain(id: String, at: Long)

    /** The phone did not let the app show it when it had to come again: it waits for that. */
    @Query("update raised_notification set shown = 0 where id = :id") suspend fun held(id: String)

    /** What it asks was answered meanwhile, or there was nobody to ask. */
    @Query("update raised_notification set againAt = null where id = :id") suspend fun notAgain(id: String)

    /** After [before] nobody raises it again: the server keeps nothing older either (BR-NOT-010). */
    @Query("delete from raised_notification where raisedAt < :before") suspend fun forget(before: Long)

    @Query("select `key` from fired_alert") suspend fun fired(): List<String>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun fire(alerts: List<FiredAlertEntity>)
    @Query("delete from fired_alert where `key` in (:keys)") suspend fun rearm(keys: List<String>)

    @Query("select * from notice_state where id = 0") suspend fun state(): NoticeStateEntity?
    @Query("insert or ignore into notice_state (id) values (0)") suspend fun begin()
    @Query("update notice_state set remindedUntil = :until where id = 0") suspend fun setRemindedUntil(until: Long)
    @Query("update notice_state set alertedUntil = :until where id = 0") suspend fun setAlertedUntil(until: Long)

    // Each on its own: the reminders and the alerts are looked at in turns of their own.
    @Transaction
    suspend fun remindedUntil(until: Long) {
        begin(); setRemindedUntil(until)
    }

    /** The alerts whose condition is no longer true may notify again, the new ones are told, and both are of the changes until [until]. */
    @Transaction
    suspend fun alerted(rearmed: List<String>, fired: List<FiredAlertEntity>, until: Long) {
        begin(); rearm(rearmed); fire(fired); setAlertedUntil(until)
    }
}
