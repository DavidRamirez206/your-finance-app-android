package com.yourfinanceapp.app.core.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.room.Update
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow

/** What uses an account: its [kind] and its [name]. */
data class AccountUser(val kind: String, val name: String)

@Dao
interface LedgerDao {
    // ---- accounts ----
    @Insert suspend fun insertAccount(account: AccountEntity)
    @Update suspend fun updateAccount(account: AccountEntity)

    @Query("delete from account where id = :id") suspend fun deleteAccount(id: String)

    /**
     * Other members' transactions of a joint account the user left, once its entries are gone. One that also moved an
     * account the user still has, as a transfer between two joint accounts, stays with it.
     */
    @Query(
        "delete from `transaction` where recordedBy is not null and :accountId in (accountId, sourceAccountId, destinationAccountId) " +
            "and id not in (select transactionId from account_entry)",
    )
    suspend fun deleteOthersTransactionsOf(accountId: String)
    @Query("select * from account where id = :id") suspend fun account(id: String): AccountEntity?
    @Query("select * from account order by nameKey") fun observeAccounts(): Flow<List<AccountEntity>>
    @Query("select * from account order by nameKey") suspend fun observeAccountsOnce(): List<AccountEntity>
    @Query("select count(*) from account where nameKey = :nameKey and id <> :exceptId") suspend fun accountsNamed(nameKey: String, exceptId: String): Int
    @Query("update account set syncState = :state where id = :id") suspend fun setAccountSync(id: String, state: SyncState)

    /** Any transaction, even a deleted one (BR-ACC-008, BR-ACC-009). */
    @Query("select count(*) from account_entry where accountId = :accountId") suspend fun entryCount(accountId: String): Int

    /** DEC-177: goals linked to the account, which lock its type and initial balance. */
    @Query("select count(*) from goal_account where accountId = :accountId") suspend fun goalLinks(accountId: String): Int

    /** BR-ACC-009: budgets, goals, planned payments and debts that use the account (its own installment plan aside). */
    @Query(
        """select (select count(*) from budget_scope where kind = 'account' and refId = :accountId)
        + (select count(*) from goal_account where accountId = :accountId)
        + (select count(*) from goal_pocket join pocket on pocket.id = goal_pocket.pocketId where pocket.accountId = :accountId)
        + (select count(*) from planned_payment where :accountId in (accountId, destinationAccountId) and installmentPlanId is null)
        + (select count(*) from debt where accountId = :accountId)""",
    )
    suspend fun accountUses(accountId: String): Int

    /** AC-ACC-010-03: one of the records that use the account, by its kind and its name (a debt, by its person). */
    @Query(
        """select 'goal' as kind, goal.name as name from goal_account join goal on goal.id = goal_account.goalId where goal_account.accountId = :accountId
        union all select 'goal', goal.name from goal_pocket join pocket on pocket.id = goal_pocket.pocketId join goal on goal.id = goal_pocket.goalId where pocket.accountId = :accountId
        union all select 'budget', budget.name from budget_scope join budget on budget.id = budget_scope.budgetId where budget_scope.kind = 'account' and budget_scope.refId = :accountId
        union all select 'planned_payment', name from planned_payment where :accountId in (accountId, destinationAccountId) and installmentPlanId is null
        union all select 'debt', trim(counterparty.firstName || ' ' || coalesce(counterparty.lastName, '')) from debt join counterparty on counterparty.id = debt.counterpartyId where debt.accountId = :accountId
        limit 1""",
    )
    suspend fun accountUser(accountId: String): AccountUser?

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertAccount(account: AccountEntity)
    @Query("select max(sequence) from account_entry where accountId = :accountId") suspend fun maxSequence(accountId: String): Long?

