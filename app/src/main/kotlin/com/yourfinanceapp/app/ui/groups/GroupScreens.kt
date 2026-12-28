package com.yourfinanceapp.app.ui.groups

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.GroupActivityEntity
import com.yourfinanceapp.app.core.db.GroupBudgetEntity
import com.yourfinanceapp.app.core.db.GroupEntity
import com.yourfinanceapp.app.core.db.SharedAccountEntity
import com.yourfinanceapp.app.groups.domain.GroupBudgetInput
import com.yourfinanceapp.app.ui.accounts.safeHex
import com.yourfinanceapp.app.ui.common.Labels
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNavigator
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.common.colorOf
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.ColorPicker
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.IconBadge
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.SearchSheet
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.SectionTitle
import com.yourfinanceapp.app.ui.components.SheetRow
import com.yourfinanceapp.app.ui.components.TextSpec
import com.yourfinanceapp.app.ui.components.inkOn
import com.yourfinanceapp.app.ui.home.longDate
import com.yourfinanceapp.app.ui.planning.BudgetForm
import com.yourfinanceapp.app.ui.planning.EditBudgetScreen
import com.yourfinanceapp.app.ui.planning.periodLabel
import com.yourfinanceapp.app.ui.sharing.PeopleCardRoute
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.transactions.TransactionOptions
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.budget.BudgetPeriod
import com.yourfinanceapp.rules.budget.BudgetProgress
import com.yourfinanceapp.rules.sharing.ShareKind
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId

/** The color a new group starts with. */
private const val FIRST_COLOR = "#1565C0"

@Composable
private fun dayOf(millis: Long): String = longDate(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate().toString())

/** FR-GRP-001: the user's groups inside the friends screen, with a way to create one. */
@Composable
fun GroupsSection(groups: List<GroupEntity>, onOpen: (String) -> Unit, onNew: () -> Unit, busy: Boolean = false) {
    Column(Modifier.fillMaxWidth().testTag("groups"), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        SectionTitle(stringResource(R.string.grp_section))
        Text(stringResource(R.string.grp_section_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        groups.forEach { g ->
            AppCard(Modifier.fillMaxWidth().testTag("group-${g.id}"), onClick = { onOpen(g.id) }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                    IconBadge("nav_group_sharing", colorOf(g.color, MaterialTheme.colorScheme.primaryContainer), inkOn(safeHex(g.color)).color)
                    Text(g.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                }
            }
        }
        SecondaryButton(stringResource(R.string.grp_new), onNew, Modifier.fillMaxWidth().testTag("group-new"), icon = "act_add", enabled = !busy)
    }
}

/** The name and the color of a group. */
@Composable
fun GroupSheet(initial: GroupEntity?, onSave: (String, String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial?.name.orEmpty()) }
    var color by rememberSaveable { mutableStateOf(initial?.color ?: FIRST_COLOR) }
    val keep = keepLanguage()
    FormSheet(onDismiss, dirty = name != initial?.name.orEmpty() || color != (initial?.color ?: FIRST_COLOR)) {
        keep {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).padding(bottom = Spacing.l).navigationBarsPadding().imePadding().testTag("group-sheet"),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Text(stringResource(if (initial == null) R.string.grp_new else R.string.grp_edit), style = MaterialTheme.typography.titleLarge)
                AppTextField(name, { name = it }, stringResource(R.string.acc_name), Modifier.fillMaxWidth().testTag("group-name"), text = TextSpec.name(), hint = stringResource(R.string.grp_name_hint))
                Text(stringResource(R.string.acc_color), style = MaterialTheme.typography.labelLarge)
                ColorPicker(color, { color = it }, name.ifBlank { stringResource(R.string.acc_name) })
                PrimaryButton(stringResource(R.string.action_save), { onSave(name.trim(), color) }, Modifier.fillMaxWidth().testTag("group-save"), icon = "act_save", enabled = name.isNotBlank())
            }
        }
    }
}

