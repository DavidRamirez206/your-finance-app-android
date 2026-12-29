package com.yourfinanceapp.app.notifications.push

import com.yourfinanceapp.app.core.guardedSuspend
import kotlinx.coroutines.runBlocking
import javax.inject.Inject
import dagger.hilt.android.AndroidEntryPoint
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.core.guarded
import com.yourfinanceapp.app.core.inAppLanguage
import com.yourfinanceapp.app.core.sync.UploadWorker
import com.yourfinanceapp.app.notifications.domain.DeviceMemo
import com.yourfinanceapp.app.notifications.domain.IncomingPush
import com.yourfinanceapp.app.notifications.domain.PushHandler
import com.yourfinanceapp.app.notifications.domain.LocalPush
import com.yourfinanceapp.app.notifications.domain.PushAnswer
import com.yourfinanceapp.app.notifications.domain.PushIdentity
import com.yourfinanceapp.app.notifications.domain.UnsyncedTexts
import java.util.UUID
import kotlinx.coroutines.tasks.await

/** FR-NOT-004: whether the app still has to ask to show notifications (Android 13 and later). */
object NotifyPermission {
    fun needed(context: Context): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
}

/** FR-NOT-008: whether the phone lets the app show its notifications, and where the user changes it. */
object PhoneNotifications {
    /** The whole app is blocked (denied permission included), or the only channel it uses. */
    fun blocked(context: Context): Boolean = guarded("phone notifications", false) {
        val manager = NotificationManagerCompat.from(context)
        !manager.areNotificationsEnabled() || manager.getNotificationChannelCompat(PushChannel.ID)?.importance == NotificationManagerCompat.IMPORTANCE_NONE
    }

    /** Opens the phone's settings of this app's notifications; false when the phone has no such screen. */
    fun openSettings(context: Context): Boolean = guarded("notification settings", false) {
        context.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        true
    }
}

/** The channel every push uses; the server names it in each message (ADR-0012). */
object PushChannel {
    const val ID = "notifications"

    fun create(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(ID, context.inAppLanguage().getString(R.string.notification_channel_name), NotificationManager.IMPORTANCE_DEFAULT)
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }
}

/**
 * Receives pushes (FR-NOT-004). A thin shell: what to do with each push or new token is decided by
 * [PushHandler], which has no Firebase in it and is tested on its own. While the app is in the background
 * the system shows a push itself; while it is open it arrives here and is shown the same way.
 */
@AndroidEntryPoint
class PushService : FirebaseMessagingService() {
    private val handler by lazy {
        PushHandler(
            SystemNotifications(this),
            signedIn = { FirebasePushIdentity(this).accountId() != null },
        ) { UploadWorker.schedule(this) }
    }

    override fun onNewToken(token: String) = guarded("new token", Unit) { handler.tokenChanged(token) }

    // A push never closes the app, whatever it carries.
    override fun onMessageReceived(message: RemoteMessage) = guarded("push", Unit) {
        handler.received(IncomingPush(message.data, message.notification?.title, message.notification?.body))
    }
}

/**
 * Notifications of this device (FR-NOT-004, FR-XCT-007): pushes shown while the app is open and the ones
 * raised here, on the channel the server names, in one group, without sound of their own. Touching one opens
 * the app on its entry. Without the permission to notify (Android 13 and later) nothing is shown and nothing
 * fails: the entry is in the inbox all the same.
 */
class SystemNotifications(private val context: Context) : LocalPush {
    override fun show(id: String, title: String, body: String) = show(id, title, body, null, null)

    override fun show(id: String, title: String, body: String, targetType: String?, targetId: String?) = show(id, title, body, targetType, targetId, emptyList())

