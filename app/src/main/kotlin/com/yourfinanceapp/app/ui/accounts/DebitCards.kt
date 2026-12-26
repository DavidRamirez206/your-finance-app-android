package com.yourfinanceapp.app.ui.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.accounts.domain.AccountUseCases
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.dryRun
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.TextSpec
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.transactions.AccountOption
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.ledger.AccountType
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.launch

/** What a screen needs to register the debit card of an account (FR-ACC-022): it is checked before it is confirmed. */
interface DebitCardMaker {
    fun check(accountId: String, name: String, ok: () -> Unit)
    fun save(accountId: String, name: String, onSaved: () -> Unit)
}

/** The name of a debit card, the same wherever it is typed. */
@Composable
fun DebitCardName(name: String, onChange: (String) -> Unit, tag: String) =
    AppTextField(name, onChange, stringResource(R.string.acc_debit_name), Modifier.fillMaxWidth().testTag(tag), hint = stringResource(R.string.acc_debit_name_hint), text = TextSpec.name())

/**
 * DEC-235: a debit card, which has no money of its own, and the savings or checking account it takes it from: one of
 * [accounts], or a new one with [onNewAccount], which gets its type and the name typed so far. The sheet stays under
 * the question: declining it, or a refusal, loses nothing typed.
 */
@Composable
fun DebitCardSheet(accounts: List<AccountOption>, maker: DebitCardMaker, onSaved: (String) -> Unit, onDismiss: () -> Unit, onNewAccount: ((AccountType, String) -> Unit)? = null) {
    var name by rememberSaveable { mutableStateOf("") }
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf(false) }
    val account = accounts.singleOrNull() ?: accounts.firstOrNull { it.id == picked }
    val notice = LocalNotice.current
    val keep = keepLanguage()
    FormSheet(onDismiss, dirty = name.isNotBlank() || picked != null) {
        keep {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().testTag("debit-card-sheet"),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Text(stringResource(R.string.method_debit_card), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.acc_debit_what), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.acc_debit_which), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    accounts.forEach { a -> AppChip(a.name, a.id == account?.id, { picked = a.id }, Modifier.testTag("debit-account-${a.id}")) }
                    if (onNewAccount != null) {
                        AppChip("+ ${stringResource(R.string.acc_debit_new_savings)}", false, { onNewAccount(AccountType.SAVINGS, name) }, Modifier.testTag("debit-new-savings"))
                        AppChip("+ ${stringResource(R.string.acc_debit_new_checking)}", false, { onNewAccount(AccountType.CHECKING, name) }, Modifier.testTag("debit-new-checking"))
                    }
                }
                DebitCardName(name, { name = it }, "debit-card-name")
                PrimaryButton(stringResource(R.string.action_save), { if (account == null) notice.show(R.string.acc_debit_choose, true) else maker.check(account.id, name) { asking = true } },
                    Modifier.fillMaxWidth().testTag("debit-card-save"), icon = "act_save")
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
    if (asking && account != null) {
        ConfirmDialog(stringResource(R.string.acc_debit_confirm), stringResource(R.string.acc_debit_confirm_body, account.name), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { asking = false; maker.save(account.id, name) { onSaved(account.id) } }, onDismiss = { asking = false })
    }
}

/** Registers the debit card of an account from any screen that asks for one. */
@HiltViewModel
class DebitCardViewModel @Inject constructor(private val db: AppDatabase, private val accounts: AccountUseCases) : ViewModel() {
    private fun refusal(r: RuleResult<*>): Int? = (r as? RuleResult.Rejected)?.let { UserMessages.refusal(it.violation.ruleId, it.violation.detail) }

    /** What is wrong with it, or null when it can be saved. */
    fun check(accountId: String, name: String, done: (Int?) -> Unit) = viewModelScope.launch { done(refusal(db.dryRun { accounts.setDebitCard(accountId, name) })) }

    fun save(accountId: String, name: String, done: (Int?) -> Unit) = viewModelScope.launch { done(refusal(accounts.setDebitCard(accountId, name))) }
}

/** The [DebitCardMaker] of a screen: what is wrong or that it was added is told as anywhere else. */
@Composable
fun rememberDebitCardMaker(model: DebitCardViewModel = viewModel()): DebitCardMaker {
    val notice = LocalNotice.current
    return remember(model, notice) {
        object : DebitCardMaker {
            override fun check(accountId: String, name: String, ok: () -> Unit) { model.check(accountId, name) { refused -> if (refused != null) notice.show(refused, true) else ok() } }
            override fun save(accountId: String, name: String, onSaved: () -> Unit) {
                model.save(accountId, name) { refused -> notice.show(refused ?: R.string.acc_debit_added, refused != null); if (refused == null) onSaved() }
            }
        }
    }
}
