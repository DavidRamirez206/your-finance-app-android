package com.yourfinanceapp.app.ui.statistics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.statistics.domain.StatisticsUseCases
import com.yourfinanceapp.app.ui.shell.StatisticsSection
import com.yourfinanceapp.rules.home.CardKind
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.statistics.CardUtilization
import com.yourfinanceapp.rules.statistics.CashFlow
import com.yourfinanceapp.rules.statistics.ComparisonView
import com.yourfinanceapp.rules.statistics.CurrencyBalance
import com.yourfinanceapp.rules.statistics.DebtToIncomeRatio
import com.yourfinanceapp.rules.statistics.Forecast
import com.yourfinanceapp.rules.statistics.MoneyFlowTable
import com.yourfinanceapp.rules.statistics.Nature
import com.yourfinanceapp.rules.statistics.NetWorth
import com.yourfinanceapp.rules.statistics.Utilization
import com.yourfinanceapp.rules.time.Period
import com.yourfinanceapp.rules.time.PeriodOption
import dagger.hilt.android.lifecycle.HiltViewModel
import java.math.BigDecimal
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn

/** A labelled amount: a category, an account, a currency, a tag or a plan. */
data class Named(val name: String?, val amountMinor: Long, val icon: String? = null, val color: String? = null)

/** An account of the balance by account: its balance in its currency and its value in the local one. */
data class AccountBalance(val name: String, val balanceMinor: Long, val currency: String, val localMinor: Long, val color: String?)

/** A point of a trend: the sub-period and its value. */
data class TrendPoint(val period: Period, val valueMinor: Long)

/** The content of one statistics card, as UI-STA-001 draws it. */
sealed interface StatContent {
    data class Trend(val points: List<TrendPoint>) : StatContent
    data class Amounts(val rows: List<Named>) : StatContent
    /** Each account in its own currency, and the total of all of them in the local currency, always first. */
    data class AccountBalances(val totalLocalMinor: Long, val rows: List<AccountBalance>) : StatContent
    data class Currencies(val rows: List<CurrencyBalance>) : StatContent
    data class Timeline(val rows: List<TimelineRow>) : StatContent
    data class ForecastBars(val forecast: Forecast) : StatContent
    data class Flow(val flow: CashFlow, val previousNetMinor: Long? = null, val topDay: Pair<LocalDate, Long>? = null) : StatContent
    data class FlowTrend(val points: List<Pair<Period, CashFlow>>) : StatContent
    data class Comparison(val view: ComparisonView, val lines: List<List<Long>>) : StatContent
    data class Spending(val byTag: Boolean, val rows: List<Named>) : StatContent
    data class Natures(val rows: Map<Nature, Long>) : StatContent
    data class CreditUse(val utilization: Utilization?) : StatContent
    data class Cards(val rows: List<Pair<String, CardUtilization>>) : StatContent
    data class Ratio(val ratio: DebtToIncomeRatio) : StatContent
    data class Table(val table: MoneyFlowTable, val days: Int) : StatContent
    data class Ledger(val incomeMinor: Long, val income: List<Named>, val expensesMinor: Long, val expenses: List<Named>) : StatContent
    data class Assets(val worth: NetWorth, val trend: List<TrendPoint>, val byType: List<Pair<AccountType, Long>>, val liquidity: BigDecimal?) : StatContent
}

data class TimelineRow(val name: String, val dueDate: LocalDate, val amountMinor: Long, val runningMinor: Long, val overdue: Boolean)

/** One card of a section with its period (FR-STA-023); [content] is null while it is computed. */
data class StatCard(val kind: CardKind, val period: PeriodOption?, val content: StatContent?)

