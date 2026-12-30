package com.yourfinanceapp.app.ui.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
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
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.ActionMessages
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.DataChanges
import com.yourfinanceapp.app.currencies.domain.recordParts
import com.yourfinanceapp.app.transactions.domain.CardPaymentInput
import com.yourfinanceapp.app.transactions.domain.TransactionUseCases
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.AmountField
import com.yourfinanceapp.app.ui.components.AmountKeys
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.ChoiceCard
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.RateInput
import com.yourfinanceapp.app.ui.components.SearchSheet
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.SheetRow
import com.yourfinanceapp.app.ui.currencies.RecordedNote
import com.yourfinanceapp.app.ui.currencies.rememberExchange
import com.yourfinanceapp.app.ui.debts.parseMinor
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.transactions.AccountOption
import com.yourfinanceapp.app.ui.transactions.AccountPicker
import com.yourfinanceapp.app.ui.transactions.ExtraInterest
import com.yourfinanceapp.app.ui.transactions.PaymentChanges
import com.yourfinanceapp.app.ui.transactions.loadAccountOptions
import com.yourfinanceapp.app.ui.transactions.nowText
import com.yourfinanceapp.app.ui.transactions.overText
import com.yourfinanceapp.app.ui.transactions.payer
import com.yourfinanceapp.app.ui.transactions.undone
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.Billed
import com.yourfinanceapp.rules.account.BilledAs
import com.yourfinanceapp.rules.account.CardBilling
import com.yourfinanceapp.rules.account.CardBook
import com.yourfinanceapp.rules.account.CardCharging
import com.yourfinanceapp.rules.account.CardPaid
import com.yourfinanceapp.rules.account.CardPay
import com.yourfinanceapp.rules.account.CardPayments
import com.yourfinanceapp.rules.account.ChargingWay
import com.yourfinanceapp.rules.account.PlanInCourse
import com.yourfinanceapp.rules.account.ShownCharging
import com.yourfinanceapp.rules.interest.PrepayMode
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch

/**
 * FR-ACC-042: what the credit card [cardId] owes, its [debts] by name, and the [accounts] that can pay it; [usualId] is the one
 * proposed first (BR-ACC-028). [charging] is how it charges its [plans], by the id of their charge.
 */
data class CardToPay(
    val cardId: String, val currency: String, val book: CardBook, val debts: List<CardPurchase>, val accounts: List<AccountOption>, val usualId: String?,
    val charging: CardCharging = CardCharging(), val plans: Map<String, PlanInCourse> = emptyMap(),
) {
    /** FR-ACC-044: another way of charging that [amountMinor] shows. */
    fun showing(amountMinor: Long): ShownCharging? = ShownCharging.of(amountMinor, book, charging, plans)
}

/** Why the user pays another amount: their bank always charges in another way (BR-ACC-048), it asked for it only this time (BR-ACC-046), or they want to (BR-ACC-044). */
enum class Why { ALWAYS, BANK, OWN }

/**
 * What the user says of the payment. [amount] is null while it is the minimum one, which can change while it is seen; so are
 * [accountId], for the one proposed, and [why] it is another amount, while it is as the amount suggests.
 */
class CardPaymentForm(amount: String? = null, mode: PrepayMode = PrepayMode.FEWER, first: String? = null, accountId: String? = null, why: Why? = null) {
    var amount by mutableStateOf(amount)
    var mode by mutableStateOf(mode)
    var first by mutableStateOf(first)
    var accountId by mutableStateOf(accountId)
    var why by mutableStateOf(why)

    companion object {
        val Saver = listSaver<CardPaymentForm, String?>(
            save = { listOf(it.amount, it.mode.name, it.first, it.accountId, it.why?.name) },
            restore = { (amount, mode, first, accountId, why) -> CardPaymentForm(amount, PrepayMode.valueOf(mode!!), first, accountId, why?.let(Why::valueOf)) },
        )
    }
}

/**
 * BR-ACC-046: an [amountMinor] that is neither the minimum payment nor everything, which can be what the bank charged. [read]
 * is what it says of the interest then, null when it cannot be interest, and so something was not recorded; and [shown], the
 * other way of charging that it shows (BR-ACC-048).
 */
private class OtherAmount(val amountMinor: Long, val above: Boolean, val read: BilledAs?, val asked: Boolean, val shown: ShownCharging?) {
    fun canBe(why: Why): Boolean = when (why) {
        Why.ALWAYS -> shown != null
        // Below, an amount that cannot be interest is a part of the payment.
        Why.BANK -> read != null || above && asked
        Why.OWN -> true
    }
    val proposed: Why get() = if (shown != null) Why.ALWAYS else if (read?.proposed == true) Why.BANK else Why.OWN
}

