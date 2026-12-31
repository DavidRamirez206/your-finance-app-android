package com.yourfinanceapp.app.notifications

import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.notifications.domain.LocalPush
import com.yourfinanceapp.app.notifications.domain.Notice
import com.yourfinanceapp.app.notifications.domain.NoticeBoard
import com.yourfinanceapp.app.notifications.domain.NotificationUseCases
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.notification.NotificationKeys
import com.yourfinanceapp.rules.planned.RecurrenceSpec
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking

/** Base of the tests of what the phone raises by itself (ADR-0044): the user "me" in Bogotá, and a phone whose notifications are played. */
abstract class NoticeTest : SharedThingsTest() {
    protected val zone: ZoneId = ZoneId.of("America/Bogota")
    protected val planned by lazy { PlannedPaymentUseCases(db, Outbox(db.outbox()), clock, transactions) }
    protected val settings by lazy { NotificationUseCases(db, Outbox(db.outbox()), clock) }

    /** FR-NOT-008: whether the phone lets the app notify. */
    protected var allowed = true

    /** Each notification shown, in order, and the ones that are still there. */
    protected val told = mutableListOf<Notice>()
    protected val shade = linkedMapOf<String, Notice>()

    private val phone = object : LocalPush {
        override fun show(notice: Notice): Boolean {
            if (allowed) { told += notice; shade[notice.id] = notice }
            return allowed
        }
        override fun withdraw(id: String) { shade.remove(id) }
        override fun clearAll() = shade.clear()
    }
    protected val board by lazy { NoticeBoard(db, phone, { deviceNow.toEpochMilli() }, { zone }) }

    /** The clock of the phone goes to this local time. */
    protected fun at(local: String) { deviceNow = moment(local) }

    protected fun moment(local: String): Instant = LocalDateTime.parse(local).atZone(zone).toInstant()

    protected fun idOf(key: String): String = NotificationKeys.idOf("me", key)

    /** A payment of 1.500.000 that is due on [date], created as the user does it. */
    protected fun plan(
        date: String, vararg reminders: String, name: String = "Rent", account: String = account("Checking"), at: String? = null,
        type: TransactionType = TransactionType.EXPENSE, recurrence: RecurrenceSpec? = null,
    ): String = runBlocking {
        ok(
            planned.create(
                PlannedPaymentInput(
                    type = type, name = name, categoryId = if (type == TransactionType.INCOME) salary else groceries, accountId = account, amountMinor = 150_000_000, currency = "COP",
                    paymentMethod = PaymentMethod.BANK_TRANSFER, paymentDate = LocalDate.parse(date), recurrence = recurrence, reminders = reminders.toList(), remindAt = at?.let(LocalTime::parse),
                ),
            ),
        )
    }

    protected fun occurrence(plan: String, index: Int = 0): String = runBlocking { db.plans().occurrencesOf(plan)[index].id }

    protected fun inbox() = runBlocking { db.notifications().inbox() }
}
