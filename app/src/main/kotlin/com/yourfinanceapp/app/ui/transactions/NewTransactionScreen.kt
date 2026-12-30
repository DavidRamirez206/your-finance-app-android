package com.yourfinanceapp.app.ui.transactions

import androidx.compose.foundation.layout.imePadding
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.draw.rotate
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.currencies.domain.Exchange
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.colorOf
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.DayDialog
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.catalog.NewPerson
import com.yourfinanceapp.app.ui.catalog.PersonMaker
import com.yourfinanceapp.app.ui.catalog.rememberPersonMaker
import com.yourfinanceapp.app.ui.catalog.TagMaker
import com.yourfinanceapp.app.ui.catalog.TagsField
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.SearchSheet
import com.yourfinanceapp.app.ui.components.SheetRow
import com.yourfinanceapp.app.ui.components.inkOn
import com.yourfinanceapp.app.ui.accounts.DebitCardMaker
import com.yourfinanceapp.app.ui.common.Labels
import com.yourfinanceapp.app.ui.components.CurrencyPill
import com.yourfinanceapp.app.ui.currencies.ExchangeNote
import com.yourfinanceapp.app.ui.currencies.LocalWorth
import com.yourfinanceapp.app.ui.currencies.rememberExchange
import com.yourfinanceapp.app.ui.home.longDate
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.theme.pressBounce
import com.yourfinanceapp.rules.account.Pockets
import com.yourfinanceapp.rules.account.CreditCards
import com.yourfinanceapp.rules.account.PaymentChange
import com.yourfinanceapp.rules.interest.Installment
import com.yourfinanceapp.rules.interest.PlanMethod
import com.yourfinanceapp.rules.interest.PlanTerms
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.OccurredOn
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.ledger.Transactions
import java.time.LocalDate

/** Which list is open: one sheet at a time. */
private enum class Choosing { ACCOUNT, CARD, TO_ACCOUNT, CATEGORY, PERSON, NEW_PERSON }

/**
 * UI-TRX-004, UI-TRX-005, DEC-223: the whole movement in one form: type, amount, accounts and category, and
 * below them what is optional. The calculator keypad shows while an amount is typed and leaves when anything
 * else is touched; saving is always at hand, on the keypad or below the form. [startTyping] is false when
 * editing. [exchange] is the one of [TransactionForm.conversion], for an amount in another currency (DEC-227).
 * [onSave] receives the filled form; checking, confirming and saving happen outside. [onNewAccount] creates the account
 * the movement needs, the one that receives a transfer when it gets true.
 */
@Composable
fun NewTransactionScreen(
    form: TransactionForm, options: TransactionOptions, onSave: () -> Unit, onNewAccount: (receives: Boolean) -> Unit,
    tags: TagMaker, people: PersonMaker, cards: DebitCardMaker, startTyping: Boolean = true, exchange: Exchange? = null, today: LocalDate = LocalDate.now(),
) {
    var choosing by rememberSaveable { mutableStateOf<Choosing?>(null) }
    var typing by rememberSaveable { mutableStateOf(startTyping) }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    fun choose(what: Choosing) { typing = false; focus.clearFocus(); choosing = what }
    // What is missing is told over the form, so the keypad does not cover it.
    fun save() { typing = false; focus.clearFocus(); onSave() }
    Column(Modifier.fillMaxSize().imePadding().testTag("new-transaction-screen")) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l, vertical = Spacing.s),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            TypeSelector(form.type) { form.choose(it, options) }
            AmountDisplay(form, options, exchange, typing) { focus.clearFocus(); typing = true }
            Choices(form, options, onChoose = ::choose, onNewAccount = { onNewAccount(false) })
            Method(form, options, cards)
            Installments(form, options, exchange, today)
            OptionalDetails(form, options, typing, onType = { focus.clearFocus(); typing = true }, onWrite = { typing = false }, onPerson = { choose(Choosing.PERSON) }, tags = tags, today = today)
        }
        if (typing) Keypad(form, ::save)
        else PrimaryButton(stringResource(R.string.action_save), ::save, Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("save-transaction"), icon = "act_save")
    }
    when (choosing) {
        Choosing.ACCOUNT, Choosing.CARD, Choosing.TO_ACCOUNT -> {
            val to = choosing == Choosing.TO_ACCOUNT
            // DEC-280: an expense chooses among accounts or among credit cards, each list apart.
            val card = choosing == Choosing.CARD
            val source = (if (card) PaySource.CREDIT_CARD else PaySource.ACCOUNT).takeIf { form.type == TransactionType.EXPENSE }
            AccountPicker(
                stringResource(if (to) R.string.trx_to_account else if (card) R.string.method_credit_card else if (form.type == TransactionType.TRANSFER) R.string.trx_from_account else R.string.trx_account),
                options.accounts.filter { (!to || it.id != form.accountId) && source?.has(it) != false }, if (to) form.toAccountId else form.accountId,
                onPick = { id -> if (to) form.toAccountId = id else { form.accountId = id; if (form.toAccountId == id) form.toAccountId = null }; choosing = null },
                onNew = { choosing = null; onNewAccount(to) }, onDismiss = { choosing = null }, tag = if (to) "to-account" else "account", empty = if (card) R.string.trx_no_credit_card else R.string.trx_no_other_account,
            )
        }
        Choosing.CATEGORY -> CategoryPickerSheet(options, form.type, form.categoryId, onPick = { form.categoryId = it; choosing = null }, onDismiss = { choosing = null })
        Choosing.PERSON -> ContactPicker(
            stringResource(if (form.type == TransactionType.INCOME) R.string.trx_payer else R.string.trx_payee), options.people, form.personId, options.names[form.personId],
            onPick = { form.personId = if (form.personId == it) null else it; choosing = null }, onNew = { choosing = Choosing.NEW_PERSON }, onDismiss = { choosing = null }, tag = "person", newTag = "person-new",
        )
        Choosing.NEW_PERSON -> NewPerson(people, onCreated = { form.personId = it }, onClose = { choosing = null })
        null -> Unit
    }
}

