package com.yourfinanceapp.app.notifications

import android.app.Application
import android.content.Intent
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.core.LanguageMemo
import com.yourfinanceapp.app.core.db.DebtEntity
import com.yourfinanceapp.app.core.db.NotificationEntity
import com.yourfinanceapp.app.core.db.SyncStateEntity
import com.yourfinanceapp.app.notifications.domain.LocalPush
import com.yourfinanceapp.app.notifications.domain.MoneyAlerts
import com.yourfinanceapp.app.notifications.domain.Notice
import com.yourfinanceapp.app.notifications.domain.NoticeBoard
import com.yourfinanceapp.app.notifications.domain.NoticeWatch
import com.yourfinanceapp.app.notifications.domain.PushAnswer
import com.yourfinanceapp.app.notifications.domain.ReminderFigures
import com.yourfinanceapp.app.notifications.domain.Reminders
import com.yourfinanceapp.app.notifications.push.ReminderReceiver
import com.yourfinanceapp.app.notifications.push.SystemNotifications
import com.yourfinanceapp.rules.ledger.TransactionType
import java.time.Instant
import java.util.TimeZone
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Before
import org.junit.Test

/** Every notification of the phone, once, whoever raises it (BR-NOT-010, ADR-0044). It is March 10, 10:00, in Bogotá. */
class NoticeBoardTest : NoticeTest() {
    private fun notice(id: String = "n-1", type: String = "budgets", target: Pair<String, String>? = null, answers: List<PushAnswer> = emptyList()) =
        Notice(id, type, "Title $id", "Body", target?.first, target?.second, answers, at = deviceNow.toEpochMilli())

    private fun raise(notice: Notice) = runBlocking { board.raise(notice) }

    private fun row(id: String, read: Boolean = false) =
        """{"id":"$id","type":"budgets","title":"Title $id","body":"Body","target_type":null,"target_id":null,"read":$read,"cleared":false,"created_at":"$deviceNow"}"""

    @Before
    fun user() = me()

    @Test
    fun `AC-NOT-009-03 BR-NOT-010 the server and the phone tell the same one once, whichever comes first`() {
        assertTrue(raise(notice()))
        assertFalse(raise(notice()))
        assertEquals(listOf("n-1"), told.map { it.id })
        // The download brings the entry of the server: it is the same one.
        feed.row("notification", row("n-1"))
        download()
        assertEquals(1, inbox().size)
        // Downloaded before its push arrives, the push still shows it; already read, it does not.
        feed.row("notification", row("n-2"))
        feed.row("notification", row("n-3", read = true))
        download()
        assertTrue(raise(notice("n-2")))
        assertFalse(raise(notice("n-3")))
        assertFalse(raise(notice("n-3")))
        assertEquals(listOf("n-1", "n-2"), told.map { it.id })
        assertEquals(3, inbox().size)
    }

    @Test
    fun `BR-NOT-002 a type that is off tells nothing and leaves no entry, and one the app does not know is told`() {
        runBlocking { ok(settings.setEnabled("budgets", false)) }
        assertFalse(raise(notice()))
        assertTrue(inbox().isEmpty())
        assertTrue(raise(notice("n-2", type = "something_new")))
        assertEquals(listOf("n-2"), inbox().map { it.id })
    }

    @Test
    fun `AC-NOT-008-08 what came today without the permission is shown once it is given, but not what is of another day, was read or is over`() {
        val account = account("Checking", balance = 900_000_000)
        val water = plan("2026-03-10", "same_day", name = "Water", account = account)
        val power = plan("2026-03-10", "same_day", name = "Power", account = account)
        allowed = false
        at("2026-03-09T21:00")
        raise(notice("n-yesterday"))
        at("2026-03-10T09:00")
        val answers = listOf(PushAnswer.PAY, PushAnswer.SKIP)
        raise(notice("n-water", "planned_payments", "occurrence" to occurrence(water), answers))
        raise(notice("n-power", "planned_payments", "occurrence" to occurrence(power), answers))
        raise(notice("n-read"))
        raise(notice("n-debt", "debts", "debt" to "d-gone"))
        raise(notice("n-budget", target = "budget" to "b-1"))
        assertTrue(told.isEmpty())
        // All of them are in the inbox, to be read there.
        assertEquals(6, inbox().size)
        runBlocking {
            settings.open("n-read")
            ok(planned.confirm(occurrence(water)))
            board.showWaiting()
            assertTrue(told.isEmpty())
            allowed = true
            board.showWaiting()
            assertEquals(listOf("n-budget", "n-power"), told.map { it.id }.sorted())
            assertEquals(answers, told.first { it.id == "n-power" }.answers)
            // Once.
            board.showWaiting()
            assertEquals(2, told.size)
        }
    }

