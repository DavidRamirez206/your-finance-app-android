package com.yourfinanceapp.app.core.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** A shopping list the user owns or is a member of (FR-SHP-001, BR-SHP-002). */
@Entity(tableName = "shopping_list", indices = [Index("nameKey")])
data class ShoppingListEntity(
    @PrimaryKey val id: String,
    val ownerId: String,
    val name: String,
    /** Name without letter case or accents (BR-XCT-012). */
    val nameKey: String,
    val description: String?,
    val currency: String,
    val version: Long = 0,
    /** DEC-203: an icon of the app's catalog, or none. */
    val icon: String? = null,
)

/** An item of a list; the price is in the list's currency, 0 when unknown (BR-SHP-005). */
@Entity(tableName = "shopping_item", indices = [Index("listId")])
data class ShoppingItemEntity(
    @PrimaryKey val id: String,
    val listId: String,
    val name: String,
    val priceMinor: Long,
    val bought: Boolean,
    /** Who added it; null once that person deleted their profile (FR-SHR-005). */
    val createdBy: String?,
    /** Order in which it was added. */
    val createdAt: Long,
    val version: Long = 0,
)

/** A group the user is in (FR-GRP-001). */
@Entity(tableName = "grp")
data class GroupEntity(@PrimaryKey val id: String, val ownerId: String, val name: String, val color: String, val version: Long = 0)

/** An account a member shares with a group (FR-GRP-004); the user's own shares are here too. */
@Entity(tableName = "grp_shared_account", indices = [Index("groupId"), Index("accountId")])
data class GroupSharedAccountEntity(@PrimaryKey val id: String, val groupId: String, val userId: String, val accountId: String, val version: Long = 0)

/**
 * Another member's account, seen only because a group shows it (BR-GRP-002): read only, and never part of
 * the user's accounts, totals or statistics.
 */
@Entity(tableName = "shared_account")
data class SharedAccountEntity(
    @PrimaryKey val id: String,
    val ownerId: String,
    val name: String,
    val type: String,
    val currency: String,
    val color: String,
    val balanceMinor: Long,
    val version: Long = 0,
)

/**
 * Another member's transaction, seen only because a group shows it: one of a shared account, or an expense
 * attached to the group, which comes without its note (FR-GRP-005). Never part of the user's history.
 */
@Entity(tableName = "shared_transaction", indices = [Index("groupId"), Index("accountId"), Index("recordedAt")])
data class SharedTransactionEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val type: String,
    val amountMinor: Long,
    val currency: String,
    val accountId: String?,
    val sourceAccountId: String?,
    val destinationAccountId: String?,
    val categoryId: String?,
    val note: String?,
    /** The group it is attached to, when the user is in it. */
    val groupId: String?,
    val recordedAt: Long,
    val deleted: Boolean,
    val version: Long = 0,
)

/**
 * The category of another person's transaction, read only (BR-ACC-021, BR-GRP-002): its own [name], or the
 * [defaultKey] the app names in the user's language.
 */
@Entity(tableName = "shared_category")
data class SharedCategoryEntity(@PrimaryKey val id: String, val type: String?, val name: String?, val defaultKey: String?, val icon: String?)

/** A budget of a group (FR-GRP-005); its periods use [monthStartDay] and [timeZone] for everyone (DEC-138). */
@Entity(tableName = "grp_budget", indices = [Index("groupId")])
data class GroupBudgetEntity(
    @PrimaryKey val id: String,
    val groupId: String,
    val createdBy: String?,
    val name: String,
    val description: String?,
    val period: String,
    /** ISO dates of a one-time budget. */
    val startDate: String?,
    val endDate: String?,
    val amountMinor: Long,
    val currency: String,
    val tendencyAlert: Boolean,
    val exceededAlert: Boolean,
    val monthStartDay: Int,
    val timeZone: String,
    val version: Long = 0,
)

/** An expense split by its payer, [userId], among members of a group, or among friends when [groupId] is null (FR-GRP-006, DEC-209). */
@Entity(tableName = "split", indices = [Index("groupId"), Index("transactionId")])
data class SplitEntity(@PrimaryKey val id: String, val userId: String, val groupId: String?, val transactionId: String, val mode: String, val version: Long = 0, val currency: String? = null)

/** A member's share of a split: pending, accepted or declined (BR-GRP-003). */
@Entity(tableName = "split_share", indices = [Index("splitId"), Index("userId")])
data class SplitShareEntity(@PrimaryKey val id: String, val splitId: String, val userId: String, val amountMinor: Long, val state: String, val version: Long = 0)

/** An entry of a group's activity (FR-GRP-007); [actorId] is null once that person deleted their profile. */
@Entity(tableName = "grp_activity", indices = [Index("groupId", "createdAt")])
data class GroupActivityEntity(
    @PrimaryKey val id: String,
    val groupId: String,
    val actorId: String?,
    val kind: String,
    val targetId: String?,
    val createdAt: Long,
    val version: Long = 0,
)

/** A chat: one to one, a free group or the chat of a shared thing (BR-CHT-004, DEC-155). */
@Entity(tableName = "conversation", indices = [Index(value = ["thingKind", "thingId"])])
data class ConversationEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val thingKind: String?,
    val thingId: String?,
    val version: Long = 0,
    /** The name of a free group chat. */
    val name: String? = null,
)

/**
 * A message of a chat. An event (spent, withdrew, joined, left) has no text: the app writes it in the
 * reader's language (FR-CHT-003). [authorName] is null for a deleted user (BR-CHT-006).
 */
@Entity(tableName = "chat_message", indices = [Index("conversationId", "receivedAt")])
data class ChatMessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val authorId: String?,
    val authorName: String?,
    val kind: String,
    val body: String?,
    val event: String?,
    val amountMinor: Long?,
    val currency: String?,
    val receivedAt: Long,
    val version: Long = 0,
    /** BR-CHT-007: the place the server gave it. */
    val position: Long = 0,
    /** BR-CHT-003: changed by its author; deleted shows "Message deleted" and has no text on the device. */
    val edited: Boolean = false,
    val deleted: Boolean = false,
)

/** The user's own balance alerts on a joint account they do not own (FR-ACC-020). */
@Entity(tableName = "account_member_setting")
data class AccountMemberSettingEntity(
    @PrimaryKey val accountId: String,
    val minAlertEnabled: Boolean,
    val minAlertThresholdMinor: Long?,
    val maxAlertEnabled: Boolean,
    val maxAlertThresholdMinor: Long?,
    val version: Long = 0,
)

/** A share waiting for the user's answer, with who paid (DEC-209). */
data class PendingShareRow(val shareId: String, val amountMinor: Long, val currency: String?, val payerId: String, val payerName: String?)
