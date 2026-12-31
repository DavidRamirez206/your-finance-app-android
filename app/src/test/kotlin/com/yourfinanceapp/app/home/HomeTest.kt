package com.yourfinanceapp.app.home

import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.core.db.OccurrenceEntity
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.home.domain.HomeUseCases
import com.yourfinanceapp.app.statistics.domain.StatisticsSource
import com.yourfinanceapp.app.statistics.domain.StatisticsUseCases
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.home.CardKind
import com.yourfinanceapp.rules.home.FixedCard
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.time.PeriodOption
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The home on the device (FR-HOM-002 to FR-HOM-014); the device clock starts on 2026-03-10 in Bogotá. */
class HomeTest : SharedThingsTest() {
    private val source by lazy { StatisticsSource(db, DeviceRates(db), clock) }
    private val statistics by lazy { StatisticsUseCases(source) }
    private val home by lazy { HomeUseCases(db, com.yourfinanceapp.app.core.sync.Outbox(db.outbox()), clock, source, statistics) }

    private fun sent(type: String) = runBlocking { db.outbox().all().filter { it.type == type }.map { Json.parseToJsonElement(it.payload).jsonObject } }

    private fun profile(vararg extra: Pair<String, String>) {
        val fields = mapOf(
            "\"id\"" to "\"me\"", "\"language\"" to "\"en\"", "\"theme\"" to "\"neutral\"", "\"appearance_mode\"" to "\"automatic\"", "\"hide_amounts\"" to "false",
            "\"number_format\"" to "\"dot_comma\"", "\"month_start_day\"" to "1", "\"email_opt_out\"" to "false",
        ) + extra.map { "\"${it.first}\"" to it.second }
        feed.row("app_user", fields.entries.joinToString(",", "{", "}") { "${it.key}:${it.value}" })
    }

