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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.accounts.domain.CardDebtUseCases
import com.yourfinanceapp.app.accounts.domain.CardPartInput
import com.yourfinanceapp.app.accounts.domain.Changeable
import com.yourfinanceapp.app.accounts.domain.Deferrable
import com.yourfinanceapp.app.accounts.domain.WholeDebt
import com.yourfinanceapp.app.accounts.domain.eachMinor
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.ActionMessages
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.AmountField
import com.yourfinanceapp.app.ui.components.AmountKeys
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.RateField
import com.yourfinanceapp.app.ui.components.RateInput
import com.yourfinanceapp.app.ui.components.SwitchRow
import com.yourfinanceapp.app.ui.components.TextSpec
import com.yourfinanceapp.app.ui.debts.parseMinor
import com.yourfinanceapp.app.ui.home.longDate
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.transactions.Explanation
import com.yourfinanceapp.app.ui.transactions.PaymentChanges
import com.yourfinanceapp.app.ui.transactions.PlanLines
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.CardPart
import com.yourfinanceapp.rules.account.InstallmentsChange
import com.yourfinanceapp.rules.account.TermChange
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.interest.Rates
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.Transactions
import dagger.hilt.android.lifecycle.HiltViewModel
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.launch

@HiltViewModel
class CardDebtViewModel @Inject constructor(private val debts: CardDebtUseCases) : ViewModel() {
    /** What can be put in installments; null when there is nothing. */
    fun open(accountId: String, transactionId: String?, done: (Deferrable?) -> Unit) = viewModelScope.launch {
        done(guardedSuspend("cards.deferrable", null) { debts.deferrable(accountId, transactionId) })
    }

    /** What to tell and, once it is in installments, the id of its plan. */
    fun put(input: CardPartInput, done: (Int, String?) -> Unit) = viewModelScope.launch {
        val r = debts.put(input)
        done(ActionMessages.of(Action.CARD_DEFERRED, r), (r as? RuleResult.Ok)?.value)
    }

    /** FR-ACC-038 A5: what was just put in installments is owed without them again; what to tell, and whether it failed. */
    suspend fun takeBack(planId: String): Pair<Int, Boolean> = told(Action.CARD_DEFER_TAKEN_BACK, debts.takeBack(PlanIds.payment(planId)))

    /** The installments of the planned payment [paymentId] and what can change of them; null when nothing can. */
    fun openPlan(paymentId: String, done: (Changeable?) -> Unit) = viewModelScope.launch {
        done(guardedSuspend("cards.changeable", null) { debts.changeable(paymentId) })
    }

    /** FR-ACC-039; what to tell, and whether it failed. */
    fun change(paymentId: String, said: InstallmentsChange, done: (Int, Boolean) -> Unit) = viewModelScope.launch {
        told(Action.CARD_INSTALLMENTS_CHANGED, debts.change(paymentId, said)).let { (text, error) -> done(text, error) }
    }

    fun takeBack(paymentId: String, done: (Int, Boolean) -> Unit) = viewModelScope.launch {
        told(Action.CARD_DEFER_TAKEN_BACK, debts.takeBack(paymentId)).let { (text, error) -> done(text, error) }
    }

    /** All that the card [accountId] owes; null when a new term changes nothing of it. */
    fun openWhole(accountId: String, done: (WholeDebt?) -> Unit) = viewModelScope.launch { done(guardedSuspend("cards.whole", null) { debts.whole(accountId) }) }

    /** FR-ACC-040; what to tell, and whether it failed. */
    fun putInNewTerm(accountId: String, said: TermChange, part: String, done: (Int, Boolean) -> Unit) = viewModelScope.launch {
        told(Action.CARD_NEW_TERM, debts.putInNewTerm(accountId, said, part)).let { (text, error) -> done(text, error) }
    }

    private fun told(action: Action, result: RuleResult<*>): Pair<Int, Boolean> = ActionMessages.of(action, result) to (result is RuleResult.Rejected)
}