@HiltViewModel
class PayCardViewModel @Inject constructor(
    private val db: AppDatabase, private val accounts: AccountUseCases, private val transactions: TransactionUseCases, private val names: DefaultCategoryNames,
) : ViewModel() {
    /** Null for anything that is not a credit card. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(cardId: String): Flow<CardToPay?> = DataChanges.observe(db).mapLatest {
        val book = accounts.cardBook(cardId) ?: return@mapLatest null
        val card = db.ledger().account(cardId)!!
        CardToPay(cardId, card.currency, book, db.purchasesOf(cardId, book, names), loadAccountOptions(db).filter { !it.type.isDebt }, accounts.usualPayer(cardId), card.charging, accounts.chargeable(cardId))
    }

    /** What to tell and, once it is paid, the id that takes it back. Before it the card [charging] is what the user accepted, if anything (FR-ACC-044). */
    fun pay(input: CardPaymentInput, charging: CardCharging?, done: (Int, String?) -> Unit) = viewModelScope.launch {
        val r = learning(input.cardId, charging) { transactions.payCard(input) }
        done(ActionMessages.of(Action.CARD_PAID, r), (r as? RuleResult.Ok)?.value)
    }

    private suspend fun learning(cardId: String, charging: CardCharging?, then: suspend () -> RuleResult<String>): RuleResult<String> =
        if (charging == null) then() else accounts.learnCharging(cardId, charging, then)

    suspend fun undo(id: String): Pair<Int, Boolean> = transactions.undone(id)

    /** FR-ACC-043: the statement of the card has what the bank [billed] besides [askedMinor], or nothing, once the card is [charging] as the user accepted, if they did; what to tell, and whether it failed. */
    fun say(cardId: String, billed: Billed?, askedMinor: Long, charging: CardCharging?, done: (Int, Boolean) -> Unit) = viewModelScope.launch {
        // What the statement asks for is already what the card calculates in that way.
        val r = learning(cardId, charging) { if (charging != null && billed == null) RuleResult.ok(cardId) else accounts.sayStatement(cardId, billed, askedMinor) }
        done(ActionMessages.of(Action.CARD_STATEMENT, r), r is RuleResult.Rejected)
    }
}

