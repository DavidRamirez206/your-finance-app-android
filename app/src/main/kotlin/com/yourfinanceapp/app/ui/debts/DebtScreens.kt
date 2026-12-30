package com.yourfinanceapp.app.ui.debts

import androidx.compose.ui.draw.clip

import androidx.compose.foundation.clickable

import com.yourfinanceapp.app.ui.components.DayDialog
import com.yourfinanceapp.app.ui.components.AmountField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.core.db.DebtEntity
import com.yourfinanceapp.app.currencies.domain.Exchange
import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.debts.domain.DebtListEntry
import com.yourfinanceapp.app.debts.domain.DebtRecordInput
import com.yourfinanceapp.app.ui.catalog.Outcome
import com.yourfinanceapp.app.ui.catalog.NewPerson
import com.yourfinanceapp.app.ui.catalog.PersonMaker
import com.yourfinanceapp.app.ui.catalog.rememberPersonMaker
import com.yourfinanceapp.app.ui.common.Labels
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNavigator
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.common.Money
import com.yourfinanceapp.app.ui.components.AppCard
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
import com.yourfinanceapp.app.ui.currencies.ExchangeNote
import com.yourfinanceapp.app.ui.currencies.rememberExchange
import com.yourfinanceapp.app.ui.home.longDate
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.transactions.AccountOption
import com.yourfinanceapp.app.ui.transactions.AccountPicker
import com.yourfinanceapp.app.ui.transactions.ContactPicker
import com.yourfinanceapp.app.ui.transactions.TransactionOptions
import com.yourfinanceapp.app.ui.transactions.nowText
import com.yourfinanceapp.app.ui.transactions.overText
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.debt.DebtAction
import com.yourfinanceapp.rules.counterparty.CounterpartyKind
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.ledger.AccountType
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.launch

// ---------------------------------------------------------------- list (UI-DBT-001)

class DebtsActions(
    val onFilters: (DebtFilters) -> Unit = {},
    val onOpen: (String) -> Unit = {},
    val onRecord: (DebtEntity) -> Unit = {},
    val onLent: () -> Unit = {},
    val onBorrowed: () -> Unit = {},
    /** DEC-209: what goes above the active debts, such as the shares to answer. */
    val header: @Composable () -> Unit = {},
)

/** "Active" and "Closed" swiped sideways; search, "View all" with filters, and "I lent" / "I borrowed". */
@Composable
fun DebtsScreen(active: List<DebtListEntry>?, closed: List<DebtListEntry>?, filters: DebtFilters, today: LocalDate, actions: DebtsActions) {
    val pager = rememberPagerState { 2 }
    val scope = rememberCoroutineScope()
    var searching by rememberSaveable { mutableStateOf(filters.query.isNotEmpty()) }
    var menu by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().testTag("debts")) {
        Column(Modifier.fillMaxSize()) {
            TabRow(pager.currentPage) {
                listOf(R.string.dbt_active, R.string.dbt_closed).forEachIndexed { i, label ->
                    Tab(pager.currentPage == i, { scope.launch { pager.animateScrollToPage(i) } }, Modifier.testTag("debts-tab-$i"), text = { Text(stringResource(label)) })
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.s), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                listOf(null to R.string.dbt_all_kinds, DebtKind.LENT to R.string.dbt_lent, DebtKind.BORROWED to R.string.dbt_borrowed).forEach { (k, label) ->
                    AppChip(stringResource(label), filters.kind == k, { actions.onFilters(filters.copy(kind = k)) }, Modifier.testTag("debts-kind-${k?.code ?: "all"}"))
                }
                Spacer(Modifier.weight(1f))
                IconButton({ searching = !searching; if (!searching) actions.onFilters(filters.copy(query = "")) }, Modifier.testTag("debts-search-toggle")) {
                    AppIcon(if (searching) "act_close" else "act_search", stringResource(R.string.entry_search))
                }
            }
            if (searching) AppTextField(filters.query, { actions.onFilters(filters.copy(query = it)) }, stringResource(R.string.entry_search),
                Modifier.fillMaxWidth().padding(horizontal = Spacing.l).testTag("debts-search"), icon = "act_search", text = com.yourfinanceapp.app.ui.components.TextSpec.query())
            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { page ->
                val list = if (page == 0) active else closed
                LazyColumn(Modifier.fillMaxSize().testTag("debts-list-$page"), contentPadding = PaddingValues(start = Spacing.l, end = Spacing.l, top = Spacing.s, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    if (page == 0) item(key = "header") { actions.header() }
                    if (list != null && list.isEmpty()) item(key = "empty") {
                        if (filters.query.isNotBlank()) EmptyState("act_search", stringResource(R.string.search_none), stringResource(R.string.search_none_hint))
                        else EmptyState("nav_debts", stringResource(if (page == 0) R.string.dbt_empty_active else R.string.dbt_empty_closed), stringResource(R.string.dbt_empty_body))
                    }
                    items(list.orEmpty(), key = { it.debt.id }) { e -> DebtCard(e, today, Modifier.animateItem(), onOpen = { actions.onOpen(e.debt.id) }, onRecord = if (page == 0) ({ actions.onRecord(e.debt) }) else null) }
                    if (page == 0 && !filters.showAll && (list?.size ?: 0) >= 10) item(key = "all") {
                        QuietButton(stringResource(R.string.dbt_view_all), { actions.onFilters(filters.copy(showAll = true)) }, Modifier.fillMaxWidth().testTag("debts-view-all"))
                    }
                }
            }
        }
        Box(Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(Spacing.l)) {
            FloatingActionButton({ menu = true }, Modifier.testTag("debts-new"), containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
                AppIcon("act_add", stringResource(R.string.dbt_new), tint = MaterialTheme.colorScheme.onPrimary)
            }
            val keep = keepLanguage()
            DropdownMenu(menu, { menu = false }) {
                keep {
                    Column {
                        DropdownMenuItem({ Text(stringResource(R.string.dbt_i_lent)) }, { menu = false; actions.onLent() }, Modifier.testTag("debts-lent"))
                        DropdownMenuItem({ Text(stringResource(R.string.dbt_i_borrowed)) }, { menu = false; actions.onBorrowed() }, Modifier.testTag("debts-borrowed"))
                    }
                }
            }
        }
    }
}

