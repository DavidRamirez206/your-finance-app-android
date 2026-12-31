package com.yourfinanceapp.app.cards

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.cards.domain.CardUseCases
import com.yourfinanceapp.app.cards.domain.CardView
import com.yourfinanceapp.app.cards.domain.FeeInput
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.card.FeeFrequency
import com.yourfinanceapp.rules.ledger.AccountType
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** Cards as things of their own and their handling fee on the device (DEC-247, DEC-248). */
class CardUseCasesTest : DatabaseTest() {
    private val planned by lazy { PlannedPaymentUseCases(db, Outbox(db.outbox()), clock, transactions) }
    private val cards by lazy { CardUseCases(db, Outbox(db.outbox()), clock, planned) }
    private fun reason(r: RuleResult<*>) = (r as RuleResult.Rejected).violation.let { it.ruleId to it.detail }
    private fun fee(amount: Long = 15_000_00, first: String = "2026-03-15") = FeeInput("Handling fee", amount, LocalDate.parse(first), FeeFrequency.MONTHLY)
    private suspend fun seen(id: String): CardView = cards.observe().first().single { it.id == id }
    private suspend fun sent() = db.outbox().all().map { it.type }
    private fun on(day: String) { deviceNow = LocalDate.parse(day).atTime(10, 0).atZone(ZoneId.of("America/Bogota")).toInstant() }

    @Test
    fun `AC-ACC-022-06 BR-ACC-027 a debit card is refused without a savings, checking or general account that is enabled`() = runBlocking<Unit> {
        val wallet = account("Wallet"); val savings = account("Bank", AccountType.SAVINGS)
        assertEquals("BR-ACC-027" to "account_required", reason(cards.createDebit("Visa", null)))
        assertEquals("BR-ACC-027" to "not_offered", reason(cards.createDebit("Visa", wallet)))
        assertEquals("BR-ACC-027" to "required", reason(cards.createDebit(" ", savings)))
        assertEquals("BR-XCT-008", rule(cards.createDebit("Visa", "gone")))
        assertEquals(0, db.cards().all().size)
        val visa = ok(cards.createDebit(" Visa ", savings))
        assertEquals("Visa", seen(visa).name)
        assertEquals("BR-ACC-027" to "account_required", reason(cards.update(visa, "Visa", null)))
        ok(accounts.disable(savings))
        assertEquals("BR-ACC-026", rule(cards.update(visa, "Other", savings)))
        ok(cards.update(visa, "Other", account("Payroll", AccountType.CHECKING)))
        assertEquals("BR-XCT-008", rule(cards.update("gone", "Visa", savings)))
        assertEquals("BR-XCT-008", rule(cards.delete("gone")))
    }

    @Test
    fun `AC-ACC-022-07 a credit card has its card, which may have the account it is paid from`() = runBlocking<Unit> {
        val credit = visa(); val savings = account("Bank", AccountType.SAVINGS)
        assertNull(seen(credit).account)
        assertEquals("BR-ACC-027" to "not_offered", reason(cards.update(credit, "", credit)))
        ok(cards.update(credit, "", savings))
        assertEquals("Visa" to "Bank", seen(credit).let { it.name to it.account!!.name })
        assertEquals("BR-ACC-027" to "credit", reason(cards.delete(credit)))
        // The account it was paid from goes and the card stays; the card goes with its own record.
        ok(accounts.delete(savings))
        assertNull(db.cards().card(credit)!!.accountId)
        ok(accounts.delete(credit))
        assertNull(db.cards().card(credit))
    }

    @Test
    fun `AC-ACC-022-02 a digital wallet has its debit card, pays with it and pays a credit card`() = runBlocking<Unit> {
        val wallet = account("Nequi", AccountType.GENERAL, 100_000_00); val credit = visa()
        val debit = ok(cards.createDebit("Visa debit", wallet))
        ok(cards.update(credit, "", wallet))
        assertEquals(listOf("Nequi", "Nequi"), listOf(seen(debit), seen(credit)).map { it.account!!.name })
        assertEquals("Visa debit", com.yourfinanceapp.app.ui.transactions.loadAccountOptions(db).single { it.id == wallet }.debitCards.single().name)
    }

