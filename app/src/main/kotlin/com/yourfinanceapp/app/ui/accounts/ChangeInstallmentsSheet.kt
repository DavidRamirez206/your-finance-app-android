package com.yourfinanceapp.app.ui.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.accounts.domain.Changeable
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.RateField
import com.yourfinanceapp.app.ui.components.RateInput
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.SwitchRow
import com.yourfinanceapp.app.ui.components.TextSpec
import com.yourfinanceapp.app.ui.home.longDate
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.transactions.PaymentChanges
import com.yourfinanceapp.app.ui.transactions.PlanLines
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.InstallmentsChange
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.interest.Rates
import com.yourfinanceapp.rules.ledger.Transactions
import java.math.RoundingMode

/**
 * FR-ACC-039, UI-ACC-010: in how many installments what is left of something in a credit card is paid, and whether it has
 * interest. It opens with what it has now. Its button is the confirmation of the change (SRC L60), under what it changes.
 */
@Composable
fun ChangeInstallmentsSheet(view: Changeable, onConfirm: (InstallmentsChange) -> Unit, onTakeBack: () -> Unit, onDismiss: () -> Unit) {
    val display = LocalDisplay.current
    val format = display.format
    val hadInterest = view.plan.terms.monthlyRate.signum() > 0
    var count by rememberSaveable { mutableStateOf(view.left.size.toString()) }
    var interest by rememberSaveable { mutableStateOf(hadInterest) }
    // Empty for the one it has, or that of the card.
    var rate by rememberSaveable { mutableStateOf("") }
    var more by rememberSaveable { mutableStateOf(false) }

    val rateProblem = if (interest) RateInput.problem(rate, format) else null
    val said = count.toIntOrNull()?.let { InstallmentsChange(it, interest, if (interest) RateInput.value(rate, format) else null) }
    val checked = if (said != null && rateProblem == null) view.change(said) else null
    val change = (checked as? RuleResult.Ok)?.value
    val notice = LocalNotice.current
    val keep = keepLanguage()

    @Composable
    fun quiet(text: String, tag: String) = Text(text, Modifier.testTag(tag), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

    FormSheet(onDismiss, holds = listOf(count, interest, rate)) {
        keep {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().testTag("change"),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Text(stringResource(R.string.chg_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                if (view.left.isEmpty()) quiet(stringResource(R.string.msg_c_change_nothing_left), "change-nothing") else {
                    quiet(stringResource(R.string.chg_intro), "change-intro")
                    if (view.stays.isNotEmpty()) quiet(pluralStringResource(R.plurals.chg_stays, view.stays.size, view.stays.size, longDate(view.stays.last().dueDate.toString())), "change-stays")
                    AppTextField(count, { count = it }, stringResource(R.string.def_left), Modifier.fillMaxWidth().testTag("change-left"),
                        keyboard = KeyboardType.Number, text = TextSpec.number(2, 1..Transactions.MAX_INSTALLMENTS))
                    val has = RateInput.text(view.rate.movePointRight(2).setScale(Rates.DECIMALS, RoundingMode.HALF_UP), format)
                    SwitchRow(stringResource(R.string.trx_interest), interest, { interest = it }, Modifier.testTag("change-interest"),
                        description = if (interest && rate.isEmpty()) stringResource(if (hadInterest) R.string.chg_rate else R.string.def_card_rate, has) else null)
                    if (interest && !more) QuietButton(stringResource(R.string.def_more), { more = true }, Modifier.testTag("change-more"))
                    if (interest && more) RateField(rate, { rate = it }, RateType.MV, stringResource(R.string.def_rate), stringResource(R.string.chg_rate_hint), "change-rate")
                    if (change != null) {
                        if (change.none) Text(stringResource(R.string.chg_none), Modifier.testTag("change-none"), style = MaterialTheme.typography.bodyLarge)
                        else PlanLines(view.leftOf(change.plan), change.plan.terms, view.currency)
                        if (change.plan != view.plan) {
                            val extra = view.extraInterest(change)
                            if (extra != 0L) Text(stringResource(if (extra > 0) R.string.chg_more_interest else R.string.chg_less_interest, display.shown(kotlin.math.abs(extra), view.currency)),
                                Modifier.testTag("change-difference"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            PaymentChanges(remember(view, change) { view.book.changes(view.after(change)) }, view.currency)
                        }
                    }
                    PrimaryButton(stringResource(R.string.chg_title), {
                        when {
                            said == null -> notice.show(R.string.msg_c_installments_range, true)
                            rateProblem != null -> notice.show(rateProblem, true)
                            checked is RuleResult.Rejected -> notice.show(UserMessages.refusal(checked.violation.ruleId, checked.violation.detail), true)
                            change?.plan == view.plan -> notice.show(R.string.chg_same, true)
                            else -> onConfirm(said)
                        }
                    }, Modifier.fillMaxWidth().testTag("change-confirm"), icon = "act_check")
                }
                if (view.returnable) SecondaryButton(stringResource(R.string.def_back), onTakeBack, Modifier.fillMaxWidth().testTag("change-take-back"), icon = "act_back")
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
}

/** The [ChangeInstallmentsSheet] of the planned payment [paymentId] of a credit card, at work. */
@Composable
fun ChangeInstallmentsRoute(paymentId: String, onDone: () -> Unit, model: CardDebtViewModel = viewModel()) {
    val notice = LocalNotice.current
    var view by remember { mutableStateOf<Changeable?>(null) }
    var returning by rememberSaveable { mutableStateOf(false) }
    var sent by remember { mutableStateOf(false) }
    LaunchedEffect(paymentId) {
        model.openPlan(paymentId) { found ->
            // With nothing to change nor to take back, there is nothing to ask.
            if (found != null && (found.left.isNotEmpty() || found.returnable)) view = found else { notice.show(R.string.msg_c_change_nothing_left, true); onDone() }
        }
    }
    val told: (Int, Boolean) -> Unit = { text, error -> sent = false; notice.show(text, error); if (!error) onDone() }
    val shown = view ?: return
    ChangeInstallmentsSheet(shown, onConfirm = { if (!sent) { sent = true; model.change(paymentId, it, told) } }, onTakeBack = { returning = true }, onDismiss = onDone)
    if (returning) ConfirmDialog(stringResource(R.string.def_back_title), stringResource(R.string.def_back_body), stringResource(R.string.def_back), stringResource(R.string.action_cancel),
        onConfirm = { returning = false; if (!sent) { sent = true; model.takeBack(paymentId, told) } }, onDismiss = { returning = false })
}
