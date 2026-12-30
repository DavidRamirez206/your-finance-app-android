package com.yourfinanceapp.app.accounts

import com.yourfinanceapp.app.budgets.domain.BudgetInput
import com.yourfinanceapp.app.budgets.domain.BudgetUseCases
import com.yourfinanceapp.app.categories.domain.CategoryUseCases
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.upsert
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.debts.domain.DebtUseCases
import com.yourfinanceapp.app.goals.domain.GoalInput
import com.yourfinanceapp.app.goals.domain.GoalUseCases
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases
import com.yourfinanceapp.app.statistics.domain.StatisticsSource
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.tags.domain.TagUseCases
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.budget.BudgetPeriod
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** What the server refuses is refused on the device too, so nothing waits for an answer that is always no. */
class ClosedAccountTest : SharedThingsTest() {
    private val rates by lazy { DeviceRates(db) }
    private val budgets by lazy { BudgetUseCases(db, Outbox(db.outbox()), clock, rates, StatisticsSource(db, rates, clock)) }
    private val goals by lazy { GoalUseCases(db, Outbox(db.outbox()), clock, rates, online) }
    private val planned by lazy { PlannedPaymentUseCases(db, Outbox(db.outbox()), clock, transactions) }
    private val debts by lazy { DebtUseCases(db, Outbox(db.outbox()), clock) }

    private fun income(account: String, id: String = java.util.UUID.randomUUID().toString(), amount: Long = 5_000) =
        TransactionInput(id = id, type = TransactionType.INCOME, amountMinor = amount, accountId = account, categoryId = salary, paymentMethod = PaymentMethod.BANK_TRANSFER)

    private fun budget(name: String, vararg accounts: String, tags: List<String> = emptyList(), category: String = groceries) =
        BudgetInput(name, null, BudgetPeriod.MONTHLY, amountMinor = 1_000, currency = "COP", categoryIds = listOf(category), accountIds = accounts.toList(), tagIds = tags)

    private fun goal(name: String, vararg accounts: String) = GoalInput(name, null, 100_000, "COP", 0, LocalDate.parse("2027-06-30"), "#2E7D32", "goal_trip", accounts.toList())

    private fun plan(account: String, destination: String? = null) = PlannedPaymentInput(
        type = if (destination == null) TransactionType.EXPENSE else TransactionType.TRANSFER, name = "Rent", categoryId = groceries.takeIf { destination == null }, accountId = account, destinationAccountId = destination,
        amountMinor = 1_000, currency = "COP", paymentMethod = PaymentMethod.BANK_TRANSFER, paymentDate = LocalDate.parse("2026-03-20"),
    )

    private fun closed(result: RuleResult<*>) = assertEquals("BR-ACC-026" to "closed", (result as RuleResult.Rejected).violation.let { it.ruleId to it.detail })

