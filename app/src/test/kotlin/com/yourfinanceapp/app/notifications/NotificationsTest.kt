package com.yourfinanceapp.app.notifications

import com.yourfinanceapp.app.core.db.NotificationEntity
import com.yourfinanceapp.app.core.db.NotificationPreferenceEntity
import com.yourfinanceapp.app.core.sync.ChangeDownloader
import com.yourfinanceapp.app.core.sync.ChangePage
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.sync.RemoteChange
import com.yourfinanceapp.app.core.sync.RemoteTombstone
import com.yourfinanceapp.app.notifications.data.CallOutcome
import com.yourfinanceapp.app.notifications.data.NotificationApi
import com.yourfinanceapp.app.notifications.domain.DeviceMemo
import com.yourfinanceapp.app.notifications.domain.NotificationSync
import com.yourfinanceapp.app.notifications.domain.NotificationUseCases
import com.yourfinanceapp.app.notifications.domain.PushIdentity
import com.yourfinanceapp.app.notifications.domain.LocalPush
import com.yourfinanceapp.app.notifications.domain.Notice
import com.yourfinanceapp.app.notifications.domain.NoticeBoard
import com.yourfinanceapp.app.notifications.domain.UnsyncedNotifier
import com.yourfinanceapp.app.notifications.domain.UnsyncedTexts
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.OutboxUploader
import com.yourfinanceapp.app.support.FakeCommandApi
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.ledger.AccountType
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Inbox, settings and device registration on the device (NOT), without a connection where the spec allows it. */
class NotificationsTest : DatabaseTest() {
    private val notifications by lazy { NotificationUseCases(db, Outbox(db.outbox()), clock) }

    private class FakeApi : NotificationApi {
        var remote: List<NotificationPreferenceEntity>? = null
        val registered = mutableListOf<Triple<String, String?, String>>()
        var outcome = CallOutcome.DONE

        override suspend fun preferences() = remote

        override suspend fun registerDevice(installationId: String, pushToken: String?, timeZone: String): CallOutcome {
            registered += Triple(installationId, pushToken, timeZone)
            return outcome
        }
    }

    private class Identity(var token: String? = "token-1", var account: String? = "uid-1") : PushIdentity {
        override suspend fun pushToken() = token
        override fun accountId() = account
    }

    private class Memo : DeviceMemo {
        var last: String? = null
        override fun installationId() = "install-1"
        override fun lastRegistration() = last
        override fun rememberRegistration(value: String) {
            last = value
        }
    }

    private fun entries(vararg ids: String) = runBlocking {
        ids.forEachIndexed { index, id ->
            db.notifications().upsert(NotificationEntity(id, "accounts", "Minimum balance reached", "Body", createdAt = 1_000L + index))
        }
    }

    @Test
    fun `AC-NOT-001-01 open marks read`() = runBlocking {
        entries("n1", "n2", "n3")
        assertEquals(listOf("n3", "n2", "n1"), notifications.inbox().first().map { it.id })
        notifications.open("n2")
        assertEquals(2, notifications.unreadCount().first())
        assertEquals("MarkNotificationsRead" to """{"ids":["n2"]}""", outbox().last().let { it.type to it.payload })
        // Opening it again uploads nothing more.
        notifications.open("n2")
        assertEquals(1, outbox().size)
        // AC-NOT-001-02: mark all.
        notifications.markAllRead()
        assertEquals(0, notifications.unreadCount().first())
        assertEquals("""{"all":true}""", outbox().last().payload)
    }

    @Test
    fun `AC-NOT-002-01 indicator shown and cleared`() = runBlocking {
        entries("n1")
        assertEquals(1, notifications.unreadCount().first())
        notifications.open("n1")
        assertEquals(0, notifications.unreadCount().first())
    }

    @Test
    fun `FR-NOT-001 an entry whose record was deleted opens without a target`() = runBlocking {
        val checking = account("Checking", AccountType.CHECKING)
        db.notifications().upsert(NotificationEntity("n1", "accounts", "T", "B", targetType = "account", targetId = checking, createdAt = 1))
        db.notifications().upsert(NotificationEntity("n2", "accounts", "T", "B", targetType = "account", targetId = "gone", createdAt = 2))
        assertTrue(notifications.open("n1")!!.targetExists)
        assertFalse(notifications.open("n2")!!.targetExists)
    }

