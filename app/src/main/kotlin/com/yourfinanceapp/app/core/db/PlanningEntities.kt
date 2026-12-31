package com.yourfinanceapp.app.core.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** A goal (FR-GOL-001); [manualSavedMinor] counts only while no account is linked (BR-GOL-003). */
@Entity(tableName = "goal")
data class GoalEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String?,
    val targetMinor: Long,
    val currency: String,
    val manualSavedMinor: Long,
    /** ISO date. */
    val desiredDate: String,
    val color: String,
    val icon: String,
    val version: Long = 0,
    /** The owner of a shared goal the user only sees (BR-GOL-006); null for the user's own goals. */
    val ownerId: String? = null,
)

/** A savings account linked to a goal; each account in at most one goal (BR-GOL-002). */
@Entity(tableName = "goal_account", primaryKeys = ["goalId", "accountId"], indices = [Index("accountId")])
data class GoalAccountEntity(val goalId: String, val accountId: String)

/** A budget (FR-BUD-001); the dates only for a one-time budget (BR-BUD-002). */
@Entity(tableName = "budget")
data class BudgetEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String?,
    val period: String,
    val startDate: String?,
    val endDate: String?,
    val amountMinor: Long,
    val currency: String,
    val tendencyAlert: Boolean,
    val exceededAlert: Boolean,
    val version: Long = 0,
    /** When it was created: a period that ended before is no achievement of it (DEC-211); null when it is not known. */
    val createdAt: Long? = null,
)

/** One entry of a budget's scope (BR-BUD-003): [kind] is category, account or tag. */
@Entity(tableName = "budget_scope", primaryKeys = ["budgetId", "kind", "refId"])
data class BudgetScopeEntity(val budgetId: String, val kind: String, val refId: String)

/** Goals and budgets (GOL, BUD). */
@Dao
interface PlanningDao {
    @Query("select * from goal order by desiredDate, id") fun observeGoals(): Flow<List<GoalEntity>>
    @Query("select * from goal order by desiredDate, id") suspend fun goals(): List<GoalEntity>
    @Query("select * from goal where id = :id") suspend fun goal(id: String): GoalEntity?
    @Query("select accountId from goal_account where goalId = :goalId order by accountId") suspend fun goalAccounts(goalId: String): List<String>
    @Query("select goalId from goal_account where accountId = :accountId") suspend fun goalOf(accountId: String): String?

    /** BR-GOL-005: the joint account a shared goal lives on; null for a goal that is not shared. */
    @Query(
        "select g.accountId from goal_account g where g.goalId = :goalId and (" +
            "exists (select 1 from membership m where m.kind = 'account' and m.thingId = g.accountId and m.role = 'member') " +
            "or exists (select 1 from account a where a.id = g.accountId and a.ownerId is not null)) limit 1",
    )
    suspend fun jointAccountOf(goalId: String): String?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertGoal(goal: GoalEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun linkAccounts(links: List<GoalAccountEntity>)
    @Query("delete from goal_account where goalId = :goalId") suspend fun unlinkAccounts(goalId: String)
    @Query("delete from goal_account where accountId = :accountId") suspend fun unlinkAccount(accountId: String)
    @Query("delete from goal where id = :id") suspend fun deleteGoal(id: String)

    @Query("select * from budget order by name collate nocase, id") fun observeBudgets(): Flow<List<BudgetEntity>>
    @Query("select * from budget order by name collate nocase, id") suspend fun budgets(): List<BudgetEntity>
    @Query("select * from budget where id = :id") suspend fun budget(id: String): BudgetEntity?
    @Query("select refId from budget_scope where budgetId = :budgetId and kind = :kind order by refId") suspend fun scope(budgetId: String, kind: String): List<String>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertBudget(budget: BudgetEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun addScope(entries: List<BudgetScopeEntity>)
    @Query("delete from budget_scope where budgetId = :budgetId") suspend fun clearScope(budgetId: String)
    @Query("delete from budget where id = :id") suspend fun deleteBudget(id: String)

    /** BR-ACC-023: the user's own transactions, never what others recorded in a joint account. */
    @Query(
        "select id, type, origin, happenedAt, amountMinor, refundedMinor, grossAmountMinor, currency, localRate, accountId, categoryId, counterpartyId, installments " +
            "from `transaction` where recordedBy is null and not deleted",
    )
    suspend fun ownTransactions(): List<CountedTransaction>

    /** FR-STA-025: every transaction that moved an account since [from], also what others recorded in a joint one. */
    @Query("select * from `transaction` where id in (select transactionId from account_entry where not deleted and recordedAt >= :from)")
    suspend fun transactionsSince(from: Long): List<TransactionEntity>
    @Query("select * from transaction_tag") suspend fun transactionTags(): List<TransactionTagEntity>
    @Query("select * from account") suspend fun accounts(): List<AccountEntity>
    @Query("select * from occurrence") suspend fun occurrences(): List<OccurrenceEntity>
    @Query("select * from planned_payment") suspend fun plannedPayments(): List<PlannedPaymentEntity>
    @Query("select * from debt") suspend fun debts(): List<DebtEntity>
}
