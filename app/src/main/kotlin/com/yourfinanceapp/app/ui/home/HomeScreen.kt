package com.yourfinanceapp.app.ui.home

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.mutableIntStateOf
import com.yourfinanceapp.app.ui.components.AppTextField
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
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
import com.yourfinanceapp.app.ui.components.FormSheet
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
import com.yourfinanceapp.app.ui.currencies.LocalWorth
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
    val onAdvice: (com.yourfinanceapp.app.ui.shell.Route) -> Unit = {},
    val onHideAdvice: (com.yourfinanceapp.rules.statistics.Advice) -> Unit = {},
    /** FR-HOM-016: where a first step is taken, and hiding them. */
    val onStep: (com.yourfinanceapp.app.ui.shell.Route) -> Unit = {},
    val onHideSteps: () -> Unit = {},
    val onBudgets: () -> Unit = {},
    val onGoals: () -> Unit = {},
    /** A touch on the streak shows its celebration again. */
    val onStreak: () -> Unit = {},
    /** The choices inside a statistics card: by category or by tag, and the comparison view. */
    val onByTag: (Boolean) -> Unit = {},
    /** UI-HOM-007: the list of every account. */
    val onAllAccounts: () -> Unit = {},
    val onComparison: (com.yourfinanceapp.rules.statistics.ComparisonView) -> Unit = {},
    val onIncomeView: (com.yourfinanceapp.rules.statistics.IncomeView) -> Unit = {},
    val onNature: (com.yourfinanceapp.rules.statistics.Nature?) -> Unit = {},
    /** FR-STA-025: turns the detailed cash flow on or off, here and in the statistics area. */
    val onDetailed: (Boolean) -> Unit = {},
    /** FR-HOM-013: shares the card as the image it draws, so hidden amounts stay hidden (BR-XCT-011). */
    val onShare: (CardKind, androidx.compose.ui.graphics.layer.GraphicsLayer) -> Unit = { _, _ -> },
)