@Composable
private fun TypeSelector(type: TransactionType, onChoose: (TransactionType) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceVariant).padding(Spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        listOf(TransactionType.INCOME to R.string.trx_income, TransactionType.EXPENSE to R.string.trx_expense, TransactionType.TRANSFER to R.string.trx_transfer).forEach { (option, label) ->
            val selected = option == type
            val background by animateColorAsState(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent, label = "type")
            val content by animateColorAsState(if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant, label = "type-text")
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(50)).background(background).clickable(role = Role.Tab) { onChoose(option) }
                    .padding(vertical = Spacing.s).testTag("type-${option.code}"),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(label).uppercase(), style = MaterialTheme.typography.labelLarge, color = content, fontWeight = FontWeight.SemiBold, maxLines = 1) }
        }
    }
}

/**
 * The amount, large, shrinking as it grows so it always fits; "+", "−" or two arrows by type. Beside it, the currency
 * it is typed in, and below, what is recorded when that is another one than the account's (DEC-227).
 */
@Composable
private fun AmountDisplay(form: TransactionForm, options: TransactionOptions, current: Exchange?, typing: Boolean, onType: () -> Unit) {
    val display = LocalDisplay.current
    val from = form.account(options)
    val currency = form.amountCurrency(options) ?: display.localCurrency
    val transfer = form.type == TransactionType.TRANSFER
    val sign = when (form.type) { TransactionType.INCOME -> "+"; TransactionType.EXPENSE -> "−"; TransactionType.TRANSFER -> "⇄" }
    val color = when (form.type) {
        TransactionType.INCOME -> com.yourfinanceapp.app.ui.theme.incomeText
        TransactionType.EXPENSE -> MaterialTheme.colorScheme.error
        TransactionType.TRANSFER -> MaterialTheme.colorScheme.onSurface
    }
    // DEC-190: with a gross amount the net amount is computed and cannot be typed.
    AmountBox(sign, form.shownAmount, currency, color, typing && !form.grossMode && form.target == AmountTarget.AMOUNT, form, "amount", big = true,
        onCurrency = if (form.choosesCurrency) ({ form.typeIn(it, options) }) else null) { if (!form.grossMode) { form.target = AmountTarget.AMOUNT; onType() } }
    if (form.grossMode) Text(stringResource(R.string.trx_net_computed), Modifier.fillMaxWidth().testTag("net-computed"), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End)
    val typed = form.preview(form.shownAmount)
    // DEC-179: converted with the rate of the day, never typed.
    val exchange = form.exchange(options, typed, current)
    ExchangeNote(exchange, typed, if (transfer) R.string.cur_arrives_as else R.string.cur_recorded_as, tag = "amount-converted")
    // FR-CUR-006: unless that already says it in the local currency.
    if (typed != null && typed > 0 && exchange?.to != display.localCurrency) LocalWorth(typed, currency, Modifier.fillMaxWidth(), textAlign = TextAlign.End)
    // BR-ACC-004: more than an account holds is said while typing, not only when saving, in the account's currency.
    val leaves = form.inAccount(options, typed, current)
    val over = if (form.type != TransactionType.INCOME) from?.overText(leaves) else null
    if (over != null) {
        Text(over, Modifier.fillMaxWidth().testTag("amount-over-balance"),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.End)
    }
    // BR-ACC-035: only a new income is shared among the pockets.
    if (form.type == TransactionType.INCOME && !form.editing) from?.sharedText(leaves)?.let {
        Text(it, Modifier.fillMaxWidth().testTag("income-to-pockets"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End)
    }
    // BR-XCT-001: an amount too large is said at once.
    val problem = form.amount.takeIf { it.isNotEmpty() }?.let { form.evaluate(it) as? com.yourfinanceapp.rules.RuleResult.Rejected }
    if (problem != null && problem.violation.detail == "result above the maximum") {
        Text(stringResource(R.string.amount_too_big), Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.End)
    }
}

@Composable
private fun AmountBox(
    sign: String, text: String, currency: String, color: Color, active: Boolean, form: TransactionForm, tag: String,
    big: Boolean = false, onCurrency: ((String) -> Unit)? = null, onClick: () -> Unit,
) {
    val border by animateColorAsState(if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, label = "amount-border")
    // BR-XCT-002: thousands separators appear while the amount is typed.
    val shown = com.yourfinanceapp.app.ui.components.AmountGrouping.group(text, LocalDisplay.current.format).ifEmpty { "0" }
    val preview = form.preview(text)
    val hasOperator = text.any { it in "+−×÷()" }
    Column(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).border(if (active) 2.dp else 1.dp, border, MaterialTheme.shapes.medium)
            .clickable(onClick = onClick).padding(horizontal = Spacing.l, vertical = Spacing.m).testTag(tag),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (sign.isNotEmpty()) Text(sign, style = if (big) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineSmall, color = color)
            if (sign.isNotEmpty()) Spacer(Modifier.width(Spacing.s))
            BasicText(
                shown, Modifier.weight(1f).heightIn(min = if (big) 56.dp else 36.dp).testTag("$tag-text"),
                style = TextStyle(color = if (text.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else color, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End),
                maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = 18.sp, maxFontSize = if (big) 48.sp else 28.sp),
            )
            Spacer(Modifier.width(Spacing.s))
            CurrencyPill(currency, onCurrency, "$tag-currency")
        }
        AnimatedVisibility(hasOperator && preview != null) {
            Text("= ${LocalDisplay.current.format.format(preview ?: 0)}", Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End)
        }
    }
}

