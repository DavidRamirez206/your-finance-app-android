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
    fun `AC-NOT-003-03 settings before the first download show the defaults`() = runBlocking {
        val api = FakeApi()
        val sync = NotificationSync(db, api, Identity(), Memo())
        assertFalse(sync.refreshPreferences())
        val shown = notifications.preferences().first()
        assertEquals(9, shown.size)
        assertTrue(shown.all { it.enabled })
        assertEquals(mapOf("usage_reminder" to "20:00", "planned_payments" to "09:00"), shown.filter { it.reminderTime != null }.associate { it.type to it.reminderTime })
        // The server's settings replace them.
        api.remote = shown.map { if (it.type == "budgets") it.copy(enabled = false) else it }
        assertTrue(sync.refreshPreferences())
        assertEquals(false, db.notifications().preference("budgets")!!.enabled)
    }

    @Test
    fun `AC-NOT-003-04 reminder times in steps of 15 minutes, offline`() = runBlocking {
        NotificationSync(db, FakeApi(), Identity(), Memo()).refreshPreferences()
        assertEquals(RuleResult.ok(Unit), notifications.setReminderTime("planned_payments", LocalTime.of(7, 30)))
        assertEquals("07:30", db.notifications().preference("planned_payments")!!.reminderTime)
        assertEquals("UpdateNotificationPreferences" to """{"reminderTimes":{"planned_payments":"07:30"}}""", outbox().last().let { it.type to it.payload })
        assertEquals("BR-NOT-005", (notifications.setReminderTime("planned_payments", LocalTime.of(7, 40)) as RuleResult.Rejected).violation.ruleId)
        assertEquals("BR-NOT-005", (notifications.setReminderTime("accounts", LocalTime.of(7, 30)) as RuleResult.Rejected).violation.ruleId)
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
}
