package com.yourfinanceapp.app.ui.accounts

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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.accounts.domain.WholeDebt
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.RateField
import com.yourfinanceapp.app.ui.components.RateInput
import com.yourfinanceapp.app.ui.components.TextSpec
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.transactions.PaymentChanges
import com.yourfinanceapp.app.ui.transactions.PlanLines
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.CardPlans
import com.yourfinanceapp.rules.account.TermChange
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.interest.Rates
import java.math.RoundingMode
import java.util.UUID
import kotlin.math.abs

/** The terms that banks offer the most. */
private val USUAL_TERMS = listOf(12, 24, 36)

/**
 * FR-ACC-040, UI-ACC-011: all that a credit card owes in a new number of installments, at the average of its rates or at the
 * one the bank gave. Nothing takes it back, so it asks once more after saying what changes.
 */
@Composable
fun NewTermSheet(debt: WholeDebt, onConfirm: (TermChange) -> Unit, onDismiss: () -> Unit) {
    val display = LocalDisplay.current
    val format = display.format
    var count by rememberSaveable { mutableStateOf("") }
    // Empty for the average.
    var rate by rememberSaveable { mutableStateOf("") }
    var more by rememberSaveable { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf(false) }

    val rateProblem = RateInput.problem(rate, format)
    val said = count.toIntOrNull()?.let { TermChange(it, RateInput.value(rate, format)) }
    val checked = if (said != null && rateProblem == null) remember(debt, said) { debt.term(said) } else null
    val term = (checked as? RuleResult.Ok)?.value
    // The average does not depend on the number of installments.
    val average = remember(debt) { (debt.term(TermChange(USUAL_TERMS.first())) as? RuleResult.Ok)?.value?.terms?.monthlyRate }
    val notice = LocalNotice.current
    val keep = keepLanguage()

    @Composable
    fun quiet(text: String, tag: String) = Text(text, Modifier.testTag(tag), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

    FormSheet(onDismiss, holds = listOf(count, rate)) {
        keep {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().testTag("term"),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Text(stringResource(R.string.trm_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                quiet(stringResource(R.string.trm_intro), "term-intro")
                Text(stringResource(R.string.trm_owed, display.shown(debt.book.cost.owedMinor, debt.currency)), Modifier.testTag("term-owed"), style = MaterialTheme.typography.bodyLarge)
                AppTextField(count, { count = it }, stringResource(R.string.trx_installments), Modifier.fillMaxWidth().testTag("term-count"),
                    keyboard = KeyboardType.Number, text = TextSpec.number(2, CardPlans.TERMS))
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    USUAL_TERMS.forEach { AppChip(it.toString(), count == it.toString(), { count = it.toString() }, Modifier.testTag("term-$it")) }
                }
                if (rate.isEmpty() && average != null) quiet(
                    if (average.signum() == 0) stringResource(R.string.trm_rate_none)
                    else stringResource(R.string.trm_rate, RateInput.text(average.movePointRight(2).setScale(Rates.DECIMALS, RoundingMode.HALF_UP), format)),
                    "term-average",
                )
                if (more) RateField(rate, { rate = it }, RateType.MV, stringResource(R.string.def_rate), stringResource(R.string.chg_rate_hint), "term-rate")
                else QuietButton(stringResource(R.string.def_more), { more = true }, Modifier.testTag("term-more"))
                if (term != null) {
                    PlanLines(remember(debt, term) { debt.months(term) }, term.terms, debt.currency)
                    val extra = remember(debt, term) { debt.extraInterest(term) }
                    if (extra != 0L) Text(stringResource(if (extra > 0) R.string.chg_more_interest else R.string.chg_less_interest, display.shown(abs(extra), debt.currency)),
                        Modifier.testTag("term-difference"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    if (debt.startsInterest(term)) quiet(stringResource(R.string.trm_starts_interest), "term-starts-interest")
                    PaymentChanges(remember(debt, term) { debt.book.changes(debt.after(term)) }, debt.currency)
                }
                PrimaryButton(stringResource(R.string.trm_title), {
                    when {
                        said == null -> notice.show(R.string.msg_c_new_term_range, true)
                        rateProblem != null -> notice.show(rateProblem, true)
                        checked is RuleResult.Rejected -> notice.show(UserMessages.refusal(checked.violation.ruleId, checked.violation.detail), true)
                        else -> asking = true
                    }
                }, Modifier.fillMaxWidth().testTag("term-confirm"), icon = "act_check")
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
    if (asking && said != null) ConfirmDialog(stringResource(R.string.trm_ask), stringResource(R.string.trm_ask_body, said.installments), stringResource(R.string.trm_ask_yes), stringResource(R.string.action_cancel),
        onConfirm = { asking = false; onConfirm(said) }, onDismiss = { asking = false })
}

/** The [NewTermSheet] of the credit card [accountId], at work. */
@Composable
fun NewTermRoute(accountId: String, onDone: () -> Unit, model: CardDebtViewModel = viewModel()) {
    val notice = LocalNotice.current
    // One id for all it is asked, so that touching twice never plans it twice.
    val part = rememberSaveable { UUID.randomUUID().toString() }
    var debt by remember { mutableStateOf<WholeDebt?>(null) }
    var sent by remember { mutableStateOf(false) }
    LaunchedEffect(accountId) {
        model.openWhole(accountId) { found -> if (found != null) debt = found else { notice.show(R.string.msg_c_new_term_nothing, true); onDone() } }
    }
    val shown = debt ?: return
    NewTermSheet(shown, onDismiss = onDone, onConfirm = { said ->
        if (!sent) {
            sent = true
            model.putInNewTerm(accountId, said, part) { text, error -> sent = false; notice.show(text, error); if (!error) onDone() }
        }
    })
}
