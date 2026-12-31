package com.yourfinanceapp.app.statistics.domain

import com.yourfinanceapp.app.core.Reading.Key.reading
import com.yourfinanceapp.rules.time.CalendarUnit
import com.yourfinanceapp.rules.statistics.DebtToIncomeRatio
import com.yourfinanceapp.rules.statistics.DebtToIncome
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.statistics.Balances
import com.yourfinanceapp.rules.statistics.ComparisonView
import com.yourfinanceapp.rules.statistics.CardUtilization
import com.yourfinanceapp.rules.statistics.StatTransaction
import com.yourfinanceapp.rules.statistics.SubPeriods
import com.yourfinanceapp.rules.statistics.CashFlow
import com.yourfinanceapp.rules.statistics.CashStatement
import com.yourfinanceapp.rules.statistics.CashStatements
import com.yourfinanceapp.rules.statistics.Comparison
import com.yourfinanceapp.rules.statistics.ComparisonPeriods
import com.yourfinanceapp.rules.statistics.Credit
import com.yourfinanceapp.rules.statistics.CurrencyBalance
import com.yourfinanceapp.rules.statistics.Flows
import com.yourfinanceapp.rules.statistics.Forecast
import com.yourfinanceapp.rules.statistics.Gauge
import com.yourfinanceapp.rules.statistics.Gauges
import com.yourfinanceapp.rules.statistics.IncomeExpenseLedger
import com.yourfinanceapp.rules.statistics.IncomeView
import com.yourfinanceapp.rules.statistics.KeyAmount
import com.yourfinanceapp.rules.statistics.MoneyFlowTable
import com.yourfinanceapp.rules.statistics.Nature
import com.yourfinanceapp.rules.statistics.NetWorth
import com.yourfinanceapp.rules.statistics.Outlook
import com.yourfinanceapp.rules.statistics.SmallExpenses
import com.yourfinanceapp.rules.statistics.SmallSpending
import com.yourfinanceapp.rules.statistics.TimelineEntry
import com.yourfinanceapp.rules.statistics.Utilization
import com.yourfinanceapp.rules.time.Period
import com.yourfinanceapp.rules.time.PeriodOption
import java.time.temporal.ChronoUnit

/** One credit card (FR-STA-016): its use in the period, and what it owes now of its limit, in its own currency. */
data class CardUse(val id: String, val name: String, val period: CardUtilization, val debtMinor: Long, val limitMinor: Long, val currency: String) {
    /** The percentage of the limit owed now. */
    val now: java.math.BigDecimal get() = Credit.cardUtilization(listOf(com.yourfinanceapp.rules.statistics.CardDay(debtMinor, limitMinor)))!!.average
}

/**
 * FR-STA-026: the small expenses of a period, null while the user has recorded no expense; the limit [suggestedMinor] by
 * their expenses, and whether they [chosen] another one.
 */
data class SmallExpensesView(val spending: SmallSpending?, val suggestedMinor: Long?, val chosen: Boolean)

/** DEC-193: what the net of a period is compared with, [sameDays] when it is only the same days of the previous one, and its day with the largest expenses. */
data class FlowExtras(val previousNetMinor: Long, val sameDays: Boolean, val topDay: Pair<java.time.LocalDate, Long>?)

/**
 * Statistics on the device (FR-STA-004 to FR-STA-026): each card is computed by the shared rules from what
 * the device holds, with or without a connection. Spending, cash flow and the tables count only the
 * user's own transactions (BR-ACC-023); balances count the user's accounts and the joint accounts they
 * are in, never what a group only shows.
 */
class StatisticsUseCases(private val source: StatisticsSource) {
    /** FR-STA-023: the dates a period option covers today. */
    suspend fun period(option: PeriodOption): Period = option.resolve(source.today(), source.calculator())

    /** FR-STA-012: the period, the one before it and the same one last year. */
    suspend fun comparison(option: PeriodOption): ComparisonPeriods = Comparison.periods(option, source.today(), source.calculator())