    // ---- categories and tags ----
    @Query("delete from category where id = :id") suspend fun deleteCategory(id: String)
    @Query("delete from tag where id = :id") suspend fun deleteTag(id: String)
    /** Written through [upsertCategory], which keeps the search key. */
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertCategoryRow(category: CategoryEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertTag(tag: TagEntity)
    @Query("select * from tag where id = :id") suspend fun tag(id: String): TagEntity?
    @Query("select * from tag order by nameKey") suspend fun tags(): List<TagEntity>
    @Query("select nameKey from tag where id != :exceptId") suspend fun tagKeys(exceptId: String): List<String>
    @RawQuery(observedEntities = [TagEntity::class]) fun observeTagQuery(query: SupportSQLiteQuery): Flow<List<TagEntity>>
    /** BR-TAG-002 (DEC-096): deleted transactions do not count. */
    @Query("select count(*) from transaction_tag tt join `transaction` t on t.id = tt.transactionId where tt.tagId = :id and not t.deleted") suspend fun transactionsWithTag(id: String): Long
    /** DEC-096: deleted transactions lose a tag that is deleted. */
    @Query("delete from transaction_tag where tagId = :id") suspend fun detachTag(id: String)
    /** BR-TAG-002, BR-CAT-004: the budgets that follow a tag or a category, by [kind]. */
    @Query("select b.name from budget_scope s join budget b on b.id = s.budgetId where s.kind = :kind and s.refId = :id order by b.name") suspend fun budgetsOf(kind: String, id: String): List<String>
    @Query("select count(*) from planned_payment_tag where tagId = :id") suspend fun plannedPaymentsWithTag(id: String): Long

    @Query("select * from category where id = :id") suspend fun category(id: String): CategoryEntity?
    @Query("select * from category") suspend fun categories(): List<CategoryEntity>
    @Query("select * from category") fun observeCategories(): Flow<List<CategoryEntity>>
    @Query("update category set visible = :visible where id = :id") suspend fun setCategoryVisible(id: String, visible: Boolean)
    @Query("update category set visible = 0 where parentId = :parentId") suspend fun hideSubcategories(parentId: String)
    @Query("select count(*) from category where parentId = :id") suspend fun subcategoryCount(id: String): Long
    /** BR-CAT-004: deleted transactions count too. */
    @Query("select count(*) from `transaction` where categoryId = :id") suspend fun transactionsWithCategory(id: String): Long
    @Query("select count(*) from planned_payment where categoryId = :id") suspend fun plannedPaymentsWithCategory(id: String): Long
    /** BR-CAT-005: category and time of the transactions of [type] recorded since [since], deleted ones left out. */
    @Query("select categoryId, recordedAt from `transaction` where not deleted and type = :type and origin not in ('refund', 'cashback') and categoryId is not null and recordedAt >= :since")
    suspend fun categoryUses(type: String, since: Long): List<CategoryUseRow>
    /** BR-CAT-011: the types of the records with the category [id] or one of its subcategories; a budget and a share of a plan are expenses. */
    @Query(
        """with family as (select id from category where id = :id or parentId = :id)
        select case when origin in ('refund', 'cashback') then 'expense' else type end from `transaction` where categoryId in family
        union select type from planned_payment where categoryId in family
        union select 'expense' from budget_scope where kind = 'category' and refId in family
        union select 'expense' from plan_member where categoryId in family""",
    )
    suspend fun typesUsingCategory(id: String): List<String>
    @Query("update category set type = :type, bothTypes = :both where parentId = :parentId") suspend fun setSubcategoriesType(parentId: String, type: String, both: Boolean)
    @RawQuery(observedEntities = [CategoryEntity::class, TransactionEntity::class]) fun observeCategoryQuery(query: SupportSQLiteQuery): Flow<List<CategoryEntity>>
    /** BR-CAT-003: the other categories at the level of [parentId] that serve for [type], or every one for [both]. */
    @Query("select * from category where id <> :id and (:both or bothTypes or type = :type) and parentId is :parentId")
    suspend fun siblings(id: String, type: String, both: Boolean, parentId: String?): List<CategoryEntity>
    @Query("select * from `transaction` where id in (:ids)") suspend fun transactions(ids: List<String>): List<TransactionEntity>
    @Query("select count(*) from tag where id in (:ids)") suspend fun tagsFound(ids: List<String>): Int

    // ---- transactions ----
    /** Written through [insertTransaction] and [updateTransaction], which keep the search key and the recording order. */
    @Insert suspend fun insertTransactionRow(transaction: TransactionEntity)
    @Update suspend fun updateTransactionRow(transaction: TransactionEntity)
    /** The purchases and cash advances of the credit card [accountId] that can have a plan (BR-ACC-013). */
    @Query("select * from `transaction` where :accountId in (accountId, sourceAccountId) and not deleted and (installments > 1 or interestInOne)") suspend fun inInstallmentsOf(accountId: String): List<TransactionEntity>
    /**
     * What lowered the pending installments of a plan, with the ones it replaced (BR-ACC-029, BR-TRX-031), the oldest first. Of
     * any account: a payment of a card that only paid interest is a movement of the one that paid (BR-ACC-045).
     */
    @Query("select * from `transaction` where not deleted and prepaidPlan is not null order by recordedAt, recordSeq") suspend fun loweredPlans(): List<TransactionEntity>
    @Query("select max(recordSeq) from `transaction`") suspend fun maxRecordSeq(): Long?

    /**
     * BR-TRX-025: movements of the same instant (an installment and its interest, a transfer and its cost) follow the
     * order of the account they were paid from, which every device of the person receives, and not the order they arrived in.
     * The interest that a credit card paid itself goes after what its payment took from the other account (BR-ACC-045).
     */
    @Transaction
    suspend fun orderSameInstant() {
        orderByAccount()
        orderInterestOfCards()
    }
    @Query(
        """update `transaction` set recordSeq = (select max(e.sequence) from account_entry e
            where e.transactionId = `transaction`.id and e.accountId = coalesce(`transaction`.accountId, `transaction`.sourceAccountId))
            where recordedAt in (select recordedAt from `transaction` group by recordedAt having count(*) > 1)
            and recordSeq <> (select max(e.sequence) from account_entry e
            where e.transactionId = `transaction`.id and e.accountId = coalesce(`transaction`.accountId, `transaction`.sourceAccountId))
            and not (origin = 'installment' and type = 'expense' and accountId in (select id from account where type = 'credit_card'))"""
    )
    suspend fun orderByAccount()
    @Query(
        """update `transaction` set recordSeq = (select max(o.recordSeq) + 1 from `transaction` o
            where o.originRef = `transaction`.originRef and o.recordedAt = `transaction`.recordedAt and o.id <> `transaction`.id)
            where origin = 'installment' and type = 'expense' and accountId in (select id from account where type = 'credit_card')
            and recordSeq <> (select max(o.recordSeq) + 1 from `transaction` o
            where o.originRef = `transaction`.originRef and o.recordedAt = `transaction`.recordedAt and o.id <> `transaction`.id)"""
    )
    suspend fun orderInterestOfCards()
    @Query("select exists (select 1 from `transaction` where not deleted and recordedBy is null)") suspend fun anyTransaction(): Boolean

    /** BR-TRX-031: what came back of the expense [id]. */
    @Query("select * from `transaction` where originRef = :id and origin in ('refund', 'cashback') and not deleted") suspend fun refundsOf(id: String): List<TransactionEntity>
    /** BR-TRX-029: the last one of [type] the user recorded by hand; a charge of the bank, like the cost of a transfer, does not say how they pay. */
    @Query("select * from `transaction` where type = :type and origin = 'manual' and recordedBy is null and not deleted and (categoryId is null or categoryId not in (select id from category where defaultKey = 'financial_expenses_fees')) order by recordedAt desc, recordSeq desc limit 1") suspend fun lastByHand(type: String): TransactionEntity?
    @Insert suspend fun insertTags(tags: List<TransactionTagEntity>)

    @Query("select * from `transaction` where id = :id") suspend fun transaction(id: String): TransactionEntity?
    @Query("select * from `transaction` where warrantyMonths is not null and not deleted and recordedBy is null") suspend fun warranties(): List<TransactionEntity>

    /** BR-NOT-003: how many the user recorded from [from] and before [to]; what other members record in a joint account is not theirs. */
    @Query("select count(*) from `transaction` where recordedAt >= :from and recordedAt < :to and recordedBy is null") suspend fun recordedBetween(from: Long, to: Long): Int
    @Query("select tagId from transaction_tag where transactionId = :transactionId order by tagId") suspend fun tagIds(transactionId: String): List<String>
    @Query("delete from transaction_tag where transactionId = :transactionId") suspend fun deleteTags(transactionId: String)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertOperatingCosts(costs: List<TransactionOperatingCostEntity>)
    @Query("delete from transaction_operating_cost where transactionId = :transactionId") suspend fun deleteOperatingCosts(transactionId: String)
    @Query("select * from transaction_operating_cost where transactionId = :transactionId order by position") suspend fun operatingCosts(transactionId: String): List<TransactionOperatingCostEntity>
    @Query("update `transaction` set syncState = :state where id = :id") suspend fun setTransactionSync(id: String, state: SyncState)

    /** FR-CUR-007: the rates kept were to another local currency; the rates of each date give the value until the server's arrive. */
    @Query("update `transaction` set localRate = null where recordedBy is null and localRate is not null") suspend fun forgetLocalRates()
    @Query("select * from `transaction` where originalCurrency = :currency and recordedBy is null") suspend fun typedIn(currency: String): List<TransactionEntity>
    @Query("update `transaction` set localRate = :rate where id = :id") suspend fun setLocalRate(id: String, rate: String?)

    /** History order: newest first, ties by recording order (BR-TRX-025). */
    @Query("select * from `transaction` where not deleted order by happenedAt desc, recordedAt desc, recordSeq desc, id desc") fun observeHistory(): Flow<List<TransactionEntity>>

    /**
     * BR-ACC-034: what was charged to a card without a plan of installments from [since] on: purchases less what came back, and the
     * cash advances from before they had one. The interest that it paid with what it had in favor (BR-ACC-045) is not.
     */
    @Query("select coalesce(sum(amountMinor - refundedMinor), 0) from `transaction` where not deleted and installments = 1 and not interestInOne and origin <> 'installment' and happenedAt >= :since and ((accountId = :accountId and type = 'expense') or (sourceAccountId = :accountId and type = 'transfer'))")
    suspend fun cardSpentSince(accountId: String, since: Long): Long

    /** BR-ACC-038: what entered the credit card [accountId] or was charged to it from [since] on, but for the payments of its installments. */
    @Query("select * from `transaction` where not deleted and origin <> 'installment' and happenedAt >= :since and :accountId in (accountId, sourceAccountId, destinationAccountId)")
    suspend fun cardMovementsSince(accountId: String, since: Long): List<TransactionEntity>

    /** BR-ACC-028: the account the latest transfer to [accountId] came from. */
    @Query("select sourceAccountId from `transaction` where destinationAccountId = :accountId and not deleted order by recordedAt desc, recordSeq desc limit 1") suspend fun lastPayer(accountId: String): String?
    @RawQuery(
        observedEntities = [
            TransactionEntity::class, CategoryEntity::class, AccountEntity::class, CounterpartyEntity::class, TransactionTagEntity::class,
            TagEntity::class, AccountEntryEntity::class, OccurrenceEntity::class, PlannedPaymentEntity::class,
        ],
    )
    fun observeHistoryQuery(query: SupportSQLiteQuery): Flow<List<TransactionEntity>>
    @RawQuery(observedEntities = [AccountEntity::class]) fun observeAccountQuery(query: SupportSQLiteQuery): Flow<List<AccountEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertTransactionRow(transaction: TransactionEntity)
    @Query("delete from `transaction` where id = :id") suspend fun deleteTransactionRow(id: String)

    /**
     * What confirming an occurrence recorded, in that order: the transfer and the interest of an installment, or the transaction of a
     * planned payment; of an installment of a bank loan, its repayment first (BR-DBT-015). Also what the payment of a whole credit
     * card did, whose id is then [occurrenceId] (BR-ACC-045).
     */
    @Query("select * from `transaction` where not deleted and ((origin in ('installment', 'planned_payment') and originRef = :occurrenceId) or id = (select transactionId from occurrence where id = :occurrenceId)) order by type desc, recordSeq") suspend fun installmentTransactions(occurrenceId: String): List<TransactionEntity>
    @Query("update `transaction` set syncState = :state where originRef = :originRef") suspend fun setTransactionSyncByOrigin(originRef: String, state: SyncState)
    @Query("update `transaction` set syncState = :state where originRef is not null and originRef = (select originRef from `transaction` where id = :id)") suspend fun setSiblingSync(id: String, state: SyncState)
    @Query("select id from category where defaultKey = :key") suspend fun categoryIdByKey(key: String): String?
    @Query("select distinct transactionId from account_entry where accountId = :accountId") suspend fun transactionIdsOf(accountId: String): List<String>
    @Query("select * from account_entry where accountId = :accountId") suspend fun entries(accountId: String): List<AccountEntryEntity>
    /** Accounts whose balance holds the effect of a change that is not on the server yet. */
    @Query("select distinct accountId from account_entry where transactionId in (select id from `transaction` where syncState <> 'SYNCED')") suspend fun accountsWithWaitingChanges(): List<String>

    // ---- entries ----
    @Query("select * from account_entry where accountId = :accountId and sequence = :sequence") suspend fun entryAt(accountId: String, sequence: Long): AccountEntryEntity?
    /** BR-TRX-030: the movements of an account placed when they happened, for its past balances. */
    @Query("select e.transactionId, e.sequence, e.deltaMinor, coalesce(t.happenedAt, e.recordedAt) as happenedAt from account_entry e left join `transaction` t on t.id = e.transactionId where e.accountId = :accountId and not e.deleted")
    suspend fun datedEntries(accountId: String): List<DatedEntry>
    @Query("select * from account_entry where transactionId = :transactionId") suspend fun entriesOf(transactionId: String): List<AccountEntryEntity>
    @Query("update account_entry set sequence = :to where accountId = :accountId and sequence = :from") suspend fun moveEntry(accountId: String, from: Long, to: Long)
    @Query("delete from account_entry where accountId = :accountId and transactionId = :transactionId") suspend fun deleteEntryRows(accountId: String, transactionId: String)
    @Query("delete from account_entry where transactionId = :transactionId") suspend fun deleteEntriesOfTransaction(transactionId: String)
    @Query("delete from account_entry where accountId = :accountId") suspend fun deleteEntriesOfAccount(accountId: String)
    @Query("delete from account_entry where generation < :generation") suspend fun deleteStaleEntries(generation: Int)
    @Insert suspend fun insertEntry(entry: AccountEntryEntity)

    @Query("select * from account_entry where transactionId = :transactionId and not deleted") suspend fun activeEntries(transactionId: String): List<AccountEntryEntity>
    @Query("select * from account_entry where accountId = :accountId and not deleted order by sequence desc limit 1") suspend fun latestEntry(accountId: String): AccountEntryEntity?
    @Query("select exists (select 1 from account_entry where accountId = :accountId and not deleted and recordedAt > :recordedAt)") suspend fun hasNewerEntry(accountId: String, recordedAt: Long): Boolean
    @Query("update account_entry set deltaMinor = :deltaMinor, balanceAfterMinor = :balanceAfterMinor where accountId = :accountId and transactionId = :transactionId and not deleted")
    suspend fun updateEntry(accountId: String, transactionId: String, deltaMinor: Long, balanceAfterMinor: Long)
    @Query("update account_entry set deleted = 1 where accountId = :accountId and transactionId = :transactionId and not deleted")
    suspend fun deleteEntry(accountId: String, transactionId: String)
    @Query("update account_entry set balanceAfterMinor = balanceAfterMinor + :deltaMinor where accountId = :accountId and sequence > :sequence") suspend fun shiftBalancesAfter(accountId: String, sequence: Long, deltaMinor: Long)
    @Query("update account set balanceMinor = :balanceMinor, lastSequence = :lastSequence where id = :id") suspend fun setBalance(id: String, balanceMinor: Long, lastSequence: Long)
}

@Dao
interface PlanDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertPayment(payment: PlannedPaymentEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertOccurrence(occurrence: OccurrenceEntity)
    @Query("select * from planned_payment where id = :id") suspend fun payment(id: String): PlannedPaymentEntity?
    @Query("select * from planned_payment") suspend fun payments(): List<PlannedPaymentEntity>
    @Query("select * from planned_payment") fun observePayments(): Flow<List<PlannedPaymentEntity>>
    @Query("select * from occurrence order by dueDate") fun observeOccurrences(): Flow<List<OccurrenceEntity>>
    @Query("select * from occurrence where state = 'pending' order by dueDate") suspend fun pending(): List<OccurrenceEntity>
    @Query("select * from planned_payment where :accountId in (accountId, destinationAccountId) order by name") suspend fun paymentsOfAccount(accountId: String): List<PlannedPaymentEntity>

    /** BR-ACC-028: the principal of the installments of [accountId] still to be paid. */
    @Query("select coalesce(sum(o.principalMinor), 0) from occurrence o join planned_payment p on p.id = o.plannedPaymentId where p.accountId = :accountId and p.installmentPlanId is not null and o.state = 'pending'")
    suspend fun pendingPrincipal(accountId: String): Long
    /** Every installment of the plans of [accountId], paid or not, by date. */
    @Query("select o.* from occurrence o join planned_payment p on p.id = o.plannedPaymentId where p.accountId = :accountId and p.installmentPlanId is not null order by o.dueDate")
    suspend fun installmentsOf(accountId: String): List<OccurrenceEntity>
    /** What the next installment of each plan of [accountId] adds up to. */
    @Query(
        """select coalesce(sum(o.principalMinor + coalesce(o.interestMinor, 0)), 0) from occurrence o join planned_payment p on p.id = o.plannedPaymentId
        where p.accountId = :accountId and p.installmentPlanId is not null and o.state = 'pending'
        and o.dueDate = (select min(n.dueDate) from occurrence n where n.plannedPaymentId = p.id and n.state = 'pending')""",
    )
    suspend fun nextInstallmentsMinor(accountId: String): Long
    @Query("select * from occurrence where id = :id") suspend fun occurrence(id: String): OccurrenceEntity?
    @Query("select * from occurrence where state = 'pending' and dueDate >= :from and dueDate <= :to order by dueDate") suspend fun pendingBetween(from: String, to: String): List<OccurrenceEntity>
    @Query("select * from occurrence where plannedPaymentId = :paymentId order by dueDate") suspend fun occurrencesOf(paymentId: String): List<OccurrenceEntity>
    @Query("update planned_payment set name = :name where id = :id and nameAuto") suspend fun rename(id: String, name: String)
    @Query("select * from planned_payment where nameAuto and installmentPlanId is not null") suspend fun automaticallyNamed(): List<PlannedPaymentEntity>
    @Query("delete from planned_payment where id = :id") suspend fun deletePayment(id: String)
    @Query("delete from occurrence where plannedPaymentId = :paymentId") suspend fun deleteOccurrencesOf(paymentId: String)
    @Query("delete from occurrence where id = :id") suspend fun deleteOccurrence(id: String)
    /** DEC-194: whether any occurrence of the payment became a transaction. */
    @Query("select count(*) from occurrence where plannedPaymentId = :paymentId and state = 'confirmed'") suspend fun confirmedCount(paymentId: String): Int
    @Query(
        "delete from occurrence where plannedPaymentId = :paymentId and state = 'pending' " +
            "and not exists (select 1 from share_payment s where s.occurrenceId = occurrence.id)",
    )
    suspend fun deletePending(paymentId: String)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertOccurrenceIfMissing(occurrence: OccurrenceEntity): Long
    @Query("select dueDate from occurrence where plannedPaymentId = :paymentId") suspend fun occurrenceDates(paymentId: String): List<String>
    /** A member's confirmed share keeps its occurrence (BR-PLN-017). */
    @Query(
        "delete from occurrence where plannedPaymentId = :paymentId and state = 'pending' and dueDate >= :today " +
            "and not exists (select 1 from share_payment s where s.occurrenceId = occurrence.id)",
    )
    suspend fun deleteFuturePending(paymentId: String, today: String)
    /** Those that a movement paid: one, or several when it is the payment of a whole credit card (BR-ACC-045). */
    @Query("select * from occurrence where transactionId = :transactionId order by dueDate") suspend fun occurrencesOfTransaction(transactionId: String): List<OccurrenceEntity>
    @Query("select * from planned_payment where frequency = 'recurring' and installmentPlanId is null and ownerId is null order by id") suspend fun recurringPayments(): List<PlannedPaymentEntity>
    @Query("select tagId from planned_payment_tag where plannedPaymentId = :paymentId order by tagId") suspend fun tagsOf(paymentId: String): List<String>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertTags(tags: List<PlannedPaymentTagEntity>)
    @Query("delete from planned_payment_tag where plannedPaymentId = :paymentId") suspend fun deleteTags(paymentId: String)
}

@Dao
interface OutboxDao {
    @Insert suspend fun insert(command: OutboxEntity): Long
    @Update suspend fun update(command: OutboxEntity)

