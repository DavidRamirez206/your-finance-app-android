package com.yourfinanceapp.app.ui.home

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.ui.common.Labels
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.Money
import com.yourfinanceapp.app.ui.common.colorOf
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.EmptyState
import com.yourfinanceapp.app.ui.components.IconBadge
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.inkOn
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.LocalThemeChoice
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.theme.pressBounce
import com.yourfinanceapp.rules.home.CardKind
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.statistics.Band
import com.yourfinanceapp.rules.statistics.Gauge
import com.yourfinanceapp.rules.statistics.GaugeKind
import com.yourfinanceapp.rules.time.PeriodOption
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** What the home asks for; every change is confirmed before it reaches these (SRC L60, L114). */
class HomeActions(
    val onAdd: (CardKind) -> Unit = {},
    val onRemove: (CardKind) -> Unit = {},
    val onMove: (CardKind, Int) -> Unit = { _, _ -> },
    val onPeriod: (CardKind, PeriodOption) -> Unit = { _, _ -> },
    val onSelectAccount: (String) -> Unit = {},
    val onDeselectAccount: (String) -> Unit = {},
    val onOpenAccount: (String) -> Unit = {},
    val onNewAccount: () -> Unit = {},
    val onNewTransaction: () -> Unit = {},
    val onShowMore: (CardKind) -> Unit = {},
    val onGauge: (GaugeKind) -> Unit = {},
    val onBudgets: () -> Unit = {},
    val onGoals: () -> Unit = {},
)

/** UI-HOM-001: two sections, the summary and budgets and goals, moved between with a swipe or the tabs. */
@Composable
fun HomeScreen(state: HomeState, actions: HomeActions) {
    val pager = rememberPagerState { 2 }
    val scope = rememberCoroutineScope()
    Box(Modifier.fillMaxSize().testTag("home")) {
        Column(Modifier.fillMaxSize()) {
            PrimaryTabRow(pager.currentPage, containerColor = MaterialTheme.colorScheme.background) {
                listOf(R.string.home_main, R.string.home_plans).forEachIndexed { index, label ->
                    Tab(pager.currentPage == index, { scope.launch { pager.animateScrollToPage(index) } }, Modifier.testTag("home-tab-$index"),
                        text = { Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis) })
                }
            }
            HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1) { page ->
                if (page == 0) Summary(state, actions) else Plans(state, actions)
            }
        }
        // UI-HOM-008: a new transaction from anywhere on the home.
        FloatingActionButton(
            actions.onNewTransaction,
            Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(Spacing.l).testTag("new-transaction"),
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        ) { AppIcon("act_add", stringResource(R.string.home_new_transaction), tint = MaterialTheme.colorScheme.onPrimary) }
    }
}

private val listPadding = PaddingValues(start = Spacing.l, end = Spacing.l, top = Spacing.m, bottom = 96.dp)

/** UI-HOM-002: gauges, accounts, the movable cards, and "Add more cards" always last. */
@Composable
private fun Summary(state: HomeState, actions: HomeActions) {
    var adding by rememberSaveable { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize().testTag("home-summary"), contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(Spacing.l)) {
        item(key = "gauges") { GaugesCard(state.gauges, actions.onGauge) }
        item(key = "accounts") { AccountsCard(state, actions) }
        items(state.cards, key = { it.kind.code }) { card ->
            val index = state.cards.indexOf(card)
            MovableCard(card, index, state.cards.size, actions, Modifier.animateItem())
        }
        item(key = "add-cards") {
            SecondaryButton(stringResource(R.string.home_add_cards), { adding = true }, Modifier.fillMaxWidth().testTag("add-cards"), icon = "act_add")
        }
    }
    if (adding) CatalogSheet(state.addable, onPick = { adding = false; actions.onAdd(it) }, onDismiss = { adding = false })
}

// ---------------------------------------------------------------- gauges (UI-HOM-007, FR-HOM-014)

