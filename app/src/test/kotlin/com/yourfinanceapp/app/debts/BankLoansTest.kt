package com.yourfinanceapp.app.debts

import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.counterparties.domain.CounterpartyUseCases
import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.debts.domain.DebtUseCases
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.debt.DebtSource
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import java.math.BigDecimal
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/** DEC-172, BR-DBT-015: a bank loan is a debt with a saved bank, repaid by fixed installments. */
class BankLoansTest : DatabaseTest() {
    private val debts by lazy { DebtUseCases(db, Outbox(db.outbox()), clock) }
    private val people by lazy {
        CounterpartyUseCases(db, Outbox(db.outbox()), clock, object : com.yourfinanceapp.app.counterparties.data.CounterpartyApi {
            override suspend fun link(counterpartyId: String, username: String) = com.yourfinanceapp.app.counterparties.data.LinkAnswer.NoConnection
        })
    }

    @Test
    fun `BR-DBT-015 a bank loan brings the money and its installments repay it`() = runBlocking {
        db.currencies().upsertCurrencies(listOf(com.yourfinanceapp.app.core.db.CurrencyEntity("COP", "$", "Colombian peso", "Peso colombiano", hasRates = true, owned = true, isLocal = true)))
        db.ledger().upsertCategory(com.yourfinanceapp.app.core.db.CategoryEntity("cat-interest", null, "expense", null, "financial_expenses_loans_interest", icon = "cat_finance_loans"))
        val checking = account("Checking", AccountType.CHECKING)
        val bank = ok(people.createBank("Banco Uno"))
        // A bank is not one of the people.
        assertEquals(emptyList<String>(), people.observe().first().map { it.id })
        assertEquals(listOf(bank), people.observeBanks().first().map { it.id })
        later()
        val input = DebtInput(kind = DebtKind.BORROWED, counterpartyId = bank, accountId = checking, amountMinor = 1_200_000_00, dueDate = null,
            source = DebtSource.BANK_LOAN, interestRate = BigDecimal("24"), rateType = RateType.NAMV, termMonths = 12)
        val id = ok(debts.create(input))
        assertEquals(1_200_000_00L, balance(checking))
        val paymentId = PlanIds.payment(PlanIds.forTransaction(input.transactionId))
        val occurrences = db.plans().occurrencesOf(paymentId)
        assertEquals(12, occurrences.size)
        assertEquals("Banco Uno", db.plans().payment(paymentId)!!.name)
        assertEquals(occurrences.maxOf { it.dueDate }, db.debts().debt(id)!!.dueDate)
        val sent = Json.parseToJsonElement(outbox().last { it.type == "CreateDebt" }.payload).jsonObject
        assertEquals("bank_loan", sent["source"]!!.jsonPrimitive.content)
        assertEquals("12", sent["termMonths"]!!.jsonPrimitive.content)

        later()
        val first = occurrences.minBy { it.dueDate }
        ok(transactions.confirmInstallment(first.id, checking))
        assertEquals(1_200_000_00L - first.principalMinor!!, db.debts().debt(id)!!.outstandingMinor)
        assertEquals(1, db.debts().records(id).size)
        assertEquals(1_200_000_00L - first.principalMinor!! - first.interestMinor!!, balance(checking))
        assertEquals("confirmed", db.plans().occurrence(first.id)!!.state)
    }

    @Test
    fun `BR-DBT-007 a bank loan needs a saved bank`() = runBlocking {
        val checking = account("Checking", AccountType.CHECKING)
        val person = ok(people.create("Luis", "Mora"))
        assertEquals("BR-DBT-007", rule(debts.create(DebtInput(kind = DebtKind.BORROWED, counterpartyId = person, accountId = checking, amountMinor = 100_00, dueDate = null,
            source = DebtSource.BANK_LOAN, interestRate = BigDecimal("10"), rateType = RateType.EA, termMonths = 6))))
    }

    @Test
    fun `AC-ACC-024-08 a bank loan paid ahead owes less and is due sooner, and its deletion undoes it`() = runBlocking {
        db.ledger().upsertCategory(com.yourfinanceapp.app.core.db.CategoryEntity("cat-interest", null, "expense", null, "financial_expenses_loans_interest", "must", "cat_finance_loan_interest"))
        val checking = account("Checking", AccountType.CHECKING)
        val bank = ok(people.createBank("Banco Uno"))
        later()
        val input = DebtInput(kind = DebtKind.BORROWED, counterpartyId = bank, accountId = checking, amountMinor = 1_200_000_00, dueDate = null,
            source = DebtSource.BANK_LOAN, interestRate = BigDecimal("24"), rateType = RateType.NAMV, termMonths = 12)
        val id = ok(debts.create(input))
        val paymentId = PlanIds.payment(PlanIds.forTransaction(input.transactionId))
        suspend fun state() = listOf(db.debts().debt(id), db.plans().occurrencesOf(paymentId), db.plans().payment(paymentId), balance(checking))
        val before = state()
        // The debt leads to its installments.
        assertEquals(paymentId, debts.observe(com.yourfinanceapp.rules.debt.DebtStatus.ACTIVE).first().single().installments)
        later()
        val paid = ok(transactions.prepayInstallments(paymentId, checking, 600_000_00, com.yourfinanceapp.rules.interest.PrepayMode.FEWER))
        val left = db.plans().occurrencesOf(paymentId)
        assertEquals(600_000_00L to 600_000_00L, db.debts().debt(id)!!.outstandingMinor to left.sumOf { it.principalMinor!! })
        assertEquals(left.maxOf { it.dueDate }, db.debts().debt(id)!!.dueDate)
        assertEquals(1, db.debts().records(id).size)
        later()
        ok(debts.deleteMovement(paid))
        assertEquals(before, state())
        // All of it closes the debt, which no longer leads to installments.
        later()
        ok(transactions.prepayInstallments(paymentId, checking, 1_200_000_00, com.yourfinanceapp.rules.interest.PrepayMode.LOWER))
        assertEquals("closed", db.debts().debt(id)!!.status)
        assertEquals(emptyList<com.yourfinanceapp.app.core.db.OccurrenceEntity>(), db.plans().occurrencesOf(paymentId))
    }
}