    @Test
    fun `BR-ACC-027 the account of a card keeps its type, and its debit cards go with it`() = runBlocking<Unit> {
        val savings = account("Bank", AccountType.SAVINGS); val visa = ok(cards.createDebit("Visa", savings))
        val input = AccountInput(id = savings, name = "Bank", description = "", type = AccountType.CASH, currency = "COP", color = "#2E7D32")
        assertEquals("BR-ACC-027" to "linked", reason(accounts.update(input)))
        ok(accounts.update(input.copy(type = AccountType.GENERAL)))
        ok(accounts.update(input.copy(type = AccountType.CHECKING)))
        ok(accounts.delete(savings))
        assertNull(db.cards().card(visa))
    }

    @Test
    fun `AC-ACC-025-01 BR-ACC-030 the fee is a planned payment of the account the card spends from, and follows it`() = runBlocking<Unit> {
        val savings = account("Bank", AccountType.SAVINGS, 50_000_00); val checking = account("Payroll", AccountType.CHECKING)
        val dollars = account("Dollars", AccountType.SAVINGS, currency = "USD")
        // All or nothing: a fee that is not valid leaves no card.
        assertEquals("BR-ACC-030" to "day", reason(cards.createDebit("Visa", savings, fee(first = "2026-03-29"))))
        assertEquals("BR-PLN-002", rule(cards.createDebit("Visa", savings, fee(first = "2026-03-01"))))
        assertEquals(0, db.cards().all().size)
        val visa = ok(cards.createDebit("Visa", savings, fee()))
        assertEquals(listOf("CreateCard", "CreatePlannedPayment"), sent().takeLast(2))
        assertEquals(50_000_00L, db.ledger().account(savings)!!.balanceMinor)
        assertEquals(LocalDate.parse("2026-03-15") to FeeFrequency.MONTHLY, seen(visa).let { it.nextCharge to it.frequency })
        assertEquals("BR-ACC-030" to "currency", reason(cards.update(visa, "Visa", dollars)))
        ok(cards.update(visa, "Visa", checking))
        assertEquals(checking, db.cards().fee(visa)!!.accountId)
        ok(cards.setFee(visa, fee(amount = 18_000_00)))
        assertEquals(18_000_00L to visa, db.cards().fee(visa)!!.let { it.amountMinor to it.cardId })
        ok(cards.setFee(visa, null))
        assertNull(db.cards().fee(visa))
        ok(cards.setFee(visa, null))
        assertEquals("BR-XCT-008", rule(cards.setFee("gone", fee())))
    }

    @Test
    fun `AC-ACC-026-01 what is not paid adds up, and is paid oldest first as far as the money goes`() = runBlocking<Unit> {
        val savings = account("Bank", AccountType.SAVINGS, 32_000_00); val visa = ok(cards.createDebit("Visa", savings, fee()))
        assertEquals("BR-ACC-031" to "nothing_owed", reason(cards.payOwed(visa)))
        on("2026-05-20")
        assertEquals(3 to 45_000_00L, seen(visa).owed!!.let { it.charges.size to it.totalMinor })
        assertEquals(2 to 3, ok(cards.payOwed(visa)).let { it.paid to it.total })
        assertEquals(2_000_00L, db.ledger().account(savings)!!.balanceMinor)
        assertEquals(listOf("2026-05-15"), seen(visa).owed!!.charges.map { it.dueDate.toString() })
        assertEquals("BR-ACC-031" to "not_enough", reason(cards.payOwed(visa)))
        // The card goes with what is owed; what was paid stays.
        ok(cards.delete(visa))
        assertEquals(0, db.plans().payments().size)
        assertEquals(2_000_00L, db.ledger().account(savings)!!.balanceMinor)
        assertEquals("BR-XCT-008", rule(cards.payOwed(visa)))
    }

    @Test
    fun `AC-ACC-026-04 the fee of a credit card adds to its debt, up to its limit`() = runBlocking<Unit> {
        val credit = visa(limit = 20_000_00)
        ok(cards.setFee(credit, fee()))
        on("2026-04-20")
        assertEquals(1 to 2, seen(credit).owed!!.let { it.covered.size to it.charges.size })
        assertEquals(1 to 2, ok(cards.payOwed(credit)).let { it.paid to it.total })
        assertEquals(-15_000_00L, db.ledger().account(credit)!!.balanceMinor)
        assertNotNull(db.cards().fee(credit))
    }
}
