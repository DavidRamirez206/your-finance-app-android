package com.yourfinanceapp.app.debts

import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.upsert
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.debts.domain.DebtRecordInput
import com.yourfinanceapp.app.debts.domain.DebtUseCases
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.debt.DebtAction
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.debt.DebtStatus
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Debts with what the device no longer has, a credit card, a currency not added, and closed debts (BR-DBT-003 to BR-DBT-009). */
class DebtEdgesTest : DatabaseTest() {
    private val debts by lazy { DebtUseCases(db, Outbox(db.outbox()), clock) }
    private val due = LocalDate.parse("2026-04-30")

    private fun person(first: String): String = "cp-$first".also { id ->
        runBlocking { db.counterparties().upsert(CounterpartyEntity(id, first, "Pérez")) }
    }

    private fun input(account: String, counterparty: String?, kind: DebtKind = DebtKind.LENT, amount: Long = 10_000) =
        DebtInput(kind = kind, counterpartyId = counterparty, accountId = account, amountMinor = amount, dueDate = due)

    @Test
    fun `BR-XCT-008 a missing account, person or tag refuses the debt and writes nothing`() = runBlocking {
        val wallet = account("Wallet", balance = 100_000)
        val ana = person("Ana")
        assertEquals("BR-XCT-008", rule(debts.create(input("acc-gone", ana))))
        assertTrue(rule(debts.create(input(wallet, "cp-gone"))).startsWith("BR-DBT"))
        assertEquals("BR-XCT-008", rule(debts.create(input(wallet, ana).copy(tagIds = listOf("tag-gone")))))
        assertEquals("BR-XCT-008", rule(debts.checkCreate(input("acc-gone", ana))))
        assertEquals(100_000L, balance(wallet))
        assertTrue(outbox().none { it.type.contains("Debt") })
        val trip = tag("Trip")
        later()
        val id = ok(debts.create(input(wallet, ana).copy(tagIds = listOf(trip, trip), note = "Lunch")))
        val debt = db.debts().debt(id)!!
        assertEquals(listOf(trip), db.ledger().tagIds(debt.originTransactionId!!))
    }

    @Test
    fun `BR-DBT-009 a credit card neither lends nor receives what is borrowed`() = runBlocking {
        val card = visa(balance = 0)
        val ana = person("Ana")
        assertEquals("BR-DBT-009", rule(debts.create(input(card, ana))))
        later()
        // BR-TRX-003: what is borrowed comes in as money, which a card does not take (DEC-284).
        assertEquals("BR-DBT-009", rule(debts.create(input(card, ana, kind = DebtKind.BORROWED))))
        assertEquals(0L, balance(card))
        assertTrue(outbox().none { it.type.contains("Debt") })
    }

    @Test
    fun `BR-DBT-003 a debt in a currency not added, or without the amount that moves in the account`() = runBlocking {
        val wallet = account("Wallet", balance = 100_000)
        val ana = person("Ana")
        assertEquals("BR-DBT-003", rule(debts.create(input(wallet, ana).copy(currency = "EUR", accountAmountMinor = 40_000))))
        db.currencies().upsertCurrencies(listOf(com.yourfinanceapp.app.core.db.CurrencyEntity("EUR", "€", "Euro", "Euro", hasRates = true, owned = false, isLocal = false)))
        assertEquals("BR-DBT-003", rule(debts.create(input(wallet, ana).copy(currency = "EUR", accountAmountMinor = 40_000))))
        db.currencies().upsertCurrencies(listOf(com.yourfinanceapp.app.core.db.CurrencyEntity("EUR", "€", "Euro", "Euro", hasRates = true, owned = true, isLocal = false)))
        assertEquals("BR-DBT-003", rule(debts.create(input(wallet, ana).copy(currency = "eur"))))
        assertTrue(rule(debts.create(input(wallet, ana).copy(currency = "EUR", accountAmountMinor = 0))).isNotEmpty())
        later()
        val id = ok(debts.create(input(wallet, ana).copy(currency = " eur ", accountAmountMinor = 40_000)))
        assertEquals("EUR", db.debts().debt(id)!!.currency)
        assertEquals(60_000L, balance(wallet))
    }

    @Test
    fun `BR-DBT-004 BR-DBT-005 a closed debt takes no record and no new due date`() = runBlocking {
        val wallet = account("Wallet", balance = 100_000)
        later()
        val id = ok(debts.create(input(wallet, person("Ana"))))
        later()
        ok(debts.addRecord(DebtRecordInput(debtId = id, action = DebtAction.REPAY, accountId = wallet, amountMinor = 10_000)))
        assertEquals(DebtStatus.CLOSED.code, db.debts().debt(id)!!.status)
        later()
        assertEquals("BR-DBT-004", rule(debts.addRecord(DebtRecordInput(debtId = id, action = DebtAction.REPAY, accountId = wallet, amountMinor = 1))))
        assertEquals("BR-DBT-005", rule(debts.extend(id, due.plusDays(10))))
        assertEquals("BR-DBT-005", rule(debts.checkExtend(id, due.plusDays(10))))
        assertEquals("BR-XCT-008", rule(debts.extend("debt-gone", due.plusDays(10))))
        assertEquals("BR-XCT-008", rule(debts.addRecord(DebtRecordInput(debtId = "debt-gone", action = DebtAction.REPAY, accountId = wallet, amountMinor = 1))))
        later()
        val open = ok(debts.create(input(wallet, person("Luis"))))
        assertEquals("BR-XCT-008", rule(debts.checkRecord(DebtRecordInput(debtId = open, action = DebtAction.REPAY, accountId = "acc-gone", amountMinor = 1))))
    }

    @Test
    fun `BR-DBT-001 only a movement of a debt is deleted here`() = runBlocking {
        val wallet = account("Wallet", balance = 100_000)
        later()
        val expense = ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 1_000, accountId = wallet, categoryId = restaurant, paymentMethod = PaymentMethod.CASH)))
        assertEquals("BR-XCT-008", rule(debts.deleteMovement(expense)))
        assertEquals("BR-XCT-008", rule(debts.checkDelete("trx-gone")))
        later()
        val id = ok(debts.create(input(wallet, person("Ana"))))
        val creation = db.debts().debt(id)!!.originTransactionId!!
        // A dry run leaves it as it was.
        ok(debts.checkDelete(creation))
        assertEquals(id, db.debts().debt(id)!!.id)
        later()
        ok(debts.deleteMovement(creation))
        assertEquals(null, db.debts().debt(id))
        assertEquals("BR-XCT-008", rule(debts.deleteMovement(creation)))
    }

    @Test
    fun `FR-DBT-005 lists by kind, the recent ones of one kind, and a person without a name`() = runBlocking {
        val wallet = account("Wallet", balance = 100_000)
        later()
        ok(debts.create(input(wallet, person("Ana"))))
        later()
        ok(debts.create(input(wallet, person("Luis"), kind = DebtKind.BORROWED)))
        fun names(kind: DebtKind?, recent: Boolean) = runBlocking { debts.observe(DebtStatus.ACTIVE, kind = kind, recentOnly = recent).first().map { it.counterpartyName } }
        assertEquals(listOf("Ana Pérez"), names(DebtKind.LENT, false))
        assertEquals(listOf("Luis Pérez"), names(DebtKind.BORROWED, true))
        assertEquals(2, names(null, true).size)
        assertTrue(runBlocking { debts.observe(DebtStatus.CLOSED, recentOnly = true).first() }.isEmpty())
    }
}
