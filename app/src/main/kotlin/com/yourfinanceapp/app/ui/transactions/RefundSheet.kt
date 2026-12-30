package com.yourfinanceapp.app.ui.transactions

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
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.accounts.domain.CardExpense
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.AmountField
import com.yourfinanceapp.app.ui.components.AmountKeys
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.debts.parseMinor
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.CardBook
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.CardCashback
import com.yourfinanceapp.rules.ledger.RefundableExpense
import com.yourfinanceapp.rules.ledger.Refunds
import com.yourfinanceapp.rules.ledger.TransactionOrigin
import com.yourfinanceapp.rules.ledger.TransactionType

/** The expense money comes back from: [leftMinor] is what has not come back yet. */
data class RefundTarget(val id: String, val leftMinor: Long, val currency: String, val account: String, val onCard: Boolean, val pendingInstallments: Boolean) : java.io.Serializable

/**
 * FR-TRX-031, UI-TRX-009: how much came back, all of it or a part; of a purchase with a credit card, also whether it is
 * cashback and how the next payments of the [card] change (FR-ACC-037).
 */
@Composable
fun RefundSheet(target: RefundTarget, onConfirm: (Long, Boolean) -> Unit, onDismiss: () -> Unit, card: CardExpense? = null) {
    val display = LocalDisplay.current
    val notice = LocalNotice.current
    val keep = keepLanguage()
    var amount by rememberSaveable { mutableStateOf("") }
    var cashback by rememberSaveable { mutableStateOf(false) }
    val typed = parseMinor(display.format, amount)
    val checked = typed?.let { Refunds.check(RefundableExpense(TransactionType.EXPENSE, TransactionOrigin.MANUAL, true, target.leftMinor), it) }
    FormSheet(onDismiss, holds = listOf(amount, cashback)) {
        keep {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().testTag("refund"),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Text(stringResource(R.string.trx_refund_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.trx_refund_intro, target.account), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (target.onCard) Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    AppChip(stringResource(R.string.trx_refund), !cashback, { cashback = false }, Modifier.testTag("refund-kind-refund"))
                    AppChip(stringResource(R.string.trx_cashback), cashback, { cashback = true }, Modifier.testTag("refund-kind-cashback"))
                }
                AmountField(amount, { amount = it }, stringResource(R.string.trx_refund_amount), Modifier.fillMaxWidth().testTag("refund-amount"), hint = stringResource(R.string.trx_refund_hint, display.shown(target.leftMinor, target.currency)), currency = target.currency)
                if (!cashback) AppChip(stringResource(R.string.trx_refund_all), typed == target.leftMinor, { amount = AmountKeys.plain(target.leftMinor, display.format) }, Modifier.testTag("refund-all"))
                if (checked is RuleResult.Rejected && typed != 0L) Text(stringResource(UserMessages.refusal(checked.violation.ruleId, checked.violation.detail)), Modifier.testTag("refund-problem"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                val refund = remember(card, checked) { (checked as? RuleResult.Ok)?.let { card?.back(it.value) as? RuleResult.Ok }?.value }
                if (refund != null) CardAfter(card!!.book, refund.after, target.currency)
                else if (target.pendingInstallments) Explanation(R.string.trx_refund_installments, "refund-installments")
                PrimaryButton(stringResource(R.string.trx_refund_save), {
                    when {
                        typed == null || typed == 0L -> notice.show(R.string.msg_c_amount_malformed, true)
                        checked is RuleResult.Rejected -> notice.show(UserMessages.refusal(checked.violation.ruleId, checked.violation.detail), true)
                        else -> onConfirm(typed, cashback)
                    }
                }, Modifier.fillMaxWidth().testTag("refund-save"), icon = "act_check")
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
}

/** FR-TRX-034, UI-ACC-001: what the bank gave a card that owes [book] for all its purchases; that of one purchase is recorded in it. */
@Composable
fun CardCashbackSheet(card: String, currency: String, book: CardBook?, onConfirm: (Long) -> Unit, onDismiss: () -> Unit) {
    val display = LocalDisplay.current
    val notice = LocalNotice.current
    val keep = keepLanguage()
    var amount by rememberSaveable { mutableStateOf("") }
    val typed = parseMinor(display.format, amount)
    FormSheet(onDismiss, holds = listOf(amount)) {
        keep {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().testTag("cashback-sheet"),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Text(stringResource(R.string.trx_card_cashback_name), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.trx_card_cashback_intro, card), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                AmountField(amount, { amount = it }, stringResource(R.string.trx_card_cashback_amount), Modifier.fillMaxWidth().testTag("cashback-amount"), currency = currency, hint = stringResource(R.string.trx_card_cashback_hint))
                if (book != null && typed != null && typed > 0) CardAfter(book, remember(book, typed) { book.received(typed) }, currency)
                PrimaryButton(stringResource(R.string.trx_card_cashback), {
                    when (val checked = typed?.let { CardCashback.check(AccountType.CREDIT_CARD, it) }) {
                        null -> notice.show(R.string.msg_c_amount_malformed, true)
                        is RuleResult.Rejected -> notice.show(UserMessages.refusal(checked.violation.ruleId, checked.violation.detail), true)
                        is RuleResult.Ok -> onConfirm(checked.value)
                    }
                }, Modifier.fillMaxWidth().testTag("cashback-save"), icon = "act_check")
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
}