    // ---- balance ----

    /** FR-STA-004: the overall balance in the local currency. */
    suspend fun overallBalance(): Long = Balances.overallMinor(source.accounts())

    /**
     * FR-STA-004: the overall balance at the end of each sub-period of the chosen period (BR-STA-004);
     * sub-periods that have not started yet are left out, and the running one ends today.
     */
    suspend fun balanceTrend(option: PeriodOption): List<Pair<Period, Long>> = reading {
        val today = source.today()
        SubPeriods.split(period(option), source.calculator()).filter { !it.start.isAfter(today) }
            .map { part -> part to Balances.overallMinor(source.accountsAt(if (part.end.isAfter(today)) today else part.end)) }
    }

    /** FR-STA-005. */
    suspend fun balanceByAccount(): List<KeyAmount> = Balances.byAccount(source.accounts())

    /** FR-STA-006. */
    suspend fun balanceByCurrency(): List<CurrencyBalance> = Balances.byCurrency(source.accounts())

    /** FR-STA-021: assets, liabilities and net worth, with what the user lent and borrowed. */
    /** DEC-168: the money available now, cash, checking, savings and general accounts (BR-STA-014) less what their pockets set aside (BR-ACC-032), in local currency. */
    suspend fun available(): Long = Balances.availableMinor(source.accounts())

    /** BR-CUR-008: the currencies without a rate, whose accounts the balances leave out. */
    suspend fun withoutRate(): List<String> = source.withoutRate()

    suspend fun netWorth(): NetWorth = source.debts().let { Balances.netWorth(source.accounts(), it.lentMinor, it.borrowedMinor) }

    // ---- cash flow and spending ----

    /** FR-STA-010. */
    suspend fun cashFlow(option: PeriodOption): CashFlow = Flows.cashFlow(source.transactions(), period(option))

    /** DEC-193, BR-STA-011: the net of the previous period, of the same days while this one has not ended, and the day with the largest expenses. */
    suspend fun cashFlowExtras(option: PeriodOption): FlowExtras {
        val transactions = source.transactions()
        val periods = comparison(option)
        val compared = Comparison.previousSoFar(periods, source.today())
        return FlowExtras(Flows.cashFlow(transactions, compared).netMinor, compared != periods.previous, Flows.topExpenseDay(transactions, period(option)))
    }

    /** FR-STA-011: the cash flow of each part of the period. */
    suspend fun cashFlowTrend(option: PeriodOption): List<Pair<Period, CashFlow>> = Flows.trend(source.transactions(), period(option), source.calculator())

    /** FR-STA-013. */
    suspend fun expensesByCategory(option: PeriodOption): List<KeyAmount> = Flows.expensesByCategory(source.transactions(), period(option))

    suspend fun expensesByTag(option: PeriodOption): List<KeyAmount> = Flows.expensesByTag(source.transactions(), period(option))

    /** BR-STA-013: the five largest expenses of the period, each with what it was worth in the local currency. */
    suspend fun topExpenses(option: PeriodOption): List<Pair<StatTransaction, Long>> {
        val transactions = source.transactions()
        val byId = transactions.associateBy { it.id }
        return Flows.topExpenses(transactions, period(option)).mapNotNull { top -> byId[top.key]?.let { it to top.amountMinor } }
    }

    /** FR-STA-024: where the income of the period came from: by category, by who paid it or by tag. */
    suspend fun incomeBySource(option: PeriodOption, view: IncomeView): List<KeyAmount> = Flows.incomeBySource(source.transactions(), period(option), view)

    /**
     * FR-STA-025: the period as a company reports its cash flow, over the everyday money. A period still running ends
     * today: nothing is known of the days to come.
     */
    suspend fun cashStatement(option: PeriodOption): Pair<Period, CashStatement> {
        val whole = period(option)
        val period = Period(whole.start, minOf(whole.end, source.today()))
        val money = source.everydayMoney(period)
        return period to CashStatements.of(period, money.openingMinor, money.addedMinor, money.closingMinor, money.moves, Flows.expensesOnCredit(source.transactions(), period))
    }

