package com.yourfinanceapp.app.notifications

import android.Manifest
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.NotificationManager.IMPORTANCE_DEFAULT
import android.app.NotificationManager.IMPORTANCE_HIGH
import android.app.NotificationManager.IMPORTANCE_NONE
import android.content.Context
import android.net.Uri
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.di.AppModule
import com.yourfinanceapp.app.notifications.domain.Notice
import com.yourfinanceapp.app.notifications.push.NoticeChannel
import com.yourfinanceapp.app.notifications.push.NotifyAccess
import com.yourfinanceapp.app.notifications.push.NotifyState
import com.yourfinanceapp.app.notifications.push.PhoneSettings
import com.yourfinanceapp.app.notifications.push.ReminderReceiver
import com.yourfinanceapp.app.notifications.push.SystemNotifications
import com.yourfinanceapp.app.notifications.push.SystemReminderAlarm
import com.yourfinanceapp.rules.notification.NotificationType
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/** What the phone lets the app notify (FR-NOT-008), its channels (ADR-0012) and the alarm of the next reminder (ADR-0044). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhoneNoticesTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val alarms = app.getSystemService(AlarmManager::class.java)
    private val alarm = SystemReminderAlarm(app)
    private val nine = Instant.parse("2026-03-11T14:00:00Z")

    private fun allow() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private fun silence(id: String) = manager.createNotificationChannel(NotificationChannel(id, id, IMPORTANCE_NONE))

    private fun set() = shadowOf(alarms).scheduledAlarms

    private fun importances() = manager.notificationChannels.associate { it.id to it.importance }

    @Test
    fun `ADR-0012 there is a channel for each kind, and those with a date or money appear over the screen`() {
        NoticeChannel.create(app)
        NoticeChannel.create(app)
        assertEquals(mapOf("reminders" to IMPORTANCE_HIGH, "alerts" to IMPORTANCE_HIGH, "people" to IMPORTANCE_DEFAULT, "habit" to IMPORTANCE_DEFAULT), importances())
        assertEquals("Reminders" to "Planned payments, debts and warranties", manager.getNotificationChannel("reminders").let { it.name to it.description })
        // Every type has one, and one that this version does not know is an alert.
        assertEquals(
            mapOf(
                "reminders" to setOf("planned_payments", "debts", "warranties"), "alerts" to setOf("accounts", "budgets", "goals", "unsynced"),
                "people" to setOf("sharing", "joint_account_activity", "friends"), "habit" to setOf("usage_reminder"),
            ),
            NotificationType.entries.groupBy({ NoticeChannel.of(it).id }, { it.code }).mapValues { it.value.toSet() },
        )
        assertEquals(NoticeChannel.ALERTS to NoticeChannel.HABIT, NoticeChannel.of("something_new") to NoticeChannel.of("usage_reminder"))
    }

    @Test
    fun `ADR-0012 who had silenced the only channel of the version before is not notified until they turn it on, and then every one sounds`() {
        allow()
        silence(NoticeChannel.SINGLE)
        NoticeChannel.create(app)
        assertEquals(setOf(NoticeChannel.SINGLE), importances().keys)
        assertFalse(NotifyAccess.read(app).allowed)
        assertFalse(SystemNotifications(app).show(Notice("n-1", "budgets", "Budget exceeded", "Food went over")))
        // Turned on in the phone's settings.
        manager.getNotificationChannel(NoticeChannel.SINGLE).importance = IMPORTANCE_DEFAULT
        assertTrue(NotifyAccess.read(app).allowed)
        assertTrue(SystemNotifications(app).show(Notice("n-1", "budgets", "Budget exceeded", "Food went over")))
        assertEquals(4 to IMPORTANCE_HIGH, importances().size to importances()["reminders"])
        assertFalse(NoticeChannel.SINGLE in importances())
    }

    @Test
    fun `FR-XCT-009 the channels are named in the language of the app, also after changing it`() {
        val language = AppModule.appLanguage(app)
        language.current = "es"
        assertEquals("Recordatorios", manager.getNotificationChannel("reminders").name)
        language.current = "en"
        assertEquals("Reminders", manager.getNotificationChannel("reminders").name)
    }

    @Test
    fun `FR-NOT-008 without the permission of Android 13 nothing can be notified, and once given everything can`() {
        val access = NotifyAccess(app)
        assertFalse(access.state.value.allowed)
        assertTrue(NotificationType.entries.none(access.state.value::can))
        allow()
        assertEquals(NotifyState(allowed = true, exact = access.state.value.exact), access.refresh())
        assertTrue(access.state.value.allowed && NotificationType.entries.all(access.state.value::can))
        // Silenced in the phone's settings, with the permission.
        shadowOf(manager).setNotificationsEnabled(false)
        assertFalse(access.refresh().allowed)
    }

    @Test
    @Config(sdk = [32])
    fun `FR-NOT-008 before Android 13 every app may notify until it is silenced`() {
        assertTrue(NotifyAccess.granted(app) && NotifyAccess.read(app).allowed)
        shadowOf(manager).setNotificationsEnabled(false)
        assertFalse(NotifyAccess.read(app).allowed)
    }

    @Test
    fun `AC-NOT-008-07 one kind silenced in the phone stops only its types, and all of them stop everything`() {
        allow()
        NoticeChannel.create(app)
        silence("alerts")
        val state = NotifyAccess.read(app)
        assertTrue(state.allowed)
        assertEquals(setOf("accounts", "budgets", "goals", "unsynced"), NotificationType.entries.filterNot(state::can).map { it.code }.toSet())
        // It is not shown, and the one that shows how they arrive takes a kind that is heard.
        val notifications = SystemNotifications(app)
        assertFalse(notifications.show(Notice("n-1", "budgets", "Budget exceeded", "Food went over")))
        assertTrue(notifications.example(R.string.notify_test_title))
        assertEquals(listOf("reminders"), shadowOf(manager).allNotifications.map { it.channelId })
        notifications.withdraw(SystemNotifications.EXAMPLE)
        // The one of a kind that was just turned on comes as that kind; silenced again, not as another one.
        assertTrue(notifications.example(R.string.notify_on, NoticeChannel.HABIT))
        assertEquals(listOf("habit"), shadowOf(manager).allNotifications.map { it.channelId })
        assertFalse(notifications.example(R.string.notify_on, NoticeChannel.ALERTS))
        notifications.withdraw(SystemNotifications.EXAMPLE)
        listOf("reminders", "people", "habit").forEach(::silence)
        assertFalse(NotifyAccess.read(app).allowed)
        assertFalse(notifications.example(R.string.notify_test_title))
    }

    @Test
    fun `AC-NOT-009-01 the alarm wakes the phone at the minute of the reminder, and there is only one`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        alarm.set(nine)
        alarm.set(nine.plusSeconds(60))
        val next = set().single()
        assertEquals(nine.plusSeconds(60).toEpochMilli() to AlarmManager.RTC_WAKEUP, next.triggerAtMs to next.type)
        assertTrue(next.isAllowWhileIdle && next.windowLengthMs == 0L)
        val signal = shadowOf(next.operation).savedIntent
        assertEquals(ReminderReceiver.DUE to ReminderReceiver::class.java.name, signal.action to signal.component!!.className)
        // Nothing is coming: nothing wakes the phone.
        alarm.set(null)
        assertTrue(set().isEmpty())
    }

    @Test
    fun `AC-NOT-008-10 without the leave for exact alarms it comes within ten minutes, also with the phone asleep`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        assertFalse(NotifyAccess.exact(app))
        alarm.set(nine)
        assertEquals(setOf(nine.toEpochMilli()), set().map { it.triggerAtMs }.toSet())
        assertEquals(setOf(SystemReminderAlarm.WINDOW_MS), set().map { it.windowLengthMs }.filter { it > 0 }.toSet())
        assertTrue(set().any { it.isAllowWhileIdle })
        // Given, only the exact one is left; without reminders, none.
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        alarm.set(nine)
        assertEquals(1, set().size)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        alarm.set(nine)
        alarm.set(null)
        assertTrue(set().isEmpty())
    }

    @Test
    @Config(sdk = [30])
    fun `AC-NOT-008-10 before Android 12 every alarm is exact`() {
        assertTrue(NotifyAccess.exact(app))
        alarm.set(nine)
        assertEquals(nine.toEpochMilli(), set().single().triggerAtMs)
    }

    @Test
    fun `AC-NOT-008-02 the settings of the phone open on this app, or on its page where there is no such screen`() {
        fun opened() = shadowOf(app).nextStartedActivity
        assertTrue(PhoneSettings.notifications(app))
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS to app.packageName, opened().let { it.action to it.getStringExtra(Settings.EXTRA_APP_PACKAGE) })
        assertTrue(PhoneSettings.exactAlarms(app))
        assertEquals(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM to Uri.parse("package:${app.packageName}"), opened().let { it.action to it.data })
        // One kind silenced: the switch of that one.
        assertTrue(PhoneSettings.notifications(app, NoticeChannel.ALERTS))
        assertEquals(
            listOf(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, app.packageName, "alerts"),
            opened().let { listOf(it.action, it.getStringExtra(Settings.EXTRA_APP_PACKAGE), it.getStringExtra(Settings.EXTRA_CHANNEL_ID)) },
        )
        // Its page, with its battery use.
        assertTrue(PhoneSettings.page(app))
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS to Uri.parse("package:${app.packageName}"), opened().let { it.action to it.data })
        // A phone without any of those screens.
        shadowOf(app).checkActivities(true)
        assertFalse(PhoneSettings.notifications(app))
        assertFalse(PhoneSettings.notifications(app, NoticeChannel.ALERTS))
        assertFalse(PhoneSettings.exactAlarms(app))
    }

    @Test
    fun `AC-NOT-008-11 a phone that restricts the app while it is closed is noticed when the user enters`() {
        allow()
        val access = NotifyAccess(app)
        assertFalse(access.state.value.restricted)
        shadowOf(app.getSystemService(ActivityManager::class.java)).setBackgroundRestricted(true)
        // Notifications are still allowed: what the server sends arrives.
        assertTrue(access.refresh().let { it.restricted && it.allowed })
    }

    @Test
    @Config(sdk = [27])
    fun `AC-NOT-008-11 before Android 9 no phone says so`() = assertFalse(NotifyAccess.restricted(app))

    @Test
    fun `NFR-REL-001 a phone whose notifications cannot be read counts as allowed and never closes the app`() {
        val broken = object : android.content.ContextWrapper(app) {
            override fun getSystemService(name: String): Any? = if (name == Context.NOTIFICATION_SERVICE) error("no service") else super.getSystemService(name)
        }
        assertTrue(NotifyAccess.read(broken).allowed)
    }
}
