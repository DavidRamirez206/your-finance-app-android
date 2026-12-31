package com.yourfinanceapp.app.notifications.push

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.auth.EndedSession
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.core.guarded
import com.yourfinanceapp.app.core.inAppLanguage
import com.yourfinanceapp.app.core.sync.UploadWorker
import com.yourfinanceapp.app.notifications.domain.DeviceMemo
import com.yourfinanceapp.app.notifications.domain.IncomingPush
import com.yourfinanceapp.app.notifications.domain.NoticeBoard
import com.yourfinanceapp.app.notifications.domain.PushHandler
import com.yourfinanceapp.app.notifications.domain.PushIdentity
import com.yourfinanceapp.app.notifications.domain.UnsyncedTexts
import dagger.hilt.android.AndroidEntryPoint
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await

/**
 * Receives pushes (FR-NOT-004). A thin shell: what to do with each push or new token is decided by [PushHandler], which
 * has no Firebase in it and is tested on its own. Every push of the server is only data, so it arrives here with the app
 * open or closed and is shown as what the phone raises by itself (ADR-0044).
 */
@AndroidEntryPoint
class PushService : FirebaseMessagingService() {
    // Made when a push names an entry: a phone whose database does not open still shows it.
    @Inject lateinit var board: dagger.Lazy<NoticeBoard>
    @Inject lateinit var ended: EndedSession

    private val handler by lazy {
        PushHandler(
            SystemNotifications(this),
            signedIn = { FirebasePushIdentity(this).accountId() != null && ended.userId.value == null },
            raise = { board.get().raise(it) },
        ) { UploadWorker.schedule(this) }
    }

    override fun onNewToken(token: String) = guarded("new token", Unit) { handler.tokenChanged(token) }

    // A push never closes the app, whatever it carries. Firebase calls it outside the main thread and waits for it.
    override fun onMessageReceived(message: RemoteMessage) = guarded("push", Unit) {
        runBlocking { handler.received(IncomingPush(message.data, message.notification?.title, message.notification?.body)) }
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
