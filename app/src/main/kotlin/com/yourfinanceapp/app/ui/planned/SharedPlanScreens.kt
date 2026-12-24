package com.yourfinanceapp.app.ui.planned

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.categories.domain.CategoryUseCases
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.DataChanges
import com.yourfinanceapp.app.core.db.OccurrenceEntity
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.planned.domain.ShareStatus
import com.yourfinanceapp.app.planned.domain.SharedPlanUseCases
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.ui.common.Labels
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.AmountField
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.SearchSheet
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.SheetRow
import com.yourfinanceapp.app.ui.components.SwitchRow
import com.yourfinanceapp.app.ui.debts.parseMinor
import com.yourfinanceapp.app.ui.home.longDate
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.social.answerText
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.transactions.CategoryPickerSheet
import com.yourfinanceapp.app.ui.transactions.TransactionOptions
import com.yourfinanceapp.app.ui.transactions.loadTransactionOptions
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.planned.PlanSplit
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

/** One date of the plan and how each member stands on it (FR-PLN-011). */
data class SharedDate(val occurrence: OccurrenceEntity, val shares: List<ShareStatus>)

/** A shared fixed expense as its detail shows it (FR-PLN-009 to FR-PLN-011). */
data class SharedPlanState(
    val plan: PlannedPaymentEntity,
    val me: String,
    val owner: Boolean,
    val account: String,
    /** The user's own account their share leaves from; null until they choose it (DEC-144). */
    val source: AccountEntity? = null,
    /** The user's own accounts, to choose the source. */
    val sources: List<AccountEntity> = emptyList(),
    val needsCategory: Boolean = false,
    val proposedCategory: String? = null,
    val dates: List<SharedDate> = emptyList(),
)

private const val SHOWN_DATES = 12

/** What a member does in a shared fixed expense: always online (DEC-147). */
@HiltViewModel
class SharedPlanViewModel @Inject constructor(
    private val db: AppDatabase,
    private val plans: SharedPlanUseCases,
    private val names: DefaultCategoryNames,
    private val categories: CategoryUseCases,
) : ViewModel() {
    private val _state = MutableStateFlow<SharedPlanState?>(null)
    val state: StateFlow<SharedPlanState?> = _state.asStateFlow()
    private val _options = MutableStateFlow(TransactionOptions())
    val options: StateFlow<TransactionOptions> = _options.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val rates = DeviceRates(db)
    private var watching: Job? = null

    fun watch(planId: String) {
        if (watching != null) return
        watching = viewModelScope.launch {
            _options.value = guardedSuspend("shared plan options", TransactionOptions()) { loadTransactionOptions(db, names, categories) }
            DataChanges.observeShared(db).collectLatest { _state.value = guardedSuspend("shared plan", _state.value) { read(planId) } }
        }
    }

    private suspend fun read(planId: String): SharedPlanState? {
        val plan = db.sharedPlans().plan(planId) ?: return null
        val own = db.ledger().observeAccountsOnce().filter { it.ownerId == null && !it.disabled && it.id != plan.accountId && !com.yourfinanceapp.rules.ledger.AccountType.fromCode(it.type).isDebt }
        val source = db.sharedPlans().settings(planId)?.sourceAccountId
        val pending = db.plans().pending().filter { it.plannedPaymentId == planId }.take(SHOWN_DATES)
        return SharedPlanState(
            plan = plan, me = db.profile().myId(), owner = plans.canChange(planId), account = db.ledger().account(plan.accountId)?.name.orEmpty(),
            source = own.firstOrNull { it.id == source }, sources = own, needsCategory = plans.needsCategory(planId),
            proposedCategory = plans.proposedCategory(planId), dates = pending.map { SharedDate(it, plans.whoPaid(it.id)) },
        )
    }

    /** BR-PLN-010: what leaves the source account, in its currency, at the rate of today; null without a rate. */
    suspend fun propose(amountMinor: Long, from: String, to: String): Long? = rates.propose(amountMinor, from, to, LocalDate.now())

    fun accept(accountId: String, done: (Int, Boolean) -> Unit) = run(R.string.spl_source_saved, done) { plans.acceptShare(it, accountId) }
    fun confirmShare(occurrenceId: String, sourceAmountMinor: Long?, done: (Int, Boolean) -> Unit) = run(R.string.spl_share_done, done) { plans.confirmShare(occurrenceId, sourceAmountMinor) }
    fun pay(occurrenceId: String, categoryId: String?, amountMinor: Long?, done: (Int, Boolean) -> Unit) = run(R.string.spl_pay_done, done) { plans.pay(occurrenceId, categoryId, amountMinor) }

    private fun run(text: Int, done: (Int, Boolean) -> Unit, call: suspend (String) -> SocialAnswer<*>) {
        val plan = _state.value?.plan?.id ?: return
        // An action is on its way: a second touch sends nothing.
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            try {
                val answer = call(plan)
                done(answerText(text, answer), answer !is SocialAnswer.Done)
            } finally {
                _busy.value = false
            }
        }
    }
}

