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

/** What the user says of the payment. [amount] is null while it is the minimum one, which can change while it is seen; so is [accountId], for the one proposed. */
class CardPaymentForm(amount: String? = null, mode: PrepayMode = PrepayMode.FEWER, first: String? = null, accountId: String? = null) {
    var amount by mutableStateOf(amount)
    var mode by mutableStateOf(mode)
    var first by mutableStateOf(first)
    var accountId by mutableStateOf(accountId)

    companion object {
        val Saver = listSaver<CardPaymentForm, String?>(
            save = { listOf(it.amount, it.mode.name, it.first, it.accountId) },
            restore = { (amount, mode, first, accountId) -> CardPaymentForm(amount, PrepayMode.valueOf(mode!!), first, accountId) },
        )
    }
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
}

/**
 * FR-ACC-042, UI-ACC-013: a credit card paid whole. The minimum payment is already there; with less, what is missing of it, and
 * with more, how the rest lowers the debt. Its button is the confirmation of the payment (SRC L60), under what changes with it.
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
    val checked = if (typed == null || typed == 0L) null else remember(book, typed, form.mode, first) { CardPayments.pay(book, CardPay(typed, form.mode, first)) }
    val paid = (checked as? RuleResult.Ok)?.value

    val payerId = form.accountId ?: view.accounts.payer(currency, typed ?: 0, view.usualId)
    val account = view.accounts.firstOrNull { it.id == payerId }
    val exchange = rememberExchange(currency, account?.currency)
    val parts = paid?.let { exchange.recordParts(it.transferMinor, it.interestMinor) }
    val leavesMinor = (parts as? RuleResult.Ok)?.value?.let { (debt, interest) -> debt + interest }
    val short = account?.overText(leavesMinor)
    var choosing by rememberSaveable { mutableStateOf<String?>(null) }
    val notice = LocalNotice.current
    val keep = keepLanguage()

    @Composable
    fun quiet(text: String, tag: String) = Text(text, Modifier.testTag(tag), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

    FormSheet(onDismiss, holds = listOf(form.amount, form.mode, form.first, form.accountId)) {
        keep {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().testTag("pay-card"),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Text(stringResource(R.string.acc_card_pay), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                AmountField(form.amount ?: AmountKeys.plain(minimum.amountMinor, format), { form.amount = it }, stringResource(R.string.pay_amount), Modifier.fillMaxWidth().testTag("pay-amount"), currency = currency,
                    error = (checked as? RuleResult.Rejected)?.let { stringResource(UserMessages.refusal(it.violation.ruleId, it.violation.detail)) })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    AppChip(stringResource(R.string.pay_minimum, shown(minimum.amountMinor)), typed == minimum.amountMinor, { form.amount = null }, Modifier.testTag("pay-minimum"))
                    if (everything != minimum.amountMinor) AppChip(stringResource(R.string.pay_everything, shown(everything)), typed == everything, { form.amount = AmountKeys.plain(everything, format) }, Modifier.testTag("pay-everything"))
                }
                PayBy(minimum, book.today, "pay-by")
                if (paid != null) {
                    if (paid.missingMinor > 0) Text(stringResource(R.string.pay_missing, shown(paid.missingMinor)), Modifier.testTag("pay-missing"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    if (paid.aheadMinor > 0) AheadOf(view, paid, typed!!, first, form, onWhich = { choosing = "debt" })
                    quiet(
                        when {
                            paid.interestMinor == 0L -> stringResource(R.string.trx_pays_debt)
                            paid.transferMinor == 0L -> stringResource(R.string.pln_pay_only_interest)
                            else -> stringResource(R.string.pay_interest, shown(paid.interestMinor))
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
                            onConfirm(CardPaymentInput(view.cardId, account.id, CardPay(typed!!, form.mode, first), minimum.amountMinor, debt.takeIf { exchange != null }, interest.takeIf { exchange != null }))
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
 * BR-ACC-044: what of [paid] is beyond what the card asks for: how it lowers the debt, which debt first and the interest it
 * saves. There is nothing to choose when every debt that can go down is paid whole.
 */
@Composable
private fun AheadOf(view: CardToPay, paid: CardPaid, typed: Long, first: String?, form: CardPaymentForm, onWhich: () -> Unit) {
    val display = LocalDisplay.current
    val book = view.book
    Text(stringResource(R.string.pay_ahead, display.shown(paid.aheadMinor, view.currency)), Modifier.testTag("pay-ahead"), style = MaterialTheme.typography.bodyMedium)
    val ways = remember(book, typed, first) { PrepayMode.entries.associateWith { (CardPayments.pay(book, CardPay(typed, it, first)) as RuleResult.Ok).value } }
    if (ways.values.map { it.after }.toSet().size > 1) ways.forEach { (mode, way) ->
        ChoiceCard(
            stringResource(if (mode == PrepayMode.FEWER) R.string.pre_fewer else R.string.pre_lower),
            when {
                way.savedInterestMinor > 0 -> stringResource(R.string.chg_less_interest, display.shown(way.savedInterestMinor, view.currency))
                // The last installments were smaller than the others, and now they are all the same.
                way.savedInterestMinor < 0 -> stringResource(R.string.chg_more_interest, display.shown(-way.savedInterestMinor, view.currency))
                else -> stringResource(R.string.pay_same_interest)
            },
            form.mode == mode, "pay-${mode.code}",
        ) { form.mode = mode }
    } else ExtraInterest(-paid.savedInterestMinor, view.currency, "pay-saved")
    if (paid.order.size > 1 && paid.after.cost.owedMinor > 0) SecondaryButton(stringResource(R.string.pay_first, view.nameOf(paid.order.first())), onWhich, Modifier.fillMaxWidth().testTag("pay-first"), icon = "nav_records")
}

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