/** The groups in the friends screen, wired. */
@Composable
fun GroupsSectionRoute(model: GroupsViewModel = viewModel()) {
    val groups by model.list.collectAsState()
    val busy by model.busy.collectAsState()
    val navigator = LocalNavigator.current
    val notice = LocalNotice.current
    var creating by rememberSaveable { mutableStateOf(false) }
    var confirming by remember { mutableStateOf<Pair<String, String>?>(null) }
    GroupsSection(groups, onOpen = { navigator.open(Route.GroupDetail(it)) }, onNew = { creating = true }, busy = busy)
    if (creating) GroupSheet(null, onSave = { name, color ->
        model.check(name, color) { refused -> if (refused != null) notice.show(refused, true) else { creating = false; confirming = name to color } }
    }, onDismiss = { creating = false })
    confirming?.let { (name, color) ->
        ConfirmDialog(stringResource(R.string.grp_confirm_new), stringResource(R.string.grp_confirm_new_body), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { confirming = null; model.create(name, color) { text, id -> notice.show(text, id == null); if (id != null) navigator.open(Route.GroupDetail(id)) } },
            onDismiss = { confirming = null })
    }
}

class GroupActions(
    val onEdit: () -> Unit = {},
    val onDelete: () -> Unit = {},
    val onShare: () -> Unit = {},
    val onStopSharing: (AccountEntity) -> Unit = {},
    val onOpenAccount: (SharedAccountEntity) -> Unit = {},
    val onNewBudget: () -> Unit = {},
    val onOpenBudget: (GroupBudgetEntity) -> Unit = {},
    val onAttach: () -> Unit = {},
    val onDetach: (GroupExpense) -> Unit = {},
    val onSplit: (GroupExpense) -> Unit = {},
    val onCancelSplit: (GroupSplit) -> Unit = {},
)