@Composable
private fun DebtCard(e: DebtListEntry, today: LocalDate, modifier: Modifier, onOpen: () -> Unit, onRecord: (() -> Unit)?) {
    val d = e.debt
    val lent = d.kind == DebtKind.LENT.code
    val overdue = d.status == "active" && d.dueDate != null && LocalDate.parse(d.dueDate).isBefore(today)
    AppCard(modifier.fillMaxWidth().testTag("debt-${d.id}"), onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge("nav_debts", if (lent) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.errorContainer,
                if (lent) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onErrorContainer, Modifier.size(40.dp))
            Spacer(Modifier.width(Spacing.m))
            Column(Modifier.weight(1f)) {
                Text(e.counterpartyName, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(if (lent) R.string.dbt_owes_you else R.string.dbt_you_owe), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(horizontalAlignment = Alignment.End) {
                Money(d.outstandingMinor, d.currency, style = MaterialTheme.typography.titleSmall)
                Text(d.dueDate?.let { stringResource(R.string.dbt_due, longDate(it)) } ?: stringResource(R.string.dbt_no_due), style = MaterialTheme.typography.bodySmall,
                    color = if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                if (d.status == "active" && d.dueDate != null) DueLabel(com.yourfinanceapp.rules.debt.DebtDue.state(LocalDate.parse(d.dueDate), today), d.id)
            }
        }
        if (d.principalMinor > 0) LinearProgressIndicator({ (1f - d.outstandingMinor.toFloat() / d.principalMinor).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
        if (onRecord != null) SecondaryButton(stringResource(if (e.installments == null) R.string.dbt_add_record else R.string.acc_card_see_installments), onRecord, Modifier.fillMaxWidth().testTag("debt-record-${d.id}"), icon = "act_add")
    }
}

/** FR-DBT-004: repay or increase, from or into an account, the amount in the debt's currency; in an account of another one, what it is there (BR-DBT-003). */
/** Neither lent from a credit card, which is a cash advance, nor received in one (BR-DBT-009): it only pays back what is borrowed. */
private fun List<AccountOption>.ofDebt(paysBack: Boolean): List<AccountOption> = if (paysBack) this else filter { it.type != AccountType.CREDIT_CARD }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DebtRecordSheet(draft: RecordDraft, options: TransactionOptions, onSave: (DebtRecordInput) -> Unit, onDismiss: () -> Unit, onNewAccount: (() -> Unit)? = null, created: String? = null) {
    val display = LocalDisplay.current
    val notice = LocalNotice.current
    var action by rememberSaveable { mutableStateOf(draft.action) }
    var accountId by rememberSaveable { mutableStateOf(draft.debt.accountId.takeIf { id -> options.accounts.any { it.id == id } }) }
    var amount by rememberSaveable { mutableStateOf("") }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val keep = keepLanguage()
    // Opened before the accounts were read: the debt's own is chosen as soon as they are.
    LaunchedEffect(options.accounts) { if (accountId == null) accountId = draft.debt.accountId.takeIf { id -> options.accounts.any { it.id == id } } }
    // The account created from here is the chosen one.
    LaunchedEffect(created) { if (created != null) accountId = created }
    val offered = options.accounts.ofDebt(draft.debt.kind == DebtKind.BORROWED.code && action == DebtAction.REPAY)
    // A credit card that was going to pay does not receive what is borrowed (BR-DBT-009): another account is chosen.
    val account = offered.firstOrNull { it.id == accountId }
    val exchange = rememberExchange(draft.debt.currency, account?.currency)
    com.yourfinanceapp.app.ui.components.FormSheet(onDismiss, holds = listOf(action, accountId, amount)) {
        keep {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().testTag("debt-record-sheet"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.dbt_add_record), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    AppChip(stringResource(R.string.dbt_repay), action == DebtAction.REPAY, { action = DebtAction.REPAY }, Modifier.testTag("record-repay"))
                    if (!draft.repayOnly) AppChip(stringResource(R.string.dbt_increase), action == DebtAction.INCREASE, { action = DebtAction.INCREASE }, Modifier.testTag("record-increase"))
                }
                SecondaryButton("${stringResource(R.string.trx_account)}: ${account?.name ?: stringResource(R.string.entry_choose)}", { choosing = true }, Modifier.fillMaxWidth().testTag("record-account"), icon = "nav_accounts")
                AccountBalance(account, "record-balance")
                // Checked while typing (BR-DBT-004, BR-ACC-004): never more than what is owed, never more than the account holds.
                val typed = parseMinor(display.format, amount)
                val moved = if (exchange == null) typed else typed?.let(exchange::convert)
                val leaves = (draft.debt.kind == "lent" && action == DebtAction.INCREASE) || (draft.debt.kind == "borrowed" && action == DebtAction.REPAY)
                val owedProblem = if (action == DebtAction.REPAY && typed != null && typed > draft.debt.outstandingMinor)
                    stringResource(R.string.dbt_more_than_owed, display.shown(draft.debt.outstandingMinor, draft.debt.currency)) else null
                val balanceProblem = if (leaves && account != null && !account.type.isDebt) account.overText(moved) else null
                val zero = if (typed == 0L) stringResource(R.string.msg_c_amount_positive) else null
                AmountField(amount, { amount = it }, stringResource(R.string.pln_amount), Modifier.fillMaxWidth().testTag("record-amount"),
                    error = owedProblem ?: zero ?: balanceProblem, currency = draft.debt.currency)
                ExchangeNote(exchange, typed, R.string.cur_in_account, tag = "record-converted")
                PrimaryButton(stringResource(R.string.action_save), {
                    val recorded = typed?.let { exchange?.record(it) }
                    when {
                        account == null -> notice.show(R.string.msg_c_account_missing, true)
                        typed == null -> notice.show(R.string.msg_c_amount_malformed, true)
                        owedProblem != null -> notice.show(R.string.msg_rule_dbt_004, true)
                        balanceProblem != null -> notice.show(if (moved!! <= account.balanceMinor) R.string.msg_pck_in_pockets else R.string.msg_rule_acc_004, true)
                        zero != null -> notice.show(R.string.msg_c_amount_positive, true)
                        recorded is RuleResult.Rejected -> notice.show(UserMessages.refusal(recorded.violation.ruleId, recorded.violation.detail), true)
                        else -> onSave(DebtRecordInput(debtId = draft.debt.id, action = action, accountId = account.id, amountMinor = typed, accountAmountMinor = (recorded as? RuleResult.Ok)?.value))
                    }
                }, Modifier.fillMaxWidth().testTag("record-save"), icon = "act_save")
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
    if (choosing) AccountPicker(stringResource(R.string.trx_account), offered, accountId,
        onPick = { accountId = it; choosing = false }, onNew = onNewAccount?.let { { choosing = false; it() } }, onDismiss = { choosing = false }, tag = "record-accounts")
}

// ---------------------------------------------------------------- detail

private const val RECORDS_PAGE = 5

/** The debt, its records, and its due date with the changes it had (FR-DBT-007). */
@Composable
fun DebtDetailScreen(
    detail: DebtDetail?, onExtend: () -> Unit, onGiveUp: () -> Unit = {}, onCategory: () -> Unit = {}, /** FR-DBT-018: true to owe it again. */ onForgive: (Boolean) -> Unit = {}, /** FR-DBT-019. */ onDelete: () -> Unit = {},
    /** FR-DBT-017: records the interest of a month. */ onInterest: (Long) -> Unit = {}, today: LocalDate = LocalDate.now(), linked: @Composable () -> Unit = {},
) {
    if (detail == null) return
    val d = detail.debt
    val display = LocalDisplay.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("debt-detail"), verticalArrangement = Arrangement.spacedBy(Spacing.l)) {
        AppCard(Modifier.fillMaxWidth()) {
            Text(detail.person, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(stringResource(if (d.kind == DebtKind.LENT.code) R.string.dbt_owes_you else R.string.dbt_you_owe), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Money(d.outstandingMinor, d.currency, style = MaterialTheme.typography.headlineMedium)
            Text(stringResource(R.string.dbt_of_total, display.shown(d.principalMinor, d.currency)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            detail.account?.let { Text("${stringResource(R.string.trx_account)}: $it", style = MaterialTheme.typography.bodyMedium) }
            Text(d.dueDate?.let { stringResource(R.string.dbt_due, longDate(it)) } ?: stringResource(R.string.dbt_no_due), Modifier.testTag("debt-due-date"), style = MaterialTheme.typography.bodyMedium)
            if (d.status == "active" && detail.linked) Unit
            else if (d.status == "active") SecondaryButton(stringResource(if (d.dueDate == null) R.string.dbt_set_due else R.string.dbt_extend), onExtend, Modifier.fillMaxWidth().testTag("debt-extend"), icon = "act_calendar")
            else Text(stringResource(R.string.dbt_closed_label), color = MaterialTheme.colorScheme.tertiary, fontWeight = FontWeight.SemiBold)
            // BR-DBT-019: what was forgiven is said, and can be owed again.
            if (d.forgivenMinor > 0) {
                Text(stringResource(if (d.kind == DebtKind.LENT.code) R.string.dbt_forgiven_lent else R.string.dbt_forgiven_borrowed, display.shown(d.forgivenMinor, d.currency)), Modifier.testTag("debt-forgiven"), style = MaterialTheme.typography.bodyMedium)
                QuietButton(stringResource(R.string.dbt_unforgive), { onForgive(true) }, Modifier.testTag("debt-unforgive"))
            } else if (d.status == "active" && !detail.linked && d.sharedMinor == null && d.source == com.yourfinanceapp.rules.debt.DebtSource.PERSON.code) {
                QuietButton(stringResource(if (d.kind == DebtKind.LENT.code) R.string.dbt_forgive_lent else R.string.dbt_forgive_borrowed), { onForgive(false) }, Modifier.testTag("debt-forgive"))
            }
        }
        // BR-DBT-020: it has no movement, so it says why no balance changed and is deleted from here.
        if (d.existed) AppCard(Modifier.fillMaxWidth().testTag("debt-existed-card")) {
            Text(stringResource(R.string.dbt_existed_note), style = MaterialTheme.typography.bodyMedium)
            QuietButton(stringResource(R.string.dbt_delete), onDelete, Modifier.testTag("debt-delete"))
        }
        if (d.status == "active") d.monthlyRate?.let { rate ->
            AppCard(Modifier.fillMaxWidth().testTag("debt-interest")) {
                val monthly = java.math.BigDecimal(rate)
                InterestOutlook(d.outstandingMinor, d.currency, monthly, Instant.ofEpochMilli(d.createdAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate(), today)
                SecondaryButton(stringResource(R.string.dbt_interest_record), { onInterest(com.yourfinanceapp.rules.debt.DebtInterest.monthly(d.outstandingMinor, monthly)) }, Modifier.fillMaxWidth().testTag("debt-interest-record"), icon = "act_add")
            }
        }
        if (d.sharedMinor != null) PartOfExpense(detail, onGiveUp, onCategory)
        if (detail.linked) linked()
        AppCard(Modifier.fillMaxWidth().testTag("debt-records")) {
            Text(stringResource(R.string.dbt_records), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (detail.records.isEmpty()) Text(stringResource(R.string.dbt_no_records), color = MaterialTheme.colorScheme.onSurfaceVariant)
            // A record opens its movement.
            val open = com.yourfinanceapp.app.ui.transactions.LocalOpenTransaction.current
            InTime(remember(detail.records) { detail.records.sortedBy { it.createdAt } }, "records") { r ->
                Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).let { m -> if (open != null) m.clickable { open(r.transactionId) } else m }.padding(vertical = Spacing.xs).testTag("record-${r.id}")) {
                    Text(stringResource(if (r.action == DebtAction.REPAY.code) R.string.dbt_repay else R.string.dbt_increase), Modifier.weight(1f))
                    Text(Instant.ofEpochMilli(r.createdAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate().let { longDate(it.toString()) },
                        Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    Money(r.amountMinor, d.currency, style = MaterialTheme.typography.bodyMedium)
                }
            }
            d.originTransactionId?.let { id -> if (open != null) QuietButton(stringResource(R.string.dbt_open_movement), { open(id) }, Modifier.testTag("debt-open-movement")) }
        }
        if (detail.dueChanges.isNotEmpty()) AppCard(Modifier.fillMaxWidth().testTag("debt-due-changes")) {
            Text(stringResource(R.string.dbt_due_history), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            // Each change moves the date later (BR-DBT-005), so their dates give their order.
            InTime(remember(detail.dueChanges) { detail.dueChanges.sortedBy { it.previousDueDate } }, "due-changes") { c ->
                Text("${longDate(c.previousDueDate)} → ${longDate(c.newDueDate)}", Modifier.testTag("due-change-${c.id}"), style = MaterialTheme.typography.bodyMedium)
            }
        }
        Spacer(Modifier.navigationBarsPadding())
    }
}

/** FR-DBT-017: what the interest of a month is and, asked for, what the next six cost if nothing of the debt is repaid. */
@Composable
private fun InterestOutlook(outstandingMinor: Long, currency: String, monthlyPercent: java.math.BigDecimal, created: LocalDate, today: LocalDate) {
    val display = LocalDisplay.current
    var open by rememberSaveable { mutableStateOf(false) }
    val monthly = com.yourfinanceapp.rules.debt.DebtInterest.monthly(outstandingMinor, monthlyPercent)
    Text(stringResource(R.string.dbt_interest_month, display.shown(monthly, currency), display.format.plain(monthlyPercent.stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it })),
        Modifier.testTag("debt-interest-month"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    QuietButton(stringResource(if (open) R.string.dbt_interest_less else R.string.dbt_interest_more), { open = !open }, Modifier.testTag("debt-interest-more"))
    if (!open) return
    val months = remember(outstandingMinor, monthlyPercent, created, today) { com.yourfinanceapp.rules.debt.DebtInterest.outlook(outstandingMinor, monthlyPercent, created, today) }
    Column(Modifier.fillMaxWidth().testTag("debt-interest-months"), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(stringResource(R.string.dbt_interest_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth()) {
            listOf(R.string.dbt_interest_date, R.string.dbt_interest_cost, R.string.dbt_interest_total).forEachIndexed { i, label ->
                Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = if (i == 0) TextAlign.Start else TextAlign.End)
            }
        }
        months.forEach { m ->
            Row(Modifier.fillMaxWidth().testTag("debt-interest-${m.date}")) {
                Text(longDate(m.date.toString()), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                Text(display.shown(m.interestMinor, currency), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End)
                Text(display.shown(m.accumulatedMinor, currency), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End)
            }
        }
        Text(stringResource(R.string.dbt_interest_after, months.size, display.shown(months.last().accumulatedMinor, currency), display.shown(outstandingMinor, currency)),
            Modifier.testTag("debt-interest-after"), style = MaterialTheme.typography.bodyMedium)
    }
}

/** BR-GRP-006: the debt is a part of a shared expense: how it counts, and what can be done about it. */
@Composable
private fun PartOfExpense(detail: DebtDetail, onGiveUp: () -> Unit, onCategory: () -> Unit) {
    val d = detail.debt
    val open = com.yourfinanceapp.app.ui.transactions.LocalOpenTransaction.current
    AppCard(Modifier.fillMaxWidth().testTag("debt-part")) {
        if (d.kind == DebtKind.LENT.code) {
            Text(stringResource(R.string.part_of_expense_lent), style = MaterialTheme.typography.bodyMedium)
            d.sharedTransactionId?.let { id -> if (open != null) QuietButton(stringResource(R.string.dbt_open_movement), { open(id) }, Modifier.testTag("debt-part-expense")) }
            if (detail.canGiveUp) SecondaryButton(stringResource(R.string.part_give_up), onGiveUp, Modifier.fillMaxWidth().testTag("debt-part-give-up"), icon = "act_delete")
        } else {
            Text(stringResource(R.string.part_of_expense_borrowed, LocalDisplay.current.shown(d.sharedMinor ?: 0, d.currency), detail.category ?: stringResource(R.string.part_no_category)), style = MaterialTheme.typography.bodyMedium)
            SecondaryButton(stringResource(R.string.part_change_category), onCategory, Modifier.fillMaxWidth().testTag("debt-part-category"), icon = "act_edit")
        }
    }
}

/** 8.6: what happened to a debt, [oldestFirst] as given: the newest first unless the user turns it around, five at a time. */
@Composable
private fun <T> InTime(oldestFirst: List<T>, tag: String, row: @Composable (T) -> Unit) {
    var turned by rememberSaveable { mutableStateOf(false) }
    var shown by rememberSaveable { mutableStateOf(RECORDS_PAGE) }
    if (oldestFirst.size > 1) QuietButton(stringResource(if (turned) R.string.dbt_sort_oldest else R.string.dbt_sort_newest), { turned = !turned }, Modifier.testTag("$tag-order"))
    (if (turned) oldestFirst else oldestFirst.reversed()).take(shown).forEach { row(it) }
    if (oldestFirst.size > shown) QuietButton(stringResource(R.string.home_show_more), { shown += RECORDS_PAGE }, Modifier.testTag("$tag-more"))
}

// ---------------------------------------------------------------- new debt

/** FR-DBT-001, FR-DBT-002: the person, the account, the amount and currency, and the due date. */
@Composable
fun NewDebtScreen(
    form: DebtForm, options: TransactionOptions, onSave: () -> Unit, people: PersonMaker, friend: String? = null,
    /** BR-DBT-003: between the debt's currency and the account's. */
    exchange: Exchange? = null, onNewAccount: () -> Unit = {}, link: @Composable (String) -> Unit = {},
) {
    var choosing by rememberSaveable { mutableStateOf<String?>(null) }
    val account = options.accounts.firstOrNull { it.id == form.accountId }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("new-debt"), verticalArrangement = Arrangement.spacedBy(Spacing.l)) {
        AppCard(Modifier.fillMaxWidth()) {
            Text(stringResource(if (form.kind == DebtKind.LENT) R.string.dbt_lent_to else R.string.dbt_borrowed_from), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            SecondaryButton(options.names[form.personId] ?: stringResource(R.string.dbt_choose_person), { choosing = "person" }, Modifier.fillMaxWidth().testTag("debt-person"), icon = "nav_profile")
            // FR-DBT-010: only a lent debt is shared, with the friend the person is.
            if (form.kind == DebtKind.LENT) {
                if (form.existed) Unit
                else if (friend != null) com.yourfinanceapp.app.ui.components.SwitchRow(stringResource(R.string.lnk_share, friend), form.shared, { form.share(it) }, Modifier.testTag("debt-share"), description = stringResource(R.string.lnk_share_hint))
                else form.personId?.let { link(it) }
            }
            if (!form.shared) com.yourfinanceapp.app.ui.components.SwitchRow(stringResource(R.string.dbt_existed), form.existed, { form.existed = it }, Modifier.testTag("debt-existed"), description = stringResource(R.string.dbt_existed_hint))
            SecondaryButton("${stringResource(if (form.existed) R.string.dbt_existed_account else if (form.kind == DebtKind.LENT) R.string.dbt_money_leaves else R.string.dbt_money_enters)}: ${account?.name ?: stringResource(R.string.entry_choose)}",
                { choosing = "account" }, Modifier.fillMaxWidth().testTag("debt-account"), icon = "nav_accounts")
            AccountBalance(account, "debt-balance")
            // BR-DBT-006: lending more than the account holds is said while typing.
            val typed = parseMinor(LocalDisplay.current.format, form.amount)
            val moved = if (exchange == null) typed else typed?.let(exchange::convert)
            val over = if (form.kind == DebtKind.LENT && !form.existed) account?.overText(moved) else null
            AmountField(form.amount, { form.amount = it }, stringResource(R.string.pln_amount), Modifier.fillMaxWidth().testTag("debt-amount"),
                error = over,
                currency = form.currency(options) ?: LocalDisplay.current.localCurrency, onCurrency = { form.typeIn(it, options) }, currencyTag = "debt-currency")
            if (!form.existed) ExchangeNote(exchange, typed, R.string.cur_in_account, tag = "debt-converted")
            SecondaryButton("${stringResource(R.string.dbt_due_date)}: ${form.dueDate?.let { longDate(it.toString()) } ?: stringResource(R.string.dbt_no_due)}",
                { choosing = "date" }, Modifier.fillMaxWidth().testTag("debt-due"), icon = "act_calendar")
            if (form.dueDate != null) QuietButton(stringResource(R.string.dbt_remove_due), { form.dueDate = null }, Modifier.testTag("debt-due-none"))
            // FR-DBT-017: what each month costs is worked out while typing.
            if (!form.shared) com.yourfinanceapp.app.ui.components.SwitchRow(stringResource(R.string.dbt_has_interest), form.interest, { form.interest = it }, Modifier.testTag("debt-has-interest"), description = stringResource(R.string.dbt_has_interest_hint))
            if (form.interest) {
                val format = LocalDisplay.current.format
                val rate = form.monthlyRate(format)
                AppTextField(form.rate, { form.rate = com.yourfinanceapp.app.ui.components.RateInput.clean(it, format) }, stringResource(R.string.dbt_interest_rate), Modifier.fillMaxWidth().testTag("debt-rate"),
                    keyboard = KeyboardType.Decimal, suffix = "%", hint = stringResource(R.string.dbt_interest_rate_hint), error = if (form.rate.isNotEmpty() && rate == null) stringResource(R.string.msg_c_monthly_rate) else null)
                val owed = typed?.takeIf { it > 0 }
                if (rate != null && owed != null) InterestOutlook(owed, form.currency(options) ?: LocalDisplay.current.localCurrency, rate, LocalDate.now(), LocalDate.now())
            }
            // The note is of the movement, which a debt that existed does not have.
            if (!form.existed) AppTextField(form.note, { form.note = it }, stringResource(R.string.trx_note), Modifier.fillMaxWidth().testTag("debt-note"), singleLine = false, text = com.yourfinanceapp.app.ui.components.TextSpec.note())
        }
        PrimaryButton(stringResource(R.string.action_save), onSave, Modifier.fillMaxWidth().testTag("debt-save"), icon = "act_save")
        Spacer(Modifier.navigationBarsPadding())
    }
    when (choosing) {
        // BR-DBT-007: what a bank lends has its own terms, so banks are in the bank loan.
        "person" -> ContactPicker(stringResource(R.string.dbt_choose_person), options.people.filter { it.kind != CounterpartyKind.BANK }, form.personId, options.names[form.personId],
            onPick = { form.personId = it; choosing = null }, onNew = { choosing = "new-person" }, onDismiss = { choosing = null }, tag = "debt-people", newTag = "debt-person-new", newText = R.string.cpt_new_debt)
        "new-person" -> NewPerson(people, banks = false, onCreated = { form.personId = it }, onClose = { choosing = null })
        "account" -> AccountPicker(stringResource(R.string.trx_account), options.accounts.ofDebt(paysBack = false), form.accountId, onPick = { form.accountId = it; choosing = null }, onNew = { choosing = null; onNewAccount() }, onDismiss = { choosing = null }, tag = "debt-accounts")
        "date" -> DayDialog(form.dueDate ?: LocalDate.now(), onPick = { form.dueDate = it; choosing = null }, onDismiss = { choosing = null }, from = LocalDate.now().takeIf { !form.existed })
    }
}

/** "I borrowed from someone": a person, or a bank loan or credit card (FR-DBT-003). */
/** DEC-172: what the user borrowed from: a person, a bank, or a credit card as a cash advance. */
@Composable
fun BorrowChoiceScreen(options: TransactionOptions, onPerson: () -> Unit, onBank: () -> Unit, onCard: (String) -> Unit, onNewCard: () -> Unit, warning: com.yourfinanceapp.rules.statistics.Advice? = null, onAdvice: (Route) -> Unit = {}) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("borrow-choice"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        Text(stringResource(R.string.dbt_borrowed_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        if (warning != null) com.yourfinanceapp.app.ui.statistics.AdviceCard(warning, onAdvice)
        ChoiceCard("nav_profile", R.string.dbt_from_person, R.string.dbt_from_person_hint, "borrow-person", onPerson)
        ChoiceCard("acc_type_checking", R.string.dbt_from_bank_loan, R.string.dbt_from_bank_loan_hint, "borrow-bank", onBank)
        ChoiceCard("acc_type_credit_card", R.string.dbt_from_card, R.string.dbt_from_card_hint, "borrow-card") { choosing = true }
    }
    // Asked before the accounts were read, it waits for them instead of saying that there are no cards.
    if (choosing && options.loaded) {
        // DEC-173: only the credit cards the user configured.
        SearchSheet(stringResource(R.string.dbt_from_card),
            options.accounts.filter { it.type == AccountType.CREDIT_CARD }.map { SheetRow(it.id, it.name, it.nowText(), Labels.accountIcon(it.type.code)) },
            onPick = { choosing = false; onCard(it) }, onDismiss = { choosing = false }, tag = "borrow-cards", empty = stringResource(R.string.dbt_no_cards),
            footer = { SecondaryButton(stringResource(R.string.acc_new_card_title), { choosing = false; onNewCard() }, Modifier.fillMaxWidth().testTag("borrow-new-card"), icon = "act_add") })
    }
}

@Composable
private fun ChoiceCard(icon: String, title: Int, hint: Int, tag: String, onClick: () -> Unit) {
    AppCard(Modifier.fillMaxWidth().testTag(tag), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(icon, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(Spacing.m))
            Column { Text(stringResource(title), style = MaterialTheme.typography.bodyLarge); Text(stringResource(hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

private enum class LoanChoosing { BANK, ACCOUNT }

/** DEC-172, BR-DBT-015: a bank loan: the bank, where the money arrives, the amount, the rate and the term. */
@Composable
fun NewBankLoanScreen(form: BankLoanForm, options: TransactionOptions, banks: List<com.yourfinanceapp.app.core.db.CounterpartyEntity>, onSave: () -> Unit, onCreateBank: (String, () -> Unit) -> Unit, onNewAccount: () -> Unit = {}) {
    var choosing by rememberSaveable { mutableStateOf<LoanChoosing?>(null) }
    var newBank by rememberSaveable { mutableStateOf<String?>(null) }
    val account = options.accounts.firstOrNull { it.id == form.accountId }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("new-bank-loan"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        Text(stringResource(R.string.dbt_bank_loan_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SecondaryButton("${stringResource(R.string.dbt_bank)}: ${options.names[form.bankId] ?: stringResource(R.string.entry_choose)}",
            { choosing = LoanChoosing.BANK }, Modifier.fillMaxWidth().testTag("loan-bank"), icon = "acc_type_checking")
        com.yourfinanceapp.app.ui.components.SwitchRow(stringResource(R.string.dbt_existed), form.existed, { form.existed = it }, Modifier.testTag("loan-existed"), description = stringResource(R.string.dbt_existed_loan_hint))
        SecondaryButton("${stringResource(if (form.existed) R.string.dbt_existed_account else R.string.dbt_arrives_at)}: ${account?.name ?: stringResource(R.string.entry_choose)}",
            { choosing = LoanChoosing.ACCOUNT }, Modifier.fillMaxWidth().testTag("loan-account"), icon = "nav_accounts")
        AccountBalance(account, "loan-balance")
        AmountField(form.amount, { form.amount = it }, stringResource(R.string.pln_amount), Modifier.fillMaxWidth().testTag("loan-amount"), currency = account?.currency,
            hint = stringResource(if (form.existed) R.string.dbt_existed_amount_hint else R.string.dbt_loan_amount_hint))
        com.yourfinanceapp.app.ui.components.RateFields(
            form.rateType, { form.rateType = it }, form.rate, { form.rate = it }, stringResource(R.string.dbt_rate), stringResource(R.string.dbt_rate_hint), "loan-rate", "loan-rate-type",
        )
        AppTextField(form.term, { form.term = it.filter(Char::isDigit).take(3) }, stringResource(R.string.dbt_term), Modifier.fillMaxWidth().testTag("loan-term"),
            keyboard = KeyboardType.Number, hint = stringResource(if (form.existed) R.string.dbt_existed_term_hint else R.string.dbt_term_hint), text = com.yourfinanceapp.app.ui.components.TextSpec.number(3, 1..480))
        AmountField(form.insurance, { form.insurance = it }, stringResource(R.string.dbt_insurance), Modifier.fillMaxWidth().testTag("loan-insurance"), currency = account?.currency, hint = stringResource(R.string.dbt_insurance_hint))
        if (!form.existed) AppTextField(form.note, { form.note = it }, stringResource(R.string.trx_note), Modifier.fillMaxWidth().testTag("loan-note"), singleLine = false, text = com.yourfinanceapp.app.ui.components.TextSpec.note())
        PrimaryButton(stringResource(R.string.action_save), onSave, Modifier.fillMaxWidth().testTag("loan-save"), icon = "act_save")
        Spacer(Modifier.navigationBarsPadding())
    }
    when (choosing) {
        LoanChoosing.BANK -> SearchSheet(stringResource(R.string.dbt_bank), banks.map { SheetRow(it.id, it.firstName, icon = "acc_type_checking", selected = it.id == form.bankId) },
            onPick = { form.bankId = it; choosing = null }, onDismiss = { choosing = null }, tag = "loan-banks",
            footer = { SecondaryButton(stringResource(R.string.dbt_new_bank), { choosing = null; newBank = "" }, Modifier.fillMaxWidth().testTag("loan-new-bank"), icon = "act_add") })
        LoanChoosing.ACCOUNT -> AccountPicker(stringResource(R.string.dbt_arrives_at), options.accounts.filter { it.type !in setOf(AccountType.CREDIT_CARD, AccountType.LOAN, AccountType.MORTGAGE) }, form.accountId,
            onPick = { form.accountId = it; choosing = null }, onNew = { choosing = null; onNewAccount() }, onDismiss = { choosing = null }, tag = "loan-accounts")
        null -> Unit
    }
    newBank?.let { name ->
        BankNameSheet(name, onSave = { onCreateBank(it) { newBank = null } }, onDismiss = { newBank = null })
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun BankNameSheet(initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    val keep = com.yourfinanceapp.app.ui.shell.keepLanguage()
    var name by rememberSaveable { mutableStateOf(initial) }
    com.yourfinanceapp.app.ui.components.FormSheet(onDismiss, holds = listOf(name)) {
        keep {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().testTag("bank-sheet"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.dbt_new_bank), style = MaterialTheme.typography.titleLarge)
                AppTextField(name, { name = it }, stringResource(R.string.dbt_bank_name), Modifier.fillMaxWidth().testTag("bank-name"), hint = stringResource(R.string.dbt_bank_name_hint), text = com.yourfinanceapp.app.ui.components.TextSpec.person(required = true))
                PrimaryButton(stringResource(R.string.action_save), { onSave(name) }, Modifier.fillMaxWidth().testTag("bank-save"), enabled = name.isNotBlank())
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
}

// ---------------------------------------------------------------- routes

@Composable
fun DebtsRoute(model: DebtsViewModel = viewModel()) {
    val active by model.active.collectAsState()
    val closed by model.closed.collectAsState()
    val filters by model.filters.collectAsState()
    val options by model.options.collectAsState()
    val navigator = LocalNavigator.current
    val notice = LocalNotice.current
    // The debt whose record is being filled in: kept when the phone turns, as what the sheet holds.
    var recordingId by rememberSaveable { mutableStateOf<String?>(null) }
    var recording by remember { mutableStateOf<RecordDraft?>(null) }
    LaunchedEffect(recordingId, active) {
        val debt = active?.firstOrNull { it.debt.id == recordingId }?.debt
        if (recordingId == null) recording = null
        else if (debt != null) model.draftOf(debt) { draft -> if (draft == null) { recordingId = null; notice.show(R.string.msg_dbt_linked_pending, true) } else recording = draft }
    }
    var confirming by remember { mutableStateOf<DebtRecordInput?>(null) }
    DebtsScreen(active, closed, filters, LocalDate.now(), DebtsActions(
        onFilters = { model.filters.value = it },
        onOpen = { navigator.open(Route.DebtDetail(it)) },
        // BR-ACC-029: a bank loan is paid from its installments, so they always match what is owed.
        onRecord = { debt -> active?.firstOrNull { it.debt.id == debt.id }?.installments?.let { navigator.open(Route.PlannedDetail(it)) } ?: run { recordingId = debt.id } },
        onLent = { navigator.open(Route.NewDebt(DebtKind.LENT.code)) },
        onBorrowed = { navigator.open(Route.BorrowChoice) },
        header = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                if (com.yourfinanceapp.app.core.Features.social) { LinkedDebtsRoute(); PendingShares() }
                if (filters.kind == null && filters.query.isBlank()) NetDebts(options.accounts, model)
                if (filters.kind != DebtKind.LENT && filters.query.isBlank()) CardDebts(options.accounts, onOpen = { navigator.open(Route.AccountDetail(it)) })
            }
        },
    ))
    var createdAccount by rememberSaveable { mutableStateOf<String?>(null) }
    val newAccount = com.yourfinanceapp.app.ui.accounts.rememberAccountMaker(options.accounts, options.loaded) { createdAccount = it }
    recording?.let { draft ->
        // The sheet stays under the question: declining it, or a refusal, loses nothing typed.
        DebtRecordSheet(draft, options, onSave = { input -> model.checkRecord(input) { refused -> if (refused != null) notice.show(refused.text, true) else confirming = input } },
            onDismiss = { recordingId = null; createdAccount = null }, onNewAccount = { newAccount(null) }, created = createdAccount)
    }
    confirming?.let { input ->
        ConfirmDialog(stringResource(R.string.dbt_confirm_record), stringResource(R.string.dbt_confirm_record_body), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { confirming = null; model.addRecord(input) { r -> if (!r.error) recordingId = null; notice.show(r.text, r.error) } }, onDismiss = { confirming = null })
    }
}

@Composable
fun DebtDetailRoute(debtId: String, model: DebtDetailViewModel = viewModel()) {
    LaunchedEffect(debtId) { model.watch(debtId) }
    val detail by model.detail.collectAsState()
    val gone by model.gone.collectAsState()
    val navigator = LocalNavigator.current
    val notice = LocalNotice.current
    LaunchedEffect(gone) { if (gone) navigator.back() }
    var picking by rememberSaveable { mutableStateOf(false) }
    var confirming by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    val show: (Outcome) -> Unit = { notice.show(it.text, it.error) }
    var givingUp by rememberSaveable { mutableStateOf(false) }
    var classifying by rememberSaveable { mutableStateOf(false) }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    val options by model.options.collectAsState()
    var forgiving by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val interestNote = stringResource(R.string.dbt_interest_note_of, detail?.person.orEmpty())
    DebtDetailScreen(detail, onExtend = { picking = true }, onGiveUp = { givingUp = true }, onCategory = { classifying = true },
        onForgive = { undo -> model.checkForgive(debtId, undo) { refused -> if (refused != null) notice.show(refused.text, true) else forgiving = undo } },
        onDelete = { model.checkDelete(debtId) { refused -> if (refused != null) notice.show(refused.text, true) else deleting = true } },
        // BR-DBT-018: interest is an expense, or an income for whoever lent; the user completes it as any other.
        onInterest = { minor -> detail?.debt?.let { d -> navigator.open(Route.NewTransaction(d.accountId, type = if (d.kind == DebtKind.LENT.code) "income" else "expense", amountMinor = minor, currency = d.currency, note = interestNote)) } },
        linked = { LinkedDebtsRoute(debtId) })
    forgiving?.let { undo ->
        ConfirmDialog(stringResource(if (undo) R.string.dbt_unforgive_confirm else R.string.dbt_forgive_confirm), stringResource(if (undo) R.string.dbt_unforgive_body else R.string.dbt_forgive_body),
            stringResource(if (undo) R.string.dbt_unforgive else R.string.dbt_forgive_yes), stringResource(R.string.action_cancel), onConfirm = { forgiving = null; model.forgive(debtId, undo, show) }, onDismiss = { forgiving = null })
    }
    if (deleting) ConfirmDialog(stringResource(R.string.dbt_delete_confirm), stringResource(R.string.dbt_delete_body), stringResource(R.string.dbt_delete), stringResource(R.string.action_cancel),
        onConfirm = { deleting = false; model.delete(debtId, show) }, onDismiss = { deleting = false }, destructive = true)
    if (givingUp) ConfirmDialog(stringResource(R.string.part_give_up_confirm), stringResource(R.string.part_give_up_body), stringResource(R.string.part_give_up), stringResource(R.string.action_cancel),
        onConfirm = { givingUp = false; model.giveUp(debtId, show) }, onDismiss = { givingUp = false }, destructive = true)
    if (classifying) com.yourfinanceapp.app.ui.transactions.CategoryPickerSheet(options, com.yourfinanceapp.rules.ledger.TransactionType.EXPENSE, detail?.debt?.sharedCategoryId,
        onPick = { classifying = false; category = it }, onDismiss = { classifying = false })
    category?.let { chosen ->
        ConfirmDialog(stringResource(R.string.part_category_confirm), options.categories.firstOrNull { it.id == chosen }?.path.orEmpty(), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { category = null; model.classify(debtId, chosen, show) }, onDismiss = { category = null })
    }
    // BR-DBT-005: later than the one it has, or from today without one.
    val earliest = detail?.debt?.dueDate?.let { LocalDate.parse(it).plusDays(1) } ?: LocalDate.now()
    if (picking) DayDialog(earliest, onPick = { date ->
        picking = false
        model.checkExtend(debtId, date) { refused -> if (refused != null) notice.show(refused.text, true) else confirming = date }
    }, onDismiss = { picking = false }, from = earliest)
    confirming?.let { date ->
        ConfirmDialog(stringResource(R.string.dbt_confirm_extend), longDate(date.toString()), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { confirming = null; model.extend(debtId, date, show) }, onDismiss = { confirming = null })
    }
}

@Composable
fun NewDebtRoute(kind: String, model: NewDebtViewModel = viewModel()) {
    val display = LocalDisplay.current
    val form = com.yourfinanceapp.app.ui.common.rememberForm { DebtForm(DebtKind.entries.first { it.code == kind }) }
    com.yourfinanceapp.app.ui.shell.GuardBack(form)
    val options by model.options.collectAsState()
    val navigator = LocalNavigator.current
    val notice = LocalNotice.current
    var confirming by remember { mutableStateOf<DebtInput?>(null) }
    // DEC-174: the note starts with the automatic description, the user's own note below it.
    val lentTo = stringResource(R.string.dbt_note_lent)
    val lentMe = stringResource(R.string.dbt_note_borrowed)
    var tooLong by remember { mutableStateOf<Pair<DebtInput, String>?>(null) }
    fun ask(input: DebtInput) = model.check(input) { refused -> if (refused != null) notice.show(refused.text, true) else confirming = input }
    val social = com.yourfinanceapp.app.core.Features.social
    val friend by remember(form.personId) { model.friendOf(form.personId.takeIf { social }) }.collectAsState(null)
    val exchange = rememberExchange(form.currency(options), options.accounts.firstOrNull { it.id == form.accountId }?.currency)
    val newAccount = com.yourfinanceapp.app.ui.accounts.rememberAccountMaker(options.accounts, options.loaded) { form.accountId = it }
    NewDebtScreen(form, options, friend = friend, exchange = exchange, onNewAccount = { newAccount(null) }, link = { if (social) com.yourfinanceapp.app.ui.catalog.ContactLink(it, unlinkable = false) }, onSave = {
        when (val input = form.input(display.format, options, exchange)) {
            is RuleResult.Rejected -> notice.show(UserMessages.refusal(input.violation.ruleId, input.violation.detail), true)
            is RuleResult.Ok -> {
                val person = options.names[form.personId].orEmpty()
                val amount = display.format.money(input.value.amountMinor, input.value.currency.orEmpty())
                val automatic = (if (form.kind == DebtKind.LENT) lentTo else lentMe).format(person, amount)
                if (!form.automaticNote || form.existed) ask(input.value)
                else when (val note = com.yourfinanceapp.rules.debt.DebtNotes.combine(automatic, input.value.note)) {
                    null -> tooLong = input.value to automatic
                    else -> ask(input.value.copy(note = note))
                }
            }
        }
    }, people = rememberPersonMaker())
    tooLong?.let { (input, automatic) ->
        NoteTooLongDialog(automatic, onUse = { tooLong = null; form.note = automatic; form.automaticNote = false; notice.show(R.string.dbt_note_edit_then_save, false) },
            onKeepMine = { tooLong = null; form.automaticNote = false; ask(input) })
    }
    confirming?.let { input ->
        ConfirmDialog(stringResource(if (form.kind == DebtKind.LENT) R.string.dbt_confirm_lent else R.string.dbt_confirm_borrowed), stringResource(if (input.existed) R.string.dbt_existed_confirm_body else R.string.dbt_confirm_body),
            stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { confirming = null; model.create(input, shared = form.shared && friend != null) { r -> notice.show(r.text, r.error); if (r.done) navigator.finish() } }, onDismiss = { confirming = null })
    }
}

/** BR-DBT-011, DEC-230: what the user owes on credit cards is followed in their accounts; from the debts they are one touch away. */
@Composable
fun CardDebts(accounts: List<com.yourfinanceapp.app.ui.transactions.AccountOption>, onOpen: (String) -> Unit) {
    val owed = accounts.filter { it.type == AccountType.CREDIT_CARD && it.balanceMinor < 0 }
    if (owed.isEmpty()) return
    AppCard(Modifier.fillMaxWidth().testTag("card-debts")) {
        Text(stringResource(R.string.dbt_cards_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.dbt_cards_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        owed.forEach { card ->
            Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { onOpen(card.id) }.padding(vertical = Spacing.s).testTag("card-debt-${card.id}"),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                AppIcon("acc_type_credit_card", null, tint = MaterialTheme.colorScheme.primary)
                Text(card.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Money(-card.balanceMinor, card.currency, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/** DEC-174: the automatic description and the user's own note do not fit together: use the description, to edit it, or keep the note. */
@Composable
fun NoteTooLongDialog(automatic: String, onUse: () -> Unit, onKeepMine: () -> Unit) =
    ConfirmDialog(stringResource(R.string.dbt_note_too_long), stringResource(R.string.dbt_note_too_long_body, automatic),
        stringResource(R.string.dbt_note_use_automatic), stringResource(R.string.dbt_note_keep_mine), onConfirm = onUse, onDismiss = onKeepMine)

@Composable
fun BorrowChoiceRoute(model: NewDebtViewModel = viewModel()) {
    val options by model.options.collectAsState()
    val warning by model.warning.collectAsState()
    val navigator = LocalNavigator.current
    // FR-TRX-029: a cash advance is a transfer out of the card.
    val advance: (String) -> Unit = { navigator.open(Route.NewTransaction(it, type = "transfer")) }
    // FR-DBT-003: a card created here goes on with its cash advance.
    val newAccount = com.yourfinanceapp.app.ui.accounts.rememberAccountMaker(options.accounts, options.loaded, onCreated = advance)
    BorrowChoiceScreen(options,
        onPerson = { navigator.open(Route.NewDebt(DebtKind.BORROWED.code)) },
        onBank = { navigator.open(Route.NewBankLoan) },
        onCard = advance, onNewCard = { newAccount(AccountType.CREDIT_CARD) }, warning = warning, onAdvice = navigator::open)
}

@Composable
fun NewBankLoanRoute(model: NewDebtViewModel = viewModel()) {
    val display = LocalDisplay.current
    val form = com.yourfinanceapp.app.ui.common.rememberForm { BankLoanForm() }
    com.yourfinanceapp.app.ui.shell.GuardBack(form)
    val options by model.options.collectAsState()
    val banks by model.banks.collectAsState()
    val navigator = LocalNavigator.current
    val notice = LocalNotice.current
    val lentMe = stringResource(R.string.dbt_note_borrowed)
    var confirming by remember { mutableStateOf<DebtInput?>(null) }
    var savingBank by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    val newAccount = com.yourfinanceapp.app.ui.accounts.rememberAccountMaker(options.accounts, options.loaded) { form.accountId = it }
    NewBankLoanScreen(form, options, banks, onNewAccount = { newAccount(null) }, onSave = {
        when (val input = form.input(display.format, options)) {
            is RuleResult.Rejected -> notice.show(UserMessages.refusal(input.violation.ruleId, input.violation.detail), true)
            is RuleResult.Ok -> {
                // DEC-174: "<bank> lent me <amount>" first, the user's note below.
                val bank = options.names[form.bankId].orEmpty()
                val automatic = lentMe.format(bank, display.format.money(input.value.amountMinor, input.value.currency.orEmpty()))
                val note = if (form.existed) null else com.yourfinanceapp.rules.debt.DebtNotes.combine(automatic, input.value.note) ?: input.value.note
                val value = input.value.copy(note = note)
                model.check(value) { refused -> if (refused != null) notice.show(refused.text, true) else confirming = value }
            }
        }
    }, onCreateBank = { name, created -> val refused = model.checkBank(name); if (refused != null) notice.show(refused.text, true) else savingBank = name to created })
    savingBank?.let { (name, created) ->
        fun create(saved: Boolean) { savingBank = null; model.createBank(name, saved) { r, id -> notice.show(r.text, r.error); if (id != null) { created(); form.bankId = id } } }
        com.yourfinanceapp.app.ui.components.SaveContactDialog(stringResource(R.string.dbt_bank_confirm, name), stringResource(R.string.contact_save_body),
            onSave = { create(true) }, onOnlyOnce = { create(false) }, onCancel = { savingBank = null })
    }
    confirming?.let { input ->
        ConfirmDialog(stringResource(R.string.dbt_bank_loan_confirm), stringResource(R.string.dbt_bank_loan_confirm_body), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { confirming = null; model.create(input) { r -> notice.show(r.text, r.error); if (r.done) navigator.finish() } }, onDismiss = { confirming = null })
    }
}

/** The account's balance right now, under the account chosen (empty until one is). */
@Composable
private fun AccountBalance(account: com.yourfinanceapp.app.ui.transactions.AccountOption?, tag: String) {
    if (account == null) return
    Text(account.nowText(), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag(tag))
}

/** DEC-188: overdue in red, due soon in amber, on time in green. */
@Composable
private fun DueLabel(state: com.yourfinanceapp.rules.debt.DueState, id: String) {
    val (text, color) = when (state) {
        com.yourfinanceapp.rules.debt.DueState.OVERDUE -> R.string.dbt_state_overdue to MaterialTheme.colorScheme.error
        com.yourfinanceapp.rules.debt.DueState.DUE_SOON -> R.string.dbt_state_soon to androidx.compose.ui.graphics.Color(0xFFB7791F)
        com.yourfinanceapp.rules.debt.DueState.ON_TIME -> R.string.dbt_state_on_time to androidx.compose.ui.graphics.Color(0xFF2E8B57)
    }
    androidx.compose.material3.Surface(shape = MaterialTheme.shapes.extraSmall, color = color.copy(alpha = 0.14f), contentColor = color, modifier = Modifier.padding(top = Spacing.xs).testTag("debt-state-$id")) {
        Text(stringResource(text), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = Spacing.s, vertical = 2.dp))
    }
}
