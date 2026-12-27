package com.yourfinanceapp.app.ui.debts

import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.verticalScroll
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.yourfinanceapp.app.ui.transactions.CategoryPickerSheet
import com.yourfinanceapp.app.ui.transactions.TransactionOptions
import com.yourfinanceapp.app.ui.transactions.loadTransactionOptions
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.PendingShareRow
import com.yourfinanceapp.app.groups.domain.GroupUseCases
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.SearchSheet
import com.yourfinanceapp.app.ui.home.longDate
import com.yourfinanceapp.app.ui.components.SheetRow
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What the user reads after answering a share, or why it failed (BR-XCT-017). */
@StringRes
fun shareMessage(@StringRes done: Int, answer: SocialAnswer<*>): Int = when (answer) {
    is SocialAnswer.Done -> done
    is SocialAnswer.Refused -> UserMessages.refusal(answer.ruleId, answer.reason)
    SocialAnswer.Offline -> UserMessages.offline
    SocialAnswer.NoConnection -> UserMessages.noAnswer
}

/** FR-GRP-006, DEC-209: the shares of split expenses that wait for the user's answer. */
@HiltViewModel
class SplitSharesViewModel @Inject constructor(
    private val db: AppDatabase,
    private val groups: GroupUseCases,
    names: com.yourfinanceapp.app.categories.domain.DefaultCategoryNames,
    categories: com.yourfinanceapp.app.categories.domain.CategoryUseCases,
) : ViewModel() {
    /** BR-GRP-006: the categories the share can be an expense of. */
    val options: StateFlow<TransactionOptions> = flow { emit(loadTransactionOptions(db, names, categories)) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TransactionOptions())

    val pending: StateFlow<List<PendingShareRow>> = flow { emitAll(db.groups().observePendingShares(db.profile().myId())) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val accounts: StateFlow<List<AccountEntity>> = db.ledger().observeAccounts()
        // The debt is the user's alone: it is paid from an account of their own, open and not joint.
        .map { all -> all.filter { it.ownerId == null && !it.disabled && !db.sharing().isJoint(it.id) && !com.yourfinanceapp.rules.ledger.AccountType.fromCode(it.type).isDebt } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** An answer is on its way: the buttons wait, so a second touch sends nothing. */
    val busy = kotlinx.coroutines.flow.MutableStateFlow(false)

    fun accept(shareId: String, accountId: String, due: LocalDate, categoryId: String?, done: (Int, Boolean) -> Unit) =
        answer(R.string.share_accepted, done) { groups.acceptShare(shareId, accountId, due, categoryId) }

    fun decline(shareId: String, done: (Int, Boolean) -> Unit) = answer(R.string.share_declined, done) { groups.declineShare(shareId) }

    private fun answer(ok: Int, done: (Int, Boolean) -> Unit, call: suspend () -> SocialAnswer<*>) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                val answer = call()
                done(shareMessage(ok, answer), answer !is SocialAnswer.Done)
            } finally { busy.value = false }
        }
    }
}

/** The shares to answer, above the debts; nothing when there are none. */
@Composable
fun PendingShares(model: SplitSharesViewModel = viewModel()) {
    val pending by model.pending.collectAsState()
    val accounts by model.accounts.collectAsState()
    val options by model.options.collectAsState()
    val notice = LocalNotice.current
    var accepting by remember { mutableStateOf<PendingShareRow?>(null) }
    var declining by remember { mutableStateOf<PendingShareRow?>(null) }
    var needAccount by remember { mutableStateOf(false) }
    val navigator = com.yourfinanceapp.app.ui.common.LocalNavigator.current
    val busy by model.busy.collectAsState()
    // DEC-209: the debt of a share is paid from one of the user's accounts; without one, creating it is offered.
    PendingSharesCard(pending, onAccept = { if (accounts.isEmpty()) needAccount = true else accepting = it }, onDecline = { declining = it }, enabled = !busy)
    if (needAccount) NeedAccountDialog(onCreate = { needAccount = false; navigator.open(com.yourfinanceapp.app.ui.shell.Route.EditAccount()) }, onDismiss = { needAccount = false })
    accepting?.let { share ->
        AcceptShareSheet(share, accounts, options, onAccept = { account, due, category ->
            accepting = null
            model.accept(share.shareId, account, due, category) { text, error -> notice.show(text, error) }
        }, onDismiss = { accepting = null })
    }
    declining?.let { share ->
        ConfirmDialog(stringResource(R.string.share_decline_confirm), stringResource(R.string.share_decline_body), stringResource(R.string.share_decline), stringResource(R.string.action_cancel),
            onConfirm = { declining = null; model.decline(share.shareId) { text, error -> notice.show(text, error) } }, onDismiss = { declining = null }, destructive = true)
    }
}

