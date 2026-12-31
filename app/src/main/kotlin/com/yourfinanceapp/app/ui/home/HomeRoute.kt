package com.yourfinanceapp.app.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import kotlinx.coroutines.launch
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.ui.common.LocalNavigator
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.shell.StatisticsSection
import com.yourfinanceapp.rules.home.CardKind
import com.yourfinanceapp.rules.statistics.GaugeKind

/**
 * The home wired to its data, the other screens and the result messages. [onLoaded] once it shows what the user has; its figures
 * rise into their places the first time it can be seen with them (DEC-322), and [onStill] tells that they are there.
 */
@Composable
fun HomeRoute(onLoaded: () -> Unit = {}, onStill: () -> Unit = {}, model: HomeViewModel = viewModel()) {
    val state by model.state.collectAsState()
    androidx.compose.runtime.LaunchedEffect(state.loading) { if (!state.loading) onLoaded() }
    val inSight = com.yourfinanceapp.app.ui.components.LocalInSight.current
    androidx.compose.runtime.LaunchedEffect(state.loading, inSight, model.arrival) {
        // Also when the user goes to another screen halfway: the figures are in their places from then on.
        if (!state.loading && inSight) try { model.arrival.begin() } finally { onStill() }
    }
    val navigator = LocalNavigator.current
    val notice = LocalNotice.current
    val told: (HomeResult) -> Unit = { notice.show(it.text, it.error) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val shareTitle = androidx.compose.ui.res.stringResource(com.yourfinanceapp.app.R.string.sta_share)
    androidx.compose.runtime.CompositionLocalProvider(com.yourfinanceapp.app.ui.components.LocalArrival provides model.arrival) { HomeScreen(
        state,
        HomeActions(
            onAdd = { model.add(it, told) },
            onRemove = { model.remove(it, told) },
            onMove = { kind, index -> model.move(kind, index, told) },
            onPeriod = { kind, period -> model.setPeriod(kind, period, told) },
            onSelectAccount = { model.select(it, told) },
            onDeselectAccount = { model.deselect(it, told) },
            onOpenAccount = { navigator.open(Route.AccountDetail(it)) },
            onNewAccount = { navigator.open(Route.EditAccount()) },
            onNewTransaction = { navigator.open(Route.NewTransaction()) },
            onShowMore = { navigator.open(showMore(it)) },
            onGauge = { navigator.open(gaugeRoute(it)) },
            onAdvice = navigator::open,
            onHideAdvice = { model.hide(it, told) },
            onStep = navigator::open,
            onHideSteps = { model.hideSteps(told) },
            onBudgets = { navigator.open(Route.Budgets) },
            onGoals = { navigator.open(Route.Goals) },
            onByTag = model::byTag,
            onAllAccounts = { navigator.open(Route.Accounts) },
            onComparison = model::comparison,
            onIncomeView = model::income,
            onNature = model::nature,
            onDetailed = model::detailed,
            onShare = { _, layer ->
                scope.launch {
                    val bitmap = runCatching { layer.toImageBitmap().asAndroidBitmap() }.getOrNull()
                    val intent = bitmap?.let { runCatching { com.yourfinanceapp.app.ui.common.ShareImage.intent(context, it, shareTitle) }.getOrNull() }
                    if (intent == null || runCatching { context.startActivity(intent) }.isFailure) notice.show(com.yourfinanceapp.app.R.string.msg_c_share_failed, true)
                }
            },
        ),
    ) }
}

/** UI-HOM-004: "Show more" opens the full list, or the statistics section the card belongs to. */
fun showMore(kind: CardKind): Route = when (kind) {
    CardKind.LATEST_TRANSACTIONS -> Route.Records
    CardKind.UPCOMING_PLANNED_PAYMENTS -> Route.PlannedPayments
    CardKind.SPENDING_BREAKDOWN, CardKind.SPENDING_BY_CATEGORY, CardKind.SPENDING_BY_NATURE, CardKind.SMALL_EXPENSES -> Route.Statistics(StatisticsSection.SPENDING)
    CardKind.BALANCE_TREND, CardKind.BALANCE_BY_ACCOUNT, CardKind.BALANCE_BY_CURRENCY -> Route.Statistics(StatisticsSection.BALANCE)
    CardKind.PLANNED_BY_CATEGORY, CardKind.PLANNED_TIMELINE, CardKind.BALANCE_FORECAST -> Route.Statistics(StatisticsSection.OUTLOOK)
    CardKind.CASH_FLOW, CardKind.INCOME_BY_SOURCE, CardKind.CASH_FLOW_TREND, CardKind.PERIOD_COMPARISON -> Route.Statistics(StatisticsSection.CASH_FLOW)
    CardKind.CREDIT_UTILIZATION, CardKind.UTILIZATION_BY_CARD, CardKind.DEBT_TO_INCOME, CardKind.RECURRING_DEBT_PAYMENTS -> Route.Statistics(StatisticsSection.CREDIT)
    CardKind.MONEY_FLOW, CardKind.INCOME_EXPENSE_LEDGER -> Route.Statistics(StatisticsSection.REPORTS)
    CardKind.ASSETS -> Route.Statistics(StatisticsSection.ASSETS)
}

/** UI-HOM-007: a gauge opens its statistics section; receivables and payables open the debts. */
fun gaugeRoute(kind: GaugeKind): Route = when (kind) {
    GaugeKind.BALANCE -> Route.Statistics(StatisticsSection.BALANCE)
    GaugeKind.CASH_FLOW -> Route.Statistics(StatisticsSection.CASH_FLOW)
    GaugeKind.OUTLOOK -> Route.Statistics(StatisticsSection.OUTLOOK)
    GaugeKind.EXPENSES -> Route.Statistics(StatisticsSection.SPENDING)
    GaugeKind.CREDIT -> Route.Statistics(StatisticsSection.CREDIT)
    GaugeKind.RECEIVABLES, GaugeKind.PAYABLES -> Route.Debts
}
