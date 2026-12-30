package com.yourfinanceapp.app.ui.planned

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.planned.domain.PendingInstallments
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.AmountField
import com.yourfinanceapp.app.ui.components.AmountKeys
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.currencies.RecordedNote
import com.yourfinanceapp.app.ui.currencies.rememberExchange
import com.yourfinanceapp.app.ui.debts.parseMinor
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.transactions.nowText
import com.yourfinanceapp.app.ui.transactions.overText
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.CreditCards
import com.yourfinanceapp.rules.account.PayingAccount
import com.yourfinanceapp.rules.interest.Installment
import com.yourfinanceapp.rules.interest.PrepayMode
import com.yourfinanceapp.rules.interest.PrepayOutcome
import com.yourfinanceapp.rules.interest.Prepayment

/** What the user decided to pay ahead (FR-ACC-024): [paidMinor], what leaves an account in another currency. */
data class PrepayRequest(val payingAccountId: String, val amountMinor: Long, val mode: PrepayMode, val paidMinor: Long? = null)

/** The pending installments of a plan, as the rules take them. */
fun PlannedDetail.installments(): List<Installment> = pending.mapIndexed(PendingInstallments::installment)

/**
 * FR-ACC-024, UI-PLN-003: how much to pay ahead, and what each choice leaves: how many installments, the next one
 * and the interest saved. Paying all of it needs no choice.
 */