/**
 * FR-ACC-042, UI-ACC-013: a credit card paid whole. The minimum payment is already there; with another amount it asks whether
 * it is what the bank charged, or how it always charges (FR-ACC-044), or, with less, a part of it and, with more, how the rest
 * lowers the debt. Its button is the confirmation of the payment (SRC L60), under what changes with it. [onConfirm] also gets
 * how the card charges from then on, when the user accepted another way.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PayCardSheet(view: CardToPay, form: CardPaymentForm, onConfirm: (CardPaymentInput, CardCharging?) -> Unit, onNewAccount: () -> Unit, onDismiss: () -> Unit) {
    val display = LocalDisplay.current
    val format = display.format
    val (book, currency) = view.book to view.currency
    @Composable
    fun shown(minor: Long) = display.shown(minor, currency)

    val minimum = book.payments.first()
    val everything = remember(book) { CardPayments.everythingMinor(book) }
    val typed = if (form.amount == null) minimum.amountMinor else parseMinor(format, form.amount!!)
    // One that was paid on another device is no longer there to be chosen.
    val first = form.first?.takeIf { id -> id == CardPayments.REST || book.charges.any { it.id == id } }
    val other = remember(view, typed) {
        typed?.takeIf { it > 0 && it != minimum.amountMinor && it != everything }?.let { OtherAmount(it, it > minimum.amountMinor, CardBilling.read(book, it), CardBilling.asks(book), view.showing(it)) }
    }
    val why = other?.run { form.why?.takeIf(::canBe) ?: proposed } ?: Why.OWN
    val always = other?.shown?.takeIf { why == Why.ALWAYS }
    // Paying waits for what was not recorded.
    val unrecorded = why == Why.BANK && other!!.read == null
    val said = CardPay(typed ?: 0, form.mode, first, if (always != null) always.billed(typed!!) else if (why == Why.BANK) other!!.read?.billed else null)
    val owed = always?.book ?: book
    val checked = when {
        said.amountMinor == 0L -> null
        unrecorded -> RuleResult.rejected(CardBilling.RULE, "not_interest")
        else -> remember(owed, said) { CardPayments.pay(owed, said) }
    }
    val paid = (checked as? RuleResult.Ok)?.value

    val payerId = form.accountId ?: view.accounts.payer(currency, typed ?: 0, view.usualId)
    val account = view.accounts.firstOrNull { it.id == payerId }
    val exchange = rememberExchange(currency, account?.currency)
    val interestMinor = paid?.let { it.interestMinor + it.lateInterestMinor }
    val parts = paid?.let { exchange.recordParts(it.transferMinor, interestMinor!!) }
    val leavesMinor = (parts as? RuleResult.Ok)?.value?.let { (debt, interest) -> debt + interest }
    val short = account?.overText(leavesMinor)
    var choosing by rememberSaveable { mutableStateOf<String?>(null) }
    val notice = LocalNotice.current
    val keep = keepLanguage()

    @Composable
    fun quiet(text: String, tag: String) = Text(text, Modifier.testTag(tag), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

    FormSheet(onDismiss, holds = listOf(form.amount, form.mode, form.first, form.accountId, form.why)) {
        keep {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().testTag("pay-card"),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Text(stringResource(R.string.acc_card_pay), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                AmountField(form.amount ?: AmountKeys.plain(minimum.amountMinor, format), { form.amount = it }, stringResource(R.string.pay_amount), Modifier.fillMaxWidth().testTag("pay-amount"), currency = currency,
                    error = (checked as? RuleResult.Rejected)?.takeIf { !unrecorded }?.let { stringResource(UserMessages.refusal(it.violation.ruleId, it.violation.detail)) })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    AppChip(stringResource(R.string.pay_minimum, shown(minimum.amountMinor)), typed == minimum.amountMinor, { form.amount = null }, Modifier.testTag("pay-minimum"))
                    if (everything != minimum.amountMinor) AppChip(stringResource(R.string.pay_everything, shown(everything)), typed == everything, { form.amount = AmountKeys.plain(everything, format) }, Modifier.testTag("pay-everything"))
                }
                PayBy(minimum, book.today, "pay-by")
                if (minimum.lateMinor > 0) quiet(
                    book.lateInterestEstimateMinor.let { about -> if (about > 0) stringResource(R.string.pay_late_about, shown(minimum.lateMinor), shown(about)) else stringResource(R.string.pay_late, shown(minimum.lateMinor)) },
                    "pay-late",
                )
                if (other != null) WhyAnother(view, other, first, form, why)
                if (paid != null) {
                    if (paid.aheadMinor > 0) {
                        // Without anything to choose, only what it saves is said.
                        if (other == null) ExtraInterest(-paid.savedInterestMinor, currency, "pay-saved")
                        if (paid.order.size > 1 && paid.after.cost.owedMinor > 0) SecondaryButton(stringResource(R.string.pay_first, view.nameOf(paid.order.first())), { choosing = "debt" }, Modifier.fillMaxWidth().testTag("pay-first"), icon = "nav_records")
                        Text(stringResource(R.string.pay_ahead, shown(paid.aheadMinor)), Modifier.testTag("pay-ahead"), style = MaterialTheme.typography.bodyMedium)
                    }
                    quiet(
                        when {
                            interestMinor == 0L -> stringResource(R.string.trx_pays_debt)
                            paid.transferMinor == 0L -> stringResource(R.string.pln_pay_only_interest)
                            else -> stringResource(R.string.pay_interest, shown(interestMinor!!))
                        },
                        "pay-interest",
                    )
                }
                SecondaryButton("${stringResource(R.string.pln_pay_from)}: ${account?.name ?: stringResource(R.string.entry_choose)}", { choosing = "account" }, Modifier.fillMaxWidth().testTag("pay-account"), icon = "nav_accounts")
                if (account != null) Text(account.nowText(), Modifier.testTag("pay-balance"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (exchange != null && !exchange.loading && parts != null) RecordedNote(exchange, leavesMinor?.let { RuleResult.ok(it) } ?: parts as RuleResult.Rejected, R.string.cur_leaves_as, tag = "pay-converted")
                if (short != null) Text(short, Modifier.testTag("pay-short"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                if (paid != null) {
                    PaymentChanges(remember(book, paid) { book.changes(paid.after) }, currency)
                    if (paid.after.payments.isEmpty()) Text(
                        if (paid.after.balanceMinor > 0) stringResource(R.string.pay_in_favor, shown(paid.after.balanceMinor)) else stringResource(R.string.pay_nothing_left),
                        Modifier.testTag("pay-nothing-left"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                    )
                }
                PrimaryButton(stringResource(R.string.acc_card_pay), {
                    when {
                        checked == null -> notice.show(R.string.msg_c_amount_malformed, true)
                        checked is RuleResult.Rejected -> notice.show(UserMessages.refusal(checked.violation.ruleId, checked.violation.detail), true)
                        account == null -> notice.show(if (view.accounts.isEmpty()) R.string.pln_pay_no_account else R.string.msg_c_account_missing, true)
                        parts is RuleResult.Rejected -> notice.show(UserMessages.refusal(parts.violation.ruleId, parts.violation.detail), true)
                        short != null -> notice.show(if (leavesMinor!! <= account.balanceMinor) R.string.msg_pck_in_pockets else R.string.msg_c_insufficient_balance, true)
                        else -> {
                            val (debt, interest) = (parts as RuleResult.Ok).value
                            onConfirm(CardPaymentInput(view.cardId, account.id, said, owed.payments.first().amountMinor, debt.takeIf { exchange != null }, interest.takeIf { exchange != null }), always?.charging)
                        }
                    }
                }, Modifier.fillMaxWidth().testTag("pay-confirm"), icon = "act_check")
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
    if (choosing == "account") AccountPicker(stringResource(R.string.pln_pay_from), view.accounts, payerId, onPick = { form.accountId = it; choosing = null },
        onNew = { choosing = null; onNewAccount() }, onDismiss = { choosing = null }, tag = "pay-accounts", empty = R.string.pln_pay_no_account)
    if (choosing == "debt" && paid != null) DebtPicker(view, (CardPayments.pay(book, CardPay(typed!!)) as RuleResult.Ok).value.order, paid.order.firstOrNull(), onPick = { form.first = it; choosing = null }, onDismiss = { choosing = null })
}

/**
 * [why] the amount is [other] than the one calculated: the bank always charges so (BR-ACC-048), it charged it this time
 * (BR-ACC-046) or the user pays a part or something ahead (BR-ACC-044), with the interest that each way of lowering the debt
 * saves. When the bank cannot have charged it, only what changes with the amount is said.
 */