/** FR-GRP-001 to FR-GRP-007: a group's people, accounts, budgets, expenses with their splits, and activity. */
@Composable
fun GroupScreen(state: GroupState?, busy: Boolean, actions: GroupActions, people: @Composable () -> Unit = {}) {
    if (state == null) return
    val display = LocalDisplay.current
    val color = colorOf(state.group.color, MaterialTheme.colorScheme.primaryContainer)
    LazyColumn(Modifier.fillMaxSize().testTag("group"), contentPadding = PaddingValues(start = Spacing.l, end = Spacing.l, top = Spacing.s, bottom = Spacing.xl), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        if (busy) item(key = "busy") { LinearProgressIndicator(Modifier.fillMaxWidth().testTag("group-busy")) }
        item(key = "head") {
            AppCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                    IconBadge("nav_group_sharing", color, inkOn(safeHex(state.group.color)).color)
                    Text(state.group.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                }
                // BR-GRP-001: only the owner changes or deletes it.
                if (state.owner) Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    SecondaryButton(stringResource(R.string.action_edit), actions.onEdit, Modifier.weight(1f).testTag("group-edit"), icon = "act_edit", enabled = !busy)
                    SecondaryButton(stringResource(R.string.grp_delete), actions.onDelete, Modifier.weight(1f).testTag("group-delete"), icon = "act_delete", enabled = !busy)
                }
            }
        }
        item(key = "people") { people() }

        item(key = "accounts") { Heading(R.string.grp_accounts, R.string.grp_accounts_hint) }
        if (state.myAccounts.isEmpty() && state.others.isEmpty()) item(key = "no-accounts") { Nothing(R.string.grp_accounts_empty, "group-no-accounts") }
        items(state.others, key = { "o-" + it.id }) { a ->
            AccountCard(a.name, a.type, a.color, stringResource(R.string.grp_account_of, state.names[a.ownerId].orEmpty()), display.shown(a.balanceMinor, a.currency), Modifier.testTag("group-account-${a.id}"), onClick = { actions.onOpenAccount(a) })
        }
        items(state.myAccounts, key = { "a-" + it.id }) { a ->
            AccountCard(a.name, a.type, a.color, stringResource(Labels.accountType(com.yourfinanceapp.rules.ledger.AccountType.fromCode(a.type))), display.shown(a.balanceMinor, a.currency), Modifier.testTag("group-mine-${a.id}")) {
                QuietButton(stringResource(R.string.grp_unshare), { actions.onStopSharing(a) }, Modifier.testTag("group-unshare-${a.id}"), enabled = !busy)
            }
        }
        item(key = "share") { SecondaryButton(stringResource(R.string.grp_share_account), actions.onShare, Modifier.fillMaxWidth().testTag("group-share"), icon = "act_share", enabled = !busy) }

        item(key = "budgets") { Heading(R.string.grp_budgets, R.string.grp_budgets_hint) }
        if (state.budgets.isEmpty()) item(key = "no-budgets") { Nothing(R.string.grp_budgets_empty, "group-no-budgets") }
        items(state.budgets, key = { "b-" + it.first.id }) { (b, p) -> BudgetCard(b, p, if (state.owner) ({ actions.onOpenBudget(b) }) else null) }
        if (state.owner) item(key = "new-budget") { SecondaryButton(stringResource(R.string.grp_budget_new), actions.onNewBudget, Modifier.fillMaxWidth().testTag("group-budget-new"), icon = "act_add", enabled = !busy) }

        item(key = "expenses") { Heading(R.string.grp_expenses, R.string.grp_expenses_hint) }
        if (state.expenses.isEmpty()) item(key = "no-expenses") { Nothing(R.string.grp_expenses_empty, "group-no-expenses") }
        items(state.expenses, key = { "e-" + it.id }) { e -> ExpenseCard(e, state, busy, actions) }
        item(key = "attach") { SecondaryButton(stringResource(R.string.grp_attach), actions.onAttach, Modifier.fillMaxWidth().testTag("group-attach"), icon = "act_add", enabled = !busy) }

        item(key = "activity") { SectionTitle(stringResource(R.string.ppl_activity)) }
        if (state.activity.isEmpty()) item(key = "no-activity") { Nothing(R.string.grp_activity_empty, "group-no-activity") }
        items(state.activity, key = { "v-" + it.id }) { v ->
            Column(Modifier.fillMaxWidth().padding(vertical = Spacing.xs).testTag("group-activity-${v.id}")) {
                Text(groupEventText(v, state), style = MaterialTheme.typography.bodyMedium)
                Text(dayOf(v.createdAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Heading(title: Int, hint: Int) = Column {
    SectionTitle(stringResource(title))
    Text(stringResource(hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Nothing(text: Int, tag: String) =
    Text(stringResource(text), Modifier.testTag(tag), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun AccountCard(name: String, type: String, color: String, detail: String, balance: String, modifier: Modifier, onClick: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}) {
    AppCard(modifier.fillMaxWidth(), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
            IconBadge(Labels.accountIcon(type), colorOf(color, MaterialTheme.colorScheme.primaryContainer), inkOn(safeHex(color)).color)
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(balance, style = MaterialTheme.typography.titleSmall)
            }
            trailing()
        }
    }
}

@Composable
private fun BudgetCard(b: GroupBudgetEntity, p: BudgetProgress?, onClick: (() -> Unit)?) {
    val display = LocalDisplay.current
    AppCard(Modifier.fillMaxWidth().testTag("group-budget-${b.id}"), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(b.name, style = MaterialTheme.typography.titleMedium)
                Text(stringResource(periodLabel(BudgetPeriod.fromCode(b.period))), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            p?.let { Text("${it.percentUsed.setScale(0, RoundingMode.HALF_UP)} %", style = MaterialTheme.typography.titleMedium, color = if (it.exceeded) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
        }
        p?.let {
            LinearProgressIndicator({ (it.spentMinor.toFloat() / it.amountMinor.coerceAtLeast(1)).coerceIn(0f, 1f) }, Modifier.fillMaxWidth(), color = if (it.exceeded) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.gol_of, display.shown(it.spentMinor, b.currency), display.shown(it.amountMinor, b.currency)), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ExpenseCard(e: GroupExpense, state: GroupState, busy: Boolean, actions: GroupActions) {
    val display = LocalDisplay.current
    AppCard(Modifier.fillMaxWidth().testTag("group-expense-${e.id}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(e.category ?: stringResource(R.string.trx_expense), style = MaterialTheme.typography.titleMedium)
                Text("${e.who ?: stringResource(R.string.split_me)} · ${dayOf(e.recordedAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                e.note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
            Text(display.shown(e.amountMinor, e.currency), style = MaterialTheme.typography.titleMedium)
        }
        e.split?.shares?.forEach { s ->
            val who = if (s.userId == state.me) stringResource(R.string.split_me) else state.names[s.userId] ?: stringResource(R.string.ppl_former)
            val how = stringResource(when (s.state) { "accepted" -> R.string.grp_share_accepted; "declined" -> R.string.grp_share_declined; else -> R.string.grp_share_pending })
            Text(stringResource(R.string.grp_split_state, who, display.shown(s.amountMinor, e.currency), how), Modifier.testTag("group-share-${s.id}"), style = MaterialTheme.typography.bodySmall)
        }
        // Only the payer splits their expense or takes it out of the group (BR-GRP-003).
        if (e.who == null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s, Alignment.End)) {
            val split = e.split
            if (split == null) {
                QuietButton(stringResource(R.string.grp_detach), { actions.onDetach(e) }, Modifier.testTag("group-detach-${e.id}"), enabled = !busy)
                if (state.names.size > 1) QuietButton(stringResource(R.string.grp_split), { actions.onSplit(e) }, Modifier.testTag("group-split-${e.id}"), enabled = !busy)
            } else if (split.cancellable) QuietButton(stringResource(R.string.grp_split_cancel), { actions.onCancelSplit(split) }, Modifier.testTag("group-split-cancel-${e.id}"), enabled = !busy)
        }
    }
}

/** FR-GRP-007: an entry of the activity in the reader's language. */
@Composable
fun groupEventText(entry: GroupActivityEntity, state: GroupState): String {
    val who = if (entry.actorId == null) stringResource(R.string.activity_deleted_user) else state.names[entry.actorId] ?: stringResource(R.string.ppl_former)
    val budget = state.budgets.firstOrNull { it.first.id == entry.targetId }?.first?.name ?: stringResource(R.string.grp_act_budget_gone)
    return when (entry.kind) {
        "joined" -> stringResource(R.string.ppl_event_joined, who)
        "left" -> stringResource(R.string.ppl_event_left, who)
        "transaction" -> stringResource(R.string.grp_act_transaction, who)
        "split_proposed" -> stringResource(R.string.grp_act_split_proposed, who)
        "split_answered" -> stringResource(R.string.grp_act_split_answered, who)
        "repayment" -> stringResource(R.string.grp_act_repayment, who)
        "budget_exceeded" -> stringResource(R.string.grp_act_budget_exceeded, budget)
        "budget_at_risk" -> stringResource(R.string.grp_act_budget_at_risk, budget)
        else -> stringResource(R.string.ppl_event_other, who)
    }
}

/** BR-GRP-002: the movements of an account another member shares, read only. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedAccountSheet(account: SharedAccountEntity, owner: String, movements: List<GroupExpense>, onDismiss: () -> Unit) {
    val display = LocalDisplay.current
    val keep = keepLanguage()
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        keep {
            Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.l).navigationBarsPadding().testTag("shared-account-sheet"), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(account.name, style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.grp_account_of, owner), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(display.shown(account.balanceMinor, account.currency), style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.grp_movements), style = MaterialTheme.typography.titleMedium)
                if (movements.isEmpty()) Nothing(R.string.grp_movements_empty, "shared-account-empty")
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp), contentPadding = PaddingValues(bottom = Spacing.l)) {
                    items(movements, key = { it.id }) { m ->
                        Row(Modifier.fillMaxWidth().padding(vertical = Spacing.s).testTag("shared-movement-${m.id}"), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(m.category ?: stringResource(R.string.trx_transfer), style = MaterialTheme.typography.bodyLarge)
                                Text(listOfNotNull(dayOf(m.recordedAt), m.note).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(display.shown(m.amountMinor, m.currency), style = MaterialTheme.typography.titleSmall)
                        }
                    }
                }
            }
        }
    }
}

private class Asked(val title: String, val body: String, val button: String, val destructive: Boolean, val run: () -> Unit)

@Composable
fun GroupRoute(groupId: String, model: GroupViewModel = viewModel(key = "group-$groupId")) {
    LaunchedEffect(groupId) { model.watch(groupId) }
    val state by model.state.collectAsState()
    val busy by model.busy.collectAsState()
    val gone by model.gone.collectAsState()
    val navigator = LocalNavigator.current
    val notice = LocalNotice.current
    val context = LocalContext.current
    val display = LocalDisplay.current
    // Deleted, or the user left it: there is nothing to show.
    LaunchedEffect(gone) { if (gone) navigator.back() }
    var asked by remember { mutableStateOf<Asked?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var sharing by rememberSaveable { mutableStateOf(false) }
    var attaching by rememberSaveable { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<Pair<SharedAccountEntity, List<GroupExpense>>?>(null) }
    var openAccount by remember { mutableStateOf<SharedAccountEntity?>(null) }
    // Its id, amount and currency: what the split needs, kept when the phone turns.
    var splitting by rememberSaveable { mutableStateOf<Triple<String, Long, String>?>(null) }
    val shown: (Int, Boolean) -> Unit = { text, error -> notice.show(text, error) }
    fun text(id: Int, vararg args: Any) = context.getString(id, *args)
    LaunchedEffect(openAccount) { viewing = openAccount?.let { it to model.movements(it.id) } }
    val s = state
    GroupScreen(s, busy, GroupActions(
        onEdit = { editing = true },
        onDelete = { asked = Asked(text(R.string.grp_confirm_delete), text(R.string.grp_confirm_delete_body), text(R.string.grp_delete), true) { model.delete(shown) } },
        onShare = { if (s?.shareable.isNullOrEmpty()) notice.show(R.string.grp_share_none, true) else sharing = true },
        onStopSharing = { a -> asked = Asked(text(R.string.grp_unshare_confirm, a.name), text(R.string.grp_unshare_body), text(R.string.grp_unshare), true) { model.stopSharing(a.id, shown) } },
        onOpenAccount = { openAccount = it },
        onNewBudget = { navigator.open(Route.EditGroupBudget(groupId)) },
        onOpenBudget = { navigator.open(Route.EditGroupBudget(groupId, it.id)) },
        onAttach = { if (s?.attachable.isNullOrEmpty()) notice.show(R.string.grp_attach_none, true) else attaching = true },
        onDetach = { e -> asked = Asked(text(R.string.grp_detach_confirm), text(R.string.grp_detach_body), text(R.string.grp_detach), true) { model.detach(e.id, shown) } },
        onSplit = { splitting = Triple(it.id, it.amountMinor, it.currency) },
        onCancelSplit = { split -> model.checkCancelSplit(split.id) { refused ->
            if (refused != null) notice.show(refused, true)
            else asked = Asked(text(R.string.grp_split_cancel_confirm), text(R.string.grp_split_cancel_body), text(R.string.grp_split_cancel), true) { model.cancelSplit(split.id, shown) }
        } },
    ), people = { PeopleCardRoute(ShareKind.GROUP, groupId) })
    if (s == null) return
    if (editing) GroupSheet(s.group, onSave = { name, color ->
        model.checkUpdate(name, color) { refused ->
            if (refused != null) notice.show(refused, true)
            else { editing = false; asked = Asked(text(R.string.grp_confirm_edit), text(R.string.grp_confirm_edit_body), text(R.string.action_save), false) { model.update(name, color, shown) } }
        }
    }, onDismiss = { editing = false })
    if (sharing) SearchSheet(stringResource(R.string.grp_share_account), s.shareable.map { SheetRow(it.id, it.name, it.currency, Labels.accountIcon(it.type)) }, onPick = { id ->
        sharing = false
        val name = s.shareable.firstOrNull { it.id == id }?.name.orEmpty()
        asked = Asked(text(R.string.grp_share_confirm), text(R.string.grp_share_confirm_body, name), text(R.string.grp_share_account), false) { model.share(id, shown) }
    }, onDismiss = { sharing = false }, tag = "group-share-list")
    if (attaching) SearchSheet(stringResource(R.string.grp_attach), s.attachable.map { e ->
        SheetRow(e.id, "${e.category ?: text(R.string.trx_expense)} · ${display.shown(e.amountMinor, e.currency)}", listOfNotNull(dayOf(e.recordedAt), e.note).joinToString(" · "))
    }, onPick = { id ->
        attaching = false
        asked = Asked(text(R.string.grp_attach_confirm), text(R.string.grp_attach_body), text(R.string.grp_attach), false) { model.attach(id, shown) }
    }, onDismiss = { attaching = false }, tag = "group-attach-list")
    viewing?.let { (account, movements) -> SharedAccountSheet(account, s.names[account.ownerId].orEmpty(), movements, onDismiss = { viewing = null; openAccount = null }) }
    splitting?.let { (expense, amount, currency) -> com.yourfinanceapp.app.ui.debts.SplitWithFriends(expense, amount, currency, onDone = { splitting = null }, groupId = groupId) }
    asked?.let { a ->
        ConfirmDialog(a.title, a.body, a.button, stringResource(R.string.action_cancel), onConfirm = { asked = null; a.run() }, onDismiss = { asked = null }, destructive = a.destructive)
    }
}

/** FR-GRP-005: a budget of the group, on the same form as the user's own, without categories, accounts or tags. */
@Composable
fun EditGroupBudgetRoute(groupId: String, budgetId: String?, model: GroupViewModel = viewModel(key = "group-$groupId")) {
    LaunchedEffect(groupId) { model.watch(groupId) }
    val display = LocalDisplay.current
    val form = com.yourfinanceapp.app.ui.common.rememberForm(display.format) { BudgetForm(display.format).also { it.currency = display.localCurrency } }
    com.yourfinanceapp.app.ui.common.FillOnce(budgetId) { budgetId?.let { model.budget(it) }?.let(form::fill) }
    com.yourfinanceapp.app.ui.shell.GuardBack(form)
    val currencies by model.currencies.collectAsState()
    val busy by model.busy.collectAsState()
    val navigator = LocalNavigator.current
    val notice = LocalNotice.current
    var confirming by remember { mutableStateOf<GroupBudgetInput?>(null) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    EditBudgetScreen(form, TransactionOptions(), currencies, onSave = {
        when (val input = form.input()) {
            is RuleResult.Rejected -> notice.show(R.string.msg_c_amount_malformed, true)
            is RuleResult.Ok -> {
                val v = input.value
                val budget = GroupBudgetInput(v.name, v.description, v.period, v.startDate, v.endDate, v.amountMinor, v.currency, v.tendencyAlert, v.exceededAlert)
                if (!busy) model.checkBudget(budget) { refused -> if (refused != null) notice.show(refused, true) else confirming = budget }
            }
        }
    }, onDelete = budgetId?.let { { deleting = true } }, tags = null)
    confirming?.let { input ->
        ConfirmDialog(stringResource(if (budgetId == null) R.string.bud_confirm_new else R.string.acc_confirm_edit), stringResource(R.string.grp_confirm_edit_body), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { confirming = null; model.saveBudget(budgetId, input) { text, error -> notice.show(text, error); if (!error) navigator.back() } }, onDismiss = { confirming = null })
    }
    if (deleting && budgetId != null) ConfirmDialog(stringResource(R.string.bud_confirm_delete), stringResource(R.string.bud_confirm_delete_body), stringResource(R.string.bud_delete), stringResource(R.string.action_cancel),
        onConfirm = { deleting = false; model.deleteBudget(budgetId) { text, error -> notice.show(text, error); if (!error) navigator.back() } }, onDismiss = { deleting = false }, destructive = true)
}
