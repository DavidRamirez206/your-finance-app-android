package com.yourfinanceapp.app.notifications.domain

import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.OccurrenceEntity
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.rules.debt.Debts
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.money.NumberFormat
import com.yourfinanceapp.rules.notification.NotificationKeys
import com.yourfinanceapp.rules.notification.NotificationText
import com.yourfinanceapp.rules.notification.NotificationTexts
import com.yourfinanceapp.rules.notification.NotificationType
import com.yourfinanceapp.rules.notification.PlannedReminders
import com.yourfinanceapp.rules.notification.Reader
import com.yourfinanceapp.rules.notification.ReminderTimes
import com.yourfinanceapp.rules.notification.ReminderWindow
import com.yourfinanceapp.rules.notification.UsageReminder
import com.yourfinanceapp.rules.statistics.OccurrenceState
import com.yourfinanceapp.rules.warranty.Warranties
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The phone's alarm for the next reminder; null when nothing is coming. */
fun interface ReminderAlarm {
    fun set(at: Instant?)
}

/** What a notification of this phone needs of its user: who they are, how they read and the symbols of their currencies. */
class NoticeWriter(private val db: AppDatabase) {
    suspend fun reader(): Reader = db.preferences().get().let { p ->
        Reader(p?.language ?: "en", p?.hideAmounts == true, NumberFormat.entries.firstOrNull { it.code == p?.numberFormat } ?: NumberFormat.COMMA_DOT)
    }

    /** BR-SET-002: the amount as it is said, or null while amounts are hidden. */
    suspend fun money(reader: Reader, minor: Long, currency: String): String? =
        reader.money(minor, db.currencies().currency(currency)?.symbol?.ifBlank { null } ?: currency, currency)

    /** BR-NOT-010: with the identity of its [key], the same the server gives it. */
    suspend fun notice(
        type: NotificationType, key: String, text: NotificationText, at: Instant, targetType: String? = null, targetId: String? = null, answers: List<PushAnswer> = emptyList(),
    ) = Notice(NotificationKeys.idOf(db.profile().myId(), key), type.code, text.title, text.body, targetType, targetId, answers, at.toEpochMilli())
}

/**
 * ADR-0044: the scheduled notifications (BR-NOT-006) that the phone raises by itself, with or without a connection: what
 * the server sends at the same moment, from what this phone knows, so also what was not uploaded yet. Nothing runs between
 * two of them: there is one alarm, for the next one, and it is set again when what it depends on changes.
 */
