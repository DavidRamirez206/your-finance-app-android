package com.yourfinanceapp.app.ui.debts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.transactions.AccountOption
import com.yourfinanceapp.app.ui.transactions.loadAccountOptions
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.DataChanges
import com.yourfinanceapp.app.core.db.DebtEntity
import com.yourfinanceapp.app.core.db.DebtLinkEntity
import com.yourfinanceapp.app.core.db.DebtLinkEventEntity
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.debts.domain.LinkedDebtUseCases
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.DayDialog
import com.yourfinanceapp.app.ui.components.AmountField
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.currencies.ExchangeNote
import com.yourfinanceapp.app.ui.currencies.rememberExchange
import com.yourfinanceapp.app.ui.home.longDate
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.social.answerText
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.RuleResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

/** A linked debt as one of its two people sees it (BR-DBT-012 to BR-DBT-014). */
data class LinkedDebt(
    val link: DebtLinkEntity,
    val me: String,
    /** The other person's name; null when nothing on the device names them any more. */
    val other: String?,
    /** The user's own side; null for the borrower until they accept. */
    val debt: DebtEntity?,
    val events: List<DebtLinkEventEntity>,
) {
    val lender: Boolean get() = link.lenderId == me
    /** FR-DBT-011: a debt lent to the user, waiting for their answer. */
    val offered: Boolean get() = !lender && link.state == "pending"

    /** A repayment or a proposal waits for whoever did not make it (BR-DBT-013, BR-DBT-014). */
    fun mine(e: DebtLinkEventEntity): Boolean = e.state == "pending" && e.authorId != me
}

data class LinkedDebtsState(val debts: List<LinkedDebt> = emptyList(), val accounts: List<AccountOption> = emptyList())

/** Reads the linked debts, and the user's own accounts their money can enter. */
suspend fun linkedDebtsOf(db: AppDatabase): LinkedDebtsState {
    val me = db.profile().myId()
    val friends = db.social().friends()
    val debts = db.links().observeLinks().first().map { l ->
        val debt = (if (l.lenderId == me) l.lenderDebtId else l.borrowerDebtId)?.let { db.debts().debt(it) }
        val otherId = if (l.lenderId == me) l.borrowerId else l.lenderId
        val name = friends.firstOrNull { it.userId == otherId }?.let { "${it.firstName} ${it.lastName}" }
            ?: debt?.let { db.counterparties().counterparty(it.counterpartyId) }?.let { "${it.firstName} ${it.lastName}" }
        LinkedDebt(l, me, name?.trim(), debt, db.links().observeEvents(l.id).first())
    }
    return LinkedDebtsState(debts, loadAccountOptions(db).filter { it.mine && !it.joint && !it.type.isDebt })
}

/** Every step between the two people of a linked debt goes online (BR-DBT-014). */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class LinkedDebtsViewModel @Inject constructor(private val db: AppDatabase, private val linked: LinkedDebtUseCases) : ViewModel() {
    val state: StateFlow<LinkedDebtsState> = DataChanges.observeShared(db).mapLatest { guardedSuspend("linked debts", LinkedDebtsState()) { linkedDebtsOf(db) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LinkedDebtsState())
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    fun accept(linkId: String, accountId: String, accountMinor: Long?, done: (Int, Boolean) -> Unit) = run(R.string.lnk_done_accept, done) { linked.accept(linkId, accountId, accountMinor) }
    fun decline(linkId: String, done: (Int, Boolean) -> Unit) = run(R.string.lnk_done_decline, done) { linked.decline(linkId) }
    fun receive(eventId: String, accountId: String, accountMinor: Long?, done: (Int, Boolean) -> Unit) = run(R.string.lnk_done_receive, done) { linked.confirmRepayment(eventId, accountId, accountMinor) }
    fun reject(eventId: String, done: (Int, Boolean) -> Unit) = run(R.string.lnk_done_reject, done) { linked.rejectRepayment(eventId) }
    fun answer(eventId: String, accept: Boolean, done: (Int, Boolean) -> Unit) = run(if (accept) R.string.lnk_done_change else R.string.lnk_done_change_no, done) { linked.answerChange(eventId, accept) }
    fun adjust(linkId: String, deltaMinor: Long, done: (Int, Boolean) -> Unit) = run(R.string.lnk_done_propose, done) { linked.proposeAdjustment(linkId, deltaMinor) }
    fun moveDue(linkId: String, date: LocalDate, done: (Int, Boolean) -> Unit) = run(R.string.lnk_done_propose, done) { linked.proposeDueDate(linkId, date) }

    private fun run(text: Int, done: (Int, Boolean) -> Unit, call: suspend () -> SocialAnswer<*>) {
        // An action is on its way: a second touch sends nothing.
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            try {
                val answer = call()
                done(answerText(text, answer), answer !is SocialAnswer.Done)
            } finally {
                _busy.value = false
            }
        }
    }
}

