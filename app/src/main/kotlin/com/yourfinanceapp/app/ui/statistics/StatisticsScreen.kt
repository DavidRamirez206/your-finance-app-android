package com.yourfinanceapp.app.ui.statistics

import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.runtime.remember

import androidx.compose.runtime.LaunchedEffect

import androidx.compose.ui.layout.positionInParent

import androidx.compose.ui.layout.onGloballyPositioned

import androidx.compose.ui.text.style.TextOverflow
import com.yourfinanceapp.app.statistics.domain.AdviceView
import com.yourfinanceapp.app.statistics.domain.CardUse
import com.yourfinanceapp.app.ui.components.swipeSections

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.catalog.natureLabel
import com.yourfinanceapp.app.ui.common.Labels
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.Money
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.BarChart
import com.yourfinanceapp.app.ui.components.ChartTip
import com.yourfinanceapp.app.ui.components.BarGroup
import com.yourfinanceapp.app.ui.components.BarRow
import com.yourfinanceapp.app.ui.components.DonutChart
import com.yourfinanceapp.app.ui.components.FittingText
import com.yourfinanceapp.app.ui.components.HorizontalBars
import com.yourfinanceapp.app.ui.components.late
import com.yourfinanceapp.app.ui.components.LegendItem
import com.yourfinanceapp.app.ui.components.LineChart
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.RingGauge
import com.yourfinanceapp.app.ui.components.SearchSheet
import com.yourfinanceapp.app.ui.components.SheetRow
import com.yourfinanceapp.app.ui.home.longDate
import com.yourfinanceapp.app.ui.shell.StatisticsSection
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.theme.figureColor
import com.yourfinanceapp.rules.home.CardKind
import com.yourfinanceapp.rules.statistics.Band
import com.yourfinanceapp.rules.statistics.CashActivity
import com.yourfinanceapp.rules.statistics.CashLine
import com.yourfinanceapp.rules.statistics.ComparisonView
import com.yourfinanceapp.rules.statistics.Gauges
import com.yourfinanceapp.rules.statistics.IncomeView
import com.yourfinanceapp.rules.statistics.Nature
import com.yourfinanceapp.rules.time.PeriodOption
import java.math.BigDecimal

/** What the statistics area does when the user acts on it. */
data class StatisticsActions(
    val onSection: (StatisticsSection) -> Unit = {},
    val onPeriod: (CardKind, PeriodOption) -> Unit = { _, _ -> },
    val onComparison: (ComparisonView) -> Unit = {},
    val onByTag: (Boolean) -> Unit = {},
    val onIncomeView: (IncomeView) -> Unit = {},
    /** FR-STA-025: turns the detailed cash flow on or off; null where it cannot be changed. */
    val onDetailed: ((Boolean) -> Unit)? = null,
    /** FR-STA-026: up to how much an expense is small, null for the suggested limit; null where it is only told. */
    val onSmallLimit: ((Long?) -> Unit)? = null,
    /** FR-STA-027: follows a piece of advice, hides it for a while, and brings the hidden ones back. */
    val onAdvice: (com.yourfinanceapp.app.ui.shell.Route) -> Unit = {},
    /** FR-STA-014: null for every expense. */
    val onNature: (Nature?) -> Unit = {},
    val onHideAdvice: (com.yourfinanceapp.rules.statistics.Advice) -> Unit = {},
    val onHiddenAdvice: () -> Unit = {},
    val onShare: (CardKind, GraphicsLayer) -> Unit = { _, _ -> },
)

@StringRes
fun sectionLabel(section: StatisticsSection): Int = when (section) {
    StatisticsSection.GAUGES -> R.string.menu_gauges
    StatisticsSection.ADVICE -> R.string.menu_advice
    StatisticsSection.BALANCE -> R.string.menu_balance
    StatisticsSection.OUTLOOK -> R.string.menu_outlook
    StatisticsSection.CASH_FLOW -> R.string.menu_cash_flow
    StatisticsSection.SPENDING -> R.string.menu_spending
    StatisticsSection.CREDIT -> R.string.menu_credit
    StatisticsSection.REPORTS -> R.string.menu_reports
    StatisticsSection.ASSETS -> R.string.menu_assets
}

private typealias StringRes = androidx.annotation.StringRes

/** FR-STA-003: what each card shows and how to read it. */
@StringRes
fun explanation(kind: CardKind): Int = when (kind) {
    CardKind.BALANCE_TREND -> R.string.sta_explain_balance_trend
    CardKind.BALANCE_BY_ACCOUNT -> R.string.sta_explain_balance_by_account
    CardKind.BALANCE_BY_CURRENCY -> R.string.sta_explain_balance_by_currency
    CardKind.PLANNED_BY_CATEGORY -> R.string.sta_explain_planned_by_category
    CardKind.PLANNED_TIMELINE -> R.string.sta_explain_planned_timeline
    CardKind.BALANCE_FORECAST -> R.string.sta_explain_balance_forecast
    CardKind.CASH_FLOW -> R.string.sta_explain_cash_flow
    CardKind.INCOME_BY_SOURCE -> R.string.sta_explain_income_by_source
    CardKind.CASH_FLOW_TREND -> R.string.sta_explain_cash_flow_trend
    CardKind.PERIOD_COMPARISON -> R.string.sta_explain_period_comparison
    CardKind.SPENDING_BY_CATEGORY, CardKind.SPENDING_BREAKDOWN -> R.string.sta_explain_spending_by_category
    CardKind.SPENDING_BY_NATURE -> R.string.sta_explain_spending_by_nature
    CardKind.SMALL_EXPENSES -> R.string.sta_explain_small_expenses
    CardKind.CREDIT_UTILIZATION -> R.string.sta_explain_credit_utilization
    CardKind.UTILIZATION_BY_CARD -> R.string.sta_explain_utilization_by_card
    CardKind.DEBT_TO_INCOME -> R.string.sta_explain_debt_to_income
    CardKind.RECURRING_DEBT_PAYMENTS -> R.string.sta_explain_recurring_debt_payments
    CardKind.MONEY_FLOW -> R.string.sta_explain_money_flow
    CardKind.INCOME_EXPENSE_LEDGER -> R.string.sta_explain_income_expense_ledger
    CardKind.ASSETS -> R.string.sta_explain_assets
    CardKind.LATEST_TRANSACTIONS, CardKind.UPCOMING_PLANNED_PAYMENTS -> R.string.sta_no_data
}

/** What [card] shows as it is now: the detailed cash flow is computed in its own way (FR-STA-025). */
@StringRes
private fun explanationOf(card: StatCard): Int =
    if ((card.content as? StatContent.Flow)?.statement != null) R.string.sta_explain_cash_flow_detailed else explanation(card.kind)

