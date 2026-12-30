package com.yourfinanceapp.app.joined

import com.yourfinanceapp.app.budgets.domain.BudgetInput
import com.yourfinanceapp.app.budgets.domain.BudgetUseCases
import com.yourfinanceapp.app.categories.domain.CategoryUseCases
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.CurrencyEntity
import com.yourfinanceapp.app.core.db.ExchangeRateEntity
import com.yourfinanceapp.app.core.db.PreferencesEntity
import com.yourfinanceapp.app.core.db.upsert
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.counterparties.domain.CounterpartyUseCases
import com.yourfinanceapp.app.currencies.data.CurrencyApi
import com.yourfinanceapp.app.currencies.domain.CurrencyChange
import com.yourfinanceapp.app.currencies.domain.CurrencyRefresher
import com.yourfinanceapp.app.currencies.domain.CurrencyUseCases
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.debts.domain.DebtRecordInput
import com.yourfinanceapp.app.debts.domain.DebtUseCases
import com.yourfinanceapp.app.goals.domain.GoalInput
import com.yourfinanceapp.app.goals.domain.GoalUseCases
import com.yourfinanceapp.app.home.domain.HomeUseCases
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases
import com.yourfinanceapp.app.pockets.domain.PocketInput
import com.yourfinanceapp.app.pockets.domain.PocketUseCases
import com.yourfinanceapp.app.statistics.domain.StatisticsSource
import com.yourfinanceapp.app.statistics.domain.StatisticsUseCases
import com.yourfinanceapp.app.support.FakeCommandApi
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.warranties.domain.WarrantyUseCases
import com.yourfinanceapp.rules.budget.BudgetPeriod
import com.yourfinanceapp.rules.debt.DebtAction
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.statistics.SmallSpending
import com.yourfinanceapp.rules.time.PeriodOption
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** One change and every place that shows it: accounts, budgets, goals, debts, warranties, the home and the statistics. */
class JoinedFlowsTest : SharedThingsTest() {
    private val source by lazy { StatisticsSource(db, DeviceRates(db), clock) }
    private val statistics by lazy { StatisticsUseCases(source) }
    private val budgets by lazy { BudgetUseCases(db, Outbox(db.outbox()), clock, DeviceRates(db), source) }
    private val goals by lazy { GoalUseCases(db, Outbox(db.outbox()), clock, DeviceRates(db), online) }
    private val planned by lazy { PlannedPaymentUseCases(db, Outbox(db.outbox()), clock, transactions, online) }
    private val debts by lazy { DebtUseCases(db, Outbox(db.outbox()), clock) }
    private val pockets by lazy { PocketUseCases(db, Outbox(db.outbox()), clock) }
    private val home by lazy { HomeUseCases(db, Outbox(db.outbox()), clock, source, statistics) }
    private val warranties by lazy { WarrantyUseCases(db, clock) }
    private val month = PeriodOption.THIS_MONTH

    /** What the user would read in each screen at this moment. */
    private suspend fun everything(): Map<String, Any?> = linkedMapOf(
        "balances" to db.ledger().observeAccountsOnce().associate { it.name to it.balanceMinor },
        "pockets" to db.pockets().all().associate { it.name to it.amountMinor },
        "overall" to statistics.overallBalance(), "available" to statistics.available(), "net worth" to statistics.netWorth(),
        "cash flow" to statistics.cashFlow(month), "by category" to statistics.expensesByCategory(month), "by tag" to statistics.expensesByTag(month),
        "income by payer" to statistics.incomeBySource(month, com.yourfinanceapp.rules.statistics.IncomeView.PAYER),
        "largest" to statistics.topExpenses(month).map { it.second }, "small" to statistics.smallExpenses(month).spending,
        "statement" to statistics.cashStatement(month), "credit" to statistics.creditUtilization(), "outlook" to statistics.plannedTimeline(month),
        "budgets" to budgets.list().associate { it.budget.name to it.progress.spentMinor },
        "goals" to db.planning().goals().associate { it.name to goals.progress(it.id) },
        "debts" to db.planning().debts().associate { it.id to (it.outstandingMinor to it.status) },
        "latest" to home.latestTransactions().map { it.id }, "upcoming" to home.upcomingPlannedPayments().map { it.id },
        "warranties" to warranties.list().map { it.product to it.expiryDate },
    )

    private lateinit var wallet: String
    private lateinit var savings: String
    private lateinit var card: String
    private lateinit var weekly: String

