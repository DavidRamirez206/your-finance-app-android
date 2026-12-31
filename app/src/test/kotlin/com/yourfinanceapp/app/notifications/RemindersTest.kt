package com.yourfinanceapp.app.notifications

import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.upsert
import com.yourfinanceapp.app.core.db.PreferencesEntity
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.debts.domain.DebtUseCases
import com.yourfinanceapp.app.notifications.domain.PushAnswer
import com.yourfinanceapp.app.notifications.domain.Reminders
import com.yourfinanceapp.app.planned.domain.SharedPlanUseCases
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.notification.NotificationKeys
import com.yourfinanceapp.rules.planned.RecurrenceSpec
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test

/** The scheduled notifications that the phone raises by itself, without a connection (ADR-0044, BR-NOT-005, BR-NOT-006). It is March 10, 10:00, in Bogotá. */
class RemindersTest : NoticeTest() {
    private var alarm: Instant? = null
    private var signedIn = true
    private val plans by lazy { SharedPlanUseCases(db, online, planned) }
    private val debts by lazy { DebtUseCases(db, Outbox(db.outbox()), clock) }
    private val reminders by lazy {
        Reminders(db, board, { alarm = it }, { plan -> plans.shares(plan).firstOrNull { it.userId == "me" }?.amountMinor }, { signedIn }, { deviceNow }, { zone })
    }

    /** What the phone does when its alarm goes off or its data changes. */
    private fun look(local: String? = null) = runBlocking { local?.let(::at); reminders.refresh() }

    private fun next(): String? = alarm?.atZone(zone)?.toLocalDateTime()?.toString()

    private fun off(type: String) = runBlocking { ok(settings.setEnabled(type, false)) }