@Composable
private fun GaugesCard(gauges: List<Gauge>, onGauge: (GaugeKind) -> Unit) {
    AppCard(Modifier.fillMaxWidth().testTag("gauges")) {
        Text(stringResource(R.string.home_gauges), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(Spacing.m), contentPadding = PaddingValues(vertical = Spacing.xs)) {
            items(gauges, key = { it.kind.name }) { gauge -> GaugeDial(gauge) { onGauge(gauge.kind) } }
        }
    }
}

/** Status colors of the three bands; the same in every theme so a band always reads the same. */
private val bandColors = mapOf(Band.LOW to Color(0xFFF08C2E), Band.MEDIUM to Color(0xFFF2C230), Band.GOOD to Color(0xFF3BB273))

@Composable
private fun GaugeDial(gauge: Gauge, onClick: () -> Unit) {
    val reduce = LocalThemeChoice.current.reduceMotion
    val target = when (gauge.band) { Band.LOW -> 1f / 6; Band.MEDIUM -> 0.5f; Band.GOOD -> 5f / 6; null -> 0f }
    val position by animateFloatAsState(target, if (reduce) spring(stiffness = Spring.StiffnessHigh) else spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessLow), label = "needle")
    val track = MaterialTheme.colorScheme.surfaceVariant
    val needle = MaterialTheme.colorScheme.onSurface
    val name = stringResource(Labels.gauge(gauge.kind))
    val value = gaugeValue(gauge)
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Column(
        Modifier.width(112.dp).clip(MaterialTheme.shapes.medium).pressBounce(interaction)
            .clickable(interaction, indication = androidx.compose.material3.ripple(), onClick = onClick)
            .padding(Spacing.s).semantics { contentDescription = "$name, $value" }.testTag("gauge-${gauge.kind.name.lowercase()}"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(2f)) {
            val stroke = size.width * 0.11f
            val arc = Size(size.width - stroke, size.width - stroke)
            val topLeft = Offset(stroke / 2, stroke / 2)
            if (gauge.available) {
                listOf(Band.LOW, Band.MEDIUM, Band.GOOD).forEachIndexed { i, band ->
                    drawArc(bandColors.getValue(band), 180f + i * 60f + 1.5f, 57f, false, topLeft, arc, style = Stroke(stroke, cap = StrokeCap.Butt))
                }
                val angle = Math.toRadians(180.0 + 180.0 * position)
                val center = Offset(size.width / 2, size.width / 2)
                val length = size.width / 2 - stroke * 1.4f
                drawLine(needle, center, Offset(center.x + (length * kotlin.math.cos(angle)).toFloat(), center.y + (length * kotlin.math.sin(angle)).toFloat()), strokeWidth = stroke * 0.35f, cap = StrokeCap.Round)
                drawCircle(needle, stroke * 0.45f, center)
            } else {
                drawArc(track, 180f, 180f, false, topLeft, arc, style = Stroke(stroke, cap = StrokeCap.Round))
            }
        }
        Text(value, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Months for balance, a ratio for outlook, a percentage for the rest (BR-STA-014). */
@Composable
private fun gaugeValue(gauge: Gauge): String {
    val display = LocalDisplay.current
    val value = gauge.value ?: return stringResource(R.string.home_no_data)
    return when (gauge.kind) {
        GaugeKind.BALANCE -> stringResource(R.string.home_months, display.decimal(value))
        GaugeKind.OUTLOOK -> stringResource(R.string.home_times, display.decimal(value))
        else -> stringResource(R.string.home_percent, display.decimal(value, 0))
    }
}

// ---------------------------------------------------------------- accounts (UI-HOM-003, FR-HOM-007, FR-HOM-008)

@Composable
private fun AccountsCard(state: HomeState, actions: HomeActions) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    AppCard(Modifier.fillMaxWidth().testTag("accounts-card")) {
        Row(
            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(enabled = state.ownAccounts.isNotEmpty()) { choosing = true }.testTag("choose-accounts"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.home_accounts), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (state.ownAccounts.isNotEmpty()) AppIcon("act_expand", stringResource(R.string.home_choose_accounts), size = 20.dp, modifier = Modifier.padding(Spacing.xs))
        }
        if (state.accounts.isEmpty() && !state.loading) {
            Text(stringResource(R.string.home_no_accounts_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AccountGrid(state.accounts, actions)
    }
    if (choosing) AccountChooser(state, actions) { choosing = false }
}

/**
 * One account: the account and "Add account" side by side; two: both accounts, "Add account" centered below;
 * three: a 2×2 grid with "Add account" last.
 */
@Composable
private fun AccountGrid(accounts: List<AccountEntity>, actions: HomeActions) {
    val chips: List<AccountEntity?> = accounts.take(3) + null
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        chips.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s, Alignment.CenterHorizontally)) {
                row.forEach { account ->
                    val modifier = Modifier.weight(1f, fill = row.size == 2).let { if (row.size == 1) it.fillMaxWidth(0.5f) else it }
                    if (account == null) AddAccountChip(actions.onNewAccount, modifier) else AccountChip(account, modifier) { actions.onOpenAccount(account.id) }
                }
            }
        }
    }
}

