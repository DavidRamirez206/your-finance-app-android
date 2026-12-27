package com.yourfinanceapp.app.core.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Someone who recorded transactions in a joint account, with the name the server sent. */
data class AuthorName(val userId: String, val name: String)

/** Shopping lists and their items (SHP). */
@Dao
interface ShoppingDao {
    @Query("select * from shopping_list order by nameKey, id") fun observeLists(): Flow<List<ShoppingListEntity>>
    @Query("select * from shopping_list where id = :id") fun observeList(id: String): Flow<ShoppingListEntity?>
    @Query("select * from shopping_list where id = :id") suspend fun list(id: String): ShoppingListEntity?

    /** FR-SHP-004: in the order they were added. */
    @Query("select * from shopping_item where listId = :listId order by createdAt, id") fun observeItems(listId: String): Flow<List<ShoppingItemEntity>>
    @Query("select * from shopping_item where listId = :listId order by createdAt, id") suspend fun items(listId: String): List<ShoppingItemEntity>
    @Query("select * from shopping_item where id = :id") suspend fun item(id: String): ShoppingItemEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertList(list: ShoppingListEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertItem(item: ShoppingItemEntity)
    @Query("delete from shopping_item where id = :id") suspend fun deleteItem(id: String)
    @Query("delete from shopping_item where listId = :listId") suspend fun deleteItemsOf(listId: String)
    @Query("delete from shopping_list where id = :id") suspend fun deleteList(id: String)
}

/** Groups and what they show (GRP). */
@Dao
interface GroupDao {
    @Query("select * from grp order by name collate nocase, id") fun observeGroups(): Flow<List<GroupEntity>>
    @Query("select * from grp where id = :id") suspend fun group(id: String): GroupEntity?
    @Query("select count(*) from grp") suspend fun groupCount(): Int

    @Query("select * from grp_shared_account where groupId = :groupId order by id") fun observeShares(groupId: String): Flow<List<GroupSharedAccountEntity>>
    @Query("select exists (select 1 from grp_shared_account where accountId = :accountId)") suspend fun isShared(accountId: String): Boolean
    @Query("select * from shared_account where id in (select accountId from grp_shared_account where groupId = :groupId) order by name collate nocase, id")
    fun observeSharedAccounts(groupId: String): Flow<List<SharedAccountEntity>>

    /** Other members' transactions of one shared account, newest first. */
    @Query("select * from shared_transaction where not deleted and :accountId in (accountId, sourceAccountId, destinationAccountId) order by recordedAt desc, id")
    fun observeSharedTransactions(accountId: String): Flow<List<SharedTransactionEntity>>

    /** Other members' expenses attached to the group. */
    @Query("select * from shared_transaction where not deleted and groupId = :groupId order by recordedAt desc, id")
    suspend fun attachedByOthers(groupId: String): List<SharedTransactionEntity>

    /** One of the user's own transactions, not deleted. */
    @Query("select * from `transaction` where id = :id and recordedBy is null and not deleted") suspend fun ownTransaction(id: String): TransactionEntity?

    /** One of the user's own accounts: never a joint account of someone else. */
    @Query("select * from account where id = :id and ownerId is null") suspend fun ownAccount(id: String): AccountEntity?

    @Query("select * from split_share where id = :id and userId = :userId") suspend fun shareOf(id: String, userId: String): SplitShareEntity?
    @Query("select * from split where id = :id and userId = :userId") suspend fun splitOf(id: String, userId: String): SplitEntity?
    @Query("select count(*) from split_share where splitId = :splitId and userId <> :userId and state = 'accepted'") suspend fun acceptedByOthers(splitId: String, userId: String): Int

    /** The user's own expenses attached to the group. */
    @Query("select * from `transaction` where not deleted and recordedBy is null and groupId = :groupId")
    suspend fun attachedByMe(groupId: String): List<TransactionEntity>

    @Query("select * from shared_category where id = :id") suspend fun category(id: String): SharedCategoryEntity?

    @Query("select * from grp_budget where groupId = :groupId order by name collate nocase, id") fun observeBudgets(groupId: String): Flow<List<GroupBudgetEntity>>
    @Query("select * from grp_budget where id = :id") suspend fun budget(id: String): GroupBudgetEntity?

    @Query("select * from split where groupId = :groupId order by id") fun observeSplits(groupId: String): Flow<List<SplitEntity>>
    @Query("select * from split where id = :id") suspend fun split(id: String): SplitEntity?
    @Query("select exists (select 1 from split where transactionId = :transactionId)") suspend fun isSplit(transactionId: String): Boolean
    @Query("select * from split_share where splitId = :splitId order by id") suspend fun shares(splitId: String): List<SplitShareEntity>
    /** BR-GRP-006: the parts asked of an expense that nobody answered yet. */
    @Query("select sh.* from split_share sh join split s on s.id = sh.splitId where s.transactionId = :transactionId and sh.state = 'pending' order by sh.id")
    suspend fun pendingSharesOf(transactionId: String): List<SplitShareEntity>
    @Query("select * from split_share where id = :id") suspend fun share(id: String): SplitShareEntity?

