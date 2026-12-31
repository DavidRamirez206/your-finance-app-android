package com.yourfinanceapp.app.notifications.push

import android.Manifest
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.applyCanvas
import androidx.core.graphics.createBitmap
import com.yourfinanceapp.app.MainActivity
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.Features
import com.yourfinanceapp.app.core.guarded
import com.yourfinanceapp.app.core.inAppLanguage
import com.yourfinanceapp.app.notifications.domain.LocalPush
import com.yourfinanceapp.app.notifications.domain.Notice
import com.yourfinanceapp.app.notifications.domain.PushAnswer
import com.yourfinanceapp.app.notifications.domain.PushHandler
import com.yourfinanceapp.app.notifications.domain.unbroken
import com.yourfinanceapp.app.ui.components.IconResources
import com.yourfinanceapp.rules.notification.NotificationType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * ADR-0012: the notifications of the app by how much they matter, so the user can silence one kind in the phone's settings
 * and keep the others. What has a date or is about money appears over whatever is on the screen; the rest only arrives.
 */
enum class NoticeChannel(val id: String, @StringRes val label: Int, @StringRes val about: Int, val importance: Int, val category: String) {
    REMINDERS("reminders", R.string.channel_reminders, R.string.channel_reminders_about, NotificationManager.IMPORTANCE_HIGH, NotificationCompat.CATEGORY_REMINDER),
    ALERTS("alerts", R.string.channel_alerts, R.string.channel_alerts_about, NotificationManager.IMPORTANCE_HIGH, NotificationCompat.CATEGORY_STATUS),
    PEOPLE("people", R.string.channel_people, R.string.channel_people_about, NotificationManager.IMPORTANCE_DEFAULT, NotificationCompat.CATEGORY_SOCIAL),
    HABIT("habit", R.string.channel_habit, R.string.channel_habit_about, NotificationManager.IMPORTANCE_DEFAULT, NotificationCompat.CATEGORY_REMINDER);

    companion object {
        /** The only channel until the version 1.1.1. */
        const val SINGLE = "notifications"

        /** The icon of a type is this and its code (ADR-0021). */
        const val ICON = "ntf_"

        /** Those of this build (DEC-214). */
        val used: List<NoticeChannel> get() = entries.filter { it != PEOPLE || Features.social }

        fun of(type: NotificationType): NoticeChannel = when (type) {
            NotificationType.PLANNED_PAYMENTS, NotificationType.DEBTS, NotificationType.WARRANTIES -> REMINDERS
            NotificationType.ACCOUNTS, NotificationType.BUDGETS, NotificationType.GOALS, NotificationType.UNSYNCED -> ALERTS
            NotificationType.SHARING, NotificationType.JOINT_ACCOUNT_ACTIVITY, NotificationType.FRIENDS -> PEOPLE
            NotificationType.USAGE_REMINDER, NotificationType.WEEKLY_SUMMARY -> HABIT
        }

        /** A type this version does not know yet is shown as an alert. */
        fun of(type: String): NoticeChannel = NotificationType.entries.firstOrNull { it.code == type }?.let(::of) ?: ALERTS

        /**
         * Creates the channels, or gives them their names in the language of the app. What the user silenced stays silenced: who
         * had silenced the only one gets these when they turn it on, since one born silenced would have no sound after that.
         */
        fun create(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            val single = manager.getNotificationChannel(SINGLE)
            if (single?.importance == NotificationManager.IMPORTANCE_NONE) return
            val texts = context.inAppLanguage()
            used.forEach { channel ->
                manager.createNotificationChannel(NotificationChannel(channel.id, texts.getString(channel.label), channel.importance).apply { description = texts.getString(channel.about) })
            }
            if (single != null) manager.deleteNotificationChannel(SINGLE)
        }
    }
}

/** FR-NOT-008: what the phone lets the app notify. */
data class NotifyState(
    /** False without the permission to notify, or with every notification of the app silenced in the phone's settings. */
    val allowed: Boolean = true,
    val silenced: Set<NoticeChannel> = emptySet(),
    /** Whether an alarm can go off at its exact minute (Android 12 and later let the user decide). */
    val exact: Boolean = true,
    /** The phone keeps the app from working while it is closed: its reminders wait until it is opened. */
    val restricted: Boolean = false,
) {
    /** Whether a notification of this [type] would be seen: without it, nothing about it can be set. */
    fun can(type: NotificationType): Boolean = allowed && NoticeChannel.of(type) !in silenced
}