@Composable
private fun AccountChip(account: AccountEntity, modifier: Modifier, onClick: () -> Unit) {
    val color = colorOf(account.color, MaterialTheme.colorScheme.primaryContainer)
    val ink = inkOn(account.color.takeIf { it.startsWith("#") && it.length == 7 } ?: "#888888")
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Column(
        modifier.heightIn(min = 76.dp).clip(MaterialTheme.shapes.medium).background(color).pressBounce(interaction)
            .clickable(interaction, indication = androidx.compose.material3.ripple(), onClick = onClick).padding(Spacing.m).testTag("account-${account.id}"),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(Labels.accountIcon(account.type), null, size = 20.dp, tint = ink.color, accent = ink.color)
            Spacer(Modifier.width(Spacing.s))
            Text(account.name, style = MaterialTheme.typography.labelLarge.merge(ink), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Money(account.balanceMinor, account.currency, style = MaterialTheme.typography.titleSmall.merge(ink), color = ink.color)
    }
}

@Composable
private fun AddAccountChip(onClick: () -> Unit, modifier: Modifier) {
    Row(
        modifier.heightIn(min = 76.dp).clip(MaterialTheme.shapes.medium).border(1.5.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium)
            .clickable(onClick = onClick).padding(Spacing.m).testTag("add-account"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        AppIcon("act_add", null, size = 20.dp, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(Spacing.s))
        Text(stringResource(R.string.home_add_account), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccountChooser(state: HomeState, actions: HomeActions, onDismiss: () -> Unit) {
    val keep = keepLanguage()
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        keep {
            Column(Modifier.padding(horizontal = Spacing.l).padding(bottom = Spacing.xl), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(stringResource(R.string.home_choose_accounts), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.home_choose_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val shown = state.accounts.map { it.id }.toSet()
                state.ownAccounts.forEach { account ->
                    val on = account.id in shown
                    Row(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                            .clickable { if (on) actions.onDeselectAccount(account.id) else actions.onSelectAccount(account.id) }
                            .padding(vertical = Spacing.xs).testTag("pick-account-${account.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(on, null)
                        IconBadge(Labels.accountIcon(account.type), colorOf(account.color, MaterialTheme.colorScheme.primaryContainer), inkOn(account.color).color)
                        Spacer(Modifier.width(Spacing.m))
                        Column(Modifier.weight(1f)) {
                            Text(account.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(stringResource(Labels.accountType(AccountType.fromCode(account.type))), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- movable cards (UI-HOM-004, UI-HOM-005)

@Composable
private fun MovableCard(card: HomeCard, index: Int, count: Int, actions: HomeActions, modifier: Modifier) {
    var menu by remember { mutableStateOf(false) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }
    val keep = keepLanguage()
    AppCard(modifier.fillMaxWidth().animateContentSize().testTag("card-${card.kind.code}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(Labels.card(card.kind)), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                card.period?.let { Text(stringResource(Labels.period(it)), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Box {
                IconButton({ menu = true }, Modifier.testTag("menu-${card.kind.code}")) { AppIcon("act_more", stringResource(R.string.home_card_menu)) }
                DropdownMenu(menu, { menu = false }) {
                    keep {
                        if (card.kind.periods.options.isNotEmpty()) {
                            DropdownMenuItem({ Text(stringResource(R.string.home_card_settings)) }, { menu = false; settings = true }, Modifier.testTag("settings-${card.kind.code}"))
                        }
                        if (index > 0) DropdownMenuItem({ Text(stringResource(R.string.home_move_up)) }, { menu = false; actions.onMove(card.kind, index - 1) }, Modifier.testTag("up-${card.kind.code}"))
                        if (index < count - 1) DropdownMenuItem({ Text(stringResource(R.string.home_move_down)) }, { menu = false; actions.onMove(card.kind, index + 1) }, Modifier.testTag("down-${card.kind.code}"))
                        DropdownMenuItem({ Text(stringResource(R.string.home_remove_card)) }, { menu = false; removing = true }, Modifier.testTag("remove-${card.kind.code}"))
                    }
                }
            }
        }
        when (card) {
            is HomeCard.Spending -> SpendingContent(card)
            is HomeCard.Latest -> LatestContent(card)
            is HomeCard.Upcoming -> UpcomingContent(card)
            is HomeCard.Statistic -> Text(stringResource(R.string.home_statistic_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        QuietButton(stringResource(R.string.home_show_more), { actions.onShowMore(card.kind) }, Modifier.testTag("more-${card.kind.code}"))
    }
    if (settings) CardSettingsSheet(card, onSave = { settings = false; actions.onPeriod(card.kind, it) }, onRemove = { settings = false; removing = true }, onDismiss = { settings = false })
    if (removing) {
        ConfirmDialog(
            stringResource(R.string.home_remove_title), stringResource(R.string.home_remove_body), stringResource(R.string.action_remove), stringResource(R.string.action_cancel),
            onConfirm = { removing = false; actions.onRemove(card.kind) }, onDismiss = { removing = false }, destructive = true,
        )
    }
}

@Composable
private fun SpendingContent(card: HomeCard.Spending) {
    if (card.slices.isEmpty()) return EmptyLine(R.string.home_spending_empty)
    val display = LocalDisplay.current
    val total = card.slices.sumOf { it.amountMinor }.coerceAtLeast(1)
    val palette = listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.outline)
    // A single bar split by category, then the top five with their amounts.
    Row(Modifier.fillMaxWidth().height(14.dp).clip(CircleShape)) {
        card.slices.take(5).forEachIndexed { i, slice -> Box(Modifier.weight(slice.amountMinor.toFloat() / total).fillMaxSize().background(palette[i % palette.size])) }
        val rest = card.slices.drop(5).sumOf { it.amountMinor }
        if (rest > 0) Box(Modifier.weight(rest.toFloat() / total).fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant))
    }
    card.slices.take(5).forEachIndexed { i, slice ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(palette[i % palette.size]))
            Spacer(Modifier.width(Spacing.s))
            Text(slice.name ?: stringResource(R.string.trx_uncategorized), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Money(slice.amountMinor, display.localCurrency, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun LatestContent(card: HomeCard.Latest) {
    if (card.rows.isEmpty()) return EmptyLine(R.string.home_latest_empty)
    card.rows.forEach { TransactionLine(it) }
}

/** A transaction in a list: icon, what it was, the account, and the amount signed by its type. */
@Composable
fun TransactionLine(row: TransactionRow, onClick: (() -> Unit)? = null) {
    val income = row.type == "income"
    val transfer = row.type == "transfer"
    val title = when {
        transfer -> stringResource(R.string.trx_transfer)
        row.category != null -> row.category
        else -> stringResource(R.string.trx_debt)
    }
    val icon = row.icon ?: if (transfer) "nav_records" else "nav_debts"
    val color = when { transfer -> MaterialTheme.colorScheme.onSurface; income -> MaterialTheme.colorScheme.tertiary; else -> MaterialTheme.colorScheme.error }
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(vertical = Spacing.xs).testTag("trx-${row.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(icon, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, Modifier.size(40.dp))
        Spacer(Modifier.width(Spacing.m))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val where = if (transfer) listOfNotNull(row.account, row.toAccount).joinToString(" → ") else row.account.orEmpty()
            Text(listOf(where, shortDate(row.recordedAt, row.zone)).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val sign = when { transfer -> ""; income -> "+"; else -> "−" }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (sign.isNotEmpty() && !LocalDisplay.current.hideAmounts) Text(sign, style = MaterialTheme.typography.bodyLarge, color = color)
            Money(row.amountMinor, row.currency, style = MaterialTheme.typography.bodyLarge, color = color)
        }
    }
}

@Composable
private fun UpcomingContent(card: HomeCard.Upcoming) {
    if (card.rows.isEmpty()) return EmptyLine(R.string.home_upcoming_empty)
    card.rows.take(5).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(vertical = Spacing.xs).testTag("upcoming-${row.id}"), verticalAlignment = Alignment.CenterVertically) {
            IconBadge(row.icon ?: "nav_planned_payments", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer, Modifier.size(40.dp))
            Spacer(Modifier.width(Spacing.m))
            Column(Modifier.weight(1f)) {
                Text(row.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(longDate(row.dueDate), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Money(row.amountMinor, row.currency, style = MaterialTheme.typography.bodyLarge, color = if (row.type == "income") MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun EmptyLine(text: Int) {
    Text(stringResource(text), Modifier.padding(vertical = Spacing.s), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun locale(): Locale = Locale.forLanguageTag(LocalDisplay.current.language)

@Composable
fun shortDate(millis: Long, zone: String): String {
    val locale = locale()
    val date = Instant.ofEpochMilli(millis).atZone(runCatching { ZoneId.of(zone) }.getOrDefault(ZoneId.systemDefault()))
    return date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
}

@Composable
fun longDate(isoDate: String): String {
    val locale = locale()
    return runCatching { LocalDate.parse(isoDate).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)) }.getOrDefault(isoDate)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CardSettingsSheet(card: HomeCard, onSave: (PeriodOption) -> Unit, onRemove: () -> Unit, onDismiss: () -> Unit) {
    var chosen by rememberSaveable { mutableStateOf(card.period ?: card.kind.defaultPeriod) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    val keep = keepLanguage()
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        keep {
            Column(Modifier.padding(horizontal = Spacing.l).padding(bottom = Spacing.xl), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.home_card_settings), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.home_period), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                card.kind.periods.options.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        pair.forEach { option ->
                            AppChip(stringResource(Labels.period(option)), option == chosen, { chosen = option }, Modifier.weight(1f).testTag("period-${option.code}"))
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
                    QuietButton(stringResource(R.string.action_cancel), onDismiss)
                    Spacer(Modifier.weight(1f))
                    SecondaryButton(stringResource(R.string.home_remove_card), onRemove, Modifier.testTag("sheet-remove"))
                    PrimaryButton(stringResource(R.string.action_save), { confirming = true }, Modifier.testTag("save-period"), enabled = chosen != null && chosen != card.period)
                }
            }
            if (confirming) {
                ConfirmDialog(
                    stringResource(R.string.home_period_title), stringResource(R.string.home_period_body), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
                    onConfirm = { confirming = false; chosen?.let(onSave) }, onDismiss = { confirming = false },
                )
            }
        }
    }
}

/** FR-HOM-004: the cards not on the home; the one chosen goes last after confirming. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CatalogSheet(addable: List<CardKind>, onPick: (CardKind) -> Unit, onDismiss: () -> Unit) {
    var confirming by rememberSaveable { mutableStateOf<CardKind?>(null) }
    val keep = keepLanguage()
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        keep {
            Column(Modifier.padding(horizontal = Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(stringResource(R.string.home_add_cards), style = MaterialTheme.typography.titleLarge)
                if (addable.isEmpty()) EmptyLine(R.string.home_no_cards)
                LazyColumn(Modifier.fillMaxWidth().testTag("catalog"), contentPadding = PaddingValues(bottom = Spacing.xl)) {
                    items(addable, key = { it.code }) { kind ->
                        Row(
                            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { confirming = kind }.padding(vertical = Spacing.m, horizontal = Spacing.s).testTag("catalog-${kind.code}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(stringResource(Labels.card(kind)), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            AppIcon("act_add", null, size = 20.dp, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
            confirming?.let { kind ->
                ConfirmDialog(
                    stringResource(R.string.home_add_title), stringResource(R.string.home_add_body), stringResource(R.string.action_add), stringResource(R.string.action_cancel),
                    onConfirm = { confirming = null; onPick(kind) }, onDismiss = { confirming = null },
                )
            }
        }
    }
}

// ---------------------------------------------------------------- budgets and goals (UI-HOM-006)

@Composable
private fun Plans(state: HomeState, actions: HomeActions) {
    LazyColumn(Modifier.fillMaxSize().testTag("home-plans"), contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(Spacing.l)) {
        item(key = "budgets") {
            AppCard(Modifier.fillMaxWidth().testTag("budgets-block"), onClick = actions.onBudgets) {
                Text(stringResource(R.string.home_budgets), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (state.budgets.isEmpty()) {
                    EmptyState("nav_budgets", stringResource(R.string.home_budgets_empty_title), stringResource(R.string.home_budgets_empty_body))
                } else state.budgets.forEach { BudgetLine(it) }
            }
        }
        item(key = "goals") {
            AppCard(Modifier.fillMaxWidth().testTag("goals-block"), onClick = actions.onGoals) {
                Text(stringResource(R.string.home_goals), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (state.goals.isEmpty()) {
                    EmptyState("nav_goals", stringResource(R.string.home_goals_empty_title), stringResource(R.string.home_goals_empty_body))
                } else state.goals.forEach { GoalLine(it) }
            }
        }
    }
}

@Composable
private fun BudgetLine(row: BudgetRow) {
    val display = LocalDisplay.current
    val used = if (row.amountMinor <= 0) 1f else (row.spentMinor.toFloat() / row.amountMinor).coerceIn(0f, 1f)
    Column(Modifier.fillMaxWidth().padding(vertical = Spacing.xs).testTag("budget-${row.id}"), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(row.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Money(row.amountMinor, row.currency, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LinearProgressIndicator({ used }, Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
            color = if (row.exceeded) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceVariant, drawStopIndicator = {})
        val left = row.amountMinor - row.spentMinor
        val text = if (display.hideAmounts) "" else if (left >= 0) stringResource(R.string.home_left, display.money(left, row.currency)) else stringResource(R.string.home_over, display.money(-left, row.currency))
        if (text.isNotEmpty()) Text(text, style = MaterialTheme.typography.bodySmall, color = if (row.exceeded) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun GoalLine(row: GoalRow) {
    val display = LocalDisplay.current
    val reached = if (row.targetMinor <= 0) 1f else (row.savedMinor.toFloat() / row.targetMinor).coerceIn(0f, 1f)
    val color = colorOf(row.color, MaterialTheme.colorScheme.primary)
    Row(Modifier.fillMaxWidth().padding(vertical = Spacing.xs).testTag("goal-${row.id}"), verticalAlignment = Alignment.CenterVertically) {
        IconBadge(row.icon, color, inkOn(row.color.takeIf { it.length == 7 } ?: "#888888").color, Modifier.size(40.dp))
        Spacer(Modifier.width(Spacing.m))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(row.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            LinearProgressIndicator({ reached }, Modifier.fillMaxWidth().height(8.dp).clip(CircleShape), color = color, trackColor = MaterialTheme.colorScheme.surfaceVariant, drawStopIndicator = {})
            val detail = if (display.hideAmounts) stringResource(R.string.home_by, longDate(row.desiredDate))
            else "${stringResource(R.string.home_saved_of, display.money(row.savedMinor, row.currency), display.money(row.targetMinor, row.currency))} · ${stringResource(R.string.home_by, longDate(row.desiredDate))}"
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Start, maxLines = 2)
        }
    }
}