private val Income: Color @Composable get() = com.yourfinanceapp.app.ui.theme.LocalAppColors.current.income
private val Expense: Color @Composable get() = com.yourfinanceapp.app.ui.theme.LocalAppColors.current.expense
private val ForecastBlue: Color @Composable get() = palette().first()

/** BR-STA-014: the colors of the gauge bands. */
@Composable
private fun bandColor(band: Band?): Color = when (band) { Band.GOOD -> Income; Band.MEDIUM -> palette()[3]; Band.LOW -> Expense; null -> MaterialTheme.colorScheme.outline }

@Composable
private fun palette(): List<Color> = com.yourfinanceapp.app.ui.theme.LocalThemeChoice.current.let { choice ->
    com.yourfinanceapp.app.ui.theme.Palettes.series(choice.feminine, choice.dark, choice.darkIconColors).map { com.yourfinanceapp.app.ui.theme.hex(it) }
}

/** The sections whose figures come from what the accounts hold. */
private val WITH_BALANCES = setOf(StatisticsSection.GAUGES, StatisticsSection.BALANCE, StatisticsSection.OUTLOOK, StatisticsSection.ASSETS)

/** UI-STA-001: section chips over the cards of the chosen section, each with its period, explanation and share. */
@Composable
fun StatisticsScreen(section: StatisticsSection, cards: List<StatCard>?, actions: StatisticsActions, gauges: List<com.yourfinanceapp.rules.statistics.Gauge> = emptyList(), onGauge: (com.yourfinanceapp.rules.statistics.GaugeKind) -> Unit = {}, advice: AdviceView? = null, missing: List<String> = emptyList()) {
    Column(Modifier.fillMaxSize().testTag("statistics")) {
        val chips = rememberScrollState()
        val sections = StatisticsSection.entries
        // The chip of the section shown stays in view, also when the section changes by a swipe.
        val chipX = remember { mutableMapOf<StatisticsSection, Int>() }
        LaunchedEffect(section) { chipX[section]?.let { chips.animateScrollTo((it - 120).coerceAtLeast(0)) } }
        Row(Modifier.fillMaxWidth().horizontalScroll(chips).padding(horizontal = Spacing.l, vertical = Spacing.s), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            sections.forEach { s ->
                AppChip(stringResource(sectionLabel(s)), s == section, { actions.onSection(s) },
                    Modifier.testTag("sta-section-${s.name.lowercase()}").onGloballyPositioned { chipX[s] = it.positionInParent().x.toInt() })
            }
        }
        LazyColumn(Modifier.fillMaxSize().swipeSections(section.ordinal, sections.size) { actions.onSection(sections[it]) }.testTag("sta-content"), contentPadding = PaddingValues(start = Spacing.l, end = Spacing.l, bottom = Spacing.xxl), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
            // BR-CUR-008: over the figures that add up the balances.
            if (section in WITH_BALANCES && missing.isNotEmpty()) item(key = "missing") { com.yourfinanceapp.app.ui.currencies.MissingRates(missing) }
            if (section == StatisticsSection.GAUGES) {
                item(key = "gauges-intro") { Text(stringResource(R.string.sta_gauges_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(gauges, key = { it.kind.name }) { gauge -> GaugeCard(gauge, Modifier.animateItem()) { onGauge(gauge.kind) } }
            }
            if (section == StatisticsSection.ADVICE && advice != null) {
                item(key = "advice-intro") { Text(stringResource(R.string.adv_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (advice.advice.isEmpty()) item(key = "advice-none") {
                    Text(stringResource(if (advice.enoughDays) R.string.adv_none else R.string.adv_soon), Modifier.testTag("advice-none"), style = MaterialTheme.typography.bodyLarge)
                }
                items(advice.advice, key = { it.key }) { one -> AdviceCard(one, actions.onAdvice, Modifier.animateItem(), onHide = { actions.onHideAdvice(one) }) }
                if (advice.hidden > 0) item(key = "advice-hidden") {
                    QuietButton(stringResource(R.string.adv_show_hidden, advice.hidden), actions.onHiddenAdvice, Modifier.testTag("advice-show-hidden"))
                }
            }
            items(cards.orEmpty(), key = { it.kind.code }) { card -> StatCardView(card, actions, Modifier.animateItem()) }
        }
    }
}

@Composable
private fun StatCardView(card: StatCard, actions: StatisticsActions, modifier: Modifier) {
    var explaining by rememberSaveable(card.kind) { mutableStateOf(false) }
    var choosing by rememberSaveable(card.kind) { mutableStateOf(false) }
    val layer = rememberGraphicsLayer()
    // BR-XCT-011: the image shows the card as it is displayed, amounts masked when they are hidden.
    AppCard(modifier.fillMaxWidth().drawWithContent { layer.record { this@drawWithContent.drawContent() }; drawLayer(layer) }.testTag("sta-card-${card.kind.code}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(Labels.card(card.kind)), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            IconButton({ explaining = !explaining }, Modifier.size(40.dp).testTag("sta-explain-${card.kind.code}")) { AppIcon("act_info", stringResource(R.string.sta_explain)) }
            IconButton({ actions.onShare(card.kind, layer) }, Modifier.size(40.dp).testTag("sta-share-${card.kind.code}")) { AppIcon("act_share", stringResource(R.string.sta_share)) }
        }
        AnimatedVisibility(explaining) {
            Column {
                Text(stringResource(explanationOf(card)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("sta-explanation-${card.kind.code}"))
                if (card.kind in TOUCHABLE) Text(stringResource(R.string.sta_touch_hint), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = Spacing.xs).testTag("sta-touch-hint-${card.kind.code}"))
            }
        }
        card.period?.let { p ->
            if (card.kind.periods.options.isNotEmpty()) QuietButton(stringResource(Labels.period(p)), { choosing = true }, Modifier.testTag("sta-period-${card.kind.code}"))
        }
        when (val c = card.content) {
            null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            else -> StatCardBody(c, actions)
        }
    }
    if (choosing) SearchSheet(stringResource(R.string.sta_period), card.kind.periods.options.map { SheetRow(it.code, stringResource(Labels.period(it)), selected = it == card.period) },
        onPick = { code -> choosing = false; PeriodOption.entries.firstOrNull { it.code == code }?.let { actions.onPeriod(card.kind, it) } }, onDismiss = { choosing = false }, tag = "sta-periods")
}

/** FR-STA-003: a gauge with what it measures and how it is computed. */
@Composable
private fun GaugeCard(gauge: com.yourfinanceapp.rules.statistics.Gauge, modifier: Modifier, onClick: () -> Unit) {
    AppCard(modifier.fillMaxWidth().testTag("sta-gauge-${gauge.kind.name.lowercase()}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            com.yourfinanceapp.app.ui.components.GaugeDial(gauge, Modifier.width(112.dp), onClick = onClick)
            Spacer(Modifier.width(Spacing.m))
            Column(Modifier.weight(1f)) {
                Text(stringResource(Labels.gauge(gauge.kind)), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(stringResource(gaugeExplanation(gauge.kind)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@StringRes
fun gaugeExplanation(kind: com.yourfinanceapp.rules.statistics.GaugeKind): Int = when (kind) {
    com.yourfinanceapp.rules.statistics.GaugeKind.BALANCE -> R.string.gauge_explain_balance
    com.yourfinanceapp.rules.statistics.GaugeKind.CASH_FLOW -> R.string.gauge_explain_cash_flow
    com.yourfinanceapp.rules.statistics.GaugeKind.OUTLOOK -> R.string.gauge_explain_outlook
    com.yourfinanceapp.rules.statistics.GaugeKind.EXPENSES -> R.string.gauge_explain_expenses
    com.yourfinanceapp.rules.statistics.GaugeKind.CREDIT -> R.string.gauge_explain_credit
    com.yourfinanceapp.rules.statistics.GaugeKind.RECEIVABLES -> R.string.gauge_explain_receivables
    com.yourfinanceapp.rules.statistics.GaugeKind.PAYABLES -> R.string.gauge_explain_payables
}

@Composable
private fun Empty() = Text(stringResource(R.string.sta_no_data), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("sta-empty"))

private fun percentText(value: BigDecimal?, decimal: (BigDecimal) -> String): String = value?.let { "${decimal(it)} %" } ?: "–"

/**
 * FR-STA-016, DEC-231: each card by itself, its bar going from nothing to its whole limit: what it owes now, in words
 * and in its own currency, and below its use in the period.
 */
@Composable
private fun CardUses(rows: List<CardUse>) {
    val display = LocalDisplay.current
    Column(Modifier.fillMaxWidth().testTag("sta-cards"), verticalArrangement = Arrangement.spacedBy(Spacing.l)) {
        rows.forEach { card ->
            Column(Modifier.fillMaxWidth().testTag("sta-card-${card.id}"), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(card.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(R.string.sta_card_now, percentText(card.now, display::decimal)), Modifier.testTag("sta-card-now-${card.id}"), style = MaterialTheme.typography.titleSmall)
                }
                LinearProgressIndicator({ (card.now.toFloat() / 100f).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().testTag("sta-card-bar-${card.id}"), color = bandColor(Gauges.credit(card.now).band), drawStopIndicator = {})
                Text(stringResource(R.string.sta_card_owed, display.shown(card.debtMinor, card.currency), display.shown(card.limitMinor, card.currency)), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.sta_card_period, percentText(card.period.average, display::decimal), percentText(card.period.maximum, display::decimal)),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** How many payments of the timeline are added each time. */
private const val TIMELINE_PAGE = 10

/** The cards whose chart answers a touch with its detail (the "i" says so). */
private val TOUCHABLE = setOf(
    CardKind.BALANCE_TREND, CardKind.BALANCE_FORECAST, CardKind.CASH_FLOW, CardKind.CASH_FLOW_TREND, CardKind.PERIOD_COMPARISON,
    CardKind.SPENDING_BREAKDOWN, CardKind.SPENDING_BY_CATEGORY, CardKind.ASSETS, CardKind.CREDIT_UTILIZATION,
    CardKind.DEBT_TO_INCOME, CardKind.RECURRING_DEBT_PAYMENTS, CardKind.BALANCE_BY_ACCOUNT, CardKind.PLANNED_BY_CATEGORY, CardKind.INCOME_BY_SOURCE,
    CardKind.SMALL_EXPENSES, CardKind.SPENDING_BY_NATURE,
)

@Composable
fun StatCardBody(content: StatContent, actions: StatisticsActions = StatisticsActions()) {
    val display = LocalDisplay.current
    val local = display.localCurrency
    val colors = palette()
    when (content) {
        is StatContent.Trend -> if (content.points.size < 2) Empty() else {
            val tips = content.points.map { "${longDate(it.period.end.toString())}: ${display.shown(it.valueMinor, local)}" }
            LineChart(content.points.map { it.valueMinor }, tip = { tips[it] })
            Row { Text(longDate(content.points.first().period.end.toString()), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall); Money(content.points.last().valueMinor, local, style = MaterialTheme.typography.titleSmall) }
        }
        is StatContent.Amounts -> if (content.rows.isEmpty()) Empty() else
            run {
                // DEC-183: the card is filtered by the accounts or categories it shows.
                val allNames = content.rows.map { it.name ?: stringResource(R.string.trx_uncategorized) }
                val kept = cardFilter(allNames)
                val rows = content.rows.filterIndexed { i, _ -> allNames[i] in kept }
                val total = content.rows.sumOf { kotlin.math.abs(it.amountMinor) }.coerceAtLeast(1)
                val names = rows.map { it.name ?: stringResource(R.string.trx_uncategorized) }
                val tips = rows.mapIndexed { i, r -> "${names[i]}: ${display.shown(r.amountMinor, local)} (${display.decimal(BigDecimal(kotlin.math.abs(r.amountMinor) * 100).divide(BigDecimal(total), 1, java.math.RoundingMode.HALF_UP))} %)" }
                HorizontalBars(colors = colors, rows = rows.mapIndexed { i, r -> BarRow(names[i], r.amountMinor, display.shown(r.amountMinor, local)) }, tip = { tips[it] })
            }
        is StatContent.AccountBalances -> if (content.rows.isEmpty()) Empty() else run {
            // The total of every account in the local currency, always first and in its own color; then each
            // account in its currency. Bars compare the local values; the filter keeps the total.
            val kept = cardFilter(content.rows.map { it.name })
            val rows = content.rows.filter { it.name in kept }
            val totalLabel = stringResource(R.string.sta_total_local, local)
            val bars = listOf(BarRow(totalLabel, content.totalLocalMinor, display.shown(content.totalLocalMinor, local), MaterialTheme.colorScheme.tertiary)) +
                rows.mapIndexed { i, r -> BarRow(r.name, r.localMinor, display.shown(r.balanceMinor, r.currency), colors[i % colors.size]) }
            val tips = listOf("$totalLabel: ${display.shown(content.totalLocalMinor, local)}") +
                rows.map { r -> if (r.currency == local) "${r.name}: ${display.shown(r.balanceMinor, local)}" else "${r.name}: ${display.shown(r.balanceMinor, r.currency)} ≈ ${display.shown(r.localMinor, local)}" }
            HorizontalBars(colors = colors, rows = bars, modifier = Modifier.testTag("sta-balance-by-account"), tip = { tips[it] })
        }
        is StatContent.Currencies -> if (content.rows.isEmpty()) Empty() else cardFilter(content.rows.map { it.currency }).let { kept -> content.rows.filter { it.currency in kept } }.forEach { row ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(row.currency, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Column(horizontalAlignment = Alignment.End) {
                    Money(row.balanceMinor, row.currency, style = MaterialTheme.typography.bodyMedium)
                    if (row.currency != local) Money(row.localMinor, local, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        is StatContent.Timeline -> if (content.rows.isEmpty()) Empty() else {
            var shown by rememberSaveable { mutableStateOf(TIMELINE_PAGE) }
            content.rows.take(shown).forEach { row ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(row.name, style = MaterialTheme.typography.bodyMedium)
                        Text(longDate(row.dueDate.toString()) + if (row.overdue) " · " + stringResource(R.string.sta_overdue) else "", style = MaterialTheme.typography.labelSmall,
                            color = if (row.overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Money(row.amountMinor, local, style = MaterialTheme.typography.bodyMedium)
                        Money(row.runningMinor, local, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (content.rows.size > shown) QuietButton(stringResource(R.string.home_show_more), { shown += TIMELINE_PAGE }, Modifier.testTag("sta-timeline-more"))
        }
        is StatContent.ForecastBars -> {
            val f = content.forecast
            // Initial balance, planned, expected and final: green positive, red negative, blue forecast (UI-STA-001).
            val values = listOf(f.initialBalanceMinor, -f.plannedExpensesMinor, f.plannedIncomeMinor, -f.expectedExpensesMinor, f.expectedIncomeMinor, f.finalBalanceMinor)
            val labels = listOf(if (f.initialExpected) R.string.sta_initial_expected else R.string.sta_initial_balance, R.string.sta_planned_expenses, R.string.sta_planned_income, R.string.sta_expected_expenses, R.string.sta_expected_income, R.string.sta_final_balance)
            val names = labels.map { stringResource(it) }
            // Balances in blue, expenses in red, income in green; each row below is the legend of its bar.
            val barColors = listOf(ForecastBlue, Expense, Income, Expense.copy(alpha = 0.7f), Income.copy(alpha = 0.7f), ForecastBlue)
            BarChart(values.map { BarGroup(listOf(it)) }, listOf(ForecastBlue), Modifier.testTag("sta-forecast-chart"), tip = { i -> "${names[i]}: ${display.shown(values[i], local)}" }, groupColors = barColors)
            labels.zip(values).forEachIndexed { i, (label, v) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.foundation.layout.Box(Modifier.size(10.dp).clip(androidx.compose.foundation.shape.CircleShape).background(barColors[i]).testTag("forecast-legend-$i"))
                    Spacer(Modifier.width(Spacing.s))
                    Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Money(v, local, style = MaterialTheme.typography.bodyMedium, color = if (v < 0) figureColor(Expense) else MaterialTheme.colorScheme.onSurface)
                }
            }
            if (!f.estimateAvailable) Text(stringResource(R.string.sta_no_estimate), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        is StatContent.Flow -> {
            actions.onDetailed?.let { choose ->
                val detailed = content.statement != null
                com.yourfinanceapp.app.ui.components.SwitchRow(
                    stringResource(R.string.sta_flow_detailed), detailed, choose, Modifier.testTag("sta-flow-detailed"),
                    description = stringResource(if (detailed) R.string.sta_flow_detailed_on else R.string.sta_flow_detailed_off),
                )
            }
            if (content.statement != null) {
                StatementBody(content.statement)
                return
            }
            val inc = stringResource(R.string.sta_income); val exp = stringResource(R.string.sta_expenses); val net = stringResource(R.string.sta_net)
            BarChart(listOf(BarGroup(listOf(content.flow.incomeMinor, content.flow.expensesMinor))), listOf(Income, Expense), height = 120.dp,
                tip = { "$inc ${display.shown(content.flow.incomeMinor, local)} · $exp ${display.shown(content.flow.expensesMinor, local)} · $net ${display.shown(content.flow.netMinor, local)}" })
            FlowLines(content.flow.incomeMinor, content.flow.expensesMinor, content.flow.netMinor)
            FlowExtras(content)
        }
        is StatContent.FlowTrend -> if (content.points.isEmpty()) Empty() else {
            val inc = stringResource(R.string.sta_income); val exp = stringResource(R.string.sta_expenses); val net = stringResource(R.string.sta_net)
            val tips = content.points.map { (p, f) -> "${longDate(p.start.toString())} – ${longDate(p.end.toString())}\n$inc ${display.shown(f.incomeMinor, local)} · $exp ${display.shown(f.expensesMinor, local)} · $net ${display.shown(f.netMinor, local)}" }
            BarChart(content.points.map { BarGroup(listOf(it.second.incomeMinor, it.second.expensesMinor)) }, listOf(Income, Expense),
                line = content.points.map { it.second.netMinor }, lineColor = MaterialTheme.colorScheme.onSurface,
                tip = { tips[it] })
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                LegendItem(Income, stringResource(R.string.sta_income)); LegendItem(Expense, stringResource(R.string.sta_expenses)); LegendItem(MaterialTheme.colorScheme.onSurface, stringResource(R.string.sta_net))
            }
        }
        is StatContent.Comparison -> {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                listOf(ComparisonView.CASH_FLOW to R.string.sta_view_cash_flow, ComparisonView.EXPENSES to R.string.sta_expenses, ComparisonView.INCOME to R.string.sta_income).forEach { (view, label) ->
                    AppChip(stringResource(label), content.view == view, { actions.onComparison(view) }, Modifier.testTag("sta-view-${view.name.lowercase()}"))
                }
            }
            val lineColors = listOf(colors[0], colors[1], colors[2])
            // The previous periods are drawn first, so the current one is on top.
            val names = listOf(R.string.sta_current, R.string.sta_previous, R.string.sta_last_year).map { stringResource(it) }
            val day = stringResource(R.string.sta_day)
            // One touch shows the three periods on that day; only the top line listens.
            androidx.compose.foundation.layout.Column {
                val longest = content.lines.maxOfOrNull { it.size } ?: 0
                // One scale for the three: a line is higher only when it is more money.
                val all = content.lines.flatten()
                val tipLine: (Int) -> String = { i -> "$day ${i + 1}\n" + content.lines.indices.joinToString(" · ") { l -> "${names[l]} ${content.lines[l].getOrNull(i)?.let { display.shown(it, local) } ?: "–"}" } }
                androidx.compose.foundation.layout.Box {
                    content.lines.indices.reversed().forEach { i ->
                        val padded: List<Long?> = content.lines[i].map<Long, Long?> { it } + List(longest - content.lines[i].size) { null }
                        LineChart(padded, color = lineColors[i], tip = if (i == 0) tipLine else null, scale = all)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                listOf(R.string.sta_current, R.string.sta_previous, R.string.sta_last_year).forEachIndexed { i, label -> LegendItem(lineColors[i], stringResource(label)) }
            }
            content.lines.firstOrNull()?.lastOrNull()?.let { Money(it, local, style = MaterialTheme.typography.titleSmall) }
        }
        is StatContent.Spending -> {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                AppChip(stringResource(R.string.sta_by_category), !content.byTag, { actions.onByTag(false) }, Modifier.testTag("sta-by-category"))
                AppChip(stringResource(R.string.sta_by_tag), content.byTag, { actions.onByTag(true) }, Modifier.testTag("sta-by-tag"))
            }
            // UI-STA-001: expenses without a tag are "Untagged" in the tag view, "Uncategorized" in the other.
            if (content.rows.isEmpty()) Empty() else Shares(content.rows, stringResource(if (content.byTag) R.string.sta_untagged else R.string.trx_uncategorized), "sta-spending-total")
            if (content.rows.isNotEmpty()) { SpendingTrend(content.trend); LargestExpenses(content.largest) }
        }
        is StatContent.Income -> {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                listOf(IncomeView.CATEGORY to R.string.sta_by_category, IncomeView.PAYER to R.string.sta_by_payer, IncomeView.TAG to R.string.sta_by_tag).forEach { (view, label) ->
                    AppChip(stringResource(label), content.view == view, { actions.onIncomeView(view) }, Modifier.testTag("sta-income-${view.name.lowercase()}"))
                }
            }
            val none = when (content.view) { IncomeView.CATEGORY -> R.string.trx_uncategorized; IncomeView.PAYER -> R.string.sta_no_payer; IncomeView.TAG -> R.string.sta_untagged }
            if (content.rows.isEmpty()) Text(stringResource(R.string.sta_income_empty), Modifier.testTag("sta-income-empty"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else Shares(content.rows, stringResource(none), "sta-income-total")
        }
        is StatContent.Natures -> if (content.rows.values.all { it == 0L }) Empty() else {
            HorizontalBars(colors = colors, rows = Nature.entries.mapNotNull { n -> content.rows[n]?.takeIf { it > 0 }?.let { BarRow(stringResource(natureLabel(n.code)), it, display.shown(it, local)) } })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                listOf(null, Nature.MUST, Nature.NEED, Nature.WANT).forEach { nature ->
                    AppChip(stringResource(nature?.let { natureLabel(it.code) } ?: R.string.history_all), content.view == nature, { actions.onNature(nature) }, Modifier.testTag("sta-nature-${nature?.code ?: "all"}"))
                }
            }
            if (content.categories.isEmpty()) Empty() else {
                SpendingTrend(content.trend)
                Text(stringResource(R.string.sta_main_categories), style = MaterialTheme.typography.titleSmall)
                Column(Modifier.testTag("sta-nature-categories")) { CategoryBars(content.categories) }
            }
        }
        is StatContent.Small -> SmallExpensesBody(content, colors, actions.onSmallLimit)
        is StatContent.CreditUse -> content.utilization?.let { u ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                RingGauge(u.percent.toFloat() / 100f, bandColor(Gauges.credit(u.percent).band),
                    tip = stringResource(R.string.sta_tip_credit, display.shown(u.debtMinor, local), display.shown(u.limitMinor, local), percentText(u.percent, display::decimal))) {
                    FittingText(listOf(percentText(u.percent, display::decimal), percentText(u.percent) { display.decimal(it, 0) }), Modifier.testTag("sta-credit-percent"))
                }
                Spacer(Modifier.width(Spacing.l))
                Column {
                    Text(stringResource(R.string.sta_debt), style = MaterialTheme.typography.labelMedium); Money(u.debtMinor, local, style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.sta_limit), style = MaterialTheme.typography.labelMedium); Money(u.limitMinor, local, style = MaterialTheme.typography.bodyLarge)
                }
            }
        } ?: Empty()
        is StatContent.Cards -> if (content.rows.isEmpty()) Empty() else CardUses(content.rows)
        is StatContent.Ratio -> {
            val r = content.ratio
            Row(verticalAlignment = Alignment.CenterVertically) {
                RingGauge((r.percent?.toFloat() ?: 0f) / 100f, bandColor(Gauges.payables(r.percent).band),
                    tip = if (r.noIncome) null else stringResource(R.string.sta_tip_ratio, display.shown(r.paymentsMinor, local), display.shown(r.income.amountMinor, local), percentText(r.percent, display::decimal))) {
                    if (r.noIncome) Text(stringResource(R.string.sta_no_income_yet), Modifier.testTag("sta-ratio"), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
                    else FittingText(listOf(percentText(r.percent, display::decimal), percentText(r.percent) { display.decimal(it, 0) }), Modifier.testTag("sta-ratio"))
                }
                Spacer(Modifier.width(Spacing.l))
                Column {
                    Text(stringResource(R.string.sta_payments), style = MaterialTheme.typography.labelMedium); Money(r.paymentsMinor, local, style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.sta_income), style = MaterialTheme.typography.labelMedium); Money(r.income.amountMinor, local, style = MaterialTheme.typography.bodyLarge)
                    Text(longDate(r.period.start.toString()) + " – " + longDate(r.period.end.toString()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        is StatContent.Table -> {
            // UI-STA-001: Quick summary | Income | Expenses; Count, Average (day), Average (record), Total.
            val t = content.table
            TableRow(stringResource(R.string.sta_quick_summary), stringResource(R.string.sta_income), stringResource(R.string.sta_expenses), header = true)
            HorizontalDivider()
            TableRow(stringResource(R.string.sta_count), t.income.count.toString(), t.expenses.count.toString())
            TableRow(stringResource(R.string.sta_avg_day), t.income.averagePerDayMinor?.let { display.shown(it, local) } ?: "–", t.expenses.averagePerDayMinor?.let { display.shown(it, local) } ?: "–")
            TableRow(stringResource(R.string.sta_avg_record), t.income.averagePerTransactionMinor?.let { display.shown(it, local) } ?: "–", t.expenses.averagePerTransactionMinor?.let { display.shown(it, local) } ?: "–")
            TableRow(stringResource(R.string.sta_total), display.shown(t.income.totalMinor, local), display.shown(t.expenses.totalMinor, local))
        }
        is StatContent.Ledger -> {
            LedgerBlock(R.string.sta_income, content.incomeMinor, content.income, figureColor(Income))
            HorizontalDivider()
            LedgerBlock(R.string.sta_expenses, content.expensesMinor, content.expenses, figureColor(Expense))
        }
        is StatContent.Assets -> {
            val w = content.worth
            Row { Text(stringResource(R.string.sta_net_worth), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge); Money(w.netMinor, local, Modifier.testTag("sta-net-worth")) }
            Row { Text(stringResource(R.string.sta_assets), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Money(w.assetsMinor, local, style = MaterialTheme.typography.bodyMedium) }
            Row { Text(stringResource(R.string.sta_liabilities), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Money(w.liabilitiesMinor, local, style = MaterialTheme.typography.bodyMedium, color = figureColor(Expense)) }
            if (content.trend.size >= 2) {
                val tips = content.trend.map { "${longDate(it.period.end.toString())}: ${display.shown(it.valueMinor, local)}" }
                LineChart(content.trend.map { it.valueMinor }, tip = { tips[it] })
            }
            if (content.byType.isNotEmpty()) HorizontalBars(colors = colors, rows = content.byType.map { (type, v) ->
                // BR-STA-015: of a card, what it has in favor of the user.
                BarRow(stringResource(if (type.isDebt) R.string.sta_card_in_favor else Labels.accountType(type)), v, display.shown(v, local))
            })
            Row { Text(stringResource(R.string.sta_liquidity), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Text(percentText(content.liquidity, display::decimal)) }
        }
    }
}

/** The five largest of [rows] as a ring and as bars, the others together, and the total (UI-STA-001); [none] names the row without a name. */
@Composable
private fun Shares(rows: List<Named>, none: String, totalTag: String) {
    val display = LocalDisplay.current
    val local = display.localCurrency
    val colors = palette()
    val top = rows.sortedByDescending { it.amountMinor }
    var slice by remember(top) { mutableStateOf<Int?>(null) }
    val total = top.sumOf { it.amountMinor }
    val sliceNames = top.take(5).map { it.name ?: none } + stringResource(R.string.sta_other)
    val sliceValues = top.take(5).map { it.amountMinor } + listOf(top.drop(5).sumOf { it.amountMinor })
    ChartTip(slice?.let { i ->
        val share = BigDecimal(sliceValues[i] * 100).divide(BigDecimal(total.coerceAtLeast(1)), 1, java.math.RoundingMode.HALF_UP)
        "${sliceNames[i]}: ${display.shown(sliceValues[i], local)} (${display.decimal(share)} %)"
    })
    Row(verticalAlignment = Alignment.CenterVertically) {
        DonutChart(sliceValues, colors, size = 120.dp, onPick = { slice = it }, picked = slice) {
            FittingText(display.shorter(total), Modifier.testTag("sta-donut-total"), MaterialTheme.typography.titleSmall)
        }
        Spacer(Modifier.width(Spacing.m))
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            top.take(5).forEachIndexed { i, row -> LegendItem(colors[i % colors.size], row.name ?: none) }
            if (top.size > 5) LegendItem(colors[5 % colors.size], sliceNames.last())
        }
    }
    Row {
        Text(stringResource(R.string.sta_total), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Money(total, local, Modifier.testTag(totalTag), style = MaterialTheme.typography.bodyLarge)
    }
    // The rest has its own bar, so the bars add up to the total.
    val bars = if (top.size > 5) sliceNames.indices else top.indices
    HorizontalBars(colors = colors, rows = bars.map { i -> BarRow(sliceNames[i], sliceValues[i], display.shown(sliceValues[i], local), colors[i % colors.size]) })
}

/** The five main categories, the largest first, and the others together. */
@Composable
private fun CategoryBars(rows: List<Named>) {
    val display = LocalDisplay.current
    val none = stringResource(R.string.trx_uncategorized)
    val rest = rows.drop(5)
    val bars = rows.take(5).map { (it.name ?: none) to it.amountMinor } + if (rest.isEmpty()) emptyList() else listOf(stringResource(R.string.sta_other) to rest.sumOf { it.amountMinor })
    HorizontalBars(colors = palette(), rows = bars.map { (name, minor) -> BarRow(name, minor, display.shown(minor, display.localCurrency)) })
}

/** FR-STA-013, FR-STA-014: what was spent in each part of the period. */
@Composable
private fun SpendingTrend(points: List<TrendPoint>) {
    if (points.size < 2) return
    val display = LocalDisplay.current
    val tips = points.map { (part, minor) ->
        val days = longDate(part.start.toString()).let { if (part.start == part.end) it else "$it – ${longDate(part.end.toString())}" }
        "$days: ${display.shown(minor, display.localCurrency)}"
    }
    Text(stringResource(R.string.sta_spending_trend), style = MaterialTheme.typography.titleSmall)
    BarChart(points.map { BarGroup(listOf(it.valueMinor)) }, listOf(Expense), Modifier.testTag("sta-spending-trend"), height = 120.dp, tip = { tips[it] })
}

/** BR-STA-013: the largest expenses of the period, the largest first; each opens its movement. */
@Composable
private fun LargestExpenses(expenses: List<LargestExpense>) {
    if (expenses.isEmpty()) return
    val display = LocalDisplay.current
    val open = com.yourfinanceapp.app.ui.transactions.LocalOpenTransaction.current
    Column(Modifier.fillMaxWidth().testTag("sta-largest"), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(stringResource(R.string.sta_largest_expenses), style = MaterialTheme.typography.titleSmall)
        expenses.forEachIndexed { i, expense ->
            val id = expense.transactionId
            Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).let { m -> if (open != null && id != null) m.clickable { open(id) } else m }.padding(vertical = Spacing.xs).testTag("sta-largest-$i"),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(expense.category.name ?: stringResource(R.string.trx_uncategorized), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(longDate(expense.date.toString()), expense.note?.takeIf { it.isNotBlank() }).joinToString(" · "), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(Spacing.s))
                Money(expense.category.amountMinor, display.localCurrency, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** The name of each kind of activity, as companies call it, and what it means for a person (FR-STA-025). */
private fun activityTexts(activity: CashActivity): Pair<Int, Int> = when (activity) {
    CashActivity.OPERATING -> R.string.sta_flow_operating to R.string.sta_flow_operating_hint
    CashActivity.INVESTING -> R.string.sta_flow_investing to R.string.sta_flow_investing_hint
    CashActivity.FINANCING -> R.string.sta_flow_financing to R.string.sta_flow_financing_hint
}

/** The words of a line of the detailed cash flow; income and expenses are called by their category. */
@Composable
private fun lineText(line: CashLine, category: String?): String = when (line) {
    CashLine.INCOME, CashLine.EXPENSE -> category ?: stringResource(if (line == CashLine.INCOME) R.string.sta_flow_income_none else R.string.sta_flow_expense_none)
    CashLine.LENT -> stringResource(R.string.sta_flow_lent)
    CashLine.LENT_RETURNED -> stringResource(R.string.sta_flow_lent_returned)
    CashLine.PUT_ASIDE -> stringResource(R.string.sta_flow_put_aside)
    CashLine.TAKEN_BACK -> stringResource(R.string.sta_flow_taken_back)
    CashLine.BORROWED -> stringResource(R.string.sta_flow_borrowed)
    CashLine.BORROWED_PAID -> stringResource(R.string.sta_flow_borrowed_paid)
    CashLine.CREDIT_TAKEN -> stringResource(R.string.sta_flow_credit_taken)
    CashLine.CREDIT_PAID -> stringResource(R.string.sta_flow_credit_paid)
}

/**
 * FR-STA-025: the period as a company reports its cash flow: the money at the start, each kind of activity with its
 * lines and what it left, and the money at the end; each bar has the color of its row.
 */
@Composable
private fun StatementBody(statement: Statement) {
    val display = LocalDisplay.current
    val local = display.localCurrency
    val cash = statement.cash
    val signed: @Composable (Long) -> Color = { if (it < 0) Expense else if (it > 0) Income else MaterialTheme.colorScheme.onSurface }
    val names = listOf(R.string.sta_flow_opening, R.string.sta_flow_operating, R.string.sta_flow_investing, R.string.sta_flow_financing, R.string.sta_flow_closing).map { stringResource(it) }
    val values = listOf(cash.openingMinor) + CashActivity.entries.map(cash::net) + cash.closingMinor
    val barColors = values.mapIndexed { i, v -> if (i == 0 || i == values.lastIndex) ForecastBlue else signed(v) }
    Column(Modifier.fillMaxWidth().testTag("sta-statement"), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        BarChart(values.map { BarGroup(listOf(it)) }, listOf(ForecastBlue), Modifier.testTag("sta-statement-chart"), height = 120.dp, tip = { i -> "${names[i]}: ${display.shown(values[i], local)}" }, groupColors = barColors)
        StatementRow(names.first(), cash.openingMinor, ForecastBlue, longDate(statement.period.start.toString()), Modifier.testTag("sta-statement-opening"))
        CashActivity.entries.forEachIndexed { i, activity ->
            HorizontalDivider()
            StatementRow(names[i + 1], cash.net(activity), barColors[i + 1], stringResource(activityTexts(activity).second), Modifier.testTag("sta-statement-${activity.name.lowercase()}"), figureColor(barColors[i + 1]))
            statement.lines.filter { it.first.activity == activity }.forEach { (line, row) -> StatementLine(lineText(line, row.name), row.amountMinor, figureColor(signed(row.amountMinor))) }
        }
        HorizontalDivider()
        // What moved the money without being an activity of the user appears only when there is some.
        listOf(R.string.sta_flow_added to cash.addedMinor, R.string.sta_flow_others to cash.othersMinor, R.string.sta_flow_exchange to cash.exchangeMinor)
            .filter { it.second != 0L }.forEach { (label, amount) -> StatementLine(stringResource(label), amount, figureColor(signed(amount))) }
        StatementRow(names.last(), cash.closingMinor, ForecastBlue, longDate(statement.period.end.toString()), Modifier.testTag("sta-statement-closing"))
        if (cash.onCreditMinor > 0) Text(stringResource(R.string.sta_flow_on_credit, display.shown(cash.onCreditMinor, local)), Modifier.testTag("sta-statement-credit"),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A total of the detailed cash flow: its name over [hint], with the dot of its bar. */
@Composable
private fun StatementRow(name: String, amount: Long, dot: Color, hint: String, modifier: Modifier, color: Color = MaterialTheme.colorScheme.onSurface) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.layout.Box(Modifier.size(10.dp).clip(androidx.compose.foundation.shape.CircleShape).background(dot))
        Spacer(Modifier.width(Spacing.s))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleSmall)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(Spacing.s))
        Money(amount, LocalDisplay.current.localCurrency, style = MaterialTheme.typography.titleSmall, color = color)
    }
}

@Composable
private fun StatementLine(name: String, amount: Long, color: Color) {
    Row(Modifier.fillMaxWidth().padding(start = Spacing.l), verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.width(Spacing.s))
        Money(amount, LocalDisplay.current.localCurrency, style = MaterialTheme.typography.bodyMedium, color = color)
    }
}

@Composable
private fun FlowLines(income: Long, expenses: Long, net: Long) {
    Row { Text(stringResource(R.string.sta_income), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Money(income, LocalDisplay.current.localCurrency, style = MaterialTheme.typography.bodyMedium, color = figureColor(Income)) }
    Row { Text(stringResource(R.string.sta_expenses), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Money(expenses, LocalDisplay.current.localCurrency, style = MaterialTheme.typography.bodyMedium, color = figureColor(Expense)) }
    Row { Text(stringResource(R.string.sta_net), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold); Money(net, LocalDisplay.current.localCurrency, Modifier.testTag("sta-net")) }
}

/** DEC-193: savings rate, the day with the largest expenses and the change against the previous period. */
@Composable
private fun FlowExtras(content: StatContent.Flow) {
    val display = LocalDisplay.current
    val local = display.localCurrency
    androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = Spacing.xs))
    com.yourfinanceapp.rules.statistics.Flows.savingsRate(content.flow)?.let { rate ->
        Row(Modifier.testTag("sta-savings-rate")) {
            Text(stringResource(R.string.sta_savings_rate), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text("${display.decimal(rate)} %", style = MaterialTheme.typography.bodyMedium, color = figureColor(if (rate.signum() < 0) Expense else Income))
        }
    }
    content.topDay?.let { (day, amount) ->
        Row(Modifier.testTag("sta-top-day")) {
            Text(stringResource(R.string.sta_top_day, longDate(day.toString())), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Money(amount, local, style = MaterialTheme.typography.bodyMedium, color = figureColor(Expense))
        }
    }
    content.previousNetMinor?.let { previous ->
        val change = content.flow.netMinor - previous
        Row(Modifier.testTag("sta-vs-previous")) {
            Text(stringResource(if (content.sameDays) R.string.sta_vs_previous_days else R.string.sta_vs_previous), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text((if (change > 0) "+" else "") + display.shown(change, local), style = MaterialTheme.typography.bodyMedium, color = figureColor(if (change < 0) Expense else Income))
        }
    }
}

@Composable
private fun TableRow(label: String, income: String, expenses: String, header: Boolean = false) {
    val style = if (header) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodySmall
    Row {
        Text(label, Modifier.weight(1.1f), style = style, fontWeight = if (header) FontWeight.SemiBold else null)
        Text(income, Modifier.weight(1f), style = style, textAlign = TextAlign.End)
        Text(expenses, Modifier.weight(1f), style = style, textAlign = TextAlign.End)
    }
}

@Composable
private fun LedgerBlock(title: Int, total: Long, rows: List<Named>, color: Color) {
    val display = LocalDisplay.current
    Row { Text(stringResource(title), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall); Money(total, display.localCurrency, style = MaterialTheme.typography.titleSmall, color = color) }
    // Every one, so they add up to the total above.
    rows.forEach { row ->
        Row(Modifier.padding(start = Spacing.m)) {
            Text(row.name ?: stringResource(R.string.trx_uncategorized), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            Money(row.amountMinor, display.localCurrency, style = MaterialTheme.typography.bodySmall)
        }
    }
}

// ---------------------------------------------------------------- route

@androidx.compose.runtime.Composable
fun StatisticsRoute(section: StatisticsSection, model: StatisticsViewModel = androidx.lifecycle.viewmodel.compose.viewModel()) {
    // What is being looked at is kept: coming back from a card, or the phone changing its language, does not go back to the first section.
    var current by rememberSaveable(section) { mutableStateOf(section) }
    var comparison by rememberSaveable { mutableStateOf(com.yourfinanceapp.rules.statistics.ComparisonView.CASH_FLOW) }
    var byTag by rememberSaveable { mutableStateOf(false) }
    var income by rememberSaveable { mutableStateOf(com.yourfinanceapp.rules.statistics.IncomeView.CATEGORY) }
    var nature by rememberSaveable { mutableStateOf<Nature?>(null) }
    LaunchedEffect(current) { model.open(current) }
    LaunchedEffect(nature) { model.nature(nature) }
    LaunchedEffect(comparison) { model.comparison(comparison) }
    LaunchedEffect(byTag) { model.byTag(byTag) }
    LaunchedEffect(income) { model.income(income) }
    val computed by model.cards.collectAsState()
    // The cards of a section come whole, never those of the section before; only when they are late does each say that it is on its way.
    val kinds = SECTION_CARDS.getValue(current)
    val late = late(current)
    val cards = computed?.takeIf { all -> all.map { it.kind } == kinds } ?: if (late) kinds.map { StatCard(it, null, null) } else emptyList()
    // Each section asks only for what it shows.
    val gauges = if (current == StatisticsSection.GAUGES) model.gauges.collectAsState().value else emptyList()
    val advice = if (current == StatisticsSection.ADVICE) model.advice.collectAsState().value else null
    val missing = if (current in WITH_BALANCES) model.missing.collectAsState().value else emptyList()
    val navigator = com.yourfinanceapp.app.ui.common.LocalNavigator.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val notice = com.yourfinanceapp.app.ui.common.LocalNotice.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val share = stringResource(R.string.sta_share)
    StatisticsScreen(current, cards, StatisticsActions(
        onSection = { current = it }, onPeriod = model::period, onComparison = { comparison = it }, onByTag = { byTag = it }, onIncomeView = { income = it }, onNature = { nature = it }, onDetailed = model::detailed,
        onSmallLimit = { model.smallLimit(it, notice::show) },
        onAdvice = { route -> if (route is com.yourfinanceapp.app.ui.shell.Route.Statistics) current = route.section else navigator.open(route) },
        onHideAdvice = { model.hideAdvice(it, notice::show) }, onHiddenAdvice = model::showHiddenAdvice,
        onShare = { _, layer ->
            scope.launch {
                val intent = runCatching { com.yourfinanceapp.app.ui.common.ShareImage.intent(context, layer.toImageBitmap().asAndroidBitmap(), share) }.getOrNull()
                if (intent == null || runCatching { context.startActivity(intent) }.isFailure) notice.show(R.string.msg_c_share_failed, true)
            }
        },
    ), gauges, onGauge = { navigator.open(com.yourfinanceapp.app.ui.home.gaugeRoute(it)) }, advice = advice, missing = missing)
}

/**
 * DEC-183: one filter button per card ("All" or how many are chosen); it opens the list of what the card shows,
 * with a check box each. At least one stays chosen; "All" brings every one back. Returns the names kept.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun cardFilter(names: List<String>): Set<String> {
    val all = names.distinct()
    if (all.size < 2) return all.toSet()
    var hidden by androidx.compose.runtime.saveable.rememberSaveable(all) { mutableStateOf(emptyList<String>()) }
    var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val label = if (hidden.isEmpty()) stringResource(R.string.history_all) else stringResource(R.string.sta_filter_chosen, all.size - hidden.size)
    AppChip("${stringResource(R.string.sta_filter)}: $label", hidden.isNotEmpty(), { open = true }, Modifier.testTag("card-filter"))
    if (open) {
        val keep = com.yourfinanceapp.app.ui.shell.keepLanguage()
        com.yourfinanceapp.app.ui.components.FormSheet({ open = false }) {
            keep {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).padding(bottom = Spacing.l).testTag("card-filter-sheet"), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Text(stringResource(R.string.sta_filter), style = MaterialTheme.typography.titleLarge)
                    Row(Modifier.fillMaxWidth().clickable { hidden = emptyList() }.padding(vertical = Spacing.xs).testTag("card-filter-all"), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Checkbox(hidden.isEmpty(), null)
                        Text(stringResource(R.string.history_all), style = MaterialTheme.typography.bodyLarge)
                    }
                    all.forEach { name ->
                        val on = name !in hidden
                        Row(Modifier.fillMaxWidth().clickable {
                            hidden = if (on) (hidden + name).takeIf { it.size < all.size } ?: hidden else hidden - name
                        }.padding(vertical = Spacing.xs).testTag("card-filter-$name"), verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.Checkbox(on, null)
                            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
    return all.filterNot { it in hidden }.toSet()
}
