package com.yourfinanceapp.app.ui.statistics

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.home.domain.HomeUseCases
import com.yourfinanceapp.app.settings.domain.SettingsUseCases
import com.yourfinanceapp.app.statistics.domain.CardUse
import com.yourfinanceapp.app.statistics.domain.AdviceUseCases
import com.yourfinanceapp.app.statistics.domain.AdviceView
import com.yourfinanceapp.app.statistics.domain.StatisticsUseCases
import com.yourfinanceapp.app.ui.catalog.fullName
import com.yourfinanceapp.app.ui.shell.StatisticsSection
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.home.CardKind
import com.yourfinanceapp.rules.statistics.Advice
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.statistics.CashFlow
import com.yourfinanceapp.rules.statistics.CashLine
import com.yourfinanceapp.rules.statistics.CashStatement
import com.yourfinanceapp.rules.statistics.ComparisonView
import com.yourfinanceapp.rules.statistics.CurrencyBalance
import com.yourfinanceapp.rules.statistics.DebtToIncomeRatio
import com.yourfinanceapp.rules.statistics.Forecast
import com.yourfinanceapp.rules.statistics.IncomeView
import com.yourfinanceapp.rules.statistics.MoneyFlowTable
import com.yourfinanceapp.rules.statistics.Nature
import com.yourfinanceapp.rules.statistics.NetWorth
import com.yourfinanceapp.rules.statistics.SmallSpending
import com.yourfinanceapp.rules.statistics.Utilization
import com.yourfinanceapp.rules.time.Period
import com.yourfinanceapp.rules.time.PeriodOption
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.math.BigDecimal
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import com.yourfinanceapp.app.core.Reading.Key.reading
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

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
    /** The cash flow; with a [statement], the detailed one is active and is what the card shows (FR-STA-025). */
    data class Flow(
        val flow: CashFlow, val previousNetMinor: Long? = null, val topDay: Pair<LocalDate, Long>? = null, val statement: Statement? = null,
        /** BR-STA-011: the period has not ended, so it is compared with the same days of the previous one. */ val sameDays: Boolean = false,
    ) : StatContent
    data class FlowTrend(val points: List<Pair<Period, CashFlow>>) : StatContent
    data class Comparison(val view: ComparisonView, val lines: List<List<Long>>) : StatContent
    /** Where the money goes, with what was spent in each part of the period and its largest expenses (FR-STA-013). */
    data class Spending(val byTag: Boolean, val rows: List<Named>, val trend: List<TrendPoint> = emptyList(), val largest: List<LargestExpense> = emptyList()) : StatContent
    data class Income(val view: IncomeView, val rows: List<Named>) : StatContent
    /** What must, need and want add up to; of the chosen [view], or of everything without one, its trend and its main categories (FR-STA-014). */
    data class Natures(val rows: Map<Nature, Long>, val view: Nature? = null, val trend: List<TrendPoint> = emptyList(), val categories: List<Named> = emptyList()) : StatContent
    /** The small expenses and where they go; [spending] is null while the user has recorded none (FR-STA-026). */
    data class Small(val spending: SmallSpending?, val rows: List<SmallRow>, val suggestedMinor: Long?, val chosen: Boolean) : StatContent
    data class CreditUse(val utilization: Utilization?) : StatContent
    data class Cards(val rows: List<CardUse>) : StatContent
    data class Ratio(val ratio: DebtToIncomeRatio) : StatContent
    data class Table(val table: MoneyFlowTable) : StatContent
    data class Ledger(val incomeMinor: Long, val income: List<Named>, val expensesMinor: Long, val expenses: List<Named>) : StatContent
    data class Assets(val worth: NetWorth, val trend: List<TrendPoint>, val byType: List<Pair<AccountType, Long>>, val liquidity: BigDecimal?) : StatContent
}

/** BR-STA-013: one of the largest expenses; [transactionId] is null for a part of an expense somebody else paid, which has no movement of the user. */
data class LargestExpense(val transactionId: String?, val category: Named, val note: String?, val date: LocalDate)

/** FR-STA-025: the detailed cash flow of [period], each line with the name of its category when it has one. */
data class Statement(val period: Period, val cash: CashStatement, val lines: List<Pair<CashLine, Named>>)

/** A category of the small expenses, with how many of them it has. */
data class SmallRow(val category: Named, val count: Int)

data class TimelineRow(val name: String, val dueDate: LocalDate, val amountMinor: Long, val runningMinor: Long, val overdue: Boolean)

/** One card of a section with its period (FR-STA-023); [content] is null while it is computed. */
data class StatCard(val kind: CardKind, val period: PeriodOption?, val content: StatContent?)

