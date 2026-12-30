package com.yourfinanceapp.app.transactions

import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.app.core.db.OutboxDao
import com.yourfinanceapp.app.core.db.OutboxEntity
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.transactions.domain.TransactionUseCases
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Transactions on the device, offline (FR-TRX-001 to FR-TRX-003, FR-TRX-025 to FR-TRX-029). */
class TransactionUseCasesTest : DatabaseTest() {
    private fun expenseInput(accountId: String, amount: Long, id: String? = null, method: PaymentMethod? = PaymentMethod.CASH, category: String = restaurant) =
        TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = accountId, categoryId = category, paymentMethod = method)
            .let { if (id == null) it else it.copy(id = id) }

    private fun incomeInput(accountId: String, amount: Long) =
        TransactionInput(type = TransactionType.INCOME, amountMinor = amount, accountId = accountId, categoryId = salary, paymentMethod = PaymentMethod.CASH)

    private fun transferInput(source: String, destination: String, amount: Long, id: String? = null) =
        TransactionInput(type = TransactionType.TRANSFER, amountMinor = amount, sourceAccountId = source, destinationAccountId = destination, paymentMethod = PaymentMethod.BANK_TRANSFER)
            .let { if (id == null) it else it.copy(id = id) }

    private fun record(input: TransactionInput): String = runBlocking {
        later()
        ok(transactions.record(input))
    }

    private fun latest(accountId: String): String? = runBlocking { db.ledger().latestEntry(accountId)?.transactionId }

    private fun payload(command: OutboxEntity) = Json.parseToJsonElement(command.payload).jsonObject

    @Test
    fun `AC-TRX-001-01 record an income`() = runBlocking {
        val checking = account("Checking", AccountType.CHECKING, 50_000_000)
        val id = record(incomeInput(checking, 200_000_000))
        assertEquals(250_000_000L, balance(checking))
        assertEquals(id, latest(checking))
        val command = outbox().last()
        assertEquals("RecordTransaction", command.type)
        assertEquals("income", payload(command).getValue("type").jsonPrimitive.content)
        assertEquals(200_000_000L, payload(command).getValue("amountMinor").jsonPrimitive.content.toLong())
    }

    @Test
    fun `AC-TRX-001-02 category required`() = runBlocking {
        val checking = account("Checking", AccountType.CHECKING)
        assertEquals("BR-TRX-002", rule(transactions.record(incomeInput(checking, 1_000).copy(categoryId = null))))
        assertEquals(1, outbox().size)
    }

    @Test
    fun `AC-TRX-002-01 record an expense`() = runBlocking {
        val wallet = account("Wallet", balance = 8_000_000)
        record(expenseInput(wallet, 2_500_000))
        assertEquals(5_500_000L, balance(wallet))
    }

    @Test
    fun `AC-TRX-002-03 one cent too much`() = runBlocking {
        val wallet = account("Wallet", balance = 5_500_000)
        assertEquals("BR-ACC-004", rule(transactions.record(expenseInput(wallet, 5_500_001))))
        assertEquals(5_500_000L, balance(wallet))
        assertNull(latest(wallet))
        assertEquals(listOf("CreateAccount"), outbox().map { it.type })
    }

    @Test
    fun `AC-TRX-002-04 checked per account, not overall`() = runBlocking {
        val wallet = account("Wallet", balance = 1_000_000)
        account("Savings", AccountType.SAVINGS, 500_000_000)
        assertEquals("BR-ACC-004", rule(transactions.record(expenseInput(wallet, 2_000_000))))
    }

    @Test
    fun `AC-TRX-002-05 credit card within its limit`() = runBlocking {
        val card = visa(balance = -190_000_000)
        record(expenseInput(card, 10_000_000, method = null))
        assertEquals(-200_000_000L, balance(card))
        assertEquals("BR-ACC-004", rule(transactions.record(expenseInput(card, 1, method = null))))
        // AC-TRX-008-03: the method was set by the system.
        assertEquals("credit_card", payload(outbox().last()).getValue("paymentMethod").jsonPrimitive.content)
    }

    @Test
    fun `AC-TRX-003-01 transfer between same-currency accounts`() = runBlocking {
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        val savings = account("Savings", AccountType.SAVINGS)
        val id = record(transferInput(checking, savings, 30_000_000))
        assertEquals(70_000_000L, balance(checking))
        assertEquals(30_000_000L, balance(savings))
        assertEquals(id, latest(checking))
        assertEquals(id, latest(savings))
        // AC-TRX-003-08: one time for both accounts.
        assertEquals(1, db.ledger().activeEntries(id).map { it.recordedAt }.distinct().size)
    }

    @Test
    fun `AC-TRX-003-02 same account rejected`() = runBlocking {
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        assertEquals("BR-TRX-004", rule(transactions.record(transferInput(checking, checking, 1_000))))
    }

    @Test
    fun `AC-TRX-003-04 between currencies`() = runBlocking {
        val dollars = account("Dollars", AccountType.SAVINGS, 50_000, currency = "USD")
        val checking = account("Checking", AccountType.CHECKING)
        val id = record(transferInput(dollars, checking, 10_000).copy(destinationAmountMinor = 40_000_000))
        assertEquals(40_000L, balance(dollars))
        assertEquals(40_000_000L, balance(checking))
        assertEquals(0, java.math.BigDecimal("4000").compareTo(java.math.BigDecimal(db.ledger().transaction(id)!!.effectiveRate)))
    }

    @Test
    fun `AC-TRX-006-01 three tags maximum`() = runBlocking {
        val wallet = account("Wallet", balance = 1_000_000)
        val tags = listOf("Trip", "Family", "Car", "Work").map { tag(it) }
        assertEquals("BR-TRX-006", rule(transactions.record(expenseInput(wallet, 1_000).copy(tagIds = tags))))
        val id = record(expenseInput(wallet, 1_000).copy(tagIds = tags.take(3) + tags.first()))
        assertEquals(3, db.ledger().tagIds(id).size)
        assertEquals(3, payload(outbox().last()).getValue("tagIds").jsonArray.size)
    }

    @Test
    fun `AC-TRX-025-01 lower the amount of the latest expense`() = runBlocking {
        val wallet = account("Wallet", balance = 8_000_000)
        val id = record(expenseInput(wallet, 3_000_000))
        val recordedAt = db.ledger().transaction(id)!!.recordedAt
        later(86_400)
        ok(transactions.edit(expenseInput(wallet, 2_000_000, id)))
        assertEquals(6_000_000L, balance(wallet))
        // AC-TRX-010-01: the edit keeps the time.
        assertEquals(recordedAt, db.ledger().transaction(id)!!.recordedAt)
        assertEquals("EditTransaction", outbox().last().type)
    }

    @Test
    fun `AC-TRX-025-02 not the latest`() = runBlocking {
        val wallet = account("Wallet")
        val a = record(incomeInput(wallet, 1_000_000))
        record(expenseInput(wallet, 1_000_000))
        assertEquals("BR-TRX-010", rule(transactions.edit(incomeInput(wallet, 800_000).copy(id = a))))
        assertEquals(0L, balance(wallet))
    }

    @Test
    fun `AC-TRX-025-03 edit that would go negative`() = runBlocking {
        val wallet = account("Wallet", balance = 2_000_000)
        val id = record(expenseInput(wallet, 1_000_000))
        assertEquals("BR-ACC-004", rule(transactions.edit(expenseInput(wallet, 2_500_000, id))))
        assertEquals(1_000_000L, balance(wallet))
    }

    @Test
    fun `AC-TRX-025-04 move an expense to another account`() = runBlocking {
        val wallet = account("Wallet", balance = 5_000_000)
        val checking = account("Checking", AccountType.CHECKING, 10_000_000)
        val id = record(expenseInput(wallet, 1_000_000))
        ok(transactions.edit(expenseInput(checking, 1_000_000, id)))
        assertEquals(5_000_000L, balance(wallet))
        assertEquals(9_000_000L, balance(checking))
        assertEquals(id, latest(checking))
        assertNull(latest(wallet))
    }

    @Test
    fun `AC-TRX-025-05 move to an account with newer transactions`() = runBlocking {
        val wallet = account("Wallet", balance = 5_000_000)
        val checking = account("Checking", AccountType.CHECKING, 10_000_000)
        val id = record(expenseInput(wallet, 1_000_000))
        record(incomeInput(checking, 500_000))
        assertEquals("BR-TRX-012", rule(transactions.edit(expenseInput(checking, 1_000_000, id))))
        assertEquals(4_000_000L, balance(wallet))
    }

    @Test
    fun `AC-TRX-025-06 transfer latest in one account only`() = runBlocking {
        val checking = account("Checking", AccountType.CHECKING, 10_000_000)
        val savings = account("Savings", AccountType.SAVINGS)
        val id = record(transferInput(checking, savings, 1_000_000))
        record(expenseInput(checking, 500_000))
        assertEquals("BR-TRX-010", rule(transactions.edit(transferInput(checking, savings, 2_000_000, id))))
        assertEquals("BR-TRX-010", rule(transactions.delete(id)))
        ok(transactions.reclassify(id, "to savings", null, listOf(tag("Trip"))))
        assertEquals("to savings", db.ledger().transaction(id)!!.note)
    }

    @Test
    fun `AC-TRX-026-01 reclassify an old expense`() = runBlocking {
        val wallet = account("Wallet", balance = 50_000_000)
        val id = record(expenseInput(wallet, 20_000_000))
        record(expenseInput(wallet, 1_000))
        ok(transactions.reclassify(id, " market ", groceries, emptyList()))
        val stored = db.ledger().transaction(id)!!
        assertEquals(groceries, stored.categoryId)
        assertEquals("market", stored.note)
        assertEquals(29_999_000L, balance(wallet))
        assertEquals("ReclassifyTransaction", outbox().last().type)
        assertEquals("BR-CAT-008", rule(transactions.reclassify(id, null, salary, emptyList())))
    }

    @Test
    fun `AC-TRX-027-01 delete the latest expense`() = runBlocking {
        val wallet = account("Wallet", balance = 10_000_000)
        val previous = record(expenseInput(wallet, 2_000_000))
        val id = record(expenseInput(wallet, 3_000_000))
        ok(transactions.delete(id))
        assertEquals(8_000_000L, balance(wallet))
        assertEquals(previous, latest(wallet))
        assertTrue(db.ledger().transaction(id)!!.deleted)
        assertEquals("BR-XCT-008", rule(transactions.delete(id)))
    }

    @Test
    fun `AC-TRX-027-02 not the latest`() = runBlocking {
        val wallet = account("Wallet", balance = 10_000_000)
        val first = record(expenseInput(wallet, 2_000_000))
        record(expenseInput(wallet, 3_000_000))
        assertEquals("BR-TRX-010", rule(transactions.delete(first)))
        assertEquals(5_000_000L, balance(wallet))
    }

    @Test
    fun `AC-TRX-027-04 transfer deletion checks both accounts`() = runBlocking {
        val checking = account("Checking", AccountType.CHECKING, 10_000_000)
        val savings = account("Savings", AccountType.SAVINGS)
        val id = record(transferInput(checking, savings, 10_000_000))
        ok(transactions.delete(id))
        assertEquals(10_000_000L, balance(checking))
        assertEquals(0L, balance(savings))
    }

    @Test
    fun `AC-TRX-028-02 range`() = runBlocking {
        val card = visa()
        assertEquals("BR-TRX-022", rule(transactions.record(expenseInput(card, 1_000_000, method = null).copy(installments = 61))))
        record(expenseInput(card, 1_000_000, method = null).copy(installments = 60))
        assertEquals(60, payload(outbox().last()).getValue("installments").jsonPrimitive.content.toInt())
        // BR-TRX-022: not on an account that is not a credit card.
        val wallet = account("Wallet", balance = 1_000_000)
        assertEquals("BR-TRX-022", rule(transactions.record(expenseInput(wallet, 1_000).copy(installments = 2))))
    }

    @Test
    fun `AC-TRX-029-01 cash advance in installments`() = runBlocking {
        val card = visa()
        val wallet = account("Wallet")
        record(transferInput(card, wallet, 50_000_000).copy(installments = 2))
        assertEquals(-50_000_000L, balance(card))
        assertEquals(50_000_000L, balance(wallet))
        assertEquals("transfer", payload(outbox().last()).getValue("type").jsonPrimitive.content)
    }

    @Test
    fun `BR-XCT-007 a device clock set back never records before the latest transaction`() = runBlocking {
        val wallet = account("Wallet", balance = 10_000_000)
        val first = record(expenseInput(wallet, 1_000))
        deviceNow = Instant.parse("2026-03-01T08:00:00Z")
        val second = ok(transactions.record(expenseInput(wallet, 2_000)))
        assertEquals(db.ledger().transaction(first)!!.recordedAt, db.ledger().transaction(second)!!.recordedAt)
        assertEquals(second, latest(wallet))
        assertEquals(db.ledger().transaction(second)!!.recordedAt, outbox().last().recordedAt)
    }

    @Test
    fun `BR-XCT-007 a transfer with the clock set back is recorded after the latest transaction of each account`() = runBlocking {
        val wallet = account("Wallet", balance = 10_000_000)
        val savings = account("Savings", AccountType.SAVINGS, 10_000_000)
        val inWallet = record(expenseInput(wallet, 1_000))
        later(3_600)
        val inSavings = record(incomeInput(savings, 5_000))
        val walletTime = db.ledger().transaction(inWallet)!!.recordedAt
        val savingsTime = db.ledger().transaction(inSavings)!!.recordedAt
        assertTrue(savingsTime > walletTime)
        // The clock goes back before both; the transfer takes the later of the two accounts, in either direction.
        deviceNow = Instant.parse("2026-03-01T08:00:00Z")
        val transfer = ok(transactions.record(transferInput(wallet, savings, 2_000)))
        assertEquals(savingsTime, db.ledger().transaction(transfer)!!.recordedAt)
        assertEquals(savingsTime, outbox().last().recordedAt)
        assertEquals(transfer, latest(wallet))
        assertEquals(transfer, latest(savings))
        val back = ok(transactions.record(transferInput(savings, wallet, 500)))
        assertEquals(savingsTime, db.ledger().transaction(back)!!.recordedAt)
        // Only the account the next transaction touches matters.
        val other = account("Other", balance = 10_000_000)
        deviceNow = Instant.parse("2026-03-01T08:00:00Z")
        val alone = ok(transactions.record(expenseInput(other, 100)))
        assertTrue(db.ledger().transaction(alone)!!.recordedAt < walletTime)
    }

    @Test
    fun `ADR-0002 a change interrupted before its command is written leaves nothing behind`() = runBlocking {
        val wallet = account("Wallet", balance = 10_000_000)
        // The write stops at the last step of the local transaction, as when the process dies.
        val dying = object : OutboxDao by db.outbox() {
            override suspend fun insert(command: OutboxEntity): Long = throw IllegalStateException("process died")
        }
        val interrupted = TransactionUseCases(db, Outbox(dying), clock)
        val input = expenseInput(wallet, 4_000_000)
        // Nothing is thrown to the caller: the change is answered as not saved.
        assertEquals("BR-XCT-008", (interrupted.record(input) as RuleResult.Rejected).violation.ruleId)
        assertEquals(10_000_000L, balance(wallet))
        assertNull(db.ledger().transaction(input.id))
        assertNull(latest(wallet))
        assertEquals(listOf("CreateAccount"), outbox().map { it.type })
    }

    private val now = java.time.LocalDate.parse("2026-03-10")
    private fun messageOf(result: RuleResult<*>) = (result as RuleResult.Rejected).violation.let { it.ruleId to it.detail }

    @Test
    fun `AC-TRX-010-04 the day it happened goes with the movement and the order of recording still decides the latest`() = runBlocking {
        val wallet = account("Wallet", balance = 100_000)
        val first = record(expenseInput(wallet, 10_000))
        val dated = record(expenseInput(wallet, 20_000).copy(occurredOn = now.minusDays(5)))
        val stored = db.ledger().transaction(dated)!!
        assertEquals("2026-03-05", stored.occurredOn)
        assertEquals(Instant.ofEpochMilli(stored.recordedAt).minusSeconds(5 * 86_400), Instant.ofEpochMilli(stored.happenedAt))
        assertEquals("2026-03-05", payload(outbox().last()).getValue("occurredOn").jsonPrimitive.content)
        assertEquals(dated, latest(wallet))
        assertEquals("BR-TRX-010", rule(transactions.delete(first)))
        // Changing the day keeps when it was recorded; today needs no day.
        ok(transactions.edit(expenseInput(wallet, 20_000, dated).copy(occurredOn = now.minusDays(30))))
        assertEquals("2026-02-08" to stored.recordedAt, db.ledger().transaction(dated)!!.let { it.occurredOn to it.recordedAt })
        ok(transactions.edit(expenseInput(wallet, 20_000, dated).copy(occurredOn = now)))
        assertEquals(null to stored.recordedAt, db.ledger().transaction(dated)!!.let { it.occurredOn to it.happenedAt })
        assertEquals(70_000L, balance(wallet))
    }

    @Test
    fun `BR-TRX-009 with a card the latest is the last one recorded in its account, whatever its day`() = runBlocking {
        val savings = account("Savings", AccountType.SAVINGS, 100_000)
        val card = visa()
        val cash = record(incomeInput(savings, 10_000).copy(paymentMethod = PaymentMethod.BANK_TRANSFER))
        val debit = record(expenseInput(savings, 20_000, method = PaymentMethod.DEBIT_CARD).copy(occurredOn = now.minusDays(20)))
        assertEquals(debit, latest(savings))
        assertEquals("BR-TRX-010", rule(transactions.delete(cash)))
        val today = record(expenseInput(card, 5_000, method = null))
        val before = record(expenseInput(card, 6_000, method = null).copy(occurredOn = now.minusDays(10)))
        assertEquals(before to debit, latest(card) to latest(savings))
        assertEquals("BR-TRX-010", rule(transactions.delete(today)))
        assertEquals("BR-TRX-010", rule(transactions.edit(expenseInput(card, 1, today, method = null))))
        assertEquals(false, transactions.actions(today).fullEdit)
        assertTrue(transactions.actions(before).fullEdit)
        ok(transactions.delete(before))
        assertEquals(today, latest(card))
    }

    @Test
    fun `AC-TRX-010-05 a day in the future or more than 30 days ago is refused`() = runBlocking {
        val wallet = account("Wallet", balance = 100_000)
        assertEquals("BR-TRX-030" to "the date is in the future", messageOf(transactions.record(expenseInput(wallet, 100).copy(occurredOn = now.plusDays(1)))))
        assertEquals("BR-TRX-030" to "the date is more than 30 days ago", messageOf(transactions.record(expenseInput(wallet, 100).copy(occurredOn = now.minusDays(31)))))
        assertEquals(100_000L, balance(wallet))
    }
}
