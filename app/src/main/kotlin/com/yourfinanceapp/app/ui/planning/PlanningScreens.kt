package com.yourfinanceapp.app.ui.planning

import com.yourfinanceapp.app.ui.components.DayDialog
import com.yourfinanceapp.app.ui.components.AmountField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.budgets.domain.BudgetInput
import com.yourfinanceapp.app.budgets.domain.BudgetStatus
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.goals.domain.GoalInput
import com.yourfinanceapp.app.goals.domain.PocketOption
import com.yourfinanceapp.app.ui.accounts.safeHex
import com.yourfinanceapp.app.ui.catalog.IconPickerSheet
import com.yourfinanceapp.app.ui.common.Labels
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNavigator
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.common.Money
import com.yourfinanceapp.app.ui.common.colorOf
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.ColorPicker
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.EmptyState
import com.yourfinanceapp.app.ui.components.IconBadge
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.SearchSheet
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.SheetRow
import com.yourfinanceapp.app.ui.components.SwitchRow
import com.yourfinanceapp.app.ui.components.inkOn
import com.yourfinanceapp.app.ui.home.longDate
import com.yourfinanceapp.app.ui.notifications.NotifyOff
import com.yourfinanceapp.app.ui.notifications.canNotify
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.transactions.TransactionOptions
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.budget.BudgetPeriod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.math.RoundingMode
import java.time.LocalDate
import com.yourfinanceapp.rules.notification.NotificationType

@Composable
private fun <T> ListWithNew(
    tag: String, items: List<T>?, key: (T) -> String, empty: Triple<String, Int, Int>, newLabel: Int, onNew: () -> Unit,
    header: (@Composable () -> Unit)? = null, row: @Composable (T, Modifier) -> Unit,
) {
    Box(Modifier.fillMaxSize().testTag(tag)) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Spacing.l, end = Spacing.l, top = Spacing.s, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            header?.let { item(key = "header") { it() } }
            if (items != null && items.isEmpty()) item(key = "empty") {
                EmptyState(empty.first, stringResource(empty.second), stringResource(empty.third)) { PrimaryButton(stringResource(newLabel), onNew, Modifier.testTag("$tag-empty-new"), icon = "act_add") }
            }
            items(items.orEmpty(), key = key) { row(it, Modifier.animateItem()) }
        }
        FloatingActionButton(onNew, Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(Spacing.l).testTag("$tag-new"),
            containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
            AppIcon("act_add", stringResource(newLabel), tint = MaterialTheme.colorScheme.onPrimary)
        }
    }
}

fun periodLabel(p: BudgetPeriod): Int = when (p) {
    BudgetPeriod.WEEKLY -> R.string.bud_weekly; BudgetPeriod.MONTHLY -> R.string.bud_monthly; BudgetPeriod.YEARLY -> R.string.bud_yearly; BudgetPeriod.ONE_TIME -> R.string.bud_one_time
}

// ---------------------------------------------------------------- budgets

