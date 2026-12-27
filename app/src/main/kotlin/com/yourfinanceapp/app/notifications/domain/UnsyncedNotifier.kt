package com.yourfinanceapp.app.notifications.domain

import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.NotificationEntity
import com.yourfinanceapp.app.core.db.OutboxEntity
import com.yourfinanceapp.app.core.sync.SyncNotifier
import com.yourfinanceapp.rules.notification.Delivery
import com.yourfinanceapp.rules.notification.NotificationType
import java.util.UUID

/** Title and body of the unsynced-transactions notification, in the app's language. */
interface UnsyncedTexts {
    fun title(): String
    fun body(): String

    /** BR-XCT-017: the server refused the change for a rule; the body says why, in plain words. */
    fun refused(ruleId: String, reason: String?): String
}

/** BR-NOT-009: what a reminder of a planned payment can be answered with, from the notification itself. */
enum class PushAnswer(val code: String) {
    PAY("pay"), RECEIVE("receive"), SKIP("skip");

    companion object {
        fun listOf(codes: String?): List<PushAnswer> = codes?.split(',')?.mapNotNull { code -> entries.firstOrNull { it.code == code.trim() } }?.distinct().orEmpty()
    }
}

/** Shows a notification on this device. */
fun interface LocalPush {
    fun show(id: String, title: String, body: String)

    /** The same, for an entry about one thing (FR-NOT-001): touching it opens the app on that thing. */
    fun show(id: String, title: String, body: String, targetType: String?, targetId: String?) = show(id, title, body)

    /** The same, with its [answers] on it (BR-NOT-009). */
    fun show(id: String, title: String, body: String, targetType: String?, targetId: String?, answers: List<PushAnswer>) = show(id, title, body, targetType, targetId)

    /** DEC-159: removes every notification this app shows. */
    fun clearAll() = Unit
}

/**
 * The unsynced-transactions notification (FR-XCT-007, AC-XCT-007-03) is an event notification (BR-NOT-006):
 * it is raised on this device when a change stops uploading, which is when the server cannot be told. The
 * uploader calls it once each time a change becomes failed, so a change retried and failed again notifies
 * again. The entry lives only on this device: marking it read uploads nothing.
 */
class UnsyncedNotifier(
    private val db: AppDatabase,
    private val push: LocalPush,
    private val texts: UnsyncedTexts,
    private val now: () -> Long = System::currentTimeMillis,
) : SyncNotifier {
    // The message key is `error.<rule>.<reason>`: only the reason is needed, the rest the app knows.
    override suspend fun rejected(command: OutboxEntity, ruleId: String, messageKey: String?) =
        notifyStuck(command, texts.refused(ruleId, messageKey?.substringAfterLast('.')))

    override suspend fun uploadFailed(command: OutboxEntity) = notifyStuck(command, texts.body())

    private suspend fun notifyStuck(command: OutboxEntity, body: String) {
        val enabled = db.notifications().preference(TYPE.code)?.enabled ?: TYPE.enabledByDefault
        if (!Delivery.shouldDeliver(enabled)) return
        val entry = NotificationEntity(
            id = UUID.randomUUID().toString(), type = TYPE.code, title = texts.title(), body = body,
            targetType = TARGET, targetId = command.commandId, createdAt = now(),
        )
        db.notifications().upsert(entry)
        push.show(entry.id, entry.title, entry.body)
    }

    companion object {
        val TYPE = NotificationType.UNSYNCED

        /** The target of the entry: the change that stopped, while it is still waiting. */
        const val TARGET = "outbox"
    }
}