/** DEC-168: one section; budgets and goals are reached from the side menu. */
@Composable
fun HomeScreen(state: HomeState, actions: HomeActions) {
    Box(Modifier.fillMaxSize().testTag("home")) {
        Summary(state, actions)
        // UI-HOM-008: a new transaction from anywhere on the home, with the personal streak above it (DEC-168).
        Column(Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(Spacing.l), horizontalAlignment = Alignment.CenterHorizontally) {
            state.streak?.let { count ->
                Column(Modifier.clip(androidx.compose.foundation.shape.CircleShape).clickable(onClick = actions.onStreak).testTag("home-streak"), horizontalAlignment = Alignment.CenterHorizontally) {
                    com.yourfinanceapp.app.ui.components.StreakFlame(count, size = 40.dp)
                    Text("$count", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(Spacing.s))
            }
            FloatingActionButton(
                actions.onNewTransaction, Modifier.testTag("new-transaction"),
                containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
            ) { AppIcon("act_add", stringResource(R.string.home_new_transaction), tint = MaterialTheme.colorScheme.onPrimary) }
        }
    }
}

private val listPadding = PaddingValues(start = Spacing.l, end = Spacing.l, top = Spacing.m, bottom = 96.dp)

/** UI-HOM-002, DEC-168: net worth, accounts and gauges, the movable cards, and "Add more cards" always last. */
@Composable
private fun Summary(state: HomeState, actions: HomeActions) {
    var adding by rememberSaveable { mutableStateOf(false) }
    // UI-HOM-005: press and hold a card and drag it anywhere: it follows the finger over the others, which make
    // room as it passes their middle; it is saved once, where it is dropped.
    var dragged by remember { mutableStateOf<CardKind?>(null) }
    // Where the held card is drawn, in the list's coordinates (those of each item's offset). Only the finger
    // moves it: scrolling moves the other cards, and the card is drawn here whatever its place in the list.
    var cardTop by remember { mutableFloatStateOf(0f) }
    var cardSize by remember { mutableIntStateOf(0) }
    // The direction of the finger's last move: going up the card's top edge decides, going down its bottom edge.
    var goingUp by remember { mutableStateOf(false) }
    // Set while a dropped card glides into its place; the floating copy stays until it arrives.
    var settling by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var fingerInCard by remember { mutableFloatStateOf(0f) }
    // How far the finger moved since the card was picked up: the list scrolls only toward the edge the finger
    // was taken to, never because the card was picked up near one.
    var fingerMoved by remember { mutableFloatStateOf(0f) }
    var startIndex by remember { mutableIntStateOf(-1) }
    var order by remember { mutableStateOf(state.cards.map { it.kind }) }
    androidx.compose.runtime.LaunchedEffect(state.cards) { if (dragged == null) order = state.cards.map { it.kind } }
    val byKind = state.cards.associateBy { it.kind }
    val shown = order.mapNotNull { byKind[it] } + state.cards.filter { it.kind !in order }
    val currentCards by androidx.compose.runtime.rememberUpdatedState(state.cards)
    val listState = rememberLazyListState()
    fun reorder(kind: CardKind) {
        if (settling) return
        reorderTo(listState.layoutInfo.visibleItemsInfo, order, kind, cardTop, cardSize, goingUp, FIXED_BEFORE_CARDS)?.let { order = it }
    }
    // UI-HOM-005: while the finger is near the top or bottom edge, the list scrolls under the held card.
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.runtime.LaunchedEffect(dragged) {
        val kind = dragged ?: return@LaunchedEffect
        val edge = with(density) { 72.dp.toPx() }
        val intent = with(density) { 24.dp.toPx() }
        val step = with(density) { 14.dp.toPx() }
        while (dragged == kind) {
            val finger = cardTop + fingerInCard
            // The bottom edge is where the cards end on screen, above the room kept for the + button and the
            // phone's gesture bar: there the system would take the finger away.
            val info = listState.layoutInfo
            val bottom = info.viewportSize.height - info.afterContentPadding
            val speed = when {
                finger > bottom - edge && fingerMoved > intent -> step
                finger < edge && fingerMoved < -intent -> -step
                else -> 0f
            }
            if (speed != 0f && !settling) {
                goingUp = speed < 0
                listState.scrollBy(speed)
            }
            reorder(kind)
            androidx.compose.runtime.withFrameNanos { }
        }
    }
    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize().testTag("home-summary"), state = listState, contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(Spacing.l)) {
        // The first steps share the place of the net worth, as the advice below with the gauges.
        item(key = "net-worth") { Column(verticalArrangement = Arrangement.spacedBy(Spacing.l)) { if (state.steps != null) FirstStepsCard(state.steps, actions.onStep, actions.onHideSteps); NetWorthCard(state) } }
        // DEC-243: the accounts, and third "Your finances". The advice shares the place of the gauges: the cards below
        // count the fixed ones above them.
        item(key = "accounts") { AccountsCard(state, actions) }
        item(key = "gauges") { Column(verticalArrangement = Arrangement.spacedBy(Spacing.l)) { GaugesCard(state.gauges, state.loading, actions.onGauge); TopAdvice(state.advice, actions) } }
        item(key = "latest") { LatestCard(state.latest, state.loading, actions) }
        items(shown, key = { it.kind.code }) { card ->
            val index = shown.indexOf(card)
            val moving = dragged == card.kind
            val drag = Modifier.pointerInput(card.kind) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { at ->
                        val self = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == card.kind.code }
                        if (settling) return@detectDragGesturesAfterLongPress
                        cardTop = self?.offset?.toFloat() ?: 0f
                        cardSize = self?.size ?: 0
                        fingerInCard = at.y; fingerMoved = 0f
                        startIndex = order.indexOf(card.kind)
                        dragged = card.kind
                    },
                    onDragEnd = {
                        val target = order.indexOf(card.kind)
                        if (target >= 0 && target != startIndex) actions.onMove(card.kind, target)
                        // The floating card glides to its place, then the card in the list shows again.
                        settling = true
                        scope.launch {
                            val place = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == card.kind.code }?.offset?.toFloat()
                            if (place != null) androidx.compose.animation.core.animate(cardTop, place, animationSpec = androidx.compose.animation.core.tween(160)) { v, _ -> cardTop = v }
                            dragged = null; settling = false
                        }
                    },
                    onDragCancel = { order = currentCards.map { it.kind }; dragged = null; settling = false },
                ) { change, amount ->
                    change.consume()
                    if (settling) return@detectDragGesturesAfterLongPress
                    cardTop += amount.y
                    fingerMoved += amount.y
                    if (amount.y != 0f) goingUp = amount.y < 0
                    reorder(card.kind)
                }
            }
            // While held, the card stays composed even when its place scrolls out of view: otherwise the list
            // would drop it and cancel the drag.
            val pinnable = androidx.compose.ui.layout.LocalPinnableContainer.current
            androidx.compose.runtime.DisposableEffect(moving) {
                val handle = if (moving) pinnable?.pin() else null
                onDispose { handle?.release() }
            }
            // The held card is drawn floating over the list (below); here its place stays as a gap that moves
            // with the same animation in both directions.
            val look = Modifier.animateItem().then(if (moving) Modifier.graphicsLayer { alpha = 0f } else Modifier)
            MovableCard(card, index, shown.size, actions, look.then(drag))
        }
        item(key = "add-cards") {
            SecondaryButton(stringResource(R.string.home_add_cards), { adding = true }, Modifier.fillMaxWidth().testTag("add-cards"), icon = "act_add")
        }
    }
    // UI-HOM-005: the held card floats over every other card, exactly where the finger keeps it.
    val held = dragged?.let { byKind[it] }
    if (held != null) {
        Box(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.l).zIndex(2f)
                .offset { androidx.compose.ui.unit.IntOffset(0, (cardTop + listState.layoutInfo.beforeContentPadding).toInt()) }
                .graphicsLayer { scaleX = 1.02f; scaleY = 1.02f; shadowElevation = 24f; shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp); clip = false },
        ) { MovableCard(held, shown.indexOf(held), shown.size, actions, Modifier) }
    }
    }
    if (adding) CatalogSheet(state.addable, onPick = { adding = false; actions.onAdd(it) }, onDismiss = { adding = false })
}