/**
 * What an account holds right now, so the user sees it while recording (masked when amounts are hidden). For a credit
 * card, what can still be taken from it or, when it [receives] the money, what is owed on it.
 */
@Composable
fun AccountOption.nowText(receives: Boolean = false): String {
    val display = LocalDisplay.current
    val credit = availableMinor.takeIf { type == AccountType.CREDIT_CARD }
    return when {
        type == AccountType.CREDIT_CARD && receives -> stringResource(R.string.trx_card_debt, display.shown(maxOf(0, -balanceMinor), currency))
        credit != null -> stringResource(R.string.trx_available_credit, display.shown(credit, currency))
        // BR-ACC-032: what its pockets hold is not spent.
        pocketedMinor > 0 && !receives -> stringResource(R.string.pck_available_now, display.shown(payableMinor, currency), display.shown(pocketedMinor, currency))
        else -> stringResource(R.string.trx_balance_now, display.shown(balanceMinor, currency))
    }
}

/** BR-ACC-035: what of a new income of [incomeMinor] goes to the pockets of the account; null when nothing does. */
@Composable
fun AccountOption.sharedText(incomeMinor: Long?): String? {
    val parts = incomeShares.map { (name, percent) -> name to Pockets.incomePartMinor(maxOf(0, incomeMinor ?: 0), percent) }.filter { it.second > 0 }
    if (parts.isEmpty()) return null
    val figure = LocalDisplay.current.shown(parts.sumOf { it.second }, currency)
    return parts.singleOrNull()?.let { stringResource(R.string.pck_income_to_one, figure, it.first) } ?: stringResource(R.string.pck_income_to_many, figure, parts.size)
}

/** BR-ACC-004, BR-ACC-032: why [leaves] cannot leave the account, whether there is not so much or it is in its pockets; null when it can. */
@Composable
fun AccountOption.overText(leaves: Long?): String? {
    val available = availableMinor
    if (leaves == null || available == null || leaves <= available) return null
    val text = when {
        type.isDebt -> R.string.trx_more_than_limit
        leaves <= balanceMinor -> R.string.pck_over_available
        else -> R.string.trx_more_than_balance
    }
    return stringResource(text, LocalDisplay.current.shown(available, currency))
}

@Composable
private fun Choices(form: TransactionForm, options: TransactionOptions, onChoose: (Choosing) -> Unit, onNewAccount: () -> Unit) {
    // Only once they are read: until then, having none does not mean there are none.
    if (options.accounts.isEmpty() && options.loaded) {
        ChoiceRow(stringResource(R.string.trx_account), stringResource(R.string.trx_create_account), "nav_accounts", "choose-account", onClick = onNewAccount)
        return
    }
    if (form.type == TransactionType.TRANSFER) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Box(Modifier.weight(1f)) {
                ChoiceRow(stringResource(if (form.isAdvance(options)) R.string.trx_from_card else R.string.trx_from_account), form.account(options)?.name, "nav_accounts", "choose-account", form.account(options)?.nowText()) { onChoose(Choosing.ACCOUNT) }
            }
            AppIcon("act_back", null, Modifier.size(20.dp).rotate(180f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Box(Modifier.weight(1f)) {
                ChoiceRow(stringResource(R.string.trx_to_account), form.toAccount(options)?.name, "nav_accounts", "choose-to-account", form.toAccount(options)?.nowText(receives = true)) { onChoose(Choosing.TO_ACCOUNT) }
            }
        }
        if (form.takesCost(options)) com.yourfinanceapp.app.ui.components.AmountField(form.transferCost, { form.transferCost = it }, stringResource(R.string.trx_transfer_cost), Modifier.fillMaxWidth().testTag("transfer-cost"),
            hint = stringResource(R.string.trx_transfer_cost_hint), currency = form.account(options)?.currency)
        if (form.paysDebt(options)) {
            val debt = form.toAccount(options)
            val typed = form.preview(form.shownAmount)
            // BR-ACC-029: a transfer alone does not change the installments; paying them ahead does.
            val touches = debt != null && typed != null && debt.inInstallmentsMinor > 0 && debt.currency == form.account(options)?.currency &&
                typed > CreditCards.debt(debt.balanceMinor, debt.inInstallmentsMinor).toPayMinor
            if (touches) Explanation(R.string.trx_pays_installments, "pays-installments") else Explanation(R.string.trx_pays_debt, "pays-debt")
        }
    } else {
        val source = if (form.type == TransactionType.EXPENSE) form.paysFrom(options) else PaySource.ACCOUNT
        fun list(kind: PaySource) = onChoose(if (kind == PaySource.CREDIT_CARD) Choosing.CARD else Choosing.ACCOUNT)
        if (form.type == TransactionType.EXPENSE) PayWith(options.accounts, source, onPick = { form.accountId = it }, onChoose = ::list, tag = "pay-with")
        ChoiceRow(stringResource(if (form.type == TransactionType.EXPENSE) R.string.trx_pay_from else R.string.trx_account), form.account(options)?.name, form.account(options)?.let { Labels.accountIcon(it.type.code) } ?: "nav_accounts", "choose-account", form.account(options)?.nowText()) { list(source) }
        val category = options.category(form.categoryId)
        ChoiceRow(stringResource(R.string.trx_category), category?.path, category?.icon ?: "nav_spending", "choose-category") { onChoose(Choosing.CATEGORY) }
        if (category?.interest == true) Explanation(R.string.trx_only_interest, "only-interest")
    }
}

