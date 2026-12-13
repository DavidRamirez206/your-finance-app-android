package com.yourfinanceapp.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.ActionMessages
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.home.domain.HomeUseCases
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.home.CardKind
import com.yourfinanceapp.rules.time.PeriodOption
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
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
    private val streaks: com.yourfinanceapp.app.streaks.domain.StreakReporter,
) : ViewModel() {
    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state.asStateFlow()

    /** The choices inside the statistics cards of the home (by tag, comparison view), as in the statistics area. */
    private val choice = MutableStateFlow(com.yourfinanceapp.app.ui.statistics.CardOptions())

    fun byTag(on: Boolean) { choice.value = choice.value.copy(byTag = on) }
    fun comparison(view: com.yourfinanceapp.rules.statistics.ComparisonView) { choice.value = choice.value.copy(comparison = view) }

    init {
        viewModelScope.launch {
            @OptIn(kotlinx.coroutines.FlowPreview::class)
            // Any write to the finance tables (the first download included) recomputes what the home shows.
            kotlinx.coroutines.flow.combine(com.yourfinanceapp.app.core.db.DataChanges.observe(db), choice) { _, c -> c }
                .debounce(120)
                .collectLatest {
                    _state.value = runCatching { load() }.getOrElse { e ->
                        android.util.Log.w("YourFinanceApp", "home not loaded: ${e.javaClass.simpleName}")
                        _state.value.copy(loading = false)
                    }
                }
        }
        // The streak comes from the reporter, which hears it when the opening is told (DEC-158).
        viewModelScope.launch { streaks.current.collect { n -> if (n != null) _state.value = _state.value.copy(streak = n) } }
        viewModelScope.launch { if (streaks.current.value == null) streaks.refresh() }
    }

    /** The streak touched: its celebration plays again with the current number. */
    fun celebrateStreak() {
        streaks.celebrate()
    }

    private suspend fun load(): HomeState {
        val categories = db.ledger().categories().associateBy { it.id }
        val accounts = db.ledger().observeAccountsOnce().associateBy { it.id }
        fun name(category: CategoryEntity?): String? = category?.let { names.nameOf(it) }
        val view = home.view()
        val cards = view.cards.map { kind ->
            when (kind) {
                CardKind.SPENDING_BREAKDOWN -> HomeCard.Spending(
                    home.period(kind),
                    home.spendingBreakdown().sortedByDescending { it.amountMinor }.map { Slice(name(categories[it.key]), categories[it.key]?.icon, it.amountMinor) },
                )
                CardKind.LATEST_TRANSACTIONS -> HomeCard.Latest(
                    home.latestTransactions().map { t ->
                        val category = categories[t.categoryId]
                        TransactionRow(
                            t.id, t.type, name(category), category?.icon,
                            accounts[t.accountId ?: t.sourceAccountId]?.name, accounts[t.destinationAccountId]?.name,
                            t.amountMinor, t.currency, t.note, t.recordedAt, t.recordedZone,
                        )
                    },
                )
                CardKind.UPCOMING_PLANNED_PAYMENTS -> HomeCard.Upcoming(
                    home.period(kind),
                    home.upcomingPlannedPayments().mapNotNull { o ->
                        val plan = db.plans().payment(o.plannedPaymentId) ?: return@mapNotNull null
                        UpcomingRow(o.id, plan.name, plan.type, o.dueDate, plan.amountMinor, plan.currency, categories[plan.categoryId]?.icon)
                    },
                )
                else -> HomeCard.Statistic(kind, home.period(kind), runCatching { cardsLoader.content(kind, home.period(kind) ?: kind.defaultPeriod ?: com.yourfinanceapp.rules.time.PeriodOption.THIS_MONTH, choice.value) }.getOrNull())
            }
        }
        return HomeState(
            loading = false,
            gauges = home.gauges(),
            accounts = home.shownAccounts(),
            ownAccounts = accounts.values.filter { it.ownerId == null }.sortedBy { it.nameKey },
            // DEC-185: the latest transactions card is fixed, never among the movable or addable ones.
            cards = cards.filterNot { it.kind == CardKind.LATEST_TRANSACTIONS },
            addable = home.catalog().filterNot { it.onHome }.map { it.kind }.filterNot { it == CardKind.LATEST_TRANSACTIONS },
            latest = home.latestTransactions().map { t ->
                val category = categories[t.categoryId]
                TransactionRow(t.id, t.type, name(category), category?.icon, accounts[t.accountId ?: t.sourceAccountId]?.name, accounts[t.destinationAccountId]?.name,
                    t.amountMinor, t.currency, t.note, t.recordedAt, t.recordedZone)
            },
            netWorthMinor = runCatching { statistics.netWorth().netMinor }.getOrNull(),
            availableMinor = runCatching { statistics.available() }.getOrNull(),
            streak = _state.value.streak,
        )
    }

    private fun <T> act(action: Action?, change: suspend () -> RuleResult<T>, done: (HomeResult) -> Unit) {
        viewModelScope.launch {
            val result = change()
            if (action != null || result is RuleResult.Rejected) {
                val text = if (action != null) ActionMessages.of(action, result) else ActionMessages.of(Action.HOME_CARDS_CHANGED, result)
                done(HomeResult(text, result is RuleResult.Rejected))
            }
            _state.value = runCatching { load() }.getOrElse { _state.value }
        }
    }

    fun add(kind: CardKind, done: (HomeResult) -> Unit) = act(Action.HOME_CARD_ADDED, { home.add(kind) }, done)
    fun remove(kind: CardKind, done: (HomeResult) -> Unit) = act(Action.HOME_CARD_REMOVED, { home.remove(kind) }, done)
    fun move(kind: CardKind, index: Int, done: (HomeResult) -> Unit) = act(null, { home.move(kind, index) }, done)
    fun setPeriod(kind: CardKind, period: PeriodOption, done: (HomeResult) -> Unit) = act(Action.HOME_CARD_PERIOD, { home.setPeriod(kind, period) }, done)
    fun select(accountId: String, done: (HomeResult) -> Unit) = act(Action.HOME_CARDS_CHANGED, { home.selectAccount(accountId) }, done)
    fun deselect(accountId: String, done: (HomeResult) -> Unit) = act(Action.HOME_CARDS_CHANGED, { home.deselectAccount(accountId) }, done)
}
