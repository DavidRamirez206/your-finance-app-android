package com.yourfinanceapp.app.core.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction

/**
 * What a full download does besides storing the rows of the server: with nothing left to upload, no row waits for an
 * answer, and one the server never numbered exists only here.
 */
@Dao
interface ReloadDao {
    /** Before it: a change that was given up no longer keeps the balance of its account, its debt or its pocket. */
    @Transaction
    suspend fun nothingWaits() {
        accountsSynced()
        transactionsSynced()
    }

    /** After it. */
    @Transaction
    suspend fun deleteOnlyHere() {
        deleteTransactions(); deleteAccounts(); deleteCards(); deletePocketMoves(); deletePockets(); deleteLimits()
        deletePayments(); deleteOccurrences(); deletePaymentTags()
        deleteTags(); deleteCategories(); deleteCounterparties()
        deleteDebts(); deleteDebtRecords(); deleteDueDateChanges()
        deleteBudgets(); deleteScopes(); deleteGoals(); deleteGoalAccounts(); deleteGoalPockets()
        deleteLists(); deleteItems()
        deleteTransactionTags(); deleteOperatingCosts()
    }

    @Query("update account set syncState = 'SYNCED' where syncState <> 'SYNCED'") suspend fun accountsSynced()
    @Query("update `transaction` set syncState = 'SYNCED' where syncState <> 'SYNCED'") suspend fun transactionsSynced()

    @Query("delete from `transaction` where version = 0") suspend fun deleteTransactions()
    @Query("delete from account where version = 0") suspend fun deleteAccounts()
    @Query("delete from card where version = 0") suspend fun deleteCards()
    @Query("delete from pocket_move where version = 0") suspend fun deletePocketMoves()
    @Query("delete from pocket where version = 0") suspend fun deletePockets()
    @Query("delete from credit_limit_change where version = 0") suspend fun deleteLimits()
    @Query("delete from planned_payment where version = 0") suspend fun deletePayments()
    @Query("delete from occurrence where version = 0 or plannedPaymentId not in (select id from planned_payment)") suspend fun deleteOccurrences()
    @Query("delete from planned_payment_tag where plannedPaymentId not in (select id from planned_payment)") suspend fun deletePaymentTags()
    @Query("delete from tag where version = 0") suspend fun deleteTags()
    @Query("delete from category where version = 0") suspend fun deleteCategories()
    @Query("delete from counterparty where version = 0") suspend fun deleteCounterparties()
    @Query("delete from debt where version = 0") suspend fun deleteDebts()
    @Query("delete from debt_record where version = 0") suspend fun deleteDebtRecords()
    @Query("delete from debt_due_date_change where version = 0") suspend fun deleteDueDateChanges()
    @Query("delete from budget where version = 0") suspend fun deleteBudgets()
    @Query("delete from budget_scope where budgetId not in (select id from budget)") suspend fun deleteScopes()
    @Query("delete from goal where version = 0") suspend fun deleteGoals()
    @Query("delete from goal_account where goalId not in (select id from goal)") suspend fun deleteGoalAccounts()
    @Query("delete from goal_pocket where goalId not in (select id from goal)") suspend fun deleteGoalPockets()
    @Query("delete from shopping_list where version = 0") suspend fun deleteLists()
    @Query("delete from shopping_item where version = 0") suspend fun deleteItems()
    @Query("delete from transaction_tag where transactionId not in (select id from `transaction`)") suspend fun deleteTransactionTags()
    @Query("delete from transaction_operating_cost where transactionId not in (select id from `transaction`)") suspend fun deleteOperatingCosts()
}