@Composable
fun PrepaySheet(detail: PlannedDetail, onConfirm: (PrepayRequest) -> Unit, onDismiss: () -> Unit) {
    val display = LocalDisplay.current
    val currency = detail.payment.currency
    val pending = detail.installments()
    val owed = pending.sumOf { it.principalMinor }
    val terms = detail.payment.terms ?: return
    var amount by rememberSaveable { mutableStateOf("") }
    var mode by rememberSaveable { mutableStateOf(PrepayMode.FEWER) }
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val typed = parseMinor(display.format, amount)
    val checked = typed?.let { Prepayment.check(pending, it, detail.today) }
    // The account proposed follows the amount until the user picks one.
    val accountId = picked ?: CreditCards.payer(detail.paying.map { PayingAccount(it.id, it.currency, it.payableMinor) }, currency, typed ?: 0, detail.lastPayer)
    val account = detail.paying.firstOrNull { it.id == accountId }
    val exchange = rememberExchange(currency, account?.currency)
    val leaves = when { typed == null -> null; exchange == null -> RuleResult.ok(typed); else -> exchange.record(typed) }
    val short = account != null && leaves is RuleResult.Ok && leaves.value > account.payableMinor
    val notice = LocalNotice.current
    val keep = keepLanguage()
    FormSheet(onDismiss, holds = listOf(amount, mode, picked)) {
        keep {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().testTag("prepay"),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Text(stringResource(R.string.pre_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.pre_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(pluralStringResource(R.plurals.pre_owed, pending.size, pending.size, display.shown(owed, currency)), Modifier.testTag("prepay-owed"), style = MaterialTheme.typography.bodyMedium)
                AmountField(amount, { amount = it }, stringResource(R.string.pre_amount), Modifier.fillMaxWidth().testTag("prepay-amount"), hint = stringResource(R.string.pre_amount_hint), currency = currency)
                AppChip(stringResource(R.string.pre_all), typed == owed, { amount = AmountKeys.plain(owed, display.format) }, Modifier.testTag("prepay-all"))
                if (checked is RuleResult.Rejected && typed != 0L) Text(stringResource(UserMessages.refusal(checked.violation.ruleId, checked.violation.detail)), Modifier.testTag("prepay-problem"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                if (checked is RuleResult.Ok) {
                    val outcomes = PrepayMode.entries.associateWith { Prepayment.apply(pending, checked.value, it, terms) }
                    val done = outcomes.getValue(PrepayMode.FEWER)
                    when {
                        done.installments.isEmpty() -> Text(stringResource(R.string.pre_nothing_left, display.shown(done.savedInterestMinor, currency)), Modifier.testTag("prepay-nothing-left"), style = MaterialTheme.typography.bodyMedium)
                        // BR-ACC-029: with everything paid, only interest that was already owed can be left.
                        done.installments.sumOf { it.principalMinor } == 0L -> Text(done.saved(stringResource(R.string.pre_interest_left, display.shown(done.installments.sumOf { it.amountMinor }, currency)), currency),
                            Modifier.testTag("prepay-interest-left"), style = MaterialTheme.typography.bodyMedium)
                        pending.size == 1 -> Text(outcomeText(done, currency), Modifier.testTag("prepay-one"), style = MaterialTheme.typography.bodyMedium)
                        else -> PrepayMode.entries.forEach { m ->
                            ModeCard(if (m == PrepayMode.FEWER) R.string.pre_fewer else R.string.pre_lower, outcomeText(outcomes.getValue(m), currency), mode == m, "prepay-${m.code}") { mode = m }
                        }
                    }
                }
                SecondaryButton("${stringResource(R.string.pln_pay_from)}: ${account?.name ?: stringResource(R.string.entry_choose)}",
                    { if (detail.paying.isEmpty()) notice.show(R.string.pln_pay_no_account, true) else choosing = true }, Modifier.fillMaxWidth().testTag("prepay-account"), icon = "nav_accounts")
                if (account != null) Text(account.nowText(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (exchange != null && !exchange.loading && leaves != null) RecordedNote(exchange, leaves, R.string.cur_leaves_as, tag = "prepay-converted")
                if (short) Text(account!!.overText((leaves as RuleResult.Ok).value).orEmpty(), Modifier.testTag("prepay-short"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                PrimaryButton(stringResource(R.string.pre_confirm), {
                    when {
                        typed == null || typed == 0L -> notice.show(R.string.msg_c_amount_malformed, true)
                        checked is RuleResult.Rejected -> notice.show(UserMessages.refusal(checked.violation.ruleId, checked.violation.detail), true)
                        account == null -> notice.show(if (detail.paying.isEmpty()) R.string.pln_pay_no_account else R.string.msg_c_account_missing, true)
                        leaves is RuleResult.Rejected -> notice.show(UserMessages.refusal(leaves.violation.ruleId, leaves.violation.detail), true)
                        short -> notice.show(if ((leaves as RuleResult.Ok).value <= account!!.balanceMinor) R.string.msg_pck_in_pockets else R.string.msg_c_insufficient_balance, true)
                        else -> onConfirm(PrepayRequest(account.id, typed, mode, paidMinor = (leaves as RuleResult.Ok).value.takeIf { exchange != null }))
                    }
                }, Modifier.fillMaxWidth().testTag("prepay-confirm"), icon = "act_check")
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
    if (choosing) com.yourfinanceapp.app.ui.transactions.AccountPicker(stringResource(R.string.pln_pay_from), detail.paying, accountId,
        onPick = { picked = it; choosing = false }, onDismiss = { choosing = false }, tag = "prepay-accounts")
}

/** "8 installments left, the next one of 116,000.00 COP. You save 84,000.00 COP in interest". */
@Composable
private fun outcomeText(outcome: PrepayOutcome, currency: String): String {
    val display = LocalDisplay.current
    return outcome.saved(pluralStringResource(R.plurals.pre_left, outcome.installments.size, outcome.installments.size, display.shown(outcome.installments.first().amountMinor, currency)), currency)
}

/** What is [left], and the interest it saves when it does. */
@Composable
private fun PrepayOutcome.saved(left: String, currency: String): String =
    if (savedInterestMinor <= 0) left else stringResource(R.string.pre_and_saves, left, LocalDisplay.current.shown(savedInterestMinor, currency))

@Composable
private fun ModeCard(title: Int, body: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    AppCard(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick).testTag(tag)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            RadioButton(selected, onClick = null)
            Column(Modifier.weight(1f)) {
                Text(stringResource(title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Text(body, Modifier.testTag("$tag-body"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