/**
 * FR-NOT-008: whether the phone lets the app notify. It is read when the user enters the app and when the phone says that
 * it changed ([ReminderReceiver]); nothing asks at intervals.
 */
class NotifyAccess(private val context: Context) {
    private val current = MutableStateFlow(read(context))
    val state: StateFlow<NotifyState> = current

    fun refresh(): NotifyState = read(context).also { current.value = it }

    companion object {
        fun read(context: Context): NotifyState = guarded("phone notifications", NotifyState()) {
            val manager = NotificationManagerCompat.from(context)
            val used = NoticeChannel.used
            fun off(id: String) = manager.getNotificationChannelCompat(id)?.importance == NotificationManagerCompat.IMPORTANCE_NONE
            val silenced = if (off(NoticeChannel.SINGLE)) used.toSet() else used.filter { off(it.id) }.toSet()
            NotifyState(granted(context) && manager.areNotificationsEnabled() && silenced.size < used.size, silenced, exact(context), restricted(context))
        }

        /** Android 13 and later ask the user for the permission to notify; before, every app has it. */
        fun granted(context: Context): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        fun exact(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

        /** Android 9 and later: chosen by the user in the battery use of the app, or by the phone. */
        fun restricted(context: Context): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && context.getSystemService(ActivityManager::class.java).isBackgroundRestricted
    }
}

/** The screens of the phone where the user lets this app notify. Each one is false when the phone has no such screen. */
object PhoneSettings {
    /** Those of the app or, when only one [channel] is silenced, the switch of that one. */
    fun notifications(context: Context, channel: NoticeChannel? = null): Boolean =
        (channel != null && open(context, Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).putExtra(Settings.EXTRA_CHANNEL_ID, channel.id))) ||
            open(context, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) || page(context)

    /** ADR-0044: letting the reminders come at their exact minute (Android 12 and later). */
    fun exactAlarms(context: Context): Boolean =
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && open(context, Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, app(context)))) || page(context)

    /** The page of the app, with its battery use; also where the phone has no screen for the rest. */
    fun page(context: Context): Boolean = open(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app(context)))

    private fun app(context: Context): Uri = Uri.fromParts("package", context.packageName, null)

    // From the application and not from the screen: coming back is entering the app again (FR-NOT-008). On its own, so going
    // back returns to the app and not to a page of the settings that was open before.
    private fun open(context: Context, intent: Intent): Boolean = guarded("phone settings", false) {
        context.applicationContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        true
    }
}

/**
 * Shows the notifications of this device (FR-NOT-004), each on the channel of its type and in one group. Touching one
 * opens the app on what it is about. Where the phone does not let the app notify nothing is shown and nothing fails: the
 * entry is in the inbox all the same.
 */