@Composable
private fun ChoiceRow(label: String, value: String?, icon: String, tag: String, detail: String? = null, onClick: () -> Unit) {
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surface).pressBounce(interaction)
            .clickable(interaction, indication = androidx.compose.material3.ripple(), role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.m, vertical = Spacing.m).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(icon, null, size = 24.dp, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(Spacing.m))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value ?: stringResource(R.string.entry_choose), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (value == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("$tag-balance"))
        }
    }
}

/** UI-TRX-005: the calculator keypad; the native keyboard is not used for amounts. */
@Composable
private fun Keypad(form: TransactionForm, onSave: () -> Unit) {
    val rows = listOf(
        listOf("(", ")", "÷", TransactionForm.DELETE),
        listOf("7", "8", "9", "×"),
        listOf("4", "5", "6", "−"),
        listOf("1", "2", "3", "+"),
        listOf(form.decimal.toString(), "0", TransactionForm.EQUALS, SAVE),
    )
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).navigationBarsPadding().padding(start = Spacing.s, end = 28.dp, top = Spacing.s, bottom = Spacing.s),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                row.forEach { key -> Key(key, Modifier.weight(1f)) { if (key == SAVE) onSave() else form.key(key) } }
            }
        }
    }
}

private const val SAVE = "save"

@Composable
private fun Key(key: String, modifier: Modifier, onClick: () -> Unit) {
    val operator = key in setOf("(", ")", "÷", "×", "−", "+", TransactionForm.EQUALS, TransactionForm.DELETE)
    val save = key == SAVE
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val background = when { save -> MaterialTheme.colorScheme.primary; operator -> MaterialTheme.colorScheme.secondaryContainer; else -> MaterialTheme.colorScheme.surface }
    val content = when { save -> MaterialTheme.colorScheme.onPrimary; operator -> MaterialTheme.colorScheme.onSecondaryContainer; else -> MaterialTheme.colorScheme.onSurface }
    val description = when (key) { SAVE -> stringResource(R.string.action_save); TransactionForm.DELETE -> stringResource(R.string.trx_delete_digit); else -> key }
    Box(
        modifier.height(52.dp).clip(MaterialTheme.shapes.medium).background(background).pressBounce(interaction)
            .clickable(interaction, indication = androidx.compose.material3.ripple(), role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }.testTag(if (save) "key-save" else "key-$key"),
        contentAlignment = Alignment.Center,
    ) {
        if (save) AppIcon("act_check", null, size = 26.dp, tint = content)
        else Text(key, style = MaterialTheme.typography.titleLarge, color = content)
    }
}

/** BR-TRX-003, DEC-178: how it is paid, beside the account that sets it or that lets the user choose. */
@Composable
private fun Method(form: TransactionForm, options: TransactionOptions, cards: DebitCardMaker) {
    val account = form.account(options)
    LaunchedEffect(form.type, account?.id, account?.type, account?.debitCards, account?.charging, options.last[form.type], form.toAccount(options)?.type, form.use(options)) { form.followAccounts(options) }
    MethodField(form.type, account, form.methods(options), form.payment, cards, tag = "method")
}

/** The numbers of installments chosen at a touch; "−" and "+" give any other. */
private val INSTALLMENTS = listOf(1, 3, 6, 12, 24, 36, 48, Transactions.MAX_INSTALLMENTS)

/**
 * BR-TRX-022, DEC-230: in how many installments a card purchase or a cash advance is paid and what they will be, before
 * anything is recorded; a cash advance also says what it is (FR-TRX-029).
 */
