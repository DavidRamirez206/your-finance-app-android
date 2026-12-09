package com.yourfinanceapp.app.chat.domain

import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull
import com.yourfinanceapp.app.core.db.ChatUnreadEntity
import androidx.room.withTransaction
import com.yourfinanceapp.app.chat.data.ChatApi
import com.yourfinanceapp.app.chat.data.SendAnswer
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.ChatMessageEntity
import com.yourfinanceapp.app.core.db.ConversationEntity
import com.yourfinanceapp.app.core.db.PendingChatEntity
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.chat.ChatMessages
import com.yourfinanceapp.rules.chat.GroupChats
import com.yourfinanceapp.rules.chat.PendingMessage
import com.yourfinanceapp.rules.chat.PendingMessages
import com.yourfinanceapp.rules.chat.PendingState
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One line of a chat: a message the server stored, or one written on this device that it has not yet. */
sealed interface ChatLine {
    data class Stored(val message: ChatMessageEntity) : ChatLine

    data class Pending(val message: PendingChatEntity) : ChatLine
}

/**
 * The chat on the device (FR-CHT-001 to FR-CHT-007, DEC-155). New messages are written at once, also
 * without a connection: they wait as pending and go in the order written, each on its own (BR-CHT-008).
 * Everything else (opening a chat with a friend, group chats, editing, deleting, reporting) needs a
 * connection and is refused at once without one (BR-XCT-009).
 */
