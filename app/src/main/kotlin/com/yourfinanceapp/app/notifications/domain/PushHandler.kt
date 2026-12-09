package com.yourfinanceapp.app.notifications.domain

import com.yourfinanceapp.app.core.guarded
import com.yourfinanceapp.app.core.sync.SyncTriggers

/** A push as it reaches the device, without the messaging library: its data and its text, when it has one. */
class IncomingPush(val data: Map<String, String>, val title: String?, val body: String?)

/**
 * What the device does with a push (FR-NOT-004, ADR-0029, BR-NOT-008). A change notice only starts a sync.
 * A notification is shown, on the entry it names, and starts a sync, which brings the inbox entry. A push
 * without a title or a body, or with data the app does not expect, is not shown but still starts the sync,
 * so nothing a push carries can close the app or show a half-empty notification. A new push token starts a
 * sync too, which registers it with the server (NotificationSync).
 */
class PushHandler(
    private val notifications: LocalPush,
    private val chatPushes: (String) -> Int = { 1 },
    /** DEC-159: with nobody signed in, a push still on its way for a previous account is dropped. */
    private val signedIn: () -> Boolean = { true },
    private val sync: () -> Unit,
) {
    fun received(push: IncomingPush) {
        if (!guarded("push session", false) { signedIn() }) return
        if (SyncTriggers.isChangeNotice(push.data)) return startSync()
        if (push.data["type"] == CHAT) return chat(push.data)
        val title = push.title?.trim()?.takeIf { it.isNotEmpty() }
        val body = push.body?.trim()?.takeIf { it.isNotEmpty() }
        if (title != null && body != null) {
            val id = push.data["notificationId"]?.takeIf(::isId) ?: UNNAMED
            val targetType = push.data["targetType"]?.takeIf(::isId)
            val targetId = push.data["targetId"]?.takeIf { targetType != null && isId(it) }
            // The permission can be withdrawn while it is shown: the sync goes on anyway.
            guarded("show push", Unit) { notifications.show(id, title.take(MAX_TITLE), body.take(MAX_BODY), targetType, targetId) }
        }
        startSync()
    }

    /**
     * DEC-156: a chat message comes as data only. One notification per chat, replaced by the next: the last
     * message and how many arrived since the chat was opened. The sync then brings the message.
     */
    private fun chat(data: Map<String, String>) {
        val conversationId = data["conversationId"]?.takeIf(::isId)
        val title = data["title"]?.trim()?.takeIf { it.isNotEmpty() }
        val body = data["body"]?.trim()?.takeIf { it.isNotEmpty() }
        if (conversationId != null && title != null && body != null) {
            guarded("show chat push", Unit) { notifications.showChat(conversationId, title.take(MAX_TITLE), body.take(MAX_BODY), chatPushes(conversationId)) }
        }
        startSync()
    }

    fun tokenChanged(token: String) {
        if (token.isNotBlank()) startSync()
    }

    private fun startSync() = guarded("push sync", Unit) { sync() }

    companion object {
        /** The id of a push that does not name its entry: a later one of the same kind replaces it. */
        const val UNNAMED = "push"

        /** The `type` of a chat message push. */
        const val CHAT = "chat"
        const val MAX_TITLE = 200
        const val MAX_BODY = 2_000
        private val idPattern = Regex("[A-Za-z0-9_-]{1,64}")

        fun isId(value: String): Boolean = idPattern.matches(value)
    }
}