    /** FR-GRP-006, DEC-209: the user's shares of other people's splits that wait for an answer, newest split first. */
    @Query(
        "select sh.id as shareId, sh.amountMinor as amountMinor, sp.currency as currency, sp.userId as payerId, " +
            // Someone of the same group who is not a friend is named by their membership.
            "coalesce(nullif(trim(coalesce(f.firstName, '') || ' ' || coalesce(f.lastName, '')), ''), " +
            "(select m.firstName || ' ' || m.lastName from membership m where m.userId = sp.userId limit 1)) as payerName " +
            "from split_share sh join split sp on sp.id = sh.splitId left join friend f on f.userId = sp.userId " +
            "where sh.userId = :me and sp.userId <> :me and sh.state = 'pending' order by sp.version desc, sh.id",
    )
    fun observePendingShares(me: String): Flow<List<PendingShareRow>>

    /** FR-GRP-007: newest first. */
    @Query("select * from grp_activity where groupId = :groupId order by createdAt desc, version desc") fun observeActivity(groupId: String): Flow<List<GroupActivityEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertGroup(group: GroupEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertShare(share: GroupSharedAccountEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertSharedAccount(account: SharedAccountEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertSharedTransaction(transaction: SharedTransactionEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertCategory(category: SharedCategoryEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertBudget(budget: GroupBudgetEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertSplit(split: SplitEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertShareOfSplit(share: SplitShareEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertActivity(activity: GroupActivityEntity)

    @Query("delete from grp_shared_account where id = :id") suspend fun deleteShare(id: String)
    @Query("delete from shared_account where id = :id") suspend fun deleteSharedAccount(id: String)
    @Query("delete from shared_transaction where id = :id") suspend fun deleteSharedTransaction(id: String)
    @Query("delete from grp_budget where id = :id") suspend fun deleteBudget(id: String)
    @Query("delete from split_share where splitId = :splitId") suspend fun deleteSharesOf(splitId: String)
    @Query("delete from split_share where id = :id") suspend fun deleteShareOfSplit(id: String)
    @Query("delete from split where id = :id") suspend fun deleteSplit(id: String)
    @Query("delete from grp_activity where id = :id") suspend fun deleteActivity(id: String)

    // The user left the group, or it was deleted: nothing of it stays on the device.
    @Query("delete from grp where id = :id") suspend fun deleteGroup(id: String)
    @Query("delete from grp_shared_account where groupId = :groupId") suspend fun deleteSharesOfGroup(groupId: String)
    @Query("delete from grp_budget where groupId = :groupId") suspend fun deleteBudgetsOf(groupId: String)
    @Query("delete from split_share where splitId in (select id from split where groupId = :groupId)") suspend fun deleteSplitSharesOfGroup(groupId: String)
    @Query("delete from split where groupId = :groupId") suspend fun deleteSplitsOf(groupId: String)
    @Query("delete from grp_activity where groupId = :groupId") suspend fun deleteActivityOf(groupId: String)
}

/** The activity of shared things and the user's alerts on joint accounts (ADR-0027, FR-SHR-007). */
@Dao
interface ActivityDao {
    @Query("select * from conversation where thingKind = :kind and thingId = :thingId") suspend fun conversationOf(kind: String, thingId: String): ConversationEntity?

    /** BR-SHR-010: the newest first, by the server's clock. */
    @Query(
        "select m.* from activity m join conversation c on c.id = m.conversationId " +
            "where c.thingKind = :kind and c.thingId = :thingId order by m.receivedAt desc, m.version desc",
    )
    fun observeActivity(kind: String, thingId: String): Flow<List<ActivityEntity>>

    /** The transactions of an account, not deleted, in a period (FR-SHR-005). */
    @Query(
        "select * from `transaction` where not deleted and :accountId in (accountId, sourceAccountId, destinationAccountId) " +
            "and recordedAt between :from and :until",
    )
    suspend fun movementsOf(accountId: String, from: Long, until: Long): List<TransactionEntity>

    /** The names of the other people who recorded something in an account, also of those who left it (BR-GOL-005). */
    @Query(
        "select distinct recordedBy as userId, authorName as name from `transaction` " +
            "where recordedBy is not null and authorName is not null and :accountId in (accountId, sourceAccountId, destinationAccountId)",
    )
    suspend fun authorsOf(accountId: String): List<AuthorName>

    @Query("select * from account_member_setting where accountId = :accountId") fun observeSetting(accountId: String): Flow<AccountMemberSettingEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertConversation(conversation: ConversationEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertActivity(entry: ActivityEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertSetting(setting: AccountMemberSettingEntity)
    @Query("delete from activity where conversationId in (select id from conversation where thingKind = :kind and thingId = :thingId)")
    suspend fun deleteActivityOf(kind: String, thingId: String)
    @Query("delete from conversation where thingKind = :kind and thingId = :thingId") suspend fun deleteConversationOf(kind: String, thingId: String)
    @Query("delete from account_member_setting where accountId = :accountId") suspend fun deleteSetting(accountId: String)
}
