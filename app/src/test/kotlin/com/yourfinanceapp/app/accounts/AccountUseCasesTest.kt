package com.yourfinanceapp.app.accounts

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.core.db.SyncState
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Accounts on the device, offline (FR-ACC-001, FR-ACC-009, FR-ACC-010). */
class AccountUseCasesTest : DatabaseTest() {
    private fun input(id: String? = null, name: String = "Savings", type: AccountType = AccountType.SAVINGS, initial: Long = 0, currency: String = "COP", description: String = "Emergency fund") =
        AccountInput(name = name, description = description, type = type, currency = currency, color = "#2e7d32", initialBalanceMinor = initial)
            .let { if (id == null) it else it.copy(id = id) }

    private fun income(accountId: String) = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.INCOME, amountMinor = 100_000, accountId = accountId, categoryId = salary, paymentMethod = PaymentMethod.CASH)))
    }

    @Test
    fun `AC-ACC-001-01 create a savings account`() = runBlocking {
        val id = ok(accounts.create(input()))
        val stored = db.ledger().account(id)!!
        assertEquals("Savings", stored.name)
        assertEquals(0L, stored.balanceMinor)
        assertEquals("#2E7D32", stored.color)
        assertEquals(SyncState.PENDING, stored.syncState)
        // The change and its command exist together.
        val command = outbox().single()
        assertEquals("CreateAccount", command.type)
        assertEquals(id, command.entityId)
        val payload = Json.parseToJsonElement(command.payload).jsonObject
        assertEquals("savings", payload.getValue("type").jsonPrimitive.content)
        assertEquals("COP", payload.getValue("currency").jsonPrimitive.content)
    }

    @Test
    fun `AC-ACC-001-03 name above the limit`() = runBlocking {
        assertEquals("BR-ACC-001", rule(accounts.create(input(name = "x".repeat(31)))))
        assertTrue(outbox().isEmpty())
    }

    @Test
    fun `AC-ACC-001-04 duplicate name ignoring case and accents`() = runBlocking {
        ok(accounts.create(input(name = "Ahorros")))
        assertEquals("BR-ACC-001", rule(accounts.create(input(name = "ahórros"))))
        assertEquals(1, outbox().size)
    }

    @Test
    fun `AC-ACC-001-09 credit card starting with debt`() = runBlocking {
        val id = visa(balance = -150_000_000)
        assertEquals(-150_000_000L, balance(id))
        val payload = Json.parseToJsonElement(outbox().single().payload).jsonObject
        // The rate travels as typed, never as a floating point number.
        assertEquals("24.00", payload.getValue("interestRate").jsonPrimitive.content)
        assertEquals("namv", payload.getValue("rateType").jsonPrimitive.content)
    }

    @Test
    fun `AC-ACC-001-10 credit card debt above the limit`() = runBlocking {
        val card = AccountInput(
            name = "Visa", description = "Visa", type = AccountType.CREDIT_CARD, currency = "COP", color = "#2E7D32",
            initialBalanceMinor = -200_000_001, creditLimitMinor = 200_000_000, interestRate = BigDecimal("24.00"), rateType = RateType.NAMV,
        )
        assertEquals("BR-ACC-003", rule(accounts.create(card)))
    }

    @Test
    fun `AC-ACC-009-01 rename`() = runBlocking {
        val wallet = ok(accounts.create(input(name = "Wallet", type = AccountType.CASH)))
        ok(accounts.create(input(name = "Savings")))
        assertEquals("BR-ACC-001", rule(accounts.update(input(wallet, name = "SAVINGS", type = AccountType.CASH))))
        ok(accounts.update(input(wallet, name = "WALLET", type = AccountType.CASH)))
        assertEquals("WALLET", db.ledger().account(wallet)!!.name)
        assertEquals(listOf("CreateAccount", "CreateAccount", "UpdateAccount"), outbox().map { it.type })
    }

    @Test
    fun `AC-ACC-009-02 currency locked after the first transaction`() = runBlocking {
        val id = ok(accounts.create(input()))
        income(id)
        assertEquals("BR-ACC-008", rule(accounts.update(input(id, currency = "USD"))))
        assertEquals("BR-ACC-008", rule(accounts.update(input(id, type = AccountType.CHECKING))))
        assertEquals("BR-ACC-008", rule(accounts.update(input(id, initial = 5))))
        ok(accounts.update(input(id, name = "Rainy day")))
        assertEquals(100_000L, balance(id))
    }

    @Test
    fun `DEC-177 a linked goal locks the type and the initial balance`() = runBlocking {
        val id = ok(accounts.create(input()))
        db.planning().linkAccounts(listOf(com.yourfinanceapp.app.core.db.GoalAccountEntity("g1", id)))
        assertEquals("BR-ACC-008", rule(accounts.update(input(id, type = AccountType.CHECKING))))
        assertEquals("BR-ACC-008", rule(accounts.update(input(id, initial = 5))))
        ok(accounts.update(input(id, name = "Rainy day")))
        Unit
    }

    @Test
    fun `DEC-177 DEC-194 an account is disabled only at zero balance, and enabled again`() = runBlocking {
        val full = ok(accounts.create(input()))
        income(full)
        assertEquals("BR-ACC-026", rule(accounts.disable(full)))
        val empty = ok(accounts.create(input(name = "Old bank", initial = 0)))
        ok(accounts.disable(empty))
        assertEquals(true, db.ledger().account(empty)!!.disabled)
        assertTrue(db.outbox().all().any { it.type == "DisableAccount" && it.entityId == empty })
        // DEC-195: while disabled only the name and the description change.
        assertEquals("BR-ACC-026", rule(accounts.update(input(empty, name = "Old bank").copy(color = "#000000"))))
        ok(accounts.update(input(empty, name = "Closed bank")))
        ok(accounts.enable(empty))
        assertEquals(false, db.ledger().account(empty)!!.disabled)
        Unit
    }

    @Test
    fun `AC-ACC-009-03 initial balance editable before transactions`() = runBlocking {
        val id = ok(accounts.create(input()))
        ok(accounts.update(input(id, initial = 25_000_000)))
        assertEquals(25_000_000L, balance(id))
    }

    @Test
    fun `AC-ACC-009-05 description can be emptied`() = runBlocking {
        val id = ok(accounts.create(input()))
        ok(accounts.update(input(id, description = " ")))
        assertEquals("", db.ledger().account(id)!!.description)
    }

    @Test
    fun `AC-ACC-010-01 delete an unused account`() = runBlocking {
        val id = ok(accounts.create(input(name = "Test")))
        ok(accounts.delete(id))
        assertNull(db.ledger().account(id))
        assertEquals(listOf("CreateAccount", "DeleteAccount"), outbox().map { it.type })
    }

    @Test
    fun `AC-ACC-010-02 account with a deleted transaction`() = runBlocking {
        val id = ok(accounts.create(input()))
        val transaction = income(id)
        ok(transactions.delete(transaction))
        assertEquals("BR-ACC-009", rule(accounts.delete(id)))
        assertEquals(0L, balance(id))
    }

    @Test
    fun `AC-ACC-010-03 an account linked to a goal or a budget is kept, here and on the server`() = runBlocking {
        val goalAccount = ok(accounts.create(input(name = "Goal")))
        db.planning().linkAccounts(listOf(com.yourfinanceapp.app.core.db.GoalAccountEntity("g1", goalAccount)))
        assertEquals("BR-ACC-009", rule(accounts.delete(goalAccount)))
        val budgetAccount = ok(accounts.create(input(name = "Budget")))
        db.planning().addScope(listOf(com.yourfinanceapp.app.core.db.BudgetScopeEntity("b1", "account", budgetAccount)))
        assertEquals("BR-ACC-009", rule(accounts.delete(budgetAccount)))
        assertEquals(listOf("CreateAccount", "CreateAccount"), outbox().map { it.type })
    }

    @Test
    fun `AC-ACC-022-01 registering the debit card changes nothing else of the account`() = runBlocking {
        val id = ok(accounts.create(input().copy(minAlertEnabled = true, minAlertThresholdMinor = 5_000, excludedFromStatistics = true)))
        income(id)
        val before = db.ledger().account(id)!!
        ok(accounts.setDebitCard(id, " Visa debit "))
        assertEquals(before.copy(debitCard = "Visa debit"), db.ledger().account(id))
        assertEquals("BR-ACC-027", rule(accounts.setDebitCard(id, " ")))
        assertEquals("Visa debit", db.ledger().account(id)!!.debitCard)
    }

    @Test
    fun `BR-ACC-027 no other type of account takes a debit card, and a deleted one neither`() = runBlocking {
        val wallet = ok(accounts.create(input(name = "Wallet", type = AccountType.CASH)))
        assertEquals("BR-ACC-027", rule(accounts.setDebitCard(wallet, "Visa debit")))
        assertEquals("BR-XCT-008", rule(accounts.setDebitCard("gone", "Visa debit")))
        val card = visa()
        ok(accounts.update(db.ledger().account(card)!!.let { input(card, name = "Visa gold", type = AccountType.CREDIT_CARD).copy(creditLimitMinor = it.creditLimitMinor, interestRate = java.math.BigDecimal(it.interestRate!!),
            rateType = com.yourfinanceapp.rules.interest.RateType.NAMV, debitCard = "Visa debit") }))
        assertEquals(null, db.ledger().account(card)!!.debitCard)
    }

    @Test
    fun `DEC-195 the debit card of a disabled account does not change`() = runBlocking {
        val id = ok(accounts.create(input(initial = 0)))
        ok(accounts.setDebitCard(id, "Visa debit"))
        ok(accounts.disable(id))
        assertEquals("BR-ACC-026", rule(accounts.setDebitCard(id, "Mastercard debit")))
        assertEquals("Visa debit", db.ledger().account(id)!!.debitCard)
    }
}
