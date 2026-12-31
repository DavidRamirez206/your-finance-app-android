package com.yourfinanceapp.app.notifications.push

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.guarded
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.inAppLanguage
import com.yourfinanceapp.app.notifications.domain.NoticeBoard
import com.yourfinanceapp.app.notifications.domain.NoticeWatch
import com.yourfinanceapp.app.notifications.domain.ReminderAlarm
import com.yourfinanceapp.app.ui.components.timeText
import dagger.hilt.android.AndroidEntryPoint
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ADR-0044: the alarm of the phone for the next reminder, as the one of a clock: the phone wakes the app at that moment,
 * open or closed, with or without a connection. Where the user has not let the app set exact alarms, the phone chooses the
 * moment within the ten minutes after it.
 */
class SystemReminderAlarm(private val context: Context) : ReminderAlarm {
    private val alarms get() = context.getSystemService(AlarmManager::class.java)

    override fun set(at: Instant?) = guarded("reminder alarm", Unit) {
        val spare = signal(SPARE)
        alarms.cancel(spare)
        if (at == null) return@guarded alarms.cancel(signal(NEXT))
        val moment = at.toEpochMilli()
        if (NotifyAccess.exact(context)) {
            try {
                return@guarded alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, moment, signal(NEXT))
            } catch (e: SecurityException) {
                // The user took the leave away meanwhile: it is set as without it.
            }
        }
        alarms.setWindow(AlarmManager.RTC_WAKEUP, moment, WINDOW_MS, signal(NEXT))
        // A window waits for a sleeping phone to wake up; this one does not, although the phone may delay it more.
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, moment, spare)
    }

    private fun signal(request: Int): PendingIntent = PendingIntent.getBroadcast(
        context, request, Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.DUE), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val WINDOW_MS = 10 * 60_000L
        private const val NEXT = 1
        private const val SPARE = 2
    }
}

/**
 * ADR-0044: what the phone tells the app, open or closed, about its reminders: their moment came; the phone was turned on,
 * its clock or time zone changed or the app was updated, which lose or move the alarm; the user let the app notify, or
 * stopped it, in the phone's settings; or they asked a reminder to come again later (BR-NOT-013).
 */
@AndroidEntryPoint
class ReminderReceiver : BroadcastReceiver() {
    @Inject lateinit var access: NotifyAccess
    @Inject lateinit var watch: dagger.Lazy<NoticeWatch>
    @Inject lateinit var board: dagger.Lazy<NoticeBoard>

    override fun onReceive(context: Context, intent: Intent) {
        val pending: PendingResult? = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                if (intent.action == POSTPONE) guardedSuspend("postpone reminder", null) { postponed(context, intent, board.get()) }?.let { said ->
                    withContext(Dispatchers.Main) { Toast.makeText(context.applicationContext, said, Toast.LENGTH_LONG).show() }
                }
                guardedSuspend("reminder signal", Unit) { access.refresh(); watch.get().look() }
            } finally {
                pending?.finish()
            }
        }
    }

    companion object {
        const val DUE = "com.yourfinanceapp.app.REMINDER_DUE"
        const val POSTPONE = "com.yourfinanceapp.app.REMINDER_POSTPONED"

        /** Postpones the reminder of [intent] and answers what to say: the notification is gone and the app does not open. Null when it is about none. */
        suspend fun postponed(context: Context, intent: Intent, board: NoticeBoard): String? {
            val id = intent.getStringExtra(SystemNotifications.EXTRA_NOTIFICATION) ?: return null
            val at = board.postpone(id, intent.getStringExtra(SystemNotifications.EXTRA_TARGET_ID) ?: return null)
            val texts = context.inAppLanguage()
            if (at == null) return texts.getString(R.string.push_later_failed)
            return texts.getString(R.string.push_later_done, timeText(context, Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalTime(), texts.resources.configuration.locales[0]))
        }
    }
}