/** FR-BUD-002, FR-BUD-003: each budget with spent, left and percentage; exceeded first (UI-BUD-002). */
@Composable
fun BudgetsScreen(rows: List<BudgetStatus>?, today: LocalDate, onOpen: (String) -> Unit, onNew: () -> Unit, onAchievement: (BudgetStatus) -> Unit = {}) {
    val display = LocalDisplay.current
    ListWithNew("budgets", rows, { it.budget.id }, Triple("nav_budgets", R.string.bud_empty_title, R.string.bud_empty_body), R.string.bud_new_title, onNew) { s, modifier ->
        val b = s.budget
        val p = s.progress
        val finished = b.endDate?.let(LocalDate::parse)?.isBefore(today) == true
        val color = when { p.exceeded -> MaterialTheme.colorScheme.error; s.projection.atRisk -> Color(0xFFF59E0B); else -> MaterialTheme.colorScheme.primary }
        AppCard(modifier.fillMaxWidth().testTag("budget-${b.id}"), onClick = { onOpen(b.id) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(b.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(periodLabel(BudgetPeriod.fromCode(b.period))) + if (finished) " · " + stringResource(R.string.bud_finished) else "",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("${p.percentUsed.setScale(0, RoundingMode.HALF_UP)} %", style = MaterialTheme.typography.titleMedium, color = color, modifier = Modifier.testTag("budget-percent-${b.id}"))
            }
            LinearProgressIndicator({ (p.spentMinor.toFloat() / p.amountMinor.coerceAtLeast(1)).coerceIn(0f, 1f) }, Modifier.fillMaxWidth(), color = color)
            Row {
                Text(stringResource(R.string.bud_spent, display.shown(p.spentMinor, b.currency)), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                Text(if (p.exceeded) stringResource(R.string.bud_over, display.shown(-p.leftMinor, b.currency)) else stringResource(R.string.bud_left, display.shown(p.leftMinor, b.currency)),
                    style = MaterialTheme.typography.bodySmall, color = if (p.exceeded) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (s.projection.atRisk && !p.exceeded) Text(stringResource(R.string.bud_at_risk), style = MaterialTheme.typography.labelMedium, color = color, modifier = Modifier.testTag("budget-risk-${b.id}"))
            // DEC-211: the period just ended was kept.
            s.kept?.let { k ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.ach_budget_kept_in, "${longDate(k.start.toString())} – ${longDate(k.end.toString())}"), Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                    androidx.compose.material3.TextButton({ onAchievement(s) }, Modifier.testTag("budget-share-${b.id}")) { Text(stringResource(R.string.ach_share)) }
                }
            }
        }
    }
}

private enum class BudgetChoosing { CURRENCY, CATEGORIES, ACCOUNTS, START, END }

/**
 * UI-BUD-001: main, set your budget, define your budget, notifications. Without [tags] it is a group's budget,
 * which counts every expense attached to the group and has no scope to choose (FR-GRP-005).
 */
@Composable
fun EditBudgetScreen(form: BudgetForm, options: TransactionOptions, currencies: List<String>, onSave: () -> Unit, onDelete: (() -> Unit)?, tags: com.yourfinanceapp.app.ui.catalog.TagMaker?) {
    var choosing by rememberSaveable { mutableStateOf<BudgetChoosing?>(null) }
    val scope = options.keeping(form.counted)
    val all = stringResource(R.string.bud_all)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("edit-budget"), verticalArrangement = Arrangement.spacedBy(Spacing.l)) {
        Section(R.string.bud_section_main) {
            AppTextField(form.name, { form.name = it }, stringResource(R.string.acc_name), Modifier.fillMaxWidth().testTag("bud-name"), text = com.yourfinanceapp.app.ui.components.TextSpec.name())
            AppTextField(form.description, { form.description = it }, stringResource(R.string.acc_description), Modifier.fillMaxWidth().testTag("bud-description"), singleLine = false, text = com.yourfinanceapp.app.ui.components.TextSpec.note())
            Text(stringResource(R.string.bud_period), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                BudgetPeriod.entries.forEach { p -> AppChip(stringResource(periodLabel(p)), form.period == p, { form.period = p }, Modifier.testTag("bud-period-${p.code}")) }
            }
            if (form.period == BudgetPeriod.ONE_TIME) Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                SecondaryButton("${stringResource(R.string.bud_start)}: ${form.start?.let { longDate(it.toString()) } ?: "–"}", { choosing = BudgetChoosing.START }, Modifier.weight(1f).testTag("bud-start"))
                SecondaryButton("${stringResource(R.string.bud_end)}: ${form.end?.let { longDate(it.toString()) } ?: "–"}", { choosing = BudgetChoosing.END }, Modifier.weight(1f).testTag("bud-end"))
            }
        }
        Section(R.string.bud_section_amount) {
            AmountField(form.amount, { form.amount = it }, stringResource(R.string.pln_amount), Modifier.fillMaxWidth().testTag("bud-amount"))
            SecondaryButton("${stringResource(R.string.acc_currency)}: ${form.currency.ifEmpty { stringResource(R.string.entry_choose) }}", { choosing = BudgetChoosing.CURRENCY },
                Modifier.fillMaxWidth().testTag("bud-currency"), icon = "act_currency")
        }
        if (tags != null) Section(R.string.bud_section_scope) {
            SecondaryButton("${stringResource(R.string.bud_categories)}: ${scope.categories.filter { it.id in form.categoryIds }.joinToString { it.path }.ifEmpty { all }}",
                { choosing = BudgetChoosing.CATEGORIES }, Modifier.fillMaxWidth().testTag("bud-categories"), icon = "cat_other_box")
            SecondaryButton("${stringResource(R.string.bud_accounts)}: ${scope.accounts.filter { it.id in form.accountIds }.joinToString { it.name }.ifEmpty { all }}",
                { choosing = BudgetChoosing.ACCOUNTS }, Modifier.fillMaxWidth().testTag("bud-accounts"), icon = "nav_accounts")
            com.yourfinanceapp.app.ui.catalog.TagsField(stringResource(R.string.bud_tags), options.tags, form.tagIds, { form.tagIds.clear(); form.tagIds.addAll(it) }, tags,
                max = null, empty = all)
        }
        Section(R.string.bud_section_alerts) {
            // FR-NOT-008: an alert nobody would see cannot be set.
            val can = canNotify(NotificationType.BUDGETS)
            NotifyOff(NotificationType.BUDGETS)
            SwitchRow(stringResource(R.string.bud_tendency), form.tendency, { form.tendency = it }, Modifier.testTag("bud-tendency"), description = stringResource(R.string.bud_tendency_hint), enabled = can)
            SwitchRow(stringResource(R.string.bud_exceeded), form.exceeded, { form.exceeded = it }, Modifier.testTag("bud-exceeded"), description = stringResource(R.string.bud_exceeded_hint), enabled = can)
        }
        PrimaryButton(stringResource(R.string.action_save), onSave, Modifier.fillMaxWidth().testTag("bud-save"), icon = "act_save")
        if (onDelete != null) SecondaryButton(stringResource(R.string.bud_delete), onDelete, Modifier.fillMaxWidth().testTag("bud-delete"), icon = "act_delete")
        Spacer(Modifier.navigationBarsPadding())
    }
    fun toggle(list: MutableList<String>, id: String) { if (id in list) list.remove(id) else list.add(id) }
    when (choosing) {
        BudgetChoosing.CURRENCY -> com.yourfinanceapp.app.ui.components.CurrencyPickerSheet(form.currency, onPick = { form.currency = it; choosing = null }, onDismiss = { choosing = null }, tag = "bud-currencies")
        // The same picker as transactions, choosing several expense categories (UI-BUD-001).
        BudgetChoosing.CATEGORIES -> com.yourfinanceapp.app.ui.transactions.CategoryPickerSheet(scope, TransactionType.EXPENSE, null,
            onPick = { toggle(form.categoryIds, it) }, onDismiss = { choosing = null }, chosen = form.categoryIds)
        BudgetChoosing.ACCOUNTS -> SearchSheet(stringResource(R.string.bud_accounts), scope.accounts.map { SheetRow(it.id, it.name, it.currency, Labels.accountIcon(it.type.code), selected = it.id in form.accountIds) },
            onPick = { toggle(form.accountIds, it) }, onDismiss = { choosing = null }, tag = "bud-account-list")
        BudgetChoosing.START -> DayDialog(form.start ?: LocalDate.now(), onPick = { form.start = it; if (form.end?.isBefore(it) == true) form.end = null; choosing = null }, onDismiss = { choosing = null })
        BudgetChoosing.END -> DayDialog(form.end ?: form.start ?: LocalDate.now(), onPick = { form.end = it; choosing = null }, onDismiss = { choosing = null }, from = form.start)
        null -> Unit
    }
}

