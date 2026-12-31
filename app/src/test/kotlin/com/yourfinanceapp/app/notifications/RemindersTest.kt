package com.yourfinanceapp.app.notifications

import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.upsert
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.core.db.PreferencesEntity
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.debts.domain.DebtUseCases
import com.yourfinanceapp.app.notifications.domain.Notice
import com.yourfinanceapp.app.notifications.domain.PushAnswer
import com.yourfinanceapp.app.notifications.domain.ReminderFigures
import com.yourfinanceapp.app.notifications.domain.Reminders
import com.yourfinanceapp.app.planned.domain.SharedPlanUseCases
import com.yourfinanceapp.app.statistics.domain.StatisticsSource
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.money.NumberFormat
import com.yourfinanceapp.rules.notification.NotificationKeys
import com.yourfinanceapp.rules.notification.NotificationTexts
import com.yourfinanceapp.rules.notification.Reader
import com.yourfinanceapp.rules.notification.UsageReminder
import com.yourfinanceapp.rules.notification.WeeklySummary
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
        val figures = ReminderFigures(
            shareOf = { plan -> plans.shares(plan).firstOrNull { it.userId == "me" }?.amountMinor },
            streakAtRisk = { day -> streak?.let { (count, last) -> UsageReminder.streakAtRisk(count, LocalDate.parse(last), day) } },
            week = { WeeklySummary.of(statistics.transactions(), it) },
            categoryName = { id -> mapOf(groceries to "Groceries", transport to "Transport", salary to "Salary")[id] },
        )
        Reminders(db, board, { alarm = it }, figures, { signedIn }, { deviceNow }, { zone })
    }
    private val statistics by lazy { StatisticsSource(db, DeviceRates(db), clock) }
    private val transport = "cat-transport"

    /** The days of the streak and the last one that counted. */
    private var streak: Pair<Int, String>? = null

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
        // The tests of the others look only at theirs; their own turn them on.
        off("usage_reminder")
        off("weekly_summary")
    }

    private fun on(type: String) = runBlocking { ok(settings.setEnabled(type, true)) }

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
        // The last one is of the day after its date.
        assertEquals("2026-03-13T09:00", next())
        look("2026-03-13T09:00")
        assertEquals(3, told.size)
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
        assertEquals("2026-03-11T09:00", next())
        // At a later minute of the same day it does.
        plan("2026-03-10", "same_day", name = "Phone", account = account("Wallet"), at = "10:05")
        look()
        assertEquals("2026-03-10T10:05", next())
        look("2026-03-10T10:05")
        assertTrue("Phone" in told.single().title && "today" in told.single().title, told.single().title)
    }

    @Test
    fun `AC-PLN-006-09 the day after its date it asks once whether it was paid, at the same time and with the same answers`() {
        at("2026-03-20T10:00")
        val rent = plan("2026-04-01", "three_days", at = "18:45")
        look()
        look("2026-03-29T18:45")
        assertEquals("2026-04-02T18:45", next())
        look("2026-04-02T18:45")
        val asked = told.last()
        assertEquals("Did you pay Rent?" to "$ 1,500,000 · It was due yesterday, record it if you paid it", asked.title to asked.body)
        assertEquals(idOf(NotificationKeys.planned(LocalDate.parse("2026-04-02"), occurrence(rent))), asked.id)
        assertEquals(occurrence(rent) to listOf(PushAnswer.PAY, PushAnswer.SKIP), asked.targetId to asked.answers)
        assertNull(next())
        look("2026-04-03T18:45")
        look("2026-04-20T09:00")
        assertEquals(2, told.size)
    }

    @Test
    fun `AC-PLN-006-10 nothing the day after for a payment without reminders, a confirmed one nor a shared fixed expense`() {
        at("2026-03-31T12:00")
        val account = account("Checking", balance = 900_000_000)
        plan("2026-04-01", name = "Gym", account = account)
        val water = plan("2026-04-01", "same_day", name = "Water", account = account)
        sharedRent()
        look()
        look("2026-04-01T09:00")
        runBlocking { ok(planned.confirm(occurrence(water))) }
        val before = told.size
        look("2026-04-02T09:00")
        look("2026-04-02T21:00")
        assertEquals(before, told.size)
        assertNull(next())
    }

    /** The reminder of "Rent", due on March 11, shown at 09:00 and postponed at 09:10. */
    private fun postponedRent(): Pair<String, Notice> {
        val rent = plan("2026-03-11", "same_day", account = account("Checking", balance = 900_000_000))
        look()
        look("2026-03-11T09:00")
        at("2026-03-11T09:10")
        return rent to told.single().also(::postpone)
    }

    private fun postpone(notice: Notice): Long? = runBlocking { board.postpone(notice.id, notice.targetId!!) }

    @Test
    fun `AC-NOT-010-01 a postponed reminder leaves the phone and comes again two hours later without a connection, with one entry in the inbox`() {
        isOnline = false
        feed.reachable = false
        val (rent, first) = postponedRent()
        val sent = outbox().size
        assertTrue(shade.isEmpty())
        look()
        assertEquals("2026-03-11T11:10", next())
        look("2026-03-11T11:09:59")
        assertEquals(1, told.size)
        look("2026-03-11T11:10")
        assertEquals(listOf(first.id, first.id), told.map { it.id })
        assertEquals("Rent is due today" to listOf(PushAnswer.PAY, PushAnswer.SKIP), told.last().title to told.last().answers)
        assertEquals(setOf(first.id), shade.keys)
        assertEquals(1, inbox().size)
        // Nothing was recorded, skipped nor uploaded, and the one of the day after keeps its time.
        assertEquals("pending" to sent, runBlocking { db.plans().occurrence(occurrence(rent))!!.state } to outbox().size)
        assertEquals("2026-03-12T09:00", next())
        // Once.
        look("2026-03-11T13:10")
        assertEquals(2, told.size)
    }

    @Test
    fun `BR-NOT-013 postponed again the two hours count from the last time, and the other reminders of the payment come at theirs`() {
        val (_, notice) = postponedRent()
        look("2026-03-11T11:10")
        at("2026-03-11T11:30")
        assertEquals(moment("2026-03-11T13:30").toEpochMilli(), postpone(notice))
        at("2026-03-11T11:45")
        assertEquals(moment("2026-03-11T13:45").toEpochMilli(), postpone(notice))
        look("2026-03-11T13:30")
        assertEquals(2, told.size)
        look("2026-03-11T13:45")
        assertEquals(3, told.size)
        // Postponed over the time of the one of the day after: both come, each at its own.
        at("2026-03-12T08:30")
        postpone(notice)
        look()
        assertEquals("2026-03-12T09:00", next())
        look("2026-03-12T09:00")
        assertEquals("Did you pay Rent?", told.last().title)
        assertEquals("2026-03-12T10:30", next())
        look("2026-03-12T10:30")
        assertEquals(notice.id to 5, told.last().id to told.size)
    }

    @Test
    fun `AC-NOT-010-02 a payment confirmed after it was postponed does not come again`() {
        val (rent) = postponedRent()
        look()
        at("2026-03-11T10:00")
        runBlocking { ok(planned.confirm(occurrence(rent))) }
        look("2026-03-11T11:10")
        assertEquals(1, told.size)
        assertTrue(shade.isEmpty())
        // Its payment deleted, the occurrence is pending again and nothing that was postponed is left over.
        runBlocking { ok(transactions.delete(db.plans().occurrence(occurrence(rent))!!.transactionId!!)) }
        look("2026-03-11T14:00")
        assertEquals(1, told.size)
    }

    @Test
    fun `AC-NOT-010-03 a phone that was off when it had to come tells it when it is turned on, with what is true then`() {
        val (_, first) = postponedRent()
        look("2026-03-12T08:00")
        assertEquals("Did you pay Rent?" to "$ 1,500,000 · It was due yesterday, record it if you paid it", told.last().let { it.title to it.body })
        assertEquals(first.id to 2, told.last().id to told.size)
    }

    @Test
    fun `AC-NOT-010-04 with its type turned off what was postponed does not come, nor when it is turned on later`() {
        postponedRent()
        at("2026-03-11T10:00")
        off("planned_payments")
        look("2026-03-11T11:10")
        on("planned_payments")
        look("2026-03-11T12:00")
        assertEquals(1, told.size)
    }

    @Test
    fun `BR-NOT-013 FR-NOT-008 what was postponed waits for the permission until its day ends`() {
        val (_, notice) = postponedRent()
        allowed = false
        look("2026-03-11T11:10")
        assertEquals(1, told.size)
        allowed = true
        look("2026-03-11T15:00")
        assertEquals(listOf(notice.id, notice.id), told.map { it.id })
        // Not given until another day, it is not told as if it were new.
        at("2026-03-11T21:00")
        postpone(notice)
        allowed = false
        look("2026-03-11T23:00")
        look("2026-03-12T00:10")
        allowed = true
        look("2026-03-12T00:20")
        assertEquals(2, told.size)
    }

    @Test
    fun `FR-NOT-007 BR-NOT-013 clearing the inbox does not lose what was postponed`() {
        val (_, notice) = postponedRent()
        runBlocking { settings.clear() }
        look("2026-03-11T11:10")
        assertEquals(notice.id to 2, told.last().id to told.size)
        assertTrue(inbox().isEmpty())
    }

    @Test
    fun `AC-NOT-009-04 a phone that was off tells what came that day when it is turned on, not what a day before said about today`() {
        val account = account("Checking")
        plan("2026-03-11", "same_day", name = "Water", account = account)
        plan("2026-03-12", "same_day", name = "Power", account = account)
        look()
        look("2026-03-12T14:00")
        // Of the one of yesterday it only asks whether it was paid.
        assertEquals(setOf("Did you pay Water?", "Power is due today"), told.map { it.title }.toSet())
        assertEquals(2, told.size)
        // Its hour is the one it was for, although it was told later.
        assertEquals(setOf(moment("2026-03-12T09:00").toEpochMilli()), told.map { it.at }.toSet())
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
        assertEquals(setOf("Did you pay Water?", "Power is due today"), told.map { it.title }.toSet())
        assertEquals(2, told.size)
        look("2026-03-11T08:00")
        assertEquals("2026-03-11T09:00", next())
        look("2026-03-11T09:00")
        assertEquals(2, told.size)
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
        runBlocking { ok(planned.skip(told.single().targetId!!)) }
        look()
        assertEquals("2026-03-18T09:00", next())
        look("2026-03-18T09:00")
        assertEquals(2, told.map { it.targetId }.distinct().size)
        assertEquals(2, told.size)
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
    fun `AC-NOT-005-03 the reminder of a day names the streak that ends that day, and it is the only one`() {
        on("usage_reminder")
        streak = 5 to "2026-03-09"
        look()
        look("2026-03-10T20:00")
        assertTrue("5" in told.single().title && "streak" in (told.single().title + told.single().body), told.single().toString())
        assertEquals(idOf(NotificationKeys.usage(LocalDate.parse("2026-03-10"))), told.single().id)
    }

    @Test
    fun `AC-NOT-005-04 a streak that already counted today or of a single day is not named`() {
        on("usage_reminder")
        val usual = { day: String -> NotificationTexts.usageReminder(Reader("en", false, NumberFormat.COMMA_DOT), LocalDate.parse(day)).title }
        streak = 5 to "2026-03-10"
        look()
        look("2026-03-10T20:00")
        assertEquals(usual("2026-03-10"), told.single().title)
        streak = 1 to "2026-03-10"
        look("2026-03-11T20:00")
        assertEquals(usual("2026-03-11"), told.last().title)
    }

    private val wallet by lazy { account("Wallet", balance = 100_000_000) }

    private fun moved(on: String, amount: Long, category: String = groceries, type: TransactionType = TransactionType.EXPENSE) = runBlocking {
        val account = wallet
        at("${on}T12:00")
        ok(transactions.record(TransactionInput(type = type, amountMinor = amount, accountId = account, categoryId = category, paymentMethod = PaymentMethod.CASH)))
    }

    /** The week of AC-NOT-011-01, with three payments of the next one, seen on the night of Sunday, March 8. */
    private fun week() {
        runBlocking { db.ledger().upsertCategory(CategoryEntity(transport, null, "expense", null, "transportation", "need", "cat_transportation")) }
        on("weekly_summary")
        at("2026-02-24T08:00")
        moved("2026-02-25", 31_250_000)
        moved("2026-03-02", 20_000_000)
        moved("2026-03-08", 5_000_000, transport)
        plan("2026-03-09", name = "Water", account = wallet)
        plan("2026-03-12", name = "Power", account = wallet)
        plan("2026-03-15", name = "Internet", account = wallet)
        // Neither what is received, nor what was answered, nor what is due another week is a payment of this one.
        plan("2026-03-13", name = "Salary", account = wallet, type = TransactionType.INCOME)
        plan("2026-03-16", name = "Gym", account = wallet)
        val phone = plan("2026-03-11", name = "Phone", account = wallet)
        runBlocking { ok(planned.skip(occurrence(phone))) }
        look("2026-03-08T20:00")
    }

    @Test
    fun `AC-NOT-011-01 on Monday it tells the week that ended and what is due in the new one, with nothing but the phone`() {
        week()
        val sent = outbox().size
        assertEquals("2026-03-09T09:00", next())
        look("2026-03-09T09:00")
        val notice = told.single()
        assertEquals("Last week you spent $ 250,000" to "20% less than the week before · Where you spent the most: Groceries · 3 payments are due this week", notice.title to notice.body)
        assertEquals(idOf(NotificationKeys.week(LocalDate.parse("2026-03-09"))), notice.id)
        assertEquals(listOf("weekly_summary", "week", "2026-03-02"), listOf(notice.type, notice.targetType, notice.targetId))
        assertEquals(listOf(notice.id), inbox().map { it.id })
        assertEquals("2026-03-16T09:00", next())
        // Reading it changes nothing on the server: only this phone has it.
        runBlocking { settings.open(notice.id) }
        assertEquals(true to sent, inbox().single().read to outbox().size)
    }

    @Test
    fun `AC-NOT-011-02 it says only what can be told, and a week without movements says nothing`() {
        on("weekly_summary")
        moved("2026-03-04", 80_000_000, salary, TransactionType.INCOME)
        look()
        look("2026-03-09T09:00")
        assertEquals("A week without expenses", told.single().title)
        assertTrue("payment" !in told.single().body && "week before" !in told.single().body, told.single().body)
        moved("2026-03-12", 1_000_000)
        look("2026-03-16T09:00")
        assertEquals("Last week you spent $ 10,000" to "Where you spent the most: Groceries", told.last().let { it.title to it.body })
        look("2026-03-23T09:00")
        assertEquals(2, told.size)
    }

    @Test
    fun `AC-NOT-011-03 with hidden amounts it tells neither what was spent nor how it compares`() {
        week()
        runBlocking { db.preferences().upsert(PreferencesEntity(language = "es", hideAmounts = true)) }
        look("2026-03-09T09:00")
        assertEquals("Así fue tu semana" to "Donde más gastaste: Groceries · Esta semana vencen 3 pagos", told.single().let { it.title to it.body })
    }

    @Test
    fun `AC-NOT-011-04 it comes once, at its own time and only on Monday, and never while it is off`() {
        week()
        runBlocking { ok(settings.setReminderTime("weekly_summary", LocalTime.of(7, 30))) }
        look()
        assertEquals("2026-03-09T07:30", next())
        look("2026-03-09T07:30")
        look("2026-03-09T09:00")
        look("2026-03-10T07:30")
        assertEquals(1, told.size)
        moved("2026-03-12", 1_000_000)
        off("weekly_summary")
        look()
        assertNull(next())
        look("2026-03-16T07:30")
        assertEquals(1, told.size)
    }

    @Test
    fun `BR-NOT-012 a phone that was off the whole Monday does not tell the week on Tuesday`() {
        week()
        look("2026-03-10T08:00")
        assertTrue(told.isEmpty())
        assertEquals("2026-03-16T09:00", next())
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
        sharedRent()
        look()
        assertEquals("2026-04-01T09:00", next())
        look("2026-04-01T09:00")
        // The expense, and the part of it that the user has not confirmed: the same two that the server sends.
        assertEquals(setOf(NotificationKeys.planned(LocalDate.parse("2026-04-01"), "o-apr"), NotificationKeys.share(LocalDate.parse("2026-04-01"), "o-apr")).map(::idOf).toSet(), told.map { it.id }.toSet())
    }

    @Test
    fun `BR-NOT-012 what the user pays of a shared fixed expense counts among what is due that week, once`() {
        on("weekly_summary")
        sharedRent()
        moved("2026-03-25", 1_000_000)
        look()
        look("2026-03-30T09:00")
        assertTrue(told.single().body.endsWith("1 payment is due this week"), told.single().body)
    }

    /** A rent of 1.500.000 due on April 1, shared by halves in a joint account of Ana. */
    private fun sharedRent() {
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