    @Test
    fun `BR-NOT-004 a downloaded entry never turns unread again`() = runBlocking {
        entries("n1")
        notifications.open("n1")
        var served: ChangePage? = null
        val feed = com.yourfinanceapp.app.core.sync.ChangeFeedApi { since -> served?.takeIf { since < it.cursor } ?: ChangePage(emptyList(), emptyList(), since, false) }
        val row = Json.parseToJsonElement(
            """{"id":"n1","type":"accounts","title":"Saldo mínimo alcanzado","body":"Cuerpo","target_type":null,"target_id":null,"read":false,"created_at":"2026-03-10T15:00:00Z","version":7}""",
        ).jsonObject
        served = ChangePage(listOf(RemoteChange("notification", 7, row)), emptyList(), 7, false)
        ChangeDownloader(db, feed).download()
        val entry = db.notifications().notification("n1")!!
        assertEquals("Saldo mínimo alcanzado" to true, entry.title to entry.read)
        // A deletion on the server removes an entry here (n1 waits: its mark-read is not uploaded yet).
        entries("n2")
        served = ChangePage(emptyList(), listOf(RemoteTombstone("notification", "n2", 8)), 8, false)
        ChangeDownloader(db, feed).download()
        assertEquals(listOf("n1"), notifications.inbox().first().map { it.id })
    }

    @Test
    fun `AC-NOT-007-01 clearing empties the inbox at once and downloads keep it empty`() = runBlocking {
        entries("n1", "n2", "n3")
        notifications.clear()
        assertEquals(emptyList<String>(), notifications.inbox().first().map { it.id })
        assertEquals(0, notifications.unreadCount().first())
        val clear = outbox().last()
        assertEquals("ClearNotifications", clear.type)
        val until = java.time.Instant.parse(Json.parseToJsonElement(clear.payload).jsonObject["until"]!!.jsonPrimitive.content)
        var served: ChangePage? = null
        val feed = com.yourfinanceapp.app.core.sync.ChangeFeedApi { since -> served?.takeIf { since < it.cursor } ?: ChangePage(emptyList(), emptyList(), since, false) }
        fun row(id: String, created: java.time.Instant, cleared: Boolean) = Json.parseToJsonElement(
            """{"id":"$id","type":"accounts","title":"T","body":"B","target_type":null,"target_id":null,"read":false,"cleared":$cleared,"created_at":"$created","version":7}""",
        ).jsonObject
        // Before the clearing is uploaded, an older entry from the server stays out; a newer one comes in.
        served = ChangePage(listOf(RemoteChange("notification", 7, row("old", until.minusSeconds(60), false)), RemoteChange("notification", 8, row("new", until.plusSeconds(60), false))), emptyList(), 8, false)
        ChangeDownloader(db, feed).download()
        assertEquals(listOf("new"), notifications.inbox().first().map { it.id })
        // Once cleared on the server (another device), the entry leaves this one too.
        db.outbox().deleteAll()
        served = ChangePage(listOf(RemoteChange("notification", 9, row("new", until.plusSeconds(60), true))), emptyList(), 9, false)
        ChangeDownloader(db, feed).download()
        assertEquals(emptyList<String>(), notifications.inbox().first().map { it.id })
    }

    @Test
    fun `FR-NOT-001 friend requests, invitations, splits and challenges open their screens`() = runBlocking {
        val targets = com.yourfinanceapp.app.ui.notifications.NotificationTargets
        val open = com.yourfinanceapp.app.ui.notifications.Target::Open

        assertEquals(open(com.yourfinanceapp.app.ui.shell.Route.GroupSharing), targets.of(db, "friend_request", "r-1"))
        assertEquals(open(com.yourfinanceapp.app.ui.shell.Route.GroupSharing), targets.of(db, "invitation", "i-1"))
        assertEquals(open(com.yourfinanceapp.app.ui.shell.Route.Debts), targets.of(db, "split", "s-1"))
        assertEquals(open(com.yourfinanceapp.app.ui.shell.Route.Challenges), targets.of(db, "challenge", "c-1"))
        // FR-NOT-011: the weekly summary leads to the transactions of the week it tells.
        assertEquals(open(com.yourfinanceapp.app.ui.shell.Route.WeekHistory("2026-03-02")), targets.of(db, "week", "2026-03-02"))
        assertEquals(com.yourfinanceapp.app.ui.notifications.Target.Gone, targets.of(db, "week", "not a date"))
        assertEquals(com.yourfinanceapp.app.ui.notifications.Target.Gone, targets.of(db, "debt", "gone"))
        assertEquals(com.yourfinanceapp.app.ui.notifications.Target.Nowhere, targets.of(db, "conversation", "x"))
        // Opening the entry of a friend request leads to the friends.
        db.notifications().upsert(NotificationEntity("n1", "friends", "T", "B", targetType = "friend_request", targetId = "r-1", createdAt = 1))
        assertTrue(notifications.open("n1")!!.targetExists)
    }