class SharedPlanActions(
    val onSource: () -> Unit = {},
    val onShare: (SharedDate, ShareStatus) -> Unit = { _, _ -> },
    val onPay: (SharedDate) -> Unit = {},
    val onSkip: (String) -> Unit = {},
)

/** The user's own share and the dates still to pay, with who transferred theirs. */
@Composable
fun SharedPlanCards(state: SharedPlanState?, today: LocalDate, busy: Boolean, actions: SharedPlanActions) {
    if (state == null) return
    val display = LocalDisplay.current
    val currency = state.plan.currency
    AppCard(Modifier.fillMaxWidth().testTag("shared-plan")) {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().testTag("shared-plan-busy"))
        Text(stringResource(R.string.spl_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.spl_switch_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (state.needsCategory) Text(stringResource(R.string.spl_needs_category), Modifier.testTag("shared-plan-category"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        Text(stringResource(R.string.spl_source), style = MaterialTheme.typography.labelLarge)
        Text(state.source?.name ?: stringResource(R.string.spl_source_none), Modifier.testTag("shared-plan-source"), style = MaterialTheme.typography.bodyMedium)
        SecondaryButton(stringResource(if (state.source == null) R.string.spl_source_choose else R.string.spl_source_change), actions.onSource, Modifier.fillMaxWidth().testTag("shared-plan-choose"), icon = "nav_accounts", enabled = !busy)
    }
    if (state.dates.isEmpty()) Text(stringResource(R.string.pln_no_next), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    // As any planned payment: the due dates and the next one can be acted on; the rest are shown for planning.
    val next = state.dates.firstOrNull { LocalDate.parse(it.occurrence.dueDate).isAfter(today) }?.occurrence?.id
    state.dates.forEach { date ->
        val due = LocalDate.parse(date.occurrence.dueDate)
        val open = !due.isAfter(today) || date.occurrence.id == next
        AppCard(Modifier.fillMaxWidth().testTag("shared-date-${date.occurrence.id}")) {
            Text(longDate(date.occurrence.dueDate), style = MaterialTheme.typography.titleMedium)
            if (due.isBefore(today)) Text(stringResource(R.string.pln_overdue), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            else if (due == today) Text(stringResource(R.string.pln_due_today), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            if (open) {
                date.shares.forEach { s ->
                    val name = s.name?.trim() ?: stringResource(R.string.ppl_former)
                    Row(Modifier.fillMaxWidth().testTag("share-${date.occurrence.id}-${s.userId}"), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(if (s.userId == state.me) stringResource(R.string.ppl_you, name) else name, style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(if (s.paid) R.string.spl_paid else R.string.spl_waiting), style = MaterialTheme.typography.bodySmall,
                                color = if (s.paid) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(display.shown(s.amountMinor, currency), style = MaterialTheme.typography.titleSmall)
                    }
                }
                date.shares.firstOrNull { it.userId == state.me && !it.paid }?.let { mine ->
                    PrimaryButton(stringResource(R.string.spl_share_confirm), { actions.onShare(date, mine) }, Modifier.fillMaxWidth().testTag("share-confirm-${date.occurrence.id}"), icon = "act_check", enabled = !busy)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s, Alignment.End)) {
                    // Skipping is only the owner's (BR-PLN-017); any member pays (DEC-126).
                    if (state.owner) QuietButton(stringResource(R.string.pln_skip), { actions.onSkip(date.occurrence.id) }, Modifier.testTag("shared-skip-${date.occurrence.id}"), enabled = !busy)
                    SecondaryButton(stringResource(R.string.spl_pay), { actions.onPay(date) }, Modifier.testTag("shared-pay-${date.occurrence.id}"), enabled = !busy)
                }
            }
        }
    }
}

/** The payment from the joint account: its amount and, for whoever is not the owner, a category of their own. */
@Composable
fun PaySharedSheet(state: SharedPlanState, options: TransactionOptions, onPay: (String?, Long) -> Unit, onDismiss: () -> Unit) {
    val format = LocalDisplay.current.format
    val initial = remember(state.plan.id) { format.format(state.plan.amountMinor).replace(format.thousands.toString(), "") }
    var amount by rememberSaveable { mutableStateOf(initial) }
    var category by rememberSaveable { mutableStateOf(state.proposedCategory) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val ownCategory = state.owner && !state.needsCategory
    val minor = parseMinor(format, amount)?.takeIf { it > 0 }
    val keep = keepLanguage()
    FormSheet(onDismiss, dirty = amount != initial || category != state.proposedCategory) {
        keep {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).padding(bottom = Spacing.l).navigationBarsPadding().imePadding().testTag("pay-shared"),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Text(stringResource(R.string.spl_pay_title), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.spl_pay_body, state.account), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                AmountField(amount, { amount = it }, "${stringResource(R.string.pln_amount)} (${state.plan.currency})", Modifier.fillMaxWidth().testTag("pay-shared-amount"))
                if (!ownCategory) SecondaryButton(
                    "${stringResource(R.string.trx_category)}: ${options.categories.firstOrNull { it.id == category }?.path ?: stringResource(R.string.entry_choose)}",
                    { choosing = true }, Modifier.fillMaxWidth().testTag("pay-shared-category"), icon = "cat_other_box",
                )
                PrimaryButton(stringResource(R.string.spl_pay), { minor?.let { onPay(if (ownCategory) null else category, it) } }, Modifier.fillMaxWidth().testTag("pay-shared-save"), icon = "act_check",
                    enabled = minor != null && (ownCategory || category != null))
            }
        }
    }
    if (choosing) CategoryPickerSheet(options, TransactionType.EXPENSE, category, onPick = { category = it; choosing = false }, onDismiss = { choosing = false })
}

/** The part of the form that splits the expense among the members of the joint account (FR-PLN-009, BR-PLN-015). */
@Composable
fun SplitPlanCard(form: PlannedForm, members: List<PlanPerson>, currency: String) {
    AppCard(Modifier.fillMaxWidth().testTag("pln-split-card")) {
        if (form.wasShared) {
            Text(stringResource(R.string.spl_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.spl_fixed_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else SwitchRow(stringResource(R.string.spl_switch), form.split != null, { form.split = if (it) PlanSplit.EQUAL else null }, Modifier.testTag("pln-split"), description = stringResource(R.string.spl_switch_hint))
        if (form.split == null) return@AppCard
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            AppChip(stringResource(R.string.spl_equal), form.split == PlanSplit.EQUAL, { form.split = PlanSplit.EQUAL }, Modifier.testTag("pln-split-equal"))
            AppChip(stringResource(R.string.spl_per_person), form.split == PlanSplit.PER_PERSON, { form.split = PlanSplit.PER_PERSON }, Modifier.testTag("pln-split-per-person"))
        }
        if (form.split == PlanSplit.PER_PERSON) {
            Text(stringResource(R.string.spl_per_person_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            members.forEach { m -> AmountField(form.perPerson[m.userId].orEmpty(), { form.perPerson[m.userId] = it }, "${m.name} ($currency)", Modifier.fillMaxWidth().testTag("pln-share-${m.userId}")) }
        }
    }
}

/** A member of the account a planned payment is charged to. */
data class PlanPerson(val userId: String, val name: String)

private class ShareDraft(val date: SharedDate, val amountMinor: Long, val source: AccountEntity, val proposed: Long?)

/** The shared part of a planned payment's detail, wired. */
@Composable
fun SharedPlanRoute(planId: String, onSkip: (String) -> Unit, model: SharedPlanViewModel = viewModel(key = "shared-plan-$planId")) {
    LaunchedEffect(planId) { model.watch(planId) }
    val state by model.state.collectAsState()
    val options by model.options.collectAsState()
    val busy by model.busy.collectAsState()
    val notice = LocalNotice.current
    val display = LocalDisplay.current
    val shown: (Int, Boolean) -> Unit = { text, error -> notice.show(text, error) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var accepting by rememberSaveable { mutableStateOf<String?>(null) }
    var asked by remember { mutableStateOf<Pair<SharedDate, Long>?>(null) }
    var share by remember { mutableStateOf<ShareDraft?>(null) }
    var paying by remember { mutableStateOf<SharedDate?>(null) }
    val s = state ?: return
    // Another currency: what leaves the account is proposed at the rate of today before asking.
    LaunchedEffect(asked) {
        val (date, amount) = asked ?: return@LaunchedEffect
        s.source?.let { from -> share = ShareDraft(date, amount, from, if (from.currency == s.plan.currency) null else model.propose(amount, s.plan.currency, from.currency)) }
        asked = null
    }
    val choose = { if (s.sources.isEmpty()) notice.show(R.string.spl_source_empty, true) else choosing = true }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.l)) {
        SharedPlanCards(s, LocalDate.now(), busy, SharedPlanActions(
            onSource = { choose() },
            onShare = { date, mine -> if (s.source == null) choose() else asked = date to mine.amountMinor },
            onPay = { paying = it }, onSkip = onSkip,
        ))
    }
    if (choosing) SearchSheet(stringResource(R.string.spl_source_choose), s.sources.map { SheetRow(it.id, it.name, it.currency, Labels.accountIcon(it.type), selected = it.id == s.source?.id) },
        onPick = { choosing = false; accepting = it }, onDismiss = { choosing = false }, tag = "shared-source")
    accepting?.let { id ->
        ConfirmDialog(stringResource(R.string.spl_source_confirm), stringResource(R.string.spl_source_confirm_body), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { accepting = null; model.accept(id, shown) }, onDismiss = { accepting = null })
    }
    share?.let { d ->
        if (d.source.currency == s.plan.currency) ConfirmDialog(
            stringResource(R.string.spl_share_title), stringResource(R.string.spl_share_body, display.shown(d.amountMinor, s.plan.currency), d.source.name, s.account),
            stringResource(R.string.spl_share_confirm), stringResource(R.string.action_cancel),
            onConfirm = { share = null; model.confirmShare(d.date.occurrence.id, null, shown) }, onDismiss = { share = null },
        ) else SourceAmountSheet(d.source, d.proposed, stringResource(R.string.spl_share_body, display.shown(d.amountMinor, s.plan.currency), d.source.name, s.account),
            onSave = { minor -> share = null; model.confirmShare(d.date.occurrence.id, minor, shown) }, onDismiss = { share = null })
    }
    paying?.let { date ->
        PaySharedSheet(s, options, onPay = { category, minor -> paying = null; model.pay(date.occurrence.id, category, minor.takeIf { it != s.plan.amountMinor }, shown) }, onDismiss = { paying = null })
    }
}

/** BR-PLN-010: the amount that leaves an account in another currency, proposed at the rate of the day. */
@Composable
private fun SourceAmountSheet(source: AccountEntity, proposedMinor: Long?, body: String, onSave: (Long) -> Unit, onDismiss: () -> Unit) {
    val format = LocalDisplay.current.format
    val initial = proposedMinor?.let { format.format(it).replace(format.thousands.toString(), "") }.orEmpty()
    var amount by rememberSaveable { mutableStateOf(initial) }
    val minor = parseMinor(format, amount)?.takeIf { it > 0 }
    val keep = keepLanguage()
    FormSheet(onDismiss, dirty = amount != initial) {
        keep {
            Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.l).padding(bottom = Spacing.l).navigationBarsPadding().imePadding().testTag("share-amount-sheet"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.spl_share_title), style = MaterialTheme.typography.titleLarge)
                Text(body, style = MaterialTheme.typography.bodyMedium)
                AmountField(amount, { amount = it }, "${stringResource(R.string.spl_share_amount, source.name)} (${source.currency})", Modifier.fillMaxWidth().testTag("share-source-amount"))
                PrimaryButton(stringResource(R.string.spl_share_confirm), { minor?.let(onSave) }, Modifier.fillMaxWidth().testTag("share-source-save"), icon = "act_check", enabled = minor != null)
            }
        }
    }
}
