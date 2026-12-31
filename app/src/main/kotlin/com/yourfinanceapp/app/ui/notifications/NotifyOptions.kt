package com.yourfinanceapp.app.ui.notifications

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.notifications.push.NoticeChannel
import com.yourfinanceapp.app.notifications.push.NotifyState
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.notification.NotificationType

/**
 * FR-NOT-008: what the phone lets the app notify and how the user changes it, for every screen with an option about
 * notifications: none of them can be used while its notifications would not be seen (DEC-314).
 */
class NotifyOptions(
    val state: NotifyState = NotifyState(),
    /** Asks for the permission, or opens the phone's settings when only they can give it: those of one channel when it is the one silenced. */
    val activate: (NoticeChannel?) -> Unit = {},
    /** Opens the phone's setting that lets a reminder come at its exact minute. */
    val allowExact: () -> Unit = {},
    /** Opens the page of the app in the phone, where its battery use is chosen. */
    val allowBackground: () -> Unit = {},
    /** Shows one notification, as the real ones; false when the phone did not show it. */
    val test: () -> Boolean = { true },
)

/** Everything can be used until the activity says otherwise. */
val LocalNotify = staticCompositionLocalOf { NotifyOptions() }

/** FR-NOT-008: whether the options about notifications of this [type] can be used. */
@Composable
fun canNotify(type: NotificationType): Boolean = LocalNotify.current.state.can(type)

/** Why the options about notifications of [type] cannot be used, and the way to use them; nothing while they can. */
@Composable
fun NotifyOff(type: NotificationType, modifier: Modifier = Modifier) {
    val notify = LocalNotify.current
    if (notify.state.can(type)) return
    val channel = if (notify.state.allowed) NoticeChannel.of(type) else null
    val why = channel?.let { stringResource(R.string.notify_channel_off, stringResource(it.label)) } ?: stringResource(R.string.notify_off)
    NotifyReason(why, stringResource(R.string.notify_activate), { notify.activate(channel) }, modifier, tag = "notify-off")
}

/** FR-NOT-008: over the inbox, which can always be read: what comes is only seen here. */
@Composable
fun NotifyOffBar() {
    val notify = LocalNotify.current
    if (notify.state.allowed) return
    AppCard(Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.s)) {
        NotifyReason(stringResource(R.string.notify_off_inbox), stringResource(R.string.notify_activate), { notify.activate(null) }, tag = "notify-off")
    }
}

/** A reason with the way to change it. */
@Composable
fun NotifyReason(why: String, action: String, onAction: () -> Unit, modifier: Modifier = Modifier, tag: String) {
    Column(modifier.fillMaxWidth().testTag(tag)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            AppIcon("act_info", null, tint = MaterialTheme.colorScheme.error)
            Text(why, Modifier.weight(1f).padding(vertical = Spacing.xs), style = MaterialTheme.typography.bodyMedium)
        }
        QuietButton(action, onAction, Modifier.testTag("$tag-act"))
    }
}

/**
 * DEC-314: each time the user enters the app while the phone does not let it notify, they are asked to change it. Coming
 * back from something the app itself opened, such as the camera, is not entering, nor is drawing the screen again after a
 * change of the phone's language or mode.
 */
class NotifyAsk : ViewModel() {
    /** The question is waiting for an answer; it shows as soon as the user is signed in and the app unlocked. */
    var asking by mutableStateOf(false)
        private set

    /** The user asked to turn them on from the app: when they are, one shows how they arrive. */
    private var requested = false

    /** The only channel they asked for, when the rest were already on. */
    var channel: NoticeChannel? = null
        private set

    /** Whether the user had refused the permission once when it was asked for. */
    private var refusedOnce = false
    private var away = false

    fun opening() { away = true }

    fun started() {
        if (!away) asking = true
        away = false
    }

    fun resumed() { away = false }

    fun stopped(redrawing: Boolean) { if (redrawing) away = true }

    fun close() { asking = false; requested = false }

    fun activating(refused: Boolean, only: NoticeChannel? = null) { asking = false; requested = true; channel = only; refusedOnce = refused }

    /** Once, when what the user asked for is done: the phone lets the app notify now. */
    fun takeActivated(state: NotifyState): Boolean = (requested && state.allowed && channel !in state.silenced).also { if (it) requested = false }

    /** The phone showed no question because it was refused twice: only its settings change it now. */
    fun onlySettings(granted: Boolean, refusedNow: Boolean): Boolean = !granted && !refusedOnce && !refusedNow
}

/** DEC-314: the question itself. Closing it leaves the rest of the app to use. */
@Composable
fun NotifyAskDialog(onActivate: () -> Unit, onClose: () -> Unit) {
    val keep = keepLanguage()
    AlertDialog(
        onDismissRequest = onClose, modifier = Modifier.testTag("notify-ask"), shape = MaterialTheme.shapes.large,
        icon = { AppIcon("nav_notifications", null, size = 40.dp, tint = MaterialTheme.colorScheme.primary) },
        title = { keep { Text(stringResource(R.string.notify_ask_title), style = MaterialTheme.typography.titleLarge) } },
        text = { keep { Text(stringResource(R.string.notify_ask_body), style = MaterialTheme.typography.bodyMedium) } },
        confirmButton = { keep { PrimaryButton(stringResource(R.string.notify_activate), onActivate, Modifier.testTag("notify-ask-activate")) } },
        dismissButton = { keep { QuietButton(stringResource(R.string.action_close), onClose, Modifier.testTag("notify-ask-close")) } },
    )
}