/**
 * FR-ACC-038, UI-ACC-009: how something that a card owes without installments is paid: what is paid each month or how many
 * are left, since either one says the other. Its button is the confirmation of the change (SRC L60), under what it changes.
 */
@Composable
fun DeferSheet(view: Deferrable, onConfirm: (CardPart, String?) -> Unit, onDismiss: () -> Unit, proposedMinor: Long = view.owedMinor) {
    val display = LocalDisplay.current
    val format = display.format
    val purchase = view.purchase
    var amount by rememberSaveable { mutableStateOf(AmountKeys.plain(proposedMinor, format)) }
    var paid by rememberSaveable { mutableStateOf("") }
    var left by rememberSaveable { mutableStateOf("") }
    // Of a purchase the user knows in how many it is; of an old debt, what they pay.
    var byLeft by rememberSaveable { mutableStateOf(purchase != null) }
    var advance by rememberSaveable { mutableStateOf(purchase?.advance == true) }
    var interest by rememberSaveable { mutableStateOf(true) }
    // Empty for that of the card.
    var rate by rememberSaveable { mutableStateOf("") }
    var monthPaid by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var more by rememberSaveable { mutableStateOf(false) }

    val rateProblem = if (interest) RateInput.problem(rate, format) else null
    val said = CardPart(
        amountMinor = if (purchase == null) parseMinor(format, amount) ?: 0 else view.owedMinor,
        paidMinor = if (byLeft) null else parseMinor(format, paid)?.takeIf { it > 0 }, installments = if (byLeft) left.toIntOrNull() else null,
        advance = advance, ratePercent = if (interest) rate.ifEmpty { null }?.let { RateInput.value(it, format) } else BigDecimal.ZERO,
    )
    val complete = said.amountMinor > 0 && rateProblem == null && (said.paidMinor != null || said.installments != null)
    val closed = if (complete) view.closedPayment(said) else null
    val part = said.copy(monthPaid = monthPaid && closed != null)
    val checked = if (complete) view.plan(part) else null
    val plan = (checked as? RuleResult.Ok)?.value
    val notice = LocalNotice.current
    val keep = keepLanguage()

    @Composable
    fun each() = AmountField(if (byLeft) plan?.let { AmountKeys.plain(it.eachMinor, format) }.orEmpty() else paid, { paid = it; byLeft = false },
        stringResource(R.string.def_paid), Modifier.fillMaxWidth().testTag("defer-paid"), currency = view.currency)
    @Composable
    fun count() = AppTextField(if (byLeft) left else plan?.installments?.size?.toString().orEmpty(), { left = it; byLeft = true },
        stringResource(if (purchase == null) R.string.def_left else R.string.trx_installments), Modifier.fillMaxWidth().testTag("defer-left"),
        keyboard = KeyboardType.Number, text = TextSpec.number(2, 1..Transactions.MAX_INSTALLMENTS, required = false))

    FormSheet(onDismiss, holds = listOf(amount, paid, left, advance, interest, rate, monthPaid, name)) {
        keep {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().testTag("defer"),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Text(stringResource(R.string.def_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.def_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (purchase == null) {
                    AmountField(amount, { amount = it }, stringResource(R.string.def_amount), Modifier.fillMaxWidth().testTag("defer-amount"),
                        hint = stringResource(R.string.def_amount_hint, display.shown(view.owedMinor, view.currency)), currency = view.currency)
                    if (said.amountMinor != view.owedMinor) AppChip(stringResource(R.string.def_all), false, { amount = AmountKeys.plain(view.owedMinor, format) }, Modifier.testTag("defer-all"))
                    // It only matters when the card charges its cash advances another rate.
                    if (view.terms.advances.compareTo(view.terms.purchases) != 0) Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        AppChip(stringResource(R.string.def_purchase), !advance, { advance = false }, Modifier.testTag("defer-purchase"))
                        AppChip(stringResource(R.string.acc_card_advance), advance, { advance = true }, Modifier.testTag("defer-advance"))
                    }
                    each()
                    count()
                } else {
                    Text(stringResource(R.string.def_owed, display.shown(view.owedMinor, view.currency)), Modifier.testTag("defer-owed"), style = MaterialTheme.typography.bodyLarge)
                    count()
                    each()
                }
                if (checked is RuleResult.Rejected) Text(stringResource(UserMessages.refusal(checked.violation.ruleId, checked.violation.detail)), Modifier.testTag("defer-problem"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                else Explanation(R.string.def_either, "defer-either")
                val ofCard = RateInput.text((if (advance) view.terms.advances else view.terms.purchases).movePointRight(2).setScale(Rates.DECIMALS, RoundingMode.HALF_UP), format)
                SwitchRow(stringResource(R.string.trx_interest), interest, { interest = it }, Modifier.testTag("defer-interest"),
                    description = if (interest && rate.isEmpty()) stringResource(R.string.def_card_rate, ofCard) else null)
                if (closed != null) SwitchRow(stringResource(R.string.def_month_paid, longDate(closed.toString())), monthPaid, { monthPaid = it }, Modifier.testTag("defer-month-paid"), description = stringResource(R.string.def_month_paid_hint))
                if (!more) QuietButton(stringResource(R.string.def_more), { more = true }, Modifier.testTag("defer-more"))
                if (more && interest) RateField(rate, { rate = it }, RateType.MV, stringResource(R.string.def_rate), stringResource(R.string.def_rate_hint), "defer-rate")
                if (more && purchase == null) AppTextField(name, { name = it }, stringResource(R.string.def_name), Modifier.fillMaxWidth().testTag("defer-name"), hint = stringResource(R.string.def_name_hint), text = TextSpec.name(required = false))
                if (plan != null) {
                    PlanLines(plan.installments, plan.terms, view.currency)
                    PaymentChanges(remember(view, plan) { view.book.changes(view.after(plan)) }, view.currency)
                }
                PrimaryButton(stringResource(R.string.def_title), {
                    when {
                        said.amountMinor <= 0 -> notice.show(R.string.msg_c_amount_malformed, true)
                        rateProblem != null -> notice.show(rateProblem, true)
                        checked == null -> notice.show(R.string.def_either, true)
                        checked is RuleResult.Rejected -> notice.show(UserMessages.refusal(checked.violation.ruleId, checked.violation.detail), true)
                        else -> onConfirm(part, name.trim().ifEmpty { null })
                    }
                }, Modifier.fillMaxWidth().testTag("defer-confirm"), icon = "act_check")
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
}

/** The [DeferSheet] of the card [accountId], or of its purchase or cash advance [transactionId], at work; [proposedMinor] is what it starts with. */
@Composable
fun DeferRoute(accountId: String, transactionId: String? = null, proposedMinor: Long? = null, onDone: () -> Unit, model: CardDebtViewModel = viewModel()) {
    val notice = LocalNotice.current
    // One id for all it is asked, so that touching twice never plans it twice.
    val id = rememberSaveable { UUID.randomUUID().toString() }
    var view by remember { mutableStateOf<Deferrable?>(null) }
    var sent by remember { mutableStateOf(false) }
    LaunchedEffect(accountId, transactionId) {
        model.open(accountId, transactionId) { found -> if (found != null) view = found else { notice.show(R.string.def_nothing, true); onDone() } }
    }
    val shown = view ?: return
    DeferSheet(shown, proposedMinor = minOf(proposedMinor ?: shown.owedMinor, shown.owedMinor), onDismiss = onDone, onConfirm = { part, name ->
        if (!sent) {
            sent = true
            model.put(CardPartInput(accountId, part, transactionId, name, id)) { text, planId ->
                sent = false
                if (planId == null) notice.show(text, true) else { onDone(); notice.undoable(text) { model.takeBack(planId) } }
            }
        }
    })
}
