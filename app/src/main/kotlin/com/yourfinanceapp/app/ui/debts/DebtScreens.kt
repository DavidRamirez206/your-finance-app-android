package com.yourfinanceapp.app.ui.debts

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
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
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
import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.debts.domain.DebtListEntry
import com.yourfinanceapp.app.debts.domain.DebtRecordInput
import com.yourfinanceapp.app.ui.catalog.Outcome
import com.yourfinanceapp.app.ui.catalog.PersonDraft
import com.yourfinanceapp.app.ui.catalog.PersonSheet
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
import com.yourfinanceapp.app.ui.home.longDate
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.transactions.TransactionOptions
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.debt.DebtAction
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
                Modifier.fillMaxWidth().padding(horizontal = Spacing.l).testTag("debts-search"), icon = "act_search")
            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { page ->
                val list = if (page == 0) active else closed
                LazyColumn(Modifier.fillMaxSize().testTag("debts-list-$page"), contentPadding = PaddingValues(start = Spacing.l, end = Spacing.l, top = Spacing.s, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    if (list != null && list.isEmpty()) item(key = "empty") {
                        EmptyState("nav_debts", stringResource(if (page == 0) R.string.dbt_empty_active else R.string.dbt_empty_closed), stringResource(R.string.dbt_empty_body))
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
    val overdue = d.status == "active" && LocalDate.parse(d.dueDate).isBefore(today)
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
                Text(stringResource(R.string.dbt_due, longDate(d.dueDate)), style = MaterialTheme.typography.bodySmall,
                    color = if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (d.principalMinor > 0) LinearProgressIndicator({ (1f - d.outstandingMinor.toFloat() / d.principalMinor).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
        if (onRecord != null) SecondaryButton(stringResource(R.string.dbt_add_record), onRecord, Modifier.fillMaxWidth().testTag("debt-record-${d.id}"), icon = "act_add")
    }
}

/** FR-DBT-004: repay or increase, from or into an account, the amount in the debt's currency. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DebtRecordSheet(draft: RecordDraft, options: TransactionOptions, onSave: (DebtRecordInput) -> Unit, onDismiss: () -> Unit) {
    val display = LocalDisplay.current
    val notice = LocalNotice.current
    var action by rememberSaveable { mutableStateOf(draft.action) }
    var accountId by rememberSaveable { mutableStateOf(draft.debt.accountId.takeIf { id -> options.accounts.any { it.id == id } }) }
    var amount by rememberSaveable { mutableStateOf("") }
    var accountAmount by rememberSaveable { mutableStateOf("") }
    var choosing by remember { mutableStateOf(false) }
    val keep = keepLanguage()
    val account = options.accounts.firstOrNull { it.id == accountId }
    val otherCurrency = account != null && account.currency != draft.debt.currency
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        keep {
            Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().testTag("debt-record-sheet"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.dbt_add_record), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    AppChip(stringResource(R.string.dbt_repay), action == DebtAction.REPAY, { action = DebtAction.REPAY }, Modifier.testTag("record-repay"))
                    AppChip(stringResource(R.string.dbt_increase), action == DebtAction.INCREASE, { action = DebtAction.INCREASE }, Modifier.testTag("record-increase"))
                }
                SecondaryButton("${stringResource(R.string.trx_account)}: ${account?.name ?: stringResource(R.string.entry_choose)}", { choosing = true }, Modifier.fillMaxWidth().testTag("record-account"), icon = "nav_accounts")
                AmountField(amount, { amount = it }, "${stringResource(R.string.pln_amount)} (${draft.debt.currency})", Modifier.fillMaxWidth().testTag("record-amount"))
                if (otherCurrency) AmountField(accountAmount, { accountAmount = it }, "${stringResource(R.string.dbt_account_amount)} (${account!!.currency})", Modifier.fillMaxWidth().testTag("record-account-amount"))
                PrimaryButton(stringResource(R.string.action_save), {
                    val minor = parseMinor(display.format, amount)
                    val other = if (otherCurrency) parseMinor(display.format, accountAmount) else null
                    when {
                        account == null -> notice.show(R.string.msg_c_account_missing, true)
                        minor == null || (otherCurrency && other == null) -> notice.show(R.string.msg_c_amount_malformed, true)
                        else -> onSave(DebtRecordInput(debtId = draft.debt.id, action = action, accountId = account.id, amountMinor = minor, accountAmountMinor = other))
                    }
                }, Modifier.fillMaxWidth().testTag("record-save"), icon = "act_save")
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
    if (choosing) SearchSheet(stringResource(R.string.trx_account), options.accounts.map { SheetRow(it.id, it.name, it.currency, Labels.accountIcon(it.type.code), selected = it.id == accountId) },
        onPick = { accountId = it; choosing = false }, onDismiss = { choosing = false }, tag = "record-accounts")
}

// ---------------------------------------------------------------- detail

/** The debt, its records, and its due date with the changes it had (FR-DBT-007). */
@Composable
fun DebtDetailScreen(detail: DebtDetail?, onExtend: () -> Unit) {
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
            Text(stringResource(R.string.dbt_due, longDate(d.dueDate)), style = MaterialTheme.typography.bodyMedium)
            if (d.status == "active") SecondaryButton(stringResource(R.string.dbt_extend), onExtend, Modifier.fillMaxWidth().testTag("debt-extend"), icon = "act_calendar")
            else Text(stringResource(R.string.dbt_closed_label), color = MaterialTheme.colorScheme.tertiary, fontWeight = FontWeight.SemiBold)
        }
        AppCard(Modifier.fillMaxWidth().testTag("debt-records")) {
            Text(stringResource(R.string.dbt_records), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (detail.records.isEmpty()) Text(stringResource(R.string.dbt_no_records), color = MaterialTheme.colorScheme.onSurfaceVariant)
            detail.records.forEach { r ->
                Row(Modifier.fillMaxWidth().testTag("record-${r.id}")) {
                    Text(stringResource(if (r.action == DebtAction.REPAY.code) R.string.dbt_repay else R.string.dbt_increase), Modifier.weight(1f))
                    Text(Instant.ofEpochMilli(r.createdAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate().let { longDate(it.toString()) },
                        Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    Money(r.amountMinor, d.currency, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        if (detail.dueChanges.isNotEmpty()) AppCard(Modifier.fillMaxWidth().testTag("debt-due-changes")) {
            Text(stringResource(R.string.dbt_due_history), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            detail.dueChanges.forEach { c -> Text("${longDate(c.previousDueDate)} → ${longDate(c.newDueDate)}", style = MaterialTheme.typography.bodyMedium) }
        }
        Spacer(Modifier.navigationBarsPadding())
    }
}

// ---------------------------------------------------------------- new debt

/** FR-DBT-001, FR-DBT-002: the person, the account, the amount and currency, and the due date. */
@Composable
fun NewDebtScreen(form: DebtForm, options: TransactionOptions, currencies: List<String>, onSave: () -> Unit, onCreatePerson: (PersonDraft) -> Unit = {}) {
    var choosing by rememberSaveable { mutableStateOf<String?>(null) }
    val account = options.accounts.firstOrNull { it.id == form.accountId }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("new-debt"), verticalArrangement = Arrangement.spacedBy(Spacing.l)) {
        AppCard(Modifier.fillMaxWidth()) {
            Text(stringResource(if (form.kind == DebtKind.LENT) R.string.dbt_lent_to else R.string.dbt_borrowed_from), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            SecondaryButton(options.people.firstOrNull { it.id == form.personId }?.name ?: stringResource(R.string.dbt_choose_person), { choosing = "person" }, Modifier.fillMaxWidth().testTag("debt-person"), icon = "nav_profile")
            SecondaryButton("${stringResource(if (form.kind == DebtKind.LENT) R.string.dbt_money_leaves else R.string.dbt_money_enters)}: ${account?.name ?: stringResource(R.string.entry_choose)}",
                { choosing = "account" }, Modifier.fillMaxWidth().testTag("debt-account"), icon = "nav_accounts")
            AmountField(form.amount, { form.amount = it }, stringResource(R.string.pln_amount), Modifier.fillMaxWidth().testTag("debt-amount"))
            SecondaryButton("${stringResource(R.string.acc_currency)}: ${form.currency ?: account?.currency ?: stringResource(R.string.entry_choose)}", { choosing = "currency" },
                Modifier.fillMaxWidth().testTag("debt-currency"), icon = "act_currency")
            if (form.needsAccountAmount(options)) AmountField(form.accountAmount, { form.accountAmount = it }, "${stringResource(R.string.dbt_account_amount)} (${account!!.currency})", Modifier.fillMaxWidth().testTag("debt-account-amount"))
            SecondaryButton("${stringResource(R.string.dbt_due_date)}: ${form.dueDate?.let { longDate(it.toString()) } ?: stringResource(R.string.entry_choose)}",
                { choosing = "date" }, Modifier.fillMaxWidth().testTag("debt-due"), icon = "act_calendar")
            AppTextField(form.note, { form.note = it.take(500) }, stringResource(R.string.trx_note), Modifier.fillMaxWidth().testTag("debt-note"), singleLine = false)
        }
        PrimaryButton(stringResource(R.string.action_save), onSave, Modifier.fillMaxWidth().testTag("debt-save"), icon = "act_save")
        Spacer(Modifier.navigationBarsPadding())
    }
    when (choosing) {
        "person" -> SearchSheet(stringResource(R.string.dbt_choose_person), options.people.map { SheetRow(it.id, it.name, selected = it.id == form.personId) },
            onPick = { form.personId = it; choosing = null }, onDismiss = { choosing = null }, tag = "debt-people",
            footer = { SecondaryButton(stringResource(R.string.cpt_new_title), { choosing = "new-person" }, Modifier.fillMaxWidth().testTag("debt-person-new"), icon = "act_add") })
        "new-person" -> PersonSheet(PersonDraft(null, "", ""), onSave = { choosing = null; onCreatePerson(it) }, onDelete = null, onDismiss = { choosing = null })
        "account" -> SearchSheet(stringResource(R.string.trx_account), options.accounts.map { SheetRow(it.id, it.name, it.currency, Labels.accountIcon(it.type.code), selected = it.id == form.accountId) },
            onPick = { form.accountId = it; choosing = null }, onDismiss = { choosing = null }, tag = "debt-accounts")
        "currency" -> SearchSheet(stringResource(R.string.acc_currency), currencies.map { SheetRow(it, it, selected = it == (form.currency ?: account?.currency)) },
            onPick = { form.currency = it; choosing = null }, onDismiss = { choosing = null }, tag = "debt-currencies")
        "date" -> DueDateDialog(form.dueDate ?: LocalDate.now(), onPick = { form.dueDate = it; choosing = null }, onDismiss = { choosing = null })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DueDateDialog(initial: LocalDate, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val state = rememberDatePickerState(initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    val keep = keepLanguage()
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = { keep { QuietButton(stringResource(R.string.action_save), { state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) } ?: onDismiss() }) } },
        dismissButton = { keep { QuietButton(stringResource(R.string.action_cancel), onDismiss) } },
    ) { keep { DatePicker(state) } }
}

/** "I borrowed from someone": a person, or a bank loan or credit card (FR-DBT-003). */
@Composable
fun BorrowChoiceScreen(options: TransactionOptions, onPerson: () -> Unit, onAccount: (String) -> Unit, onNewAccount: () -> Unit) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("borrow-choice"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        Text(stringResource(R.string.dbt_borrowed_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        AppCard(Modifier.fillMaxWidth().testTag("borrow-person"), onClick = onPerson) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon("nav_profile", null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(Spacing.m))
                Column { Text(stringResource(R.string.dbt_from_person), style = MaterialTheme.typography.bodyLarge); Text(stringResource(R.string.dbt_from_person_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        AppCard(Modifier.fillMaxWidth().testTag("borrow-bank"), onClick = { choosing = true }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon("acc_type_loan", null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(Spacing.m))
                Column { Text(stringResource(R.string.dbt_from_bank), style = MaterialTheme.typography.bodyLarge); Text(stringResource(R.string.dbt_from_bank_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
    if (choosing) {
        SearchSheet(stringResource(R.string.dbt_from_bank),
            options.accounts.filter { it.type == AccountType.LOAN || it.type == AccountType.MORTGAGE || it.type == AccountType.CREDIT_CARD }
                .map { SheetRow(it.id, it.name, it.currency, Labels.accountIcon(it.type.code)) },
            onPick = { choosing = false; onAccount(it) }, onDismiss = { choosing = false }, tag = "borrow-accounts",
            footer = { SecondaryButton(stringResource(R.string.acc_new_title), { choosing = false; onNewAccount() }, Modifier.fillMaxWidth().testTag("borrow-new-account"), icon = "act_add") })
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
    var recording by remember { mutableStateOf<RecordDraft?>(null) }
    var confirming by remember { mutableStateOf<DebtRecordInput?>(null) }
    DebtsScreen(active, closed, filters, LocalDate.now(), DebtsActions(
        onFilters = { model.filters.value = it },
        onOpen = { navigator.open(Route.DebtDetail(it)) },
        onRecord = { recording = RecordDraft(it) },
        onLent = { navigator.open(Route.NewDebt(DebtKind.LENT.code)) },
        onBorrowed = { navigator.open(Route.BorrowChoice) },
    ))
    recording?.let { draft ->
        DebtRecordSheet(draft, options, onSave = { input -> model.checkRecord(input) { refused -> if (refused != null) notice.show(refused.text, true) else { recording = null; confirming = input } } },
            onDismiss = { recording = null })
    }
    confirming?.let { input ->
        ConfirmDialog(stringResource(R.string.dbt_confirm_record), stringResource(R.string.dbt_confirm_record_body), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { confirming = null; model.addRecord(input) { notice.show(it.text, it.error) } }, onDismiss = { confirming = null })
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
    var picking by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf<LocalDate?>(null) }
    val show: (Outcome) -> Unit = { notice.show(it.text, it.error) }
    DebtDetailScreen(detail, onExtend = { picking = true })
    if (picking) DueDateDialog(detail?.debt?.dueDate?.let(LocalDate::parse) ?: LocalDate.now(), onPick = { date ->
        picking = false
        model.checkExtend(debtId, date) { refused -> if (refused != null) notice.show(refused.text, true) else confirming = date }
    }, onDismiss = { picking = false })
    confirming?.let { date ->
        ConfirmDialog(stringResource(R.string.dbt_confirm_extend), longDate(date.toString()), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { confirming = null; model.extend(debtId, date, show) }, onDismiss = { confirming = null })
    }
}

@Composable
fun NewDebtRoute(kind: String, model: NewDebtViewModel = viewModel()) {
    val display = LocalDisplay.current
    val form = remember { DebtForm(DebtKind.entries.first { it.code == kind }) }
    val options by model.options.collectAsState()
    val currencies by model.currencies.collectAsState()
    val navigator = LocalNavigator.current
    val notice = LocalNotice.current
    var confirming by remember { mutableStateOf<DebtInput?>(null) }
    var newPerson by remember { mutableStateOf<PersonDraft?>(null) }
    // DEC-174: the note starts with the automatic description, the user's own note below it.
    val lentTo = stringResource(R.string.dbt_note_lent)
    val lentMe = stringResource(R.string.dbt_note_borrowed)
    var tooLong by remember { mutableStateOf<Pair<DebtInput, String>?>(null) }
    fun ask(input: DebtInput) = model.check(input) { refused -> if (refused != null) notice.show(refused.text, true) else confirming = input }
    NewDebtScreen(form, options, currencies, onSave = {
        when (val input = form.input(display.format, options)) {
            is RuleResult.Rejected -> notice.show(UserMessages.refusal(input.violation.ruleId, input.violation.detail), true)
            is RuleResult.Ok -> {
                val person = options.people.firstOrNull { it.id == form.personId }?.name.orEmpty()
                val amount = "${display.format.format(input.value.amountMinor)} ${input.value.currency}"
                val automatic = (if (form.kind == DebtKind.LENT) lentTo else lentMe).format(person, amount)
                if (!form.automaticNote) ask(input.value)
                else when (val note = com.yourfinanceapp.rules.debt.DebtNotes.combine(automatic, input.value.note)) {
                    null -> tooLong = input.value to automatic
                    else -> ask(input.value.copy(note = note))
                }
            }
        }
    }, onCreatePerson = { d -> val refused = model.checkPerson(d.first, d.last); if (refused != null) notice.show(refused.text, true) else newPerson = d })
    tooLong?.let { (input, automatic) ->
        // The description and the user's note do not fit together: use the description (to edit it) or keep the note.
        ConfirmDialog(stringResource(R.string.dbt_note_too_long), stringResource(R.string.dbt_note_too_long_body, automatic),
            stringResource(R.string.dbt_note_use_automatic), stringResource(R.string.dbt_note_keep_mine),
            onConfirm = { tooLong = null; form.note = automatic; form.automaticNote = false; notice.show(R.string.dbt_note_edit_then_save, false) },
            onDismiss = { tooLong = null; form.automaticNote = false; ask(input) })
    }
    confirming?.let { input ->
        ConfirmDialog(stringResource(if (form.kind == DebtKind.LENT) R.string.dbt_confirm_lent else R.string.dbt_confirm_borrowed), stringResource(R.string.dbt_confirm_body),
            stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { confirming = null; model.create(input) { r -> notice.show(r.text, r.error); if (r.done) navigator.back() } }, onDismiss = { confirming = null })
    }
    newPerson?.let { d ->
        ConfirmDialog(stringResource(R.string.cpt_confirm_new), stringResource(R.string.cpt_confirm_body), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { newPerson = null; model.createPerson(d.first, d.last) { r, id -> notice.show(r.text, r.error); if (id != null) form.personId = id } }, onDismiss = { newPerson = null })
    }
}

@Composable
fun BorrowChoiceRoute(model: NewDebtViewModel = viewModel()) {
    val options by model.options.collectAsState()
    val navigator = LocalNavigator.current
    BorrowChoiceScreen(options,
        onPerson = { navigator.open(Route.NewDebt(DebtKind.BORROWED.code)) },
        onAccount = { navigator.open(Route.NewTransaction(it, type = "transfer")) },
        onNewAccount = { navigator.open(Route.EditAccount()) })
}
