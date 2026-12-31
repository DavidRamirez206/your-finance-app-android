package com.yourfinanceapp.app.ui.transactions

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNavigator
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.common.Money
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.EmptyState
import com.yourfinanceapp.app.ui.components.IconBadge
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.SearchSheet
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.SheetRow
import com.yourfinanceapp.app.ui.components.SwitchRow
import com.yourfinanceapp.app.ui.currencies.rateText
import com.yourfinanceapp.app.ui.currencies.rememberExchange
import com.yourfinanceapp.app.ui.home.OtherAmounts
import com.yourfinanceapp.app.ui.home.TransactionRow
import com.yourfinanceapp.app.ui.home.longDate
import com.yourfinanceapp.app.ui.home.shortDate
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.transactions.domain.HistoryFilters
import com.yourfinanceapp.rules.ledger.History
import com.yourfinanceapp.rules.ledger.HistoryPeriod
import com.yourfinanceapp.rules.ledger.KindFilter
import com.yourfinanceapp.rules.ledger.RollingPreset
import com.yourfinanceapp.rules.time.CalendarUnit
import com.yourfinanceapp.rules.time.PeriodCalculator
import java.time.Instant
import java.time.LocalDate
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.LaunchedEffect
import com.yourfinanceapp.app.ui.catalog.TagMaker
import com.yourfinanceapp.rules.ledger.TransactionType

/** What the history asks for; the filters change at once, without closing the panel (FR-TRX-022). */
class HistoryActions(
    val onFilters: ((HistoryFilters) -> HistoryFilters) -> Unit = {},
    val onOpen: (String) -> Unit = {},
    val onNewTransaction: () -> Unit = {},
)

/** UI-TRX-001 to UI-TRX-003: search and options, the list, and the filter panel at the bottom. */
@Composable
fun HistoryScreen(lines: List<HistoryLine>?, filters: HistoryFilters, options: TransactionOptions, actions: HistoryActions, monthStartDay: Int = 1) {
    var searching by rememberSaveable { mutableStateOf(filters.query.isNotEmpty()) }
    Box(Modifier.fillMaxSize().testTag("history")) {
        Column(Modifier.fillMaxSize()) {
            Header(filters, searching, onSearch = { searching = !searching; if (!searching) actions.onFilters { it.copy(query = "") } }, onFilters = actions.onFilters)
            AnimatedContent(searching, label = "search") { open ->
                if (open) {
                    AppTextField(filters.query, { q -> actions.onFilters { it.copy(query = q) } }, stringResource(R.string.entry_search),
                        Modifier.fillMaxWidth().padding(horizontal = Spacing.l).testTag("history-search"), icon = "act_search", text = com.yourfinanceapp.app.ui.components.TextSpec.query())
                }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("history-list"), contentPadding = PaddingValues(start = Spacing.l, end = Spacing.l, top = Spacing.s, bottom = Spacing.xxl),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                if (lines != null && lines.isEmpty()) {
                    item(key = "empty") { EmptyState("nav_records", stringResource(R.string.history_empty_title), stringResource(emptyBody(filters))) }
                }
                items(lines.orEmpty(), key = { when (it) { is HistoryLine.Recorded -> "t-" + it.row.id; is HistoryLine.Planned -> "p-" + it.id; is HistoryLine.Day -> "d-" + it.first } }) { line ->
                    when (line) {
                        is HistoryLine.Recorded -> RecordedItem(line, Modifier.animateItem()) { actions.onOpen(line.row.id) }
                        is HistoryLine.Planned -> PlannedItem(line, Modifier.animateItem())
                        is HistoryLine.Day -> DayHeader(line, Modifier.animateItem())
                    }
                }
            }
            FilterPanel(filters, options, actions.onFilters, monthStartDay)
        }
        FloatingActionButton(actions.onNewTransaction, Modifier.align(Alignment.BottomEnd).padding(end = Spacing.l, bottom = 132.dp).testTag("history-new"),
            containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
            AppIcon("act_add", stringResource(R.string.home_new_transaction), tint = MaterialTheme.colorScheme.onPrimary)
        }
    }
}

