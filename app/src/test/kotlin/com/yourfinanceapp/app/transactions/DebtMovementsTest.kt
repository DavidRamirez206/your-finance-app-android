package com.yourfinanceapp.app.transactions

import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.transactions.domain.HistoryFilter
import com.yourfinanceapp.app.transactions.domain.TransactionHistory
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** BR-DBT-010 on the device: debt movements have no category or payment method. */
class DebtMovementsTest : DatabaseTest() {
    private val names = mapOf("food_drinks_groceries" to "Groceries", "food_drinks_restaurant" to "Restaurant, fast food")
    private val history = TransactionHistory { names[it] }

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
        val categories = listOf(groceries, restaurant).associateWith { db.ledger().category(it)!! }
        val all = listOf(food, loan)
        assertEquals(all, history.filter(all, categories, HistoryFilter()))
        assertEquals(listOf(food), history.filter(all, categories, HistoryFilter(query = "groceries")))
        assertEquals(listOf(food), history.filter(all, categories, HistoryFilter(categoryIds = setOf(groceries))))
        // The note of a debt movement is still searched.
        assertEquals(listOf(loan), history.filter(all, categories, HistoryFilter(query = "luis")))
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