    /** The oldest command: the only one that may be uploaded (BR-XCT-005). */
    @Query("select * from outbox order by position limit 1") suspend fun head(): OutboxEntity?
    @Query("select * from outbox order by position") suspend fun all(): List<OutboxEntity>
    @Query("select * from outbox order by position") fun observeAll(): Flow<List<OutboxEntity>>
    @Query("select * from outbox where position = :position") suspend fun byPosition(position: Long): OutboxEntity?
    @Query("delete from outbox where position = :position") suspend fun delete(position: Long)
    @Query("select count(*) from outbox where entityId = :entityId") suspend fun pendingFor(entityId: String): Int
    @Query("select * from outbox where type = :type order by position") suspend fun ofType(type: String): List<OutboxEntity>
    @Query("select count(*) from outbox") fun observeCount(): Flow<Int>
    /** Without the ones the server refused, which wait for the user; one that is corrected counts again. */
    @Query("select count(*) from outbox where failureRuleId is null") fun observeToSend(): Flow<Int>
    @Query("select count(*) from outbox") suspend fun count(): Int
    /** BR-SET-008: a deletion discards every change still waiting. */
    @Query("delete from outbox") suspend fun deleteAll()
}

@Dao
interface SyncDao {
    @Query("select * from sync_state where id = 1") suspend fun get(): SyncStateEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun save(state: SyncStateEntity)

