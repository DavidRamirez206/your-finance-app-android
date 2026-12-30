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
import com.yourfinanceapp.rules.account.CardPaid
import com.yourfinanceapp.rules.account.CardPay
import com.yourfinanceapp.rules.account.CardPayments
import com.yourfinanceapp.rules.interest.PrepayMode
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch

/** FR-ACC-042: what the credit card [cardId] owes, its [debts] by name, and the [accounts] that can pay it; [usualId] is the one proposed first (BR-ACC-028). */
data class CardToPay(val cardId: String, val currency: String, val book: CardBook, val debts: List<CardPurchase>, val accounts: List<AccountOption>, val usualId: String?)

/**
 * What the user says of the payment. [amount] is null while it is the minimum one, which can change while it is seen; so are
 * [accountId], for the one proposed, and [byBank], whether the bank charged another amount, while it is as the amount suggests.
 */
class CardPaymentForm(amount: String? = null, mode: PrepayMode = PrepayMode.FEWER, first: String? = null, accountId: String? = null, byBank: Boolean? = null) {
    var amount by mutableStateOf(amount)
    var mode by mutableStateOf(mode)
    var first by mutableStateOf(first)
    var accountId by mutableStateOf(accountId)
    var byBank by mutableStateOf(byBank)

    companion object {
        val Saver = listSaver<CardPaymentForm, String?>(
            save = { listOf(it.amount, it.mode.name, it.first, it.accountId, it.byBank?.toString()) },
            restore = { (amount, mode, first, accountId, byBank) -> CardPaymentForm(amount, PrepayMode.valueOf(mode!!), first, accountId, byBank?.toBoolean()) },
        )
    }
}

/**
 * BR-ACC-046: an [amountMinor] that is neither the minimum payment nor everything, which can be what the bank charged. [read]
 * is what it says of the interest then; null when it cannot be interest, and so something was not recorded.
 */
private class OtherAmount(val amountMinor: Long, val above: Boolean, val read: BilledAs?, val asked: Boolean) {
    /** Below, an amount that cannot be interest is a part of the payment. */
    val canBeOfBank: Boolean get() = read != null || above && asked
    val proposed: Boolean get() = read?.proposed == true
}

@HiltViewModel
class PayCardViewModel @Inject constructor(
    private val db: AppDatabase, private val accounts: AccountUseCases, private val transactions: TransactionUseCases, private val names: DefaultCategoryNames,
) : ViewModel() {
    /** Null for anything that is not a credit card. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(cardId: String): Flow<CardToPay?> = DataChanges.observe(db).mapLatest {
        val book = accounts.cardBook(cardId) ?: return@mapLatest null
        CardToPay(cardId, db.ledger().account(cardId)!!.currency, book, db.purchasesOf(cardId, book, names), loadAccountOptions(db).filter { !it.type.isDebt }, accounts.usualPayer(cardId))
    }

    /** What to tell and, once it is paid, the id that takes it back. */
    fun pay(input: CardPaymentInput, done: (Int, String?) -> Unit) = viewModelScope.launch {
        val r = transactions.payCard(input)
        done(ActionMessages.of(Action.CARD_PAID, r), (r as? RuleResult.Ok)?.value)
    }

    suspend fun undo(id: String): Pair<Int, Boolean> = transactions.undone(id)

    /** FR-ACC-043: the statement of the card has what the bank [billed] besides [askedMinor], or nothing; what to tell, and whether it failed. */
    fun say(cardId: String, billed: Billed?, askedMinor: Long, done: (Int, Boolean) -> Unit) = viewModelScope.launch {
        val r = accounts.sayStatement(cardId, billed, askedMinor)
        done(ActionMessages.of(Action.CARD_STATEMENT, r), r is RuleResult.Rejected)
    }
}

