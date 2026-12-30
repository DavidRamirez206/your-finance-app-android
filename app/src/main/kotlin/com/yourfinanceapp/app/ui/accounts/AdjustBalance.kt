package com.yourfinanceapp.app.ui.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.components.AmountField
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.debts.parseMinor
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.BalanceAdjustment
import com.yourfinanceapp.rules.account.BalanceAdjustments
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.TransactionType

/** FR-ACC-029: the user writes what the account really holds and sees the movement that is missing, which the form of a new one records. */
@Composable
fun AdjustBalanceSheet(type: AccountType, balanceMinor: Long, currency: String, onAdjust: (BalanceAdjustment) -> Unit, onDismiss: () -> Unit) {
    val display = LocalDisplay.current
    val keep = keepLanguage()
    var typed by rememberSaveable { mutableStateOf("") }
    val real = typed.takeIf { it.isNotBlank() }?.let { parseMinor(display.format, it) }
    val result = real?.let { BalanceAdjustments.of(type, balanceMinor, it) }
    FormSheet(onDismiss, dirty = typed.isNotBlank()) {
        keep {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).padding(bottom = Spacing.l).navigationBarsPadding().testTag("adjust-sheet"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.acc_adjust), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                AmountField(
                    typed, { typed = it }, stringResource(if (type.isDebt) R.string.acc_adjust_owed else R.string.acc_adjust_real), Modifier.fillMaxWidth().testTag("adjust-amount"),
                    hint = stringResource(R.string.acc_adjust_now, display.shown(if (type.isDebt) -balanceMinor else balanceMinor, currency)), currency = currency,
                    error = (result as? RuleResult.Rejected)?.violation?.let { stringResource(UserMessages.refusal(it.ruleId, it.detail)) },
                )
                val adjustment = (result as? RuleResult.Ok)?.value
                if (adjustment != null) Text(
                    stringResource(if (adjustment.type == TransactionType.INCOME) R.string.acc_adjust_income else R.string.acc_adjust_expense, display.shown(adjustment.amountMinor, currency)),
                    Modifier.testTag("adjust-result"), style = MaterialTheme.typography.bodyMedium,
                )
                PrimaryButton(stringResource(R.string.action_continue), { adjustment?.let(onAdjust) }, Modifier.fillMaxWidth().testTag("adjust-continue"), icon = "act_check", enabled = adjustment != null)
            }
        }
    }
}
