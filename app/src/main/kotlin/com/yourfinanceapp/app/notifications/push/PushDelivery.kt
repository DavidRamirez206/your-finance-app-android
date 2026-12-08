package com.yourfinanceapp.app.notifications.push

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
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
import com.yourfinanceapp.app.core.sync.SyncTriggers
import com.yourfinanceapp.app.core.sync.UploadWorker
import com.yourfinanceapp.app.notifications.domain.DeviceMemo
import com.yourfinanceapp.app.notifications.domain.LocalPush
import com.yourfinanceapp.app.notifications.domain.PushIdentity
import com.yourfinanceapp.app.notifications.domain.UnsyncedTexts
import java.util.UUID
import kotlinx.coroutines.tasks.await

/** The channel every push uses; the server names it in each message (ADR-0012). */
object PushChannel {
    const val ID = "notifications"

    fun create(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(ID, context.getString(R.string.notification_channel_name), NotificationManager.IMPORTANCE_DEFAULT)
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }
}

/**
 * Receives pushes (FR-NOT-004). While the app is in the background the system shows them itself; while
 * it is open they arrive here and are shown the same way. Either way the inbox entry comes with the next
 * download, which a push starts at once.
 */
class PushService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        // The next sync registers the new token with the server.
        guarded("new token", Unit) { UploadWorker.schedule(this) }
    }

    // A push never closes the app, whatever it carries.
    override fun onMessageReceived(message: RemoteMessage) = guarded("push", Unit) { receive(message) }

    private fun receive(message: RemoteMessage) {
        // ADR-0029: a change notice has no text; it only starts the download (BR-NOT-008).
        if (SyncTriggers.isChangeNotice(message.data)) {
            UploadWorker.schedule(this)
            return
        }
        message.notification?.let { shown ->
            val allowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            if (allowed) {
                val notification = NotificationCompat.Builder(this, PushChannel.ID)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(shown.title)
                    .setContentText(shown.body)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(shown.body))
                    .setAutoCancel(true)
                    .build()
                val id = message.data["notificationId"]?.hashCode() ?: 0
                // The permission can be withdrawn between the check and the call.
                guarded("show push", Unit) { NotificationManagerCompat.from(this).notify(message.data["notificationId"], id, notification) }
            }
        }
        guarded("push sync", Unit) { UploadWorker.schedule(this) }
    }
}

/** Notifications raised on this device (the unsynced-transactions one), on the same channel as pushes. */
class AndroidLocalPush(private val context: Context) : LocalPush {
    override fun show(id: String, title: String, body: String) {
        val allowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!allowed) return
        val notification = NotificationCompat.Builder(context, PushChannel.ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .build()
        guarded("show local notification", Unit) { NotificationManagerCompat.from(context).notify(id, id.hashCode(), notification) }
    }
}

class ResourceUnsyncedTexts(private val context: Context) : UnsyncedTexts {
    override fun title(): String = context.getString(R.string.notification_unsynced_title)
    override fun body(): String = context.getString(R.string.notification_unsynced_body)

    override fun refused(ruleId: String, reason: String?): String =
        context.getString(R.string.notification_unsynced_refused, context.getString(UserMessages.refusal(ruleId, reason)))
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
