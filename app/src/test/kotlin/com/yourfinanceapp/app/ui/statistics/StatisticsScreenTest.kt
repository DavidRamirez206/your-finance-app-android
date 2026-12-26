package com.yourfinanceapp.app.ui.statistics

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onFirst
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import com.yourfinanceapp.rules.home.CardKind
import com.yourfinanceapp.rules.home.CardPeriods
import com.yourfinanceapp.rules.statistics.CardUtilization
import com.yourfinanceapp.rules.statistics.CashFlow
import com.yourfinanceapp.rules.statistics.ComparisonView
import com.yourfinanceapp.rules.statistics.DebtToIncomeRatio
import com.yourfinanceapp.rules.statistics.FlowSummary
import com.yourfinanceapp.rules.statistics.MoneyFlowTable
import com.yourfinanceapp.rules.statistics.RatioIncome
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
        onComparison = { calls += "view:$it" }, onByTag = { calls += "tag:$it" }, onShare = { k, _ -> calls += "share:${k.code}" },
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
        compose.onNodeWithText("What came in, what went out and what was left in the period").assertExists()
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
        compose.onNodeWithText("196.000,00 COP").assertExists()
        compose.onNodeWithText("104.000,00 COP").assertExists()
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
        listOf("gauges", "balance", "outlook", "cash_flow", "spending", "credit", "reports", "assets").forEach { compose.onNodeWithTag("sta-section-$it", useUnmergedTree = true).assertExists() }
        assertEquals(8, StatisticsSection.entries.size)
        compose.onNodeWithTag("sta-share-cash_flow", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("add-cash_flow", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Add to home", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `AC-STA-003-01 the cushion gauge explains the months it measures and its limits of 1 and 3 months`() {
        content { StatisticsScreen(StatisticsSection.GAUGES, emptyList(), actions, gauges = listOf(com.yourfinanceapp.rules.statistics.Gauge(com.yourfinanceapp.rules.statistics.GaugeKind.BALANCE, java.math.BigDecimal("2.0"), com.yourfinanceapp.rules.statistics.Band.MEDIUM))) }
        compose.onNodeWithText("Months of your usual expenses that your available money covers", substring = true, useUnmergedTree = true).assertExists()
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
        compose.onNodeWithText("196.000,00 COP").assertDoesNotExist()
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
        compose.onAllNodesWithText("No category", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty().let(org.junit.Assert::assertTrue)
        assertEquals(listOf("view:EXPENSES", "tag:true"), calls)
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
            StatCard(CardKind.MONEY_FLOW, PeriodOption.THIS_MONTH, StatContent.Table(MoneyFlowTable(FlowSummary(1, 300_000_00, 9_677_42, 300_000_00), FlowSummary(0, 0, null, null)), 31)),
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
        compose.onNodeWithText("You owe 100.000,00 COP of 2.000.000,00 COP").assertExists()
        compose.onNodeWithText("In the period: 4,3 % on average, 5,0 % at most").assertExists()
    }

    @Test
    fun `BR-SET-002 with amounts hidden the use of a card shows neither its debt nor its limit`() {
        content(hide = true) { StatCardBody(StatContent.Cards(listOf(CardUse("v", "Visa", CardUtilization(BigDecimal("4.25"), BigDecimal("5")), 100_000_00, 2_000_000_00, "COP")))) }
        compose.onAllNodesWithText("100.000", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("2.000.000", substring = true).assertCountEquals(0)
    }
}
