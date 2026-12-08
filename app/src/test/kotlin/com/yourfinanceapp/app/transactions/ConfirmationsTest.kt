package com.yourfinanceapp.app.transactions

import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.warranty.Warranties
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Changes checked before the user confirms (BR-XCT-010): the check applies every rule and writes nothing,
 * so cancelling or declining leaves the data as it was. Also the system time and the gross amount.
 */
class ConfirmationsTest : DatabaseTest() {
    private fun income(account: String, amount: Long, gross: Long? = null) =
        TransactionInput(type = TransactionType.INCOME, amountMinor = amount, accountId = account, categoryId = salary, paymentMethod = PaymentMethod.BANK_TRANSFER, grossAmountMinor = gross)

    private fun expense(account: String, amount: Long = 1_000_000, note: String? = null, tags: List<String> = emptyList(), warranty: Int? = null) =
        TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = account, categoryId = groceries, paymentMethod = PaymentMethod.CASH, note = note, tagIds = tags, warrantyMonths = warranty)

    private fun nothingWritten(input: TransactionInput) = runBlocking {
        assertNull(db.ledger().transaction(input.id))
        assertTrue(outbox().none { it.entityId == input.id })
    }

    @Test
    fun `AC-TRX-001-06 cancel`() = runBlocking {
        val checking = account("Checking", type = AccountType.CHECKING)
        val input = income(checking, 5_000_000)
        assertIs<RuleResult.Ok<*>>(transactions.checkRecord(input))
        nothingWritten(input)
        assertEquals(0L, balance(checking))
    }

    @Test
    fun `AC-TRX-002-10 cancel`() = runBlocking {
        val wallet = account("Wallet", balance = 5_000_000)
        val input = expense(wallet)
        assertIs<RuleResult.Ok<*>>(transactions.checkRecord(input))
        nothingWritten(input)
        // A change that would be refused is refused before asking.
        assertEquals("BR-ACC-004", rule(transactions.checkRecord(expense(wallet, amount = 6_000_000))))
    }

    @Test
    fun `AC-TRX-003-09 cancel`() = runBlocking {
        val checking = account("Checking", type = AccountType.CHECKING, balance = 50_000_000)
        val savings = account("Savings", type = AccountType.SAVINGS)
        val input = TransactionInput(type = TransactionType.TRANSFER, amountMinor = 20_000_000, sourceAccountId = checking, destinationAccountId = savings, paymentMethod = PaymentMethod.BANK_TRANSFER)
        assertIs<RuleResult.Ok<*>>(transactions.checkRecord(input))
        nothingWritten(input)
        assertEquals(listOf(50_000_000L, 0L), listOf(balance(checking), balance(savings)))
    }

    @Test
    fun `AC-TRX-002-09 timestamp assigned`() = runBlocking {
        val wallet = account("Wallet", balance = 5_000_000)
        later()
        val id = ok(transactions.record(expense(wallet)))
        val saved = db.ledger().transaction(id)!!
        // The input has no date: the time is the moment it was recorded, in the device's zone.
        assertEquals(deviceNow, Instant.ofEpochMilli(saved.recordedAt))
        assertEquals("America/Bogota", saved.recordedZone)
    }

    @Test
    fun `AC-TRX-006-03 removing asks to confirm`() = runBlocking {
        val wallet = account("Wallet", balance = 5_000_000)
        val trip = tag("Trip")
        later()
        val id = ok(transactions.record(expense(wallet, tags = listOf(trip))))
        assertIs<RuleResult.Ok<*>>(transactions.checkReclassify(id, null, groceries, emptyList()))
        assertEquals(listOf(trip), db.ledger().tagIds(id))
    }

    @Test
    fun `AC-TRX-025-07 confirmation`() = runBlocking {
        val wallet = account("Wallet", balance = 5_000_000)
        later()
        val input = expense(wallet)
        ok(transactions.record(input))
        val queued = outbox().size
        assertIs<RuleResult.Ok<*>>(transactions.checkEdit(input.copy(amountMinor = 2_000_000)))
        assertEquals(1_000_000L, db.ledger().transaction(input.id)!!.amountMinor)
        assertEquals(4_000_000L, balance(wallet))
        assertEquals(queued, outbox().size)
    }

    @Test
    fun `AC-TRX-026-03 confirmation`() = runBlocking {
        val wallet = account("Wallet", balance = 5_000_000)
        later()
        val id = ok(transactions.record(expense(wallet, note = "Lunch")))
        assertIs<RuleResult.Ok<*>>(transactions.checkReclassify(id, "Dinner", groceries, emptyList()))
        assertEquals("Lunch", db.ledger().transaction(id)!!.note)
    }

    @Test
    fun `AC-TRX-027-05 confirmation`() = runBlocking {
        val wallet = account("Wallet", balance = 5_000_000)
        later()
        val id = ok(transactions.record(expense(wallet)))
        assertIs<RuleResult.Ok<*>>(transactions.checkDelete(id))
        assertEquals(false, db.ledger().transaction(id)!!.deleted)
        assertEquals(4_000_000L, balance(wallet))
    }

    @Test
    fun `AC-TRX-009-01 warranty on an expense`() = runBlocking {
        val wallet = account("Wallet", balance = 5_000_000)
        later()
        val id = ok(transactions.record(expense(wallet, warranty = 12)))
        val saved = db.ledger().transaction(id)!!
        val day = Instant.ofEpochMilli(saved.recordedAt).atZone(ZoneId.of(saved.recordedZone)).toLocalDate()
        assertEquals("2027-03-10", Warranties.expiryDate(day, saved.warrantyMonths!!).toString())
    }

    @Test
    fun `AC-TRX-012-01 gross recorded, net credited`() = runBlocking {
        val checking = account("Checking", type = AccountType.CHECKING)
        later()
        val id = ok(transactions.record(income(checking, 360_000_000, gross = 400_000_000)))
        assertEquals(360_000_000L, balance(checking))
        assertEquals(400_000_000L, db.ledger().transaction(id)!!.grossAmountMinor)
    }

    @Test
    fun `AC-TRX-012-02 gross below net`() = runBlocking {
        val checking = account("Checking", type = AccountType.CHECKING)
        assertEquals("BR-TRX-023", rule(transactions.record(income(checking, 360_000_000, gross = 350_000_000))))
        assertEquals(0L, balance(checking))
    }
}