    @android.annotation.SuppressLint("MissingPermission") // allowed() asks for it first
    override fun show(id: String, title: String, body: String, targetType: String?, targetId: String?, answers: List<PushAnswer>) {
        if (!allowed()) return
        PushChannel.create(context)
        val builder = NotificationCompat.Builder(context, PushChannel.ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setGroup(GROUP)
            .setAutoCancel(true)
        open(id, targetType, targetId)?.let(builder::setContentIntent)
        // BR-NOT-009: each answer opens the app on its question, behind the lock when there is one: nothing is recorded from here.
        val texts = context.inAppLanguage()
        answers.forEach { answer -> open(id, targetType, targetId, answer)?.let { builder.addAction(0, texts.getString(labelOf(answer)), it) } }
        guarded("show notification", Unit) { NotificationManagerCompat.from(context).notify(id, id.hashCode(), builder.build()) }
    }

    /** DEC-159: what a previous account left in the notification shade goes when signing out. */
    override fun clearAll() {
        guarded("clear notifications", Unit) { NotificationManagerCompat.from(context).cancelAll() }
    }

    /** An answer on a notification does not remove it, as touching it does. */
    fun answered(id: String) {
        guarded("remove notification", Unit) { NotificationManagerCompat.from(context).cancel(id, id.hashCode()) }
    }

    private fun labelOf(answer: PushAnswer): Int = when (answer) {
        PushAnswer.PAY -> R.string.push_pay
        PushAnswer.RECEIVE -> R.string.push_receive
        PushAnswer.SKIP -> R.string.pln_skip
    }

    private fun allowed(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** The app's own start, with the entry it is about; none while the build has no screen to open. */
    private fun open(id: String, targetType: String?, targetId: String?, answer: PushAnswer? = null): PendingIntent? {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(EXTRA_NOTIFICATION, id)
        targetType?.let { intent.putExtra(EXTRA_TARGET_TYPE, it) }
        targetId?.let { intent.putExtra(EXTRA_TARGET_ID, it) }
        answer?.let { intent.putExtra(EXTRA_ANSWER, it.code) }
        // One request per answer: with the same one, the last would replace the others.
        return PendingIntent.getActivity(context, (id + answer?.code.orEmpty()).hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    companion object {
        const val GROUP = "com.yourfinanceapp.notifications"
        const val EXTRA_NOTIFICATION = "notificationId"
        const val EXTRA_TARGET_TYPE = "targetType"
        const val EXTRA_TARGET_ID = "targetId"
        const val EXTRA_ANSWER = "answer"
    }
}

class ResourceUnsyncedTexts(private val context: Context) : UnsyncedTexts {
    private val texts get() = context.inAppLanguage()

    override fun title(): String = texts.getString(R.string.notification_unsynced_title)
    override fun body(): String = texts.getString(R.string.notification_unsynced_body)

    override fun refused(ruleId: String, reason: String?): String =
        texts.let { it.getString(R.string.notification_unsynced_refused, it.getString(UserMessages.refusal(ruleId, reason))) }
}

/** Firebase Cloud Messaging token and the signed-in Firebase account. */
class FirebasePushIdentity(private val context: Context) : PushIdentity {
    private fun ready() = FirebaseApp.getApps(context).isNotEmpty()

    override suspend fun pushToken(): String? = if (!ready()) {
        null
    } else {
        try {
            FirebaseMessaging.getInstance().token.await()
        } catch (e: Exception) {
            null
        }
    }

    override fun accountId(): String? = if (ready()) FirebaseAuth.getInstance().currentUser?.uid else null

    override suspend fun deleteToken() {
        if (ready()) FirebaseMessaging.getInstance().deleteToken().await()
    }
}

/** Kept in the app's private preferences: the installation id is generated once. */
class PreferencesDeviceMemo(context: Context) : DeviceMemo {
    private val store = context.getSharedPreferences("device", Context.MODE_PRIVATE)

    override fun installationId(): String =
        store.getString(INSTALLATION, null) ?: UUID.randomUUID().toString().also { store.edit().putString(INSTALLATION, it).apply() }

    override fun lastRegistration(): String? = store.getString(REGISTRATION, null)

    override fun rememberRegistration(value: String) {
        store.edit().putString(REGISTRATION, value).apply()
    }

    private companion object {
        const val INSTALLATION = "installation_id"
        const val REGISTRATION = "last_registration"
    }
}