class Reminders(
    private val db: AppDatabase,
    private val board: NoticeBoard,
    private val alarm: ReminderAlarm,
    /** What the user puts in a shared fixed expense (BR-PLN-015); null when they have no part in it. */
    private val shareOf: suspend (planId: String) -> Long?,
    /** False while the session ended: nothing of an account is told until its user is back (FR-AUT-016). */
    private val active: () -> Boolean = { true },
    private val now: () -> Instant = Instant::now,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val one = Mutex()
    private val writer = NoticeWriter(db)

    /** When something reminds, and what it says on that day; null when by then there is nothing to say. [lasting]: it is still true another day. */
    private class Moment(val at: Instant, val lasting: Boolean = false, val notice: suspend (day: LocalDate) -> Notice?)

    /** What every reminder is made with this time. */
    private class Now(val me: String, val reader: Reader, val window: ReminderWindow) {
        val today: LocalDate = window.dayOf(window.now)
        val zone: ZoneId = window.zone
    }

    /**
     * Raises what came due since the last time and sets the alarm of the next one. The first time ever nothing was due: it
     * only sets the alarm. A clock set back starts again from it, and what already came does not come again (BR-NOT-010).
     */
    suspend fun refresh() = one.withLock {
        val me = db.profile().myId()
        if (me.isEmpty() || !active()) return@withLock alarm.set(null)
        val now = now()
        val until = db.notices().state()?.remindedUntil?.let(Instant::ofEpochMilli)?.coerceAtMost(now) ?: now
        val context = Now(me, writer.reader(), ReminderWindow(until, now, zone()))
        val moments = NotificationType.entries.filter { it.scheduled }.flatMap { type -> guardedSuspend("reminders ${type.code}", emptyList()) { of(type, context) } }
        val due = moments.filter { if (it.lasting) context.window.passed(it.at) else it.at in context.window }.sortedBy { it.at }
        for (moment in due) guardedSuspend("reminder", Unit) { moment.notice(context.window.dayOf(moment.at))?.let { board.raise(it) } }
        db.notices().remindedUntil(now.toEpochMilli())
        board.withdrawSettled()
        board.forgetOld()
        alarm.set(moments.map { it.at }.filter { it > now }.minOrNull())
    }

    /** BR-NOT-002, BR-NOT-005: those of a type that is on, at the time the user chose for it. */
    private suspend fun of(type: NotificationType, now: Now): List<Moment> {
        val chosen = db.notifications().preference(type.code)
        if (chosen?.enabled == false) return emptyList()
        val time = chosen?.reminderTime?.let(LocalTime::parse) ?: type.defaultTime ?: return emptyList()
        return when (type) {
            NotificationType.PLANNED_PAYMENTS -> planned(time, now) + shares(time, now)
            NotificationType.DEBTS -> overdue(time, now)
            NotificationType.WARRANTIES -> warranties(time, chosen?.reminderDays?.split(',')?.map { it.trim().toInt() } ?: Warranties.DEFAULT_REMINDER_DAYS, now)
            NotificationType.USAGE_REMINDER -> usage(time, now)
            else -> emptyList()
        }
    }

    /** FR-PLN-006: each pending date, at the time of its planned payment or at the one of the type (DEC-311). */
    private suspend fun planned(typeTime: LocalTime, now: Now): List<Moment> {
        val payments = db.plans().payments().associateBy { it.id }
        return db.plans().pendingBetween(now.today.minusDays(1).toString(), FAR).flatMap { occurrence ->
            val payment = payments[occurrence.plannedPaymentId] ?: return@flatMap emptyList()
            // A shared fixed expense reaches each member at the time of their own type (DEC-145).
            val time = payment.remindAt?.takeIf { payment.split == null }?.let(LocalTime::parse) ?: typeTime
            PlannedReminders.moments(
                PlannedReminders.stored(payment.reminders, payment.reminder), LocalDate.parse(occurrence.dueDate), OccurrenceState.PENDING, time, now.zone,
                payment.remindSetAt?.let(Instant::ofEpochMilli),
            ).map { at -> Moment(at) { day -> plannedNotice(occurrence, payment, day, at, now) } }
        }
    }

    private suspend fun plannedNotice(occurrence: OccurrenceEntity, payment: PlannedPaymentEntity, day: LocalDate, at: Instant, now: Now): Notice {
        val type = TransactionType.fromCode(payment.type)
        val amount = writer.money(now.reader, occurrence.installmentMinor ?: payment.amountMinor, payment.currency)
        return writer.notice(
            NotificationType.PLANNED_PAYMENTS, NotificationKeys.planned(day, occurrence.id),
            NotificationTexts.plannedReminder(now.reader, payment.name, amount, LocalDate.parse(occurrence.dueDate), type, day, occurrence.id),
            at, PushHandler.OCCURRENCE, occurrence.id, PushAnswer.of(type, shared = payment.split != null),
        )
    }

    /** FR-PLN-010, DEC-144: on its date, the share of a shared fixed expense that the user has not confirmed. */
    private suspend fun shares(time: LocalTime, now: Now): List<Moment> =
        db.sharedPlans().unconfirmed(now.me, now.today.minusDays(1).toString()).map { occurrence ->
            val at = ReminderTimes.momentOf(LocalDate.parse(occurrence.dueDate), time, now.zone)
            Moment(at) { day ->
                val plan = db.plans().payment(occurrence.plannedPaymentId)
                val share = plan?.let { shareOf(it.id) }
                if (share == null) null else writer.notice(
                    NotificationType.PLANNED_PAYMENTS, NotificationKeys.share(day, occurrence.id),
                    NotificationTexts.shareReminder(now.reader, plan.name, writer.money(now.reader, share, plan.currency)), at, PushHandler.OCCURRENCE, occurrence.id,
                )
            }
        }

    /** FR-DBT-008: once for each due date that passed; it is still overdue another day. */
    private suspend fun overdue(time: LocalTime, now: Now): List<Moment> = db.debts().active().mapNotNull { debt ->
        val dueDate = debt.dueDate?.let(LocalDate::parse) ?: return@mapNotNull null
        val at = Debts.overdueMoment(dueDate, Instant.ofEpochMilli(debt.createdAt), time, now.zone)
        Moment(at, lasting = true) {
            val person = db.counterparties().counterparty(debt.counterpartyId)?.let { "${it.firstName} ${it.lastName}".trim() }.orEmpty()
            writer.notice(
                NotificationType.DEBTS, NotificationKeys.overdue(dueDate, debt.id),
                NotificationTexts.overdueDebt(now.reader, person, writer.money(now.reader, debt.outstandingMinor, debt.currency), dueDate, lent = debt.kind == LENT), at, DEBT, debt.id,
            )
        }
    }

    /** FR-WAR-003, DEC-204: each reminder the user chose of each warranty; it is still true while it is active. */
    private suspend fun warranties(time: LocalTime, days: List<Int>, now: Now): List<Moment> = db.ledger().warranties().flatMap { expense ->
        val bought = Instant.ofEpochMilli(expense.happenedAt).atZone(ZoneId.of(expense.recordedZone)).toLocalDate()
        val expiry = Warranties.expiryDate(bought, expense.warrantyMonths!!)
        Warranties.reminders(expiry, days, Instant.ofEpochMilli(expense.warrantySetAt ?: expense.recordedAt), time, now.zone).map { reminder ->
            Moment(reminder.moment, lasting = true) {
                if (!Warranties.isActive(expiry, now.today)) null else writer.notice(
                    NotificationType.WARRANTIES, NotificationKeys.warranty(expiry, expense.id, reminder.daysBefore),
                    NotificationTexts.warrantyReminder(now.reader, expense.warrantyProduct ?: expense.note, expiry, now.today), reminder.moment, TRANSACTION, expense.id,
                )
            }
        }
    }

    /** BR-NOT-003: on a day in which the user recorded nothing. */
    private suspend fun usage(time: LocalTime, now: Now): List<Moment> =
        (now.window.days + now.today.plusDays(1)).filter { UsageReminder.due(recordedOn(it, now.zone), sentToday = false) }.map { date ->
            val at = ReminderTimes.momentOf(date, time, now.zone)
            Moment(at) { day -> writer.notice(NotificationType.USAGE_REMINDER, NotificationKeys.usage(day), NotificationTexts.usageReminder(now.reader, day), at) }
        }

    private suspend fun recordedOn(day: LocalDate, zone: ZoneId): Int =
        db.ledger().recordedBetween(day.atStartOfDay(zone).toInstant().toEpochMilli(), day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())

    private companion object {
        /** After every date a planned payment can have. */
        const val FAR = "9999-12-31"
        const val LENT = "lent"
        const val DEBT = "debt"
        const val TRANSACTION = "transaction"
    }
}