    @Test
    fun `AC-NOT-003-03 settings before the first download show the defaults`() = runBlocking {
        val api = FakeApi()
        val sync = NotificationSync(db, api, Identity(), Memo())
        assertFalse(sync.refreshPreferences())
        val shown = notifications.preferences().first()
        assertEquals(12, shown.size)
        assertTrue(shown.all { it.enabled })
        assertEquals(mapOf("usage_reminder" to "20:00", "weekly_summary" to "09:00", "planned_payments" to "09:00", "debts" to "09:00", "warranties" to "09:00"), shown.filter { it.reminderTime != null }.associate { it.type to it.reminderTime })
        // The server's settings replace them.
        api.remote = shown.map { if (it.type == "budgets") it.copy(enabled = false) else it }
        assertTrue(sync.refreshPreferences())
        assertEquals(false, db.notifications().preference("budgets")!!.enabled)
    }

    @Test
    fun `AC-NOT-003-03 a choice made before the first download stays, and the others get their defaults`() = runBlocking {
        assertEquals(RuleResult.ok(Unit), notifications.setEnabled("budgets", false))
        assertEquals(RuleResult.ok(Unit), notifications.setReminderTime("debts", LocalTime.of(7, 0)))
        assertEquals(false, db.notifications().preference("budgets")!!.enabled)
        assertEquals(true to "07:00", db.notifications().preference("debts")!!.let { it.enabled to it.reminderTime })
        NotificationSync(db, FakeApi(), Identity(), Memo()).refreshPreferences()
        val shown = notifications.preferences().first()
        assertEquals(12 to listOf("budgets"), shown.size to shown.filterNot { it.enabled }.map { it.type })
        assertEquals("07:00", shown.first { it.type == "debts" }.reminderTime)
    }

    @Test
    fun `AC-NOT-003-04 a reminder comes at any minute of the day, chosen offline`() = runBlocking {
        NotificationSync(db, FakeApi(), Identity(), Memo()).refreshPreferences()
        assertEquals(RuleResult.ok(Unit), notifications.setReminderTime("planned_payments", LocalTime.of(7, 0)))
        assertEquals("07:00", db.notifications().preference("planned_payments")!!.reminderTime)
        assertEquals("UpdateNotificationPreferences" to """{"reminderTimes":{"planned_payments":"07:00"}}""", outbox().last().let { it.type to it.payload })
        assertEquals(RuleResult.ok(Unit), notifications.setReminderTime("planned_payments", LocalTime.of(7, 30)))
        assertEquals("07:30" to """{"reminderTimes":{"planned_payments":"07:30"}}""", db.notifications().preference("planned_payments")!!.reminderTime to outbox().last().payload)
        assertEquals("BR-NOT-005", (notifications.setReminderTime("planned_payments", LocalTime.of(7, 30, 15)) as RuleResult.Rejected).violation.ruleId)
        // AC-NOT-003-05: event types have no time.
        assertEquals("BR-NOT-006", (notifications.setReminderTime("accounts", LocalTime.of(7, 0)) as RuleResult.Rejected).violation.ruleId)
    }

    @Test
    fun `DEC-204 up to three warranty reminders, each equal to or fewer days than the one before, offline`() = runBlocking {
        assertEquals(RuleResult.ok(Unit), notifications.setWarrantyReminders(listOf(30, 15, 3)))
        assertEquals("30,15,3", db.notifications().preference("warranties")!!.reminderDays)
        assertEquals("UpdateNotificationPreferences" to """{"reminderDays":{"warranties":[30,15,3]}}""", outbox().last().let { it.type to it.payload })
        assertEquals("BR-WAR-003", (notifications.setWarrantyReminders(listOf(3, 15)) as RuleResult.Rejected).violation.ruleId)
        assertEquals("BR-WAR-003", (notifications.setWarrantyReminders(listOf(30, 20, 10, 5)) as RuleResult.Rejected).violation.ruleId)
        assertEquals("30,15,3", db.notifications().preference("warranties")!!.reminderDays)
    }