class SystemNotifications(private val context: Context) : LocalPush {
    @android.annotation.SuppressLint("MissingPermission") // NotifyAccess looks at it first
    override fun show(notice: Notice): Boolean = guarded("show notification", false) {
        NoticeChannel.create(context)
        val channel = NoticeChannel.of(notice.type)
        val state = NotifyAccess.read(context)
        if (!state.allowed || channel in state.silenced) return@guarded false
        val builder = NotificationCompat.Builder(context, channel.id)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(context, R.color.notification))
            .setContentTitle(notice.title.unbroken())
            .setContentText(notice.body.unbroken())
            .setStyle(NotificationCompat.BigTextStyle().bigText(notice.body.unbroken()))
            .setCategory(channel.category)
            .setWhen(notice.at)
            .setShowWhen(true)
            .setGroup(GROUP)
            // The same one again, as when the server sends what the phone already showed, only replaces its text.
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(open(notice))
        // BR-NOT-009: each answer opens the app on its question, behind the lock when there is one: nothing is recorded from here.
        val texts = context.inAppLanguage()
        notice.answers.forEach { answer -> builder.addAction(0, texts.getString(labelOf(answer)), open(notice, answer)) }
        // BR-NOT-013: what can be answered can also wait, as an alarm; one without an entry of its own could not come again.
        if (notice.answers.isNotEmpty() && notice.targetId != null && notice.id != PushHandler.UNNAMED) builder.addAction(0, texts.getString(R.string.push_later), later(notice.id, notice.targetId))
        iconOf(notice.type)?.let(builder::setLargeIcon)
        NotificationManagerCompat.from(context).notify(notice.id, notice.id.hashCode(), builder.build())
        true
    }

    /** The icon of its kind on a disc, so what it is about is seen before it is read; none for a type this version does not know. */
    private fun iconOf(type: String): Bitmap? = guarded("notification icon", null) {
        val icon = IconResources.layers(context, NoticeChannel.ICON + type, feminine = false)?.let { ContextCompat.getDrawable(context, it.base) }?.mutate() ?: return@guarded null
        val size = context.resources.getDimensionPixelSize(android.R.dimen.notification_large_icon_width)
        val glyph = size * 5 / 9
        createBitmap(size, size).applyCanvas {
            drawCircle(size / 2f, size / 2f, size / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ContextCompat.getColor(context, R.color.notification) })
            icon.setTint(Color.WHITE)
            icon.setBounds((size - glyph) / 2, (size - glyph) / 2, (size + glyph) / 2, (size + glyph) / 2)
            icon.draw(this)
        }
    }

    /** FR-NOT-008: the user just allowed them: one that shows how they arrive, on [channel] or on the first one that they did not silence; false when the phone did not show it. */
    fun example(channel: NoticeChannel? = null): Boolean {
        val state = NotifyAccess.read(context)
        val type = NotificationType.entries.filter { state.can(it) && (channel ?: NoticeChannel.of(it)) == NoticeChannel.of(it) }.minByOrNull(NoticeChannel::of) ?: return false
        val texts = context.inAppLanguage()
        withdraw(EXAMPLE)
        return show(Notice(EXAMPLE, type.code, texts.getString(R.string.notify_on), texts.getString(R.string.notify_on_body)))
    }

    override fun withdraw(id: String) {
        guarded("remove notification", Unit) { NotificationManagerCompat.from(context).cancel(id, id.hashCode()) }
    }

    /** DEC-159: what a previous account left in the notification shade goes when signing out. */
    override fun clearAll() {
        guarded("clear notifications", Unit) { NotificationManagerCompat.from(context).cancelAll() }
    }

    private fun labelOf(answer: PushAnswer): Int = when (answer) {
        PushAnswer.PAY -> R.string.push_pay
        PushAnswer.RECEIVE -> R.string.push_receive
        PushAnswer.SKIP -> R.string.pln_skip
    }

    /**
     * The app on the entry it is about; what was being typed in it stays. It is the screen itself and not the entry of the
     * launcher, which is another one with each theme: the one of the theme before no longer opens.
     */
    private fun open(notice: Notice, answer: PushAnswer? = null): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_NOTIFICATION, notice.id)
        notice.targetType?.let { intent.putExtra(EXTRA_TARGET_TYPE, it) }
        notice.targetId?.let { intent.putExtra(EXTRA_TARGET_ID, it) }
        answer?.let { intent.putExtra(EXTRA_ANSWER, it.code) }
        // One request per answer: with the same one, the last would replace the others.
        return PendingIntent.getActivity(context, (notice.id + answer?.code.orEmpty()).hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    /** BR-NOT-013: it does not open the app: the phone notes it and takes the notification away until then. */
    private fun later(id: String, occurrenceId: String): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.POSTPONE).putExtra(EXTRA_NOTIFICATION, id).putExtra(EXTRA_TARGET_ID, occurrenceId)
        return PendingIntent.getBroadcast(context, (id + ReminderReceiver.POSTPONE).hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    companion object {
        const val GROUP = "com.yourfinanceapp.notifications"
        const val EXAMPLE = "example"
        const val EXTRA_NOTIFICATION = "notificationId"
        const val EXTRA_TARGET_TYPE = "targetType"
        const val EXTRA_TARGET_ID = "targetId"
        const val EXTRA_ANSWER = "answer"
    }
}
