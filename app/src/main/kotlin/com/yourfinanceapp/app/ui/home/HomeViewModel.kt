package com.yourfinanceapp.app.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.ActionMessages
import com.yourfinanceapp.app.core.Reading.Key.reading
import com.yourfinanceapp.app.core.attempt
import com.yourfinanceapp.app.core.settled
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.pocketedByAccount
import com.yourfinanceapp.app.home.domain.HomeUseCases
import com.yourfinanceapp.app.ui.transactions.TransactionRows
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.home.CardKind
import com.yourfinanceapp.rules.time.PeriodOption
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** A change on the home ended: the text that tells it (BR-XCT-017), and whether it failed. */
data class HomeResult(val text: Int, val error: Boolean)

/** The home on the device data: it is computed again whenever the data under it changes. */
@HiltViewModel
class HomeViewModel @Inject constructor(
    private val db: AppDatabase,
    private val home: HomeUseCases,
    private val names: DefaultCategoryNames,
    private val statistics: com.yourfinanceapp.app.statistics.domain.StatisticsUseCases,
    private val cardsLoader: com.yourfinanceapp.app.ui.statistics.StatCardLoader,
    private val advisor: com.yourfinanceapp.app.statistics.domain.AdviceUseCases,
    private val firstSteps: com.yourfinanceapp.app.home.domain.FirstSteps,
    private val detailedFlow: com.yourfinanceapp.app.ui.statistics.DetailedFlowChoice,
) : ViewModel() {
    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state.asStateFlow()

    /** DEC-322: the figures come in once each time the app opens or somebody signs in, not each time the user comes back to the home. */
    var arrival by mutableStateOf(com.yourfinanceapp.app.ui.components.Arrival())
        private set

    /** The user signed out: the home comes in again for who signs in next. */
    fun left() { arrival = com.yourfinanceapp.app.ui.components.Arrival() }

    /** Waits until the home has everything the phone has by now: whoever waits for it opens it whole. */
    suspend fun ready() {
        if (state.value.loading) state.first { !it.loading } else withContext(Dispatchers.Default) { compute() }
    }

    /** One computation at a time: the last one to start is the last one to be shown. */
    private val computing = Mutex()

    /** The choices inside the statistics cards of the home (by tag, comparison view, how income is grouped), as in the statistics area. */
    private val choice = MutableStateFlow(com.yourfinanceapp.app.ui.statistics.CardOptions(detailed = detailedFlow.on))

    fun byTag(on: Boolean) { choice.value = choice.value.copy(byTag = on) }
    fun comparison(view: com.yourfinanceapp.rules.statistics.ComparisonView) { choice.value = choice.value.copy(comparison = view) }
    fun income(view: com.yourfinanceapp.rules.statistics.IncomeView) { choice.value = choice.value.copy(income = view) }
    fun nature(view: com.yourfinanceapp.rules.statistics.Nature?) { choice.value = choice.value.copy(nature = view) }

    /** FR-STA-025: the same choice as in the statistics area. */
    fun detailed(on: Boolean) { detailedFlow.on = on }

    init {
        viewModelScope.launch { detailedFlow.observe().collect { on -> choice.value = choice.value.copy(detailed = on) } }
        // Away from the thread that draws: when the app opens, that one is busy with everything around the home.
        viewModelScope.launch(Dispatchers.Default) {
            // Any write to the finance tables (the first download included) recomputes what the home shows.
            kotlinx.coroutines.flow.combine(com.yourfinanceapp.app.core.db.DataChanges.observe(db), choice) { _, c -> c }
                // The writes of one change are computed together; what the phone already has when the app opens waits for nothing.
                .settled(key = { it })
                // A change that comes while the home is computed waits for it to end: cancelling it, a row of changes would leave nothing to see.
                .conflate()
                .collect { compute() }
        }
    }

    private suspend fun compute() = computing.withLock {
        _state.value = attempt { load() }.getOrElse { e ->
            android.util.Log.w("YourFinanceApp", "home not loaded: ${e.javaClass.simpleName}")
            _state.value.copy(loading = false)
        }
    }

    /** Every figure at the same time and away from the thread that draws, over data that is read once (NFR-PERF-001). */
    private suspend fun load(): HomeState = reading {
        val rows = TransactionRows.of(db, names)
        val today = home.today()
        val latest = async { home.latestTransactions().map { rows.of(it) } }
        val gauges = async { home.gauges() }
        val advice = async { attempt { advisor.view().advice }.getOrDefault(emptyList()) }
        val steps = async { attempt { firstSteps.view() }.getOrNull() }
        val netWorth = async { attempt { statistics.netWorth().netMinor }.getOrNull() }
        val available = async { attempt { statistics.available() }.getOrNull() }
        val missing = async { attempt { statistics.withoutRate() }.getOrDefault(emptyList()) }
        // DEC-185: the latest transactions card is fixed, never among the movable or addable ones.
        val cards = home.view().cards.filterNot { it == CardKind.LATEST_TRANSACTIONS }.map { kind -> card(kind, rows, today) }
        HomeState(
            loading = false,
            gauges = gauges.await(),
            advice = advice.await(),
            steps = steps.await(),
            accounts = home.shownAccounts(),
            ownAccounts = db.ledger().observeAccountsOnce().filter { it.ownerId == null }.sortedBy { it.nameKey },
            cards = cards.awaitAll(),
            addable = home.catalog().filterNot { it.onHome }.map { it.kind }.filterNot { it == CardKind.LATEST_TRANSACTIONS },
            latest = latest.await(),
            netWorthMinor = netWorth.await(),
            availableMinor = available.await(),
            missing = missing.await(),
            pocketed = db.pockets().pocketedByAccount(),
        )
    }

    private fun CoroutineScope.card(kind: CardKind, rows: TransactionRows, today: java.time.LocalDate) = async {
        val categories = rows.categories
        val period = home.period(kind)
        when (kind) {
            CardKind.SPENDING_BREAKDOWN -> HomeCard.Spending(
                period, home.spendingBreakdown().sortedByDescending { it.amountMinor }.map { Slice(rows.name(categories[it.key]), categories[it.key]?.icon, it.amountMinor) },
            )
            CardKind.UPCOMING_PLANNED_PAYMENTS -> HomeCard.Upcoming(
                period,
                home.upcomingPlannedPayments().mapNotNull { o ->
                    val plan = db.plans().payment(o.plannedPaymentId) ?: return@mapNotNull null
                    UpcomingRow(o.id, plan.name, plan.type, o.dueDate, o.amountMinor(plan), plan.currency, categories[plan.categoryId]?.icon, java.time.LocalDate.parse(o.dueDate) < today)
                },
            )
            else -> HomeCard.Statistic(kind, period, attempt { cardsLoader.content(kind, period ?: kind.defaultPeriod ?: PeriodOption.THIS_MONTH, choice.value) }.getOrNull())
        }
    }

    private fun <T> act(action: Action?, change: suspend () -> RuleResult<T>, done: (HomeResult) -> Unit) {
        viewModelScope.launch {
            val result = change()
            if (action != null || result is RuleResult.Rejected) {
                val text = if (action != null) ActionMessages.of(action, result) else ActionMessages.of(Action.HOME_CARDS_CHANGED, result)
                done(HomeResult(text, result is RuleResult.Rejected))
            }
            compute()
        }
    }

    /** FR-HOM-016: the user does not want the first steps. */
    fun hideSteps(done: (HomeResult) -> Unit) {
        firstSteps.hide()
        _state.value = _state.value.copy(steps = null)
        done(HomeResult(com.yourfinanceapp.app.R.string.steps_hidden, false))
    }

    /** BR-STA-018: hides a piece of advice for a while. */
    fun hide(advice: com.yourfinanceapp.rules.statistics.Advice, done: (HomeResult) -> Unit) {
        viewModelScope.launch {
            advisor.hide(advice)
            done(HomeResult(com.yourfinanceapp.app.R.string.adv_hidden, false))
            _state.value = _state.value.copy(advice = attempt { advisor.view().advice }.getOrDefault(emptyList()))
        }
    }

    fun add(kind: CardKind, done: (HomeResult) -> Unit) = act(Action.HOME_CARD_ADDED, { home.add(kind) }, done)
    fun remove(kind: CardKind, done: (HomeResult) -> Unit) = act(Action.HOME_CARD_REMOVED, { home.remove(kind) }, done)
    fun move(kind: CardKind, index: Int, done: (HomeResult) -> Unit) = act(null, { home.move(kind, index) }, done)
    fun setPeriod(kind: CardKind, period: PeriodOption, done: (HomeResult) -> Unit) = act(Action.HOME_CARD_PERIOD, { home.setPeriod(kind, period) }, done)
    fun select(accountId: String, done: (HomeResult) -> Unit) = act(Action.HOME_CARDS_CHANGED, { home.selectAccount(accountId) }, done)
    fun deselect(accountId: String, done: (HomeResult) -> Unit) = act(Action.HOME_CARDS_CHANGED, { home.deselectAccount(accountId) }, done)
}
