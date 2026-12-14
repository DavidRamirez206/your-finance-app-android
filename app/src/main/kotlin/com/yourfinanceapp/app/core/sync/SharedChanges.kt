package com.yourfinanceapp.app.core.sync

import com.yourfinanceapp.app.core.db.ConversationMemberEntity
import com.yourfinanceapp.app.core.db.AccountMemberSettingEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.PlanMemberEntity
import com.yourfinanceapp.app.core.db.SharePaymentEntity
import com.yourfinanceapp.app.core.db.BudgetEntity
import com.yourfinanceapp.app.core.db.BudgetScopeEntity
import com.yourfinanceapp.app.core.db.ChallengeEntity
import com.yourfinanceapp.app.core.db.ChallengeEntryEntity
import com.yourfinanceapp.app.core.db.GoalAccountEntity
import com.yourfinanceapp.app.core.db.GoalEntity
import com.yourfinanceapp.app.core.db.ChatMessageEntity
import com.yourfinanceapp.app.core.db.ConversationEntity
import com.yourfinanceapp.app.core.db.DebtLinkEntity
import com.yourfinanceapp.app.core.db.DebtLinkEventEntity
import com.yourfinanceapp.app.core.db.GroupActivityEntity
import com.yourfinanceapp.app.core.db.GroupBudgetEntity
import com.yourfinanceapp.app.core.db.GroupEntity
import com.yourfinanceapp.app.core.db.GroupSharedAccountEntity
import com.yourfinanceapp.app.core.db.SharedAccountEntity
import com.yourfinanceapp.app.core.db.SharedCategoryEntity
import com.yourfinanceapp.app.core.db.SharedTransactionEntity
import com.yourfinanceapp.app.core.db.ShoppingItemEntity
import com.yourfinanceapp.app.core.db.ShoppingListEntity
import com.yourfinanceapp.app.core.db.SplitEntity
import com.yourfinanceapp.app.core.db.SplitShareEntity
import com.yourfinanceapp.rules.text.TextKey
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.OffsetDateTime

/**
 * The rows of shared things in the change feed: shopping lists, groups and what they show, membership
 * chats and the user's alerts on joint accounts (SHP, GRP, ADR-0027). An account or a transaction of
 * another person that only a group shows (`access` = `group`) is kept apart from the user's ledger, so it
 * never counts in their totals (FR-GRP-004).
 */
class SharedChanges(private val db: AppDatabase) {

