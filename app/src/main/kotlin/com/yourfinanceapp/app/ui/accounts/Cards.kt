package com.yourfinanceapp.app.ui.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.cards.domain.CardUseCases
import com.yourfinanceapp.app.cards.domain.CardView
import com.yourfinanceapp.app.cards.domain.FeeInput
import com.yourfinanceapp.app.cards.domain.FeePaid
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.dryRun
import com.yourfinanceapp.app.ui.common.Labels
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNavigator
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.common.Money
import com.yourfinanceapp.app.ui.common.rememberForm
import com.yourfinanceapp.app.ui.components.DayDialog
import com.yourfinanceapp.app.ui.components.AmountField
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.IconBadge
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.SwitchRow
import com.yourfinanceapp.app.ui.home.longDate
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.transactions.AccountOption
import com.yourfinanceapp.app.ui.transactions.loadAccountOptions
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.card.CardKind
import com.yourfinanceapp.rules.card.Cards
import com.yourfinanceapp.rules.card.FeeFrequency
import com.yourfinanceapp.rules.money.Money
import com.yourfinanceapp.rules.money.NumberFormat
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The cards of the user and what can be done with them. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class CardsViewModel @Inject constructor(private val db: AppDatabase, private val cards: CardUseCases) : ViewModel() {
    /** Null until they are read. */
    val all: StateFlow<List<CardView>?> = cards.observe().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** BR-ACC-027: the accounts a debit card can spend from; null until they are read. */
    val accounts: StateFlow<List<AccountOption>?> = db.ledger().observeAccounts().mapLatest { loadAccountOptions(db).filter { it.type.acceptsDebitCard } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun refusal(r: RuleResult<*>): Int? = (r as? RuleResult.Rejected)?.let { UserMessages.refusal(it.violation.ruleId, it.violation.detail) }

    private suspend fun write(d: CardDraft): RuleResult<String> = if (d.id == null) cards.createDebit(d.name, d.accountId, d.fee) else cards.update(d.id, d.name, d.accountId)

    /** What is wrong with it, or null when it can be saved. */
    fun check(draft: CardDraft, done: (Int?) -> Unit) = viewModelScope.launch { done(refusal(db.dryRun { write(draft) })) }
    fun save(draft: CardDraft, done: (Int?) -> Unit) = viewModelScope.launch { done(refusal(write(draft))) }
    fun delete(id: String, done: (Int?) -> Unit) = viewModelScope.launch { done(refusal(cards.delete(id))) }
    fun checkFee(id: String, fee: FeeInput?, done: (Int?) -> Unit) = viewModelScope.launch { done(refusal(db.dryRun { cards.setFee(id, fee) })) }
    fun setFee(id: String, fee: FeeInput?, done: (Int?) -> Unit) = viewModelScope.launch { done(refusal(cards.setFee(id, fee))) }
    fun payOwed(id: String, done: (RuleResult<FeePaid>) -> Unit) = viewModelScope.launch { done(cards.payOwed(id)) }
}

/** The handling fee as it is typed (BR-ACC-030): none unless the user says the card has it. */
class FeeForm(private val format: NumberFormat) {
    var has by mutableStateOf(false)
    var amount by mutableStateOf("")
    var date by mutableStateOf(LocalDate.now().let { if (it.dayOfMonth > Cards.LAST_FEE_DAY) it.plusMonths(1).withDayOfMonth(1) else it })
    var frequency by mutableStateOf(FeeFrequency.MONTHLY)

    fun fill(card: CardView) {
        has = true
        card.fee?.let { amount = format.format(it.amountMinor).replace(format.thousands.toString(), ""); date = LocalDate.parse(it.paymentDate) }
        frequency = card.frequency ?: FeeFrequency.MONTHLY
    }

    /** The fee, null without one, or that its amount is not a number above 0; the other rules are checked when it is saved. */
    fun input(name: String): RuleResult<FeeInput?> {
        if (!has) return RuleResult.ok(null)
        val value = format.parse(amount)?.takeIf { it.scale() <= Money.DECIMALS && it.signum() > 0 } ?: return RuleResult.rejected("BR-ACC-030", "amount")
        return RuleResult.ok(FeeInput(name.take(NAME), Money.toMinor(value), date, frequency))
    }

    private companion object { const val NAME = 30 }
}

private fun labelOf(frequency: FeeFrequency) = when (frequency) {
    FeeFrequency.MONTHLY -> R.string.card_fee_monthly
    FeeFrequency.QUARTERLY -> R.string.card_fee_quarterly
    FeeFrequency.YEARLY -> R.string.card_fee_yearly
}

/** FR-ACC-025: whether the card has a handling fee and, then, how much, since when and how often. */
@Composable
fun FeeFields(form: FeeForm, currency: String?, optional: Boolean = true) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    if (optional) SwitchRow(stringResource(R.string.card_fee_has), form.has, { form.has = it }, Modifier.testTag("fee-has"), description = stringResource(R.string.card_fee_has_hint))
    if (!form.has) return
    AmountField(form.amount, { form.amount = it }, stringResource(R.string.card_fee_amount) + currency?.let { " ($it)" }.orEmpty(), Modifier.fillMaxWidth().testTag("fee-amount"), hint = stringResource(R.string.card_fee_amount_hint))
    SecondaryButton("${stringResource(R.string.card_fee_first)}: ${longDate(form.date.toString())}", { choosing = true }, Modifier.fillMaxWidth().testTag("fee-date"), icon = "nav_planned_payments")
    Text(stringResource(R.string.card_fee_first_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(stringResource(R.string.card_fee_frequency), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        FeeFrequency.entries.forEach { f -> AppChip(stringResource(labelOf(f)), f == form.frequency, { form.frequency = f }, Modifier.testTag("fee-${f.code}")) }
    }
    if (choosing) DayDialog(form.date, onPick = { form.date = it; choosing = false }, onDismiss = { choosing = false })
}

/** The handling fee of a card: how much and when, what is owed of it, and what can be done (FR-ACC-025, FR-ACC-026). */
@Composable
fun FeePanel(card: CardView, onPay: () -> Unit, onEdit: () -> Unit, onRemove: () -> Unit, onPayments: () -> Unit) = AppCard(Modifier.fillMaxWidth().testTag("card-fee")) {
    Text(stringResource(R.string.card_fee), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    val fee = card.fee
    if (fee == null) {
        Text(stringResource(R.string.card_fee_has_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SecondaryButton(stringResource(R.string.card_fee_add), onEdit, Modifier.fillMaxWidth().testTag("fee-add"), icon = "act_add")
        return@AppCard
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(labelOf(card.frequency ?: FeeFrequency.MONTHLY)), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Money(fee.amountMinor, fee.currency)
    }
    card.nextCharge?.let { Text("${stringResource(R.string.card_fee_next)}: ${longDate(it.toString())}", Modifier.testTag("fee-next"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    val owed = card.owed
    if (owed != null && owed.charges.isNotEmpty()) {
        Text(pluralStringResource(R.plurals.card_fee_owed, owed.charges.size, owed.charges.size), Modifier.testTag("fee-owed-count"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.error)
        Money(owed.totalMinor, fee.currency, Modifier.testTag("fee-owed"), style = MaterialTheme.typography.headlineSmall)
        if (owed.covered.size < owed.charges.size) {
            Text(
                if (owed.covered.isEmpty()) stringResource(R.string.msg_c_fee_not_enough) else stringResource(R.string.card_fee_reaches, owed.covered.size, owed.charges.size),
                Modifier.testTag("fee-reaches"), style = MaterialTheme.typography.bodySmall,
            )
        }
        PrimaryButton(stringResource(R.string.card_fee_pay), onPay, Modifier.fillMaxWidth().testTag("fee-pay"), icon = "act_check", enabled = owed.covered.isNotEmpty())
    }
    Text(stringResource(R.string.card_fee_adds_up), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        QuietButton(stringResource(R.string.action_edit), onEdit, Modifier.testTag("fee-edit"))
        QuietButton(stringResource(R.string.card_fee_payments), onPayments, Modifier.testTag("fee-payments"))
        QuietButton(stringResource(R.string.card_fee_remove), onRemove, Modifier.testTag("fee-remove"))
    }
}

/** The [FeePanel] of a card at work: every change is asked and told (SRC L60). */
@Composable
fun FeeRoute(card: CardView, model: CardsViewModel) {
    val notice = LocalNotice.current
    val navigator = LocalNavigator.current
    val display = LocalDisplay.current
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    FeePanel(card, onPay = { asking = "pay" }, onEdit = { editing = true }, onRemove = { asking = "remove" }, onPayments = { card.fee?.let { navigator.open(Route.PlannedDetail(it.id)) } })
    if (editing) FeeSheet(card, model) { editing = false }
    val owed = card.owed
    if (asking == "pay" && owed != null) {
        ConfirmDialog(
            stringResource(R.string.card_fee_confirm_pay), stringResource(R.string.card_fee_confirm_pay_body, display.shown(owed.coveredMinor, card.fee!!.currency), card.charged?.name.orEmpty()),
            stringResource(R.string.card_fee_pay), stringResource(R.string.action_cancel),
            onConfirm = {
                asking = null
                model.payOwed(card.id) { r ->
                    when (r) {
                        is RuleResult.Ok -> notice.show(if (r.value.paid == r.value.total) R.string.card_fee_paid else R.string.card_fee_paid_part, false)
                        is RuleResult.Rejected -> notice.show(UserMessages.refusal(r.violation.ruleId, r.violation.detail), true)
                    }
                }
            },
            onDismiss = { asking = null },
        )
    }
    if (asking == "remove") {
        ConfirmDialog(
            stringResource(R.string.card_fee_confirm_remove), stringResource(R.string.card_fee_confirm_remove_body), stringResource(R.string.card_fee_remove), stringResource(R.string.action_cancel),
            onConfirm = { asking = null; model.setFee(card.id, null) { refused -> notice.show(refused ?: R.string.card_fee_removed, refused != null) } },
            onDismiss = { asking = null }, destructive = true,
        )
    }
}

/** The fee of a card that exists, added or changed. */
@Composable
private fun FeeSheet(card: CardView, model: CardsViewModel, onClose: () -> Unit) {
    val format = LocalDisplay.current.format
    val notice = LocalNotice.current
    val form = rememberForm(format) { FeeForm(format).also { it.fill(card) } }
    var asking by remember { mutableStateOf<FeeInput?>(null) }
    val name = card.fee?.name ?: stringResource(R.string.card_fee_name, card.name)
    val keep = keepLanguage()
    val before = remember(card.fee, format) { FeeForm(format).also { it.fill(card) } }
    FormSheet(onClose, dirty = form.amount != before.amount || form.date != before.date || form.frequency != before.frequency) {
        keep {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().testTag("fee-sheet"),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Text(stringResource(R.string.card_fee), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                FeeFields(form, card.charged?.currency, optional = false)
                PrimaryButton(stringResource(R.string.action_save), {
                    when (val input = form.input(name)) {
                        is RuleResult.Rejected -> notice.show(UserMessages.refusal(input.violation.ruleId, input.violation.detail), true)
                        is RuleResult.Ok -> model.checkFee(card.id, input.value) { refused -> if (refused != null) notice.show(refused, true) else asking = input.value }
                    }
                }, Modifier.fillMaxWidth().testTag("fee-save"), icon = "act_save")
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
    asking?.let { fee ->
        ConfirmDialog(stringResource(R.string.card_fee_confirm), stringResource(R.string.card_fee_confirm_body), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { asking = null; model.setFee(card.id, fee) { refused -> notice.show(refused ?: R.string.card_fee_saved, refused != null); if (refused == null) onClose() } }, onDismiss = { asking = null })
    }
}

/** A debit card in a list: its name, the account it spends from and what is owed of its fee. */
@Composable
fun CardRow(card: CardView, modifier: Modifier = Modifier, onClick: () -> Unit) = AppCard(modifier.fillMaxWidth().testTag("card-row-${card.id}"), onClick = onClick) {
    val credit = card.kind == CardKind.CREDIT
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconBadge(Labels.accountIcon("credit_card"), MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
        Spacer(Modifier.width(Spacing.m))
        Column(Modifier.weight(1f)) {
            Text(card.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val kind = stringResource(if (credit) R.string.method_credit_card else R.string.method_debit_card)
            val rest = if (!credit) card.account?.name.orEmpty() else if (card.charged?.disabled == true) stringResource(R.string.acc_disabled_label) else null
            Text(listOfNotNull(kind, rest).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        // A credit card says what it owes; a debit one, what is owed of its fee.
        val debt = card.charged?.takeIf { credit }?.let { maxOf(0, -it.balanceMinor) } ?: 0
        val owed = if (credit) debt else card.owed?.totalMinor ?: 0
        if (owed > 0) Column(horizontalAlignment = Alignment.End) {
            Money(owed, card.charged!!.currency, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
            Text(stringResource(if (credit) R.string.dbt_you_owe else R.string.card_fee), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** In the detail of an account: how a credit card charges and its fee, or the debit cards that spend from it and the credit cards paid from it (DEC-310). */
@Composable
fun AccountCardsRoute(accountId: String, model: CardsViewModel = viewModel()) {
    val cards by model.all.collectAsState()
    val navigator = LocalNavigator.current
    val credit = cards?.firstOrNull { it.kind == CardKind.CREDIT && it.id == accountId }
    if (credit != null) {
        CardChargingRoute(accountId)
        return FeeRoute(credit, model)
    }
    val mine = cards.orEmpty().filter { it.card.accountId == accountId }
    if (mine.isNotEmpty()) Column(Modifier.testTag("account-cards"), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Text(stringResource(R.string.card_section), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        mine.forEach { CardRow(it) { navigator.open(if (it.kind == CardKind.CREDIT) Route.AccountDetail(it.id) else Route.Card(it.id)) } }
    }
}

/** UI-ACC-005: a debit card, the account it spends from and its handling fee. */
@Composable
fun CardRoute(cardId: String, model: CardsViewModel = viewModel()) {
    val cards by model.all.collectAsState()
    val accounts by model.accounts.collectAsState()
    val navigator = LocalNavigator.current
    val notice = LocalNotice.current
    var editing by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val card = cards?.firstOrNull { it.id == cardId }
    // A card that is gone, here or on another device, leaves its detail.
    LaunchedEffect(cards != null && card == null) { if (cards != null && card == null) navigator.back() }
    if (card == null) return
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("card-detail"), verticalArrangement = Arrangement.spacedBy(Spacing.l)) {
        AppCard(Modifier.fillMaxWidth()) {
            Text(card.name, Modifier.testTag("card-name"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.acc_debit_confirm_body, card.account?.name.orEmpty()), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            card.account?.let { a ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(a.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Money(a.balanceMinor, a.currency)
                }
                QuietButton(stringResource(R.string.card_see_account), { navigator.open(Route.AccountDetail(a.id)) }, Modifier.testTag("card-account"))
            }
        }
        FeeRoute(card, model)
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            SecondaryButton(stringResource(R.string.action_edit), { editing = true }, Modifier.weight(1f).testTag("card-edit"), icon = "act_edit")
            SecondaryButton(stringResource(R.string.action_delete), { deleting = true }, Modifier.weight(1f).testTag("card-delete"), icon = "act_delete")
        }
        Spacer(Modifier.navigationBarsPadding())
    }
    if (editing) DebitCardSheet(accounts.orEmpty(), rememberDebitCardMaker(model), onSaved = { editing = false }, onDismiss = { editing = false }, editing = card)
    if (deleting) {
        ConfirmDialog(
            stringResource(R.string.card_confirm_delete), stringResource(R.string.card_confirm_delete_body), stringResource(R.string.action_delete), stringResource(R.string.action_cancel),
            onConfirm = { deleting = false; model.delete(card.id) { refused -> notice.show(refused ?: R.string.card_deleted, refused != null) } },
            onDismiss = { deleting = false }, destructive = true,
        )
    }
}