@Composable
private fun Installments(form: TransactionForm, options: TransactionOptions, exchange: Exchange?, today: LocalDate) {
    val card = form.account(options)?.takeIf { form.allowsInstallments(options) } ?: return
    val display = LocalDisplay.current
    val advance = form.isAdvance(options)
    AppCard(Modifier.fillMaxWidth().testTag("installments-card")) {
        if (advance) {
            Text(stringResource(R.string.dbt_from_card), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Explanation(R.string.trx_advance_hint, "advance-hint")
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.trx_installments), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            IconButton({ if (form.installments > 1) form.installments-- }, Modifier.testTag("installments-less")) { Text("−", style = MaterialTheme.typography.titleLarge) }
            Text("${form.installments}", Modifier.width(48.dp).testTag("installments"), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge)
            IconButton({ if (form.installments < Transactions.MAX_INSTALLMENTS) form.installments++ }, Modifier.testTag("installments-more")) { Text("+", style = MaterialTheme.typography.titleLarge) }
        }
        FlowChips(INSTALLMENTS.map { "$it" to "$it" }, setOf("${form.installments}"), tag = "installments") { form.installments = it.toInt() }
        if (!advance) com.yourfinanceapp.app.ui.components.SwitchRow(stringResource(R.string.trx_interest), form.interest, { form.interest = it }, Modifier.testTag("purchase-interest"),
            description = stringResource(if (form.installments > 1) R.string.trx_interest_hint else R.string.trx_interest_one_hint))
        KeepForCard(form, options)
        val typed = form.preview(form.shownAmount)
        val plan = form.installmentPlan(options, typed, exchange, today)
        when {
            plan != null && plan.size == 1 -> {
                PlanLine(stringResource(R.string.trx_installments_only, longDate(plan.single().dueDate.toString())), display.shown(plan.single().amountMinor, card.currency), "installments-only")
                PlanLine(stringResource(R.string.trx_installments_interest), display.shown(plan.single().interestMinor, card.currency), "installments-interest")
            }
            plan != null -> PlanLines(plan, form.terms(options)!!, card.currency)
            form.hasInterest(options) && form.cardRate(options) == null -> Explanation(R.string.trx_installments_no_rate, "installments-no-rate")
        }
        PaymentChanges(form.paymentChanges(options, typed, exchange, today), card.currency)
    }
}