class ChatUseCases(
    private val db: AppDatabase,
    private val api: ChatApi,
    private val isOnline: () -> Boolean,
    private val now: () -> Instant = Instant::now,
    private val refresh: suspend () -> Unit = {},
) {
    private val sending = Mutex()

    fun chats(): Flow<List<ConversationEntity>> = db.chatQueue().observeChats()

    /** BR-CHT-007: the stored messages in the server's order, then the pending ones in the order written. */
    fun lines(conversationId: String): Flow<List<ChatLine>> =
        db.chatQueue().observeMessages(conversationId).combine(db.chatQueue().observePending(conversationId)) { stored, pending ->
            stored.map { ChatLine.Stored(it) } + pending.map { ChatLine.Pending(it) }
        }

    /** DEC-156: opening a chat clears its pushes. */
    suspend fun opened(conversationId: String) = db.chatQueue().clearUnread(conversationId)

    /** DEC-156: one more push of a chat; the notification shows how many arrived since it was opened. */
    suspend fun pushed(conversationId: String): Int {
        val count = (db.chatQueue().unread(conversationId)?.pushes ?: 0) + 1
        db.chatQueue().upsertUnread(ChatUnreadEntity(conversationId, count))
        return count
    }

    /** ADR-0028: a message that arrived through the socket, stored as the change feed would store it. */
    suspend fun receivedLive(row: JsonObject) {
        fun text(key: String) = row[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
        val id = text("id") ?: return
        val conversationId = text("conversation_id") ?: return
        val receivedAt = text("received_at")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: return
        val previous = db.chatQueue().message(id)
        db.chatQueue().upsertMessage(
            ChatMessageEntity(
                id = id, conversationId = conversationId, authorId = text("author_id"), authorName = text("author_name"), kind = text("kind") ?: "text",
                body = text("body"), event = text("event"), amountMinor = text("amount_minor")?.toLongOrNull(), currency = text("currency"),
                receivedAt = receivedAt, version = previous?.version ?: 0, position = text("position")?.toLongOrNull() ?: 0,
                edited = text("edited") == "true", deleted = text("deleted") == "true",
            ),
        )
    }

    /** FR-CHT-001: the chat with a friend, created the first time. */
    suspend fun openDirect(userId: String): SocialAnswer<String> = changing { api.openDirect(userId) }

    /** FR-CHT-002: a group chat with friends of the user (BR-CHT-005), checked here before asking. */
    suspend fun createGroup(name: String, people: List<String>): SocialAnswer<String> {
        val checked = GroupChats.checkName(name)
        if (checked is RuleResult.Rejected) return SocialAnswer.Refused(checked.violation.ruleId, checked.violation.detail)
        val others = people.distinct()
        val friends = others.all { db.social().isFriend(it) }
        GroupChats.checkAdd(1, others.size, friends).let { if (it is RuleResult.Rejected) return SocialAnswer.Refused(it.violation.ruleId, it.violation.detail) }
        return changing { api.createGroup(UUID.randomUUID().toString(), (checked as RuleResult.Ok).value, others) }
    }

    suspend fun rename(conversationId: String, name: String): SocialAnswer<Unit> = changing { api.rename(conversationId, name) }

    suspend fun add(conversationId: String, people: List<String>): SocialAnswer<Unit> = changing { api.add(conversationId, people) }

    /** Leaving (the user's own id) or, for the manager, removing someone. */
    suspend fun remove(conversationId: String, userId: String): SocialAnswer<Unit> = changing { api.remove(conversationId, userId) }

    /**
     * FR-CHT-007: the message is kept on the device with its own id and sent now if there is a connection;
     * otherwise it waits. A text that is not valid is refused here (BR-CHT-001).
     */
    suspend fun send(conversationId: String, text: String): RuleResult<String> {
        val clean = when (val checked = ChatMessages.checkText(text)) {
            is RuleResult.Rejected -> return checked
            is RuleResult.Ok -> checked.value
        }
        val id = UUID.randomUUID().toString()
        db.chatQueue().upsertPending(PendingChatEntity(id, conversationId, clean, writtenAt = now().toEpochMilli()))
        flush()
        return RuleResult.ok(id)
    }

    /** BR-CHT-008: a pending message changes on the device until it is sent; never one marked "Not sent". */
    suspend fun changePending(id: String, text: String): RuleResult<Unit> {
        val message = db.chatQueue().pending(id) ?: return RuleResult.rejected("BR-CHT-008", "sent")
        if (!PendingMessages.canChange(message.rule())) return RuleResult.rejected("BR-CHT-008", "not_sent")
        val clean = when (val checked = ChatMessages.checkText(text)) {
            is RuleResult.Rejected -> return checked
            is RuleResult.Ok -> checked.value
        }
        db.chatQueue().upsertPending(message.copy(text = clean))
        return RuleResult.ok(Unit)
    }

    /** BR-CHT-008: a pending message is removed, and one marked "Not sent" is discarded. */
    suspend fun removePending(id: String) = db.chatQueue().deletePending(id)

    /**
     * Sends what is due, in the order written (BR-CHT-008). A stored message leaves the queue; one over the
     * limit waits for the seconds the server said and holds back the rest, so the order is kept; one the chat
     * no longer allows is marked "Not sent" and the rest go on; without an answer, everything waits.
     */
    suspend fun flush() = sending.withLock {
        if (!isOnline()) return@withLock
        for (due in PendingMessages.due(db.chatQueue().allPending().map { it.rule() }, now())) {
            val message = db.chatQueue().pending(due.id) ?: continue
            when (val answer = guardedSend(message)) {
                is SendAnswer.Stored -> db.withTransaction {
                    db.chatQueue().deletePending(message.id)
                    db.chatQueue().upsertMessage(
                        ChatMessageEntity(
                            id = message.id, conversationId = message.conversationId, authorId = db.profile().myId(), authorName = null, kind = "text",
                            body = message.text, event = null, amountMinor = null, currency = null,
                            receivedAt = Instant.parse(answer.receivedAt).toEpochMilli(), position = answer.position,
                        ),
                    )
                }
                is SendAnswer.Wait -> {
                    db.chatQueue().upsertPending(message.copy(state = WAITING, waitUntil = now().plusSeconds(answer.seconds).toEpochMilli()))
                    return@withLock
                }
                is SendAnswer.Refused -> db.chatQueue().upsertPending(message.copy(state = NOT_SENT, reasonRule = answer.ruleId, reason = answer.reason))
                SendAnswer.NoConnection -> return@withLock
            }
        }
    }

    /** BR-CHT-003: editing needs a connection; the server checks the 15 minutes with its own clock. */
    suspend fun edit(id: String, text: String): SocialAnswer<Unit> {
        val checked = ChatMessages.checkText(text)
        if (checked is RuleResult.Rejected) return SocialAnswer.Refused(checked.violation.ruleId, checked.violation.detail)
        val clean = (checked as RuleResult.Ok).value
        return applying(id, { api.edit(id, clean) }) { it.copy(body = clean, edited = true) }
    }

    /** BR-CHT-003: everyone, the author included, then sees "Message deleted". */
    suspend fun delete(id: String): SocialAnswer<Unit> = applying(id, { api.delete(id) }) { it.copy(body = null, deleted = true) }

    /** BR-SOC-006: any message of any chat, also one already deleted (DEC-155). */
    suspend fun report(id: String, reason: String, text: String?): SocialAnswer<Unit> = online { api.reportMessage(id, reason, text) }

    private suspend fun applying(id: String, call: suspend () -> SocialAnswer<Unit>, change: (ChatMessageEntity) -> ChatMessageEntity): SocialAnswer<Unit> {
        val answer = online(call)
        if (answer is SocialAnswer.Done) db.chatQueue().message(id)?.let { db.chatQueue().upsertMessage(change(it)) }
        return answer
    }

    private suspend fun guardedSend(message: PendingChatEntity): SendAnswer = try {
        api.send(message.id, message.conversationId, message.text)
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        SendAnswer.NoConnection
    } catch (e: Exception) {
        SendAnswer.NoConnection
    }

    private suspend fun <T> online(call: suspend () -> SocialAnswer<T>): SocialAnswer<T> =
        if (isOnline()) guarded(call) else SocialAnswer.Offline

    private suspend fun <T> changing(call: suspend () -> SocialAnswer<T>): SocialAnswer<T> {
        val answer = online(call)
        if (answer is SocialAnswer.Done) guarded { refresh(); SocialAnswer.Done(Unit) }
        return answer
    }

    private suspend fun <T> guarded(call: suspend () -> SocialAnswer<T>): SocialAnswer<T> = try {
        call()
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        SocialAnswer.NoConnection
    } catch (e: Exception) {
        SocialAnswer.NoConnection
    }

    private fun PendingChatEntity.rule() = PendingMessage(
        id, writtenAt,
        when (state) {
            WAITING -> PendingState.WAITING
            NOT_SENT -> PendingState.NOT_SENT
            else -> PendingState.PENDING
        },
        waitUntil?.let(Instant::ofEpochMilli),
    )

    companion object {
        const val WAITING = "waiting"
        const val NOT_SENT = "not_sent"
    }
}