@Composable
private fun Header(filters: HistoryFilters, searching: Boolean, onSearch: () -> Unit, onFilters: ((HistoryFilters) -> HistoryFilters) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val keep = keepLanguage()
    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.s), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
        IconButton(onSearch, Modifier.testTag("history-search-toggle")) { AppIcon(if (searching) "act_close" else "act_search", stringResource(R.string.entry_search)) }
        Box {
            IconButton({ menu = true }, Modifier.testTag("history-menu")) { AppIcon("act_more", stringResource(R.string.history_options)) }
            // UI-TRX-001: the two options change in place; the menu stays open.
            DropdownMenu(menu, { menu = false }) {
                keep {
                    Column(Modifier.width(280.dp).padding(horizontal = Spacing.m)) {
                        SwitchRow(stringResource(R.string.history_running_balance), filters.showRunningBalance, { on -> onFilters { it.copy(showRunningBalance = on) } }, Modifier.testTag("history-balance"))
                        SwitchRow(stringResource(R.string.history_planned), filters.showPlannedPayments, { on -> onFilters { it.copy(showPlannedPayments = on) } }, Modifier.testTag("history-planned"))
                    }
                }
            }
        }
    }
}

/** UI-TRX-002: category logo; category, account and note; amount, running balance and date. */
@Composable
private fun RecordedItem(line: HistoryLine.Recorded, modifier: Modifier, onClick: () -> Unit) {
    val row = line.row
    val transfer = row.type == "transfer"
    Row(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surface).clickable(onClick = onClick)
            .padding(Spacing.m).testTag("history-${row.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(row.icon ?: if (transfer) "nav_records" else "nav_debts", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, Modifier.size(40.dp))
        Spacer(Modifier.width(Spacing.m))
        Column(Modifier.weight(1f)) {
            Text(com.yourfinanceapp.app.ui.home.rowTitle(row), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (transfer) listOfNotNull(row.account, row.toAccount).joinToString(" → ") else row.account.orEmpty(), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            row.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        Column(horizontalAlignment = Alignment.End) {
            com.yourfinanceapp.app.ui.home.SignedMoney(row)
            OtherAmounts(row)
            line.runningBalanceMinor?.let { Money(it, row.currency, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** DEC-259: the day of the movements below it, and what they add up to: incomes less expenses, in the local currency. */
@Composable
private fun DayHeader(day: HistoryLine.Day, modifier: Modifier) {
    val today = LocalDate.now()
    Row(modifier.fillMaxWidth().padding(start = Spacing.xs, end = Spacing.m, top = Spacing.m, bottom = Spacing.xs).testTag("day-${day.date}"), verticalAlignment = Alignment.CenterVertically) {
        Text(
            when (day.date) { today -> stringResource(R.string.period_today); today.minusDays(1) -> stringResource(R.string.trx_yesterday); else -> longDate(day.date.toString()) },
            Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
        )
        day.total?.let { total ->
            val sign = if (LocalDisplay.current.hideAmounts || total.minor == 0L) "" else if (total.minor > 0) "+" else "−"
            if (sign.isNotEmpty()) Text(sign, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Money(kotlin.math.abs(total.minor), total.currency, Modifier.testTag("day-total-${day.date}"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** FR-TRX-016: a pending planned payment, shown apart; it changes no balance. */
@Composable
private fun PlannedItem(line: HistoryLine.Planned, modifier: Modifier) {
    Row(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainerLow).padding(Spacing.m).testTag("planned-${line.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(line.icon ?: "nav_planned_payments", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer, Modifier.size(40.dp))
        Spacer(Modifier.width(Spacing.m))
        Column(Modifier.weight(1f)) {
            Text(line.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(stringResource(R.string.history_planned_label), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(horizontalAlignment = Alignment.End) {
            Money(line.amountMinor, line.currency, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(longDate(line.dueDate), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------------------------------------------------------------- filter panel (UI-TRX-003)

/**
 * Collapsed: three bars moved between sideways (rolling presets, calendar periods, a custom range). Pulled up
 * (or tapped on its handle): the account filter and the other filter. Each change applies at once.
 */
@Composable
private fun FilterPanel(filters: HistoryFilters, options: TransactionOptions, onFilters: ((HistoryFilters) -> HistoryFilters) -> Unit, monthStartDay: Int) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var choosingAccounts by rememberSaveable { mutableStateOf(false) }
    val drag = rememberDraggableState { delta -> if (delta < -8) expanded = true else if (delta > 8) expanded = false }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .draggable(drag, Orientation.Vertical).animateContentSize().navigationBarsPadding().padding(bottom = Spacing.s).testTag("filter-panel"),
    ) {
        Box(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = Spacing.s).testTag("filter-handle"), contentAlignment = Alignment.Center) {
            Box(Modifier.width(36.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.outline))
        }
        if (!expanded) {
            val bar = when (filters.period) { is HistoryPeriod.Calendar -> 1; is HistoryPeriod.Custom -> 2; else -> 0 }
            val pager = rememberPagerState(initialPage = bar) { 3 }
            // The bar of the period that is on, also when it was not chosen here (FR-NOT-011).
            LaunchedEffect(bar) { if (pager.currentPage != bar) pager.scrollToPage(bar) }
            HorizontalPager(pager, Modifier.fillMaxWidth().height(56.dp).testTag("filter-bars"), contentPadding = PaddingValues(horizontal = Spacing.l), pageSpacing = Spacing.m) { page ->
                when (page) {
                    0 -> RollingBar(filters.period, onFilters)
                    1 -> CalendarBar(filters.period, onFilters, monthStartDay)
                    else -> CustomBar(filters.period, onFilters)
                }
            }
            // UI-TRX-008: dots say the bars slide sideways, and which one is shown.
            Row(Modifier.fillMaxWidth().padding(top = Spacing.xs).testTag("filter-dots"), horizontalArrangement = Arrangement.Center) {
                repeat(3) { i ->
                    Box(Modifier.padding(horizontal = 3.dp).size(if (pager.currentPage == i) 8.dp else 6.dp).clip(androidx.compose.foundation.shape.CircleShape)
                        .background(if (pager.currentPage == i) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant))
                }
            }
        } else {
            Column(Modifier.padding(horizontal = Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                val chosen = options.accounts.filter { it.id in filters.accountIds }
                SecondaryButton(
                    "${stringResource(R.string.history_accounts)}: ${if (chosen.isEmpty()) stringResource(R.string.history_all) else chosen.joinToString { it.name }}",
                    { choosingAccounts = true }, Modifier.fillMaxWidth().testTag("filter-accounts"), icon = "nav_accounts",
                )
                Text(stringResource(R.string.history_other_filter), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    listOf(KindFilter.NONE to R.string.history_kind_none, KindFilter.NO_TRANSFERS to R.string.history_kind_no_transfers, KindFilter.FROM_PLANNED_PAYMENTS to R.string.history_kind_planned)
                        .forEach { (kind, label) -> AppChip(stringResource(label), filters.kind == kind, { onFilters { it.copy(kind = kind) } }, Modifier.testTag("kind-${kind.name.lowercase()}")) }
                }
                CalendarBar(filters.period, onFilters, monthStartDay)
            }
        }
    }
    if (choosingAccounts) {
        AccountFilterSheet(options, filters.accountIds, onChange = { ids -> onFilters { it.copy(accountIds = ids) } }) { choosingAccounts = false }
    }
}

@Composable
private fun RollingBar(period: HistoryPeriod, onFilters: ((HistoryFilters) -> HistoryFilters) -> Unit) {
    val labels = mapOf(RollingPreset.DAYS_7 to R.string.rolling_days_7, RollingPreset.DAYS_30 to R.string.rolling_days_30, RollingPreset.WEEKS_12 to R.string.rolling_weeks_12,
        RollingPreset.MONTHS_6 to R.string.rolling_months_6, RollingPreset.YEAR_1 to R.string.rolling_year_1)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
        labels.forEach { (preset, label) ->
            val on = period == HistoryPeriod.Rolling(preset)
            AppChip(stringResource(label), on, { onFilters { it.copy(period = if (on) HistoryPeriod.All else HistoryPeriod.Rolling(preset)) } }, Modifier.weight(1f).testTag("rolling-${preset.name.lowercase()}"))
        }
    }
}

@Composable
private fun CalendarBar(period: HistoryPeriod, onFilters: ((HistoryFilters) -> HistoryFilters) -> Unit, monthStartDay: Int) {
    val current = period as? HistoryPeriod.Calendar
    val unit = current?.unit ?: CalendarUnit.MONTH
    val units = listOf(CalendarUnit.DAY to R.string.period_today, CalendarUnit.WEEK to R.string.period_this_week, CalendarUnit.MONTH to R.string.period_this_month, CalendarUnit.YEAR to R.string.period_this_year)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ onFilters { it.copy(period = HistoryPeriod.Calendar(unit, (current?.offset ?: 0) - 1)) } }, Modifier.testTag("calendar-previous")) {
            AppIcon("act_back", stringResource(R.string.history_previous))
        }
        var menu by remember { mutableStateOf(false) }
        val keep = keepLanguage()
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            val label = calendarLabel(unit, current?.offset, monthStartDay)
            QuietButton(label, { menu = true }, Modifier.testTag("calendar-unit"))
            DropdownMenu(menu, { menu = false }) {
                keep {
                    units.forEach { (u, text) ->
                        androidx.compose.material3.DropdownMenuItem({ Text(stringResource(text)) }, { menu = false; onFilters { it.copy(period = HistoryPeriod.Calendar(u, 0)) } }, Modifier.testTag("unit-${u.name.lowercase()}"))
                    }
                }
            }
        }
        IconButton({ onFilters { it.copy(period = HistoryPeriod.Calendar(unit, minOf(0, (current?.offset ?: 0) + 1))) } }, Modifier.testTag("calendar-next"), enabled = (current?.offset ?: 0) < 0) {
            AppIcon("act_back", stringResource(R.string.history_next), Modifier.rotate(180f))
        }
    }
}

/**
 * DEC-196: the current period by its name ("This month"); an earlier one by its dates: "11 DEC - 2026",
 * "7 - 13 DEC 2026", "NOV - 2026", "2025". A month that starts another day than the 1st (BR-SET-004) goes by its first
 * and last day, as the weeks do. Without a calendar period it names the current month.
 */
@Composable
private fun calendarLabel(unit: CalendarUnit, offset: Int?, monthStartDay: Int): String {
    val base = stringResource(when (unit) { CalendarUnit.DAY -> R.string.period_today; CalendarUnit.WEEK -> R.string.period_this_week; CalendarUnit.MONTH -> R.string.period_this_month; CalendarUnit.YEAR -> R.string.period_this_year })
    if (offset == null || offset == 0) return base
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    fun month(date: LocalDate) = java.time.format.DateTimeFormatter.ofPattern("MMM", locale).format(date).replace(".", "").uppercase(locale)
    // The same dates the list is filtered by.
    val (start, end) = History.period(HistoryPeriod.Calendar(unit, offset), LocalDate.now(), PeriodCalculator(monthStartDay)) ?: return base
    return when {
        unit == CalendarUnit.DAY -> "${start.dayOfMonth} ${month(start)} - ${start.year}"
        unit == CalendarUnit.YEAR -> "${start.year}"
        unit == CalendarUnit.MONTH && start.dayOfMonth == 1 -> "${month(start)} - ${start.year}"
        start.month == end.month -> "${start.dayOfMonth} - ${end.dayOfMonth} ${month(end)} ${end.year}"
        else -> "${start.dayOfMonth} ${month(start)} - ${end.dayOfMonth} ${month(end)} ${end.year}"
    }
}

/** Why the list is empty: nothing recorded, nothing in the period, or nothing under the other filters. */
private fun emptyBody(filters: HistoryFilters): Int = when {
    filters.accountIds.isNotEmpty() || filters.kind != KindFilter.NONE || filters.query.isNotBlank() -> R.string.history_empty_body
    filters.period != HistoryPeriod.All -> R.string.history_empty_period
    else -> R.string.history_empty_none
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CustomBar(period: HistoryPeriod, onFilters: ((HistoryFilters) -> HistoryFilters) -> Unit) {
    val custom = period as? HistoryPeriod.Custom
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
    val notice = LocalNotice.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        SecondaryButton(custom?.start?.let { longDate(it.toString()) } ?: stringResource(R.string.history_from), { picking = "start" }, Modifier.weight(1f).testTag("custom-start"), icon = "act_calendar")
        Text("–")
        SecondaryButton(custom?.end?.let { longDate(it.toString()) } ?: stringResource(R.string.history_to), { picking = "end" }, Modifier.weight(1f).testTag("custom-end"), icon = "act_calendar")
    }
    picking?.let { which ->
        com.yourfinanceapp.app.ui.components.DayDialog((if (which == "start") custom?.start else custom?.end) ?: LocalDate.now(), onPick = { chosen ->
            picking = null
            val start = if (which == "start") chosen else custom?.start ?: chosen
            val end = if (which == "end") chosen else custom?.end ?: chosen
            // BR-TRX-019: a range whose start is after its end is not applied.
            if (start.isAfter(end)) notice.show(R.string.msg_c_start_after_end, true) else onFilters { it.copy(period = HistoryPeriod.Custom(start, end)) }
        }, onDismiss = { picking = null })
    }
}

/** UI-TRX-003: "All" and every account, with a search; several accounts can be chosen. */
@Composable
private fun AccountFilterSheet(options: TransactionOptions, chosen: Set<String>, onChange: (Set<String>) -> Unit, onDismiss: () -> Unit) {
    val all = stringResource(R.string.history_all)
    SearchSheet(
        stringResource(R.string.history_accounts),
        listOf(SheetRow(ALL, all, selected = chosen.isEmpty())) + options.accounts.map { SheetRow(it.id, it.name, it.currency, com.yourfinanceapp.app.ui.common.Labels.accountIcon(it.type.code), selected = it.id in chosen) },
        onPick = { id -> onChange(if (id == ALL) emptySet() else if (id in chosen) chosen - id else chosen + id) },
        onDismiss = onDismiss, tag = "filter-account",
    )
}

private const val ALL = "__all__"

// ---------------------------------------------------------------- details (UI-TRX-006)

/** The transaction's information with "Close" and "Edit"; only note, category and tags when it is not the latest (BR-TRX-011). */
@Composable
fun TransactionDialog(opened: OpenedTransaction, options: TransactionOptions, tags: TagMaker, onReclassify: (String?, String?, List<String>) -> Unit, onDelete: () -> Unit, onClose: () -> Unit, onFullEdit: () -> Unit = {}, onRepeat: (() -> Unit)? = null, onSplit: (() -> Unit)? = null, onPart: (String) -> Unit = {}, onRefund: (() -> Unit)? = null, onDefer: (() -> Unit)? = null, onInstallments: ((String) -> Unit)? = null, onOpen: (String) -> Unit = {}) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var costs by rememberSaveable { mutableStateOf(false) }
    val row = opened.row
    val keep = keepLanguage()
    if (costs) {
        OperatingCostsDialog(opened, onClose = { costs = false })
    } else if (!editing) {
        AlertDialog(
            onDismissRequest = onClose, modifier = Modifier.testTag("transaction-dialog"),
            title = { keep { Text(com.yourfinanceapp.app.ui.home.rowTitle(row)) } },
            text = {
                keep {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        val f = opened.facts
                        Money(row.amountMinor, row.currency, style = MaterialTheme.typography.headlineSmall)
                        row.worth?.let { Text(stringResource(R.string.cur_local_worth, LocalDisplay.current.shown(it.minor, it.currency)), Modifier.testTag("transaction-worth"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        // In a joint account, whoever recorded it when it was someone else (BR-ACC-021, BR-ACC-024).
                        f.author?.let { Text(stringResource(R.string.ppl_from_other, it.ifBlank { stringResource(R.string.activity_deleted_user) }), Modifier.testTag("transaction-author"), style = MaterialTheme.typography.bodyMedium) }
                        if (f.rejected) Text(stringResource(R.string.lnk_done_reject), Modifier.testTag("transaction-rejected"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                        if (f.refundOf == null) Detail(R.string.trx_detail_type, stringResource(typeLabel(row.type)))
                        // BR-TRX-031: what counts as spent is what did not come back.
                        if (f.refundedMinor > 0) {
                            Detail(R.string.trx_refunded, LocalDisplay.current.shown(f.refundedMinor, row.currency))
                            Detail(R.string.trx_refund_spent, LocalDisplay.current.shown(row.amountMinor - f.refundedMinor, row.currency))
                        }
                        Detail(R.string.trx_account, if (row.type == "transfer") listOfNotNull(row.account, row.toAccount).joinToString(" → ") else row.account.orEmpty())
                        ConversionDetails(row)
                        row.category?.let { Detail(R.string.trx_category, it) }
                        f.person?.let { Detail(if (row.type == "income") R.string.trx_payer else R.string.trx_payee, it) }
                        f.method?.let { m -> com.yourfinanceapp.rules.ledger.PaymentMethod.fromCode(m)?.let { Detail(R.string.trx_method, listOfNotNull(stringResource(methodLabel(it)), f.debitCard).joinToString(" · ")) } }
                        if (f.installments > 1) Detail(R.string.trx_installments, if (f.interestFree) stringResource(R.string.trx_installments_free, f.installments) else f.installments.toString())
                        if (f.interestInOne) Detail(R.string.trx_installments, stringResource(R.string.trx_installments_with, f.installments))
                        // DEC-190: an income with a gross amount shows it, and its operating costs one by one.
                        if (f.grossMinor != null) Detail(R.string.trx_detail_gross, com.yourfinanceapp.app.ui.common.LocalDisplay.current.shown(f.grossMinor, row.currency))
                        if (f.operatingCosts.isNotEmpty()) {
                            SecondaryButton(stringResource(R.string.trx_see_costs, f.operatingCosts.size), { costs = true }, Modifier.fillMaxWidth().testTag("transaction-costs"), icon = "act_info")
                        }
                        if (f.warrantyMonths != null) Detail(R.string.trx_detail_warranty, listOfNotNull(f.warrantyProduct, "${f.warrantyMonths} ${androidx.compose.ui.res.pluralStringResource(R.plurals.rec_months, f.warrantyMonths)}").joinToString(" · "))
                        originLabel(f)?.let { Detail(R.string.trx_detail_origin, stringResource(it)) }
                        if (f.recordedLater == null) Detail(R.string.history_date, com.yourfinanceapp.app.ui.home.dateAndTime(row.recordedAt, row.zone))
                        else {
                            Detail(R.string.history_date, shortDate(row.recordedAt, row.zone))
                            Detail(R.string.trx_recorded_on, com.yourfinanceapp.app.ui.home.dateAndTime(f.recordedLater, row.zone))
                        }
                        row.note?.let { Detail(R.string.trx_note, it) }
                        val named = options.tags.filter { it.id in opened.tagIds }.joinToString { it.name }
                        if (named.isNotEmpty()) Detail(R.string.trx_detail_tags, named)
                        Detail(R.string.trx_detail_sync, stringResource(if (f.pending) R.string.trx_detail_pending else R.string.trx_detail_uploaded))
                        // BR-TRX-010, BR-TRX-011: why neither its amount nor its account can change, nor can it be deleted.
                        if (opened.actions.reclassify && !opened.actions.fullEdit && !opened.actions.delete) Text(
                            stringResource(if (row.type == "transfer") R.string.history_older_transfer else R.string.history_older),
                            Modifier.testTag("transaction-older"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        f.shared?.let { SharedParts(it, row.currency, onPart) }
                        if (f.refundOf != null) SecondaryButton(stringResource(R.string.trx_refund_see), { onOpen(f.refundOf) }, Modifier.fillMaxWidth().testTag("transaction-refund-of"), icon = "act_search")
                        if (f.refundableMinor > 0 && onRefund != null) SecondaryButton(stringResource(if (f.onCard) R.string.trx_refund_card else R.string.trx_refund), onRefund, Modifier.fillMaxWidth().testTag("transaction-refund"), icon = "act_back")
                        if (f.deferFrom != null && onDefer != null) SecondaryButton(stringResource(R.string.def_title), onDefer, Modifier.fillMaxWidth().testTag("transaction-defer"), icon = "act_calendar")
                        if (f.installmentsPayment != null && onInstallments != null) SecondaryButton(stringResource(R.string.trx_see_installments), { onInstallments(f.installmentsPayment) }, Modifier.fillMaxWidth().testTag("transaction-installments"), icon = "act_calendar")
                        if (f.repeatable && onRepeat != null) SecondaryButton(stringResource(R.string.trx_repeat), onRepeat, Modifier.fillMaxWidth().testTag("transaction-repeat"), icon = "act_add")
                        if (opened.facts.splittable && onSplit != null) {
                            SecondaryButton(stringResource(R.string.trx_split), onSplit, Modifier.fillMaxWidth().testTag("transaction-split"), icon = "nav_group_sharing")
                        }
                        if (opened.actions.delete) {
                            SecondaryButton(stringResource(R.string.history_delete), { deleting = true }, Modifier.fillMaxWidth().testTag("transaction-delete"), icon = "act_delete")
                        }
                    }
                }
            },
            // BR-TRX-011: the latest transaction is edited in every field; an older one only in note, category and tags.
            confirmButton = { if (opened.actions.fullEdit || opened.actions.reclassify) keep { PrimaryButton(stringResource(R.string.action_edit), { if (opened.actions.fullEdit) onFullEdit() else editing = true }, Modifier.testTag("transaction-edit")) } },
            dismissButton = { keep { QuietButton(stringResource(R.string.action_close), onClose, Modifier.testTag("transaction-close")) } },
        )
    } else {
        ReclassifyDialog(opened, options, tags, onSave = { note, category, chosen -> editing = false; onReclassify(note, category, chosen) }, onCancel = { editing = false })
    }
    if (deleting) {
        // BR-PLN-013, BR-ACC-029, BR-ACC-045: what goes with it, and what returns.
        val body = if (opened.facts.origin == "installment") R.string.history_delete_payment_body else R.string.history_delete_body
        ConfirmDialog(stringResource(R.string.history_delete_title), stringResource(body), stringResource(R.string.history_delete), stringResource(R.string.action_cancel),
            onConfirm = { deleting = false; onDelete() }, onDismiss = { deleting = false }, destructive = true)
    }
}

/** BR-GRP-006: what of an expense counts as the user's, and who owes the rest; each part opens its debt. */
@Composable
private fun SharedParts(shared: com.yourfinanceapp.app.groups.domain.SharedExpense, currency: String, onPart: (String) -> Unit) {
    val display = LocalDisplay.current
    Column(Modifier.fillMaxWidth().testTag("transaction-parts"), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Detail(R.string.part_yours, display.shown(shared.ownMinor, currency))
        Text(stringResource(R.string.part_others), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        shared.parts.forEach { part ->
            val who = part.name.ifEmpty { stringResource(R.string.a_friend) }
            val amount = display.shown(part.amountMinor, currency)
            if (part.debtId == null) Text(stringResource(R.string.part_pending, who, amount), style = MaterialTheme.typography.bodyLarge)
            else QuietButton(stringResource(R.string.part_line, who, amount), { onPart(part.debtId) }, Modifier.testTag("transaction-part-${part.debtId}"))
        }
    }
}

/** DEC-227: the amount as it was typed, what a transfer put in the other account, and the rate of that day. */
@Composable
private fun ConversionDetails(row: TransactionRow) {
    val display = LocalDisplay.current
    row.original?.let { Detail(R.string.trx_detail_original, display.shown(it.minor, it.currency)) }
    row.other?.let { Detail(R.string.trx_detail_received, display.shown(it.minor, it.currency)) }
    val day = Instant.ofEpochMilli(row.recordedAt).atZone(java.time.ZoneId.of(row.zone)).toLocalDate()
    val (from, to) = row.original?.let { it.currency to row.currency } ?: (row.currency to (row.other ?: row.worth ?: return).currency)
    rememberExchange(from, to, day)?.let { rateText(it) }?.let { Detail(R.string.trx_detail_rate, it) }
}

private fun typeLabel(type: String): Int = when (type) {
    "income" -> R.string.trx_income
    "transfer" -> R.string.trx_transfer
    else -> R.string.trx_expense
}

private fun originLabel(facts: TransactionFacts): Int? = when (facts.origin) {
    "planned_payment" -> R.string.trx_origin_planned
    "installment" -> if (facts.ofCardPayment) R.string.trx_origin_card else R.string.trx_origin_installment
    "debt" -> R.string.trx_origin_debt
    "card_cashback" -> R.string.trx_card_cashback_name
    else -> null
}

@Composable
private fun Detail(label: Int, value: String) {
    Column {
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReclassifyDialog(opened: OpenedTransaction, options: TransactionOptions, tags: TagMaker, onSave: (String?, String?, List<String>) -> Unit, onCancel: () -> Unit) {
    var note by rememberSaveable { mutableStateOf(opened.row.note.orEmpty()) }
    var category by rememberSaveable { mutableStateOf(opened.categoryId) }
    var chosen by rememberSaveable { mutableStateOf(opened.tagIds) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    val keep = keepLanguage()
    val type = opened.row.type
    FormSheet(onCancel, holds = listOf(note, category, chosen)) {
        keep {
            Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.l).verticalScroll(rememberScrollState()).navigationBarsPadding().imePadding().testTag("reclassify-sheet"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.history_edit_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                AppTextField(note, { note = it }, stringResource(R.string.trx_note), Modifier.fillMaxWidth().testTag("reclassify-note"), singleLine = false, text = com.yourfinanceapp.app.ui.components.TextSpec.note())
                if (opened.categoryId != null) {
                    SecondaryButton(options.category(category)?.path ?: stringResource(R.string.trx_category), { choosing = true }, Modifier.fillMaxWidth().testTag("reclassify-category"))
                }
                com.yourfinanceapp.app.ui.catalog.TagsField(stringResource(R.string.trx_tags), options.tags, chosen, { chosen = it }, tags)
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    QuietButton(stringResource(R.string.action_cancel), onCancel, Modifier.weight(1f))
                    PrimaryButton(stringResource(R.string.action_save), { confirming = true }, Modifier.weight(1f).testTag("reclassify-save"))
                }
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
    if (choosing) {
        CategoryPickerSheet(options, TransactionType.fromCode(type), category, onPick = { category = it; choosing = false }, onDismiss = { choosing = false })
    }
    if (confirming) {
        ConfirmDialog(stringResource(R.string.history_edit_confirm), stringResource(R.string.history_edit_confirm_body), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { confirming = false; onSave(note.trim().ifEmpty { null }, category, chosen) }, onDismiss = { confirming = false })
    }
}

/** The history wired; opened from an account detail, it is filtered by that account until it returns (BR-TRX-016). */
@Composable
fun HistoryRoute(fromAccount: String? = null, week: LocalDate? = null, model: HistoryViewModel = viewModel()) {
    DisposableEffect(fromAccount, week) {
        if (fromAccount != null) model.openFromAccount(fromAccount)
        if (week != null) model.openWeek(week)
        onDispose {
            if (fromAccount != null) model.leaveToAccount()
            if (week != null) model.leaveWeek()
        }
    }
    val lines by model.lines.collectAsState()
    val filters by model.filters.collectAsState()
    val options by model.options.collectAsState()
    val monthStartDay by model.monthStartDay.collectAsState()
    val navigator = LocalNavigator.current
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    HistoryScreen(lines, filters, options, HistoryActions(
        onFilters = model::update,
        onOpen = { opened = it },
        onNewTransaction = { navigator.open(Route.NewTransaction(fromAccount)) },
    ), monthStartDay)
    TransactionDetail(opened, model) { opened = null }
}

/** DEC-190: the operating costs of an income, each with its amount, their total, the gross amount and the net. */
@Composable
private fun OperatingCostsDialog(opened: OpenedTransaction, onClose: () -> Unit) {
    val keep = keepLanguage()
    val display = com.yourfinanceapp.app.ui.common.LocalDisplay.current
    val currency = opened.row.currency
    val costs = opened.facts.operatingCosts
    AlertDialog(
        onDismissRequest = onClose, modifier = Modifier.testTag("costs-dialog"),
        title = { keep { Text(stringResource(R.string.trx_costs_title)) } },
        text = {
            keep {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    costs.forEachIndexed { i, (concept, amount) ->
                        Row(Modifier.fillMaxWidth().testTag("cost-$i"), verticalAlignment = Alignment.CenterVertically) {
                            Text(concept, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Text(display.shown(amount, currency), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    androidx.compose.material3.HorizontalDivider()
                    Detail(R.string.trx_detail_costs_total, display.shown(costs.sumOf { it.second }, currency))
                    opened.facts.grossMinor?.let { Detail(R.string.trx_detail_gross, display.shown(it, currency)) }
                    Detail(R.string.trx_detail_net, display.shown(opened.row.amountMinor, currency))
                }
            }
        },
        confirmButton = { keep { QuietButton(stringResource(R.string.action_close), onClose, Modifier.testTag("costs-close")) } },
    )
}