    /** FR-STA-014. */
    suspend fun expensesByNature(option: PeriodOption): Map<Nature, Long> = Flows.expensesByNature(source.transactions(), period(option))

    /** FR-STA-014: the expenses of [nature], or all of them without one: in each part of the period and by main category. */
    suspend fun spendingOf(nature: Nature?, option: PeriodOption): Pair<List<Pair<Period, Long>>, List<KeyAmount>> {
        val transactions = source.transactions().filter { nature == null || it.nature == nature }
        return Flows.trend(transactions, period(option), source.calculator()).map { (part, flow) -> part to flow.expensesMinor } to Flows.expensesByCategory(transactions, period(option))
    }

    /** FR-STA-026: the small expenses of the period, with the limit the user chose or the suggested one. */
    suspend fun smallExpenses(option: PeriodOption): SmallExpensesView {
        val transactions = source.transactions()
        val today = source.today()
        val chosen = source.smallExpenseLimit()
        val suggested = SmallExpenses.suggestedLimit(transactions, today)
        return SmallExpensesView((chosen ?: suggested)?.let { SmallExpenses.of(transactions, period(option), it, today) }, suggested, chosen != null)
    }

    /** FR-STA-019. */
    suspend fun moneyFlowTable(option: PeriodOption): MoneyFlowTable = Flows.moneyFlowTable(source.transactions(), period(option), source.today())

    /** FR-STA-020. */
    suspend fun ledger(option: PeriodOption): IncomeExpenseLedger = Flows.ledger(source.transactions(), period(option))

    // ---- outlook ----

    /** FR-STA-007. */
    suspend fun plannedByCategory(option: PeriodOption): List<KeyAmount> = Outlook.plannedByCategory(source.occurrences(), period(option), source.today())

    /** FR-STA-008. */
    suspend fun plannedTimeline(option: PeriodOption): List<TimelineEntry> = Outlook.timeline(source.occurrences(), period(option), source.today())

    /**
     * FR-STA-009, BR-STA-005: where the balance will be at the end of the period: what is planned, plus what
     * is expected from the averages of up to three complete months; without a complete month there is no estimate.
     */
    suspend fun forecast(option: PeriodOption): Forecast {
        val today = source.today()
        val transactions = source.transactions()
        return forecast(option, Balances.liquidMinor(source.accounts()), transactions, Flows.completeMonths(today, source.calculator(), transactions.minOfOrNull { it.date } ?: today))
    }

    private suspend fun forecast(option: PeriodOption, liquidMinor: Long, transactions: List<StatTransaction>, months: List<Period>): Forecast = Outlook.forecast(
        liquidMinor, source.occurrences(), period(option), source.today(),
        Flows.averageMonthly(transactions, months, TransactionType.EXPENSE, excludePlanned = true),
        Flows.averageMonthly(transactions, months, TransactionType.INCOME, excludePlanned = true),
    )

    // ---- credit ----

    /** FR-STA-015: what the credit cards owe of their limits; null without a card. */
    suspend fun creditUtilization(): Utilization? = Credit.utilization(source.accounts())

    /** FR-STA-016: per credit card, what it owes now and its average and maximum daily utilization up to today, the most used first. */
    suspend fun utilizationByCard(option: PeriodOption): List<CardUse> {
        val today = source.today()
        val period = period(option)
        val days = generateSequence(period.start) { it.plusDays(1) }.takeWhile { !it.isAfter(period.end) && !it.isAfter(today) }.toList()
        return source.cardDays(days).mapNotNull { (card, daily) ->
            Credit.cardUtilization(daily)?.let { CardUse(card.id, card.name, it, maxOf(0, -card.balanceMinor), card.creditLimitMinor!!, card.currency) }
        }.sortedByDescending { it.period.average }
    }