/** The cards of each section (FR-STA-001, UI-STA-001). */
val SECTION_CARDS: Map<StatisticsSection, List<CardKind>> = mapOf(
    // The gauges are not cards: the section shows the seven of them with how each is computed.
    StatisticsSection.GAUGES to emptyList(),
    StatisticsSection.BALANCE to listOf(CardKind.BALANCE_TREND, CardKind.BALANCE_BY_ACCOUNT, CardKind.BALANCE_BY_CURRENCY),
    StatisticsSection.OUTLOOK to listOf(CardKind.BALANCE_FORECAST, CardKind.PLANNED_BY_CATEGORY, CardKind.PLANNED_TIMELINE),
    StatisticsSection.CASH_FLOW to listOf(CardKind.CASH_FLOW, CardKind.CASH_FLOW_TREND, CardKind.PERIOD_COMPARISON),
    StatisticsSection.SPENDING to listOf(CardKind.SPENDING_BY_CATEGORY, CardKind.SPENDING_BY_NATURE),
    StatisticsSection.CREDIT to listOf(CardKind.CREDIT_UTILIZATION, CardKind.UTILIZATION_BY_CARD, CardKind.DEBT_TO_INCOME, CardKind.RECURRING_DEBT_PAYMENTS),
    StatisticsSection.REPORTS to listOf(CardKind.MONEY_FLOW, CardKind.INCOME_EXPENSE_LEDGER),
    StatisticsSection.ASSETS to listOf(CardKind.ASSETS),
)

