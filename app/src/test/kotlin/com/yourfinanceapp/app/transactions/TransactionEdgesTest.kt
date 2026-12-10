package com.yourfinanceapp.app.transactions

import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Transactions that refer to things the device no longer has, and those owned by other features (BR-XCT-008). */
class TransactionEdgesTest : DatabaseTest() {
    private fun expense(accountId: String, amount: Long = 10_000, id: String = java.util.UUID.randomUUID().toString(), tags: List<String> = emptyList()) =
        TransactionInput(id = id, type = TransactionType.EXPENSE, amountMinor = amount, accountId = accountId, categoryId = restaurant, paymentMethod = PaymentMethod.CASH, tagIds = tags)

    @Test
    fun `BR-XCT-008 a missing account, category or tag refuses the transaction and writes nothing`() = runBlocking {
        val wallet = account("Wallet", balance = 100_000)
        val before = outbox().size
        assertEquals("BR-XCT-008", rule(transactions.record(expense("acc-gone"))))
        assertEquals("BR-XCT-008", rule(transactions.record(expense(wallet).copy(categoryId = "cat-gone"))))
        assertEquals("BR-XCT-008", rule(transactions.record(expense(wallet, tags = listOf("tag-gone")))))
        val trip = tag("Trip")
        assertEquals("BR-XCT-008", rule(transactions.record(expense(wallet, tags = listOf(trip, trip, "tag-gone")))))
        assertEquals("BR-XCT-008", rule(transactions.checkRecord(expense("acc-gone"))))
        assertEquals(100_000L, balance(wallet))
        assertEquals(before, outbox().size)
        // The same tag twice counts once.
        ok(transactions.record(expense(wallet, tags = listOf(trip, trip))))
        assertEquals(90_000L, balance(wallet))
    }

    @Test
    fun `FR-WAR-005 a product is named only with a warranty`() = runBlocking {
        val wallet = account("Wallet", balance = 100_000)
        assertEquals("FR-WAR-005", rule(transactions.record(expense(wallet).copy(warrantyProduct = "Laptop"))))
        ok(transactions.record(expense(wallet).copy(warrantyProduct = "Laptop", warrantyMonths = 12)))
        ok(transactions.record(expense(wallet).copy(warrantyProduct = "  ")))
        Unit
    }

    @Test
    fun `BR-TRX-004 a transfer between accounts of different currencies needs the amount that arrives`() = runBlocking {
        val cop = account("Pesos", balance = 100_000)
        val usd = account("Dollars", balance = 0, currency = "USD")
        val transfer = TransactionInput(type = TransactionType.TRANSFER, amountMinor = 40_000, sourceAccountId = cop, destinationAccountId = usd, paymentMethod = PaymentMethod.BANK_TRANSFER)
        assertTrue(rule(transactions.record(transfer)).startsWith("BR-TRX"))
        ok(transactions.record(transfer.copy(destinationAmountMinor = 1_000)))
        assertEquals(60_000L to 1_000L, balance(cop) to balance(usd))
        assertTrue(rule(transactions.record(transfer.copy(id = "t-same", destinationAccountId = cop))).startsWith("BR-TRX"))
    }

    @Test
    fun `BR-XCT-008 a deleted or unknown transaction cannot be edited, reclassified or deleted`() = runBlocking {
        val wallet = account("Wallet", balance = 100_000)
        val id = ok(transactions.record(expense(wallet)))
        later()
        ok(transactions.delete(id))
        assertEquals("BR-XCT-008", rule(transactions.edit(expense(wallet, id = id))))
        assertEquals("BR-XCT-008", rule(transactions.reclassify(id, "x", null, emptyList())))
        assertEquals("BR-XCT-008", rule(transactions.delete(id)))
        assertEquals("BR-XCT-008", rule(transactions.delete("trx-gone")))
        assertEquals("BR-XCT-008", rule(transactions.checkDelete("trx-gone")))
        val actions = transactions.actions("trx-gone")
        assertFalse(actions.fullEdit || actions.delete || actions.reclassify)
    }

    @Test
    fun `BR-TRX-015 a transaction of a debt changes only through the debt, but can be reclassified`() = runBlocking {
        val wallet = account("Wallet", balance = 100_000)
        val id = ok(transactions.record(expense(wallet)))
        val stored = db.ledger().transaction(id)!!
        db.ledger().updateTransactionRow(stored.copy(origin = "debt"))
        assertEquals("BR-XCT-008", rule(transactions.edit(expense(wallet, id = id, amount = 5_000))))
        assertEquals("BR-XCT-008", rule(transactions.checkEdit(expense(wallet, id = id, amount = 5_000))))
        val actions = transactions.actions(id)
        assertFalse(actions.fullEdit)
        // DEC-175: a debt's movement is deleted through its debt, like any latest movement.
        assertTrue(actions.delete)
        assertTrue(actions.reclassify)
        ok(transactions.reclassify(id, "Lent to Ana", null, emptyList()))
        db.ledger().updateTransactionRow(db.ledger().transaction(id)!!.copy(origin = "installment"))
        val installment = transactions.actions(id)
        assertFalse(installment.fullEdit)
        assertTrue(installment.delete)
    }

    @Test
    fun `BR-XCT-008 reclassifying with a category or tag the device no longer has is refused`() = runBlocking {
        val wallet = account("Wallet", balance = 100_000)
        val id = ok(transactions.record(expense(wallet)))
        assertEquals("BR-XCT-008", rule(transactions.reclassify(id, null, "cat-gone", emptyList())))
        assertEquals("BR-XCT-008", rule(transactions.reclassify(id, null, groceries, listOf("tag-gone"))))
        assertEquals("BR-XCT-008", rule(transactions.checkReclassify(id, null, groceries, listOf("tag-gone"))))
        // BR-TRX-002: an expense keeps a category.
        assertEquals("BR-TRX-002", rule(transactions.reclassify(id, null, null, emptyList())))
        ok(transactions.reclassify(id, null, groceries, emptyList()))
        assertEquals(groceries, db.ledger().transaction(id)!!.categoryId)
    }

    @Test
    fun `BR-TRX-012 an edit moves to another account only if it would be the latest there too`() = runBlocking {
        val wallet = account("Wallet", balance = 100_000)
        val bank = account("Bank", balance = 100_000)
        later()
        val id = ok(transactions.record(expense(wallet)))
        later()
        ok(transactions.record(expense(bank)))
        assertEquals("BR-TRX-012", rule(transactions.edit(expense(bank, id = id))))
        assertEquals(90_000L to 90_000L, balance(wallet) to balance(bank))
    }

    @Test
    fun `FR-PLN-005 confirming an occurrence the device does not have is refused`() = runBlocking {
        val wallet = account("Wallet", balance = 100_000)
        assertEquals("BR-XCT-008", rule(transactions.confirmPlanned("oc-gone")))
        assertEquals("BR-XCT-008", rule(transactions.confirmInstallment("oc-gone", wallet)))
    }
}