    @Test
    fun `AC-ACC-032-03 a disabled account is not chosen for anything new, and nothing is queued`() = runBlocking {
        me()
        val wallet = account("Wallet", AccountType.CHECKING, 900_000); val old = account("Old", AccountType.SAVINGS)
        db.counterparties().upsert(CounterpartyEntity("cp-luis", "Luis", "Mora"))
        val salaryPaid = income(wallet); ok(transactions.record(salaryPaid)); later()
        val rent = ok(planned.create(plan(wallet)))
        ok(accounts.disable(old)); later()
        val queued = outbox().size
        closed(transactions.record(income(old)))
        closed(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 100, sourceAccountId = wallet, destinationAccountId = old, paymentMethod = PaymentMethod.BANK_TRANSFER)))
        closed(transactions.edit(income(old, salaryPaid.id)))
        closed(planned.create(plan(old)))
        closed(planned.create(plan(wallet, old)))
        closed(planned.update(plan(old).copy(id = rent)))
        closed(planned.confirm(db.plans().occurrencesOf(rent).first().id, from = old))
        closed(debts.create(DebtInput(kind = DebtKind.BORROWED, counterpartyId = "cp-luis", accountId = old, amountMinor = 100, dueDate = null)))
        closed(budgets.create(budget("Food", old)))
        closed(goals.create(goal("Trip", old)))
        assertEquals(queued, outbox().size)
    }

    @Test
    fun `AC-ACC-032-05 a budget and a goal keep the account they had when it is disabled, and are still changed`() = runBlocking<Unit> {
        me()
        val old = account("Old", AccountType.SAVINGS); val other = account("Other", AccountType.SAVINGS)
        val food = ok(budgets.create(budget("Food", old))); val trip = ok(goals.create(goal("Trip", old)))
        ok(accounts.disable(old)); ok(accounts.disable(other))
        ok(budgets.update(food, budget("Food at home", old)))
        ok(goals.update(trip, goal("Trip to Japan", old)))
        closed(budgets.update(food, budget("Food", old, other)))
        closed(goals.update(trip, goal("Trip", old, other)))
    }

    @Test
    fun `DEC-195 a disabled account that is renamed stays disabled`() = runBlocking {
        me()
        val old = account("Old", AccountType.SAVINGS)
        ok(accounts.disable(old))
        val now = db.ledger().account(old)!!
        ok(accounts.update(com.yourfinanceapp.app.accounts.domain.AccountInput(id = old, name = "Older", description = "Closed in March", type = AccountType.SAVINGS, currency = now.currency, color = now.color, initialBalanceMinor = now.initialBalanceMinor)))
        assertEquals("Older" to true, db.ledger().account(old)!!.let { it.name to it.disabled })
    }

    @Test
    fun `AC-ACC-005-04 a disabled card that had the highest alert from before is renamed, and the alert goes`() = runBlocking {
        me()
        val visa = visa()
        ok(accounts.disable(visa))
        db.ledger().upsertAccount(db.ledger().account(visa)!!.copy(maxAlertEnabled = true, maxAlertThresholdMinor = 500))
        val now = db.ledger().account(visa)!!
        ok(accounts.update(com.yourfinanceapp.app.accounts.domain.AccountInput(
            id = visa, name = "Old Visa", description = now.description, type = AccountType.CREDIT_CARD, currency = now.currency, color = now.color, initialBalanceMinor = now.initialBalanceMinor,
            creditLimitMinor = now.creditLimitMinor, interestRate = now.interestRate?.toBigDecimal(), rateType = now.rateType?.let { code -> com.yourfinanceapp.rules.interest.RateType.entries.first { it.code == code } },
        )))
        assertEquals(Triple("Old Visa", false, null), db.ledger().account(visa)!!.let { Triple(it.name, it.maxAlertEnabled, it.maxAlertThresholdMinor) })
    }

    @Test
    fun `BR-TAG-002 BR-CAT-004 a tag or a category that a budget follows is not deleted`() = runBlocking<Unit> {
        me()
        val tags = TagUseCases(db, Outbox(db.outbox()), clock)
        val categories = CategoryUseCases(db, Outbox(db.outbox()), clock, DefaultCategoryNames { null })
        val trip = ok(tags.create("Trip", "#2E7D32")); val pets = ok(categories.create("Pets", "cat_other_box", type = "expense"))
        val id = ok(budgets.create(budget("Food", tags = listOf(trip), category = pets)))
        assertEquals("BR-TAG-002", rule(tags.delete(trip)))
        assertEquals("BR-CAT-004", rule(categories.delete(pets)))
        ok(budgets.delete(id))
        ok(tags.delete(trip)); ok(categories.delete(pets))
    }

    @Test
    fun `AC-ACC-032-02 disabling an account takes its plans that were never paid, and leaves the others with only what was paid`() = runBlocking<Unit> {
        me()
        val old = account("Old", AccountType.SAVINGS, 1_000)
        val rent = ok(planned.create(plan(old))); val gym = ok(planned.create(plan(old).copy(name = "Gym")))
        ok(planned.confirm(db.plans().occurrencesOf(rent).first().id))
        ok(accounts.disable(old))
        assertEquals(null, db.plans().payment(gym))
        assertEquals(emptyList(), db.plans().occurrencesOf(gym))
        assertEquals("Rent", db.plans().payment(rent)!!.name)
        assertEquals(listOf("confirmed"), db.plans().occurrencesOf(rent).map { it.state })
    }
}
