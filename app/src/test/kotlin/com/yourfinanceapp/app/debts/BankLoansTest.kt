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
        // DEC-277: a bank is one of the contacts, and the only kind that lends.
        assertEquals(listOf(bank), people.observe().first().map { it.id })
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

    @Test
    fun `AC-DBT-020-01 the insurance is an expense of its own with each installment, and all of it is undone together`() = runBlocking {
        db.ledger().upsertCategory(com.yourfinanceapp.app.core.db.CategoryEntity("cat-interest", null, "expense", null, "financial_expenses_loans_interest", "must", "cat_finance_loan_interest"))
        db.ledger().upsertCategory(com.yourfinanceapp.app.core.db.CategoryEntity("cat-insurance", null, "expense", null, "financial_expenses_insurance", "must", "cat_finance_insurance"))
        val checking = account("Checking", AccountType.CHECKING)
        val bank = ok(people.createBank("Banco Uno"))
        later()
        val input = DebtInput(kind = DebtKind.BORROWED, counterpartyId = bank, accountId = checking, amountMinor = 1_200_000_00, dueDate = null,
            source = DebtSource.BANK_LOAN, interestRate = BigDecimal("24"), rateType = RateType.NAMV, termMonths = 12, insuranceMinor = 15_000_00)
        assertEquals("BR-DBT-021", rule(debts.create(input.copy(insuranceMinor = -1))))
        val id = ok(debts.create(input))
        assertEquals("1500000", Json.parseToJsonElement(outbox().last().payload).jsonObject["insuranceMinor"]!!.jsonPrimitive.content)
        val paymentId = PlanIds.payment(PlanIds.forTransaction(input.transactionId))
        val first = db.plans().occurrencesOf(paymentId).minBy { it.dueDate }
        assertEquals(first.principalMinor!! + first.interestMinor!! + 15_000_00, first.installmentMinor)
        assertEquals(first.installmentMinor, db.plans().payment(paymentId)!!.amountMinor)
        later()
        ok(transactions.confirmInstallment(first.id, checking))
        assertEquals(1_200_000_00L - first.installmentMinor!!, balance(checking))
        val recorded = db.ledger().installmentTransactions(first.id)
        assertEquals(listOf(null, "cat-interest", "cat-insurance"), recorded.map { it.categoryId })
        assertEquals(recorded.last().id, Json.parseToJsonElement(outbox().last().payload).jsonObject["insuranceId"]!!.jsonPrimitive.content)
        // BR-PLN-013: deleting the latest of them undoes the repayment too.
        assertEquals(true, transactions.actions(recorded.last().id).delete)
        ok(transactions.delete(recorded.last().id))
        assertEquals(1_200_000_00L, balance(checking))
        assertEquals(listOf<Any>(1_200_000_00L, "active", 0), db.debts().debt(id)!!.let { listOf(it.outstandingMinor, it.status, db.debts().records(id).size) })
        assertEquals("pending", db.plans().occurrence(first.id)!!.state)
        // AC-DBT-020-02: paid ahead, each installment left keeps it.
        later()
        ok(transactions.prepayInstallments(paymentId, checking, 600_000_00, com.yourfinanceapp.rules.interest.PrepayMode.LOWER))
        assertEquals(List(12) { 15_000_00L }, db.plans().occurrencesOf(paymentId).map { it.insuranceMinor })
        // Only a bank loan has it.
        val person = ok(people.create("Luis", "Mora"))
        assertEquals("BR-DBT-021", rule(debts.create(DebtInput(kind = DebtKind.BORROWED, counterpartyId = person, accountId = checking, amountMinor = 100, dueDate = null, insuranceMinor = 1))))
    }

    @Test
    fun `BR-PLN-013 deleting the repayment of an installment without interest leaves it pending`() = runBlocking {
        val checking = account("Checking", AccountType.CHECKING)
        val bank = ok(people.createBank("Banco Uno"))
        later()
        val input = DebtInput(kind = DebtKind.BORROWED, counterpartyId = bank, accountId = checking, amountMinor = 100_00, dueDate = null,
            source = DebtSource.BANK_LOAN, interestRate = BigDecimal.ZERO, rateType = RateType.EA, termMonths = 1)
        val id = ok(debts.create(input))
        val only = db.plans().occurrencesOf(PlanIds.payment(PlanIds.forTransaction(input.transactionId))).single()
        later()
        ok(transactions.confirmInstallment(only.id, checking))
        assertEquals("closed", db.debts().debt(id)!!.status)
        ok(debts.deleteMovement(db.debts().records(id).single().transactionId))
        assertEquals("active" to "pending", db.debts().debt(id)!!.status to db.plans().occurrence(only.id)!!.state)
    }
}