    /** True when the row was one of these and is stored; false leaves it to the ledger. */
    suspend fun apply(change: RemoteChange, busy: Set<String>): Boolean {
        val row = change.row
        val version = change.version
        // A list or an item with a change of its own still waiting stays as the user has it (ADR-0002).
        if (change.table in QUEUED && row.text("id") in busy) return true
        when (change.table) {
            "shopping_list" -> db.shopping().upsertList(
                ShoppingListEntity(row.text("id")!!, row.text("owner_id")!!, row.text("name")!!, TextKey.of(row.text("name")!!), row.text("description"), row.text("currency")!!.trim(), version, row.text("icon")),
            )
            "shopping_item" -> db.shopping().upsertItem(
                ShoppingItemEntity(
                    row.text("id")!!, row.text("list_id")!!, row.text("name")!!, row.number("price_minor")!!, row.flag("bought"), row.text("created_by"),
                    row.instant("created_at"), version,
                ),
            )
            "grp" -> db.groups().upsertGroup(GroupEntity(row.text("id")!!, row.text("owner_id")!!, row.text("name")!!, row.text("color")!!, version))
            "grp_shared_account" -> db.groups().upsertShare(
                GroupSharedAccountEntity(row.text("id")!!, row.text("group_id")!!, row.text("user_id")!!, row.text("account_id")!!, version),
            )
            "grp_budget" -> db.groups().upsertBudget(
                GroupBudgetEntity(
                    id = row.text("id")!!, groupId = row.text("group_id")!!, createdBy = row.text("created_by"), name = row.text("name")!!,
                    description = row.text("description"), period = row.text("period")!!, startDate = row.text("start_date"), endDate = row.text("end_date"),
                    amountMinor = row.number("amount_minor")!!, currency = row.text("currency")!!.trim(), tendencyAlert = row.flag("tendency_alert"),
                    exceededAlert = row.flag("exceeded_alert"), monthStartDay = row.number("month_start_day")!!.toInt(), timeZone = row.text("time_zone")!!,
                    version = version,
                ),
            )
            "split" -> db.groups().upsertSplit(
                SplitEntity(row.text("id")!!, row.text("user_id")!!, row.text("group_id"), row.text("transaction_id")!!, row.text("mode")!!, version, row.text("currency")?.trim()),
            )
            "split_share" -> db.groups().upsertShareOfSplit(
                SplitShareEntity(row.text("id")!!, row.text("split_id")!!, row.text("user_id")!!, row.number("amount_minor")!!, row.text("state")!!, version),
            )
            // DEC-210: a savings challenge and everyone's percentage.
            "challenge" -> db.challenges().upsertChallenge(
                ChallengeEntity(row.text("id")!!, row.text("owner_id")!!, row.text("name")!!, row.text("ends_on")!!, row.text("closed_at")?.let { OffsetDateTime.parse(it).toInstant().toEpochMilli() }, version),
            )
            "challenge_entry" -> db.challenges().upsertEntry(
                ChallengeEntryEntity(row.text("id")!!, row.text("challenge_id")!!, row.text("user_id")!!, row.text("goal_id")!!, row.number("percent")!!.toInt(), row.number("place")?.toInt(), version),
            )
            "grp_activity" -> db.groups().upsertActivity(
                GroupActivityEntity(row.text("id")!!, row.text("group_id")!!, row.text("actor_id"), row.text("kind")!!, row.text("target_id"), row.instant("created_at"), version),
            )
            "conversation" -> db.chat().upsertConversation(
                ConversationEntity(row.text("id")!!, row.text("kind")!!, row.text("thing_kind"), row.text("thing_id"), version, row.text("name")),
            )
            // DEC-155: the people of one-to-one and group chats, with public fields only.
            "conversation_member" -> {
                val member = row["member"] as? JsonObject
                db.chatQueue().upsertMember(
                    ConversationMemberEntity(
                        row.text("id")!!, row.text("conversation_id")!!, row.text("user_id")!!, row.text("role")!!, row.instant("joined_at"),
                        member?.text("first_name"), member?.text("last_name"), member?.text("username"), version,
                    ),
                )
            }
            "chat_message" -> db.chat().upsertMessage(
                ChatMessageEntity(
                    id = row.text("id")!!, conversationId = row.text("conversation_id")!!, authorId = row.text("author_id"), authorName = row.text("author_name"),
                    kind = row.text("kind")!!, body = row.text("body"), event = row.text("event"), amountMinor = row.number("amount_minor"),
                    currency = row.text("currency")?.trim(), receivedAt = row.instant("received_at"), version = version,
                    position = row.number("position") ?: 0, edited = row.flag("edited"), deleted = row.flag("deleted"),
                ),
            )
            "account_member_setting" -> db.chat().upsertSetting(
                AccountMemberSettingEntity(
                    row.text("account_id")!!, row.flag("min_alert_enabled"), row.number("min_alert_threshold_minor"), row.flag("max_alert_enabled"),
                    row.number("max_alert_threshold_minor"), version,
                ),
            )
            "debt_link" -> db.links().upsertLink(
                DebtLinkEntity(
                    row.text("id")!!, row.text("lender_id")!!, row.text("borrower_id")!!, row.text("lender_debt_id")!!, row.text("borrower_debt_id"),
                    row.text("currency")!!.trim(), row.number("amount_minor")!!, row.text("due_date")!!, row.text("state")!!, version,
                ),
            )
            "plan_member" -> db.sharedPlans().upsertSettings(
                PlanMemberEntity(row.text("id")!!, row.text("plan_id")!!, row.text("source_account_id"), row.text("category_id"), version),
            )
            "share_payment" -> db.sharedPlans().upsertPaid(
                SharePaymentEntity(row.text("id")!!, row.text("occurrence_id")!!, row.text("user_id")!!, row.number("amount_minor")!!, row.text("transaction_id")!!, version),
            )
            "debt_link_event" -> db.links().upsertEvent(
                DebtLinkEventEntity(
                    row.text("id")!!, row.text("link_id")!!, row.text("kind")!!, row.text("author_id"), row.number("amount_minor"), row.text("due_date"),
                    row.text("state")!!, row.instant("created_at"), version,
                    decidedAt = row.text("decided_at")?.let { OffsetDateTime.parse(it).toInstant().toEpochMilli() },
                ),
            )
            "goal" -> {
                val id = row.text("id")!!
                db.planning().upsertGoal(
                    GoalEntity(
                        id, row.text("name")!!, row.text("description"), row.number("target_minor")!!, row.text("currency")!!.trim(), row.number("manual_saved_minor")!!,
                        row.text("desired_date")!!, row.text("color")!!, row.text("icon")!!, version,
                        // BR-GOL-006: the shared goal of a joint account someone else owns.
                        ownerId = row.text("user_id").takeIf { row.text("access") == "joint" },
                    ),
                )
                db.planning().unlinkAccounts(id)
                db.planning().linkAccounts(row.ids("account_ids").map { GoalAccountEntity(id, it) })
            }
            "budget" -> {
                val id = row.text("id")!!
                db.planning().upsertBudget(
                    BudgetEntity(
                        id, row.text("name")!!, row.text("description"), row.text("period")!!, row.text("start_date"), row.text("end_date"),
                        row.number("amount_minor")!!, row.text("currency")!!.trim(), row.flag("tendency_alert"), row.flag("exceeded_alert"), version,
                    ),
                )
                db.planning().clearScope(id)
                db.planning().addScope(
                    row.ids("category_ids").map { BudgetScopeEntity(id, "category", it) } + row.ids("account_ids").map { BudgetScopeEntity(id, "account", it) } +
                        row.ids("tag_ids").map { BudgetScopeEntity(id, "tag", it) },
                )
            }
            "account" -> {
                if (row.text("access") != GROUP) return false
                db.groups().upsertSharedAccount(
                    SharedAccountEntity(
                        row.text("id")!!, row.text("user_id")!!, row.text("name")!!, row.text("type")!!, row.text("currency")!!.trim(), row.text("color")!!,
                        row.number("balance_minor")!!, version,
                    ),
                )
            }
            "transaction" -> {
                category(row)
                if (row.text("access") != GROUP) return false
                db.groups().upsertSharedTransaction(
                    SharedTransactionEntity(
                        id = row.text("id")!!, userId = row.text("user_id")!!, type = row.text("type")!!, amountMinor = row.number("amount_minor")!!,
                        currency = row.text("currency")!!.trim(), accountId = row.text("account_id"), sourceAccountId = row.text("source_account_id"),
                        destinationAccountId = row.text("destination_account_id"), categoryId = row.text("category_id"), note = row.text("note"),
                        groupId = row.text("group_id"), recordedAt = row.instant("recorded_at"), deleted = row.flag("deleted"), version = version,
                    ),
                )
            }
            else -> return false
        }
        return true
    }

