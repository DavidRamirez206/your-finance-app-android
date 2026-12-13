package com.yourfinanceapp.app.transactions

import com.yourfinanceapp.app.core.db.upsertTransaction
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.categories.domain.CategoryLabels
import com.yourfinanceapp.app.transactions.domain.HistoryFilters
import com.yourfinanceapp.app.transactions.domain.HistoryItem
import com.yourfinanceapp.app.transactions.domain.TransactionHistory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** BR-DBT-010 on the device: debt movements have no category or payment method. */
class DebtMovementsTest : DatabaseTest() {
    private val names = mapOf("food_drinks_groceries" to "Groceries", "food_drinks_restaurant" to "Restaurant, fast food")
    private val history by lazy { TransactionHistory(db) }

    private suspend fun listed(filters: HistoryFilters): List<String> =
        history.observe(filters).first().map { (it as HistoryItem.Recorded).transaction.id }

    private fun debtLoan(account: String, id: String = "trx-loan") = TransactionEntity(
        id = id, type = "expense", amountMinor = 10_000_000, currency = "COP", accountId = account, note = "Lent to Luis",
        paymentMethod = null, origin = "debt", recordedAt = deviceNow.toEpochMilli(), recordedZone = "America/Bogota",
    ).also { runBlocking { db.ledger().upsertTransaction(it) } }

    private fun groceriesExpense(account: String) = TransactionEntity(
        id = "trx-food", type = "expense", amountMinor = 5_000_000, currency = "COP", accountId = account, categoryId = groceries,
        paymentMethod = "cash", recordedAt = deviceNow.toEpochMilli() + 1, recordedZone = "America/Bogota",
    ).also { runBlocking { db.ledger().upsertTransaction(it) } }

    @Test
    fun `AC-TRX-013-04 movements without category`() = runBlocking {
        val wallet = account("Wallet", balance = 50_000_000)
        val loan = debtLoan(wallet)
        val food = groceriesExpense(wallet)
        CategoryLabels(db) { names[it] }.refresh()
        assertEquals(listOf(food.id, loan.id), listed(HistoryFilters(period = com.yourfinanceapp.rules.ledger.HistoryPeriod.All)))
        assertEquals(listOf(food.id), listed(HistoryFilters(period = com.yourfinanceapp.rules.ledger.HistoryPeriod.All, query = "groceries")))
        assertEquals(listOf(food.id), listed(HistoryFilters(period = com.yourfinanceapp.rules.ledger.HistoryPeriod.All, categoryIds = setOf(groceries))))
        // The note of a debt movement is still searched.
        assertEquals(listOf(loan.id), listed(HistoryFilters(period = com.yourfinanceapp.rules.ledger.HistoryPeriod.All, query = "luis")))
    }

    @Test
    fun `AC-TRX-026-04 no category on a debt movement`() = runBlocking {
        val wallet = account("Wallet", balance = 50_000_000)
        debtLoan(wallet)
        groceriesExpense(wallet) // the loan is no longer the latest
        assertEquals("BR-DBT-010", rule(transactions.reclassify("trx-loan", "Lent to Luis", groceries, emptyList())))
        assertNull(db.ledger().transaction("trx-loan")!!.categoryId)
    }

    @Test
    fun `AC-DBT-004-07 old record note and tags only`() = runBlocking {
        val wallet = account("Wallet", balance = 50_000_000)
        debtLoan(wallet)
        groceriesExpense(wallet)
        val trip = tag("Trip")
        ok(transactions.reclassify("trx-loan", "Lent to Luis for the trip", null, listOf(trip)))
        val saved = db.ledger().transaction("trx-loan")!!
        assertEquals("Lent to Luis for the trip", saved.note)
        assertNull(saved.categoryId)
        assertNull(saved.paymentMethod)
        assertEquals(listOf(trip), db.ledger().tagIds("trx-loan"))
        assertEquals("ReclassifyTransaction", outbox().last().type)
    }
}