    /** The single row, when there is none yet. */
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun start(state: SyncStateEntity = SyncStateEntity())

    /** Only the measurements of the clock: they come with every answer, also in the middle of a download, whose progress is of the row too. */
    @Query("update sync_state set offsetSamples = :samples where id = 1") suspend fun setOffsets(samples: String)

    @Query("select * from sync_state where id = 1") fun observe(): Flow<SyncStateEntity?>

    /** DEC-322: the first download is here, whole. */
    @Query("update sync_state set complete = 1 where id = 1") suspend fun arrived()
}

@Dao
interface CurrencyDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertCurrencies(currencies: List<CurrencyEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertRates(rates: List<ExchangeRateEntity>)
    @Query("delete from currency where code not in (:codes)") suspend fun keepOnly(codes: List<String>)
    @Query("select * from currency where owned order by code") suspend fun owned(): List<CurrencyEntity>
    @Query("select * from currency where owned order by code") fun observeOwned(): Flow<List<CurrencyEntity>>
    /** Every currency the app offers: the local one, then the user's, then the rest, each group by code. */
    @Query("select * from currency order by isLocal desc, owned desc, code") fun observeAll(): Flow<List<CurrencyEntity>>
    @Query("select * from currency where isLocal limit 1") suspend fun local(): CurrencyEntity?
    @Query("select * from currency where code = :code") suspend fun currency(code: String): CurrencyEntity?
    @Query("update currency set owned = :owned where code = :code") suspend fun setOwned(code: String, owned: Boolean)
    @Query("update currency set isLocal = (code = :code)") suspend fun setLocal(code: String)
    @Query("select name from account where currency = :code order by name limit 1") suspend fun accountUsing(code: String): String?
    @Query("select name from planned_payment where currency = :code order by name limit 1") suspend fun plannedPaymentUsing(code: String): String?
    @Query("select max(rateDate) from exchange_rate") suspend fun latestRateDate(): String?
    /** DEC-200: the last time any stored rate was fetched; it changes with each download of rates. */
    @Query("select max(fetchedAt) from exchange_rate") fun observeLastFetch(): kotlinx.coroutines.flow.Flow<Long?>

    /** The rate of [currency] in force on [date]: that day's, or the latest earlier one (FR-CUR-004). */
    @Query("select * from exchange_rate where currency = :currency and rateDate <= :date order by rateDate desc limit 1")
    suspend fun rateOn(currency: String, date: String): ExchangeRateEntity?

    /** Emits whenever a rate is stored. */
    @Query("select count(*) from exchange_rate") fun observeRates(): Flow<Int>

    /** The earliest stored rate of [currency], for a date before all of them (BR-CUR-005). */
    @Query("select * from exchange_rate where currency = :currency order by rateDate limit 1") suspend fun firstRate(currency: String): ExchangeRateEntity?

    /** The user's currencies without any stored rate; the base needs none. */
    @Query("select count(*) from currency c where c.owned and c.hasRates and c.code <> :base and not exists (select 1 from exchange_rate r where r.currency = c.code)")
    suspend fun ownedWithoutRates(base: String): Int
}

@Dao
interface NotificationDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(notification: NotificationEntity)
    @Query("select * from notification where id = :id") suspend fun notification(id: String): NotificationEntity?
    @Query("delete from notification where id = :id") suspend fun delete(id: String)