/** What the user is asked about a linked debt. */
class LinkedActions(
    val onAccept: (LinkedDebt) -> Unit = {},
    val onDecline: (LinkedDebt) -> Unit = {},
    val onReceive: (LinkedDebt, DebtLinkEventEntity) -> Unit = { _, _ -> },
    val onReject: (DebtLinkEventEntity) -> Unit = {},
    val onChange: (DebtLinkEventEntity, Boolean) -> Unit = { _, _ -> },
    val onAdjust: (LinkedDebt) -> Unit = {},
    val onDue: (LinkedDebt) -> Unit = {},
)

/** FR-DBT-011 to FR-DBT-013: everything waiting for the user's answer, above the debts. Absent with nothing to answer. */
@Composable
fun LinkedInbox(debts: List<LinkedDebt>, busy: Boolean, actions: LinkedActions) {
    val waiting = debts.filter { d -> d.offered || d.events.any(d::mine) }
    if (waiting.isEmpty()) return
    val display = LocalDisplay.current
    AppCard(Modifier.fillMaxWidth().testTag("linked-inbox")) {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(stringResource(R.string.lnk_offers), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        waiting.forEach { d ->
            if (d.offered) Column(Modifier.fillMaxWidth().testTag("linked-offer-${d.link.id}")) {
                Text(stringResource(R.string.lnk_offer, d.other ?: stringResource(R.string.ppl_former), display.shown(d.link.amountMinor, d.link.currency)), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.dbt_due, longDate(d.link.dueDate)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Answers(d.link.id, R.string.lnk_accept, R.string.lnk_decline, busy, { actions.onAccept(d) }, { actions.onDecline(d) })
            }
            d.events.filter(d::mine).forEach { EventLine(d, it, busy, actions) }
        }
    }
}

@Composable
private fun Answers(id: String, yes: Int, no: Int, busy: Boolean, onYes: () -> Unit, onNo: () -> Unit) =
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        SecondaryButton(stringResource(no), onNo, Modifier.weight(1f).testTag("linked-no-$id"), enabled = !busy)
        PrimaryButton(stringResource(yes), onYes, Modifier.weight(1f).testTag("linked-yes-$id"), enabled = !busy)
    }

/** A repayment, an adjustment or a due date, its state, and the answer when it is the user's to give. */
@Composable
private fun EventLine(d: LinkedDebt, e: DebtLinkEventEntity, busy: Boolean, actions: LinkedActions) {
    val display = LocalDisplay.current
    val amount = display.shown(e.amountMinor ?: 0, d.link.currency)
    val what = when (e.kind) {
        "repayment" -> {
            val other = d.other ?: stringResource(R.string.ppl_former)
            when {
                e.authorId == d.me -> if (d.lender) stringResource(R.string.lnk_collected_you, other, amount) else stringResource(R.string.lnk_repaid_you, amount)
                d.lender -> stringResource(R.string.lnk_repaid, other, amount)
                else -> stringResource(R.string.lnk_collected, other, amount)
            }
        }
        "adjustment" -> stringResource(R.string.lnk_adjust_text, amount)
        else -> stringResource(R.string.lnk_due_text, longDate(e.dueDate.orEmpty()))
    }
    val state = when (e.state) {
        "confirmed" -> if (d.lender) R.string.lnk_state_confirmed else R.string.lnk_state_paid; "accepted" -> R.string.lnk_state_accepted
        "rejected", "declined" -> R.string.lnk_state_declined; else -> R.string.lnk_state_pending
    }
    Column(Modifier.fillMaxWidth().padding(vertical = Spacing.xs).testTag("linked-event-${e.id}")) {
        Text(what, style = MaterialTheme.typography.bodyLarge)
        Text(stringResource(state), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (d.mine(e)) {
            if (e.kind == "repayment") Answers(e.id, if (d.lender) R.string.lnk_received else R.string.lnk_paid, if (d.lender) R.string.lnk_not_received else R.string.lnk_not_paid, busy, { actions.onReceive(d, e) }, { actions.onReject(e) })
            else Answers(e.id, R.string.lnk_accept, R.string.lnk_decline, busy, { actions.onChange(e, true) }, { actions.onChange(e, false) })
        }
    }
}

/** The shared side of one debt: whose it is, what each proposed or repaid, and proposing a change. */
@Composable
fun LinkedDebtCard(d: LinkedDebt, busy: Boolean, actions: LinkedActions) {
    AppCard(Modifier.fillMaxWidth().testTag("linked-debt")) {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(stringResource(R.string.lnk_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(if (d.link.state == "pending") stringResource(R.string.lnk_waiting, d.other ?: stringResource(R.string.ppl_former)) else stringResource(R.string.lnk_hint),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        d.events.sortedByDescending { it.createdAt }.forEach { EventLine(d, it, busy, actions) }
        // DEC-142: only an accepted, active debt changes, and only when both agree.
        if (d.link.state == "accepted" && d.debt?.status == "active") {
            SecondaryButton(stringResource(R.string.lnk_propose_amount), { actions.onAdjust(d) }, Modifier.fillMaxWidth().testTag("linked-adjust"), icon = "act_edit", enabled = !busy)
            SecondaryButton(stringResource(R.string.lnk_propose_due), { actions.onDue(d) }, Modifier.fillMaxWidth().testTag("linked-due"), icon = "act_calendar", enabled = !busy)
        }
    }
}

/** Where the money of an accepted debt or a confirmed repayment enters, or [leaves]; in an account of another currency, what it is there (DEC-227). */
@Composable
fun MoneyInSheet(title: String, amountMinor: Long, currency: String, accounts: List<AccountOption>, onSave: (String, Long?) -> Unit, onDismiss: () -> Unit, leaves: Boolean = false) {
    val display = LocalDisplay.current
    var accountId by rememberSaveable { mutableStateOf(accounts.firstOrNull { it.currency == currency }?.id) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val account = accounts.firstOrNull { it.id == accountId }
    val exchange = rememberExchange(currency, account?.currency)
    val enters = exchange?.record(amountMinor)
    val keep = keepLanguage()
    FormSheet(onDismiss, holds = listOf(accountId)) {
        keep {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).padding(bottom = Spacing.l).navigationBarsPadding().imePadding().testTag("money-in"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Text(display.shown(amountMinor, currency), style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(if (leaves) R.string.lnk_pay_hint else R.string.lnk_accept_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SecondaryButton("${stringResource(if (leaves) R.string.lnk_from else R.string.lnk_into)}: ${account?.name ?: stringResource(R.string.entry_choose)}", { choosing = true }, Modifier.fillMaxWidth().testTag("money-in-account"), icon = "nav_accounts")
                ExchangeNote(exchange, amountMinor, R.string.cur_in_account, tag = "money-in-converted")
                PrimaryButton(stringResource(R.string.action_save), { account?.let { onSave(it.id, (enters as? RuleResult.Ok)?.value) } }, Modifier.fillMaxWidth().testTag("money-in-save"), icon = "act_check",
                    enabled = account != null && enters !is RuleResult.Rejected)
            }
        }
    }
    if (choosing) com.yourfinanceapp.app.ui.transactions.AccountPicker(stringResource(R.string.trx_account), accounts, accountId,
        onPick = { accountId = it; choosing = false }, onDismiss = { choosing = false }, tag = "money-in-accounts")
}

/** DEC-142: how much more or less is owed; it applies once the other person accepts. */
@Composable
fun AdjustSheet(currency: String, onSave: (Long) -> Unit, onDismiss: () -> Unit) {
    val format = LocalDisplay.current.format
    var amount by rememberSaveable { mutableStateOf("") }
    var more by rememberSaveable { mutableStateOf(true) }
    val typed = parseMinor(format, amount)?.takeIf { it > 0 }
    val keep = keepLanguage()
    FormSheet(onDismiss, holds = listOf(amount, more)) {
        keep {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).padding(bottom = Spacing.l).navigationBarsPadding().imePadding().testTag("adjust-sheet"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.lnk_propose_amount), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.lnk_propose_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    AppChip(stringResource(R.string.lnk_more), more, { more = true }, Modifier.testTag("adjust-more"))
                    AppChip(stringResource(R.string.lnk_less), !more, { more = false }, Modifier.testTag("adjust-less"))
                }
                AmountField(amount, { amount = it }, "${stringResource(R.string.pln_amount)} ($currency)", Modifier.fillMaxWidth().testTag("adjust-amount"))
                PrimaryButton(stringResource(R.string.lnk_propose), { typed?.let { onSave(if (more) it else -it) } }, Modifier.fillMaxWidth().testTag("adjust-save"), icon = "act_check", enabled = typed != null)
            }
        }
    }
}

private class Ask(val title: Int, val body: Int, val button: Int, val destructive: Boolean, val run: () -> Unit)

/** The linked debts, wired: the inbox above the list, or the card of [debtId]. */
@Composable
fun LinkedDebtsRoute(debtId: String? = null, model: LinkedDebtsViewModel = viewModel()) {
    val state by model.state.collectAsState()
    val busy by model.busy.collectAsState()
    val notice = LocalNotice.current
    val context = LocalContext.current
    val shown: (Int, Boolean) -> Unit = { text, error -> notice.show(text, error) }
    // The sheet stays under the question: declining it, or a refusal, loses nothing chosen or typed.
    fun closing(close: () -> Unit): (Int, Boolean) -> Unit = { text, error -> shown(text, error); if (!error) close() }
    var ask by remember { mutableStateOf<Ask?>(null) }
    // By id: what is open is still there when Android recreates the screen, while its debt is.
    var acceptingId by rememberSaveable { mutableStateOf<String?>(null) }
    var receivingId by rememberSaveable { mutableStateOf<String?>(null) }
    var adjustingId by rememberSaveable { mutableStateOf<String?>(null) }
    var movingId by rememberSaveable { mutableStateOf<String?>(null) }
    fun linked(id: String?) = state.debts.firstOrNull { it.link.id == id }
    val receiving = state.debts.firstNotNullOfOrNull { d -> d.events.firstOrNull { it.id == receivingId }?.let { d to it } }
    val actions = LinkedActions(
        onAccept = { if (state.accounts.isEmpty()) notice.show(R.string.spl_source_empty, true) else acceptingId = it.link.id },
        onDecline = { d -> ask = Ask(R.string.lnk_decline_confirm, R.string.lnk_decline_body, R.string.lnk_decline, true) { model.decline(d.link.id, shown) } },
        onReceive = { d, e -> if (state.accounts.isEmpty()) notice.show(R.string.spl_source_empty, true) else receivingId = e.id },
        onReject = { e -> ask = Ask(R.string.lnk_reject_confirm, R.string.lnk_reject_body, R.string.lnk_not_received, true) { model.reject(e.id, shown) } },
        onChange = { e, yes ->
            ask = if (yes) Ask(R.string.lnk_change_accept, R.string.lnk_change_accept_body, R.string.lnk_accept, false) { model.answer(e.id, true, shown) }
            else Ask(R.string.lnk_change_decline, R.string.lnk_change_decline_body, R.string.lnk_decline, true) { model.answer(e.id, false, shown) }
        },
        onAdjust = { adjustingId = it.link.id }, onDue = { movingId = it.link.id },
    )
    if (debtId == null) LinkedInbox(state.debts, busy, actions)
    else state.debts.firstOrNull { it.debt?.id == debtId }?.let { LinkedDebtCard(it, busy, actions) }
    linked(acceptingId)?.let { d ->
        MoneyInSheet(context.getString(R.string.lnk_accept_title), d.link.amountMinor, d.link.currency, state.accounts, onSave = { account, minor ->
            ask = Ask(R.string.lnk_accept_confirm, R.string.lnk_accept_confirm_body, R.string.lnk_accept, false) { model.accept(d.link.id, account, minor, closing { acceptingId = null }) }
        }, onDismiss = { acceptingId = null })
    }
    receiving?.let { (d, e) ->
        MoneyInSheet(context.getString(if (d.lender) R.string.lnk_receive_title else R.string.lnk_pay_title), e.amountMinor ?: 0, d.link.currency, state.accounts, onSave = { account, minor ->
            ask = Ask(R.string.lnk_receive_confirm, if (d.lender) R.string.lnk_receive_confirm_body else R.string.lnk_pay_confirm_body, if (d.lender) R.string.lnk_received else R.string.lnk_paid, false) {
                model.receive(e.id, account, minor, closing { receivingId = null })
            }
        }, onDismiss = { receivingId = null }, leaves = !d.lender)
    }
    linked(adjustingId)?.let { d ->
        AdjustSheet(d.link.currency, onSave = { delta ->
            ask = Ask(R.string.lnk_propose_confirm, R.string.lnk_propose_hint, R.string.lnk_propose, false) { model.adjust(d.link.id, delta, closing { adjustingId = null }) }
        }, onDismiss = { adjustingId = null })
    }
    linked(movingId)?.let { d ->
        // BR-DBT-005: later than the one it has.
        val earliest = LocalDate.parse(d.debt?.dueDate ?: d.link.dueDate).plusDays(1)
        DayDialog(earliest, from = earliest, onPick = { date ->
            movingId = null; ask = Ask(R.string.lnk_propose_confirm, R.string.lnk_propose_hint, R.string.lnk_propose, false) { model.moveDue(d.link.id, date, shown) }
        }, onDismiss = { movingId = null })
    }
    ask?.let { a ->
        ConfirmDialog(stringResource(a.title), stringResource(a.body), stringResource(a.button), stringResource(R.string.action_cancel), onConfirm = { ask = null; a.run() }, onDismiss = { ask = null }, destructive = a.destructive)
    }
}
