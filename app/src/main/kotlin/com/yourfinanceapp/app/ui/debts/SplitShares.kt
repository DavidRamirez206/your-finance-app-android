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
class SplitSharesViewModel @Inject constructor(private val db: AppDatabase, private val groups: GroupUseCases) : ViewModel() {
    val pending: StateFlow<List<PendingShareRow>> = flow { emitAll(db.groups().observePendingShares(db.profile().myId())) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val accounts: StateFlow<List<AccountEntity>> = db.ledger().observeAccounts().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun accept(shareId: String, accountId: String, due: LocalDate, done: (Int, Boolean) -> Unit) = viewModelScope.launch {
        val answer = groups.acceptShare(shareId, accountId, due)
        done(shareMessage(R.string.share_accepted, answer), answer !is SocialAnswer.Done)
    }

    fun decline(shareId: String, done: (Int, Boolean) -> Unit) = viewModelScope.launch {
        val answer = groups.declineShare(shareId)
        done(shareMessage(R.string.share_declined, answer), answer !is SocialAnswer.Done)
    }
}

/** The shares to answer, above the debts; nothing when there are none. */
@Composable
fun PendingShares(model: SplitSharesViewModel = viewModel()) {
    val pending by model.pending.collectAsState()
    val accounts by model.accounts.collectAsState()
    val notice = LocalNotice.current
    var accepting by remember { mutableStateOf<PendingShareRow?>(null) }
    var declining by remember { mutableStateOf<PendingShareRow?>(null) }
    PendingSharesCard(pending, onAccept = { accepting = it }, onDecline = { declining = it })
    accepting?.let { share ->
        AcceptShareSheet(share, accounts, onAccept = { account, due ->
            accepting = null
            model.accept(share.shareId, account, due) { text, error -> notice.show(text, error) }
        }, onDismiss = { accepting = null })
    }
    declining?.let { share ->
        ConfirmDialog(stringResource(R.string.share_decline_confirm), stringResource(R.string.share_decline_body), stringResource(R.string.share_decline), stringResource(R.string.action_cancel),
            onConfirm = { declining = null; model.decline(share.shareId) { text, error -> notice.show(text, error) } }, onDismiss = { declining = null }, destructive = true)
    }
}

@Composable
fun PendingSharesCard(shares: List<PendingShareRow>, onAccept: (PendingShareRow) -> Unit, onDecline: (PendingShareRow) -> Unit) {
    if (shares.isEmpty()) return
    val display = LocalDisplay.current
    AppCard(Modifier.fillMaxWidth().testTag("pending-shares")) {
        Text(stringResource(R.string.shares_pending_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        shares.forEach { s ->
            Column(Modifier.fillMaxWidth().padding(top = Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                val who = s.payerName?.takeIf { it.isNotBlank() } ?: stringResource(R.string.a_friend)
                Text(stringResource(R.string.share_from, who, display.shown(s.amountMinor, s.currency ?: display.localCurrency)), style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
                    SecondaryButton(stringResource(R.string.share_decline), { onDecline(s) }, Modifier.weight(1f).testTag("share-decline-${s.shareId}"))
                    PrimaryButton(stringResource(R.string.share_accept), { onAccept(s) }, Modifier.weight(1f).testTag("share-accept-${s.shareId}"))
                }
            }
        }
    }
}

/** DEC-138: accepting asks for one of the user's accounts and the due date of the debt. */
@Composable
fun AcceptShareSheet(share: PendingShareRow, accounts: List<AccountEntity>, onAccept: (String, LocalDate) -> Unit, onDismiss: () -> Unit) {
    val keep = keepLanguage()
    var account by remember { mutableStateOf(accounts.firstOrNull()?.id) }
    var due by remember { mutableStateOf(LocalDate.now().plusDays(30)) }
    var choosing by remember { mutableStateOf<String?>(null) }
    FormSheet(onDismiss, dirty = false) {
        keep {
            Column(Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = Spacing.l).padding(bottom = Spacing.l).navigationBarsPadding().imePadding(), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.share_accept_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.share_accept_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SecondaryButton("${stringResource(R.string.trx_account)}: ${accounts.firstOrNull { it.id == account }?.name ?: "–"}", { choosing = "account" },
                    Modifier.fillMaxWidth().testTag("share-account"), icon = "nav_accounts")
                SecondaryButton("${stringResource(R.string.share_due)}: ${longDate(due.toString())}", { choosing = "due" }, Modifier.fillMaxWidth().testTag("share-due"), icon = "act_calendar")
                PrimaryButton(stringResource(R.string.share_accept), { account?.let { onAccept(it, due) } }, Modifier.fillMaxWidth().testTag("share-accept-save"), enabled = account != null)
            }
        }
    }
    when (choosing) {
        "account" -> SearchSheet(stringResource(R.string.trx_account), accounts.map { SheetRow(it.id, it.name, it.currency, "nav_accounts", selected = it.id == account) },
            onPick = { account = it; choosing = null }, onDismiss = { choosing = null }, tag = "share-accounts")
        "due" -> DueDateDialog(due, onPick = { due = it; choosing = null }, onDismiss = { choosing = null })
    }
}
