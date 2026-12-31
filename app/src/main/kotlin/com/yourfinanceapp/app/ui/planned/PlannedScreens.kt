package com.yourfinanceapp.app.ui.planned

import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import com.yourfinanceapp.app.ui.components.AmountField
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.ui.catalog.Outcome
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNavigator
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.common.Money
import com.yourfinanceapp.app.ui.components.AmountKeys
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.EmptyState
import com.yourfinanceapp.app.ui.components.IconBadge
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.TimeDialog
import com.yourfinanceapp.app.ui.components.timeLabel
import com.yourfinanceapp.app.ui.currencies.ExchangeNote
import com.yourfinanceapp.app.ui.currencies.RecordedNote
import com.yourfinanceapp.app.ui.currencies.rememberExchange
import com.yourfinanceapp.app.ui.debts.parseMinor
import com.yourfinanceapp.app.ui.home.longDate
import com.yourfinanceapp.app.ui.notifications.NotifyOff
import com.yourfinanceapp.app.ui.notifications.NotifyReason
import com.yourfinanceapp.app.ui.notifications.canNotify
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.currencies.domain.recordParts
import com.yourfinanceapp.app.ui.transactions.AccountOption
import com.yourfinanceapp.app.ui.transactions.CategoryPickerSheet
import com.yourfinanceapp.app.ui.transactions.TransactionOptions
import com.yourfinanceapp.app.ui.transactions.methodLabel
import com.yourfinanceapp.app.ui.transactions.nowText
import com.yourfinanceapp.app.ui.transactions.AccountPicker
import com.yourfinanceapp.app.ui.transactions.DebitCards
import com.yourfinanceapp.app.ui.transactions.PaySource
import com.yourfinanceapp.app.ui.transactions.PayWith
import com.yourfinanceapp.app.ui.transactions.sharedText
import com.yourfinanceapp.app.ui.transactions.ContactPicker
import com.yourfinanceapp.app.ui.transactions.overText
import com.yourfinanceapp.app.ui.transactions.payer
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.ledger.Transactions
import com.yourfinanceapp.rules.notification.NotificationType
import com.yourfinanceapp.rules.planned.PlannedConfirmation
import com.yourfinanceapp.rules.planned.RecurrenceSpec
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.TextStyle

// ---------------------------------------------------------------- list (FR-PLN-002)