    /** Something recorded today, so the reminder of a day without transactions does not come. */
    private fun recorded(account: String = account("Pocket money", balance = 100_000_000), months: Int? = null, note: String? = null): String = runBlocking {
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 1_000_000, accountId = account, categoryId = groceries, note = note, warrantyMonths = months, paymentMethod = PaymentMethod.CASH)))
    }

    @Before
    fun user() {
        me()
        // The tests of the others look only at theirs; its own turns it on.
        off("usage_reminder")
    }

    @Test
    fun `AC-NOT-009-01 a payment reminds at its minute with nothing but the phone, and the alarm waits for the next one`() {
        val rent = plan("2026-03-12", "one_day", "same_day")
        val sent = outbox().size
        look()
        assertEquals("2026-03-11T09:00", next())
        look("2026-03-11T08:59:59")
        assertTrue(told.isEmpty())
        look("2026-03-11T09:00")
        val notice = told.single()
        assertEquals(idOf(NotificationKeys.planned(LocalDate.parse("2026-03-11"), occurrence(rent))), notice.id)
        assertTrue("Rent" in notice.title && "tomorrow" in notice.title, notice.title)
        assertTrue("$ 1,500,000" in notice.body, notice.body)
        assertEquals(listOf("planned_payments", "occurrence", occurrence(rent)), listOf(notice.type, notice.targetType, notice.targetId))
        assertEquals(listOf(PushAnswer.PAY, PushAnswer.SKIP), notice.answers)
        // The same entry stays in the inbox, unread, and nothing is uploaded for it.
        assertEquals(listOf(notice.id to false), inbox().map { it.id to it.read })
        assertEquals(sent, outbox().size)
        assertEquals("2026-03-12T09:00", next())
        // Looked at again it does not come twice.
        look()
        look("2026-03-11T09:00:30")
        assertEquals(1, told.size)
        look("2026-03-12T09:00")
        assertEquals(2, told.size)
        assertNull(next())
    }

    @Test
    fun `AC-PLN-006-07 its own time is the one of its reminders, and without it the one of the type, also after changing it`() {
        val checking = account("Checking", balance = 900_000_000)
        plan("2026-03-11", "same_day", name = "Gym", account = checking, at = "07:45")
        val rent = plan("2026-03-11", "same_day", account = checking)
        look()
        assertEquals("2026-03-11T07:45", next())
        look("2026-03-11T07:45")
        assertEquals("2026-03-11T09:00", next())
        runBlocking { ok(settings.setReminderTime("planned_payments", LocalTime.of(11, 20))) }
        look()
        assertEquals("2026-03-11T11:20", next())
        look("2026-03-11T11:20")
        assertEquals(listOf(true, false), told.map { "Gym" in it.title })
        assertEquals(occurrence(rent), told.last().targetId)
    }

    @Test
    fun `AC-PLN-006-06 a time that had passed when it was set does not come, that same day either`() {
        // It is 10:00: the reminder of today at 9:00 is not told, as an alarm set for an earlier time.
        look()
        plan("2026-03-10", "same_day")
        look("2026-03-10T10:01")
        assertTrue(told.isEmpty())
        assertNull(next())
        // At a later minute of the same day it does.
        plan("2026-03-10", "same_day", name = "Phone", account = account("Wallet"), at = "10:05")
        look()
        assertEquals("2026-03-10T10:05", next())
        look("2026-03-10T10:05")
        assertTrue("Phone" in told.single().title && "today" in told.single().title, told.single().title)
    }

    @Test
    fun `AC-NOT-009-04 a phone that was off tells what came that day when it is turned on, not what a day before said about today`() {
        val account = account("Checking")
        plan("2026-03-11", "same_day", name = "Water", account = account)
        plan("2026-03-12", "same_day", name = "Power", account = account)
        look()
        look("2026-03-12T14:00")
        assertEquals(1, told.size)
        assertTrue("Power" in told.single().title, told.single().title)
        // Its hour is the one it was for, although it was told later.
        assertEquals(moment("2026-03-12T09:00").toEpochMilli(), told.single().at)
    }

    @Test
    fun `AC-NOT-009-05 the first time nothing of the past comes, and a clock set back tells nothing twice`() {
        val account = account("Checking")
        at("2026-03-09T08:00")
        plan("2026-03-10", "same_day", name = "Water", account = account)
        look("2026-03-10T10:00")
        assertTrue(told.isEmpty())
        plan("2026-03-11", "same_day", name = "Power", account = account)
        look("2026-03-11T09:00")
        assertEquals(1, told.size)
        look("2026-03-11T08:00")
        assertEquals("2026-03-11T09:00", next())
        look("2026-03-11T09:00")
        assertEquals(1, told.size)
    }

    @Test
    fun `AC-NOT-009-06 a payment made or skipped is not reminded, and its reminder leaves the phone`() {
        val account = account("Checking", balance = 900_000_000)
        val water = plan("2026-03-11", "same_day", name = "Water", account = account)
        val power = plan("2026-03-11", "same_day", name = "Power", account = account)
        look()
        runBlocking { ok(planned.skip(occurrence(water))) }
        look("2026-03-11T09:00")
        assertEquals(listOf(occurrence(power)), told.map { it.targetId })
        assertEquals(1, shade.size)
        runBlocking { ok(planned.confirm(occurrence(power))) }
        look("2026-03-11T09:01")
        assertTrue(shade.isEmpty())
        // The entry stays in the inbox: it is what was told.
        assertEquals(1, inbox().size)
    }

    @Test
    fun `BR-NOT-002 a type that is off reminds nothing, and an income is answered as received`() {
        val salary = plan("2026-03-11", "same_day", name = "Salary", type = TransactionType.INCOME)
        look()
        off("planned_payments")
        look()
        assertNull(next())
        runBlocking { ok(settings.setEnabled("planned_payments", true)) }
        look("2026-03-11T09:00")
        assertEquals(occurrence(salary) to listOf(PushAnswer.RECEIVE, PushAnswer.SKIP), told.single().let { it.targetId to it.answers })
    }

    @Test
    fun `FR-PLN-006 each date of a recurring payment reminds on its own`() {
        plan("2026-03-11", "same_day", recurrence = RecurrenceSpec("week"))
        look()
        look("2026-03-11T09:00")
        assertEquals("2026-03-18T09:00", next())
        look("2026-03-18T09:00")
        assertEquals(2, told.map { it.id }.distinct().size)
    }

    @Test
    fun `AC-NOT-009-07 with the session ended or nobody signed in the phone reminds nothing`() {
        plan("2026-03-11", "same_day")
        look()
        signedIn = false
        look()
        assertNull(next())
        look("2026-03-11T09:00")
        assertTrue(told.isEmpty())
        // Its user is back the same day: what it had to say still comes.
        signedIn = true
        look("2026-03-11T12:00")
        assertEquals(1, told.size)
        db.clearAllTables()
        alarm = Instant.EPOCH
        look()
        assertNull(next())
    }

    @Test
    fun `FR-DBT-008 a debt is told once when its date passes, also days later on a phone that was off`() = runBlocking {
        val wallet = account("Wallet", balance = 900_000_000)
        db.counterparties().upsert(CounterpartyEntity("cp-luis", "Luis", "Gómez"))
        val lent = ok(debts.create(DebtInput(kind = DebtKind.LENT, counterpartyId = "cp-luis", accountId = wallet, amountMinor = 10_000_000, dueDate = LocalDate.parse("2026-03-10"))))
        look()
        assertEquals("2026-03-11T09:00", next())
        look("2026-03-14T18:30")
        val notice = told.single()
        assertEquals(idOf(NotificationKeys.overdue(LocalDate.parse("2026-03-10"), lent)), notice.id)
        assertEquals("Overdue debt" to "Luis Gómez was due to pay you $ 100,000 on March 10", notice.title to notice.body)
        assertEquals("debt" to lent, notice.targetType to notice.targetId)
        look("2026-03-15T09:00")
        assertEquals(1, told.size)
        // Paid, its reminder leaves the phone.
        db.debts().upsert(db.debts().debt(lent)!!.copy(status = "closed"))
        look("2026-03-15T09:01")
        assertTrue(shade.isEmpty())
        // Turned off, its date says nothing.
        off("debts")
        look()
        assertNull(next())
    }

    @Test
    fun `FR-WAR-003 a warranty reminds the days before that the user chose`() = runBlocking {
        val bought = recorded(months = 2, note = "Headphones")
        ok(settings.setWarrantyReminders(listOf(30, 3)))
        look()
        // It ends on May 10.
        assertEquals("2026-04-10T09:00", next())
        look("2026-04-10T09:00")
        assertEquals("The warranty of Headphones expires in 30 days", told.single().title)
        assertEquals("transaction" to bought, told.single().targetType to told.single().targetId)
        assertEquals("2026-05-07T09:00", next())
        // A phone that was off until it ended has nothing to say.
        look("2026-05-20T09:00")
        assertEquals(1, told.size)
        assertNull(next())
    }

    @Test
    fun `AC-NOT-005-01 AC-NOT-005-02 a day without transactions reminds at its time, a day with one does not`() {
        runBlocking { ok(settings.setEnabled("usage_reminder", true)) }
        look()
        assertEquals("2026-03-10T20:00", next())
        recorded()
        look()
        assertEquals("2026-03-11T20:00", next())
        look("2026-03-11T20:00")
        assertEquals(idOf(NotificationKeys.usage(LocalDate.parse("2026-03-11"))), told.single().id)
        assertNull(told.single().targetId)
        assertEquals("2026-03-12T20:00", next())
        // Recorded afterwards, it is already told; the next day starts again.
        look("2026-03-12T20:00")
        assertEquals(2, told.size)
    }

    @Test
    fun `BR-NOT-007 a transaction deleted later the same day still counts as recorded`() {
        runBlocking { ok(settings.setEnabled("usage_reminder", true)) }
        val lunch = recorded()
        later()
        runBlocking { ok(transactions.delete(lunch)); assertTrue(db.ledger().transaction(lunch)!!.deleted) }
        look()
        assertEquals("2026-03-11T20:00", next())
    }

    @Test
    fun `FR-PLN-010 the share of a shared fixed expense reminds on its date until it is confirmed`() {
        feed.row(
            "account",
            """{"id":"a-house","user_id":"u-ana","name":"House","description":null,"type":"savings","currency":"COP","color":"#2E7D32","initial_balance_minor":0,"balance_minor":0,
               "excluded_from_statistics":false,"min_alert_enabled":false,"max_alert_enabled":false,"last_sequence":0,"access":"joint"}""",
        )
        feed.row("planned_payment", """{"id":"p-rent","user_id":"u-ana","type":"expense","name":"Rent","category_id":null,"account_id":"a-house","amount_minor":150000000,"currency":"COP ",
            "payment_method":"bank_transfer","frequency":"recurring","payment_date":"2026-04-01","reminder":"same_day","rec_unit":"month","rec_every":1,"rec_end":"never",
            "split":"equal","per_person":null,"tag_ids":[],"access":"joint"}""")
        feed.row("occurrence", """{"id":"o-apr","user_id":"u-ana","planned_payment_id":"p-rent","due_date":"2026-04-01","state":"pending"}""")
        member("account", "a-house", "u-ana", role = "owner")
        member("account", "a-house", "me")
        download()
        look()
        assertEquals("2026-04-01T09:00", next())
        look("2026-04-01T09:00")
        // The expense, and the part of it that the user has not confirmed: the same two that the server sends.
        assertEquals(setOf(NotificationKeys.planned(LocalDate.parse("2026-04-01"), "o-apr"), NotificationKeys.share(LocalDate.parse("2026-04-01"), "o-apr")).map(::idOf).toSet(), told.map { it.id }.toSet())
    }

    @Test
    fun `BR-SET-002 FR-XCT-009 it reads as its user does - in their language and without amounts when they hide them`() {
        runBlocking { db.preferences().upsert(PreferencesEntity(language = "es", hideAmounts = true)) }
        plan("2026-03-11", "same_day", name = "Arriendo")
        look()
        look("2026-03-11T09:00")
        val notice = told.single()
        assertTrue("Arriendo" in notice.title && "hoy" in notice.title, notice.title)
        assertTrue("1" !in notice.body && "$" !in notice.body, notice.body)
    }
}