/** Net worth, gauges, accounts and latest transactions come before the movable cards (DEC-168, DEC-185). */
private const val FIXED_BEFORE_CARDS = 4

/**
 * UI-HOM-005: the order after the held card, drawn at [top] with [size] px (list coordinates), passed the middle of
 * other cards: going up its top edge decides, going down its bottom edge. It may pass several cards at once, and
 * its own place need not be in view. Above the first card (over the fixed cards) it goes first; over the last
 * button it goes last. Null while no move is due. Recomputed on a layout not yet updated, it gives the same order.
 */
internal fun reorderTo(
    visible: List<androidx.compose.foundation.lazy.LazyListItemInfo>, order: List<CardKind>, kind: CardKind,
    top: Float, size: Int, goingUp: Boolean, firstCard: Int = 0,
): List<CardKind>? {
    val i = order.indexOf(kind)
    if (i < 0) return null
    val placeOf: Map<Any, Int> = order.withIndex().associate { (n, k) -> k.code as Any to n }
    val others = visible.filter { it.key != kind.code && placeOf.containsKey(it.key) }
    fun middle(it: androidx.compose.foundation.lazy.LazyListItemInfo) = it.offset + it.size / 2f
    val target = if (goingUp) {
        others.filter { placeOf.getValue(it.key) < i && top < middle(it) }.minOfOrNull { placeOf.getValue(it.key) }
            ?: if (others.isEmpty() && visible.any { it.index < firstCard && top < it.offset + it.size }) 0 else null
    } else {
        val bottom = top + size
        others.filter { placeOf.getValue(it.key) > i && bottom > middle(it) }.maxOfOrNull { placeOf.getValue(it.key) }
            ?: if (others.isEmpty() && visible.any { it.index >= firstCard + order.size && bottom > it.offset }) order.lastIndex else null
    }
    if (target == null || target == i) return null
    return order.toMutableList().apply { add(target, removeAt(i)) }
}

/** DEC-185: the latest transactions, fixed after the gauges: no menu, never moved nor removed. */
@Composable
private fun LatestCard(rows: List<TransactionRow>, loading: Boolean, actions: HomeActions) {
    val layer = androidx.compose.ui.graphics.rememberGraphicsLayer()
    AppCard(Modifier.fillMaxWidth().recorded(layer).testTag("card-latest_transactions")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(Labels.card(CardKind.LATEST_TRANSACTIONS)), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            IconButton({ actions.onShare(CardKind.LATEST_TRANSACTIONS, layer) }, Modifier.testTag("share-latest_transactions")) { AppIcon("act_share", stringResource(R.string.sta_share)) }
        }
        if (loading && rows.isEmpty()) EmptyLine(R.string.home_loading) else LatestContent(HomeCard.Latest(rows))
        // With no transactions there is nothing more to show.
        if (rows.isNotEmpty()) QuietButton(stringResource(R.string.home_show_more), { actions.onShowMore(CardKind.LATEST_TRANSACTIONS) }, Modifier.testTag("more-latest_transactions"))
    }
}