@Composable
fun PlannedListScreen(rows: List<PlannedRow>?, query: String, onQuery: (String) -> Unit, onOpen: (String) -> Unit, onNew: () -> Unit) {
    Box(Modifier.fillMaxSize().testTag("planned")) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Spacing.l, end = Spacing.l, top = Spacing.s, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            item(key = "search") { AppTextField(query, onQuery, stringResource(R.string.entry_search), Modifier.fillMaxWidth().testTag("planned-search"), icon = "act_search", text = com.yourfinanceapp.app.ui.components.TextSpec.query()) }
            if (rows != null && rows.isEmpty()) {
                item(key = "empty") {
                    if (query.isBlank()) EmptyState("nav_planned_payments", stringResource(R.string.pln_empty_title), stringResource(R.string.pln_empty_body)) {
                        PrimaryButton(stringResource(R.string.pln_new_title), onNew, Modifier.testTag("planned-empty-new"), icon = "act_add")
                    } else Text(stringResource(R.string.search_none), Modifier.padding(Spacing.m), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(rows.orEmpty(), key = { it.id }) { row -> PlannedLine(row, Modifier.animateItem()) { onOpen(row.id) } }
        }
        FloatingActionButton(onNew, Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(Spacing.l).testTag("planned-new"),
            containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
            AppIcon("act_add", stringResource(R.string.pln_new_title), tint = MaterialTheme.colorScheme.onPrimary)
        }
    }
}

@Composable
private fun PlannedLine(row: PlannedRow, modifier: Modifier, onClick: () -> Unit) {
    AppCard(modifier.fillMaxWidth().testTag("planned-${row.id}"), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(row.icon ?: "nav_planned_payments", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, Modifier.size(40.dp))
            Spacer(Modifier.width(Spacing.m))
            Column(Modifier.weight(1f)) {
                Text(row.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val kind = stringResource(when { row.installment -> R.string.pln_installment; row.recurring -> R.string.pln_recurring; else -> R.string.pln_one_time })
                Text(listOfNotNull(kind, row.account).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(horizontalAlignment = Alignment.End) {
                Money(row.amountMinor, row.currency, style = MaterialTheme.typography.bodyLarge,
                    color = when (row.type) { "income" -> com.yourfinanceapp.app.ui.theme.incomeText; "transfer" -> MaterialTheme.colorScheme.onSurface; else -> MaterialTheme.colorScheme.error })
                Text(row.nextDue?.let { longDate(it.toString()) } ?: stringResource(R.string.pln_no_next), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ---------------------------------------------------------------- detail

class PlannedDetailActions(
    val onEdit: () -> Unit = {},
    val onDelete: () -> Unit = {},
    val onConfirm: (String) -> Unit = {},
    val onSkip: (String) -> Unit = {},
    val onPrepay: () -> Unit = {},
    val onInstallments: () -> Unit = {},
)

/** What it is, how it repeats, and its pending occurrences, each confirmed or skipped (FR-PLN-005, FR-PLN-008). */
@Composable
fun PlannedDetailScreen(detail: PlannedDetail?, today: LocalDate, actions: PlannedDetailActions, shared: @Composable () -> Unit = {}) {
    if (detail == null) return
    val p = detail.payment
    val installment = p.installmentPlanId != null
    // BR-PLN-017: a member who does not own a shared fixed expense neither changes nor deletes it.
    val changeable = !installment && p.ownerId == null
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("planned-detail"),
        verticalArrangement = Arrangement.spacedBy(Spacing.l),
    ) {
        AppCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(detail.icon ?: "nav_planned_payments", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer, Modifier.size(56.dp))
                Spacer(Modifier.width(Spacing.m))
                Column(Modifier.weight(1f)) {
                    Text(p.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(when (p.type) { "income" -> R.string.trx_income; "transfer" -> R.string.trx_transfer; else -> R.string.trx_expense }), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (changeable) IconButton(actions.onEdit, Modifier.testTag("planned-edit")) { AppIcon("act_edit", stringResource(R.string.action_edit)) }
            }
            // BR-PLN-020: of a plan of installments, the next one.
            Money(detail.pending.firstOrNull()?.amountMinor(p) ?: p.amountMinor, p.currency, style = MaterialTheme.typography.headlineSmall)
            Fact(if (detail.destination == null) R.string.trx_account else R.string.trx_from_account, detail.account)
            Fact(R.string.trx_to_account, detail.destination?.name)
            Fact(R.string.trx_category, detail.category)
            Fact(if (p.type == "income") R.string.trx_payer else R.string.trx_payee, detail.person)
            Fact(R.string.trx_method, PaymentMethod.entries.firstOrNull { it.code == p.paymentMethod }?.let { listOfNotNull(stringResource(methodLabel(it)), detail.debitCard).joinToString(" · ") })
            Fact(R.string.pln_repeats, if (p.recUnit == null) stringResource(R.string.pln_one_time) else recurrenceText(RecurrenceSpec(p.recUnit, p.recEvery ?: 1, p.recWeekdays, p.recMonthlyMode,
                p.recMonthDay, p.recOrdinal, p.recWeekday, p.recEnd ?: "never", p.recUntil?.let(LocalDate::parse), p.recCount)))
            val reminders = p.reminders?.split(',')?.filter { it.isNotEmpty() } ?: listOf(p.reminder).filter { it != "none" }
            Fact(R.string.pln_reminder, listOfNotNull(reminderText(reminders), detail.remindAt?.takeIf { reminders.isNotEmpty() }?.let { timeLabel(it) }).joinToString(" · "))
            if (detail.tags.isNotEmpty()) Fact(R.string.trx_tags, detail.tags.joinToString())
            p.description?.let { Fact(R.string.acc_description, it) }
        }
        if (p.split != null) shared() else AppCard(Modifier.fillMaxWidth().testTag("planned-occurrences")) {
            Text(stringResource(R.string.pln_upcoming), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (detail.pending.isEmpty()) Text(stringResource(R.string.pln_no_next), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val actionable = detail.actionable(today)
            if (detail.pending.take(12).any { it.id !in actionable }) Text(stringResource(R.string.pln_next_only), Modifier.testTag("planned-next-only"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            detail.pending.take(12).forEach { o ->
                val due = LocalDate.parse(o.dueDate)
                Row(Modifier.fillMaxWidth().testTag("occurrence-${o.id}"), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(longDate(o.dueDate), style = MaterialTheme.typography.bodyLarge)
                        o.installmentMinor?.let { Money(it, p.currency, Modifier.testTag("occurrence-amount-${o.id}"), MaterialTheme.typography.bodyMedium, MaterialTheme.colorScheme.onSurfaceVariant) }
                        if (due.isBefore(today)) Text(stringResource(R.string.pln_overdue), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        else if (due == today) Text(stringResource(R.string.pln_due_today), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                    if (o.id in actionable) {
                        QuietButton(stringResource(R.string.pln_skip), { actions.onSkip(o.id) }, Modifier.testTag("skip-${o.id}"))
                        PrimaryButton(stringResource(R.string.pln_confirm), { actions.onConfirm(o.id) }, Modifier.testTag("confirm-${o.id}"))
                    }
                }
            }
        }
        // BR-ACC-029: once the rate of the plan is on the device; with one overdue, what to do first is said when asked.
        if (installment && detail.pending.any { (it.principalMinor ?: 0) > 0 } && p.planRate != null) SecondaryButton(stringResource(R.string.pre_title), actions.onPrepay, Modifier.fillMaxWidth().testTag("planned-prepay"), icon = "act_calendar")
        if (detail.otherInstallments) SecondaryButton(stringResource(R.string.chg_title), actions.onInstallments, Modifier.fillMaxWidth().testTag("planned-installments"), icon = "act_edit")
        if (changeable) SecondaryButton(stringResource(R.string.pln_delete), actions.onDelete, Modifier.fillMaxWidth().testTag("planned-delete"), icon = "act_delete")
        else if (installment) Text(stringResource(R.string.pln_installment_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.navigationBarsPadding())
    }
}

@Composable
private fun Fact(label: Int, value: String?) {
    if (value.isNullOrBlank()) return
    Row(Modifier.fillMaxWidth()) {
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(1.4f), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End)
    }
}

/**
 * FR-PLN-005: the planned amount, which the user may adjust in its own currency before confirming; when the account is in
 * another one, what is recorded there with the rate of the day (BR-PLN-010).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfirmOccurrenceSheet(
    occurrenceId: String, plannedMinor: Long, currency: String, accountCurrency: String, onConfirm: (OccurrencePayment) -> Unit, onDismiss: () -> Unit,
    type: TransactionType = TransactionType.EXPENSE, plannedAccountId: String? = null, plannedMethod: PaymentMethod? = null, plannedCardId: String? = null, accounts: List<AccountOption> = emptyList(), destination: AccountOption? = null,
) {
    val format = LocalDisplay.current.format
    val initial = remember(plannedMinor) { AmountKeys.plain(plannedMinor, format) }
    var amount by rememberSaveable { mutableStateOf(initial) }
    var accountId by rememberSaveable { mutableStateOf(plannedAccountId) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val account = accounts.firstOrNull { it.id == accountId }
    val other = account != null && account.id != plannedAccountId
    val methods = if (other && destination == null) Transactions.paymentMethods(type, account!!.type, account.debitCards.isNotEmpty()) else emptyList()
    var chosen by rememberSaveable(accountId) { mutableStateOf<PaymentMethod?>(null) }
    val method = if (methods.isEmpty()) null else chosen ?: PlannedConfirmation.method(type, account!!.type, account.debitCards.isNotEmpty(), plannedMethod)
    // BR-TRX-028: the planned card, the only one of the account, or the one the user says.
    val cards = if ((method ?: plannedMethod.takeUnless { other }) == PaymentMethod.DEBIT_CARD) account?.debitCards.orEmpty() else emptyList()
    var card by rememberSaveable(accountId) { mutableStateOf<String?>(null) }
    val cardId = card ?: cards.singleOrNull()?.id ?: plannedCardId?.takeIf { id -> cards.any { it.id == id } }
    val charged = account?.currency ?: accountCurrency
    val exchange = rememberExchange(currency, charged)
    val arrival = rememberExchange(charged, destination?.currency)
    val typed = parseMinor(format, amount)
    val moved = if (exchange == null) typed else typed?.takeIf { it > 0 }?.let { (exchange.record(it) as? RuleResult.Ok)?.value }
    val notice = LocalNotice.current
    val keep = keepLanguage()
    com.yourfinanceapp.app.ui.components.FormSheet(onDismiss, holds = listOf(amount, accountId, chosen, card)) {
        keep {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().testTag("confirm-occurrence"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.pln_confirm_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                AmountField(amount, { amount = it }, stringResource(R.string.pln_amount), Modifier.fillMaxWidth().testTag("occurrence-amount"), hint = stringResource(R.string.pln_amount_hint), currency = currency)
                ExchangeNote(exchange, typed, R.string.cur_recorded_as, tag = "occurrence-converted")
                if (accounts.isNotEmpty()) {
                    // BR-PLN-018: the planned account is proposed; any other one that takes it can be chosen.
                    val from = stringResource(when (type) { TransactionType.INCOME -> R.string.pln_receive_in; TransactionType.TRANSFER -> R.string.trx_from_account; else -> R.string.pln_pay_from })
                    SecondaryButton("$from: ${account?.name ?: stringResource(R.string.entry_choose)}", { choosing = true }, Modifier.fillMaxWidth().testTag("occurrence-account"), icon = "nav_accounts")
                    if (account != null) Text(account.nowText(receives = type == TransactionType.INCOME), Modifier.testTag("occurrence-balance"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (type == TransactionType.INCOME) account?.sharedText(moved)?.let { Text(it, Modifier.testTag("occurrence-to-pockets"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (type != TransactionType.INCOME) account?.overText(moved)?.let { Text(it, Modifier.testTag("occurrence-short"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
                if (methods.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    methods.forEach { m -> AppChip(stringResource(methodLabel(m)), m == method, { chosen = m }, Modifier.testTag("occurrence-method-${m.code}")) }
                }
                DebitCards(cards, cardId, { card = it }, "occurrence")
                destination?.let { Fact(R.string.trx_to_account, it.name) }
                ExchangeNote(arrival, moved, R.string.cur_arrives_as, tag = "occurrence-arrives")
                PrimaryButton(stringResource(R.string.pln_confirm), {
                    val recorded = typed?.let { exchange?.record(it) }
                    val arrives = moved?.let { arrival?.record(it) }
                    val refused = recorded as? RuleResult.Rejected ?: arrives as? RuleResult.Rejected
                    when {
                        typed == null -> notice.show(R.string.msg_c_amount_malformed, true)
                        accounts.isNotEmpty() && account == null -> notice.show(R.string.msg_c_account_missing, true)
                        cards.size > 1 && cardId == null -> notice.show(R.string.msg_trx_which_card, true)
                        refused != null -> notice.show(UserMessages.refusal(refused.violation.ruleId, refused.violation.detail), true)
                        else -> OccurrencePayment(occurrenceId, from = accountId.takeIf { other }, method = method, arrivesMinor = (arrives as? RuleResult.Ok)?.value, debitCardId = cardId?.takeIf { cards.isNotEmpty() }).let {
                            onConfirm(if (recorded is RuleResult.Ok) it.copy(amountMinor = recorded.value, plannedMinor = typed.takeIf { t -> t != plannedMinor }) else it.copy(amountMinor = typed.takeIf { t -> t != plannedMinor }))
                        }
                    }
                }, Modifier.fillMaxWidth().testTag("occurrence-confirm"), icon = "act_check")
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
    if (choosing) ChargeSheet(accounts, accountId, onPick = { accountId = it; choosing = false }, onDismiss = { choosing = false })
}

@Composable
private fun ChargeSheet(accounts: List<AccountOption>, chosen: String?, onPick: (String) -> Unit, onDismiss: () -> Unit) =
    AccountPicker(stringResource(R.string.trx_account), accounts, chosen, onPick, onDismiss = onDismiss, tag = "occurrence-accounts")

/**
 * BR-ACC-016: the installment of a card, an advance or a loan: how much of it is principal and interest, and the account
 * that pays it. From an account in another currency, what leaves it at the rate of the day (BR-PLN-010).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PayInstallmentSheet(
    occurrenceId: String, principalMinor: Long, interestMinor: Long, currency: String, accounts: List<AccountOption>, onConfirm: (OccurrencePayment) -> Unit, onDismiss: () -> Unit,
    lastPayer: String? = null,
    /** BR-DBT-021: only a bank loan has it, and it is paid from an account in its currency. */
    insuranceMinor: Long = 0,
    /** FR-ACC-042: pays the whole credit card instead; null for the installment of a loan. */
    onWholeCard: (() -> Unit)? = null,
) {
    val display = LocalDisplay.current
    val total = principalMinor + interestMinor + insuranceMinor
    var accountId by rememberSaveable { mutableStateOf(accounts.payer(currency, total, lastPayer)) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val account = accounts.firstOrNull { it.id == accountId }
    val exchange = rememberExchange(currency, account?.currency)
    val parts = exchange.recordParts(principalMinor, interestMinor)
    val leaves = when (parts) { is RuleResult.Rejected -> parts; is RuleResult.Ok -> RuleResult.ok(parts.value.first + parts.value.second + insuranceMinor) }
    val short = account != null && leaves is RuleResult.Ok && leaves.value > account.payableMinor
    val notice = LocalNotice.current
    val keep = keepLanguage()
    com.yourfinanceapp.app.ui.components.FormSheet(onDismiss, holds = listOf(accountId)) {
        keep {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().testTag("pay-installment"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.pln_pay_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Money(total, currency, Modifier.testTag("installment-total"), style = MaterialTheme.typography.headlineSmall)
                if (principalMinor > 0) Fact(R.string.pln_principal, display.shown(principalMinor, currency))
                Fact(R.string.pln_interest, display.shown(interestMinor, currency))
                if (insuranceMinor > 0) Fact(R.string.pln_insurance, display.shown(insuranceMinor, currency))
                Text(stringResource(if (principalMinor > 0) R.string.pln_pay_hint else R.string.pln_pay_only_interest), Modifier.testTag("installment-hint"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SecondaryButton("${stringResource(R.string.pln_pay_from)}: ${account?.name ?: stringResource(R.string.entry_choose)}",
                    { if (accounts.isEmpty()) notice.show(R.string.pln_pay_no_account, true) else choosing = true }, Modifier.fillMaxWidth().testTag("installment-account"), icon = "nav_accounts")
                if (account != null) Text(account.nowText(), Modifier.testTag("installment-balance"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (exchange != null && !exchange.loading) RecordedNote(exchange, leaves, R.string.cur_leaves_as, tag = "installment-converted")
                if (short) Text(account!!.overText((leaves as RuleResult.Ok).value).orEmpty(), Modifier.testTag("installment-short"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                PrimaryButton(stringResource(R.string.pln_confirm), {
                    when {
                        account == null -> notice.show(if (accounts.isEmpty()) R.string.pln_pay_no_account else R.string.msg_c_account_missing, true)
                        leaves is RuleResult.Rejected -> notice.show(UserMessages.refusal(leaves.violation.ruleId, leaves.violation.detail), true)
                        short -> notice.show(if ((leaves as RuleResult.Ok).value <= account!!.balanceMinor) R.string.msg_pck_in_pockets else R.string.msg_c_insufficient_balance, true)
                        exchange == null -> onConfirm(OccurrencePayment(occurrenceId, payingAccountId = account.id))
                        else -> (parts as RuleResult.Ok).value.let { (principal, interest) -> onConfirm(OccurrencePayment(occurrenceId, payingAccountId = account.id, principalMinor = principal, interestMinor = interest)) }
                    }
                }, Modifier.fillMaxWidth().testTag("installment-confirm"), icon = "act_check")
                if (onWholeCard != null) QuietButton(stringResource(R.string.pln_pay_whole_card), onWholeCard, Modifier.fillMaxWidth().testTag("installment-whole-card"))
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
    if (choosing) AccountPicker(stringResource(R.string.pln_pay_from), accounts, accountId,
        onPick = { accountId = it; choosing = false }, onDismiss = { choosing = false }, tag = "installment-accounts")
}

// ---------------------------------------------------------------- form (UI-PLN-001)

private val REMINDERS = listOf("none", "same_day", "one_day", "three_days", "one_week")

/** DEC-206: the reminders, earliest first, as one line: "1 week before · On the due date". */
@Composable
fun reminderText(codes: List<String>): String =
    if (codes.isEmpty()) stringResource(R.string.pln_reminder_none)
    else codes.sortedBy { REMINDERS.indexOf(it) }.reversed().map { stringResource(reminderLabel(it)) }.joinToString(" · ")

fun reminderLabel(code: String): Int = when (code) {
    "same_day" -> R.string.pln_reminder_same_day; "one_day" -> R.string.pln_reminder_one_day
    "three_days" -> R.string.pln_reminder_three_days; "one_week" -> R.string.pln_reminder_one_week; else -> R.string.pln_reminder_none
}

private enum class PlanChoosing { ACCOUNT, CARD, DESTINATION, CATEGORY, PERSON, DATE, RECURRENCE, NEW_PERSON, TIME }

/** What the reminders of a planned payment depend on besides itself: the notification settings of its type (FR-NOT-003) and the clock. */
class Reminding(val on: Boolean = true, val general: LocalTime = NotificationType.PLANNED_PAYMENTS.defaultTime!!, val onSettings: () -> Unit = {}, val now: () -> Instant = Instant::now)

/** Divided into containers; the first is the income or expense selector (UI-PLN-001). */
@Composable
fun EditPlannedScreen(
    form: PlannedForm, options: TransactionOptions, onSave: () -> Unit,
    tags: com.yourfinanceapp.app.ui.catalog.TagMaker, people: com.yourfinanceapp.app.ui.catalog.PersonMaker, cards: com.yourfinanceapp.app.ui.accounts.DebitCardMaker,
    members: List<PlanPerson> = emptyList(), reminding: Reminding = Reminding(), onNewAccount: (receives: Boolean) -> Unit = {},
) {
    var choosing by rememberSaveable { mutableStateOf<PlanChoosing?>(null) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("edit-planned"),
        verticalArrangement = Arrangement.spacedBy(Spacing.l),
    ) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceVariant).padding(Spacing.xs), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            listOf(TransactionType.INCOME to R.string.trx_income, TransactionType.EXPENSE to R.string.trx_expense, TransactionType.TRANSFER to R.string.trx_transfer).forEach { (t, label) ->
                val on = form.type == t
                Box(Modifier.weight(1f).clip(RoundedCornerShape(50)).background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                    .clickable(enabled = !form.wasShared) { form.choose(t, options) }.padding(vertical = Spacing.s).testTag("pln-type-${t.code}"), contentAlignment = Alignment.Center) {
                    Text(stringResource(label), color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        AppCard(Modifier.fillMaxWidth()) {
            AppTextField(form.name, { form.name = it }, stringResource(R.string.acc_name), Modifier.fillMaxWidth().testTag("pln-name"), hint = stringResource(R.string.cat_name_hint), text = com.yourfinanceapp.app.ui.components.TextSpec.name())
            AppTextField(form.description, { form.description = it }, stringResource(R.string.acc_description), Modifier.fillMaxWidth().testTag("pln-description"), singleLine = false, text = com.yourfinanceapp.app.ui.components.TextSpec.note())
            val account = options.accounts.firstOrNull { it.id == form.accountId }
            AmountField(form.amount, { form.amount = it }, stringResource(R.string.pln_amount), Modifier.fillMaxWidth().testTag("pln-amount"),
                currency = form.currency(options), onCurrency = if (form.choosesCurrency(options)) ({ form.typeIn(it, options) }) else null, currencyTag = "pln-currency")
            // BR-PLN-010: planned in another currency, it is converted each time it is confirmed; today it would be this.
            ExchangeNote(rememberExchange(form.currency(options), account?.currency), parseMinor(LocalDisplay.current.format, form.amount), R.string.cur_today_as, tag = "pln-converted")
            val source = if (form.type == TransactionType.EXPENSE) PaySource.of(account) else PaySource.ACCOUNT
            fun list(kind: PaySource) { choosing = if (kind == PaySource.CREDIT_CARD) PlanChoosing.CARD else PlanChoosing.ACCOUNT }
            if (form.type == TransactionType.EXPENSE && !form.wasShared) PayWith(options.accounts, source, onPick = { form.accountId = it }, onChoose = ::list, tag = "pln-pay-with")
            Pick(if (form.transfer) R.string.trx_from_account else if (form.type == TransactionType.EXPENSE) R.string.trx_pay_from else R.string.trx_account, account?.name, "nav_accounts", "pln-account") { if (!form.wasShared) list(source) }
            if (form.transfer) Pick(R.string.trx_to_account, options.accounts.firstOrNull { it.id == form.destinationId }?.name, "nav_accounts", "pln-destination") { choosing = PlanChoosing.DESTINATION }
            else Pick(R.string.trx_category, options.category(form.categoryId)?.path, "cat_other_box", "pln-category") { choosing = PlanChoosing.CATEGORY }
        }
        val splits = form.canSplit(options)
        if (splits) SplitPlanCard(form, members, options.accounts.firstOrNull { it.id == form.accountId }?.currency.orEmpty())
        AppCard(Modifier.fillMaxWidth()) {
            Pick(R.string.pln_payment_date, longDate(form.paymentDate.toString()), "act_calendar", "pln-date") { choosing = PlanChoosing.DATE }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                AppChip(stringResource(R.string.pln_one_time), !form.recurring, { form.recurring = false }, Modifier.testTag("pln-one-time"))
                AppChip(stringResource(R.string.pln_recurring), form.recurring, { form.recurrence.startOn(form.paymentDate); form.recurring = true; choosing = PlanChoosing.RECURRENCE }, Modifier.testTag("pln-recurring"))
            }
            if (form.recurring) Pick(R.string.pln_repeats, recurrenceText(form.recurrence.spec()), "act_repeat", "pln-recurrence") { choosing = PlanChoosing.RECURRENCE }
            Text(stringResource(R.string.pln_reminder), style = MaterialTheme.typography.labelLarge)
            // FR-NOT-008: a reminder nobody would see cannot be set.
            NotifyOff(NotificationType.PLANNED_PAYMENTS)
            // DEC-145: a shared fixed expense reminds every member on its date.
            if (splits && form.split != null) { Text(stringResource(R.string.spl_reminder_hint), Modifier.testTag("pln-shared-reminder"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant); return@AppCard }
            Reminders(form, reminding) { choosing = PlanChoosing.TIME }
        }
        AppCard(Modifier.fillMaxWidth()) {
            val from = options.accounts.firstOrNull { it.id == form.accountId }
            LaunchedEffect(form.type, from?.id, from?.type, from?.debitCards, options.last[form.type]) { form.followAccount(options) }
            // BR-PLN-019: a transfer has neither payer nor payee, and its accounts say how it moves.
            if (!form.transfer) com.yourfinanceapp.app.ui.transactions.MethodField(form.type, from, form.methods(options), form.payment, cards, tag = "pln-method")
            if (!form.transfer) Pick(if (form.type == TransactionType.INCOME) R.string.trx_payer else R.string.trx_payee, options.names[form.personId], "nav_profile", "pln-person") { choosing = PlanChoosing.PERSON }
            com.yourfinanceapp.app.ui.catalog.TagsField(stringResource(R.string.trx_tags), options.tags, form.tagIds, { form.tagIds.clear(); form.tagIds.addAll(it) }, tags)
        }
        PrimaryButton(stringResource(R.string.action_save), onSave, Modifier.fillMaxWidth().testTag("pln-save"), icon = "act_save")
        Spacer(Modifier.navigationBarsPadding())
    }
    when (choosing) {
        PlanChoosing.ACCOUNT, PlanChoosing.CARD -> AccountPicker(
            stringResource(if (form.transfer) R.string.trx_from_account else if (choosing == PlanChoosing.CARD) R.string.method_credit_card else R.string.trx_account),
            form.sources(options).filter { form.type != TransactionType.EXPENSE || (if (choosing == PlanChoosing.CARD) PaySource.CREDIT_CARD else PaySource.ACCOUNT).has(it) }, form.accountId, empty = if (choosing == PlanChoosing.CARD) R.string.trx_no_credit_card else R.string.trx_no_other_account,
            onPick = { form.accountId = it; if (form.destinationId == it) form.destinationId = null; choosing = null }, onNew = { choosing = null; onNewAccount(false) }, onDismiss = { choosing = null }, tag = "pln-accounts")
        PlanChoosing.DESTINATION -> AccountPicker(stringResource(R.string.trx_to_account), form.destinations(options), form.destinationId,
            onPick = { form.destinationId = it; choosing = null }, onNew = { choosing = null; onNewAccount(true) }, onDismiss = { choosing = null }, tag = "pln-destinations")
        PlanChoosing.CATEGORY -> CategoryPickerSheet(options, form.type, form.categoryId, onPick = { form.categoryId = it; choosing = null }, onDismiss = { choosing = null })
        PlanChoosing.PERSON -> ContactPicker(stringResource(if (form.type == TransactionType.INCOME) R.string.trx_payer else R.string.trx_payee), options.people, form.personId, options.names[form.personId],
            onPick = { form.personId = if (form.personId == it) null else it; choosing = null }, onNew = { choosing = PlanChoosing.NEW_PERSON }, onDismiss = { choosing = null }, tag = "pln-people", newTag = "pln-person-new")
        PlanChoosing.NEW_PERSON -> com.yourfinanceapp.app.ui.catalog.NewPerson(people, onCreated = { form.personId = it }, onClose = { choosing = null })
        PlanChoosing.DATE -> com.yourfinanceapp.app.ui.components.DayDialog(form.paymentDate, onPick = { form.payOn(it); choosing = null }, onDismiss = { choosing = null }, from = minOf(form.paymentDate, LocalDate.now()))
        PlanChoosing.RECURRENCE -> RecurrenceSheet(form.recurrence) { choosing = null }
        PlanChoosing.TIME -> if (canNotify(NotificationType.PLANNED_PAYMENTS)) TimeDialog(
            stringResource(R.string.pln_remind_at), form.remindAt ?: reminding.general, onPick = { form.remindAt = it; choosing = null }, onDismiss = { choosing = null },
            other = if (form.remindAt == null) null else stringResource(R.string.pln_remind_general) to { form.remindAt = null; choosing = null },
        )
        null -> Unit
    }
}

/** DEC-206, DEC-311: up to three reminders, "None" clears them; their time, and when the next one comes, as with an alarm. */
@Composable
private fun Reminders(form: PlannedForm, reminding: Reminding, onTime: () -> Unit) {
    val can = canNotify(NotificationType.PLANNED_PAYMENTS)
    var full by remember { mutableStateOf(false) }
    Text(stringResource(R.string.pln_reminders_hint), style = MaterialTheme.typography.bodySmall,
        color = if (full) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("pln-reminders-hint"))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        REMINDERS.forEach { r ->
            val on = if (r == "none") form.reminders.isEmpty() else r in form.reminders
            AppChip(stringResource(reminderLabel(r)), on, { full = !form.toggleReminder(r) }, Modifier.testTag("pln-reminder-$r"), enabled = can)
        }
    }
    if (form.reminders.isEmpty()) return
    val time = form.remindAt ?: reminding.general
    Pick(R.string.pln_remind_at, timeLabel(time) + if (form.remindAt == null) " · " + stringResource(R.string.pln_remind_at_general) else "", "act_clock", "pln-remind-at", enabled = can, onClick = onTime)
    when {
        !can -> Unit
        // BR-NOT-002: with the type off none of them comes, whatever this payment says.
        !reminding.on -> NotifyReason(stringResource(R.string.pln_reminders_off), stringResource(R.string.not_settings_title), reminding.onSettings, tag = "pln-reminders-off")
        else -> {
            val zone = ZoneId.systemDefault()
            val next = form.nextReminder(reminding.general, reminding.now(), zone)
            Text(
                if (next == null) stringResource(R.string.pln_reminders_passed) else stringResource(R.string.pln_next_reminder, momentLabel(next, reminding.now(), zone)),
                Modifier.testTag("pln-next-reminder"), style = MaterialTheme.typography.bodySmall,
                color = if (next == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A moment as an alarm says it: "today · 9:00 a. m.", or with its date from the day after tomorrow. */
@Composable
private fun momentLabel(at: Instant, now: Instant, zone: ZoneId): String {
    val moment = at.atZone(zone)
    val day = when (moment.toLocalDate()) {
        now.atZone(zone).toLocalDate() -> stringResource(R.string.moment_today)
        now.atZone(zone).toLocalDate().plusDays(1) -> stringResource(R.string.moment_tomorrow)
        else -> longDate(moment.toLocalDate().toString())
    }
    return "$day · ${timeLabel(moment.toLocalTime())}"
}

@Composable
private fun Pick(label: Int, value: String?, icon: String, tag: String, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.45f).clip(MaterialTheme.shapes.medium).clickable(enabled, onClick = onClick).padding(vertical = Spacing.s).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(Spacing.m))
        Column(Modifier.weight(1f)) {
            Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value ?: stringResource(R.string.entry_choose), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** UI-PLN-001: daily, weekly with its days, monthly by day or by weekday, yearly; and how it ends. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecurrenceSheet(r: RecurrenceDraft, onDone: () -> Unit) {
    var pickingUntil by rememberSaveable { mutableStateOf(false) }
    val keep = keepLanguage()
    FormSheet(onDone) {
        keep {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().testTag("recurrence"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.pln_repeats), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    listOf("day" to R.string.rec_daily, "week" to R.string.rec_weekly, "month" to R.string.rec_monthly, "year" to R.string.rec_yearly).forEach { (u, label) ->
                        AppChip(stringResource(label), r.unit == u, { r.unit = u }, Modifier.testTag("rec-" + mapOf("day" to "daily", "week" to "weekly", "month" to "monthly", "year" to "yearly").getValue(u)))
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.rec_every), style = MaterialTheme.typography.bodyLarge)
                    Stepper(r.every, 1..99, "rec-every") { r.every = it }
                    Text(pluralStringResource(unitPlural(r.unit), r.every), style = MaterialTheme.typography.bodyLarge)
                }
                when (r.unit) {
                    "week" -> Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        WEEK.forEach { d ->
                            val on = d in r.weekdays
                            Box(Modifier.size(40.dp).clip(CircleShape).background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                                .toggleable(on, role = Role.Checkbox) { if (on) { if (r.weekdays.size > 1) r.weekdays.remove(d) } else r.weekdays.add(d) }.testTag("rec-day-${d.name.lowercase()}"),
                                contentAlignment = Alignment.Center) {
                                Text(dayName(d, TextStyle.SHORT).uppercase().take(3), style = MaterialTheme.typography.labelSmall,
                                    color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    "month" -> Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { r.monthlyMode = "by_day" }.testTag("rec-mode-day")) {
                            RadioButton(r.monthlyMode == "by_day", { r.monthlyMode = "by_day" })
                            Text(stringResource(R.string.rec_every_day_of_month))
                            Stepper(r.monthDay, 1..31, "rec-month-day") { r.monthDay = it; r.monthlyMode = "by_day" }
                        }
                        if (r.warnsShortMonths) Text(stringResource(R.string.rec_short_months), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("rec-warning"))
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { r.monthlyMode = "by_ordinal_weekday" }.testTag("rec-mode-weekday")) {
                            RadioButton(r.monthlyMode == "by_ordinal_weekday", { r.monthlyMode = "by_ordinal_weekday" })
                            Text(stringResource(R.string.rec_every_weekday_of_month))
                        }
                        if (r.monthlyMode == "by_ordinal_weekday") {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                                listOf(R.string.rec_first, R.string.rec_second, R.string.rec_third, R.string.rec_fourth).forEachIndexed { i, label ->
                                    AppChip(stringResource(label), r.ordinal == i + 1, { r.ordinal = i + 1 }, Modifier.testTag("rec-ordinal-${i + 1}"))
                                }
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                                WEEK.forEach { d -> AppChip(dayName(d, TextStyle.FULL), r.weekday == d, { r.weekday = d }, Modifier.testTag("rec-weekday-${d.name.lowercase()}")) }
                            }
                        }
                    }
                }
                // Changing the number of an option chooses it, and "until" is chosen with its day: what is shown is what is saved.
                Text(stringResource(R.string.rec_ends), style = MaterialTheme.typography.labelLarge)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { r.end = "never" }.testTag("rec-end-never")) {
                    RadioButton(r.end == "never", { r.end = "never" }); Text(stringResource(R.string.rec_never))
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { pickingUntil = true }.testTag("rec-end-until")) {
                    RadioButton(r.end == "until_date", { pickingUntil = true })
                    Text(stringResource(R.string.rec_until) + (r.untilDate?.let { " " + longDate(it.toString()) } ?: ""))
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { r.end = "after_count" }.testTag("rec-end-count")) {
                    RadioButton(r.end == "after_count", { r.end = "after_count" })
                    Text(stringResource(R.string.rec_after))
                    Stepper(r.count, 1..99, "rec-count") { r.count = it; r.end = "after_count" }
                    Text(pluralStringResource(R.plurals.rec_events, r.count))
                }
                PrimaryButton(stringResource(R.string.action_save), onDone, Modifier.fillMaxWidth().testTag("rec-done"))
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
    if (pickingUntil) com.yourfinanceapp.app.ui.components.DayDialog(r.untilDate ?: LocalDate.now().plusMonths(12), onPick = { r.untilDate = it; r.end = "until_date"; pickingUntil = false }, onDismiss = { pickingUntil = false }, from = LocalDate.now().plusDays(1))
}

private val WEEK = listOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY, DayOfWeek.SATURDAY)

@Composable
private fun dayName(day: DayOfWeek, style: TextStyle): String = day.getDisplayName(style, LocalConfiguration.current.locales[0])

private fun unitPlural(unit: String): Int = when (unit) { "day" -> R.plurals.rec_days; "week" -> R.plurals.rec_weeks; "year" -> R.plurals.rec_years; else -> R.plurals.rec_months }

@Composable
private fun Stepper(value: Int, range: IntRange, tag: String, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton({ if (value > range.first) onChange(value - 1) }, Modifier.size(36.dp).testTag("$tag-less")) { Text("−", style = MaterialTheme.typography.titleMedium) }
        Text("$value", Modifier.width(32.dp).border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small).padding(vertical = Spacing.xs).testTag(tag),
            textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
        IconButton({ if (value < range.last) onChange(value + 1) }, Modifier.size(36.dp).testTag("$tag-more")) { Text("+", style = MaterialTheme.typography.titleMedium) }
    }
}

/** A short reading of the recurrence: "Every 2 weeks · Mon, Thu · 12 times". */
@Composable
fun recurrenceText(spec: RecurrenceSpec): String {
    val parts = mutableListOf(stringResource(R.string.rec_every) + " " + spec.every + " " + pluralStringResource(unitPlural(spec.unit), spec.every))
    if (spec.unit == "week") spec.weekdays?.let { mask -> parts += WEEK.filter { it in RecurrenceSpec.days(mask) }.map { dayName(it, TextStyle.SHORT) }.joinToString() }
    if (spec.unit == "month" && spec.monthlyMode == "by_day") spec.monthDay?.let { parts += stringResource(R.string.rec_day_n, it) }
    val n = spec.ordinal
    val w = spec.weekday
    if (spec.unit == "month" && spec.monthlyMode == "by_ordinal_weekday" && n != null && w != null) {
        val ordinal = listOf(R.string.rec_first, R.string.rec_second, R.string.rec_third, R.string.rec_fourth).getOrNull(n - 1)
        if (ordinal != null) parts += stringResource(ordinal) + " " + dayName(RecurrenceSpec.day(w), TextStyle.FULL)
    }
    when (spec.end) {
        "until_date" -> spec.untilDate?.let { parts += stringResource(R.string.rec_until) + " " + longDate(it.toString()) }
        "after_count" -> spec.count?.let { parts += "$it " + pluralStringResource(R.plurals.rec_events, it) }
    }
    return parts.joinToString(" · ")
}

// ---------------------------------------------------------------- routes

@Composable
fun PlannedListRoute(model: PlannedListViewModel = viewModel()) {
    val rows by model.rows.collectAsState()
    val query by model.query.collectAsState()
    val navigator = LocalNavigator.current
    PlannedListScreen(rows, query, { model.query.value = it }, onOpen = { navigator.open(Route.PlannedDetail(it)) }, onNew = { navigator.open(Route.EditPlanned()) })
}

/** Due ones and the next one can be confirmed or skipped; the rest are shown for planning. */
fun PlannedDetail.actionable(today: LocalDate): List<String> {
    val (later, due) = pending.partition { LocalDate.parse(it.dueDate).isAfter(today) }
    return due.map { it.id } + listOfNotNull(later.firstOrNull()?.id)
}

@Composable
fun PlannedDetailRoute(planId: String, occurrenceId: String? = null, skip: Boolean = false, model: PlannedDetailViewModel = viewModel()) {
    LaunchedEffect(planId) { model.watch(planId) }
    val detail by model.detail.collectAsState()
    val gone by model.gone.collectAsState()
    val navigator = LocalNavigator.current
    val notice = LocalNotice.current
    LaunchedEffect(gone) { if (gone) navigator.back() }
    var confirming by rememberSaveable { mutableStateOf<String?>(null) }
    var paying by remember { mutableStateOf<OccurrencePayment?>(null) }
    var skipping by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var prepaying by rememberSaveable { mutableStateOf(false) }
    var ahead by remember { mutableStateOf<PrepayRequest?>(null) }
    var changing by rememberSaveable { mutableStateOf(false) }
    var payingCard by rememberSaveable { mutableStateOf(false) }
    val show: (Outcome) -> Unit = { notice.show(it.text, it.error) }
    // BR-NOT-009: answered on its reminder, the question is already open; once, also after turning the phone.
    var answered by rememberSaveable { mutableStateOf(occurrenceId == null) }
    LaunchedEffect(detail != null) {
        val d = detail ?: return@LaunchedEffect
        if (answered) return@LaunchedEffect
        answered = true
        if (occurrenceId in d.actionable(LocalDate.now())) { if (skip) skipping = occurrenceId else confirming = occurrenceId }
        else if (d.pending.none { it.id == occurrenceId }) notice.show(R.string.pln_answered_already, true)
    }
    PlannedDetailScreen(detail, LocalDate.now(), PlannedDetailActions(
        onEdit = { navigator.open(Route.EditPlanned(planId)) },
        onDelete = { deleting = true },
        onConfirm = { confirming = it },
        onSkip = { skipping = it },
        onPrepay = {
            val refused = com.yourfinanceapp.rules.interest.Prepayment.check(detail?.installments().orEmpty(), 1, detail?.today ?: LocalDate.now()) as? RuleResult.Rejected
            if (refused == null) prepaying = true else notice.show(UserMessages.refusal(refused.violation.ruleId, refused.violation.detail), true)
        },
        onInstallments = { changing = true },
    ), shared = { SharedPlanRoute(planId, onSkip = { skipping = it }) })
    val asked = detail?.let { d -> d.pending.firstOrNull { it.id == confirming }?.let { d to it } }
    asked?.let { (d, occurrence) ->
        // The sheet stays under the question: declining it, or a refusal, loses nothing typed.
        val accept: (OccurrencePayment) -> Unit = { paying = it }
        val principal = occurrence.principalMinor
        if (d.payment.installmentPlanId != null && principal != null) PayInstallmentSheet(occurrence.id, principal, occurrence.interestMinor ?: 0, d.payment.currency, d.paying, accept, onDismiss = { confirming = null }, lastPayer = d.lastPayer, insuranceMinor = occurrence.insuranceMinor, onWholeCard = { confirming = null; payingCard = true }.takeIf { d.ofCard })
        else ConfirmOccurrenceSheet(occurrence.id, d.payment.amountMinor, d.payment.currency, d.accountCurrency, accept, onDismiss = { confirming = null }, type = TransactionType.fromCode(d.payment.type),
            plannedAccountId = d.payment.accountId, plannedMethod = PaymentMethod.fromCode(d.payment.paymentMethod), plannedCardId = d.payment.debitCardId, accounts = d.chargeable, destination = d.destination)
    }
    paying?.let { payment ->
        ConfirmDialog(stringResource(R.string.pln_confirm_title), stringResource(if (payment.payingAccountId == null) R.string.pln_confirm_body else R.string.pln_pay_body), stringResource(R.string.pln_confirm), stringResource(R.string.action_cancel),
            onConfirm = { paying = null; model.confirm(payment) { r -> if (!r.error) confirming = null; show(r) } }, onDismiss = { paying = null })
    }
    detail?.takeIf { prepaying && it.pending.isNotEmpty() }?.let { d -> PrepaySheet(d, onConfirm = { ahead = it }, onDismiss = { prepaying = false }) }
    ahead?.let { request ->
        ConfirmDialog(stringResource(R.string.pre_confirm_title), stringResource(R.string.pre_confirm_body), stringResource(R.string.pre_confirm), stringResource(R.string.action_cancel),
            onConfirm = { ahead = null; model.prepay(planId, request) { r -> if (!r.error) prepaying = false; show(r) } }, onDismiss = { ahead = null })
    }
    skipping?.let { id ->
        ConfirmDialog(stringResource(R.string.pln_skip_title), stringResource(R.string.pln_skip_body), stringResource(R.string.pln_skip), stringResource(R.string.action_cancel),
            onConfirm = { skipping = null; model.skip(id, show) }, onDismiss = { skipping = null })
    }
    if (changing) com.yourfinanceapp.app.ui.accounts.ChangeInstallmentsRoute(planId, onDone = { changing = false })
    detail?.takeIf { payingCard }?.let { d -> com.yourfinanceapp.app.ui.accounts.PayCardRoute(d.payment.accountId, onDone = { payingCard = false }) }
    if (deleting) {
        ConfirmDialog(stringResource(R.string.pln_delete_title), stringResource(R.string.pln_delete_body), stringResource(R.string.pln_delete), stringResource(R.string.action_cancel),
            onConfirm = { deleting = false; model.delete(planId, show) }, onDismiss = { deleting = false }, destructive = true)
    }
}

@Composable
fun EditPlannedRoute(planId: String?, model: EditPlannedViewModel = viewModel()) {
    val display = LocalDisplay.current
    val form = com.yourfinanceapp.app.ui.common.rememberForm(display.format) { PlannedForm(display.format) }
    com.yourfinanceapp.app.ui.common.FillOnce(planId) { model.fill(form, planId) }
    com.yourfinanceapp.app.ui.shell.GuardBack(form)
    val options by model.options.collectAsState()
    val navigator = LocalNavigator.current
    val notice = LocalNotice.current
    var confirming by remember { mutableStateOf<PlannedPaymentInput?>(null) }
    val editing = planId != null
    var members by remember { mutableStateOf(emptyList<PlanPerson>()) }
    LaunchedEffect(form.accountId, options) { members = model.members(form.accountId) }
    var receives by rememberSaveable { mutableStateOf(false) }
    val newAccount = com.yourfinanceapp.app.ui.accounts.rememberAccountMaker(options.accounts, options.loaded) { id -> if (receives) form.destinationId = id else form.accountId = id }
    val reminding by model.reminding.collectAsState()
    EditPlannedScreen(form, options, members = members, reminding = Reminding(reminding.enabled, LocalTime.parse(reminding.reminderTime), onSettings = { navigator.open(Route.NotificationSettings) }), onNewAccount = { receives = it; newAccount(null) }, onSave = {
        when (val input = form.input(options)) {
            is RuleResult.Rejected -> notice.show(UserMessages.refusal(input.violation.ruleId, input.violation.detail), true)
            is RuleResult.Ok -> model.check(input.value, editing) { refused -> if (refused != null) notice.show(refused.text, true) else confirming = input.value }
        }
    },
        tags = com.yourfinanceapp.app.ui.catalog.rememberTagMaker(), people = com.yourfinanceapp.app.ui.catalog.rememberPersonMaker(), cards = com.yourfinanceapp.app.ui.accounts.rememberDebitCardMaker(),
    )
    confirming?.let { input ->
        ConfirmDialog(stringResource(if (editing) R.string.acc_confirm_edit else R.string.pln_confirm_new), stringResource(if (editing) R.string.pln_edit_body else R.string.pln_new_body),
            stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { confirming = null; model.save(input, editing) { r -> notice.show(r.text, r.error); if (r.done) navigator.back() } }, onDismiss = { confirming = null })
    }
}