    /** A user with a bit of everything. */
    private fun prepared() = runBlocking {
        me()
        wallet = account("Wallet", AccountType.CASH, 500_000_00)
        savings = account("Savings", AccountType.SAVINGS, 800_000_00)
        card = visa()
        weekly = tag("weekly")
        db.counterparties().upsert(CounterpartyEntity("cp-ana", "Ana", "Gómez"))
        ok(budgets.create(BudgetInput("Food", period = BudgetPeriod.MONTHLY, amountMinor = 300_000_00, currency = "COP", categoryIds = listOf(groceries))))
        val trip = ok(pockets.create(PocketInput(savings, "Trip", "#2e7d32", "cat_travel_beach", incomePercent = BigDecimal("10"))))
        ok(goals.create(GoalInput("Beach", targetMinor = 1_000_000_00, currency = "COP", desiredDate = LocalDate.of(2027, 1, 1), color = "#2e7d32", icon = "cat_travel_beach", pocketIds = listOf(trip))))
        later()
        spend(wallet, 10_000_00)
        later()
    }

    private suspend fun spend(account: String, minor: Long, method: PaymentMethod = PaymentMethod.CASH, installments: Int = 1, tags: List<String> = emptyList(), months: Int? = null) =
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = minor, accountId = account, categoryId = groceries, paymentMethod = method, note = "Blender",
            counterpartyId = "cp-ana", tagIds = tags, warrantyMonths = months, installments = installments)))

    /** Does something, checks that [changed] places noticed it and that taking it back leaves every place as it was. */
    private suspend fun thereAndBack(what: String, vararg changed: String, back: suspend (String) -> Unit = { ok(transactions.delete(it)) }, act: suspend () -> String) {
        val before = everything()
        later()
        val id = act()
        val after = everything()
        changed.forEach { assertNotEquals(before[it], after[it], "$what is not seen in '$it'") }
        later()
        back(id)
        val end = everything()
        before.forEach { (place, value) -> assertEquals(value, end[place], "$what taken back is still seen in '$place'") }
    }

    @Test
    fun `FR-TRX-027 an expense is seen in every place at once and leaves them all when it is deleted`() = runBlocking {
        prepared()
        thereAndBack("an expense", "balances", "overall", "net worth", "cash flow", "by category", "by tag", "largest", "statement", "budgets", "latest", "warranties") {
            spend(wallet, 45_000_00, tags = listOf(weekly), months = 12)
        }
        thereAndBack("a purchase in installments", "balances", "net worth", "credit", "latest") { spend(card, 120_000_00, PaymentMethod.CREDIT_CARD, installments = 6) }
    }

    @Test
    fun `AC-ACC-031-03 FR-GOL-002 an income feeds the pocket and the goal that saves in it, and takes its part with it`() = runBlocking {
        prepared()
        thereAndBack("an income", "balances", "pockets", "overall", "available", "cash flow", "income by payer", "goals", "latest") {
            ok(transactions.record(TransactionInput(type = TransactionType.INCOME, amountMinor = 100_000_00, accountId = savings, categoryId = salary, paymentMethod = PaymentMethod.BANK_TRANSFER, counterpartyId = "cp-ana")))
        }
        assertEquals(mapOf("Trip" to 0L), everything()["pockets"])
    }

    @Test
    fun `BR-TRX-031 a refund lowers what was spent in the budget and the statistics, and raises it again when it is deleted`() = runBlocking {
        prepared()
        val shoes = spend(wallet, 80_000_00)
        thereAndBack("a refund", "balances", "cash flow", "by category", "budgets", "latest") { ok(transactions.refund(shoes, 30_000_00)) }
        assertEquals(90_000_00L, (everything()["budgets"] as Map<*, *>)["Food"])
    }

    @Test
    fun `BR-STA-002 a transfer and what is lent change the accounts and never what was spent`() = runBlocking {
        prepared()
        val spent = listOf("cash flow", "by category", "budgets", "largest")
        val before = everything()
        thereAndBack("a transfer", "balances", "latest") {
            ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 50_000_00, sourceAccountId = wallet, destinationAccountId = savings)))
                .also { val now = everything(); (spent + "overall" + "net worth").forEach { assertEquals(before[it], now[it], "a transfer changed '$it'") } }
        }
        val loan = DebtInput(kind = DebtKind.LENT, counterpartyId = "cp-ana", accountId = wallet, amountMinor = 60_000_00, dueDate = null)
        thereAndBack("money lent", "balances", "debts", "latest", back = { ok(debts.deleteMovement(it)) }) {
            ok(debts.create(loan))
            val now = everything()
            (spent + "net worth").forEach { assertEquals(before[it], now[it], "money lent changed '$it'") }
            loan.transactionId
        }
    }

    @Test
    fun `AC-DBT-009-02 a repayment closes the debt, and deleting it opens the debt again`() = runBlocking {
        prepared()
        val loan = DebtInput(kind = DebtKind.LENT, counterpartyId = "cp-ana", accountId = wallet, amountMinor = 60_000_00, dueDate = null)
        ok(debts.create(loan))
        val paid = DebtRecordInput(debtId = loan.id, action = DebtAction.REPAY, accountId = savings, amountMinor = 60_000_00)
        thereAndBack("a repayment", "balances", "debts", "latest", back = { ok(debts.deleteMovement(it)) }) {
            ok(debts.addRecord(paid))
            assertEquals("closed", db.debts().debt(loan.id)!!.status)
            paid.transactionId
        }
    }

    @Test
    fun `FR-PLN-005 a planned payment confirmed leaves the outlook for the budget, and waits again when it is deleted`() = runBlocking {
        prepared()
        val rent = PlannedPaymentInput(type = TransactionType.EXPENSE, name = "Rent", categoryId = groceries, accountId = wallet, amountMinor = 70_000_00, currency = "COP",
            paymentMethod = PaymentMethod.CASH, paymentDate = planned.today())
        ok(planned.create(rent))
        val date = db.planning().occurrences().single { it.plannedPaymentId == rent.id }.id
        thereAndBack("a planned payment", "balances", "cash flow", "budgets", "latest", "upcoming", "outlook") {
            ok(planned.confirm(date))
            db.planning().occurrences().single { it.id == date }.transactionId!!
        }
    }

    @Test
    fun `AC-TRX-025-01 an expense corrected and corrected back leaves everything as it was`() = runBlocking {
        prepared()
        val id = spend(wallet, 45_000_00, tags = listOf(weekly), months = 12)
        val before = everything()
        val first = TransactionInput(id = id, type = TransactionType.EXPENSE, amountMinor = 45_000_00, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH, note = "Blender",
            counterpartyId = "cp-ana", tagIds = listOf(weekly), warrantyMonths = 12)
        ok(transactions.edit(first.copy(amountMinor = 20_000_00, accountId = savings, categoryId = restaurant, paymentMethod = PaymentMethod.BANK_TRANSFER, tagIds = emptyList(), warrantyMonths = null)))
        val changed = everything()
        listOf("balances", "by category", "by tag", "budgets", "warranties", "cash flow").forEach { assertNotEquals(before[it], changed[it], it) }
        assertEquals(10_000_00L, (changed["budgets"] as Map<*, *>)["Food"])
        ok(transactions.edit(first))
        assertEquals(before, everything())
    }

    @Test
    fun `BR-SET-004 the day the month starts moves the budget and the statistics together`() = runBlocking {
        prepared()
        // Today is March 10: with months from the 11th, this one began on February 11.
        val id = ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 25_000_00, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH, occurredOn = LocalDate.of(2026, 2, 20))))
        suspend fun spent() = (everything()["budgets"] as Map<*, *>)["Food"] to statistics.cashFlow(month).expensesMinor
        assertEquals<Any>(10_000_00L to 10_000_00L, spent())
        db.preferences().upsert((db.preferences().get() ?: PreferencesEntity()).copy(monthStartDay = 11))
        assertEquals<Any>(35_000_00L to 35_000_00L, spent())
        ok(transactions.delete(id))
        assertEquals<Any>(10_000_00L to 10_000_00L, spent())
    }

    @Test
    fun `AC-CPT-003-04 FR-CAT-005 a contact renamed and a category hidden are still the ones of what was recorded`() = runBlocking {
        prepared()
        spend(wallet, 45_000_00, months = 12)
        val before = everything()
        ok(CounterpartyUseCases(db, Outbox(db.outbox()), clock) { _, _ -> error("nobody is linked") }.rename("cp-ana", "Ana María", "Ruiz"))
        ok(CategoryUseCases(db, Outbox(db.outbox()), clock, com.yourfinanceapp.app.categories.domain.DefaultCategoryNames { it }).setVisibility(groceries, false))
        assertEquals("Ana María Ruiz", warranties.list().single().store)
        assertEquals(before, everything())
    }

    @Test
    fun `AC-ACC-006-01 an account left out of the statistics leaves every total at once, and comes back`() = runBlocking {
        prepared()
        spend(wallet, 45_000_00)
        val before = everything()
        val stored = db.ledger().account(wallet)!!
        fun changed(excluded: Boolean) = com.yourfinanceapp.app.accounts.domain.AccountInput(id = wallet, name = stored.name, description = stored.description, type = AccountType.CASH, currency = "COP", color = stored.color,
            initialBalanceMinor = stored.initialBalanceMinor, excludedFromStatistics = excluded)
        ok(accounts.update(changed(true)))
        val out = everything()
        assertEquals(before["balances"], out["balances"])
        assertEquals(800_000_00L, out["overall"])
        assertEquals(mapOf("Food" to 0L), out["budgets"])
        assertEquals(0L, statistics.cashFlow(month).expensesMinor)
        ok(accounts.update(changed(false)))
        assertEquals(before, everything())
    }

    @Test
    fun `BR-ACC-004 what the account cannot pay changes nothing anywhere`() = runBlocking {
        prepared()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 600_000_00, accountId = card, categoryId = groceries, paymentMethod = PaymentMethod.CREDIT_CARD)))
        later()
        val before = everything()
        val payments = listOf(
            TransactionInput(type = TransactionType.TRANSFER, amountMinor = 500_000_00, sourceAccountId = wallet, destinationAccountId = card),
            TransactionInput(type = TransactionType.EXPENSE, amountMinor = 500_000_00, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH, warrantyMonths = 6, tagIds = listOf(weekly)),
        )
        payments.forEach { assertEquals("BR-ACC-004", rule(transactions.record(it)), it.type.code) }
        assertEquals(before, everything())
    }

    @Test
    fun `BR-DBT-018 the interest of a month is an income and the debt still owes the same`() = runBlocking {
        prepared()
        val loan = DebtInput(kind = DebtKind.LENT, counterpartyId = "cp-ana", accountId = wallet, amountMinor = 60_000_00, dueDate = null, monthlyRate = BigDecimal("2.5"))
        ok(debts.create(loan))
        val owed = everything()["debts"]
        thereAndBack("the interest of a month", "balances", "overall", "net worth", "cash flow", "latest") {
            ok(transactions.record(TransactionInput(type = TransactionType.INCOME, amountMinor = 1_500_00, accountId = wallet, categoryId = salary, paymentMethod = PaymentMethod.CASH, note = "Interest")))
                .also { assertEquals(owed, everything()["debts"]) }
        }
    }

    @Test
    fun `AC-CUR-007-01 AC-CUR-007-02 with another local currency every total is worth the same in it, and nothing recorded changes`() = runBlocking {
        prepared()
        ok(debts.create(DebtInput(kind = DebtKind.LENT, counterpartyId = "cp-ana", accountId = wallet, amountMinor = 60_000_00, dueDate = null)))
        db.currencies().upsertCurrencies(listOf(CurrencyEntity("USD", "$", "US dollar", "Dólar", hasRates = true, owned = true, isLocal = false)))
        db.currencies().upsertRates(listOf(ExchangeRateEntity("2026-03-01", "COP", "4000", "test")))
        val before = everything()
        val flow = statistics.cashFlow(month)
        val worth = statistics.netWorth()
        assertEquals(CurrencyChange.Done, CurrencyUseCases(db, FakeCommandApi(), CurrencyRefresher(db, CurrencyApi { null }), clock).makeLocal("USD"))
        val after = everything()
        listOf("balances", "pockets", "debts", "budgets", "goals", "latest", "warranties").forEach { assertEquals(before[it], after[it], it) }
        assertEquals((before["overall"] as Long) / 4000, after["overall"])
        assertEquals(flow.incomeMinor / 4000 to flow.expensesMinor / 4000, statistics.cashFlow(month).let { it.incomeMinor to it.expensesMinor })
        assertEquals(worth.assetsMinor / 4000 to worth.liabilitiesMinor / 4000, statistics.netWorth().let { it.assetsMinor to it.liabilitiesMinor })
    }

    @Test
    fun `AC-CAT-004-01 a category changed is counted by its new nature, and what was recorded stays in it`() = runBlocking {
        prepared()
        val categories = CategoryUseCases(db, Outbox(db.outbox()), clock, com.yourfinanceapp.app.categories.domain.DefaultCategoryNames { it })
        val pets = ok(categories.create("Pets", "cat_other_box", nature = "want", type = "expense"))
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 7_000_00, accountId = wallet, categoryId = pets, paymentMethod = PaymentMethod.CASH)))
        val before = everything()
        val natures = statistics.expensesByNature(month)
        ok(categories.update(pets, "Dogs", "must", "cat_other_box", type = "expense"))
        val moved = statistics.expensesByNature(month)
        assertEquals(7_000_00L, natures.getValue(com.yourfinanceapp.rules.statistics.Nature.WANT) - (moved[com.yourfinanceapp.rules.statistics.Nature.WANT] ?: 0))
        assertEquals(7_000_00L, moved.getValue(com.yourfinanceapp.rules.statistics.Nature.MUST) - (natures[com.yourfinanceapp.rules.statistics.Nature.MUST] ?: 0))
        // The small expenses say how much of them was wanted, and so they follow too; nothing else changes.
        val after = everything()
        assertEquals(7_000_00L to 0L, (before["small"] as SmallSpending).wantMinor to (after["small"] as SmallSpending).wantMinor)
        assertEquals(before - "small", after - "small")
    }
}
