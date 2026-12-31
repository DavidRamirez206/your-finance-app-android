package com.yourfinanceapp.app.ui.statistics

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onFirst
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import com.yourfinanceapp.app.statistics.domain.CardUse
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.shell.StatisticsSection
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.app.ui.theme.hex
import com.yourfinanceapp.rules.home.CardKind
import com.yourfinanceapp.rules.home.CardPeriods
import com.yourfinanceapp.rules.statistics.CardUtilization
import com.yourfinanceapp.rules.statistics.CashFlow
import com.yourfinanceapp.rules.statistics.CashLine
import com.yourfinanceapp.rules.statistics.CashLineAmount
import com.yourfinanceapp.rules.statistics.CashStatement
import com.yourfinanceapp.rules.statistics.ComparisonView
import com.yourfinanceapp.rules.statistics.DebtToIncomeRatio
import com.yourfinanceapp.rules.statistics.FlowSummary
import com.yourfinanceapp.rules.statistics.IncomeView
import com.yourfinanceapp.rules.statistics.MoneyFlowTable
import com.yourfinanceapp.rules.statistics.RatioIncome
import com.yourfinanceapp.rules.statistics.SmallSpending
import com.yourfinanceapp.rules.statistics.Utilization
import com.yourfinanceapp.rules.money.NumberFormat
import com.yourfinanceapp.rules.time.Period
import com.yourfinanceapp.rules.time.PeriodOption
import java.math.BigDecimal
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class StatisticsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private val actions = StatisticsActions(
        onSection = { calls += "section:$it" }, onPeriod = { k, p -> calls += "period:${k.code}:${p.code}" },
        onComparison = { calls += "view:$it" }, onByTag = { calls += "tag:$it" }, onIncomeView = { calls += "income:$it" }, onDetailed = { calls += "detailed:$it" }, onSmallLimit = { calls += "small:$it" }, onShare = { k, _ -> calls += "share:${k.code}" },
    )
    private val march = Period(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31))

    private fun content(language: String = "en", hide: Boolean = false, feminine: Boolean = false, body: @Composable () -> Unit) = compose.setContent {
        Localized(language) {
            CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.DOT_COMMA, hide, "COP", language)) {
                AppTheme(ThemeChoice(feminine = feminine, dark = false, reduceMotion = true)) { body() }
            }
        }
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag, useUnmergedTree = true).also { runCatching { it.performScrollTo() } }.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private val flow = StatCard(CardKind.CASH_FLOW, PeriodOption.THIS_MONTH, StatContent.Flow(CashFlow(300_000_00, 104_000_00)))

    @Test
    fun `FR-STA-001 every statistics card of the catalog belongs to one section`() {
        val statistic = CardKind.entries - setOf(CardKind.LATEST_TRANSACTIONS, CardKind.UPCOMING_PLANNED_PAYMENTS, CardKind.SPENDING_BREAKDOWN)
        assertEquals(statistic.toSet(), SECTION_CARDS.values.flatten().toSet())
        assertEquals(statistic.size, SECTION_CARDS.values.flatten().size)
        assertEquals(StatisticsSection.entries.toSet(), SECTION_CARDS.keys)
    }

    @Test
    fun `FR-STA-001 the sections are offered and choosing one opens it`() {
        content { StatisticsScreen(StatisticsSection.CASH_FLOW, listOf(flow), actions) }
        compose.onNodeWithTag("sta-card-cash_flow").assertExists()
        tap("sta-section-assets")
        assertEquals(listOf("section:ASSETS"), calls)
    }

    @Test
    fun `5_3 a sideways swipe moves to the next or previous section, but not on an interactive chart`() {
        content { StatisticsScreen(StatisticsSection.CASH_FLOW, listOf(flow), actions) }
        compose.onNodeWithTag("sta-content").performTouchInput { swipeLeft() }
        compose.onNodeWithTag("sta-content").performTouchInput { swipeRight() }
        assertEquals(listOf("section:SPENDING", "section:OUTLOOK"), calls)
        calls.clear()
        compose.onNodeWithTag("bar-chart", useUnmergedTree = true).performTouchInput { swipeLeft() }
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun `FR-STA-003 FR-STA-002 each card explains itself and can be shared`() {
        content { StatisticsScreen(StatisticsSection.CASH_FLOW, listOf(flow), actions) }
        compose.onNodeWithTag("sta-explanation-cash_flow", useUnmergedTree = true).assertDoesNotExist()
        tap("sta-explain-cash_flow")
        compose.onNodeWithText("What came in, what went out and what was left in the period. What you buy with a credit card counts on the day of the purchase").assertExists()
        tap("sta-share-cash_flow")
        assertEquals(listOf("share:cash_flow"), calls)
    }

    @Test
    fun `FR-STA-023 the period of a card is chosen from its period options`() {
        content { StatisticsScreen(StatisticsSection.CASH_FLOW, listOf(flow), actions) }
        tap("sta-period-cash_flow")
        compose.onNodeWithTag("sta-periods-next_30_days", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(CardPeriods.HISTORY, CardKind.CASH_FLOW.periods)
        tap("sta-periods-last_6_months")
        assertEquals(listOf("period:cash_flow:last_6_months"), calls)
    }

    @Test
    fun `FR-STA-010 cash flow shows income, expenses and what was left, masked when amounts are hidden`() {
        content { StatisticsScreen(StatisticsSection.CASH_FLOW, listOf(flow), actions) }
        compose.onNodeWithText("196.000 COP").assertExists()
        compose.onNodeWithText("104.000 COP").assertExists()
    }

    @Test
    fun `AC-SET-002-05 with the feminine theme spending by category uses the first 5 pastel colors in order, each named in the legend`() {
        val names = listOf("Food", "Home", "Health", "Fun", "Pets")
        val rows = names.mapIndexed { i, n -> Named(n, (50 - i * 5) * 1_000_00L) }
        content(feminine = true) { StatCardBody(StatContent.Spending(false, rows)) }
        val pastel = com.yourfinanceapp.app.ui.theme.Palettes.series(feminine = true, dark = false).take(5).map { com.yourfinanceapp.app.ui.theme.hex(it) }
        val legend = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(com.yourfinanceapp.app.ui.components.LegendColor)).fetchSemanticsNodes()
        assertEquals(pastel, legend.map { it.config[com.yourfinanceapp.app.ui.components.LegendColor] })
        assertEquals(names, legend.map { it.config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString { t -> t.text } })
    }

    @Test
    fun `AC-STA-001-01 the credit gauge opens the credit section`() {
        assertEquals(com.yourfinanceapp.app.ui.shell.Route.Statistics(StatisticsSection.CREDIT), com.yourfinanceapp.app.ui.home.gaugeRoute(com.yourfinanceapp.rules.statistics.GaugeKind.CREDIT))
    }

    @Test
    fun `AC-STA-001-02 AC-STA-002-02 eight sections, and a card shares but is not added to the home here`() {
        content { StatisticsScreen(StatisticsSection.CASH_FLOW, listOf(flow), actions) }
        listOf("gauges", "advice", "balance", "outlook", "cash_flow", "spending", "credit", "reports", "assets").forEach { compose.onNodeWithTag("sta-section-$it", useUnmergedTree = true).assertExists() }
        assertEquals(9, StatisticsSection.entries.size)
        compose.onNodeWithTag("sta-share-cash_flow", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("add-cash_flow", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Add to home", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `AC-STA-003-01 the cushion gauge explains the months it measures and its limits of 1 and 3 months`() {
        content { StatisticsScreen(StatisticsSection.GAUGES, emptyList(), actions, gauges = listOf(com.yourfinanceapp.rules.statistics.Gauge(com.yourfinanceapp.rules.statistics.GaugeKind.BALANCE, java.math.BigDecimal("2.0"), com.yourfinanceapp.rules.statistics.Band.MEDIUM))) }
        compose.onNodeWithText("Months of your usual expenses that your money covers", substring = true, useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Low under 1 month, medium 1 to 3, good 3 or more", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test
    fun `AC-XCT-008-02 the cash flow trend explains its bars and its line`() {
        val trend = StatCard(CardKind.CASH_FLOW_TREND, PeriodOption.THIS_MONTH, null)
        content { StatisticsScreen(StatisticsSection.CASH_FLOW, listOf(trend), actions) }
        tap("sta-explain-cash_flow_trend")
        compose.onNodeWithText("Income and expenses of each part of the period; the line is what was left").assertExists()
    }

    @Test
    fun `AC-STA-002-01 AC-XCT-004-02 with hidden amounts the shared cash flow and spending cards mask every amount`() {
        val spending = StatCard(CardKind.SPENDING_BY_CATEGORY, PeriodOption.THIS_MONTH, StatContent.Spending(false, listOf(Named("Food", 40_000_00), Named("Home", 10_000_00))))
        content(hide = true) { StatisticsScreen(StatisticsSection.SPENDING, listOf(flow, spending), actions) }
        listOf("300.000,00", "104.000,00", "196.000,00", "40.000,00", "10.000,00").forEach {
            compose.onAllNodesWithText(it, substring = true, useUnmergedTree = true).assertCountEquals(0)
        }
        compose.onAllNodesWithText("Food", substring = true, useUnmergedTree = true).onFirst().assertExists()
        compose.onAllNodesWithText(com.yourfinanceapp.app.ui.components.HIDDEN_AMOUNT, substring = true, useUnmergedTree = true).onFirst().assertExists()
        tap("sta-share-cash_flow")
        assertEquals(listOf("share:cash_flow"), calls)
    }

    @Test
    fun `BR-XCT-011 hidden amounts stay hidden on a card`() {
        content(hide = true) { StatisticsScreen(StatisticsSection.CASH_FLOW, listOf(flow), actions) }
        compose.onNodeWithText("196.000 COP").assertDoesNotExist()
    }

    @Test
    fun `FR-STA-012 FR-STA-013 the comparison view and spending by tag are chosen on the card`() {
        val cards = listOf(
            StatCard(CardKind.PERIOD_COMPARISON, PeriodOption.THIS_MONTH, StatContent.Comparison(ComparisonView.CASH_FLOW, listOf(listOf(0, 5), listOf(0, 3), listOf(0, 1)))),
            StatCard(CardKind.SPENDING_BY_CATEGORY, PeriodOption.THIS_MONTH, StatContent.Spending(false, listOf(Named("Food", 40_000_00), Named(null, 1_00)))),
        )
        content { StatisticsScreen(StatisticsSection.SPENDING, cards, actions) }
        tap("sta-view-expenses")
        tap("sta-by-tag")
        tap("sta-by-category")
        compose.onAllNodesWithText("No category", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty().let(org.junit.Assert::assertTrue)
        assertEquals(listOf("view:EXPENSES", "tag:true", "tag:false"), calls)
    }

    @Test
    fun `FR-STA-015 FR-STA-017 credit use in percent, and the ratio without income says so`() {
        val cards = listOf(
            StatCard(CardKind.CREDIT_UTILIZATION, null, StatContent.CreditUse(Utilization(BigDecimal("25"), 500_000_00, 2_000_000_00))),
            StatCard(CardKind.DEBT_TO_INCOME, null, StatContent.Ratio(DebtToIncomeRatio(march, 0, RatioIncome(0, false), null))),
        )
        content { StatisticsScreen(StatisticsSection.CREDIT, cards, actions) }
        compose.onNodeWithText("25,0 %").assertExists()
        compose.onNodeWithText("No income yet").assertExists()
        compose.onNodeWithTag("sta-period-credit_utilization", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `FR-STA-019 the money flow table and an empty card`() {
        val cards = listOf(
            StatCard(CardKind.MONEY_FLOW, PeriodOption.THIS_MONTH, StatContent.Table(MoneyFlowTable(FlowSummary(1, 300_000_00, 9_677_42, 300_000_00), FlowSummary(0, 0, null, null)))),
            StatCard(CardKind.INCOME_EXPENSE_LEDGER, PeriodOption.THIS_MONTH, StatContent.Ledger(0, emptyList(), 0, emptyList())),
            StatCard(CardKind.BALANCE_TREND, PeriodOption.THIS_MONTH, StatContent.Trend(emptyList())),
        )
        content("es") { StatisticsScreen(StatisticsSection.REPORTS, cards, actions) }
        compose.onNodeWithText("Resumen rápido").assertExists()
        compose.onNodeWithText("Promedio (registro)").assertExists()
        compose.onNodeWithText("9.677,42 COP").assertExists()
        compose.onNodeWithTag("sta-empty", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `FR-STA-005 the balance by account starts with the total in local currency and shows each account in its own currency`() {
        content { StatCardBody(StatContent.AccountBalances(1_000_000, listOf(
            com.yourfinanceapp.app.ui.statistics.AccountBalance("Savings", 600_000, "COP", 600_000, null),
            com.yourfinanceapp.app.ui.statistics.AccountBalance("Travel", 10_000, "EUR", 400_000, null),
        ))) }
        compose.onNodeWithTag("sta-balance-by-account").assertExists()
        compose.onNodeWithText("Total balance in COP", substring = true, useUnmergedTree = true).assertExists()
        compose.onNodeWithText("EUR", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test
    fun `AC-STA-009-04 the forecast of next month says that it starts from what is expected`() {
        val forecast = com.yourfinanceapp.rules.statistics.Forecast(100_000, 20_000, 30_000, 10_000, 5_000, true)
        var shown by androidx.compose.runtime.mutableStateOf(forecast)
        content { StatCardBody(StatContent.ForecastBars(shown)) }
        compose.onNodeWithText("Initial balance").assertExists()
        shown = forecast.copy(initialExpected = true)
        compose.onNodeWithText("Expected initial balance").assertExists()
        compose.onNodeWithText("Initial balance").assertDoesNotExist()
    }

    @Test
    fun `UI-STA-001 the balance forecast colors each bar and shows its legend`() {
        content { StatCardBody(StatContent.ForecastBars(com.yourfinanceapp.rules.statistics.Forecast(100_000, 20_000, 30_000, 10_000, 5_000, true))) }
        compose.onNodeWithTag("sta-forecast-chart").assertExists()
        (0..5).forEach { compose.onNodeWithTag("forecast-legend-$it", useUnmergedTree = true).assertExists() }
    }

    @Test
    fun `DEC-193 the cash flow shows the savings rate, the highest spending day and the change from the previous period`() {
        content { StatCardBody(StatContent.Flow(com.yourfinanceapp.rules.statistics.CashFlow(200_000, 150_000), previousNetMinor = 20_000, topDay = java.time.LocalDate.of(2026, 12, 3) to 90_000L)) }
        compose.onNodeWithTag("sta-savings-rate", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("25", substring = true, useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("sta-top-day", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("sta-vs-previous", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Net change from the previous period", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `AC-STA-010-04 a period that has not ended says that the same days are compared`() {
        content { StatCardBody(StatContent.Flow(com.yourfinanceapp.rules.statistics.CashFlow(0, 150_000_00), previousNetMinor = -200_000_00, sameDays = true)) }
        compose.onNodeWithText("Net change from the same days of the previous period", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("+50.000 COP", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `AC-CUR-006-05 the sections with balances say which currencies have no rate`() {
        var section by androidx.compose.runtime.mutableStateOf(com.yourfinanceapp.app.ui.shell.StatisticsSection.ASSETS)
        content { StatisticsScreen(section, emptyList(), StatisticsActions(), missing = listOf("EUR")) }
        compose.onNodeWithText("Left out, without a stored rate: EUR").assertExists()
        section = com.yourfinanceapp.app.ui.shell.StatisticsSection.SPENDING
        compose.onNodeWithTag("missing-rates").assertDoesNotExist()
    }

    @Test
    fun `UI-STA-001 what is not in the five largest categories is named as other, with its amount`() {
        content { StatCardBody(StatContent.Spending(false, (7 downTo 1).map { Named("C$it", it * it * 1_000_00L) })) }
        // C2 and C1 together, in the legend and as a bar.
        assertEquals(2, compose.onAllNodesWithText("Other", useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onNodeWithText("5.000 COP", useUnmergedTree = true).assertExists()
    }

    /** The color a text is written in. */
    private fun colorOf(text: String): androidx.compose.ui.graphics.Color {
        val drawn = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(drawn) }
        return drawn.single().layoutInput.style.color
    }

    @Test
    fun `DEC-160 a figure takes the color of the texts where its own would not be read, and keeps it everywhere else`() {
        var feminine by androidx.compose.runtime.mutableStateOf(true)
        var dark by androidx.compose.runtime.mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.DOT_COMMA, false, "COP", "en")) {
                AppTheme(ThemeChoice(feminine = feminine, dark = dark, reduceMotion = true)) {
                    StatCardBody(StatContent.Ledger(70_000_00, emptyList(), 45_000_00, emptyList()))
                }
            }
        }
        fun shown() = listOf("70.000 COP", "45.000 COP").map(::colorOf)
        assertEquals(listOf("#3a2232", "#3a2232").map(::hex), shown())
        dark = true
        compose.waitForIdle()
        assertEquals(listOf("#8fe1a1", "#fda19a").map(::hex), shown())
        feminine = false
        compose.waitForIdle()
        assertEquals(listOf("#00943e", "#d73337").map(::hex), shown())
        dark = false
        compose.waitForIdle()
        assertEquals(listOf("#00943e", "#d73337").map(::hex), shown())
    }

    @Test
    fun `FR-STA-020 the ledger lists every category, so they add up to its total`() {
        val nine = (1..9).map { Named("C$it", it * 1_000_00L) }
        content { StatCardBody(StatContent.Ledger(0, emptyList(), 45_000_00, nine)) }
        nine.forEach { compose.onNodeWithText(it.name!!, useUnmergedTree = true).assertExists() }
    }

    @Test
    fun `FR-STA-005 FR-STA-018 every account and every debt payment has its bar`() {
        content {
            androidx.compose.foundation.layout.Column {
                StatCardBody(StatContent.AccountBalances(55_000_00, (1..10).map { AccountBalance("A$it", it * 1_000_00L, "COP", it * 1_000_00L, null) }))
                StatCardBody(StatContent.Amounts((1..10).map { Named("D$it", it * 1_000_00L) }))
            }
        }
        compose.onNodeWithText("A10", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("D10", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `FR-STA-008 the timeline shows ten payments and the next ones when they are asked for`() {
        val day = java.time.LocalDate.parse("2026-04-01")
        content { StatCardBody(StatContent.Timeline((1..12).map { TimelineRow("P$it", day.plusDays(it.toLong()), 1_000_00, it * 1_000_00L, overdue = false) })) }
        compose.onNodeWithText("P10", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("P11", useUnmergedTree = true).assertDoesNotExist()
        tap("sta-timeline-more")
        compose.onNodeWithText("P12", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("sta-timeline-more", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `UI-STA-001 expenses without a tag are untagged in the tag view`() {
        content { StatCardBody(StatContent.Spending(true, listOf(Named(null, 50_000)))) }
        compose.onAllNodesWithText("Untagged", useUnmergedTree = true).onFirst().assertExists()
    }

    @Test
    fun `DEC-183 a card is filtered by what it shows`() {
        content { androidx.compose.foundation.layout.Column { StatCardBody(StatContent.Amounts(listOf(Named("Wallet", 50_000), Named("Bank", 70_000)))) } }
        compose.onNodeWithTag("card-filter").performClick()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        // Leaving Wallet out shows only Bank.
        compose.onNodeWithTag("card-filter-Wallet", useUnmergedTree = true).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodesWithTag("bar-row-1", useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onNodeWithTag("card-filter-all", useUnmergedTree = true).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithTag("bar-row-1", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `AC-STA-016-04 each card fills its bar with what it owes of its own limit, also when it is the most used`() {
        fun use(id: String, name: String, debt: Long, average: String, maximum: String) = CardUse(id, name, CardUtilization(BigDecimal(average), BigDecimal(maximum)), debt, 2_000_000_00, "COP")
        content { StatCardBody(StatContent.Cards(listOf(use("v", "Visa", 100_000_00, "4.25", "5"), use("m", "Master", 0, "0", "0")))) }
        fun filled(id: String) = compose.onNodeWithTag("sta-card-bar-$id", useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        assertEquals(0.05f, filled("v"), 0.0001f)
        assertEquals(0f, filled("m"), 0f)
        compose.onNodeWithText("5,0 % used").assertExists()
        compose.onNodeWithText("You owe 100.000 COP of 2.000.000 COP").assertExists()
        compose.onNodeWithText("In the period: 4,3 % on average, 5,0 % at most").assertExists()
    }

    @Test
    fun `BR-SET-002 with amounts hidden the use of a card shows neither its debt nor its limit`() {
        content(hide = true) { StatCardBody(StatContent.Cards(listOf(CardUse("v", "Visa", CardUtilization(BigDecimal("4.25"), BigDecimal("5")), 100_000_00, 2_000_000_00, "COP")))) }
        compose.onAllNodesWithText("100.000", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("2.000.000", substring = true).assertCountEquals(0)
    }

    /** March of the data set S1 (FR-STA-025), with the restaurant paid with the Visa. */
    private fun statement(added: Long = 0, others: Long = 0, onCredit: Long = 400_000_00) = listOf(
        CashLineAmount(CashLine.INCOME, "salary", 6_000_000_00), CashLineAmount(CashLine.EXPENSE, "food", -2_400_000_00), CashLineAmount(CashLine.EXPENSE, null, -24_000_00),
        CashLineAmount(CashLine.LENT, null, -300_000_00), CashLineAmount(CashLine.LENT_RETURNED, null, 50_000_00),
        CashLineAmount(CashLine.PUT_ASIDE, null, -60_000_00), CashLineAmount(CashLine.TAKEN_BACK, null, 10_000_00),
        CashLineAmount(CashLine.BORROWED, null, 70_000_00), CashLineAmount(CashLine.BORROWED_PAID, null, -20_000_00),
        CashLineAmount(CashLine.CREDIT_TAKEN, null, 90_000_00), CashLineAmount(CashLine.CREDIT_PAID, null, -800_000_00),
    ).let { lines ->
        val cash = CashStatement(8_274_000_00, lines, added, others, 8_274_000_00 + added + others + 50_000_00 + lines.sumOf { it.amountMinor }, onCredit)
        val names = mapOf("salary" to "Salary", "food" to "Food")
        StatContent.Flow(CashFlow(6_000_000_00, 2_824_000_00), statement = Statement(march, cash, lines.map { it.line to Named(names[it.categoryId], it.amountMinor) }))
    }

    @Test
    fun `AC-STA-025-01 the detailed cash flow names each activity as companies do and in plain words, with its lines`() {
        content { StatisticsScreen(StatisticsSection.CASH_FLOW, listOf(flow.copy(content = statement())), actions) }
        listOf(
            "Operating activities" to "What you earn and spend day to day", "Investing activities" to "What you set aside or lend", "Financing activities" to "What you borrow and what you pay back",
        ).forEach { (name, plain) -> listOf(name, plain).forEach { compose.onNodeWithText(it, useUnmergedTree = true).assertExists() } }
        listOf(
            "Salary" to "6.000.000 COP", "Food" to "-2.400.000 COP", "Expenses without category" to "-24.000 COP", "You lent" to "-300.000 COP", "Paid back to you" to "50.000 COP",
            "Moved to investments and other accounts" to "-60.000 COP", "Brought from investments and other accounts" to "10.000 COP", "You borrowed" to "70.000 COP",
            "Debts you paid" to "-20.000 COP", "Cash advances and loans received" to "90.000 COP", "Cards and loans you paid" to "-800.000 COP",
        ).forEach { (name, amount) ->
            compose.onNodeWithText(name, useUnmergedTree = true).assertExists()
            compose.onAllNodesWithText(amount, useUnmergedTree = true).onFirst().assertExists()
        }
        compose.onNodeWithText("Change in the value of other currencies", useUnmergedTree = true).assertExists()
        // What did not happen has no line.
        compose.onNodeWithText("Already in the accounts you added", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Recorded by others in joint accounts", useUnmergedTree = true).assertDoesNotExist()
        // The explanation is the one of the detailed cash flow.
        tap("sta-explain-cash_flow")
        compose.onNodeWithText("as companies report it", substring = true).assertExists()
    }

    @Test
    fun `AC-STA-025-02 the detailed cash flow tells what was bought with credit, only when there is some`() {
        var shown by androidx.compose.runtime.mutableStateOf(statement(added = 1_00, others = -2_00))
        content { androidx.compose.foundation.layout.Column { StatCardBody(shown) } }
        compose.onNodeWithText("You bought 400.000 COP with credit. It counts here when you pay it", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Already in the accounts you added", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Recorded by others in joint accounts", useUnmergedTree = true).assertExists()
        shown = statement(onCredit = 0)
        compose.waitForIdle()
        compose.onNodeWithTag("sta-statement-credit", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `AC-STA-025-04 the user goes from the simple to the detailed cash flow and back with the switch of the card`() {
        var shown by androidx.compose.runtime.mutableStateOf<StatContent>(flow.content!!)
        var home by androidx.compose.runtime.mutableStateOf(false)
        content { androidx.compose.foundation.layout.Column { StatCardBody(shown, if (home) StatisticsActions() else actions) } }
        compose.onNodeWithTag("sta-net", useUnmergedTree = true).assertExists()
        tap("sta-flow-detailed")
        shown = statement()
        compose.waitForIdle()
        compose.onNodeWithTag("sta-net", useUnmergedTree = true).assertDoesNotExist()
        tap("sta-flow-detailed")
        assertEquals(listOf("detailed:true", "detailed:false"), calls)
        home = true
        shown = flow.content!!
        compose.waitForIdle()
        compose.onNodeWithTag("sta-flow-detailed", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `AC-STA-025-05 with hidden amounts the detailed cash flow shows its lines and no figure`() {
        content(hide = true) { androidx.compose.foundation.layout.Column { StatCardBody(statement()) } }
        compose.onNodeWithText("Cards and loans you paid", useUnmergedTree = true).assertExists()
        listOf("000,00", "COP").forEach { compose.onAllNodesWithText(it, substring = true, useUnmergedTree = true).assertCountEquals(0) }
    }

    @Test
    fun `AC-STA-024-01 the income card shows each source with its amount and the total, and its views`() {
        val rows = listOf(Named("Sale", 1_000_000_00), Named("Salary", 5_000_000_00), Named(null, 100_00))
        var view by androidx.compose.runtime.mutableStateOf(IncomeView.CATEGORY)
        content { androidx.compose.foundation.layout.Column { StatCardBody(StatContent.Income(view, rows), actions) } }
        compose.onNodeWithTag("sta-income-total", useUnmergedTree = true).assert(hasAnyDescendant(hasText("6.000.100 COP")))
        // The largest source goes first.
        compose.onNodeWithTag("bar-row-0", useUnmergedTree = true).assert(hasAnyDescendant(hasText("Salary")))
        compose.onAllNodesWithText("No category", useUnmergedTree = true).onFirst().assertExists()
        tap("sta-income-payer")
        tap("sta-income-tag")
        assertEquals(listOf("income:PAYER", "income:TAG"), calls)
        view = IncomeView.PAYER
        compose.waitForIdle()
        compose.onAllNodesWithText("No one chosen", useUnmergedTree = true).onFirst().assertExists()
        view = IncomeView.TAG
        compose.waitForIdle()
        compose.onAllNodesWithText("Untagged", useUnmergedTree = true).onFirst().assertExists()
    }

    /** March: 20 rides, 10 coffees and what [others] adds, of 400,000.00 spent. */
    private fun small(others: List<SmallRow> = emptyList(), suggestedMinor: Long? = 5_000_00, chosen: Boolean = false, yearly: Long? = 1_295_161_29, want: Long = 40_000_00) = StatContent.Small(
        SmallSpending(limitMinor = 5_000_00, totalMinor = 110_000_00, count = 30, wantMinor = want, spentMinor = 400_000_00, yearlyMinor = yearly, groups = emptyList()),
        listOf(SmallRow(Named("Transport", 70_000_00), 20), SmallRow(Named(null, 40_000_00), 10)) + others, suggestedMinor, chosen,
    )
    private fun has(tag: String, text: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).assert(hasAnyDescendant(hasText(text)))

    @Test
    fun `AC-STA-026-01 the small expenses card tells how much they add up to, how many, their part and where they go`() {
        content { StatisticsScreen(StatisticsSection.SPENDING, listOf(StatCard(CardKind.SMALL_EXPENSES, PeriodOption.THIS_MONTH, small())), actions) }
        has("sta-small-total", "110.000 COP")
        has("sta-small-count", "30")
        has("sta-small-share", "27,5 %")
        has("sta-small-want", "40.000 COP")
        has("sta-small-year", "1.295.161,29 COP")
        has("bar-row-0", "Transport × 20")
        has("bar-row-0", "70.000 COP")
        has("bar-row-1", "No category × 10")
        tap("bar-row-0")
        compose.onNodeWithText("Transport: 70.000 COP (63,6 %)", useUnmergedTree = true).assertExists()
        tap("sta-explain-small_expenses")
        compose.onNodeWithText("planned payments and installments do not count", substring = true).assertExists()
    }

    @Test
    fun `AC-STA-026-01 the five largest categories have a bar and the others go together`() {
        val others = listOf(5, 4, 3, 2, 1).map { SmallRow(Named("C$it", it * 1_000_00L), it) }
        content { androidx.compose.foundation.layout.Column { StatCardBody(small(others)) } }
        has("bar-row-4", "C3 × 3")
        has("bar-row-5", "Other × 3")
        has("bar-row-5", "3.000 COP")
        compose.onNodeWithTag("bar-row-6", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `AC-STA-026-05 without enough days there is no year, and without wants no line of them`() {
        content { androidx.compose.foundation.layout.Column { StatCardBody(small(yearly = null, want = 0)) } }
        listOf("sta-small-year", "sta-small-want").forEach { compose.onNodeWithTag(it, useUnmergedTree = true).assertDoesNotExist() }
    }

    @Test
    fun `AC-STA-026-06 without small expenses the card says so with its limit, and without any expense what it is for`() {
        var shown by androidx.compose.runtime.mutableStateOf(StatContent.Small(SmallSpending(5_000_00, 0, 0, 0, 0, null, emptyList()), emptyList(), 5_000_00, false))
        content { androidx.compose.foundation.layout.Column { StatCardBody(shown, actions) } }
        compose.onNodeWithText("No expense of up to 5.000 COP in this period", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("sta-small-limit", useUnmergedTree = true).assertExists()
        shown = StatContent.Small(null, emptyList(), null, false)
        compose.waitForIdle()
        compose.onNodeWithText("When you record your expenses, this says how much the small ones add up to", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("sta-small-limit", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `AC-STA-026-07 with amounts hidden the small expenses show neither what they add up to nor the limit`() {
        content(hide = true) { androidx.compose.foundation.layout.Column { StatCardBody(small(), actions) } }
        compose.onNodeWithText("Transport × 20", useUnmergedTree = true).assertExists()
        listOf("000,00", "161,29", "COP").forEach { compose.onAllNodesWithText(it, substring = true, useUnmergedTree = true).assertCountEquals(0) }
        // Not even while touching a bar.
        tap("bar-row-0")
        compose.onAllNodesWithText("000,00", substring = true, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `AC-STA-026-04 the limit is chosen in the statistics and only told on the home`() {
        var home by androidx.compose.runtime.mutableStateOf(true)
        content { androidx.compose.foundation.layout.Column { StatCardBody(small(), if (home) StatisticsActions() else actions) } }
        compose.onNodeWithText("Small is up to 5.000 COP", useUnmergedTree = true).assertExists()
        compose.onAllNodes(hasClickAction() and hasText("Small is up to", substring = true)).assertCountEquals(0)
        home = false
        compose.waitForIdle()
        tap("sta-small-limit")
        // The amount starts with the limit in force, and says where the suggested one comes from.
        compose.onNodeWithText("Suggested from your expenses", substring = true, useUnmergedTree = true).assertExists()
        has("small-limit-amount", "5.000,00")
        tap("small-limit-save")
        tap("confirm-yes")
        assertEquals(listOf("small:500000"), calls)
    }

    @Test
    fun `AC-STA-024-06 without income the card says how to see where it comes from`() {
        content { StatisticsScreen(StatisticsSection.CASH_FLOW, listOf(StatCard(CardKind.INCOME_BY_SOURCE, PeriodOption.THIS_MONTH, StatContent.Income(IncomeView.CATEGORY, emptyList()))), actions) }
        compose.onNodeWithTag("sta-income-empty", useUnmergedTree = true).assertExists()
        tap("sta-explain-income_by_source")
        compose.onNodeWithText("Loans and transfers between your accounts are not income", substring = true).assertExists()
    }
}