// ---------------------------------------------------------------- net worth (DEC-168)

/** A figure that is not known yet, or could not be computed, is a dash: a zero would say that there is no money. */
@Composable
private fun KnownMoney(minor: Long?, currency: String, modifier: Modifier, style: androidx.compose.ui.text.TextStyle) {
    if (minor == null) Text("—", modifier, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant) else Money(minor, currency, modifier, style = style)
}

@Composable
private fun NetWorthCard(state: HomeState) {
    val display = LocalDisplay.current
    AppCard(Modifier.fillMaxWidth().testTag("net-worth")) {
        Text(stringResource(R.string.home_net_worth), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        KnownMoney(state.netWorthMinor, display.localCurrency, Modifier.testTag("net-worth-value"), com.yourfinanceapp.app.ui.theme.AmountStyle)
        Text(stringResource(R.string.home_net_worth_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider(Modifier.padding(vertical = Spacing.xs))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.home_available), style = MaterialTheme.typography.labelLarge)
                Text(stringResource(R.string.home_available_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            KnownMoney(state.availableMinor, display.localCurrency, Modifier.testTag("available-value"), MaterialTheme.typography.titleMedium)
        }
    }
}

// ---------------------------------------------------------------- gauges (UI-HOM-007, FR-HOM-014)

/** UI-STA-002: only the most pressing advice; the others are one touch away. */
@Composable
private fun TopAdvice(advice: List<com.yourfinanceapp.rules.statistics.Advice>, actions: HomeActions) {
    val top = advice.firstOrNull() ?: return
    com.yourfinanceapp.app.ui.statistics.AdviceCard(top, actions.onAdvice, onHide = { actions.onHideAdvice(top) }) {
        if (advice.size > 1) QuietButton(stringResource(R.string.adv_all, advice.size), { actions.onAdvice(com.yourfinanceapp.app.ui.shell.Route.Statistics(com.yourfinanceapp.app.ui.shell.StatisticsSection.ADVICE)) }, Modifier.testTag("advice-all"))
    }
}

@Composable
private fun GaugesCard(gauges: List<Gauge>, loading: Boolean, onGauge: (GaugeKind) -> Unit) {
    AppCard(Modifier.fillMaxWidth().testTag("gauges")) {
        Text(stringResource(R.string.home_gauges), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (loading && gauges.isEmpty()) EmptyLine(R.string.home_loading)
        // DEC-168: the seven gauges at once, three per row.
        com.yourfinanceapp.app.ui.components.GaugeGrid(gauges) { onGauge(it.kind) }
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
        // UI-HOM-007: every account, from the bottom left like the other cards.
        if (state.ownAccounts.isNotEmpty()) QuietButton(stringResource(R.string.home_show_more), actions.onAllAccounts, Modifier.testTag("more-accounts"))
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
    val color = colorOf(account.shownColor, MaterialTheme.colorScheme.primaryContainer)
    val ink = inkOn(account.shownColor.takeIf { it.startsWith("#") && it.length == 7 } ?: "#888888")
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
        LocalWorth(account.balanceMinor, account.currency, style = MaterialTheme.typography.bodySmall.merge(ink), color = ink.color)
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
    var query by rememberSaveable { mutableStateOf("") }
    val types = AccountType.entries.associate { it.code to stringResource(Labels.accountType(it)) }
    val found = remember(state.ownAccounts, query, types) { com.yourfinanceapp.rules.text.Search.filter(state.ownAccounts, query) { listOf(it.name, types[it.type].orEmpty()) } }
    val keep = keepLanguage()
    FormSheet(onDismiss) {
        keep {
            Column(Modifier.padding(horizontal = Spacing.l).imePadding(), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(stringResource(R.string.home_choose_accounts), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.home_choose_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val shown = state.accounts.map { it.id }.toSet()
                AppTextField(query, { query = it }, stringResource(R.string.entry_search), Modifier.fillMaxWidth().testTag("choose-search"), icon = "act_search", text = com.yourfinanceapp.app.ui.components.TextSpec.query())
                if (found.isEmpty()) EmptyLine(R.string.search_none)
                LazyColumn(Modifier.fillMaxWidth().testTag("account-choices"), contentPadding = PaddingValues(bottom = Spacing.xl), verticalArrangement = Arrangement.spacedBy(Spacing.s)) { items(found, key = { it.id }) { account ->
                    val on = account.id in shown
                    // DEC-195: a disabled account cannot be chosen for the home.
                    Row(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                            .clickable(enabled = !account.disabled) { if (on) actions.onDeselectAccount(account.id) else actions.onSelectAccount(account.id) }
                            .padding(vertical = Spacing.xs).testTag("pick-account-${account.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // The account on the left, its check box apart on the right (UI-HOM-007).
                        IconBadge(Labels.accountIcon(account.type), colorOf(account.shownColor, MaterialTheme.colorScheme.primaryContainer), inkOn(account.shownColor).color)
                        Spacer(Modifier.width(Spacing.m))
                        Column(Modifier.weight(1f)) {
                            Text(account.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(stringResource(Labels.accountType(AccountType.fromCode(account.type))) + if (account.disabled) " · " + stringResource(R.string.acc_disabled_label) else "",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.width(Spacing.l))
                        Checkbox(on && !account.disabled, null, enabled = !account.disabled)
                    }
                } }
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
    val dragTip = rememberDragTip()
    val keep = keepLanguage()
    val layer = androidx.compose.ui.graphics.rememberGraphicsLayer()
    AppCard(modifier.fillMaxWidth().animateContentSize().recorded(layer).testTag("card-${card.kind.code}")) {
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
                        if (index > 0) DropdownMenuItem({ Text(stringResource(R.string.home_move_up)) }, { menu = false; actions.onMove(card.kind, index - 1); dragTip.offer() }, Modifier.testTag("up-${card.kind.code}"))
                        if (index < count - 1) DropdownMenuItem({ Text(stringResource(R.string.home_move_down)) }, { menu = false; actions.onMove(card.kind, index + 1); dragTip.offer() }, Modifier.testTag("down-${card.kind.code}"))
                        DropdownMenuItem({ Text(stringResource(R.string.sta_share)) }, { menu = false; actions.onShare(card.kind, layer) }, Modifier.testTag("share-${card.kind.code}"))
                        DropdownMenuItem({ Text(stringResource(R.string.home_remove_card)) }, { menu = false; removing = true }, Modifier.testTag("remove-${card.kind.code}"))
                    }
                }
            }
        }
        when (card) {
            is HomeCard.Spending -> SpendingContent(card)
            is HomeCard.Latest -> LatestContent(card)
            is HomeCard.Upcoming -> UpcomingContent(card)
            is HomeCard.Statistic -> card.content?.let {
                com.yourfinanceapp.app.ui.statistics.StatCardBody(it, com.yourfinanceapp.app.ui.statistics.StatisticsActions(onComparison = actions.onComparison, onByTag = actions.onByTag, onIncomeView = actions.onIncomeView, onNature = actions.onNature, onDetailed = actions.onDetailed))
            }
                ?: Text(stringResource(R.string.sta_no_data), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    // BR-TRX-031: what came back of an expense may leave its category at zero, or below: it takes no room in the bar.
    val parts = card.slices.map { it.amountMinor.coerceAtLeast(0) }
    val total = parts.sum().coerceAtLeast(1)
    val palette = listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.outline)
    // A single bar split by category, then the top five with their amounts.
    Row(Modifier.fillMaxWidth().height(14.dp).clip(CircleShape)) {
        parts.take(5).forEachIndexed { i, part -> if (part > 0) Box(Modifier.weight(part.toFloat() / total).fillMaxSize().background(palette[i % palette.size])) }
        val rest = parts.drop(5).sum()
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
fun TransactionLine(row: TransactionRow, onClick: (() -> Unit)? = com.yourfinanceapp.app.ui.transactions.LocalOpenTransaction.current?.let { open -> { open(row.id) } }) {
    val transfer = row.type == "transfer"
    val title = rowTitle(row)
    val icon = row.icon ?: if (transfer) "nav_records" else "nav_debts"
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
        Column(horizontalAlignment = Alignment.End) {
            SignedMoney(row)
            OtherAmounts(row)
        }
    }
}

/** What a movement is in any list: its category, a transfer, or whose debt it moved. */
@Composable
fun rowTitle(row: TransactionRow): String {
    val income = row.type == "income"
    return when {
        row.type == "transfer" -> stringResource(R.string.trx_transfer)
        row.back == "card_cashback" -> stringResource(R.string.trx_card_cashback_name)
        row.back != null -> stringResource(if (row.back == "cashback") R.string.trx_cashback_of else R.string.trx_refund_of, row.category.orEmpty())
        row.lateInterest -> stringResource(R.string.trx_late_interest)
        row.category != null -> row.category
        row.debt == null -> stringResource(R.string.trx_debt)
        row.debt.lent -> stringResource(if (income) R.string.trx_debt_paid_me else R.string.trx_debt_lent, row.debt.person)
        else -> stringResource(if (income) R.string.trx_debt_borrowed else R.string.trx_debt_paid, row.debt.person)
    }
}

/**
 * The amount of a transaction in any list, with its sign and its color. A transfer neither earns nor spends: only the
 * list of one account says whether it entered it.
 */
@Composable
fun SignedMoney(row: TransactionRow) {
    val transfer = row.type == "transfer"
    val income = row.type == "income"
    val color = when { transfer -> MaterialTheme.colorScheme.onSurface; income -> com.yourfinanceapp.app.ui.theme.incomeText; else -> MaterialTheme.colorScheme.error }
    val sign = when { transfer -> when (row.entered) { true -> "+"; false -> "−"; null -> "" }; income -> "+"; else -> "−" }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (sign.isNotEmpty() && !LocalDisplay.current.hideAmounts) Text(sign, Modifier.testTag("sign-${row.id}"), style = MaterialTheme.typography.bodyLarge, color = color)
        Money(row.amountMinor, row.currency, style = MaterialTheme.typography.bodyLarge, color = color)
    }
}

/** DEC-227: what was typed or moved in another currency, and what it is worth in the local one, small below the amount. */
@Composable
fun OtherAmounts(row: TransactionRow) {
    val display = LocalDisplay.current
    // A mask under a mask says nothing (BR-SET-002).
    if (display.hideAmounts) return
    val style = MaterialTheme.typography.bodySmall
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    row.original?.let { Text(display.shown(it.minor, it.currency), Modifier.testTag("trx-original-${row.id}"), style = style, color = color) }
    row.other?.let { Text(display.shown(it.minor, it.currency), Modifier.testTag("trx-other-${row.id}"), style = style, color = color) }
    row.worth?.let { Text(stringResource(R.string.cur_local_worth, display.shown(it.minor, it.currency)), Modifier.testTag("trx-worth-${row.id}"), style = style, color = color) }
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
            Money(row.amountMinor, row.currency, style = MaterialTheme.typography.bodyLarge, color = if (row.type == "income") com.yourfinanceapp.app.ui.theme.incomeText else MaterialTheme.colorScheme.onSurface)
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

/** Date and time of an instant in the zone it was recorded in, as the user's language writes them. */
@Composable
fun dateAndTime(millis: Long, zone: String): String {
    val locale = locale()
    val date = Instant.ofEpochMilli(millis).atZone(runCatching { ZoneId.of(zone) }.getOrDefault(ZoneId.systemDefault()))
    return date.format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale))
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
    FormSheet(onDismiss, holds = listOf(chosen)) {
        keep {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).padding(bottom = Spacing.xl), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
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

/** DEC-168: the cards not on the home yet, searchable, each with a sample of how it looks with data. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CatalogSheet(addable: List<CardKind>, onPick: (CardKind) -> Unit, onDismiss: () -> Unit) {
    var confirming by rememberSaveable { mutableStateOf<CardKind?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    val keep = keepLanguage()
    val titles = addable.associateWith { stringResource(Labels.card(it)) }
    val explanations = addable.associateWith { stringResource(com.yourfinanceapp.app.ui.statistics.explanation(it)) }
    val samples = sampleLabels()
    val shown = remember(addable, query, titles) { com.yourfinanceapp.rules.text.Search.filter(addable, query) { listOf(titles.getValue(it), explanations.getValue(it)) } }
    FormSheet(onDismiss) {
        keep {
            Column(Modifier.padding(horizontal = Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(stringResource(R.string.home_add_cards), style = MaterialTheme.typography.titleLarge)
                AppTextField(query, { query = it }, stringResource(R.string.entry_search), Modifier.fillMaxWidth().testTag("catalog-search"), icon = "act_search", text = com.yourfinanceapp.app.ui.components.TextSpec.query())
                if (addable.isEmpty()) EmptyLine(R.string.home_no_cards) else if (shown.isEmpty()) EmptyLine(R.string.search_none)
                LazyColumn(Modifier.fillMaxWidth().testTag("catalog"), contentPadding = PaddingValues(bottom = Spacing.xl), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                    items(shown, key = { it.code }) { kind ->
                        AppCard(Modifier.fillMaxWidth().testTag("catalog-${kind.code}"), onClick = { confirming = kind }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(titles.getValue(kind), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                AppIcon("act_add", stringResource(R.string.action_add), size = 22.dp, tint = MaterialTheme.colorScheme.primary)
                            }
                            Text(explanations.getValue(kind), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            com.yourfinanceapp.app.ui.statistics.StatSamples.of(kind) { samples[it] ?: it }?.let { sample ->
                                Text(stringResource(R.string.home_sample), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                com.yourfinanceapp.app.ui.statistics.StatCardBody(sample)
                            }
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

/** The names of the samples in the app's language. */
@Composable
private fun sampleLabels(): Map<String, String> = mapOf(
    "Savings" to stringResource(R.string.sample_savings), "Wallet" to stringResource(R.string.sample_wallet), "Card" to stringResource(R.string.sample_card),
    "Rent" to stringResource(R.string.sample_rent), "Services" to stringResource(R.string.sample_services), "Phone" to stringResource(R.string.sample_phone),
    "Food" to stringResource(R.string.sample_food), "Transport" to stringResource(R.string.sample_transport), "Home" to stringResource(R.string.sample_home),
    "Fun" to stringResource(R.string.sample_fun), "Health" to stringResource(R.string.sample_health), "Salary" to stringResource(R.string.sample_salary),
    "Other" to stringResource(R.string.sample_other),
)

/**
 * DEC-202: after "Move up" or "Move down", a window tells that holding a card lets the user drag it anywhere,
 * until the user asks not to see it again (kept on the device).
 */
class DragTip internal constructor(private val prefs: android.content.SharedPreferences?) {
    var showing by mutableStateOf(false)
        private set

    fun offer() { if (prefs?.getBoolean(KEY, false) != true) showing = true }
    fun close() { showing = false }
    fun never() { prefs?.edit()?.putBoolean(KEY, true)?.apply(); showing = false }

    private companion object { const val KEY = "drag_cards_hidden" }
}

@Composable
fun rememberDragTip(): DragTip {
    val context = androidx.compose.ui.platform.LocalContext.current
    val tip = remember { DragTip(runCatching { context.getSharedPreferences("tips", android.content.Context.MODE_PRIVATE) }.getOrNull()) }
    if (tip.showing) {
        val keep = keepLanguage()
        androidx.compose.material3.AlertDialog(
            onDismissRequest = tip::close, modifier = Modifier.testTag("drag-tip"),
            icon = { AppIcon("act_sort", null) },
            title = { keep { Text(stringResource(R.string.home_drag_tip_title)) } },
            text = { keep { Text(stringResource(R.string.home_drag_tip_body)) } },
            confirmButton = { keep { PrimaryButton(stringResource(R.string.action_close), tip::close, Modifier.testTag("drag-tip-close")) } },
            dismissButton = { keep { QuietButton(stringResource(R.string.tip_never), tip::never, Modifier.testTag("drag-tip-never")) } },
        )
    }
    return tip
}

/** The card draws as usual and is also recorded in [layer], the image that is shared (FR-HOM-013). */
private fun Modifier.recorded(layer: androidx.compose.ui.graphics.layer.GraphicsLayer): Modifier =
    this.then(Modifier.drawWithContent {
        layer.record { this@drawWithContent.drawContent() }
        drawLayer(layer)
    })
