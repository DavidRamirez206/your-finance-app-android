package com.yourfinanceapp.app.budgets

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.budgets.domain.BudgetInput
import com.yourfinanceapp.app.budgets.domain.BudgetUseCases
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.CurrencyEntity
import com.yourfinanceapp.app.core.db.ExchangeRateEntity
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.statistics.domain.StatisticsSource
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.budget.BudgetPeriod
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Budgets on the device (FR-BUD-001 to FR-BUD-005) and their progress from the user's own transactions. */
class BudgetsTest : SharedThingsTest() {
    private val rates by lazy { DeviceRates(db) }
    private val budgets by lazy { BudgetUseCases(db, Outbox(db.outbox()), clock, rates, StatisticsSource(db, rates, clock)) }

    private fun input(name: String = "Food", amount: Long = 80_000_000, vararg categories: String) =
        BudgetInput(" $name ", " Monthly ", BudgetPeriod.MONTHLY, amountMinor = amount, currency = "cop", categoryIds = categories.toList(), exceededAlert = true)

    private fun spend(account: String, amount: Long, category: String = groceries, vararg tags: String): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = account, categoryId = category, paymentMethod = PaymentMethod.CASH, tagIds = tags.toList())))
    }

    private fun types() = outbox().map { it.type }.filter { it.endsWith("Budget") }

    private fun spent(id: String) = runBlocking { budgets.status(id)!!.progress.spentMinor }

    @Test
    fun `AC-BUD-001-01 a monthly budget shows what was already spent in its scope this month`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 900_000_000)
        spend(wallet, 15_000_000)
        spend(wallet, 4_000_000, restaurant)
        val id = ok(budgets.create(input("Food", 80_000_000, groceries)))
        val status = budgets.status(id)!!
        assertEquals(15_000_000L to 80_000_000L, status.progress.spentMinor to status.progress.amountMinor)
        assertEquals(listOf("Food" to "Monthly"), budgets.observe().first().map { it.name to it.description })
        assertEquals(listOf("CreateBudget"), types())
        // AC-BUD-001-02: exactly weekly, monthly, yearly and one-time.
        assertEquals(listOf("weekly", "monthly", "yearly", "one_time"), budgets.periods.map { it.code })
    }

    @Test
    fun `AC-BUD-008-01 AC-BUD-008-02 a month that ended within the budget is an achievement, an exceeded one is not`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 900_000_000)
        val food = ok(budgets.create(input("Food", 40_000_000, groceries)))
        val fun_ = ok(budgets.create(input("Fun", 10_000_000, restaurant)))
        spend(wallet, 38_000_000)
        spend(wallet, 12_000_000, restaurant)
        assertNull(budgets.status(food)!!.kept)
        later(35L * 24 * 3600)
        val kept = budgets.status(food)!!.kept!!
        assertEquals(38_000_000L, kept.spentMinor)
        assertNull(budgets.status(fun_)!!.kept)
    }

    @Test
    fun `AC-BUD-008-03 a month that ended before the budget was created is no achievement of it`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 900_000_000)
        spend(wallet, 38_000_000)
        later(35L * 24 * 3600)
        val food = ok(budgets.create(input("Food", 40_000_000, groceries)))
        assertNull(budgets.status(food)!!.kept)
        // Changing it does not make it newer nor older.
        ok(budgets.update(food, input("Food", 45_000_000, groceries)))
        assertNull(budgets.status(food)!!.kept)
        spend(wallet, 10_000_000)
        later(35L * 24 * 3600)
        assertEquals(10_000_000L, budgets.status(food)!!.kept!!.spentMinor)
    }

    @Test
    fun `AC-BUD-001-03 a one-time budget ends on or after its start, and the data are checked`() = runBlocking {
        me()
        val once = input().copy(period = BudgetPeriod.ONE_TIME, startDate = LocalDate.parse("2026-06-10"), endDate = LocalDate.parse("2026-06-01"))
        assertEquals("BR-BUD-002", rule(budgets.create(once)))
        // AC-BUD-001-05: the amount is required.
        assertEquals("BR-BUD-001", rule(budgets.create(input(amount = 0))))
        assertEquals("BR-BUD-001", rule(budgets.create(input(name = ""))))
        assertEquals("BR-BUD-001", rule(budgets.create(input().copy(currency = "EUR"))))
        assertEquals("BR-XCT-008", rule(budgets.create(input("Food", 5, "c-none"))))
        assertEquals("BR-XCT-008", rule(budgets.create(input().copy(accountIds = listOf("a-none")))))
        assertEquals("BR-XCT-008", rule(budgets.create(input().copy(tagIds = listOf("t-none")))))
        val id = ok(budgets.create(once.copy(endDate = LocalDate.parse("2026-06-30"), description = " ")))
        assertEquals(listOf("2026-06-10", "2026-06-30", null), budgets.observe().first().single().let { listOf(it.startDate, it.endDate, it.description) })
        // The dates of a budget that is no longer one-time are not kept.
        ok(budgets.update(id, once.copy(period = BudgetPeriod.WEEKLY)))
        assertNull(budgets.observe().first().single().startDate)
    }

    @Test
    fun `AC-BUD-001-04 an expense counts only when it matches every filled dimension`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 900_000_000)
        val checking = account("Checking", balance = 900_000_000)
        db.ledger().upsertCategory(CategoryEntity("cat-fruit", groceries, "expense", "Fruit", null, icon = "cat_food_groceries"))
        val weekly = tag("weekly")
        val id = ok(budgets.create(input("Food", 80_000_000, groceries).copy(accountIds = listOf(wallet), tagIds = listOf(weekly))))
        spend(checking, 1_000, groceries, weekly)
        spend(wallet, 2_000, restaurant, weekly)
        spend(wallet, 4_000, groceries)
        assertEquals(0, spent(id))
        // A subcategory of a chosen category counts.
        spend(wallet, 8_000, "cat-fruit", weekly)
        spend(wallet, 16_000, groceries, weekly)
        assertEquals(24_000, spent(id))
    }

    @Test
    fun `AC-BUD-003-01 transfers, debts and excluded accounts never count`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 900_000_000)
        val other = account("Other")
        val hidden = ok(accounts.create(AccountInput(name = "Hidden", description = "x", type = AccountType.CASH, currency = "COP", color = "#2E7D32", initialBalanceMinor = 900_000_000, excludedFromStatistics = true)))
        val id = ok(budgets.create(input()))
        spend(wallet, 10_000_000)
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 50_000_000, sourceAccountId = wallet, destinationAccountId = other, paymentMethod = PaymentMethod.BANK_TRANSFER)))
        // AC-BUD-003-04: an account excluded from statistics.
        spend(hidden, 7_000_000)
        val deleted = spend(wallet, 3_000_000)
        later()
        ok(transactions.delete(deleted))
        assertEquals(10_000_000, spent(id))
    }

    @Test
    fun `AC-BUD-003-03 an expense in another currency counts at the rate of its date`() = runBlocking {
        me()
        db.currencies().upsertCurrencies(listOf(CurrencyEntity("USD", "US$", "US dollar", "Dólar", hasRates = true, owned = true, isLocal = false)))
        db.currencies().upsertRates(listOf(ExchangeRateEntity("2026-03-05", "COP", "4000", "test")))
        val dollars = account("Dollars", balance = 100_000, currency = "USD")
        val euros = account("Euros", balance = 100_000, currency = "EUR")
        val id = ok(budgets.create(input()))
        spend(dollars, 2_000)
        spend(euros, 9_000)
        // 20.00 USD at 4,000.00 adds 80,000 COP; the euros have no rate yet.
        assertEquals(8_000_000, spent(id))
    }

    @Test
    fun `AC-ACC-019-02 in a joint account only what the user recorded counts in their budget`() = runBlocking {
        me()
        val house = account("House", balance = 900_000_000)
        val id = ok(budgets.create(input()))
        // Ana's own 80,000.00 and Luis's 30,000.00, both "Groceries" from "House" in March.
        feed.row(
            "transaction",
            """{"id":"t-ana","user_id":"me","author_id":"me","type":"expense","amount_minor":8000000,"currency":"COP","account_id":"$house","source_account_id":null,"destination_account_id":null,
               "category_id":"$groceries","note":null,"payment_method":"cash","group_id":null,"origin":"manual","recorded_at":"2026-03-09T10:00:00Z","recorded_zone":"America/Bogota","deleted":false}""",
        )
        feed.row(
            "transaction",
            """{"id":"t-luis","user_id":"u-luis","author_id":"u-luis","type":"expense","amount_minor":3000000,"currency":"COP","account_id":"$house","source_account_id":null,"destination_account_id":null,
               "category_id":"$groceries","note":null,"payment_method":"cash","group_id":null,"origin":"manual","recorded_at":"2026-03-09T11:00:00Z","recorded_zone":"America/Bogota","deleted":false,"access":"joint"}""",
        )
        db.outbox().deleteAll()
        download()
        assertEquals(8_000_000, spent(id))
    }

    @Test
    fun `AC-BUD-001-06 declining the confirmation creates nothing`() = runBlocking {
        me()
        ok(budgets.checkCreate(input()))
        // AC-BUD-002-01: without budgets the list is empty, which the screens show as the welcome message.
        assertTrue(budgets.list().isEmpty())
        assertTrue(budgets.observe().first().isEmpty())
        assertTrue(types().isEmpty())
    }

    @Test
    fun `AC-BUD-002-02 exceeded budgets come first`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 900_000_000)
        spend(wallet, 6_000_000)
        ok(budgets.create(input("Food", 12_000_000)))
        ok(budgets.create(input("Fun", 5_000_000)))
        val listed = budgets.list()
        assertEquals(listOf("Fun", "Food"), listed.map { it.budget.name })
        // BR-BUD-006: 10 of 31 days gone with 60,000.00 spent projects 186,000.00.
        assertEquals(18_600_000L to true, listed.last().projection.let { it.projectedMinor to it.atRisk })
        // A one-time budget that already ended goes last, and one still running keeps its place.
        val once = input("Trip", 1_000_000).copy(period = BudgetPeriod.ONE_TIME, startDate = LocalDate.parse("2026-01-01"), endDate = LocalDate.parse("2026-01-31"))
        ok(budgets.create(once))
        ok(budgets.create(once.copy(name = "Easter", startDate = LocalDate.parse("2026-03-01"), endDate = LocalDate.parse("2026-04-10"))))
        assertEquals(listOf("Easter", "Fun", "Food", "Trip"), budgets.list().map { it.budget.name })
        assertEquals(0, budgets.list().last().progress.spentMinor)
    }

    @Test
    fun `AC-BUD-004-01 raising the amount ends the excess`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 900_000_000)
        spend(wallet, 90_000_000)
        val id = ok(budgets.create(input()))
        assertTrue(budgets.status(id)!!.progress.let { it.spentMinor > it.amountMinor })
        // AC-BUD-004-02: cancelling the edit changes nothing.
        ok(budgets.checkUpdate(id, input(amount = 100_000_000)))
        assertEquals(80_000_000, budgets.status(id)!!.progress.amountMinor)
        ok(budgets.update(id, input(amount = 100_000_000)))
        assertTrue(budgets.status(id)!!.progress.let { it.spentMinor < it.amountMinor })
        assertEquals(listOf("CreateBudget", "UpdateBudget"), types())
        assertEquals("BR-XCT-008", rule(budgets.update("b-none", input())))
        assertNull(budgets.status("b-none"))
    }

    @Test
    fun `AC-BUD-005-01 deleting a budget changes no transaction`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 900_000_000)
        val paid = spend(wallet, 1_000)
        val id = ok(budgets.create(input("Food", 5, groceries)))
        // AC-BUD-005-02: declined, it still exists.
        ok(budgets.checkDelete(id))
        assertEquals(1, budgets.observe().first().size)
        ok(budgets.delete(id))
        assertTrue(budgets.observe().first().isEmpty())
        assertEquals(false, db.ledger().transaction(paid)!!.deleted)
        assertEquals("BR-XCT-008", rule(budgets.delete(id)))
    }

    @Test
    fun `ADR-0002 budgets come from the change feed with their scope`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 900_000_000)
        val weekly = tag("weekly")
        spend(wallet, 5_000, groceries, weekly)
        spend(wallet, 7_000)
        feed.row("budget", """{"id":"b-1","user_id":"me","name":"Food","description":null,"period":"yearly","start_date":null,"end_date":null,"amount_minor":100,"currency":"COP ",
            "tendency_alert":true,"exceeded_alert":false,"category_ids":["$groceries"],"account_ids":["$wallet"],"tag_ids":["$weekly"]}""")
        download()
        assertEquals(5_000, spent("b-1"))
        // A row from an older server, without its scope lists, is an unscoped budget.
        feed.row("budget", """{"id":"b-2","user_id":"me","name":"All","description":null,"period":"monthly","start_date":null,"end_date":null,"amount_minor":100,"currency":"COP",
            "tendency_alert":false,"exceeded_alert":false}""")
        download()
        assertEquals(12_000, spent("b-2"))
        feed.gone("budget", "b-2")
        feed.gone("budget", "b-1")
        download()
        assertTrue(budgets.observe().first().isEmpty())
        assertTrue(db.planning().scope("b-1", "tag").isEmpty())
    }
}
