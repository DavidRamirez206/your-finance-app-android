package com.yourfinanceapp.app.notifications

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.notifications.domain.IncomingPush
import com.yourfinanceapp.app.notifications.domain.LocalPush
import com.yourfinanceapp.app.notifications.domain.PushHandler
import com.yourfinanceapp.app.notifications.push.PushChannel
import com.yourfinanceapp.app.notifications.push.SystemNotifications
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pushes and notifications of the device (FR-NOT-004, ADR-0029, BR-NOT-008), with the system's notifications of Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class PushTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val manager get() = app.getSystemService(NotificationManager::class.java)

    private class Shown : LocalPush {
        val shown = mutableListOf<List<String?>>()
        var fail = false
        override fun show(id: String, title: String, body: String) = show(id, title, body, null, null)
        override fun show(id: String, title: String, body: String, targetType: String?, targetId: String?) {
            check(!fail) { "permission withdrawn" }
            shown += listOf(id, title, body, targetType, targetId)
        }
    }

    private val shown = Shown()
    private var syncs = 0
    private val handler = PushHandler(shown) { syncs++ }

    private fun allow(granted: Boolean) {
        val shadow = shadowOf(app)
        if (granted) shadow.grantPermissions(Manifest.permission.POST_NOTIFICATIONS) else shadow.denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @Test
    fun `BR-NOT-008 a change notice shows nothing and only starts a sync`() {
        handler.received(IncomingPush(mapOf("type" to "changes"), "Title", "Body"))
        assertTrue(shown.shown.isEmpty())
        assertEquals(1, syncs)
    }

    @Test
    fun `AC-XCT-012-01 the notice of a change to a shared list shows nothing and downloads it`() {
        handler.received(IncomingPush(mapOf("type" to "changes"), null, null))
        assertTrue(shown.shown.isEmpty())
        assertEquals(1, syncs)
    }

    @Test
    fun `FR-NOT-004 a notification is shown on its entry, with its target, and starts a sync`() {
        val id = "5b1f9a3e-2c4b-4c1e-9d2a-3b6f0a8e1d42"
        handler.received(IncomingPush(mapOf("notificationId" to id, "type" to "budgets", "targetType" to "budget", "targetId" to "b-1"), " Budget exceeded ", "Food went over"))
        assertEquals<List<List<String?>>>(listOf(listOf(id, "Budget exceeded", "Food went over", "budget", "b-1")), shown.shown)
        assertEquals(1, syncs)
    }

    @Test
    fun `FR-NOT-004 unexpected data - no text, blank text, bad ids, long texts - never closes the app`() {
        handler.received(IncomingPush(emptyMap(), null, null))
        handler.received(IncomingPush(mapOf("notificationId" to "x"), "Title", "   "))
        handler.received(IncomingPush(mapOf("notificationId" to "x"), "", "Body"))
        assertTrue(shown.shown.isEmpty())
        handler.received(IncomingPush(mapOf("notificationId" to "../../etc", "targetType" to "a b", "targetId" to "t-1"), "T".repeat(500), "B".repeat(5_000)))
        val (id, title, body, targetType, targetId) = shown.shown.single()
        assertEquals(PushHandler.UNNAMED, id)
        assertEquals(PushHandler.MAX_TITLE, title!!.length)
        assertEquals(PushHandler.MAX_BODY, body!!.length)
        assertNull(targetType)
        assertNull(targetId)
        // The notification could not be shown: the sync still starts.
        shown.fail = true
        handler.received(IncomingPush(mapOf("notificationId" to "n-2"), "Title", "Body"))
        assertEquals(5, syncs)
        // A sync that cannot be scheduled is not a crash either.
        PushHandler(shown) { error("work manager unavailable") }.received(IncomingPush(mapOf("type" to "changes"), null, null))
    }

    @Test
    fun `ADR-0012 a new push token starts the sync that registers it, a blank one does not`() {
        handler.tokenChanged("token-2")
        handler.tokenChanged(" ")
        assertEquals(1, syncs)
    }

    @Test
    fun `ADR-0012 the channel is created once, named in the user's language`() {
        PushChannel.create(app)
        PushChannel.create(app)
        assertEquals(listOf(PushChannel.ID), manager.notificationChannels.map { it.id })
        assertEquals("Notifications", manager.getNotificationChannel(PushChannel.ID).name)
    }

    @Test
    @Config(qualifiers = "es")
    fun `FR-XCT-009 the channel and the texts of the device are in Spanish when the app is`() {
        PushChannel.create(app)
        assertEquals("Notificaciones", manager.getNotificationChannel(PushChannel.ID).name)
        assertEquals("Cambios sin sincronizar", app.getString(R.string.notification_unsynced_title))
        assertEquals("Datos descargados de nuevo", app.getString(R.string.notification_data_restart_title))
    }

    @Test
    fun `FR-NOT-004 a notification is shown in the group, opens the app on its entry when touched, and is replaced by its id`() {
        allow(true)
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(app.packageName)
            .setComponent(ComponentName(app.packageName, "com.yourfinanceapp.app.DebugActivity"))
        shadowOf(app.packageManager).addResolveInfoForIntent(launcher, android.content.pm.ResolveInfo().apply {
            activityInfo = android.content.pm.ActivityInfo().apply { packageName = app.packageName; name = "com.yourfinanceapp.app.DebugActivity" }
        })
        val notifications = SystemNotifications(app)
        notifications.show("n-1", "Budget exceeded", "Food went over", "budget", "b-1")
        notifications.show("n-1", "Budget exceeded", "Food went over again", "budget", "b-1")
        notifications.show("n-2", "Changes not uploaded", "A change could not be uploaded.")
        val active = shadowOf(manager).allNotifications
        assertEquals(2, active.size)
        val first = active.first { it.extras.getString("android.text") == "Food went over again" }
        assertEquals(SystemNotifications.GROUP, first.group)
        assertEquals(PushChannel.ID, first.channelId)
        assertTrue(first.flags and android.app.Notification.FLAG_AUTO_CANCEL != 0)
        val opened = shadowOf(first.contentIntent).savedIntent
        assertNotNull(opened)
        assertEquals("n-1", opened.getStringExtra(SystemNotifications.EXTRA_NOTIFICATION))
        assertEquals("budget", opened.getStringExtra(SystemNotifications.EXTRA_TARGET_TYPE))
        assertEquals("b-1", opened.getStringExtra(SystemNotifications.EXTRA_TARGET_ID))
        val second = active.first { it.extras.getString("android.title") == "Changes not uploaded" }
        assertNull(shadowOf(second.contentIntent).savedIntent.getStringExtra(SystemNotifications.EXTRA_TARGET_TYPE))
    }

    @Test
    fun `FR-NOT-004 without the permission to notify nothing is shown and nothing fails`() {
        allow(false)
        SystemNotifications(app).show("n-1", "Budget exceeded", "Food went over")
        assertTrue(shadowOf(manager).allNotifications.isEmpty())
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.S])
    fun `FR-NOT-004 before Android 13 no permission is asked, and a build without a screen shows it without an action`() {
        SystemNotifications(app).show("n-1", "Budget exceeded", "Food went over")
        val shown = shadowOf(manager).allNotifications.single()
        assertEquals("Budget exceeded", shown.extras.getString("android.title"))
    }

    @Test
    fun `AC-CHT-006-01 a chat message shows one notification per chat with how many are new`() {
        val counts = mutableMapOf<String, Int>()
        val chats = mutableListOf<List<Any>>()
        val local = object : LocalPush {
            override fun show(id: String, title: String, body: String) = Unit
            override fun showChat(conversationId: String, title: String, body: String, newMessages: Int) {
                chats += listOf(conversationId, title, body, newMessages)
            }
        }
        val chatHandler = PushHandler(local, { conversation -> (counts[conversation] ?: 0).plus(1).also { counts[conversation] = it } }) { syncs++ }
        val data = mapOf("type" to "chat", "conversationId" to "c-1", "messageId" to "m-1", "title" to "Ana Pérez", "body" to "Hi")
        chatHandler.received(IncomingPush(data, null, null))
        chatHandler.received(IncomingPush(data + ("body" to "Are you there?"), null, null))
        assertEquals(listOf(listOf<Any>("c-1", "Ana Pérez", "Hi", 1), listOf<Any>("c-1", "Ana Pérez", "Are you there?", 2)), chats)
        assertEquals(2, syncs)
        // Without its chat or its text nothing is shown; the sync still runs.
        chatHandler.received(IncomingPush(mapOf("type" to "chat", "conversationId" to "bad id", "title" to "x", "body" to "y"), null, null))
        chatHandler.received(IncomingPush(mapOf("type" to "chat", "conversationId" to "c-1", "title" to " ", "body" to "y"), null, null))
        chatHandler.received(IncomingPush(mapOf("type" to "chat", "conversationId" to "c-1", "title" to "x"), null, null))
        chatHandler.received(IncomingPush(mapOf("type" to "chat", "conversationId" to "c-1", "title" to "x", "body" to " "), null, null))
        chatHandler.received(IncomingPush(mapOf("type" to "chat", "conversationId" to "c-1", "body" to "y"), null, null))
        chatHandler.received(IncomingPush(mapOf("type" to "chat", "title" to "x", "body" to "y"), null, null))
        assertEquals(2, chats.size)
        assertEquals(8, syncs)
        // The default way to show it is an ordinary notification on the chat.
        PushHandler(shown) { syncs++ }.received(IncomingPush(data, null, null))
        assertEquals(listOf<String?>("c-1", "Ana Pérez", "Hi", "conversation", "c-1"), shown.shown.last())
    }

    @Test
    fun `DEC-156 the system notification of a chat is replaced by the next and counts the new messages`() {
        allow(true)
        val notifications = SystemNotifications(app)
        notifications.showChat("c-1", "Ana Pérez", "Hi", 1)
        notifications.showChat("c-1", "Ana Pérez", "Are you there?", 3)
        val posted = shadowOf(manager).allNotifications
        assertEquals(1, posted.size)
        assertEquals("3 new messages", posted.single().extras.getCharSequence(android.app.Notification.EXTRA_SUB_TEXT).toString())
        allow(false)
        notifications.showChat("c-2", "Luis", "Hey", 1)
        assertEquals(1, shadowOf(manager).allNotifications.size)
    }
}