    private class Shown : LocalPush {
        val titles = mutableListOf<String>()
        override fun show(notice: Notice): Boolean = titles.add(notice.title)
    }

    private object Texts : UnsyncedTexts {
        override fun title() = "Changes not uploaded"
        override fun body() = "A change could not be uploaded."
        override fun refused(ruleId: String, reason: String?) = "Refused: $ruleId $reason"
    }

    @Test
    fun `AC-XCT-007-03 a change that stops uploading notifies once on this device`() = runBlocking {
        val shown = Shown()
        val api = FakeCommandApi()
        val uploader = OutboxUploader(db, api, UnsyncedNotifier(NoticeBoard(db, shown), Texts))
        notifications.setEnabled("budgets", false)
        api.willAnswer(CommandResult.Rejected("BR-NOT-001", null))
        uploader.upload()
        uploader.upload()
        assertEquals(listOf("Changes not uploaded"), shown.titles)
        val entry = notifications.inbox().first().single()
        assertEquals("unsynced" to false, entry.type to entry.read)
        // BR-XCT-017: a refusal says why (the real texts turn the rule into words).
        assertEquals("Refused: BR-NOT-001 null", entry.body)
        // Opening it leads to the waiting change and uploads nothing: the queue is stopped anyway.
        val queued = outbox().size
        assertTrue(notifications.open(entry.id)!!.targetExists)
        assertEquals(queued, outbox().size)
        // BR-NOT-006: retried and stopped again is a new crossing.
        uploader.retry(outbox().first().position)
        api.willAnswer(CommandResult.Rejected("BR-NOT-001", null))
        uploader.upload()
        assertEquals(2, shown.titles.size)
    }

    @Test
    fun `BR-NOT-002 unsynced transactions turned off notify nothing`() = runBlocking {
        NotificationSync(db, FakeApi(), Identity(), Memo()).refreshPreferences()
        db.notifications().setEnabled("unsynced", false)
        val shown = Shown()
        val api = FakeCommandApi()
        notifications.setEnabled("budgets", false)
        api.willAnswer(CommandResult.Rejected("BR-NOT-001", null))
        OutboxUploader(db, api, UnsyncedNotifier(NoticeBoard(db, shown), Texts)).upload()
        assertEquals(emptyList<String>(), shown.titles)
        assertEquals(emptyList<NotificationEntity>(), notifications.inbox().first())
    }

    @Test
    fun `AC-NOT-003-02 turning a type off, offline, survives the next download`() = runBlocking {
        val api = FakeApi()
        val sync = NotificationSync(db, api, Identity(), Memo())
        sync.refreshPreferences()
        notifications.setEnabled("budgets", false)
        assertEquals("""{"preferences":{"budgets":true}}""".replace("true", "false"), outbox().last().payload)
        // Not uploaded yet: the server's older settings do not undo it.
        api.remote = db.notifications().preferences().map { it.copy(enabled = true) }
        sync.refreshPreferences()
        assertEquals(false, db.notifications().preference("budgets")!!.enabled)
    }

    @Test
    fun `ADR-0012 the device registers when its token, time zone or day changes`() = runBlocking {
        val api = FakeApi()
        val identity = Identity()
        var zone = ZoneId.of("America/Bogota")
        var day = LocalDate.parse("2026-03-10")
        val sync = NotificationSync(db, api, identity, Memo(), { zone }, { day })
        assertTrue(sync.registerDevice())
        assertTrue(sync.registerDevice())
        assertEquals(listOf<Triple<String, String?, String>>(Triple("install-1", "token-1", "America/Bogota")), api.registered)
        zone = ZoneId.of("Europe/Madrid")
        sync.registerDevice()
        identity.token = "token-2"
        sync.registerDevice()
        day = day.plusDays(1)
        sync.registerDevice()
        assertEquals(4, api.registered.size)
        // Signed out: nothing to register. Without a connection: tried again later.
        identity.account = null
        zone = ZoneId.of("UTC")
        assertTrue(sync.registerDevice())
        assertEquals(4, api.registered.size)
        identity.account = "uid-1"
        api.outcome = CallOutcome.FAILED
        assertFalse(sync.registerDevice())
        api.outcome = CallOutcome.DONE
        assertTrue(sync.registerDevice())
        assertEquals(6, api.registered.size)
    }