/**
 * FR-ACC-042, UI-ACC-013: a credit card paid whole. The minimum payment is already there; with another amount it asks whether
 * it is what the bank charged or, with less, a part of it and, with more, how the rest lowers the debt. Its button is the
 * confirmation of the payment (SRC L60), under what changes with it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PayCardSheet(view: CardToPay, form: CardPaymentForm, onConfirm: (CardPaymentInput) -> Unit, onNewAccount: () -> Unit, onDismiss: () -> Unit) {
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
    val other = remember(book, typed) {
        typed?.takeIf { it > 0 && it != minimum.amountMinor && it != everything }?.let { OtherAmount(it, it > minimum.amountMinor, CardBilling.read(book, it), CardBilling.asks(book)) }
    }
    val byBank = other != null && other.canBeOfBank && (form.byBank ?: other.proposed)
    // Paying waits for what was not recorded.
    val unrecorded = byBank && other!!.read == null
    val said = CardPay(typed ?: 0, form.mode, first, if (byBank) other!!.read?.billed else null)
    val checked = when {
        said.amountMinor == 0L -> null
        unrecorded -> RuleResult.rejected(CardBilling.RULE, "not_interest")
        else -> remember(book, said) { CardPayments.pay(book, said) }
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

    FormSheet(onDismiss, holds = listOf(form.amount, form.mode, form.first, form.accountId, form.byBank)) {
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
                if (other != null) WhyAnother(view, other, first, form, byBank)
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
                            onConfirm(CardPaymentInput(view.cardId, account.id, said, minimum.amountMinor, debt.takeIf { exchange != null }, interest.takeIf { exchange != null }))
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
 * Why the amount is [other] than the one calculated: the bank charged it (BR-ACC-046) or the user pays a part or something
 * ahead (BR-ACC-044), with the interest that each way of lowering the debt saves. When the bank cannot have charged it, only
 * what changes with the amount is said.
 */
@Composable
private fun WhyAnother(view: CardToPay, other: OtherAmount, first: String?, form: CardPaymentForm, byBank: Boolean) {
    val display = LocalDisplay.current
    val book = view.book
    @Composable
    fun shown(minor: Long) = display.shown(minor, view.currency)
    @Composable
    fun ofBank() = ChoiceCard(stringResource(R.string.pay_bank), view.said(other.read), byBank, "pay-bank") { form.byBank = true }
    @Composable
    fun choice(title: Int, body: String, tag: String, mode: PrepayMode? = null) = ChoiceCard(stringResource(title), body, !byBank && (mode == null || form.mode == mode), tag) {
        form.byBank = false
        mode?.let { form.mode = it }
    }

    val (usual, lower) = remember(book, other, first) { listOf(PrepayMode.FEWER, PrepayMode.LOWER).map { (CardPayments.pay(book, CardPay(other.amountMinor, it, first)) as? RuleResult.Ok)?.value } }
    // An amount that nobody can pay: its field says why.
    if (usual == null && other.read == null) return
    if (other.canBeOfBank) Text(stringResource(R.string.pay_why), Modifier.testTag("pay-why"), style = MaterialTheme.typography.titleMedium)
    if (other.canBeOfBank && other.proposed) ofBank()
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
            if (other.canBeOfBank) choice(R.string.pay_part, missing, "pay-part")
            else Text(missing, Modifier.testTag("pay-missing"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        }
        usual.after != lower.after -> {
            choice(R.string.pre_fewer, saved(usual), "pay-fewer", PrepayMode.FEWER)
            choice(R.string.pre_lower, saved(lower), "pay-lower", PrepayMode.LOWER)
        }
        // There is only one way when every debt that can go down is paid whole.
        other.canBeOfBank -> choice(if (usual.after.balanceMinor > 0) R.string.pay_favor else R.string.pre_confirm, saved(usual), "pay-early")
        else -> ExtraInterest(-usual.savedInterestMinor, view.currency, "pay-saved")
    }
    if (other.canBeOfBank && !other.proposed) ofBank()
}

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
    PayCardSheet(shown, form, onDismiss = onDone, onNewAccount = { newAccount(null) }, onConfirm = { input ->
        if (!sent) {
            sent = true
            model.pay(input) { text, id ->
                sent = false
                if (id == null) notice.show(text, true) else { onDone(); notice.undoable(text) { model.undo(id) } }
            }
        }
    })
}
