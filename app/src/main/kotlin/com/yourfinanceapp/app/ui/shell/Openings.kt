package com.yourfinanceapp.app.ui.shell

import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.yourfinanceapp.app.notifications.domain.PushAnswer
import com.yourfinanceapp.app.notifications.push.SystemNotifications
import com.yourfinanceapp.rules.ledger.TransactionType

/** What a touched notification is about, by itself: its inbox entry may not have been downloaded yet. */
data class PushTarget(val type: String, val id: String, val answer: PushAnswer?)

/**
 * What the app was opened for from outside: a touched notification (FR-NOT-004) or a widget (FR-HOM-015).
 * Each waits until the app is unlocked and signed in, and is followed once: turning the phone does not repeat it.
 */
class Openings {
    /** The inbox entry of the touched notification. */
    var notification by mutableStateOf<String?>(null)
        private set

    /** What that notification is about and the answer chosen on it (BR-NOT-009), as the push carried them. */
    private var target: PushTarget? = null

    /** The type of the transaction to record. */
    var record by mutableStateOf<TransactionType?>(null)
        private set

    /** The screen a widget opens, as `WidgetScreens` names it. */
    var screen by mutableStateOf<String?>(null)
        private set

    fun start(intent: Intent?, saved: Bundle?) {
        // Brought back from the recent apps, Android hands over the old intent again: it was followed already.
        val again = intent != null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (saved == null) { if (!again) take(intent) } else read(saved)
    }

    fun take(intent: Intent?) = read(intent?.extras ?: Bundle.EMPTY)

    /** Anything can call the app: a type it does not know opens nothing else. */
    private fun read(from: Bundle) {
        val record = from.getString(EXTRA_RECORD)
        val screen = from.getString(EXTRA_SCREEN)
        from.getString(SystemNotifications.EXTRA_NOTIFICATION)?.let { id ->
            this.notification = id
            val type = from.getString(SystemNotifications.EXTRA_TARGET_TYPE)
            val about = from.getString(SystemNotifications.EXTRA_TARGET_ID)
            this.target = if (type == null || about == null) null else PushTarget(type, about, PushAnswer.listOf(from.getString(SystemNotifications.EXTRA_ANSWER)).firstOrNull())
        }
        TransactionType.entries.firstOrNull { it.code == record }?.let { this.record = it }
        screen?.let { this.screen = it }
    }

    fun save(state: Bundle) {
        state.putString(SystemNotifications.EXTRA_NOTIFICATION, notification)
        state.putString(SystemNotifications.EXTRA_TARGET_TYPE, target?.type)
        state.putString(SystemNotifications.EXTRA_TARGET_ID, target?.id)
        state.putString(SystemNotifications.EXTRA_ANSWER, target?.answer?.code)
        state.putString(EXTRA_RECORD, record?.code)
        state.putString(EXTRA_SCREEN, screen)
    }

    fun takeNotification(): String? = notification.also { notification = null }

    fun takeTarget(): PushTarget? = target.also { target = null }

    fun takeRecord(): TransactionType? = record.also { record = null }

    fun takeScreen(): String? = screen.also { screen = null }

    companion object {
        const val EXTRA_RECORD = "recordType"
        const val EXTRA_SCREEN = "screen"
    }
}