/** The cards of each section (FR-STA-001, UI-STA-001). */
val SECTION_CARDS: Map<StatisticsSection, List<CardKind>> = mapOf(
    // The gauges are not cards: the section shows the seven of them with how each is computed.
    StatisticsSection.GAUGES to emptyList(),
    // Neither is the advice: each piece has its own reason (FR-STA-027).
    StatisticsSection.ADVICE to emptyList(),
    StatisticsSection.BALANCE to listOf(CardKind.BALANCE_TREND, CardKind.BALANCE_BY_ACCOUNT, CardKind.BALANCE_BY_CURRENCY),
    StatisticsSection.OUTLOOK to listOf(CardKind.BALANCE_FORECAST, CardKind.PLANNED_BY_CATEGORY, CardKind.PLANNED_TIMELINE),
    StatisticsSection.CASH_FLOW to listOf(CardKind.CASH_FLOW, CardKind.INCOME_BY_SOURCE, CardKind.CASH_FLOW_TREND, CardKind.PERIOD_COMPARISON),
    StatisticsSection.SPENDING to listOf(CardKind.SPENDING_BY_CATEGORY, CardKind.SMALL_EXPENSES, CardKind.SPENDING_BY_NATURE),
    StatisticsSection.CREDIT to listOf(CardKind.CREDIT_UTILIZATION, CardKind.UTILIZATION_BY_CARD, CardKind.DEBT_TO_INCOME, CardKind.RECURRING_DEBT_PAYMENTS),
    StatisticsSection.REPORTS to listOf(CardKind.MONEY_FLOW, CardKind.INCOME_EXPENSE_LEDGER),
    StatisticsSection.ASSETS to listOf(CardKind.ASSETS),
)

/** What the user chose on a card beyond its period: the comparison view, spending by tag, how income is grouped, the detailed cash flow and the nature looked at. */
data class CardOptions(
    val comparison: ComparisonView = ComparisonView.CASH_FLOW, val byTag: Boolean = false, val income: IncomeView = IncomeView.CATEGORY, val detailed: Boolean = false,
    /** FR-STA-014: null for every expense. */ val nature: Nature? = null,
)