/** FR-ACC-037: what the next payment of the card will be with this, and the one after it, against what they are now. */
@Composable
private fun PaymentChanges(changes: List<PaymentChange>, currency: String) {
    val (first, next) = changes.ifEmpty { return }
    val display = LocalDisplay.current
    @Composable
    fun said(who: String, change: PaymentChange, back: Boolean = false, same: Boolean = false): String {
        val after = display.shown(change.afterMinor, currency)
        return when {
            back -> stringResource(R.string.trx_payment_back, who, after)
            change.beforeMinor == change.afterMinor -> stringResource(R.string.trx_payment_stays, who, after)
            change.beforeMinor == 0L || same -> stringResource(R.string.trx_payment_will_be, who, after)
            else -> stringResource(R.string.trx_payment_goes, who, display.shown(change.beforeMinor, currency), after)
        }
    }
    val who = first.date?.let { stringResource(R.string.trx_payment_of, longDate(it.toString())) } ?: stringResource(R.string.trx_payment_next)
    Text(said(who, first), Modifier.testTag("payment-first"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    if (next.afterMinor > 0) Text(
        said(stringResource(R.string.trx_payment_after), next, back = first.beforeMinor != first.afterMinor && next.afterMinor == first.beforeMinor, same = next.afterMinor == first.afterMinor),
        Modifier.testTag("payment-after"), style = MaterialTheme.typography.bodyMedium,
    )
}

/** FR-ACC-033 A1: what the bank always does on this card is said once, here, when it is not what the card remembers. */
@Composable
private fun KeepForCard(form: TransactionForm, options: TransactionOptions) {
    val kept = form.kept(options) ?: return
    val card = form.account(options)!!.charging
    val n = form.installments
    com.yourfinanceapp.app.ui.components.SwitchRow(
        stringResource(R.string.trx_always), form.always, { form.always = it }, Modifier.testTag("installments-always"),
        description = when {
            kept.interestInOne != card.interestInOne -> stringResource(if (kept.interestInOne) R.string.trx_always_interest else R.string.trx_always_no_interest)
            form.isAdvance(options) -> pluralStringResource(R.plurals.trx_always_advances, n, n)
            else -> pluralStringResource(R.plurals.trx_always_abroad, n, n)
        },
    )
}

/** BR-ACC-013: what is paid each month; when it is not always the same, the first ones apart. */
@Composable
private fun PlanLines(plan: List<Installment>, terms: PlanTerms, currency: String) {
    val display = LocalDisplay.current
    val goesDown = terms.method == PlanMethod.CONSTANT_PRINCIPAL
    @Composable
    fun line(label: Int, tag: String, installment: Installment, date: LocalDate = installment.dueDate) =
        PlanLine(stringResource(label, longDate(date.toString())), display.shown(installment.amountMinor, currency), "installments-$tag")
    line(if (goesDown || terms.firstInterestFree) R.string.trx_installments_first else R.string.trx_installments_each, "first", plan.first())
    if (terms.firstInterestFree && plan.size > 2) line(R.string.trx_installments_second, "second", plan[1])
    if (terms.firstInterestFree && !goesDown && plan.size > 3) line(R.string.trx_installments_rest, "last", plan[2], plan.last().dueDate)
    else line(R.string.trx_installments_last, "last", plan.last())
    PlanLine(stringResource(R.string.trx_installments_interest), display.shown(plan.sumOf { it.interestMinor }, currency), "installments-interest")
    if (terms.monthlyRate.signum() > 0) Explanation(if (terms.firstInterestFree) R.string.trx_installments_why_first else if (goesDown) R.string.trx_installments_why else R.string.trx_installments_why_same, "installments-why")
}

@Composable
private fun PlanLine(label: String, amount: String, tag: String) = Row(Modifier.fillMaxWidth().testTag(tag), verticalAlignment = Alignment.CenterVertically) {
    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    Text(amount, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun Explanation(text: Int, tag: String) = Text(stringResource(text), Modifier.testTag(tag), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** BR-TRX-030: today unless the user says it was yesterday or another day; when editing, the day it was recorded takes the place of today. */
@Composable
private fun WhenItWas(form: TransactionForm, today: LocalDate) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val base = form.recordedOn(today)
    val day = form.day(today)
    val near = buildList {
        add(base to if (base == today) stringResource(R.string.period_today) else longDate(base.toString()))
        if (base == today) add(base.minusDays(1) to stringResource(R.string.trx_yesterday))
    }
    val other = near.none { it.first == day }
    Column(Modifier.fillMaxWidth().testTag("when"), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Label(R.string.trx_when)
        FlowChips(near.map { "${it.first}" to it.second } + (OTHER_DAY to if (other) longDate(day.toString()) else stringResource(R.string.trx_other_day)), setOf(if (other) OTHER_DAY else "$day"), "when") {
            if (it == OTHER_DAY) picking = true else form.happenedOn(LocalDate.parse(it), today)
        }
        Explanation(R.string.trx_when_hint, "when-hint")
    }
    if (picking) DayDialog(day, onPick = { form.happenedOn(it, today); picking = false }, onDismiss = { picking = false }, from = base.minusDays(OccurredOn.MAX_DAYS), to = base)
}

private const val OTHER_DAY = "other"

/** UI-TRX-005, DEC-223: what a movement can have besides: note, tags, payer or payee, warranty and gross amount. */
@Composable
private fun OptionalDetails(
    form: TransactionForm, options: TransactionOptions, typing: Boolean, onType: () -> Unit, onWrite: () -> Unit, onPerson: () -> Unit, tags: TagMaker, today: LocalDate,
) {
    Column(Modifier.fillMaxWidth().testTag("details"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        Text(stringResource(R.string.trx_details), Modifier.padding(top = Spacing.s), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        WhenItWas(form, today)
        AppTextField(form.note, { form.note = it }, stringResource(R.string.trx_note), Modifier.fillMaxWidth().onFocusChanged { if (it.hasFocus) onWrite() }.testTag("note"),
            icon = "act_note", singleLine = false, text = com.yourfinanceapp.app.ui.components.TextSpec.note())
        TagsField(stringResource(R.string.trx_tags), options.tags, form.tagIds, { form.tagIds.clear(); form.tagIds.addAll(it) }, tags)
        if (form.type != TransactionType.TRANSFER) {
            ChoiceRow(stringResource(if (form.type == TransactionType.INCOME) R.string.trx_payer else R.string.trx_payee),
                options.names[form.personId], "nav_profile", "choose-person", onClick = onPerson)
        }
        if (form.type == TransactionType.EXPENSE) {
            // UI-WAR-001: the warranty is set in its own window, with "None", "Cancel" and "OK".
            var warranty by rememberSaveable { mutableStateOf(false) }
            WarrantyRow(form.warrantyMonths, form.warrantyProduct) { warranty = true }
            if (warranty) WarrantyDialog(form.warrantyMonths, form.warrantyProduct,
                onAccept = { m, p -> form.warrantyMonths = m.toString(); form.warrantyProduct = p; warranty = false },
                onNone = { form.warrantyMonths = ""; form.warrantyProduct = ""; warranty = false },
                onCancel = { warranty = false })
        }
        if (form.type == TransactionType.INCOME) {
            val currency = form.account(options)?.currency ?: LocalDisplay.current.localCurrency
            Label(R.string.trx_gross)
            Text(stringResource(R.string.trx_gross_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("gross-hint"))
            AmountBox("", form.gross, currency, MaterialTheme.colorScheme.onSurface, typing && form.target == AmountTarget.GROSS, form, "gross") { form.target = AmountTarget.GROSS; onType() }
            if (form.grossMode) OperatingCostsEditor(form, currency)
        }
    }
}

@Composable
private fun Label(text: Int) = Text(stringResource(text), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun FlowChips(items: List<Pair<String, String>>, selected: Set<String>, tag: String, onClick: (String) -> Unit) {
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        items.forEach { (id, label) -> AppChip(label, id in selected, { onClick(id) }, Modifier.testTag("$tag-$id")) }
    }
}

fun methodLabel(method: PaymentMethod): Int = when (method) {
    PaymentMethod.CASH -> R.string.method_cash
    PaymentMethod.BANK_TRANSFER -> R.string.method_bank_transfer
    PaymentMethod.DEBIT_CARD -> R.string.method_debit_card
    PaymentMethod.CREDIT_CARD -> R.string.method_credit_card
    PaymentMethod.MOBILE_PAYMENT -> R.string.method_mobile_payment
    PaymentMethod.WEB_PAYMENT -> R.string.method_web_payment
}

/** The new transaction wired: check without writing, confirm (SRC L114), save, tell, and go back. */
@Composable
fun NewTransactionRoute(
    accountId: String?, type: String? = null, editId: String? = null, toAccountId: String? = null, amountMinor: Long? = null,
    currency: String? = null, note: String? = null, repeatId: String? = null, list: RecordedList? = null,
    model: NewTransactionViewModel = androidx.lifecycle.viewmodel.compose.viewModel(),
) {
    val options by model.options.collectAsState()
    val display = LocalDisplay.current
    val navigator = com.yourfinanceapp.app.ui.common.LocalNavigator.current
    val notice = com.yourfinanceapp.app.ui.common.LocalNotice.current
    // FR-DBT-003: a borrowing from a loan or a card opens as a transfer from that account.
    val form = com.yourfinanceapp.app.ui.common.rememberForm(display.format) {
        TransactionForm(display.format, accountId).also { f ->
            type?.let { f.choose(TransactionType.fromCode(it)) }
            // FR-ACC-023: paying a card opens with the card and what it owes.
            f.toAccountId = toAccountId
            amountMinor?.let(f::propose)
            // FR-SHP-010: what was bought is in the currency of its list, whatever the account that pays it.
            f.typedIn = currency
            note?.let { f.note = it }
        }
    }
    // FR-TRX-025: editing the latest transaction loads it and saves it in place.
    com.yourfinanceapp.app.ui.common.FillOnce(editId ?: repeatId) {
        editId?.let { model.fill(it, form) }
        // FR-TRX-030: the same movement again, as a new one of today.
        repeatId?.let { model.fill(it, form); form.repeat() }
    }
    // DEC-173: a cash advance arrives by default in an account of the local currency.
    LaunchedEffect(options.accounts, form.type, display.localCurrency) {
        // An account or a category no longer offered is chosen again.
        if (repeatId != null && options.loaded) form.keepOffered(options)
        // BR-TRX-029: a new record starts with the account used the last time.
        if (editId == null && form.accountId == null && form.type != TransactionType.TRANSFER) form.proposeAccount(options.usualAccount(form.type))
        val card = form.account(options)
        if (form.type == TransactionType.TRANSFER && card?.type == com.yourfinanceapp.rules.ledger.AccountType.CREDIT_CARD && form.toAccountId == null) {
            form.toAccountId = options.accounts.firstOrNull { it.id != card.id && it.type != com.yourfinanceapp.rules.ledger.AccountType.CREDIT_CARD && it.currency == display.localCurrency }?.id
        }
    }
    // DEC-227: what is typed in another currency, and what a transfer between currencies delivers, follow the stored
    // rate of the day; of its own day for a movement being edited.
    val (from, to) = form.conversion(options) ?: (null to null)
    val exchange = rememberExchange(from, to, form.day(LocalDate.now()).takeIf { it != LocalDate.now() })
    com.yourfinanceapp.app.ui.shell.GuardBack(form)
    var confirming by remember { mutableStateOf<TransactionInput?>(null) }
    // DEC-174: the description of a cash advance that does not fit with the user's own note, and the choice to keep only theirs.
    var tooLong by remember { mutableStateOf<Pair<TransactionInput, String>?>(null) }
    var ownNote by rememberSaveable { mutableStateOf(false) }
    val advanceNote = stringResource(R.string.dbt_note_advance)
    // Only one save at a time: a second touch records nothing more.
    var saving by remember { mutableStateOf(false) }
    /** BR-XCT-010: a new movement is recorded at once and can be taken back; changing one that exists asks first. */
    fun save(value: TransactionInput) {
        if (editId != null) model.checkEdit(value) { refused -> if (refused != null) notice.show(refused.text, true) else confirming = value }
        else if (!saving) {
            val cost = when (val c = form.cost(options)) { is com.yourfinanceapp.rules.RuleResult.Ok -> c.value; is com.yourfinanceapp.rules.RuleResult.Rejected -> return notice.show(com.yourfinanceapp.app.core.UserMessages.refusal(c.violation.ruleId, c.violation.detail), true) }
            saving = true
            // FR-ACC-033: said before the movement changes what the form is shown with.
            val keep = form.kept(options)?.takeIf { form.always }?.let { form.accountId!! to it }
            val told: (SaveResult, suspend () -> Pair<Int, Boolean>) -> Unit = { result, undo ->
                if (result.done) { notice.undoable(result.text, undo); navigator.finish() }
                else { saving = false; notice.show(result.text, result.error) }
            }
            if (cost != null) model.recordTransfer(value, cost, keep) { result, ids -> told(result) { model.undoAll(ids) } }
            else model.record(value, list, keep) { result -> told(result) { model.undo(value.id, list) } }
        }
    }
    var receives by rememberSaveable { mutableStateOf(false) }
    val newAccount = com.yourfinanceapp.app.ui.accounts.rememberAccountMaker(options.accounts, options.loaded) { id -> if (receives) form.toAccountId = id else form.accountId = id }
    NewTransactionScreen(
        form, options,
        onSave = {
            when (val input = form.input(options, exchange)) {
                is com.yourfinanceapp.rules.RuleResult.Rejected -> notice.show(com.yourfinanceapp.app.core.UserMessages.refusal(input.violation.ruleId, input.violation.detail), true)
                is com.yourfinanceapp.rules.RuleResult.Ok -> {
                    val card = form.account(options)
                    if (editId != null) save(input.value.copy(id = editId))
                    else if (card == null || !form.isAdvance(options) || ownNote) save(input.value)
                    else {
                        val automatic = advanceNote.format(card.name, display.format.money(input.value.amountMinor, card.currency))
                        when (val note = com.yourfinanceapp.rules.debt.DebtNotes.combine(automatic, input.value.note)) {
                            null -> tooLong = input.value to automatic
                            else -> save(input.value.copy(note = note))
                        }
                    }
                }
            }
        },
        onNewAccount = { receives = it; newAccount(null) },
        tags = com.yourfinanceapp.app.ui.catalog.rememberTagMaker(), people = rememberPersonMaker(), cards = com.yourfinanceapp.app.ui.accounts.rememberDebitCardMaker(), startTyping = editId == null && repeatId == null && amountMinor == null, exchange = exchange,
    )
    tooLong?.let { (input, automatic) ->
        com.yourfinanceapp.app.ui.debts.NoteTooLongDialog(automatic, onUse = { tooLong = null; form.note = automatic; ownNote = true; notice.show(R.string.dbt_note_edit_then_save, false) },
            onKeepMine = { tooLong = null; ownNote = true; save(input) })
    }
    confirming?.let { input ->
        ConfirmDialog(
            stringResource(R.string.trx_confirm_edit_title), stringResource(R.string.trx_confirm_body), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = {
                confirming = null
                model.edit(input) { result -> notice.show(result.text, result.error); if (result.done) navigator.finish() }
            },
            onDismiss = { confirming = null },
        )
    }
}

/** DEC-190: the operating costs between the gross and the net amount, one concept and amount per item. */
@Composable
private fun OperatingCostsEditor(form: TransactionForm, currency: String) {
    val display = LocalDisplay.current
    var adding by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val notice = com.yourfinanceapp.app.ui.common.LocalNotice.current
    Column(Modifier.fillMaxWidth().testTag("operating-costs"), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(stringResource(R.string.trx_costs_title), style = MaterialTheme.typography.titleSmall, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
        form.costs.forEachIndexed { i, c ->
            Row(Modifier.fillMaxWidth().testTag("cost-$i"), verticalAlignment = Alignment.CenterVertically) {
                Text(c.concept, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(display.shown(c.amountMinor, currency), style = MaterialTheme.typography.bodyMedium)
                androidx.compose.material3.IconButton({ form.costs.removeAt(i) }, Modifier.testTag("cost-remove-$i")) {
                    com.yourfinanceapp.app.ui.components.AppIcon("act_close", stringResource(R.string.trx_cost_remove))
                }
            }
        }
        if (form.costs.isNotEmpty()) Text(stringResource(R.string.trx_costs_total, display.shown(form.costs.sumOf { it.amountMinor }, currency)),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val net = form.netFromGross()
        if (net != null && net <= 0) Text(stringResource(R.string.trx_costs_exceed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("costs-exceed"))
        com.yourfinanceapp.app.ui.components.SecondaryButton(stringResource(R.string.trx_cost_add), {
            if (form.costs.size >= com.yourfinanceapp.rules.ledger.OperatingCosts.MAX_ITEMS) notice.show(R.string.trx_costs_max, true) else adding = true
        }, Modifier.fillMaxWidth().testTag("cost-add"), icon = "act_add")
    }
    if (adding) OperatingCostSheet(currency, onAdd = { form.costs.add(it); adding = false }, onDismiss = { adding = false })
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun OperatingCostSheet(currency: String, onAdd: (com.yourfinanceapp.rules.ledger.OperatingCost) -> Unit, onDismiss: () -> Unit) {
    var concept by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var amount by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    val format = LocalDisplay.current.format
    val keep = com.yourfinanceapp.app.ui.shell.keepLanguage()
    com.yourfinanceapp.app.ui.components.FormSheet(onDismiss, dirty = concept.isNotBlank() || amount.isNotBlank()) {
        keep {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().testTag("cost-sheet"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.trx_cost_add), style = MaterialTheme.typography.titleLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                com.yourfinanceapp.app.ui.components.AppTextField(concept, { concept = it }, stringResource(R.string.trx_cost_concept), Modifier.fillMaxWidth().testTag("cost-concept"),
                    hint = stringResource(R.string.trx_cost_concept_hint), text = com.yourfinanceapp.app.ui.components.TextSpec.person())
                val minor = com.yourfinanceapp.app.ui.debts.parseMinor(format, amount)
                com.yourfinanceapp.app.ui.components.AmountField(amount, { amount = it }, "${stringResource(R.string.trx_cost_amount)} ($currency)", Modifier.fillMaxWidth().testTag("cost-amount"),
                    error = if (amount.isNotBlank() && (minor == null || minor <= 0)) stringResource(R.string.msg_c_amount_positive) else null)
                val ready = concept.isNotBlank() && minor != null && minor > 0
                com.yourfinanceapp.app.ui.components.PrimaryButton(stringResource(R.string.action_save), { if (ready) onAdd(com.yourfinanceapp.rules.ledger.OperatingCost(concept.trim(), minor!!)) },
                    Modifier.fillMaxWidth().testTag("cost-save"), icon = "act_save", enabled = ready)
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
}
