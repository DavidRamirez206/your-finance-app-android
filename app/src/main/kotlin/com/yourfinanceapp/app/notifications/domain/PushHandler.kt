package com.yourfinanceapp.app.notifications.domain

import com.yourfinanceapp.app.core.guarded
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.sync.SyncTriggers

/** A push as it reaches the device, without the messaging library: its data and its text, when it has one. */
class IncomingPush(val data: Map<String, String>, val title: String?, val body: String?)

/**
 * What the device does with a push (FR-NOT-004, ADR-0029, BR-NOT-008). A change notice only starts a sync.
 * A notification goes to the board of the phone, which writes it in the inbox and shows it once (BR-NOT-010), and
 * starts a sync. A push without a title or a body, or with data the app does not expect, is not shown but still starts
 * the sync, so nothing a push carries can close the app or show a half-empty notification. A new push token starts a
 * sync too, which registers it with the server (NotificationSync).
 */
class PushHandler(
    /** Shows a push by itself, when it names no entry or the inbox cannot be written. */
    private val notifications: LocalPush,
    /** DEC-159: with nobody signed in, a push still on its way for a previous account is dropped. */
    private val signedIn: () -> Boolean = { true },
    /** Writes and shows a notification of the inbox, once ([NoticeBoard.raise]). */
    private val raise: suspend (Notice) -> Unit,
    private val sync: () -> Unit,
) {
    suspend fun received(push: IncomingPush) {
        if (!guarded("push session", false) { signedIn() }) return
        if (SyncTriggers.isChangeNotice(push.data)) return startSync()
        noticeOf(push)?.let { notice ->
            val raised = notice.id != UNNAMED && guardedSuspend("raise push", false) { raise(notice); true }
            // The permission can be withdrawn while it is shown: the sync goes on anyway.
            if (!raised) guarded("show push", Unit) { notifications.show(notice) }
        }
        startSync()
    }

    private fun noticeOf(push: IncomingPush): Notice? {
        val title = (push.title ?: push.data["title"])?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val body = (push.body ?: push.data["body"])?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val targetType = push.data["targetType"]?.takeIf(::isId)
        val targetId = push.data["targetId"]?.takeIf { targetType != null && isId(it) }
        return Notice(
            id = push.data["notificationId"]?.takeIf(::isId) ?: UNNAMED, type = push.data["type"]?.takeIf(::isId).orEmpty(),
            title = title.take(MAX_TITLE), body = body.take(MAX_BODY), targetType = targetType, targetId = targetId,
            answers = if (targetType == OCCURRENCE && targetId != null) PushAnswer.listOf(push.data["answers"]) else emptyList(),
        )
    }

    fun tokenChanged(token: String) {
        if (token.isNotBlank()) startSync()
    }

    private fun startSync() = guarded("push sync", Unit) { sync() }

    companion object {
        /** The id of a push that does not name its entry: a later one of the same kind replaces it. */
        const val UNNAMED = "push"

        /** The kind of entry that can be answered: one payment of a planned payment (BR-NOT-009). */
        const val OCCURRENCE = "occurrence"

        const val MAX_TITLE = 200
        const val MAX_BODY = 2_000
        private val idPattern = Regex("[A-Za-z0-9_-]{1,64}")

        fun isId(value: String): Boolean = idPattern.matches(value)
    }
}
