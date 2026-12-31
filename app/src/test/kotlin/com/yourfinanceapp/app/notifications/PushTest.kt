package com.yourfinanceapp.app.notifications

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.LanguageMemo
import com.yourfinanceapp.app.notifications.domain.IncomingPush
import com.yourfinanceapp.app.notifications.domain.LocalPush
import com.yourfinanceapp.app.notifications.domain.Notice
import com.yourfinanceapp.app.notifications.domain.PushAnswer
import com.yourfinanceapp.app.notifications.domain.PushHandler
import com.yourfinanceapp.app.notifications.push.ReminderReceiver
import com.yourfinanceapp.app.notifications.push.ResourceUnsyncedTexts
import com.yourfinanceapp.app.notifications.push.SystemNotifications
import com.yourfinanceapp.app.settings.domain.AppLanguage
import com.yourfinanceapp.rules.notification.NotificationType
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Pushes and notifications of the device (FR-NOT-004, ADR-0029, BR-NOT-008), with the system's notifications of Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class PushTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val manager get() = app.getSystemService(NotificationManager::class.java)

    private val shown = mutableListOf<Notice>()
    private val raised = mutableListOf<Notice>()
    private var broken = false
    private var syncs = 0
    private val local = LocalPush { check(!broken) { "permission withdrawn" }; shown.add(it) }
    private val handler = PushHandler(local, raise = { check(!broken) { "database closed" }; raised += it }) { syncs++ }

    private fun PushHandler.receive(data: Map<String, String>, title: String? = null, body: String? = null) = runBlocking { received(IncomingPush(data, title, body)) }

    private fun allow(granted: Boolean) {
        val shadow = shadowOf(app)
        if (granted) shadow.grantPermissions(Manifest.permission.POST_NOTIFICATIONS) else shadow.denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun budget(id: String = "n-1", body: String = "Food went over") = Notice(id, "budgets", "Budget exceeded", body, "budget", "b-1")

    @Test
    fun `BR-NOT-008 a change notice shows nothing and only starts a sync`() {
        handler.receive(mapOf("type" to "changes"), "Title", "Body")
        assertTrue(shown.isEmpty() && raised.isEmpty())
        assertEquals(1, syncs)
    }

    @Test
    fun `AC-XCT-012-01 the notice of a change to a shared list shows nothing and downloads it`() {
        handler.receive(mapOf("type" to "changes"))
        assertTrue(shown.isEmpty() && raised.isEmpty())
        assertEquals(1, syncs)
    }

    @Test
    fun `FR-NOT-004 a notification goes to the inbox of the phone with its type and its target, and starts a sync`() {
        val id = "5b1f9a3e-2c4b-4c1e-9d2a-3b6f0a8e1d42"
        // As the server sends it (only data) and as the messaging library hands over one with a text of its own.
        handler.receive(mapOf("notificationId" to id, "type" to "budgets", "title" to " Budget exceeded ", "body" to "Food went over", "targetType" to "budget", "targetId" to "b-1"))
        handler.receive(mapOf("notificationId" to id, "type" to "budgets", "targetType" to "budget", "targetId" to "b-1"), " Budget exceeded ", "Food went over")
        // What is compared is what it says, not when it came.
        assertEquals(List(2) { budget(id).copy(at = 0) }, raised.map { it.copy(at = 0) })
        assertTrue(shown.isEmpty())
        assertEquals(2, syncs)
    }

    @Test
    fun `FR-NOT-004 unexpected data - no text, blank text, bad ids, long texts - never closes the app`() {
        handler.receive(emptyMap())
        handler.receive(mapOf("notificationId" to "x"), "Title", "   ")
        handler.receive(mapOf("notificationId" to "x"), "", "Body")
        assertTrue(shown.isEmpty() && raised.isEmpty())
        // Without an entry to write it is shown by itself.
        handler.receive(mapOf("notificationId" to "../../etc", "type" to "a b", "targetType" to "a b", "targetId" to "t-1"), "T".repeat(500), "B".repeat(5_000))
        val notice = shown.single()
        assertEquals(listOf(PushHandler.UNNAMED, "", null, null), listOf(notice.id, notice.type, notice.targetType, notice.targetId))
        assertEquals(PushHandler.MAX_TITLE to PushHandler.MAX_BODY, notice.title.length to notice.body.length)
        assertTrue(raised.isEmpty())
        // The notification could neither be written nor shown: the sync still starts.
        broken = true
        handler.receive(mapOf("notificationId" to "n-2"), "Title", "Body")
        assertEquals(5, syncs)
        // A sync that cannot be scheduled is not a crash either.
        PushHandler(local, raise = {}) { error("work manager unavailable") }.receive(mapOf("type" to "changes"))
    }

    @Test
    fun `FR-NOT-004 a push that cannot be written in the inbox is shown all the same`() {
        val handler = PushHandler(local, raise = { error("database closed") }) { syncs++ }
        handler.receive(mapOf("notificationId" to "n-1", "type" to "budgets", "title" to "Budget exceeded", "body" to "Food went over"))
        assertEquals(listOf("n-1" to "Budget exceeded"), shown.map { it.id to it.title })
        assertEquals(1, syncs)
    }

    @Test
    fun `BR-NOT-009 BR-NOT-013 a reminder with answers is shown by the app, each answer opening its question, and can come again later`() {
        allow(true)
        val notifications = SystemNotifications(app)
        val push = PushHandler(notifications, raise = { notifications.show(it) }) { syncs++ }
        fun data(vararg more: Pair<String, String>) =
            mapOf("notificationId" to "n-1", "type" to "planned_payments", "title" to "Planned payment", "body" to "Rent", "targetType" to "occurrence", "targetId" to "o-1") + more
        push.receive(data("answers" to "pay,skip,delete"))
        val shown = shadowOf(manager).allNotifications.single()
        assertEquals("Rent", shown.extras.getString("android.text"))
        assertEquals(listOf("Pay", "Skip", "In 2 hours"), shown.actions.map { it.title.toString() })
        // Postponing does not open the app: it goes to the one that listens to the reminders.
        val later = shown.actions.last().actionIntent
        assertTrue(later.isBroadcast && !shown.actions.first().actionIntent.isBroadcast)
        assertEquals(
            listOf(ReminderReceiver.POSTPONE, ReminderReceiver::class.java.name, "n-1", "o-1"),
            shadowOf(later).savedIntent.let { listOf(it.action, it.component!!.className, it.getStringExtra(SystemNotifications.EXTRA_NOTIFICATION), it.getStringExtra(SystemNotifications.EXTRA_TARGET_ID)) },
        )
        val intents = shown.actions.take(2).map { shadowOf(it.actionIntent).savedIntent }
        assertEquals(listOf("pay", "skip"), intents.map { it.getStringExtra(SystemNotifications.EXTRA_ANSWER) })
        assertEquals(listOf("o-1", "o-1"), intents.map { it.getStringExtra(SystemNotifications.EXTRA_TARGET_ID) })
        assertNull(shadowOf(shown.contentIntent).savedIntent.getStringExtra(SystemNotifications.EXTRA_ANSWER))
        notifications.withdraw("n-1")
        assertTrue(shadowOf(manager).allNotifications.isEmpty())
        // An income is received, and only a planned payment can be answered.
        push.receive(data("answers" to "receive,skip"))
        assertEquals(listOf("Received", "Skip", "In 2 hours"), shadowOf(manager).allNotifications.single().actions.map { it.title.toString() })
        push.receive(data("answers" to "pay", "targetType" to "budget"))
        assertNull(shadowOf(manager).allNotifications.single().actions)
        // One without an identity could not come again.
        notifications.clearAll()
        push.receive(data("answers" to "pay,skip", "notificationId" to "../etc"))
        assertEquals(listOf("Pay", "Skip"), shadowOf(manager).allNotifications.single().actions.map { it.title.toString() })
    }

    @Test
    fun `UI-NOT-001 a notification has the icon of its type, and one of a type the app does not know has none`() {
        allow(true)
        val notifications = SystemNotifications(app)
        fun icon(type: String) = notifications.run { clearAll(); show(Notice("n-1", type, "Title", "Body")); shadowOf(manager).allNotifications.single().getLargeIcon() }
        NotificationType.entries.forEach { assertNotNull(icon(it.code), it.code) }
        assertNull(icon("something_new"))
    }

    @Test
    fun `ADR-0012 a new push token starts the sync that registers it, a blank one does not`() {
        handler.tokenChanged("token-2")
        handler.tokenChanged(" ")
        assertEquals(1, syncs)
    }

    @Test
    fun `FR-NOT-004 a notification is shown in the group, opens the app on its entry when touched, and is replaced by its id`() {
        allow(true)
        val notifications = SystemNotifications(app)
        assertTrue(notifications.show(budget()))
        assertTrue(notifications.show(budget(body = "Food went over again")))
        assertTrue(notifications.show(Notice("n-2", "unsynced", "Changes not uploaded", "A change could not be uploaded.")))
        val active = shadowOf(manager).allNotifications
        assertEquals(2, active.size)
        val first = active.first { it.extras.getString("android.text") == "Food went over again" }
        assertEquals(SystemNotifications.GROUP, first.group)
        assertEquals("alerts", first.channelId)
        assertTrue(first.flags and android.app.Notification.FLAG_AUTO_CANCEL != 0)
        val opened = shadowOf(first.contentIntent).savedIntent
        assertNotNull(opened)
        assertEquals("n-1", opened.getStringExtra(SystemNotifications.EXTRA_NOTIFICATION))
        assertEquals("budget", opened.getStringExtra(SystemNotifications.EXTRA_TARGET_TYPE))
        assertEquals("b-1", opened.getStringExtra(SystemNotifications.EXTRA_TARGET_ID))
        // The screen itself: the entry of the launcher is another one with each theme, and the one before stops opening.
        assertEquals("com.yourfinanceapp.app.MainActivity", opened.component!!.className)
        val second = active.first { it.extras.getString("android.title") == "Changes not uploaded" }
        assertNull(shadowOf(second.contentIntent).savedIntent.getStringExtra(SystemNotifications.EXTRA_TARGET_TYPE))
        notifications.clearAll()
        assertTrue(shadowOf(manager).allNotifications.isEmpty())
    }

    @Test
    fun `FR-NOT-004 without the permission to notify nothing is shown and nothing fails`() {
        allow(false)
        assertFalse(SystemNotifications(app).show(budget()))
        assertTrue(shadowOf(manager).allNotifications.isEmpty())
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.S])
    fun `FR-NOT-004 before Android 13 no permission is needed`() {
        assertTrue(SystemNotifications(app).show(budget()))
        val shown = shadowOf(manager).allNotifications.single()
        assertEquals("Budget exceeded", shown.extras.getString("android.title"))
    }

    @Test
    fun `BR-NOT-009 the answers of a payment, of an income and of a shared expense`() {
        assertEquals(listOf(PushAnswer.PAY, PushAnswer.SKIP), PushAnswer.listOf(" pay, skip ,pay"))
        assertEquals(emptyList(), PushAnswer.listOf(null))
    }

    @Test
    fun `FR-XCT-009 what shows outside the screens is in the language of the app, not of the phone`() {
        allow(true)
        val language = AppLanguage { LanguageMemo.keep(app, it) }
        val texts = ResourceUnsyncedTexts(app)
        // Until the app opens for the first time, the language of the phone.
        assertEquals("Changes not uploaded", texts.title())
        language.current = "es"
        assertEquals("Cambios sin sincronizar", texts.title())
        assertTrue(texts.refused("BR-ACC-004", null).contains("saldo", ignoreCase = true))
        // The one that shows how they arrive (FR-NOT-008).
        val notifications = SystemNotifications(app)
        assertTrue(notifications.example())
        assertEquals("Notificaciones activadas", shadowOf(manager).allNotifications.single().extras.getString("android.title"))
        language.current = "en"
        assertTrue(notifications.example())
        assertEquals("Notifications are on", shadowOf(manager).allNotifications.single().extras.getString("android.title"))
    }
}
