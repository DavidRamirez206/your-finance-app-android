package com.yourfinanceapp.app.statistics

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.DebtEntity
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.core.db.OccurrenceEntity
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.core.db.PreferencesEntity
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.sharing.domain.MemberContributions
import com.yourfinanceapp.app.statistics.domain.StatisticsSource
import com.yourfinanceapp.app.statistics.domain.StatisticsUseCases
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.statistics.Band
import com.yourfinanceapp.rules.statistics.ComparisonView
import com.yourfinanceapp.rules.statistics.GaugeKind
import com.yourfinanceapp.rules.statistics.Nature
import com.yourfinanceapp.rules.time.PeriodOption
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Statistics on the device (FR-STA-004 to FR-STA-023): the user's own money, never what others recorded. */
class StatisticsTest : SharedThingsTest() {
    private val source by lazy { StatisticsSource(db, DeviceRates(db), clock) }
    private val statistics by lazy { StatisticsUseCases(source) }

    private lateinit var wallet: String
    private lateinit var house: String

    private fun record(type: TransactionType, amount: Long, account: String, category: String, method: PaymentMethod = PaymentMethod.CASH, vararg tags: String) = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = type, amountMinor = amount, accountId = account, categoryId = category, paymentMethod = method, tagIds = tags.toList())))
    }

    /** March 2026: Ana's own money, a joint account where Luis also spent, planned payments and debts. */
    private fun march() = runBlocking {
        me()
        wallet = account("Wallet", balance = 50_000_000)
        house = account("House", balance = 20_000_000)
        val card = visa()
        val hidden = ok(accounts.create(AccountInput(name = "Hidden", description = "x", type = AccountType.CASH, currency = "COP", color = "#2E7D32", initialBalanceMinor = 10_000_000, excludedFromStatistics = true)))
        val euros = account("Euros", balance = 999, currency = "EUR")
        record(TransactionType.INCOME, 300_000_000, wallet, salary, PaymentMethod.BANK_TRANSFER)
        record(TransactionType.EXPENSE, 40_000_000, wallet, groceries, PaymentMethod.CASH, tag("weekly"))
        record(TransactionType.EXPENSE, 10_000_000, wallet, restaurant)
        record(TransactionType.EXPENSE, 50_000_000, card, restaurant, PaymentMethod.CREDIT_CARD)
        // Left out: an account excluded from statistics, and a currency without a rate yet.
        record(TransactionType.EXPENSE, 1_000_000, hidden, groceries)
        record(TransactionType.EXPENSE, 100, euros, groceries)
        db.outbox().deleteAll()
        // What Luis recorded in the joint account "House" is in its history, never in Ana's spending (BR-ACC-023);
        // Ana's own expense in dollars came with the rate the server stored.
        feed.row(
            "transaction",
            """{"id":"t-luis","user_id":"u-luis","author_id":"u-luis","type":"expense","amount_minor":99000000,"currency":"COP","account_id":"$house","source_account_id":null,"destination_account_id":null,
               "category_id":"$groceries","note":null,"payment_method":"cash","group_id":null,"origin":"manual","recorded_at":"2026-03-09T11:00:00Z","recorded_zone":"America/Bogota","deleted":false,"access":"joint"}""",
        )
        feed.row(
            "transaction",
            """{"id":"t-usd","user_id":"me","author_id":"me","type":"expense","amount_minor":1000,"currency":"USD","account_id":null,"source_account_id":null,"destination_account_id":null,
               "category_id":null,"note":null,"payment_method":"cash","group_id":null,"origin":"manual","recorded_at":"2026-03-09T12:00:00Z","recorded_zone":"America/Bogota","deleted":false,"local_rate":"4000"}""",
        )
        download()
        fun planned(id: String, type: String, amount: Long, currency: String = "COP", category: String? = groceries) =
            PlannedPaymentEntity(id = id, type = type, name = id, categoryId = category, accountId = wallet, amountMinor = amount, currency = currency, paymentMethod = "cash", paymentDate = "2026-03-20")
        db.plans().upsertPayment(planned("p-rent", "expense", 15_000_000))
        db.plans().upsertPayment(planned("p-pay", "income", 5_000_000, category = salary))
        db.plans().upsertPayment(planned("p-eur", "expense", 7, "EUR"))
        db.plans().upsertPayment(planned("p-loan", "expense", 1, category = null))
        db.plans().upsertOccurrence(OccurrenceEntity("o-rent", "p-rent", "2026-03-20"))
        db.plans().upsertOccurrence(OccurrenceEntity("o-pay", "p-pay", "2026-03-25"))
        db.plans().upsertOccurrence(OccurrenceEntity("o-eur", "p-eur", "2026-03-21"))
        db.plans().upsertOccurrence(OccurrenceEntity("o-loan", "p-loan", "2026-03-22", principalMinor = 1_000_000, interestMinor = 200_000))
        db.plans().upsertOccurrence(OccurrenceEntity("o-lost", "p-none", "2026-03-22"))
        // An installment without interest, of a planned payment in a subcategory: it counts under its category.
        db.ledger().upsertCategory(CategoryEntity("cat-fruit", groceries, "expense", "Fruit", null, icon = "cat_food_groceries"))
        db.plans().upsertPayment(planned("p-fruit", "expense", 1, category = "cat-fruit"))
        db.plans().upsertOccurrence(OccurrenceEntity("o-fruit", "p-fruit", "2026-03-23", principalMinor = 300_000))
        fun debt(id: String, kind: String, amount: Long, due: String, currency: String = "COP") =
            DebtEntity(id, kind, "cp-1", wallet, currency, amount, amount, due, "active", null, 0)
        db.debts().upsert(debt("d-late", "lent", 5_000_000, "2026-03-01"))
        db.debts().upsert(debt("d-soon", "lent", 3_000_000, "2026-04-01"))
        db.debts().upsert(debt("d-owed", "borrowed", 2_000_000, "2026-04-01"))
        db.debts().upsert(debt("d-eur", "lent", 9, "2026-04-01", "EUR"))
    }

    @Test
    fun `AC-ACC-019-02 statistics count only the user's own transactions, and the joint account's balance`() = runBlocking {
        march()
        val flow = statistics.cashFlow(PeriodOption.THIS_MONTH)
        // Income 3,000,000.00; expenses 400,000 + 100,000 + 500,000 + 40,000 (10.00 USD at 4,000): Luis's 990,000.00 is not there.
        assertEquals(300_000_000L to 104_000_000L, flow.incomeMinor to flow.expensesMinor)
        assertEquals(196_000_000, flow.netMinor)
        // Wallet 3,000,000 + House 200,000 − card debt 500,000; the hidden account and the euros without a rate are out.
        assertEquals(270_000_000, statistics.overallBalance())
        assertEquals(setOf(wallet, house), statistics.balanceByAccount().filter { it.amountMinor > 0 }.map { it.key }.toSet())
        assertEquals(listOf("COP"), statistics.balanceByCurrency().map { it.currency })
    }

    @Test
    fun `FR-STA-004 the balance trend ends on today's overall balance and leaves out days to come`() = runBlocking {
        march()
        val trend = statistics.balanceTrend(PeriodOption.THIS_MONTH)
        val today = source.today()
        assertTrue(trend.all { !it.first.start.isAfter(today) })
        assertEquals(statistics.overallBalance(), trend.last().second)
        // Before the first transaction the wallet held only its initial balance.
        val before = source.accountsAt(today.minusDays(40))
        assertTrue(before.isEmpty() || before.none { it.id == wallet && it.balanceMinor != 50_000_000L })
    }

    @Test
    fun `FR-STA-013 spending by category, tag and nature`() = runBlocking {
        march()
        val byCategory = statistics.expensesByCategory(PeriodOption.THIS_MONTH).associate { it.key to it.amountMinor }
        assertEquals(mapOf(restaurant to 60_000_000L, groceries to 40_000_000L, null to 4_000_000L), byCategory)
        assertEquals(40_000_000, statistics.expensesByTag(PeriodOption.THIS_MONTH).single { it.key == "tag-weekly" }.amountMinor)
        val byNature = statistics.expensesByNature(PeriodOption.THIS_MONTH)
        assertEquals(60_000_000L to 40_000_000L, byNature[Nature.WANT] to byNature[Nature.NEED])
        val table = statistics.moneyFlowTable(PeriodOption.THIS_MONTH)
        assertEquals(1 to 4, table.income.count to table.expenses.count)
        assertEquals(300_000_000L to 104_000_000L, statistics.ledger(PeriodOption.THIS_MONTH).let { it.incomeMinor to it.expensesMinor })
        assertEquals(196_000_000, statistics.cashFlowTrend(PeriodOption.THIS_MONTH).sumOf { it.second.netMinor })
        // Nothing of today alone; the month runs from its first day (FR-STA-023).
        assertEquals(LocalDate.parse("2026-03-01") to LocalDate.parse("2026-03-31"), statistics.period(PeriodOption.THIS_MONTH).let { it.start to it.end })
        assertEquals(LocalDate.parse("2026-02-01"), statistics.comparison(PeriodOption.THIS_MONTH).previous.start)
    }

    @Test
    fun `FR-STA-009 the outlook counts what is planned and waits for a complete month to estimate`() = runBlocking {
        march()
        assertEquals(mapOf<String?, Long>(groceries to 15_300_000L, null to 1_200_000L), statistics.plannedByCategory(PeriodOption.NEXT_30_DAYS).associate { it.key to it.amountMinor })
        assertTrue(statistics.plannedTimeline(PeriodOption.NEXT_30_DAYS).map { it.id }.containsAll(listOf("o-rent", "o-loan")))
        val forecast = statistics.forecast(PeriodOption.NEXT_30_DAYS)
        assertEquals(listOf(320_000_000L, 16_500_000L, 5_000_000L), listOf(forecast.initialBalanceMinor, forecast.plannedExpensesMinor, forecast.plannedIncomeMinor))
        assertEquals(false, forecast.estimateAvailable)
        assertEquals(308_500_000, forecast.finalBalanceMinor)
    }

    @Test
    fun `AC-STA-007-03 what is planned in an account excluded from statistics does not count`() = runBlocking {
        me()
        val savings = account("Savings", AccountType.SAVINGS, 100_000_000)
        val company = visa()
        fun planned(id: String, account: String, amount: Long, plan: String? = null) =
            PlannedPaymentEntity(id = id, type = "expense", name = id, categoryId = groceries, accountId = account, amountMinor = amount, currency = "COP", paymentMethod = "cash", paymentDate = "2026-03-15", installmentPlanId = plan)
        db.plans().upsertPayment(planned("Electricity", savings, 12_000_000))
        db.plans().upsertOccurrence(OccurrenceEntity("o-light", "Electricity", "2026-03-15"))
        db.plans().upsertPayment(planned("Phone", company, 30_000_000, plan = "plan"))
        db.plans().upsertOccurrence(OccurrenceEntity("o-phone", "Phone", "2026-03-15", principalMinor = 28_000_000, interestMinor = 2_000_000))
        suspend fun figures() = listOf(
            statistics.plannedByCategory(PeriodOption.NEXT_30_DAYS).sumOf { it.amountMinor }, statistics.plannedTimeline(PeriodOption.NEXT_30_DAYS).sumOf { it.amountMinor },
            statistics.forecast(PeriodOption.NEXT_30_DAYS).plannedExpensesMinor, statistics.recurringDebtPayments(PeriodOption.THIS_MONTH).sumOf { it.second },
        )
        assertEquals(listOf(42_000_000L, 42_000_000L, 42_000_000L, 30_000_000L), figures())
        db.ledger().updateAccount(db.ledger().account(company)!!.copy(excludedFromStatistics = true))
        assertEquals(listOf(12_000_000L, 12_000_000L, 12_000_000L, 0L), figures())
    }

    @Test
    fun `AC-STA-022-10 the gauge of what is ahead is the forecast of the next 30 days`() = runBlocking {
        me()
        deviceNow = java.time.Instant.parse("2026-02-01T15:00:00Z")
        val savings = account("Savings", AccountType.SAVINGS, 140_000_000)
        record(TransactionType.INCOME, 30_000_000, savings, salary, PaymentMethod.BANK_TRANSFER)
        record(TransactionType.EXPENSE, 70_000_000, savings, groceries, PaymentMethod.BANK_TRANSFER)
        deviceNow = java.time.Instant.parse("2026-03-10T15:00:00Z")
        suspend fun plan(id: String, type: String, amount: Long, due: String) {
            db.plans().upsertPayment(PlannedPaymentEntity(id = id, type = type, name = id, categoryId = groceries, accountId = savings, amountMinor = amount, currency = "COP", paymentMethod = "cash", paymentDate = due))
            db.plans().upsertOccurrence(OccurrenceEntity("o-$id", id, due))
        }
        plan("late", "expense", 20_000_000, "2026-03-05")
        plan("rent", "expense", 60_000_000, "2026-03-20")
        plan("sale", "income", 50_000_000, "2026-03-15")
        // 1,000,000.00 + 500,000.00 planned + 300,000.00 usual, for 800,000.00 planned + 700,000.00 usual.
        val gauge = statistics.gauges().single { it.kind == GaugeKind.OUTLOOK }
        assertEquals(0, BigDecimal("1.2").compareTo(gauge.value))
        assertEquals(Band.GOOD, gauge.band)
        assertEquals(30_000_000L, statistics.forecast(PeriodOption.NEXT_30_DAYS).finalBalanceMinor)
        // Next month starts from what is expected at the end of this one.
        assertEquals(true to false, statistics.forecast(PeriodOption.NEXT_MONTH).initialExpected to statistics.forecast(PeriodOption.REST_OF_MONTH).initialExpected)
    }

    @Test
    fun `AC-STA-010-04 AC-STA-019-02 a month that has not ended counts the days gone by`() = runBlocking {
        me()
        fun at(day: String) { deviceNow = java.time.Instant.parse("${day}T15:00:00Z") }
        at("2026-02-01")
        val savings = account("Savings", AccountType.SAVINGS, 500_000_000)
        at("2026-02-03")
        record(TransactionType.EXPENSE, 20_000_000, savings, groceries, PaymentMethod.BANK_TRANSFER)
        at("2026-02-28")
        record(TransactionType.INCOME, 300_000_000, savings, salary, PaymentMethod.BANK_TRANSFER)
        at("2026-03-04")
        record(TransactionType.EXPENSE, 15_000_000, savings, groceries, PaymentMethod.BANK_TRANSFER)
        at("2026-03-05")
        assertEquals(-20_000_000L to true, statistics.cashFlowExtras(PeriodOption.THIS_MONTH).let { it.previousNetMinor to it.sameDays })
        assertEquals(3_000_000L, statistics.moneyFlowTable(PeriodOption.THIS_MONTH).expenses.averagePerDayMinor)
        // February ended: it is compared with the whole of January, and its average has its 28 days.
        assertEquals(0L to false, statistics.cashFlowExtras(PeriodOption.LAST_MONTH).let { it.previousNetMinor to it.sameDays })
        assertEquals(714_286L, statistics.moneyFlowTable(PeriodOption.LAST_MONTH).expenses.averagePerDayMinor)
    }

    @Test
    fun `AC-CUR-006-05 what has no rate yet is left out and named`() = runBlocking {
        me()
        account("Wallet", balance = 50_000_000)
        assertEquals(emptyList(), statistics.withoutRate())
        account("Euros", AccountType.SAVINGS, 10_000, "EUR")
        account("Yen", AccountType.SAVINGS, 0, "JPY")
        assertEquals(50_000_000L to 50_000_000L, statistics.netWorth().netMinor to statistics.available())
        // An empty account leaves nothing out.
        assertEquals(listOf("EUR"), statistics.withoutRate())
    }

    @Test
    fun `AC-STA-021-06 a card with something in favor of the user is among what they own`() = runBlocking {
        me()
        account("Savings", AccountType.SAVINGS, 50_000_000)
        val card = visa()
        db.ledger().updateAccount(db.ledger().account(card)!!.copy(balanceMinor = 10_000_000))
        assertEquals(60_000_000L to 0L, statistics.netWorth().let { it.assetsMinor to it.liabilitiesMinor })
        assertEquals(listOf(AccountType.SAVINGS to 50_000_000L, AccountType.CREDIT_CARD to 10_000_000L), statistics.assetsByType())
        assertEquals(statistics.netWorth().netMinor, statistics.balanceByAccount().sumOf { it.amountMinor })
    }

    @Test
    fun `FR-STA-021 net worth, credit and gauges`() = runBlocking {
        march()
        val worth = statistics.netWorth()
        // What the user lent is an asset; the card debt and what they borrowed, liabilities.
        assertEquals(328_000_000L to 52_000_000L, worth.assetsMinor to worth.liabilitiesMinor)
        assertEquals(0, BigDecimal("25").compareTo(statistics.creditUtilization()!!.percent))
        val gauges = statistics.gauges().associateBy { it.kind }
        assertEquals(GaugeKind.entries.toSet(), gauges.keys)
        // 50,000.00 overdue of 80,000.00 lent is 62.5 %.
        assertEquals(Band.LOW, gauges.getValue(GaugeKind.RECEIVABLES).band)
        assertEquals(false, gauges.getValue(GaugeKind.BALANCE).available)
        assertEquals(true, gauges.getValue(GaugeKind.CREDIT).available)
    }

    @Test
    fun `FR-STA-016 FR-STA-018 utilization by card and the recurring debt payments of the period`() = runBlocking {
        march()
        db.plans().upsertPayment(PlannedPaymentEntity(id = "p-inst", type = "expense", name = "Phone", categoryId = null, accountId = wallet, amountMinor = 1, currency = "COP", paymentMethod = "cash", paymentDate = "2026-03-28", installmentPlanId = "plan-1"))
        db.plans().upsertOccurrence(OccurrenceEntity("o-inst", "p-inst", "2026-03-28", principalMinor = 100_000, interestMinor = 20_000))
        // The card owes 500,000.00 of 2,000,000.00 at most: 25 %.
        val card = statistics.utilizationByCard(PeriodOption.THIS_MONTH).single()
        assertEquals("Visa", card.name)
        assertEquals(0, BigDecimal("25").compareTo(card.period.maximum))
        assertTrue(card.period.average <= card.period.maximum)
        // DEC-231: and what it owes now, of its whole limit.
        assertEquals(listOf(50_000_000L, 200_000_000L), listOf(card.debtMinor, card.limitMinor))
        assertEquals("COP", card.currency)
        assertEquals(0, BigDecimal("25").compareTo(card.now))
        assertEquals(listOf("Phone" to 120_000L), statistics.recurringDebtPayments(PeriodOption.THIS_MONTH))
    }

    @Test
    fun `FR-STA-012 FR-STA-021 comparison lines, net worth trend and assets`() = runBlocking {
        march()
        val lines = statistics.comparisonLines(PeriodOption.THIS_MONTH, ComparisonView.CASH_FLOW)
        // AC-STA-012-03: today is March 10, and the line of this month goes up to it.
        assertEquals(listOf(10, 28, 31), lines.map { it.size })
        assertEquals(196_000_000L, lines[0].last())
        assertEquals(statistics.netWorth().netMinor, statistics.netWorthTrend(PeriodOption.THIS_MONTH).last().second)
        val assets = statistics.assetsByType()
        assertEquals(assets.sortedByDescending { it.second }, assets)
        assertTrue(assets.all { !it.first.isDebt })
        assertTrue(statistics.liquidity()!! > BigDecimal.ZERO)
    }

    @Test
    fun `BR-SET-006 periods follow the month start day, and nothing is computed without a local currency`() = runBlocking {
        db.preferences().upsert(PreferencesEntity(monthStartDay = 15))
        assertEquals(LocalDate.parse("2026-02-15"), statistics.period(PeriodOption.THIS_MONTH).start)
        // Before the first download there is no local currency: every card is empty, never an error.
        assertEquals(0, statistics.overallBalance())
        assertEquals(0, statistics.cashFlow(PeriodOption.THIS_MONTH).netMinor)
        assertTrue(statistics.plannedTimeline(PeriodOption.NEXT_30_DAYS).isEmpty())
        assertEquals(0, statistics.netWorth().netMinor)
        assertNull(statistics.creditUtilization())
        assertEquals(0, statistics.forecast(PeriodOption.NEXT_30_DAYS).finalBalanceMinor)
        assertEquals(false, statistics.gauges().first { it.kind == GaugeKind.CREDIT }.available)
        assertEquals(1, source.monthStartDay().coerceAtMost(1))
    }

    @Test
    fun `BR-SHR-007 contributions are ready for anything that lives on a joint account`() = runBlocking {
        march()
        val contributions = MemberContributions(db)
        // Luis took 990,000.00 out of "House"; nobody transferred in.
        assertEquals(mapOf<String?, Long>("u-luis" to -99_000_000L), contributions.ofAccount(house))
        // A shared goal or a shared fixed expense counts only the movements that belong to it.
        assertEquals(emptyMap(), contributions.ofAccount(house) { it.note == "Rent" })
        assertEquals(emptyMap(), contributions.ofAccount(house, from = 0, until = 1))
    }
}