    @Test
    fun `AC-NOT-004-03 the newest one about the same payment takes the place of the one before, and the inbox keeps both`() {
        val account = account("Checking", balance = 900_000_000)
        val rent = "occurrence" to occurrence(plan("2026-03-10", "same_day", name = "Rent", account = account))
        val water = "occurrence" to occurrence(plan("2026-03-10", "same_day", name = "Water", account = account))
        raise(notice("n-today", "planned_payments", rent))
        raise(notice("n-water", "planned_payments", water))
        assertEquals(setOf("n-today", "n-water"), shade.keys)
        at("2026-03-11T09:00")
        raise(notice("n-yesterday", "planned_payments", rent))
        assertEquals(setOf("n-water", "n-yesterday"), shade.keys)
        assertEquals(setOf("n-today", "n-water", "n-yesterday"), inbox().map { it.id }.toSet())
        // One that comes again two hours later takes the place of the others too.
        runBlocking { board.again(notice("n-today", "planned_payments", rent)) }
        assertEquals(setOf("n-water", "n-today"), shade.keys)
    }

    @Test
    fun `BR-NOT-014 it is so for what tells how something stands, and never for what each one did`() {
        // How it stands: the last one is the true one.
        for ((type, target) in mapOf("accounts" to "account", "budgets" to "budget", "goals" to "goal", "warranties" to "transaction")) {
            raise(notice("$type-1", type, target to "x"))
            raise(notice("$type-2", type, target to "y"))
            raise(notice("$type-3", type, target to "x"))
            assertEquals(setOf("$type-2", "$type-3"), shade.keys.toSet(), type)
            shade.clear()
        }
        // The reminder of the day and the summary of the week, whatever they are about.
        raise(notice("w-1", "weekly_summary", "week" to "2026-03-02"))
        raise(notice("w-2", "weekly_summary", "week" to "2026-03-09"))
        raise(notice("u-1", "usage_reminder"))
        raise(notice("u-2", "usage_reminder"))
        assertEquals(setOf("w-2", "u-2"), shade.keys.toSet())
        shade.clear()
        // What happened: two budgets of one group, two movements of one account, two invitations, and one without a subject.
        for ((type, target) in mapOf("budgets" to "group", "joint_account_activity" to "account", "sharing" to "invitation", "goals" to "challenge")) {
            raise(notice("$type-a", type, target to "x"))
            raise(notice("$type-b", type, target to "x"))
        }
        raise(notice("g-1", "goals"))
        raise(notice("g-2", "goals"))
        assertEquals(10, shade.size)
    }

    @Test
    fun `BR-NOT-014 what the phone did not show takes nothing out`() {
        raise(notice("a-1", "accounts", "account" to "x"))
        allowed = false
        raise(notice("a-2", "accounts", "account" to "x"))
        assertEquals(setOf("a-1"), shade.keys.toSet())
        allowed = true
        runBlocking { board.showWaiting() }
        assertEquals(setOf("a-2"), shade.keys.toSet())
    }

    @Test
    fun `BR-NOT-009 a reminder of what was already answered on this phone does not come, and an income waits as an income`() {
        val account = account("Checking", balance = 900_000_000)
        val rent = plan("2026-03-10", "same_day", account = account)
        val pay = plan("2026-03-10", "same_day", name = "Salary", account = account, type = TransactionType.INCOME)
        runBlocking { ok(planned.skip(occurrence(rent))) }
        assertFalse(raise(notice("n-rent", "planned_payments", "occurrence" to occurrence(rent), listOf(PushAnswer.PAY, PushAnswer.SKIP))))
        allowed = false
        raise(notice("n-pay", "planned_payments", "occurrence" to occurrence(pay), listOf(PushAnswer.RECEIVE, PushAnswer.SKIP)))
        allowed = true
        runBlocking { board.showWaiting() }
        assertEquals(listOf(PushAnswer.RECEIVE, PushAnswer.SKIP), told.single().answers)
        assertEquals(emptyList(), PushAnswer.of(TransactionType.EXPENSE, shared = true))
    }

    @Test
    fun `FR-NOT-007 what was raised here and cleared does not come back with a download nor with its push`() {
        raise(notice())
        runBlocking { settings.clear() }
        assertTrue(inbox().isEmpty())
        // The clearing is uploaded: only what this phone remembers keeps the entry out.
        runBlocking { db.outbox().deleteAll() }
        feed.row("notification", row("n-1"))
        download()
        assertTrue(inbox().isEmpty())
        assertFalse(raise(notice()))
        assertEquals(1, told.size)
    }

    @Test
    fun `AC-NOT-009-06 a debt that is paid takes its reminder off the phone, and what is still true stays`() = runBlocking {
        db.debts().upsert(DebtEntity("d-1", "lent", "cp-1", "a-1", "COP", 100, 100, "2026-03-09", "active", null, createdAt = 0))
        raise(notice("n-debt", "debts", "debt" to "d-1"))
        raise(notice("n-budget"))
        board.withdrawSettled()
        assertEquals(setOf("n-debt", "n-budget"), shade.keys)
        db.debts().upsert(db.debts().debt("d-1")!!.copy(status = "closed"))
        board.withdrawSettled()
        assertEquals(setOf("n-budget"), shade.keys)
    }