    @Test
    fun `BR-NOT-004 an entry that is gone, read twice, or about something gone`() = runBlocking {
        kotlin.test.assertNull(notifications.open("n-gone"))
        val wallet = account("Wallet")
        db.plans().upsertOccurrence(com.yourfinanceapp.app.core.db.OccurrenceEntity("o-1", "p-1", "2026-03-20"))
        db.notifications().upsert(NotificationEntity("n-acc", "accounts", "T", "B", createdAt = 1, targetType = "account", targetId = wallet))
        db.notifications().upsert(NotificationEntity("n-occ", "planned_payments", "T", "B", createdAt = 2, targetType = "occurrence", targetId = "o-1"))
        db.notifications().upsert(NotificationEntity("n-old", "planned_payments", "T", "B", createdAt = 3, targetType = "occurrence", targetId = "o-gone"))
        db.notifications().upsert(NotificationEntity("n-other", "goals", "T", "B", createdAt = 4, targetType = "goal", targetId = "g-1"))
        db.notifications().upsert(NotificationEntity("n-none", "goals", "T", "B", createdAt = 5))
        assertEquals(true, notifications.open("n-acc")!!.targetExists)
        assertEquals(true, notifications.open("n-occ")!!.targetExists)
        assertEquals(false, notifications.open("n-old")!!.targetExists)
        assertEquals(false, notifications.open("n-other")!!.targetExists)
        assertEquals(false, notifications.open("n-none")!!.targetExists)
        // Opened again: nothing more to tell the server.
        val queued = outbox().size
        notifications.open("n-acc")
        assertEquals(queued, outbox().size)
        // Marking all read with nothing unread sends nothing.
        notifications.markAllRead()
        notifications.markAllRead()
        assertEquals(queued, outbox().size)
        // Unknown types and times that do not go to the minute are refused.
        assertEquals("BR-NOT-001", (notifications.setEnabled("weather", false) as com.yourfinanceapp.rules.RuleResult.Rejected).violation.ruleId)
        assertEquals("BR-NOT-001", (notifications.setReminderTime("weather", java.time.LocalTime.of(9, 0)) as com.yourfinanceapp.rules.RuleResult.Rejected).violation.ruleId)
        assertEquals("BR-NOT-005", (notifications.setReminderTime("planned_payments", java.time.LocalTime.of(9, 30, 1)) as com.yourfinanceapp.rules.RuleResult.Rejected).violation.ruleId)
    }

    @Test
    fun `FR-NOT-004 a notification opens what it is about, and says it is gone when it was deleted`() = runBlocking {
        val wallet = account("Wallet", AccountType.CASH)
        db.planning().upsertBudget(com.yourfinanceapp.app.core.db.BudgetEntity("b-1", "Food", null, "monthly", null, null, 1_000, "COP", true, true))
        db.shopping().upsertList(com.yourfinanceapp.app.core.db.ShoppingListEntity("l-1", "me", "Party", "party", null, "COP"))
        val plans = com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases(db, Outbox(db.outbox()), clock, transactions)
        val rent = ok(plans.create(com.yourfinanceapp.app.planned.domain.PlannedPaymentInput(type = com.yourfinanceapp.rules.ledger.TransactionType.EXPENSE, name = "Rent", categoryId = restaurant, accountId = wallet,
            amountMinor = 1_000, currency = "COP", paymentMethod = com.yourfinanceapp.rules.ledger.PaymentMethod.CASH, paymentDate = LocalDate.parse("2026-03-20"))))
        val targets = com.yourfinanceapp.app.ui.notifications.NotificationTargets
        val open = com.yourfinanceapp.app.ui.notifications.Target::Open
        val expected = mapOf(
            "account" to wallet to com.yourfinanceapp.app.ui.shell.Route.AccountDetail(wallet),
            "planned_payment" to rent to com.yourfinanceapp.app.ui.shell.Route.PlannedDetail(rent),
            "occurrence" to db.plans().occurrencesOf(rent).first().id to com.yourfinanceapp.app.ui.shell.Route.PlannedDetail(rent),
            "budget" to "b-1" to com.yourfinanceapp.app.ui.shell.Route.EditBudget("b-1"),
            "list" to "l-1" to com.yourfinanceapp.app.ui.shell.Route.ShoppingListDetail("l-1"),
        )
        for ((about, route) in expected) {
            assertEquals(open(route), targets.of(db, about.first, about.second), about.first)
            assertEquals(com.yourfinanceapp.app.ui.notifications.Target.Gone, targets.of(db, about.first, "deleted"), about.first)
        }
    }
}