    /** BR-ACC-021, BR-GRP-002: another person's transaction brings its category, read only. */
    private suspend fun category(row: JsonObject) {
        val category = row.obj("category") ?: return
        db.groups().upsertCategory(
            SharedCategoryEntity(category.text("id")!!, category.text("type"), category.text("name"), category.text("default_key"), category.text("icon")),
        )
    }

    /** What goes with a row the server deleted, or that the user no longer sees. */
    suspend fun remove(gone: RemoteTombstone) {
        val id = gone.id
        when (gone.table) {
            "shopping_list" -> {
                db.shopping().deleteItemsOf(id)
                db.shopping().deleteList(id)
                leftChat("list", id)
            }
            "shopping_item" -> db.shopping().deleteItem(id)
            // The user left the group, or it was deleted: nothing of it stays (BR-GRP-005).
            "grp" -> {
                db.groups().deleteSplitSharesOfGroup(id)
                db.groups().deleteSplitsOf(id)
                db.groups().deleteBudgetsOf(id)
                db.groups().deleteActivityOf(id)
                db.groups().deleteSharesOfGroup(id)
                db.groups().deleteGroup(id)
                leftChat("group", id)
            }
            "grp_shared_account" -> db.groups().deleteShare(id)
            "grp_budget" -> db.groups().deleteBudget(id)
            "split" -> {
                db.groups().deleteSharesOf(id)
                db.groups().deleteSplit(id)
            }
            "split_share" -> db.groups().deleteShareOfSplit(id)
            "grp_activity" -> db.groups().deleteActivity(id)
            // The user left the challenge, or it was cancelled: nothing of it stays.
            "challenge" -> {
                db.challenges().deleteEntriesOf(id)
                db.challenges().deleteChallenge(id)
                leftChat("challenge", id)
            }
            "challenge_entry" -> db.challenges().deleteEntry(id)
            // An account no longer shown by a group, or a joint account the user left.
            "account" -> {
                db.groups().deleteSharedAccount(id)
                db.planning().unlinkAccount(id)
                db.chat().deleteSetting(id)
                leftChat("account", id)
            }
            "transaction" -> db.groups().deleteSharedTransaction(id)
            "goal" -> {
                db.planning().unlinkAccounts(id)
                db.planning().deleteGoal(id)
            }
            "plan_member" -> db.sharedPlans().deleteSettings(id)
            "share_payment" -> db.sharedPlans().deletePaid(id)
            "debt_link" -> {
                db.links().deleteEventsOf(id)
                db.links().deleteLink(id)
            }
            "budget" -> {
                db.planning().clearScope(id)
                db.planning().deleteBudget(id)
            }
            // DEC-155: someone left a chat; when it was the user, nothing of that chat stays.
            "conversation_member" -> {
                val member = db.chatQueue().member(id) ?: return
                if (member.userId == db.profile().myId()) forgetChat(member.conversationId) else db.chatQueue().deleteMember(id)
            }
        }
    }

    private suspend fun forgetChat(conversationId: String) {
        db.chatQueue().deleteMessagesOf(conversationId)
        db.chatQueue().deleteMembersOf(conversationId)
        db.chatQueue().deletePendingOf(conversationId)
        db.chatQueue().clearUnread(conversationId)
        db.chatQueue().deleteConversation(conversationId)
    }

    private suspend fun leftChat(kind: String, thingId: String) {
        db.chat().deleteMessagesOf(kind, thingId)
        db.chat().deleteConversationOf(kind, thingId)
    }

    private fun JsonObject.text(key: String): String? = this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
    private fun JsonObject.number(key: String): Long? = text(key)?.toLong()
    private fun JsonObject.flag(key: String): Boolean = text(key) == "true"
    private fun JsonObject.ids(key: String): List<String> = (this[key] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }
    private fun JsonObject.obj(key: String): JsonObject? = this[key]?.takeIf { it !is JsonNull }?.jsonObject
    private fun JsonObject.instant(key: String): Long = OffsetDateTime.parse(text(key)!!).toInstant().toEpochMilli()

    private companion object {
        const val GROUP = "group"
        val QUEUED = setOf("shopping_list", "shopping_item", "goal", "budget")
    }
}
