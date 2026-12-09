package com.yourfinanceapp.app.core.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** A person of a one-to-one or free group chat, with public fields only (BR-CHT-005, DEC-155). */
@Entity(tableName = "conversation_member", indices = [Index("conversationId"), Index("userId")])
data class ConversationMemberEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val userId: String,
    /** `manager` renames and removes people in a group chat. */
    val role: String,
    val joinedAt: Long,
    val firstName: String?,
    val lastName: String?,
    val username: String?,
    val version: Long = 0,
)

/**
 * A message written on this device that the server has not stored yet (FR-CHT-007, BR-CHT-008):
 * `pending`, `waiting` until [waitUntil] after the sending limit (BR-CHT-002), or `not_sent` with
 * [reasonRule] and [reason] when the chat no longer allows it.
 */
@Entity(tableName = "chat_pending", indices = [Index("conversationId")])
data class PendingChatEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val text: String,
    /** The order it was written in. */
    val writtenAt: Long,
    val state: String = "pending",
    val waitUntil: Long? = null,
    val reasonRule: String? = null,
    val reason: String? = null,
)

/** Pushes of a chat since the user last opened it (DEC-156): one notification per chat with this count. */
@Entity(tableName = "chat_unread")
data class ChatUnreadEntity(@PrimaryKey val conversationId: String, val pushes: Int)

@Dao
interface ChatQueueDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertPending(message: PendingChatEntity)
    @Query("select * from chat_pending where id = :id") suspend fun pending(id: String): PendingChatEntity?
    @Query("select * from chat_pending order by writtenAt, id") suspend fun allPending(): List<PendingChatEntity>
    @Query("select * from chat_pending where conversationId = :conversationId order by writtenAt, id") fun observePending(conversationId: String): Flow<List<PendingChatEntity>>
    @Query("delete from chat_pending where id = :id") suspend fun deletePending(id: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertMember(member: ConversationMemberEntity)
    @Query("select * from conversation_member where conversationId = :conversationId order by joinedAt, userId") suspend fun members(conversationId: String): List<ConversationMemberEntity>
    @Query("select * from conversation_member where id = :id") suspend fun member(id: String): ConversationMemberEntity?
    @Query("delete from conversation_member where id = :id") suspend fun deleteMember(id: String)

    @Query("select * from conversation where id = :id") suspend fun conversation(id: String): ConversationEntity?
    @Query("select * from conversation where kind in ('direct', 'group') order by id") fun observeChats(): Flow<List<ConversationEntity>>
    @Query("select * from chat_message where conversationId = :conversationId order by position, receivedAt, id") fun observeMessages(conversationId: String): Flow<List<ChatMessageEntity>>
    @Query("select * from chat_message where conversationId = :conversationId order by position, receivedAt, id") suspend fun messages(conversationId: String): List<ChatMessageEntity>
    @Query("select * from chat_message where id = :id") suspend fun message(id: String): ChatMessageEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertMessage(message: ChatMessageEntity)

    /** Everything of a chat the user no longer sees (they left or were removed). */
    @Query("delete from chat_message where conversationId = :conversationId") suspend fun deleteMessagesOf(conversationId: String)
    @Query("delete from conversation_member where conversationId = :conversationId") suspend fun deleteMembersOf(conversationId: String)
    @Query("delete from chat_pending where conversationId = :conversationId") suspend fun deletePendingOf(conversationId: String)
    @Query("delete from conversation where id = :conversationId") suspend fun deleteConversation(conversationId: String)

    @Query("select * from chat_unread where conversationId = :conversationId") suspend fun unread(conversationId: String): ChatUnreadEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertUnread(unread: ChatUnreadEntity)
    @Query("delete from chat_unread where conversationId = :conversationId") suspend fun clearUnread(conversationId: String)
}
