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
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.cards.domain.CardView
import com.yourfinanceapp.app.cards.domain.FeeInput
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.rememberForm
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

/** A debit card as a screen saves it: a new one without [id]; its [fee] only when it is new (FR-ACC-022, FR-ACC-025). */
data class CardDraft(val accountId: String?, val name: String, val fee: FeeInput? = null, val id: String? = null)

/** What a screen needs to register a debit card (FR-ACC-022): it is checked before it is confirmed. */
interface DebitCardMaker {
    fun check(draft: CardDraft, ok: () -> Unit)
    fun save(draft: CardDraft, onSaved: () -> Unit)
}

/** The name of a debit card, the same wherever it is typed. */
@Composable
fun DebitCardName(name: String, onChange: (String) -> Unit, tag: String) =
    AppTextField(name, onChange, stringResource(R.string.acc_debit_name), Modifier.fillMaxWidth().testTag(tag), hint = stringResource(R.string.acc_debit_name_hint), text = TextSpec.name())

/**
 * DEC-247: a debit card, which has no money of its own, and the savings, checking or general account it takes it from: one of
 * [accounts], or a new one with [onNewAccount], which gets its type and the name typed so far. Without any of them there
 * is nothing to save (BR-ACC-027). The sheet stays under the question: declining it, or a refusal, loses nothing typed.
 * With [editing], the name and the account of that card.
 */
@Composable
fun DebitCardSheet(
    accounts: List<AccountOption>, maker: DebitCardMaker, onSaved: (String) -> Unit, onDismiss: () -> Unit, onNewAccount: ((AccountType, String) -> Unit)? = null, editing: CardView? = null,
) {
    var name by rememberSaveable { mutableStateOf(editing?.name.orEmpty()) }
    var picked by rememberSaveable { mutableStateOf(editing?.card?.accountId) }
    var asking by remember { mutableStateOf<CardDraft?>(null) }
    val format = LocalDisplay.current.format
    val fee = rememberForm(format) { FeeForm(format) }
    val account = accounts.singleOrNull() ?: accounts.firstOrNull { it.id == picked }
    val notice = LocalNotice.current
    val keep = keepLanguage()
    val feeName = stringResource(R.string.card_fee_name, name.trim())
    FormSheet(onDismiss, holds = listOf(name, picked, fee.has, fee.amount, fee.date, fee.frequency)) {
        keep {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().testTag("debit-card-sheet"),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Text(stringResource(R.string.method_debit_card), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.acc_debit_what), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (accounts.isEmpty()) Text(stringResource(R.string.card_needs_account), Modifier.testTag("debit-needs-account"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                else Text(stringResource(R.string.acc_debit_which), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    accounts.forEach { a -> AppChip(a.name, a.id == account?.id, { picked = a.id }, Modifier.testTag("debit-account-${a.id}")) }
                    if (onNewAccount != null) {
                        AppChip("+ ${stringResource(R.string.acc_debit_new_savings)}", false, { onNewAccount(AccountType.SAVINGS, name) }, Modifier.testTag("debit-new-savings"))
                        AppChip("+ ${stringResource(R.string.acc_debit_new_checking)}", false, { onNewAccount(AccountType.CHECKING, name) }, Modifier.testTag("debit-new-checking"))
                        AppChip("+ ${stringResource(R.string.acc_debit_new_general)}", false, { onNewAccount(AccountType.GENERAL, name) }, Modifier.testTag("debit-new-general"))
                    }
                }
                DebitCardName(name, { name = it }, "debit-card-name")
                if (accounts.isNotEmpty()) {
                    if (editing == null) FeeFields(fee, account?.currency)
                    PrimaryButton(stringResource(R.string.action_save), {
                        if (account == null) notice.show(R.string.acc_debit_choose, true)
                        else when (val input = fee.input(feeName)) {
                            is RuleResult.Rejected -> notice.show(UserMessages.refusal(input.violation.ruleId, input.violation.detail), true)
                            is RuleResult.Ok -> CardDraft(account.id, name, input.value, editing?.id).let { draft -> maker.check(draft) { asking = draft } }
                        }
                    }, Modifier.fillMaxWidth().testTag("debit-card-save"), icon = "act_save")
                }
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
    asking?.let { draft ->
        ConfirmDialog(
            stringResource(if (editing == null) R.string.acc_debit_confirm else R.string.card_confirm_edit), stringResource(R.string.acc_debit_confirm_body, account?.name.orEmpty()),
            stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { asking = null; maker.save(draft) { onSaved(draft.accountId!!) } }, onDismiss = { asking = null },
        )
    }
}

/** The [DebitCardMaker] of a screen: what is wrong or that it was saved is told as anywhere else. */
@Composable
fun rememberDebitCardMaker(model: CardsViewModel = viewModel()): DebitCardMaker {
    val notice = LocalNotice.current
    return remember(model, notice) {
        object : DebitCardMaker {
            override fun check(draft: CardDraft, ok: () -> Unit) { model.check(draft) { refused -> if (refused != null) notice.show(refused, true) else ok() } }
            override fun save(draft: CardDraft, onSaved: () -> Unit) {
                val done = if (draft.id == null) R.string.acc_debit_added else R.string.card_updated
                model.save(draft) { refused -> notice.show(refused ?: done, refused != null); if (refused == null) onSaved() }
            }
        }
    }
}
