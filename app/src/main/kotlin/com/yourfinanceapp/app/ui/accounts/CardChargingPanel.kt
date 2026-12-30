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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.accounts.domain.AccountUseCases
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.planned.domain.ChargeablePlan
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.common.rememberForm
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.SwitchRow
import com.yourfinanceapp.app.ui.components.TextSpec
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.CardCharging
import com.yourfinanceapp.rules.account.CardPlan
import com.yourfinanceapp.rules.interest.PlanMethod
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.Transactions
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch

/** How a credit card charges, its [plans] with interest still pending, and what its next installments add up to, all of them. */
data class ChargingView(val currency: String, val charging: CardCharging, val plans: List<ChargeablePlan> = emptyList(), val nextMinor: Long = 0) {
    /** FR-ACC-034. */
    val asks: Boolean get() = charging.asks(plans.map { CardPlan(it.terms, it.pending.size) })

    /** What the next installments would add up to if what is pending were charged as [other] says; null when none of it would change. */
    fun next(other: CardCharging): Long? {
        val changed = plans.map { it to it.again(other) }.filter { (plan, again) -> again.terms != plan.terms }.ifEmpty { return null }
        return nextMinor + changed.sumOf { (plan, again) -> again.installments.first().amountMinor - plan.pending.first().amountMinor }
    }
}

@HiltViewModel
class CardChargingViewModel @Inject constructor(private val db: AppDatabase, private val accounts: AccountUseCases) : ViewModel() {
    /** Null while it is read, and for anything that is not an enabled credit card. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(accountId: String): Flow<ChargingView?> = combine(db.ledger().observeAccounts(), db.plans().observeOccurrences()) { list, _ -> list.firstOrNull { it.id == accountId } }.mapLatest { card ->
        if (card == null || card.disabled || card.type != AccountType.CREDIT_CARD.code) null
        else ChargingView(card.currency, card.charging, accounts.chargeable(accountId), db.plans().nextInstallmentsMinor(accountId))
    }

    fun save(accountId: String, charging: CardCharging, pendingToo: Boolean, done: (Int?) -> Unit) = viewModelScope.launch {
        done((accounts.setCharging(accountId, charging, pendingToo) as? RuleResult.Rejected)?.let { UserMessages.refusal(it.violation.ruleId, it.violation.detail) })
    }
}

/** How the bank charges as the user says it (UI-ACC-007): nothing is required, and a number left empty is chosen each time. */
class ChargingForm {
    var method by mutableStateOf(PlanMethod.FIXED_INSTALLMENT)
    var firstInterestFree by mutableStateOf(false)
    var advances by mutableStateOf("")
    var abroad by mutableStateOf("")
    var purchases by mutableStateOf("")
    var interestInOne by mutableStateOf(false)
    var pendingToo by mutableStateOf(false)

    fun fill(charging: CardCharging) {
        method = charging.method ?: PlanMethod.FIXED_INSTALLMENT
        firstInterestFree = charging.firstInterestFree
        advances = charging.advanceInstallments?.toString().orEmpty()
        abroad = charging.abroadInstallments?.toString().orEmpty()
        purchases = charging.purchaseInstallments?.toString().orEmpty()
        interestInOne = charging.interestInOne
    }