@Composable
private fun WhyAnother(view: CardToPay, other: OtherAmount, first: String?, form: CardPaymentForm, why: Why) {
    val display = LocalDisplay.current
    val book = view.book
    @Composable
    fun shown(minor: Long) = display.shown(minor, view.currency)
    @Composable
    fun ofBank() = ChoiceCard(stringResource(if (other.shown == null) R.string.pay_bank else R.string.pay_now), view.said(other.read), why == Why.BANK, "pay-bank") { form.why = Why.BANK }
    @Composable
    fun choice(title: Int, body: String, tag: String, mode: PrepayMode? = null) = ChoiceCard(stringResource(title), body, why == Why.OWN && (mode == null || form.mode == mode), tag) {
        form.why = Why.OWN
        mode?.let { form.mode = it }
    }
    val canBeOfBank = other.canBe(Why.BANK)
    val bankFirst = other.proposed != Why.OWN

    val (usual, lower) = remember(book, other, first) { listOf(PrepayMode.FEWER, PrepayMode.LOWER).map { (CardPayments.pay(book, CardPay(other.amountMinor, it, first)) as? RuleResult.Ok)?.value } }
    // An amount that nobody can pay: its field says why.
    if (usual == null && other.read == null) return
    if (canBeOfBank || bankFirst) Text(stringResource(R.string.pay_why), Modifier.testTag("pay-why"), style = MaterialTheme.typography.titleMedium)
    if (other.shown != null) AlwaysCard(other.shown, why == Why.ALWAYS, "pay-always") { form.why = Why.ALWAYS }
    if (canBeOfBank && bankFirst) ofBank()
    @Composable
    fun saved(paid: CardPaid) = when {
        paid.savedInterestMinor > 0 -> stringResource(R.string.chg_less_interest, shown(paid.savedInterestMinor))
        // The last installments were smaller than the others, and now they are all the same.
        paid.savedInterestMinor < 0 -> stringResource(R.string.chg_more_interest, shown(-paid.savedInterestMinor))
        else -> stringResource(R.string.pay_same_interest)
    }
    when {
        usual == null || lower == null -> Unit
        usual.missingMinor > 0 -> stringResource(R.string.pay_missing, shown(usual.missingMinor)).let { missing ->
            if (canBeOfBank || bankFirst) choice(R.string.pay_part, missing, "pay-part")
            else Text(missing, Modifier.testTag("pay-missing"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        }
        usual.after != lower.after -> {
            choice(R.string.pre_fewer, saved(usual), "pay-fewer", PrepayMode.FEWER)
            choice(R.string.pre_lower, saved(lower), "pay-lower", PrepayMode.LOWER)
        }
        // There is only one way when every debt that can go down is paid whole.
        canBeOfBank || bankFirst -> choice(if (usual.after.balanceMinor > 0) R.string.pay_favor else R.string.pre_confirm, saved(usual), "pay-early")
        else -> ExtraInterest(-usual.savedInterestMinor, view.currency, "pay-saved")
    }
    if (canBeOfBank && !bankFirst) ofBank()
}

/** FR-ACC-044: that the bank always charges as [shown]. */
@Composable
internal fun AlwaysCard(shown: ShownCharging, selected: Boolean, tag: String, onClick: () -> Unit) = ChoiceCard(
    stringResource(R.string.pay_always),
    stringResource(
        when (shown.way) {
            ChargingWay.SAME -> R.string.pay_always_same
            ChargingWay.DOWN -> R.string.pay_always_down
            ChargingWay.FIRST_FREE -> R.string.pay_always_first_free
            ChargingWay.FIRST_CHARGED -> R.string.pay_always_first
        },
    ),
    selected, tag, onClick,
)

/**
 * What an amount that the bank asked for is taken for (BR-ACC-046); [read] is null for one that cannot be interest. The
 * interest is told from the amount that the card asks for, which can already have what the user said of the statement (BR-ACC-047).
 */
@Composable
private fun CardToPay.said(read: BilledAs?): String {
    if (read == null) return stringResource(R.string.msg_c_card_pay_not_interest)
    val text = billedText(read.billed.copy(moreInterestMinor = read.now.moreInterestMinor)) ?: return stringResource(R.string.stm_same)
    return if (read.everything) stringResource(R.string.pay_bank_everything, text) else text
}

/** What the bank [billed] of the card besides what was calculated, null when it is nothing; with the name of the debt of which it charged only the interest, when there are others. */
@Composable
internal fun CardToPay.billedText(billed: Billed): String? = billedText(billed, currency, billed.interestOnly?.takeIf { it != CardBilling.ALL && debts.size > 1 }?.let { nameOf(it) })

/** The name of a debt of the card, which can be what it owes without installments. */
@Composable
private fun CardToPay.nameOf(id: String): String = debts.firstOrNull { it.charge.id == id }?.title() ?: stringResource(R.string.acc_card_without_installments)

@Composable
private fun DebtPicker(view: CardToPay, order: List<String>, chosen: String?, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val display = LocalDisplay.current
    SearchSheet(
        stringResource(R.string.pay_first_title),
        order.map { id ->
            val debt = view.debts.firstOrNull { it.charge.id == id }
            val owed = display.shown(debt?.charge?.owedMinor ?: view.book.withoutInstallmentsMinor, view.currency)
            val rate = debt?.charge?.terms?.monthlyRate?.takeIf { it.signum() > 0 }
            SheetRow(
                id, view.nameOf(id), if (rate == null) stringResource(R.string.pay_debt_free, owed) else stringResource(R.string.pay_debt, owed, RateInput.monthly(rate, display.format)),
                debt?.origin?.icon ?: "nav_records", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, selected = id == chosen,
            )
        },
        onPick = onPick, onDismiss = onDismiss, tag = "pay-debts",
    )
}

/** The [PayCardSheet] of the credit card [cardId], at work. */
@Composable
fun PayCardRoute(cardId: String, onDone: () -> Unit, model: PayCardViewModel = viewModel()) {
    val notice = LocalNotice.current
    val view by remember(cardId) { model.observe(cardId) }.collectAsState(null)
    val form = rememberSaveable(saver = CardPaymentForm.Saver) { CardPaymentForm() }
    var sent by remember { mutableStateOf(false) }
    // FR-ACC-023 A3: back from creating the account that pays, the sheet goes on with it and with what was typed.
    val newAccount = rememberAccountMaker(view?.accounts.orEmpty(), loaded = view != null) { form.accountId = it }
    val shown = view ?: return
    if (shown.book.payments.isEmpty()) return LaunchedEffect(Unit) { onDone() }
    PayCardSheet(shown, form, onDismiss = onDone, onNewAccount = { newAccount(null) }, onConfirm = { input, charging ->
        if (!sent) {
            sent = true
            model.pay(input, charging) { text, id ->
                sent = false
                if (id == null) notice.show(text, true) else { onDone(); notice.undoable(text) { model.undo(id) } }
            }
        }
    })
}