@Composable
private fun Section(title: Int, content: @Composable () -> Unit) {
    AppCard(Modifier.fillMaxWidth()) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        content()
    }
}

// ---------------------------------------------------------------- goals

/** FR-GOL-002, FR-GOL-003: each goal in its color and icon with saved, target, percentage and date. */
@Composable
fun GoalsScreen(rows: List<GoalRow>?, onOpen: (String) -> Unit, onNew: () -> Unit, onAchievement: (GoalRow) -> Unit = {}, header: (@Composable () -> Unit)? = null) {
    val display = LocalDisplay.current
    ListWithNew("goals", rows, { it.goal.id }, Triple("nav_goals", R.string.gol_empty_title, R.string.gol_empty_body), R.string.gol_new_title, onNew, header) { row, modifier ->
        val g = row.goal
        val color = colorOf(g.color, MaterialTheme.colorScheme.primary)
        AppCard(modifier.fillMaxWidth().testTag("goal-${g.id}"), onClick = { onOpen(g.id) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(g.icon, color, inkOn(safeHex(g.color)).color, Modifier.size(44.dp))
                Spacer(Modifier.width(Spacing.m))
                Column(Modifier.weight(1f)) {
                    Text(g.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(R.string.gol_by, longDate(g.desiredDate)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                row.progress?.let { p ->
                    Text(if (p.reached) stringResource(R.string.gol_reached) else "${p.percent.setScale(0, RoundingMode.HALF_UP)} %", style = MaterialTheme.typography.titleMedium,
                        color = if (p.reached) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface, modifier = Modifier.testTag("goal-percent-${g.id}"))
                }
            }
            row.progress?.let { p ->
                LinearProgressIndicator({ (p.savedMinor.toFloat() / p.targetMinor.coerceAtLeast(1)).coerceIn(0f, 1f) }, Modifier.fillMaxWidth(), color = color)
                Text(stringResource(R.string.gol_of, display.shown(p.savedMinor, g.currency), display.shown(p.targetMinor, g.currency)), style = MaterialTheme.typography.bodySmall)
                com.yourfinanceapp.app.ui.currencies.MissingRates(row.missing)
                // DEC-211: a reached goal can be shared.
                if (p.reached) androidx.compose.material3.TextButton({ onAchievement(row) }, Modifier.testTag("goal-share-${g.id}")) { Text(stringResource(R.string.ach_share)) }
            }
        }
    }
}

private enum class GoalChoosing { CURRENCY, DATE, ICON, ACCOUNTS, POCKETS }

/** UI-GOL-001: "What are you saving for?" with name, description, target, already saved, date, color and icon. */
@Composable
fun EditGoalScreen(form: GoalForm, linkable: List<AccountEntity>, currencies: List<String>, readOnly: Boolean, onSave: () -> Unit, onDelete: (() -> Unit)?, shared: SharedGoalState? = null, pockets: List<PocketOption> = emptyList()) {
    var choosing by rememberSaveable { mutableStateOf<GoalChoosing?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("edit-goal"), verticalArrangement = Arrangement.spacedBy(Spacing.l)) {
        Text(stringResource(R.string.gol_question), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        if (readOnly) Text(stringResource(R.string.gol_shared), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("goal-read-only"))
        shared?.let { ContributionsCard(it) }
        AppCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(form.icon, colorOf(form.color, MaterialTheme.colorScheme.primary), inkOn(safeHex(form.color)).color, Modifier.size(56.dp))
                Spacer(Modifier.width(Spacing.m))
                SecondaryButton(stringResource(R.string.cat_choose_icon), { if (!readOnly) choosing = GoalChoosing.ICON }, Modifier.weight(1f).testTag("gol-icon"), icon = "act_icon_choice")
            }
            AppTextField(form.name, { if (!readOnly) form.name = it }, stringResource(R.string.acc_name), Modifier.fillMaxWidth().testTag("gol-name"), text = com.yourfinanceapp.app.ui.components.TextSpec.name())
            AppTextField(form.description, { if (!readOnly) form.description = it }, stringResource(R.string.acc_description), Modifier.fillMaxWidth().testTag("gol-description"), singleLine = false, text = com.yourfinanceapp.app.ui.components.TextSpec.note())
            AmountField(form.target, { if (!readOnly) form.target = it }, stringResource(R.string.gol_target), Modifier.fillMaxWidth().testTag("gol-target"), enabled = !readOnly)
            SecondaryButton("${stringResource(R.string.acc_currency)}: ${form.currency.ifEmpty { stringResource(R.string.entry_choose) }}", { if (!readOnly) choosing = GoalChoosing.CURRENCY },
                Modifier.fillMaxWidth().testTag("gol-currency"), icon = "act_currency")
            if (form.savedEditable) AmountField(form.saved, { if (!readOnly) form.saved = it }, stringResource(R.string.gol_saved), Modifier.fillMaxWidth().testTag("gol-saved"))
            else Text(stringResource(R.string.gol_saved_linked), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("gol-saved-linked"))
            SecondaryButton("${stringResource(R.string.gol_date)}: ${longDate(form.date.toString())}", { if (!readOnly) choosing = GoalChoosing.DATE }, Modifier.fillMaxWidth().testTag("gol-date"), icon = "act_calendar")
            SecondaryButton("${stringResource(R.string.gol_accounts)}: ${linkable.filter { it.id in form.accountIds }.joinToString { it.name }.ifEmpty { "–" }}",
                { if (!readOnly) choosing = GoalChoosing.ACCOUNTS }, Modifier.fillMaxWidth().testTag("gol-accounts"), icon = "acc_type_savings")
            Text(stringResource(R.string.gol_accounts_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (pockets.isNotEmpty()) {
                SecondaryButton("${stringResource(R.string.pck_title)}: ${pockets.filter { it.pocket.id in form.pocketIds }.joinToString { it.pocket.name }.ifEmpty { "–" }}",
                    { if (!readOnly) choosing = GoalChoosing.POCKETS }, Modifier.fillMaxWidth().testTag("gol-pockets"), icon = "cat_finance_savings")
                Text(stringResource(R.string.gol_pockets_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(stringResource(R.string.acc_color), style = MaterialTheme.typography.labelLarge)
            ColorPicker(form.color, { if (!readOnly) form.color = it }, form.name.ifBlank { stringResource(R.string.acc_name) })
        }
        if (!readOnly) {
            PrimaryButton(stringResource(R.string.action_save), onSave, Modifier.fillMaxWidth().testTag("gol-save"), icon = "act_save")
            if (onDelete != null) SecondaryButton(stringResource(R.string.gol_delete), onDelete, Modifier.fillMaxWidth().testTag("gol-delete"), icon = "act_delete")
        }
        Spacer(Modifier.navigationBarsPadding())
    }
    when (choosing) {
        GoalChoosing.CURRENCY -> com.yourfinanceapp.app.ui.components.CurrencyPickerSheet(form.currency, onPick = { form.currency = it; choosing = null }, onDismiss = { choosing = null }, tag = "gol-currencies")
        GoalChoosing.DATE -> DayDialog(form.date, onPick = { form.date = it; choosing = null }, onDismiss = { choosing = null }, from = LocalDate.now().plusDays(1))
        GoalChoosing.ICON -> IconPickerSheet(form.icon, onPick = { form.icon = it; choosing = null }, onDismiss = { choosing = null })
        GoalChoosing.ACCOUNTS -> SearchSheet(stringResource(R.string.gol_accounts), linkable.map { SheetRow(it.id, it.name, it.currency, Labels.accountIcon(it.type), selected = it.id in form.accountIds) },
            onPick = { id -> if (id in form.accountIds) form.accountIds.remove(id) else form.accountIds.add(id) }, onDismiss = { choosing = null }, tag = "gol-account-list")
        GoalChoosing.POCKETS -> SearchSheet(stringResource(R.string.pck_title), pockets.map { SheetRow(it.pocket.id, it.pocket.name, "${it.account.name} · ${it.account.currency}", it.pocket.icon, selected = it.pocket.id in form.pocketIds) },
            onPick = { id -> if (id in form.pocketIds) form.pocketIds.remove(id) else form.pocketIds.add(id) }, onDismiss = { choosing = null }, tag = "gol-pocket-list")
        null -> Unit
    }
}

/** FR-GOL-008, BR-SHR-007: what each member put into the shared goal, and how it is calculated. */
@Composable
fun ContributionsCard(state: SharedGoalState) {
    val display = LocalDisplay.current
    AppCard(Modifier.fillMaxWidth().testTag("goal-contributions")) {
        Text(stringResource(R.string.gol_contributions), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.gol_contributions_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        state.contributions.forEach { c ->
            val name = c.name?.trim()?.ifEmpty { null } ?: stringResource(R.string.activity_deleted_user)
            Row(Modifier.fillMaxWidth().padding(vertical = Spacing.xs).testTag("contribution-${c.userId ?: "deleted"}")) {
                Text(if (c.userId != null && c.userId == state.me) stringResource(R.string.ppl_you, name) else name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text(display.shown(c.amountMinor, state.currency), style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}

/** DEC-211: the achievement of a budget whose period just ended within it; no amount when amounts are hidden. */
@Composable
fun budgetAchievement(s: BudgetStatus): com.yourfinanceapp.app.ui.common.Achievement? {
    val k = s.kept ?: return null
    val display = LocalDisplay.current
    val amount = if (display.hideAmounts) null
        else stringResource(R.string.gol_of, display.shown(k.spentMinor, s.budget.currency), display.shown(s.budget.amountMinor, s.budget.currency))
    return com.yourfinanceapp.app.ui.common.Achievement(R.string.ach_budget_title, s.budget.name, "nav_budgets", null,
        "${longDate(k.start.toString())} – ${longDate(k.end.toString())}", amount)
}

/** DEC-211: the achievement of a reached goal; no amount when amounts are hidden. */
@Composable
fun goalAchievement(row: GoalRow, today: LocalDate): com.yourfinanceapp.app.ui.common.Achievement {
    val display = LocalDisplay.current
    val g = row.goal
    val amount = row.progress?.takeUnless { display.hideAmounts }?.let { display.shown(it.targetMinor, g.currency) }
    return com.yourfinanceapp.app.ui.common.Achievement(R.string.ach_goal_title, g.name, g.icon, g.color, longDate(today.toString()), amount)
}

// ---------------------------------------------------------------- routes

@Composable
fun BudgetsRoute(model: BudgetsViewModel = viewModel()) {
    val rows by model.rows.collectAsState()
    val navigator = LocalNavigator.current
    val display = LocalDisplay.current
    var chosen by remember { mutableStateOf<BudgetStatus?>(null) }
    BudgetsScreen(rows, LocalDate.now(), onOpen = { navigator.open(Route.EditBudget(it)) }, onNew = { navigator.open(Route.EditBudget()) }, onAchievement = { chosen = it })
    chosen?.let { s -> budgetAchievement(s)?.let { com.yourfinanceapp.app.ui.common.AchievementSheet(it, onDismiss = { chosen = null }) } }
}

@Composable
fun EditBudgetRoute(budgetId: String?, model: EditBudgetViewModel = viewModel()) {
    val display = LocalDisplay.current
    val form = com.yourfinanceapp.app.ui.common.rememberForm(display.format) { BudgetForm(display.format) }
    com.yourfinanceapp.app.ui.common.FillOnce(budgetId) { model.fill(form, budgetId) }
    com.yourfinanceapp.app.ui.shell.GuardBack(form)
    val options by model.options.collectAsState()
    val currencies by model.currencies.collectAsState()
    val navigator = LocalNavigator.current
    val notice = LocalNotice.current
    var confirming by remember { mutableStateOf<BudgetInput?>(null) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    EditBudgetScreen(form, options, currencies, onSave = {
        when (val input = form.input()) {
            is RuleResult.Rejected -> notice.show(R.string.msg_c_amount_malformed, true)
            is RuleResult.Ok -> model.check(budgetId, input.value) { refused -> if (refused != null) notice.show(refused.text, true) else confirming = input.value }
        }
    }, onDelete = budgetId?.let { { deleting = true } }, tags = com.yourfinanceapp.app.ui.catalog.rememberTagMaker())
    confirming?.let { input ->
        ConfirmDialog(stringResource(if (budgetId == null) R.string.bud_confirm_new else R.string.acc_confirm_edit), stringResource(R.string.bud_confirm_body), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { confirming = null; model.save(budgetId, input) { r -> notice.show(r.text, r.error); if (r.done) navigator.back() } }, onDismiss = { confirming = null })
    }
    if (deleting && budgetId != null) {
        ConfirmDialog(stringResource(R.string.bud_confirm_delete), stringResource(R.string.bud_confirm_delete_body), stringResource(R.string.bud_delete), stringResource(R.string.action_cancel),
            onConfirm = { deleting = false; model.delete(budgetId) { r -> notice.show(r.text, r.error); if (r.done) navigator.back() } }, onDismiss = { deleting = false }, destructive = true)
    }
}

@Composable
fun GoalsRoute(model: GoalsViewModel = viewModel(), challenges: ChallengesViewModel = viewModel()) {
    val rows by model.rows.collectAsState()
    val views by challenges.views.collectAsState()
    val invitations by challenges.invitations.collectAsState()
    val navigator = LocalNavigator.current
    val display = LocalDisplay.current
    var chosen by remember { mutableStateOf<GoalRow?>(null) }
    GoalsScreen(rows, onOpen = { navigator.open(Route.EditGoal(it)) }, onNew = { navigator.open(Route.EditGoal()) }, onAchievement = { chosen = it },
        header = { if (com.yourfinanceapp.app.core.Features.social) ChallengesEntry(views.orEmpty().count { !it.closed }, invitations.size) { navigator.open(Route.Challenges) } })
    chosen?.let { row -> com.yourfinanceapp.app.ui.common.AchievementSheet(goalAchievement(row, LocalDate.now()), onDismiss = { chosen = null }) }
}

@Composable
fun EditGoalRoute(goalId: String?, model: EditGoalViewModel = viewModel()) {
    val display = LocalDisplay.current
    val form = com.yourfinanceapp.app.ui.common.rememberForm(display.format) { GoalForm(display.format) }
    com.yourfinanceapp.app.ui.common.FillOnce(goalId) { model.fill(form, goalId) }
    LaunchedEffect(goalId) { model.watch(goalId) }
    com.yourfinanceapp.app.ui.shell.GuardBack(form)
    val linkable by model.linkable.collectAsState()
    val pockets by model.pockets.collectAsState()
    val currencies by model.currencies.collectAsState()
    val readOnly by model.readOnly.collectAsState()
    val shared by model.shared.collectAsState()
    val navigator = LocalNavigator.current
    val notice = LocalNotice.current
    var confirming by remember { mutableStateOf<GoalInput?>(null) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    EditGoalScreen(form, linkable, currencies, readOnly, onSave = {
        when (val input = form.input()) {
            is RuleResult.Rejected -> notice.show(R.string.msg_c_amount_malformed, true)
            is RuleResult.Ok -> model.check(goalId, input.value) { refused -> if (refused != null) notice.show(refused.text, true) else confirming = input.value }
        }
    }, onDelete = goalId?.let { { deleting = true } }, shared = shared, pockets = pockets)
    confirming?.let { input ->
        ConfirmDialog(stringResource(if (goalId == null) R.string.gol_confirm_new else R.string.acc_confirm_edit), stringResource(R.string.gol_confirm_body), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { confirming = null; model.save(goalId, input) { r -> notice.show(r.text, r.error); if (r.done) navigator.back() } }, onDismiss = { confirming = null })
    }
    if (deleting && goalId != null) {
        ConfirmDialog(stringResource(R.string.gol_confirm_delete), stringResource(R.string.gol_confirm_delete_body), stringResource(R.string.gol_delete), stringResource(R.string.action_cancel),
            onConfirm = { deleting = false; model.delete(goalId) { r -> notice.show(r.text, r.error); if (r.done) navigator.back() } }, onDismiss = { deleting = false }, destructive = true)
    }
}