/** What the user chose on a card beyond its period: the comparison view and spending by tag. */
data class CardOptions(val periods: Map<CardKind, PeriodOption> = emptyMap(), val comparison: ComparisonView = ComparisonView.CASH_FLOW, val byTag: Boolean = false)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class StatisticsViewModel @Inject constructor(
    private val db: AppDatabase,
    private val loader: StatCardLoader,
    private val statistics: StatisticsUseCases,
) : ViewModel() {
    private val _section = MutableStateFlow(StatisticsSection.BALANCE)
    val section: StateFlow<StatisticsSection> = _section.asStateFlow()
    private val options = MutableStateFlow(CardOptions())

    fun open(section: StatisticsSection) { _section.value = section }
    fun period(kind: CardKind, option: PeriodOption) { options.value = options.value.copy(periods = options.value.periods + (kind to option)) }
    fun comparison(view: ComparisonView) { options.value = options.value.copy(comparison = view) }
    fun byTag(on: Boolean) { options.value = options.value.copy(byTag = on) }

    /** The seven gauges (FR-STA-022), recomputed like the cards. */
    val gauges: StateFlow<List<com.yourfinanceapp.rules.statistics.Gauge>> = com.yourfinanceapp.app.core.db.DataChanges.observe(db)
        .debounce(120).mapLatest { runCatching { statistics.gauges() }.getOrDefault(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Recomputed when the section, a card's choices, the history or the accounts change. */
    val cards: StateFlow<List<StatCard>?> = combine(_section, options, com.yourfinanceapp.app.core.db.DataChanges.observe(db)) { s, o, _ -> s to o }
        .debounce(120)
        .mapLatest { (section, choice) -> SECTION_CARDS.getValue(section).map { kind -> load(kind, choice) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private suspend fun load(kind: CardKind, choice: CardOptions): StatCard {
        val period = choice.periods[kind] ?: kind.defaultPeriod
        val content = runCatching { loader.content(kind, period ?: PeriodOption.THIS_MONTH, choice) }.getOrNull()
        return StatCard(kind, period, content)
    }
}

/** The content of each statistics card (UI-STA-001), for the statistics area and the home (DEC-168). */
class StatCardLoader @Inject constructor(
    private val db: AppDatabase,
    private val statistics: StatisticsUseCases,
    private val names: DefaultCategoryNames,
) {
    suspend fun content(kind: CardKind, period: PeriodOption, choice: CardOptions = CardOptions()): StatContent? {
        val categories = db.ledger().categories().associateBy { it.id }
        fun category(id: String?) = categories[id]?.let { Named(names.nameOf(it), 0, it.icon) } ?: Named(null, 0)
        fun byCategory(rows: List<com.yourfinanceapp.rules.statistics.KeyAmount>) = rows.map { category(it.key).copy(amountMinor = it.amountMinor) }
        return when (kind) {
            // DEC-171: the trend shows the net worth at the end of each part, so loans and transfers do not move it.
            CardKind.BALANCE_TREND -> StatContent.Trend(statistics.netWorthTrend(period).map { TrendPoint(it.first, it.second) })
            CardKind.BALANCE_BY_ACCOUNT -> {
                val accounts = db.ledger().observeAccountsOnce().associateBy { it.id }
                val rows = statistics.balanceByAccount().mapNotNull { k ->
                    accounts[k.key]?.let { a -> AccountBalance(a.name, a.balanceMinor, a.currency, k.amountMinor, a.shownColor) }
                }
                StatContent.AccountBalances(rows.sumOf { it.localMinor }, rows)
            }
            CardKind.BALANCE_BY_CURRENCY -> StatContent.Currencies(statistics.balanceByCurrency())
            CardKind.PLANNED_BY_CATEGORY -> StatContent.Amounts(byCategory(statistics.plannedByCategory(period)))
            CardKind.PLANNED_TIMELINE -> {
                val plans = db.planning().plannedPayments().associateBy { it.id }
                val occurrences = db.planning().occurrences().associateBy { it.id }
                StatContent.Timeline(statistics.plannedTimeline(period).map {
                    TimelineRow(plans[occurrences[it.id]?.plannedPaymentId]?.name ?: "", it.dueDate, it.amountMinor, it.runningTotalMinor, it.overdue)
                })
            }
            CardKind.BALANCE_FORECAST -> StatContent.ForecastBars(statistics.forecast(period))
            CardKind.CASH_FLOW -> statistics.cashFlowExtras(period).let { (previous, top) -> StatContent.Flow(statistics.cashFlow(period), previous, top) }
            CardKind.CASH_FLOW_TREND -> StatContent.FlowTrend(statistics.cashFlowTrend(period))
            CardKind.PERIOD_COMPARISON -> StatContent.Comparison(choice.comparison, statistics.comparisonLines(period, choice.comparison))
            CardKind.SPENDING_BY_CATEGORY, CardKind.SPENDING_BREAKDOWN ->
                if (choice.byTag) {
                    val tags = db.ledger().tags().associateBy { it.id }
                    StatContent.Spending(true, statistics.expensesByTag(period).map { Named(tags[it.key]?.name, it.amountMinor) })
                } else StatContent.Spending(false, byCategory(statistics.expensesByCategory(period)))
            CardKind.SPENDING_BY_NATURE -> StatContent.Natures(statistics.expensesByNature(period))
            CardKind.CREDIT_UTILIZATION -> StatContent.CreditUse(statistics.creditUtilization())
            CardKind.UTILIZATION_BY_CARD -> StatContent.Cards(statistics.utilizationByCard(period).map { it.second to it.third })
            CardKind.DEBT_TO_INCOME -> StatContent.Ratio(statistics.debtToIncome())
            CardKind.RECURRING_DEBT_PAYMENTS -> StatContent.Amounts(statistics.recurringDebtPayments(period).map { Named(it.first, it.second) })
            CardKind.MONEY_FLOW -> statistics.period(period).let { p ->
                StatContent.Table(statistics.moneyFlowTable(period), (java.time.temporal.ChronoUnit.DAYS.between(p.start, p.end) + 1).toInt())
            }
            CardKind.INCOME_EXPENSE_LEDGER -> statistics.ledger(period).let { StatContent.Ledger(it.incomeMinor, byCategory(it.incomeByCategory), it.expensesMinor, byCategory(it.expensesByCategory)) }
            CardKind.ASSETS -> StatContent.Assets(
                statistics.netWorth(), statistics.netWorthTrend(period).map { TrendPoint(it.first, it.second) }, statistics.assetsByType(), statistics.liquidity(),
            )
            CardKind.LATEST_TRANSACTIONS, CardKind.UPCOMING_PLANNED_PAYMENTS -> null
        }
    }
}
