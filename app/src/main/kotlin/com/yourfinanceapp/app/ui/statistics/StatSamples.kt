package com.yourfinanceapp.app.ui.statistics

import com.yourfinanceapp.app.statistics.domain.CardUse
import com.yourfinanceapp.rules.home.CardKind
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.statistics.CardUtilization
import com.yourfinanceapp.rules.statistics.CashFlow
import com.yourfinanceapp.rules.statistics.ComparisonView
import com.yourfinanceapp.rules.statistics.CurrencyBalance
import com.yourfinanceapp.rules.statistics.DebtToIncomeRatio
import com.yourfinanceapp.rules.statistics.FlowSummary
import com.yourfinanceapp.rules.statistics.Forecast
import com.yourfinanceapp.rules.statistics.IncomeView
import com.yourfinanceapp.rules.statistics.MoneyFlowTable
import com.yourfinanceapp.rules.statistics.Nature
import com.yourfinanceapp.rules.statistics.NetWorth
import com.yourfinanceapp.rules.statistics.RatioIncome
import com.yourfinanceapp.rules.statistics.SmallSpending
import com.yourfinanceapp.rules.statistics.Utilization
import com.yourfinanceapp.rules.time.Period
import java.math.BigDecimal
import java.time.LocalDate

/**
 * DEC-168: how each card looks with data, for choosing the cards of the home. Made-up general figures, never
 * the user's; names come from [label] so they follow the app's language.
 */
object StatSamples {
    private val today = LocalDate.of(2026, 3, 31)
    private fun months(n: Int) = (n - 1 downTo 0).map { today.minusMonths(it.toLong()).let { d -> Period(d.withDayOfMonth(1), d) } }

    fun of(kind: CardKind, label: (String) -> String): StatContent? = when (kind) {
        CardKind.BALANCE_TREND -> StatContent.Trend(months(6).zip(listOf(2_100_000_00L, 2_250_000_00, 2_180_000_00, 2_420_000_00, 2_510_000_00, 2_690_000_00)) { p, v -> TrendPoint(p, v) })
        CardKind.BALANCE_BY_ACCOUNT -> StatContent.AccountBalances(1_930_000_00, listOf(
            AccountBalance(label("Savings") ?: "", 1_800_000_00, "COP", 1_800_000_00, null),
            AccountBalance(label("Wallet") ?: "", 450_000_00, "COP", 450_000_00, null),
            AccountBalance(label("Card") ?: "", -320_000_00, "COP", -320_000_00, null),
        ))
        CardKind.BALANCE_BY_CURRENCY -> StatContent.Currencies(listOf(CurrencyBalance("COP", 2_100_000_00, 2_100_000_00), CurrencyBalance("USD", 150_00, 600_000_00)))
        CardKind.PLANNED_BY_CATEGORY, CardKind.RECURRING_DEBT_PAYMENTS -> StatContent.Amounts(listOf(Named(label("Rent"), 1_200_000_00), Named(label("Services"), 280_000_00), Named(label("Phone"), 90_000_00)))
        CardKind.PLANNED_TIMELINE -> StatContent.Timeline(listOf(
            TimelineRow(label("Rent"), today.plusDays(2), 1_200_000_00, 1_200_000_00, false),
            TimelineRow(label("Phone"), today.plusDays(9), 90_000_00, 1_290_000_00, false),
        ))
        CardKind.BALANCE_FORECAST -> StatContent.ForecastBars(Forecast(2_500_000_00, 1_300_000_00, 3_000_000_00, 900_000_00, 200_000_00, true))
        CardKind.CASH_FLOW -> StatContent.Flow(CashFlow(3_200_000_00, 2_450_000_00))
        CardKind.INCOME_BY_SOURCE -> StatContent.Income(IncomeView.CATEGORY, listOf(Named(label("Salary"), 2_600_000_00), Named(label("Services"), 450_000_00), Named(label("Other"), 150_000_00)))
        CardKind.CASH_FLOW_TREND -> StatContent.FlowTrend(months(4).zip(listOf(CashFlow(3_000_000_00, 2_600_000_00), CashFlow(3_100_000_00, 2_900_000_00), CashFlow(3_000_000_00, 2_300_000_00), CashFlow(3_200_000_00, 2_450_000_00))))
        CardKind.PERIOD_COMPARISON -> StatContent.Comparison(ComparisonView.CASH_FLOW, listOf(
            listOf(0L, 400_000_00, 300_000_00, 900_000_00, 750_000_00), listOf(0L, 200_000_00, 350_000_00, 500_000_00, 600_000_00), listOf(0L, 100_000_00, 150_000_00, 300_000_00, 420_000_00),
        ))
        CardKind.SPENDING_BY_CATEGORY, CardKind.SPENDING_BREAKDOWN -> StatContent.Spending(false, listOf(
            Named(label("Food"), 850_000_00), Named(label("Transport"), 420_000_00), Named(label("Home"), 380_000_00), Named(label("Fun"), 210_000_00), Named(label("Health"), 120_000_00),
        ))
        CardKind.SPENDING_BY_NATURE -> StatContent.Natures(mapOf(Nature.MUST to 1_300_000_00L, Nature.NEED to 700_000_00L, Nature.WANT to 450_000_00L))
        CardKind.SMALL_EXPENSES -> StatContent.Small(
            SmallSpending(limitMinor = 5_000_00, totalMinor = 110_000_00, count = 30, wantMinor = 40_000_00, spentMinor = 2_450_000_00, yearlyMinor = 1_295_161_29, groups = emptyList()),
            listOf(SmallRow(Named(label("Transport"), 70_000_00), 20), SmallRow(Named(label("Food"), 40_000_00), 10)), suggestedMinor = null, chosen = false,
        )
        CardKind.CREDIT_UTILIZATION -> StatContent.CreditUse(Utilization(BigDecimal("24"), 480_000_00, 2_000_000_00))
        CardKind.UTILIZATION_BY_CARD -> StatContent.Cards(listOf(CardUse("sample", label("Card"), CardUtilization(BigDecimal("18.5"), BigDecimal("32")), 480_000_00, 2_000_000_00, "COP")))
        CardKind.DEBT_TO_INCOME -> StatContent.Ratio(DebtToIncomeRatio(Period(today.withDayOfMonth(1), today), 960_000_00, RatioIncome(3_200_000_00, false), BigDecimal("30")))
        CardKind.MONEY_FLOW -> StatContent.Table(MoneyFlowTable(FlowSummary(3, 3_200_000_00, 103_225_80, 1_066_666_67), FlowSummary(42, 2_450_000_00, 79_032_26, 58_333_33)), 31)
        CardKind.INCOME_EXPENSE_LEDGER -> StatContent.Ledger(3_200_000_00, listOf(Named(label("Salary"), 3_000_000_00), Named(label("Other"), 200_000_00)),
            2_450_000_00, listOf(Named(label("Food"), 850_000_00), Named(label("Transport"), 420_000_00)))
        CardKind.ASSETS -> StatContent.Assets(NetWorth(5_600_000_00, 900_000_00), months(6).zip(listOf(3_900_000_00L, 4_050_000_00, 4_200_000_00, 4_300_000_00, 4_550_000_00, 4_700_000_00)) { p, v -> TrendPoint(p, v) },
            listOf(AccountType.SAVINGS to 3_800_000_00L, AccountType.CASH to 450_000_00L), BigDecimal("76"))
        CardKind.LATEST_TRANSACTIONS, CardKind.UPCOMING_PLANNED_PAYMENTS -> null
    }
}