    /** FR-STA-018: the recurring debt payments due in the period, by plan, with its name, largest first. */
    suspend fun recurringDebtPayments(option: PeriodOption): List<Pair<String, Long>> {
        val names = source.debtPaymentNames()
        return Credit.recurringDebtPayments(source.debtPayments(), period(option)).map { (names[it.key] ?: "") to it.amountMinor }
    }

    /** FR-STA-012: the cumulative daily line of the period, up to today, of the previous one and of the same one last year (BR-STA-011). */
    suspend fun comparisonLines(option: PeriodOption, view: ComparisonView): List<List<Long>> {
        val periods = comparison(option)
        val transactions = source.transactions()
        return listOf(periods.current.until(source.today()), periods.previous, periods.sameLastYear).map { Comparison.cumulative(transactions, it, view) }
    }

    /** FR-STA-021, DEC-165: net worth at the end of each sub-period, with the accounts and the debts as they stood then. */
    suspend fun netWorthTrend(option: PeriodOption): List<Pair<Period, Long>> = reading {
        val today = source.today()
        SubPeriods.split(period(option), source.calculator()).filter { !it.start.isAfter(today) }.map { part ->
            val day = if (part.end.isAfter(today)) today else part.end
            val debts = source.debtsAt(day)
            part to Balances.netWorth(source.accountsAt(day), debts.lentMinor, debts.borrowedMinor).netMinor
        }
    }

    /** FR-STA-021: assets by account type, largest first, and the liquidity indicator. */
    suspend fun assetsByType(): List<Pair<AccountType, Long>> =
        Balances.owned(source.accounts()).groupBy { it.type }
            .map { (type, list) -> type to Balances.overallMinor(list) }.sortedByDescending { it.second }

    suspend fun liquidity(): java.math.BigDecimal? = Balances.liquidity(source.accounts(), source.debts().lentMinor)

    // ---- gauges ----

    /**
     * FR-STA-022: the seven gauges (BR-STA-014): balance, cash flow of the month, outlook of the next 30
     * days, expenses of the month, credit, receivables and payables. One without enough data is not available.
     */
    suspend fun gauges(): List<Gauge> {
        val today = source.today()
        val calculator = source.calculator()
        val accounts = source.accounts()
        val transactions = source.transactions()
        val liquid = Balances.liquidMinor(accounts)
        val months = Flows.completeMonths(today, calculator, transactions.minOfOrNull { it.date } ?: today)
        val month = Flows.cashFlow(transactions, PeriodOption.THIS_MONTH.resolve(today, calculator))
        val ahead = forecast(PeriodOption.NEXT_30_DAYS, liquid, transactions, months)
        val debts = source.debts()
        val monthNow = calculator.current(CalendarUnit.MONTH, today)
        val ratio = debtToIncome()
        return listOf(
            Gauges.balance(liquid, Flows.averageMonthly(transactions, months, TransactionType.EXPENSE)),
            Gauges.cashFlow(month.incomeMinor, month.expensesMinor),
            Gauges.outlook(liquid, ahead.plannedIncomeMinor + ahead.expectedIncomeMinor, ahead.plannedExpensesMinor + ahead.expectedExpensesMinor),
            Gauges.expenses(
                Flows.cashFlow(transactions, Period(monthNow.start, today)).expensesMinor, Flows.averageMonthly(transactions, months, TransactionType.EXPENSE),
                ChronoUnit.DAYS.between(monthNow.start, today).toInt() + 1, ChronoUnit.DAYS.between(monthNow.start, monthNow.end).toInt() + 1,
            ),
            Gauges.credit(Credit.utilization(accounts)?.percent),
            Gauges.receivables(debts.overdueLentMinor, debts.lentMinor),
            Gauges.payables(ratio.percent),
        )
    }

    /** FR-STA-017, DEC-154: the last complete month, else the current one; without income, "No income yet". */
    suspend fun debtToIncome(): DebtToIncomeRatio {
        val today = source.today()
        val transactions = source.transactions()
        return DebtToIncome.of(source.debtPayments(), transactions, today, source.calculator(), transactions.minOfOrNull { it.date } ?: today)
    }
}