    fun charging() = CardCharging(method, firstInterestFree, advances.toIntOrNull(), abroad.toIntOrNull(), purchases.toIntOrNull(), interestInOne)
}

/** UI-ACC-007: how the card charges or, while nobody said it and something pending goes down, the question of FR-ACC-034. */
@Composable
fun ChargingPanel(view: ChargingView, onSame: () -> Unit, onDown: () -> Unit, onEdit: () -> Unit) = AppCard(Modifier.fillMaxWidth().testTag("card-charging")) {
    val charging = view.charging
    Text(stringResource(if (view.asks) R.string.card_charging_ask else R.string.card_charging), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    if (view.asks) {
        Text(stringResource(R.string.card_charging_ask_hint), Modifier.testTag("charging-ask"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        PrimaryButton(stringResource(R.string.card_charging_yes), onSame, Modifier.fillMaxWidth().testTag("charging-yes"), icon = "act_check")
        SecondaryButton(stringResource(R.string.card_charging_no), onDown, Modifier.fillMaxWidth().testTag("charging-no"))
        return@AppCard
    }
    Text(stringResource(if (charging.method == PlanMethod.CONSTANT_PRINCIPAL) R.string.card_charging_down else R.string.card_charging_same), Modifier.testTag("charging-method"), style = MaterialTheme.typography.bodyMedium)
    @Composable
    fun number(label: Int, installments: Int?, tag: String) {
        if (installments != null) Text("${stringResource(label)}: ${pluralStringResource(R.plurals.installments_count, installments, installments)}", Modifier.testTag("charging-$tag"), style = MaterialTheme.typography.bodyMedium)
    }
    if (charging.firstInterestFree) Text(stringResource(R.string.card_charging_first), Modifier.testTag("charging-first"), style = MaterialTheme.typography.bodyMedium)
    number(R.string.card_charging_advances, charging.advanceInstallments, "advances")
    number(R.string.card_charging_abroad, charging.abroadInstallments, "abroad")
    number(R.string.card_charging_purchases, charging.purchaseInstallments, "purchases")
    if (charging.interestInOne) Text(stringResource(R.string.card_charging_one), Modifier.testTag("charging-one"), style = MaterialTheme.typography.bodyMedium)
    QuietButton(stringResource(R.string.action_edit), onEdit, Modifier.testTag("charging-edit"))
}

/** FR-ACC-033, UI-ACC-007: what is different in the user's bank, and what pending installments become with it. */
@Composable
fun ChargingSheet(view: ChargingView, onSave: (CardCharging, pendingToo: Boolean) -> Unit, onDismiss: () -> Unit) {
    val form = rememberForm { ChargingForm().also { it.fill(view.charging) } }
    val notice = LocalNotice.current
    val keep = keepLanguage()
    FormSheet(onDismiss, holds = listOf(form.charging(), form.pendingToo)) {
        keep {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().testTag("charging-sheet"),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Text(stringResource(R.string.card_charging), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Hint(R.string.card_charging_intro)
                Way(R.string.card_charging_same, R.string.card_charging_same_example, form.method == PlanMethod.FIXED_INSTALLMENT, "charging-same") { form.method = PlanMethod.FIXED_INSTALLMENT }
                Way(R.string.card_charging_down, R.string.card_charging_down_example, form.method == PlanMethod.CONSTANT_PRINCIPAL, "charging-down") { form.method = PlanMethod.CONSTANT_PRINCIPAL }
                SwitchRow(stringResource(R.string.card_charging_first), form.firstInterestFree, { form.firstInterestFree = it }, Modifier.testTag("charging-first-free"), description = stringResource(R.string.card_charging_first_hint))
                SwitchRow(stringResource(R.string.card_charging_one), form.interestInOne, { form.interestInOne = it }, Modifier.testTag("charging-interest-in-one"), description = stringResource(R.string.card_charging_one_hint))
                Text(stringResource(R.string.card_charging_fixed), style = MaterialTheme.typography.labelLarge)
                Hint(R.string.card_charging_fixed_hint)
                NumberField(form.advances, { form.advances = it }, R.string.card_charging_advances, "charging-field-advances")
                NumberField(form.abroad, { form.abroad = it }, R.string.card_charging_abroad, "charging-field-abroad")
                NumberField(form.purchases, { form.purchases = it }, R.string.card_charging_purchases, "charging-field-purchases")
                // BR-ACC-037: what is pending changes only when the user says so, seeing what the next payment becomes.
                val next = view.next(form.charging())
                if (next != null) {
                    SwitchRow(stringResource(R.string.card_charging_pending), form.pendingToo, { form.pendingToo = it }, Modifier.testTag("charging-pending"), description = stringResource(R.string.card_charging_pending_hint))
                    if (form.pendingToo) Text(nextText(view, next), Modifier.testTag("charging-next"), style = MaterialTheme.typography.bodyMedium)
                }
                PrimaryButton(stringResource(R.string.action_save), {
                    when (val checked = form.charging().check(AccountType.CREDIT_CARD)) {
                        is RuleResult.Rejected -> notice.show(UserMessages.refusal(checked.violation.ruleId, checked.violation.detail), true)
                        is RuleResult.Ok -> onSave(checked.value, next != null && form.pendingToo)
                    }
                }, Modifier.fillMaxWidth().testTag("charging-save"), icon = "act_save")
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
}

@Composable
private fun nextText(view: ChargingView, nextMinor: Long): String {
    val display = LocalDisplay.current
    return stringResource(R.string.card_charging_next, display.shown(view.nextMinor, view.currency), display.shown(nextMinor, view.currency))
}

@Composable
private fun Hint(text: Int) = Text(stringResource(text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun NumberField(value: String, onChange: (String) -> Unit, label: Int, tag: String) =
    AppTextField(value, onChange, stringResource(label), Modifier.fillMaxWidth().testTag(tag), keyboard = KeyboardType.Number, text = TextSpec.number(2, 1..Transactions.MAX_INSTALLMENTS, required = false))

/** One of the two ways the installments can go, with an example. */
@Composable
private fun Way(title: Int, example: Int, selected: Boolean, tag: String, onClick: () -> Unit) = AppCard(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick).testTag(tag)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        RadioButton(selected, onClick = null)
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            Hint(example)
        }
    }
}

/** The [ChargingPanel] of a credit card at work: every change is asked and told (SRC L60). */
@Composable
fun CardChargingRoute(accountId: String, model: CardChargingViewModel = viewModel()) {
    val view by remember(accountId) { model.observe(accountId) }.collectAsState(null)
    val shown = view ?: return
    val notice = LocalNotice.current
    var editing by rememberSaveable { mutableStateOf(false) }
    var confirming by remember { mutableStateOf<Pair<CardCharging, Boolean>?>(null) }
    fun save(charging: CardCharging, pendingToo: Boolean) {
        model.save(accountId, charging, pendingToo) { refused -> notice.show(refused ?: R.string.card_charging_saved, refused != null); if (refused == null) editing = false }
    }
    ChargingPanel(
        shown, onSame = { confirming = shown.charging.copy(method = PlanMethod.FIXED_INSTALLMENT) to true },
        // FR-ACC-034 A1: nothing that is pending changes, so there is nothing to ask again.
        onDown = { save(shown.charging.copy(method = PlanMethod.CONSTANT_PRINCIPAL), pendingToo = false) }, onEdit = { editing = true },
    )
    if (editing) ChargingSheet(shown, onSave = { charging, pendingToo -> confirming = charging to pendingToo }, onDismiss = { editing = false })
    confirming?.let { (charging, pendingToo) ->
        val next = if (pendingToo) shown.next(charging) else null
        ConfirmDialog(
            stringResource(R.string.card_charging_confirm),
            if (next == null) stringResource(R.string.card_charging_confirm_new) else "${nextText(shown, next)}. ${stringResource(R.string.card_charging_pending_hint)}",
            stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { confirming = null; save(charging, pendingToo) }, onDismiss = { confirming = null },
        )
    }
}