    @Test
    fun `BR-NOT-013 postponing from the notification says when it comes again, in the language of the app and on the clock of the phone`() = runBlocking {
        val app: Application = ApplicationProvider.getApplicationContext()
        fun signal(id: String?, occurrence: String? = "o-1") = Intent(ReminderReceiver.POSTPONE).putExtra(SystemNotifications.EXTRA_NOTIFICATION, id).putExtra(SystemNotifications.EXTRA_TARGET_ID, occurrence)
        val before = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
        try {
            at("2026-03-10T21:10")
            raise(notice("n-rent", "planned_payments"))
            assertEquals("It comes again at 11:10 PM", ReminderReceiver.postponed(app, signal("n-rent"), board))
            assertTrue(shade.isEmpty())
            assertEquals(listOf("n-rent" to "o-1"), db.notices().postponed().map { it.id to it.occurrenceId })
            // One that this phone had not noted, as a push it could not write, can also wait.
            LanguageMemo.keep(app, "es")
            Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
            at("2026-03-10T09:05")
            assertEquals("Te lo recordamos a las 11:05", ReminderReceiver.postponed(app, signal("n-other"), board))
            assertEquals(2, db.notices().postponed().size)
            // About none there is nothing to do nor to say.
            assertEquals(null, ReminderReceiver.postponed(app, signal(null), board))
            assertEquals(null, ReminderReceiver.postponed(app, signal("n-1", occurrence = null), board))
            // The phone could not note it: the notification stays, and it is said.
            raise(notice("n-stays"))
            val broken = NoticeBoard(db, object : LocalPush {
                override fun show(notice: Notice) = true
                override fun withdraw(id: String) = error("no service")
                override fun clearAll() = Unit
            })
            assertEquals("No se aplazó. Inténtalo de nuevo", ReminderReceiver.postponed(app, signal("n-stays"), broken))
            assertTrue("n-stays" in shade && db.notices().postponed().size == 2)
        } finally {
            TimeZone.setDefault(before)
        }
    }

    @Test
    fun `BR-NOT-010 what was told is remembered for sixty days`() = runBlocking {
        raise(notice())
        later(59L * 24 * 3600)
        board.forgetOld()
        assertNotNull(db.notices().raised("n-1"))
        later(2L * 24 * 3600)
        board.forgetOld()
        assertEquals(null, db.notices().raised("n-1"))
    }

    @Test
    fun `ADR-0044 the data says when to look and nothing asks at intervals - a payment written sets the alarm, the permission shows what waited`() = runBlocking {
        val alarms = Channel<Instant?>(Channel.UNLIMITED)
        val access = MutableStateFlow(false)
        allowed = false
        raise(notice("n-waiting"))
        val reminders = Reminders(db, board, { alarms.trySend(it) }, ReminderFigures(), { true }, { deviceNow }, { zone })
        val watch = NoticeWatch(db, board, reminders, MoneyAlerts(db, board, { emptyList() }, { null }, { true }, { deviceNow }), access)
        suspend fun alarm(at: Instant) = withTimeout(10_000) { while (alarms.receive() != at) Unit }
        ok(settings.setEnabled("usage_reminder", false))
        val watching = launch(Dispatchers.IO) { watch.run() }
        plan("2026-03-11", "same_day")
        alarm(moment("2026-03-11T09:00"))
        assertTrue(told.isEmpty())
        allowed = true
        access.value = true
        alarm(moment("2026-03-11T09:00"))
        assertEquals(listOf("n-waiting"), told.map { it.id })
        watching.cancel()
    }

    @Test
    fun `AC-AUT-017-06 while the data of the account arrives nothing is told of the part that is here`() = runBlocking {
        val alarms = Channel<Instant?>(Channel.UNLIMITED)
        val reminders = Reminders(db, board, { alarms.trySend(it) }, ReminderFigures(), { true }, { deviceNow }, { zone })
        val watch = NoticeWatch(db, board, reminders, MoneyAlerts(db, board, { emptyList() }, { null }, { true }, { deviceNow }), MutableStateFlow(true))
        ok(settings.setEnabled("usage_reminder", false))
        plan("2026-03-11", "same_day")
        db.sync().save(SyncStateEntity(cursor = 5, received = 400, total = 1_000))
        watch.look()
        assertTrue(alarms.tryReceive().isFailure)
        db.sync().arrived()
        watch.look()
        assertEquals(moment("2026-03-11T09:00"), alarms.tryReceive().getOrNull())
    }

    @Test
    fun `FR-NOT-001 an entry the server wrote is still the one opened from the notification of the phone`() {
        raise(notice("n-1", target = "budget" to "b-1"))
        assertEquals(NotificationEntity("n-1", "budgets", "Title n-1", "Body", "budget", "b-1", createdAt = deviceNow.toEpochMilli()), inbox().single())
    }
}