    /** DEC-212: the entries created until [until] (UTC milliseconds) leave the inbox. */
    @Query("delete from notification where createdAt <= :until") suspend fun clear(until: Long): Int
    @Query("select * from notification order by createdAt desc, id desc") fun observeInbox(): Flow<List<NotificationEntity>>
    @Query("select * from notification order by createdAt desc, id desc") suspend fun inbox(): List<NotificationEntity>
    @Query("select count(*) from notification where not read") fun observeUnreadCount(): Flow<Int>
    @Query("update notification set read = 1 where id = :id") suspend fun markRead(id: String): Int
    @Query("update notification set read = 1 where not read") suspend fun markAllRead(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun savePreferences(preferences: List<NotificationPreferenceEntity>)
    @Query("select * from notification_preference order by position") fun observePreferences(): Flow<List<NotificationPreferenceEntity>>
    @Query("select * from notification_preference order by position") suspend fun preferences(): List<NotificationPreferenceEntity>
    @Query("select * from notification_preference where type = :type") suspend fun preference(type: String): NotificationPreferenceEntity?
    @Query("update notification_preference set enabled = :enabled where type = :type") suspend fun setEnabled(type: String, enabled: Boolean)
    @Query("update notification_preference set reminderTime = :time where type = :type") suspend fun setReminderTime(type: String, time: String)
    @Query("update notification_preference set reminderDays = :days where type = :type") suspend fun setReminderDays(type: String, days: String)
}

@Dao
interface DebtDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(debt: DebtEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertRecord(record: DebtRecordEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertDueDateChange(change: DebtDueDateChangeEntity)
    @Query("select * from debt where id = :id") suspend fun debt(id: String): DebtEntity?
    @Query("select * from debt where originTransactionId = :transactionId") suspend fun debtCreatedBy(transactionId: String): DebtEntity?
    @Query("select * from debt") fun observeAll(): Flow<List<DebtEntity>>
    @Query("select * from debt where status = 'active'") suspend fun active(): List<DebtEntity>
    @RawQuery(observedEntities = [DebtEntity::class, CounterpartyEntity::class]) fun observeQuery(query: SupportSQLiteQuery): Flow<List<DebtEntity>>
    @Query("select * from debt_record where transactionId = :transactionId") suspend fun recordOf(transactionId: String): DebtRecordEntity?
    @Query("select * from debt_record where debtId = :debtId order by createdAt") suspend fun records(debtId: String): List<DebtRecordEntity>
    @Query("select * from debt_due_date_change where debtId = :debtId order by previousDueDate") suspend fun dueDateChanges(debtId: String): List<DebtDueDateChangeEntity>
    @Query("select count(*) from debt where counterpartyId = :counterpartyId") suspend fun debtsWith(counterpartyId: String): Long
    /** BR-GRP-006: the parts others owe of one of the user's expenses. */
    @Query("select * from debt where sharedTransactionId = :transactionId order by createdAt, id") suspend fun partsOf(transactionId: String): List<DebtEntity>
    /** BR-CAT-004: the user's parts of others' expenses in a category. */
    @Query("select count(*) from debt where sharedCategoryId = :categoryId") suspend fun partsWithCategory(categoryId: String): Long
    @Query("delete from debt where id = :id") suspend fun delete(id: String)
    @Query("delete from debt_record where id = :id") suspend fun deleteRecord(id: String)
    @Query("delete from debt_record where debtId = :debtId") suspend fun deleteRecordsOf(debtId: String)
    /** The change made here before the server answered with its own row: a debt has one change to each date. */
    @Query("delete from debt_due_date_change where debtId = :debtId and newDueDate = :newDueDate and version = 0") suspend fun deleteUnsyncedDueDateChange(debtId: String, newDueDate: String)
    @Query("delete from debt_due_date_change where id = :id") suspend fun deleteDueDateChange(id: String)
    @Query("delete from debt_due_date_change where debtId = :debtId") suspend fun deleteDueDateChangesOf(debtId: String)

    /** Debts with a change of this device still waiting: their rows from the server would undo it. */
    @Query("select distinct originRef from `transaction` where origin = 'debt' and syncState <> 'SYNCED' and originRef is not null")
    suspend fun debtsWithWaitingMovements(): List<String>
}

@Dao
interface CounterpartyDao {
    /** Written through [upsert], which keeps the search keys. */
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertRow(counterparty: CounterpartyEntity)
    @Query("select * from counterparty where id = :id") suspend fun counterparty(id: String): CounterpartyEntity?
    @Query("delete from counterparty where id = :id") suspend fun delete(id: String)
    @Query("select * from counterparty") fun observeAll(): Flow<List<CounterpartyEntity>>
    @RawQuery(observedEntities = [CounterpartyEntity::class]) fun observeQuery(query: SupportSQLiteQuery): Flow<List<CounterpartyEntity>>
    @Query("select * from counterparty") suspend fun all(): List<CounterpartyEntity>
    @Query("update counterparty set linkedUsername = :username where id = :id") suspend fun setLinkedUsername(id: String, username: String?)

    /** BR-CPT-004 (DEC-093): deleted transactions do not count. */
    @Query("select count(*) from `transaction` where counterpartyId = :id and not deleted") suspend fun transactionsUsing(id: String): Long
    /** DEC-093: deleted transactions keep no counterparty once it is deleted, as the server does. */
    @Query("update `transaction` set counterpartyId = null where counterpartyId = :id") suspend fun forgetCounterparty(id: String)
    @Query("select name from planned_payment where counterpartyId = :id order by name") suspend fun plannedPaymentsUsing(id: String): List<String>
}

@Dao
interface ProfileDao {
    @Query("select * from profile where id = 0") suspend fun get(): ProfileEntity?

    /** The signed-in user's id; empty until the profile is downloaded. */
    @Query("select coalesce((select userId from profile where id = 0), '')") suspend fun myId(): String
    @Query("select * from profile where id = 0") fun observe(): Flow<ProfileEntity?>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(profile: ProfileEntity)
}

@Dao
interface PreferencesDao {
    @Query("select * from preferences where id = 0") suspend fun get(): PreferencesEntity?
    @Query("select * from preferences where id = 0") fun observe(): Flow<PreferencesEntity?>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(preferences: PreferencesEntity)
}


/** Friends, friend requests and blocks, as the change feed brings them (SOC). */
@Dao
interface SocialDao {
    @Query("select * from friend order by firstName collate nocase, lastName collate nocase, username") fun observeFriends(): Flow<List<FriendEntity>>
    @Query("select * from friend order by firstName collate nocase, lastName collate nocase, username") suspend fun friends(): List<FriendEntity>
    @Query("select exists (select 1 from friend where userId = :userId)") suspend fun isFriend(userId: String): Boolean
    @Query("select * from friend where userId = :userId") suspend fun friend(userId: String): FriendEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertFriend(friend: FriendEntity)
    @Query("delete from friend where friendshipId = :friendshipId") suspend fun deleteFriend(friendshipId: String)

    @Query("select * from friend_request where incoming = :incoming and state = 'pending' order by createdAt desc")
    fun observePending(incoming: Boolean): Flow<List<FriendRequestEntity>>
    @Query("select * from friend_request where id = :id") suspend fun request(id: String): FriendRequestEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertRequest(request: FriendRequestEntity)
    @Query("delete from friend_request where id = :id") suspend fun deleteRequest(id: String)

    @Query("select * from blocked_user order by firstName collate nocase, lastName collate nocase, username") fun observeBlocked(): Flow<List<BlockedUserEntity>>
    @Query("select * from blocked_user") suspend fun blocked(): List<BlockedUserEntity>
    /** Only the user's own blocks are on the device; a block by the other person is checked by the server. */
    @Query("select exists (select 1 from blocked_user where userId = :userId)") suspend fun isBlocked(userId: String): Boolean
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertBlocked(blocked: BlockedUserEntity)
    @Query("delete from blocked_user where blockId = :blockId") suspend fun deleteBlocked(blockId: String)
}

/** Members and invitations of shared things (ADR-0030); written only from the change feed. */
@Dao
interface SharingDao {
    /** The shared things, by kind, that [userId] is in with the user: the device holds only the user's own. */
    @Query("select kind, count(distinct thingId) as count from membership where userId = :userId group by kind")
    suspend fun sharedWith(userId: String): List<KindCount>

    @Query("select * from membership where kind = :kind and thingId = :thingId order by joinedAt, userId")
    fun observeMembers(kind: String, thingId: String): Flow<List<MembershipEntity>>

    @Query("select * from membership where kind = :kind and thingId = :thingId order by joinedAt, userId")
    suspend fun members(kind: String, thingId: String): List<MembershipEntity>

    /** Invitations waiting for the user's answer. */
    @Query("select * from invitation where incoming = 1 and state = 'pending' order by createdAt desc")
    fun observeReceived(): Flow<List<InvitationEntity>>

    /** Pending invitations of one thing, as its members see them. */
    @Query("select * from invitation where kind = :kind and thingId = :thingId and incoming = 0 and state = 'pending' order by createdAt")
    fun observePendingOf(kind: String, thingId: String): Flow<List<InvitationEntity>>

    @Query("select * from invitation where id = :id") suspend fun invitation(id: String): InvitationEntity?

    @Query("select count(*) from invitation where kind = :kind and thingId = :thingId and incoming = 0 and state = 'pending'")
    suspend fun pendingCount(kind: String, thingId: String): Int

    @Query("select exists (select 1 from invitation where kind = :kind and thingId = :thingId and inviteeId = :userId and state = 'pending')")
    suspend fun isInvited(kind: String, thingId: String, userId: String): Boolean

    /** BR-ACC-025: someone besides the owner is a member. */
    @Query("select exists (select 1 from membership where kind = 'account' and thingId = :accountId and role = 'member')")
    suspend fun isJoint(accountId: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertMember(member: MembershipEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertInvitation(invitation: InvitationEntity)
    /**
     * BR-ACC-025: who the user was with in what is no longer shared. When the last person leaves an account it is an ordinary one
     * again and the user is told only of their own membership, so the other one's goes here.
     */
    @Query(
        """delete from membership where exists (select 1 from profile) and not exists (
            select 1 from membership mine where mine.kind = membership.kind and mine.thingId = membership.thingId and mine.userId = (select userId from profile limit 1))""",
    )
    suspend fun deleteMembersOfUnshared()
    @Query("delete from membership where id = :id") suspend fun deleteMember(id: String)
    @Query("delete from invitation where id = :id") suspend fun deleteInvitation(id: String)

    /** The user no longer takes part in the thing: nothing of it stays on the device. */
    @Query("delete from membership where kind = :kind and thingId = :thingId") suspend fun deleteMembersOf(kind: String, thingId: String)
    @Query("delete from invitation where kind = :kind and thingId = :thingId and incoming = 0") suspend fun deleteSentInvitationsOf(kind: String, thingId: String)
}

/** How many shared things of a kind (FR-SOC-002). */
data class KindCount(val kind: String, val count: Int)