    private fun spend(account: String, amount: Long, category: String = restaurant): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = account, categoryId = category, paymentMethod = PaymentMethod.CASH)))
    }

    @Test
    fun `AC-HOM-002-01 gauges, accounts, then the default cards`() = runBlocking {
        me()
        val view = home.view()
        assertEquals(listOf(FixedCard.GAUGES, FixedCard.ACCOUNTS), view.fixed)
        // AC-HOM-003-01, AC-HOM-009-02: before any download, the defaults and this month.
        assertEquals(listOf(CardKind.SPENDING_BREAKDOWN, CardKind.LATEST_TRANSACTIONS, CardKind.UPCOMING_PLANNED_PAYMENTS), view.cards)
        assertEquals(PeriodOption.THIS_MONTH, home.period(CardKind.SPENDING_BREAKDOWN))
    }

    @Test
    fun `AC-HOM-004-01 a statistics card is added last and offers removal`() = runBlocking {
        me()
        assertEquals(CardKind.CREDIT_UTILIZATION, ok(home.add(CardKind.CREDIT_UTILIZATION)).last())
        assertEquals(listOf("spending_breakdown", "latest_transactions", "upcoming_planned_payments", "credit_utilization"), sent("SetHomeCards").last()["cards"]!!.jsonArray.map { it.jsonPrimitive.content })
        // AC-HOM-004-02: on the home it offers only removal, and adding it again is refused.
        assertTrue(home.catalog().single { it.kind == CardKind.CREDIT_UTILIZATION }.onHome)
        assertEquals(false, home.catalog().single { it.kind == CardKind.ASSETS }.onHome)
        assertEquals("BR-HOM-004", rule(home.add(CardKind.CREDIT_UTILIZATION)))
    }

    @Test
    fun `AC-HOM-005-01 a removed card leaves the home`() = runBlocking {
        me()
        ok(home.remove(CardKind.LATEST_TRANSACTIONS))
        assertEquals(listOf(CardKind.SPENDING_BREAKDOWN, CardKind.UPCOMING_PLANNED_PAYMENTS), home.view().cards)
    }

    @Test
    fun `AC-HOM-006-01 the order is stored and comes from another device`() = runBlocking {
        me()
        ok(home.move(CardKind.UPCOMING_PLANNED_PAYMENTS, 0))
        assertEquals(CardKind.UPCOMING_PLANNED_PAYMENTS, home.view().cards.first())
        // While the change waits, a download keeps it; once uploaded, the server's layout is the one shown.
        profile("home_cards" to "[\"cash_flow\",\"assets\"]", "home_accounts" to "[]", "card_periods" to "{\"cash_flow\":\"last_6_months\"}")
        download()
        assertEquals(CardKind.UPCOMING_PLANNED_PAYMENTS, home.view().cards.first())
        db.outbox().deleteAll()
        profile("home_cards" to "[\"cash_flow\",\"assets\"]", "home_accounts" to "[]", "card_periods" to "{\"cash_flow\":\"last_6_months\"}")
        download()
        assertEquals(listOf(CardKind.CASH_FLOW, CardKind.ASSETS), home.view().cards)
        // AC-HOM-012-02: the period chosen on another device.
        assertEquals(PeriodOption.LAST_6_MONTHS, home.period(CardKind.CASH_FLOW))
    }

    @Test
    fun `AC-HOM-007-01 without a choice the three newest accounts, AC-HOM-007-02 none without accounts`() = runBlocking {
        me()
        assertEquals(emptyList(), home.shownAccounts())
        listOf("A", "B", "C", "D").forEach { later(); account(it) }
        assertEquals(listOf("D", "C", "B"), home.shownAccounts().map { it.name })
    }

    @Test
    fun `AC-HOM-008-01 a fourth account is refused and AC-HOM-008-02 the last one stays`() = runBlocking {
        me()
        val (a, b, c, d) = listOf("A", "B", "C", "D").map { later(); account(it) }
        assertEquals("BR-HOM-001", rule(home.selectAccount(a)))
        ok(home.deselectAccount(d))
        ok(home.deselectAccount(b))
        assertEquals(listOf("C"), home.shownAccounts().map { it.name })
        assertEquals("BR-HOM-001", rule(home.deselectAccount(c)))
        ok(home.selectAccount(a))
        // AC-HOM-008-03: the selection goes to the server for the other devices.
        assertEquals(listOf(c, a), sent("SetHomeAccounts").last()["accountIds"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("C", "A"), home.shownAccounts().map { it.name })
        // AC-HOM-008-04: a deleted account leaves the card.
        ok(accounts.delete(c))
        assertEquals(listOf("A"), home.shownAccounts().map { it.name })
    }

    @Test
    fun `AC-HOM-009-01 the spending breakdown is the one of statistics`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 900_000_000)
        spend(wallet, 150_000_000, groceries)
        spend(wallet, 24_000_000)
        assertEquals(statistics.expensesByCategory(PeriodOption.THIS_MONTH), home.spendingBreakdown())
        assertEquals(174_000_000, home.spendingBreakdown().sumOf { it.amountMinor })
        // AC-HOM-012-02: a period chosen is kept and sent; one the card does not offer is refused.
        ok(home.setPeriod(CardKind.SPENDING_BREAKDOWN, PeriodOption.LAST_1_YEAR))
        assertEquals(PeriodOption.LAST_1_YEAR, home.period(CardKind.SPENDING_BREAKDOWN))
        assertEquals("last_1_year", sent("SetCardPeriod").last()["period"]!!.jsonPrimitive.content)
        assertEquals("BR-HOM-002", rule(home.setPeriod(CardKind.LATEST_TRANSACTIONS, PeriodOption.THIS_MONTH)))
        // AC-STA-023-02: the period stays with the card off the home.
        ok(home.remove(CardKind.SPENDING_BREAKDOWN))
        assertEquals(PeriodOption.LAST_1_YEAR, home.period(CardKind.SPENDING_BREAKDOWN))
    }

    @Test
    fun `AC-HOM-010-01 the five newest, and AC-HOM-010-02 a deleted one leaves`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 900_000_000)
        val ids = (1..8).map { spend(wallet, it * 100L) }
        assertEquals(ids.takeLast(5).reversed(), home.latestTransactions().map { it.id })
        later()
        ok(transactions.delete(ids.last()))
        assertEquals(ids.dropLast(1).takeLast(5).reversed(), home.latestTransactions().map { it.id })
    }

    @Test
    fun `AC-HOM-011-01 only what is due within the card's period`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 900_000_000)
        db.plans().upsertPayment(PlannedPaymentEntity(id = "p-1", type = "expense", name = "Rent", categoryId = groceries, accountId = wallet, amountMinor = 100, currency = "COP", paymentMethod = "cash", paymentDate = "2026-03-15"))
        db.plans().upsertOccurrence(OccurrenceEntity("o-march", "p-1", "2026-03-15"))
        db.plans().upsertOccurrence(OccurrenceEntity("o-april", "p-1", "2026-04-01"))
        assertEquals(listOf("o-march"), home.upcomingPlannedPayments().map { it.id })
        ok(home.setPeriod(CardKind.UPCOMING_PLANNED_PAYMENTS, PeriodOption.LAST_30_DAYS))
        assertEquals(listOf("o-march", "o-april"), home.upcomingPlannedPayments().map { it.id })
        // AC-HOM-011-03: what is overdue still has to be paid, so it goes first; once it is paid or skipped, it leaves.
        db.plans().upsertOccurrence(OccurrenceEntity("o-past", "p-1", "2026-03-02"))
        db.plans().upsertOccurrence(OccurrenceEntity("o-paid", "p-1", "2026-03-01", state = "confirmed"))
        assertEquals(listOf("o-past", "o-march", "o-april"), home.upcomingPlannedPayments().map { it.id })
    }

    @Test
    fun `AC-HOM-014-01 the gauges are those of statistics`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 900_000_000)
        spend(wallet, 1_000)
        assertEquals(statistics.gauges(), home.gauges())
        assertEquals(7, home.gauges().size)
    }

    @Test
    fun `AC-STA-022-09 without income the payables gauge and the ratio card say no income yet`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 900_000_000)
        spend(wallet, 1_000)
        val ratio = home.debtToIncome()
        assertTrue(ratio.noIncome)
        assertEquals(false, home.gauges().single { it.kind == com.yourfinanceapp.rules.statistics.GaugeKind.PAYABLES }.available)
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals("No income yet", context.getString(com.yourfinanceapp.app.R.string.sta_no_income_yet))
    }

    @Test
    fun `AC-STA-022-07 payables use the last complete month on the device`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 900_000_000)
        val loan = "cat-loan-interest"
        db.ledger().upsertCategory(com.yourfinanceapp.app.core.db.CategoryEntity(loan, null, "expense", null, "financial_expenses_loans_interest", "must", "cat_finance_loan_interest"))
        db.plans().upsertPayment(PlannedPaymentEntity(id = "p-loan", type = "expense", name = "Loan", categoryId = loan, accountId = wallet, amountMinor = 1_000_000, currency = "COP", paymentMethod = "cash", paymentDate = "2026-02-05", frequency = "recurring"))
        db.plans().upsertPayment(PlannedPaymentEntity(id = "p-gym", type = "expense", name = "Gym", categoryId = groceries, accountId = wallet, amountMinor = 9_000_000, currency = "COP", paymentMethod = "cash", paymentDate = "2026-02-05", frequency = "recurring"))
        db.plans().upsertOccurrence(OccurrenceEntity("o-feb", "p-loan", "2026-02-05"))
        db.plans().upsertOccurrence(OccurrenceEntity("o-skip", "p-loan", "2026-02-20", state = "skipped"))
        db.plans().upsertOccurrence(OccurrenceEntity("o-gym", "p-gym", "2026-02-05"))
        // History since January, so February is a complete month; its income came on 10 February.
        deviceNow = java.time.Instant.parse("2026-01-30T15:00:00Z")
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 100, accountId = wallet, categoryId = restaurant, paymentMethod = PaymentMethod.CASH)))
        deviceNow = java.time.Instant.parse("2026-02-10T15:00:00Z")
        ok(transactions.record(TransactionInput(type = TransactionType.INCOME, amountMinor = 5_000_000, accountId = wallet, categoryId = salary, paymentMethod = PaymentMethod.BANK_TRANSFER)))
        deviceNow = java.time.Instant.parse("2026-03-10T15:00:00Z")
        val ratio = home.debtToIncome()
        assertEquals("2026-02-01", ratio.period.start.toString())
        assertEquals(1_000_000, ratio.paymentsMinor)
        assertEquals(0, java.math.BigDecimal(20).compareTo(ratio.percent))
    }

    @Test
    fun `BR-STA-007 recurring debt payments are installments and loan interest, never skipped ones or other payments`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 900_000_000)
        val loan = "cat-loan-interest"
        db.ledger().upsertCategory(com.yourfinanceapp.app.core.db.CategoryEntity(loan, null, "expense", null, "financial_expenses_loans_interest", "must", "cat_finance_loan_interest"))
        fun plan(id: String, category: String?, frequency: String = "recurring", plan: String? = null, currency: String = "COP") =
            PlannedPaymentEntity(id = id, type = "expense", name = id, categoryId = category, accountId = wallet, amountMinor = 1_000, currency = currency, paymentMethod = "cash", paymentDate = "2026-03-05", frequency = frequency, installmentPlanId = plan)
        db.plans().upsertPayment(plan("p-loan", loan))
        db.plans().upsertPayment(plan("p-once", loan, frequency = "one_time"))
        db.plans().upsertPayment(plan("p-none", null))
        db.plans().upsertPayment(plan("p-card", null, frequency = "one_time", plan = "plan-visa"))
        db.plans().upsertPayment(plan("p-euro", loan, currency = "EUR"))
        db.plans().upsertOccurrence(OccurrenceEntity("o-loan", "p-loan", "2026-03-05"))
        db.plans().upsertOccurrence(OccurrenceEntity("o-skip", "p-loan", "2026-03-06", state = "skipped"))
        db.plans().upsertOccurrence(OccurrenceEntity("o-once", "p-once", "2026-03-05"))
        db.plans().upsertOccurrence(OccurrenceEntity("o-none", "p-none", "2026-03-05"))
        db.plans().upsertOccurrence(OccurrenceEntity("o-card", "p-card", "2026-03-05", principalMinor = 400, interestMinor = 24))
        db.plans().upsertOccurrence(OccurrenceEntity("o-euro", "p-euro", "2026-03-05"))
        db.plans().upsertOccurrence(OccurrenceEntity("o-orphan", "p-gone", "2026-03-05"))
        // The euros have no rate yet: left out until one arrives.
        assertEquals(listOf("p-loan" to 1_000L, "plan-visa" to 424L), source.debtPayments().map { it.groupId to it.amountMinor })
    }

    @Test
    fun `BR-HOM-006 a profile without layout fields keeps the stored layout, and unreadable periods are ignored`() = runBlocking {
        me()
        profile("home_cards" to "[\"assets\"]")
        download()
        assertEquals(listOf(CardKind.ASSETS), home.view().cards)
        assertEquals(emptyList(), home.shownAccounts())
        assertEquals(PeriodOption.LAST_1_YEAR, home.period(CardKind.ASSETS))
        profile()
        download()
        assertEquals(listOf(CardKind.ASSETS), home.view().cards)
        db.home().upsert(com.yourfinanceapp.app.core.db.HomeLayoutEntity(cards = "assets,weather", periods = "assets=last_5_years,broken,weather=today,cash_flow=forever"))
        assertEquals(listOf(CardKind.ASSETS), home.view().cards)
        assertEquals(PeriodOption.LAST_5_YEARS, home.period(CardKind.ASSETS))
        assertEquals(PeriodOption.THIS_MONTH, home.period(CardKind.CASH_FLOW))
    }
}