@Composable
fun PendingSharesCard(shares: List<PendingShareRow>, onAccept: (PendingShareRow) -> Unit, onDecline: (PendingShareRow) -> Unit, enabled: Boolean = true) {
    if (shares.isEmpty()) return
    val display = LocalDisplay.current
    AppCard(Modifier.fillMaxWidth().testTag("pending-shares")) {
        Text(stringResource(R.string.shares_pending_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        shares.forEach { s ->
            Column(Modifier.fillMaxWidth().padding(top = Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                val who = s.payerName?.takeIf { it.isNotBlank() } ?: stringResource(R.string.a_friend)
                Text(stringResource(R.string.share_from, who, display.shown(s.amountMinor, s.currency ?: display.localCurrency)), style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
                    SecondaryButton(stringResource(R.string.share_decline), { onDecline(s) }, Modifier.weight(1f).testTag("share-decline-${s.shareId}"), enabled = enabled)
                    PrimaryButton(stringResource(R.string.share_accept), { onAccept(s) }, Modifier.weight(1f).testTag("share-accept-${s.shareId}"), enabled = enabled)
                }
            }
        }
    }
}

/** DEC-138, BR-GRP-006: accepting asks what the share was for, one of the user's accounts and the due date of the debt. */
@Composable
fun AcceptShareSheet(share: PendingShareRow, accounts: List<AccountEntity>, options: TransactionOptions, onAccept: (String, LocalDate, String) -> Unit, onDismiss: () -> Unit) {
    val keep = keepLanguage()
    var account by remember { mutableStateOf(accounts.firstOrNull()?.id) }
    var due by remember { mutableStateOf(LocalDate.now().plusDays(30)) }
    var category by remember { mutableStateOf<String?>(null) }
    var choosing by remember { mutableStateOf<String?>(null) }
    FormSheet(onDismiss, dirty = false) {
        keep {
            Column(Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = Spacing.l).padding(bottom = Spacing.l).navigationBarsPadding().imePadding(), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.share_accept_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.share_accept_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SecondaryButton("${stringResource(R.string.share_category)}: ${options.categories.firstOrNull { it.id == category }?.path ?: stringResource(R.string.entry_choose)}", { choosing = "category" },
                    Modifier.fillMaxWidth().testTag("share-category"), icon = options.categories.firstOrNull { it.id == category }?.icon ?: "nav_spending")
                Text(stringResource(R.string.share_counts_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SecondaryButton("${stringResource(R.string.trx_account)}: ${accounts.firstOrNull { it.id == account }?.name ?: "–"}", { choosing = "account" },
                    Modifier.fillMaxWidth().testTag("share-account"), icon = "nav_accounts")
                SecondaryButton("${stringResource(R.string.share_due)}: ${longDate(due.toString())}", { choosing = "due" }, Modifier.fillMaxWidth().testTag("share-due"), icon = "act_calendar")
                PrimaryButton(stringResource(R.string.share_accept), { val a = account; val c = category; if (a != null && c != null) onAccept(a, due, c) }, Modifier.fillMaxWidth().testTag("share-accept-save"), enabled = account != null && category != null)
            }
        }
    }
    when (choosing) {
        "category" -> CategoryPickerSheet(options, TransactionType.EXPENSE, category, onPick = { category = it; choosing = null }, onDismiss = { choosing = null })
        "account" -> SearchSheet(stringResource(R.string.trx_account), accounts.map { SheetRow(it.id, it.name, it.currency, "nav_accounts", selected = it.id == account) },
            onPick = { account = it; choosing = null }, onDismiss = { choosing = null }, tag = "share-accounts")
        "due" -> DueDateDialog(due, onPick = { due = it; choosing = null }, onDismiss = { choosing = null })
    }
}

/** DEC-209: the debt of a share is paid from one of the user's accounts; without one, creating it is offered. */
@Composable
fun NeedAccountDialog(onCreate: () -> Unit, onDismiss: () -> Unit) =
    ConfirmDialog(stringResource(R.string.share_need_account_title), stringResource(R.string.share_need_account_body), stringResource(R.string.acc_new_title),
        stringResource(R.string.action_cancel), onConfirm = onCreate, onDismiss = onDismiss)