/** FR-STA-025: whether the user activated the detailed cash flow; it stays on this device until they turn it off. */
class DetailedFlowChoice @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("statistics", Context.MODE_PRIVATE)

    var on: Boolean
        get() = prefs.getBoolean(KEY, false)
        set(value) = prefs.edit().putBoolean(KEY, value).apply()

    /** The choice now and each time it changes, so the home and the statistics area always show the same one. */
    fun observe(): kotlinx.coroutines.flow.Flow<Boolean> = kotlinx.coroutines.flow.callbackFlow {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == KEY) trySend(on) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(on)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    private companion object {
        const val KEY = "detailed_cash_flow"
    }
}

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class StatisticsViewModel @Inject constructor(
    private val db: AppDatabase,
    private val loader: StatCardLoader,
    private val statistics: StatisticsUseCases,
    private val home: HomeUseCases,
    private val detailedFlow: DetailedFlowChoice,
    private val settings: SettingsUseCases,
    private val advisor: AdviceUseCases,
) : ViewModel() {
    private val _section = MutableStateFlow(StatisticsSection.BALANCE)
    val section: StateFlow<StatisticsSection> = _section.asStateFlow()
    private val options = MutableStateFlow(CardOptions(detailed = detailedFlow.on))

    init { viewModelScope.launch { detailedFlow.observe().collect { on -> options.value = options.value.copy(detailed = on) } } }

    fun open(section: StatisticsSection) { _section.value = section }

    /** FR-STA-023, DEC-153: the period stays with the card, here and on the home; saving it computes the card again. */
    fun period(kind: CardKind, option: PeriodOption) { viewModelScope.launch { home.setPeriod(kind, option) } }
    fun comparison(view: ComparisonView) { options.value = options.value.copy(comparison = view) }
    fun byTag(on: Boolean) { options.value = options.value.copy(byTag = on) }
    fun income(view: IncomeView) { options.value = options.value.copy(income = view) }
    fun nature(view: Nature?) { options.value = options.value.copy(nature = view) }
    fun detailed(on: Boolean) { detailedFlow.on = on }

    /** FR-STA-026: up to how much an expense is small, null for the suggested limit; it changes on every device of the user. */
    fun smallLimit(limitMinor: Long?, done: (text: Int, error: Boolean) -> Unit) {
        viewModelScope.launch {
            when (val saved = settings.setSmallExpenseLimit(limitMinor, db.currencies().local()?.code ?: return@launch)) {
                is RuleResult.Ok -> done(R.string.sta_small_limit_saved, false)
                is RuleResult.Rejected -> done(UserMessages.refusal(saved.violation.ruleId, saved.violation.detail), true)
            }
        }
    }

    /** Counts what the user hid or brought back, so the advice is computed again. */
    private val hiding = MutableStateFlow(0)

    /** FR-STA-027: null until it is known. */
    val advice: StateFlow<AdviceView?> = combine(com.yourfinanceapp.app.core.db.DataChanges.observe(db), hiding) { _, n -> n }
        .debounce(120).mapLatest { runCatching { reading { advisor.view() } }.getOrDefault(AdviceView()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun hideAdvice(advice: Advice, done: (text: Int, error: Boolean) -> Unit) {
        viewModelScope.launch { advisor.hide(advice); hiding.value++; done(R.string.adv_hidden, false) }
    }

    fun showHiddenAdvice() { advisor.showAll(); hiding.value++ }

    /** The seven gauges (FR-STA-022), recomputed like the cards. */
    val gauges: StateFlow<List<com.yourfinanceapp.rules.statistics.Gauge>> = com.yourfinanceapp.app.core.db.DataChanges.observe(db)
        .debounce(120).mapLatest { runCatching { reading { statistics.gauges() } }.getOrDefault(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** BR-CUR-008: the currencies the balances leave out for lack of a rate. */
    val missing: StateFlow<List<String>> = com.yourfinanceapp.app.core.db.DataChanges.observe(db)
        .debounce(120).mapLatest { runCatching { reading { statistics.withoutRate() } }.getOrDefault(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Recomputed when the section, a card's choices, the history or the accounts change. */
    val cards: StateFlow<List<StatCard>?> = combine(_section, options, com.yourfinanceapp.app.core.db.DataChanges.observe(db)) { s, o, _ -> s to o }
        .debounce(120)
        // The cards of a section share what they read and are computed at the same time (NFR-PERF-005).
        .mapLatest { (section, choice) -> reading { SECTION_CARDS.getValue(section).map { kind -> async { load(kind, choice) } }.awaitAll() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private suspend fun load(kind: CardKind, choice: CardOptions): StatCard {
        val period = home.period(kind)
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
            CardKind.CASH_FLOW -> statistics.cashFlowExtras(period).let { (previous, sameDays, top) ->
                val statement = if (choice.detailed) statistics.cashStatement(period).let { (days, cash) ->
                    Statement(days, cash, cash.lines.map { it.line to category(it.categoryId).copy(amountMinor = it.amountMinor) })
                } else null
                StatContent.Flow(statistics.cashFlow(period), previous, top, statement, sameDays)
            }
            CardKind.INCOME_BY_SOURCE -> statistics.incomeBySource(period, choice.income).let { rows ->
                StatContent.Income(choice.income, when (choice.income) {
                    IncomeView.CATEGORY -> byCategory(rows)
                    IncomeView.PAYER -> db.counterparties().all().associateBy { it.id }.let { people -> rows.map { Named(people[it.key]?.let(::fullName), it.amountMinor) } }
                    IncomeView.TAG -> db.ledger().tags().associateBy { it.id }.let { tags -> rows.map { Named(tags[it.key]?.name, it.amountMinor) } }
                })
            }
            CardKind.CASH_FLOW_TREND -> StatContent.FlowTrend(statistics.cashFlowTrend(period))
            CardKind.PERIOD_COMPARISON -> StatContent.Comparison(choice.comparison, statistics.comparisonLines(period, choice.comparison))
            CardKind.SPENDING_BY_CATEGORY, CardKind.SPENDING_BREAKDOWN -> {
                val rows = if (choice.byTag) {
                    val tags = db.ledger().tags().associateBy { it.id }
                    statistics.expensesByTag(period).map { Named(tags[it.key]?.name, it.amountMinor) }
                } else byCategory(statistics.expensesByCategory(period))
                val largest = statistics.topExpenses(period).map { (expense, minor) ->
                    val movement = db.ledger().transaction(expense.id)
                    LargestExpense(movement?.id, category(expense.categoryId).copy(amountMinor = minor), movement?.note, expense.date)
                }
                StatContent.Spending(choice.byTag, rows, statistics.cashFlowTrend(period).map { (part, flow) -> TrendPoint(part, flow.expensesMinor) }, largest)
            }
            CardKind.SPENDING_BY_NATURE -> statistics.spendingOf(choice.nature, period).let { (trend, main) ->
                StatContent.Natures(statistics.expensesByNature(period), choice.nature, trend.map { TrendPoint(it.first, it.second) }, byCategory(main))
            }
            CardKind.SMALL_EXPENSES -> statistics.smallExpenses(period).let { view ->
                StatContent.Small(view.spending, view.spending?.groups.orEmpty().map { SmallRow(category(it.categoryId).copy(amountMinor = it.totalMinor), it.count) }, view.suggestedMinor, view.chosen)
            }
            CardKind.CREDIT_UTILIZATION -> StatContent.CreditUse(statistics.creditUtilization())
            CardKind.UTILIZATION_BY_CARD -> StatContent.Cards(statistics.utilizationByCard(period))
            CardKind.DEBT_TO_INCOME -> StatContent.Ratio(statistics.debtToIncome())
            CardKind.RECURRING_DEBT_PAYMENTS -> StatContent.Amounts(statistics.recurringDebtPayments(period).map { Named(it.first, it.second) })
            CardKind.MONEY_FLOW -> StatContent.Table(statistics.moneyFlowTable(period))
            CardKind.INCOME_EXPENSE_LEDGER -> statistics.ledger(period).let { StatContent.Ledger(it.incomeMinor, byCategory(it.incomeByCategory), it.expensesMinor, byCategory(it.expensesByCategory)) }
            CardKind.ASSETS -> StatContent.Assets(
                statistics.netWorth(), statistics.netWorthTrend(period).map { TrendPoint(it.first, it.second) }, statistics.assetsByType(), statistics.liquidity(),
            )
            CardKind.LATEST_TRANSACTIONS, CardKind.UPCOMING_PLANNED_PAYMENTS -> null
        }
    }
}
