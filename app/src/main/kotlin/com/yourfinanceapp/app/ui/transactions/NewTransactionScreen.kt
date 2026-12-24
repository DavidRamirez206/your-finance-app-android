package com.yourfinanceapp.app.ui.transactions

import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.colorOf
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.catalog.PersonDraft
import com.yourfinanceapp.app.ui.catalog.PersonSheet
import com.yourfinanceapp.app.ui.catalog.TagDraft
import com.yourfinanceapp.app.ui.catalog.TagSheet
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.SearchSheet
import com.yourfinanceapp.app.ui.components.SheetRow
import com.yourfinanceapp.app.ui.components.inkOn
import com.yourfinanceapp.app.ui.common.Labels
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.theme.pressBounce
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType

/** Which list is open: one sheet at a time. */
private enum class Choosing { ACCOUNT, TO_ACCOUNT, CATEGORY, PERSON, TAG, NEW_TAG, NEW_PERSON }

/**
 * UI-TRX-004, UI-TRX-005: type, amount, accounts and category, the calculator keypad, and the details tab.
 * [onSave] receives the filled form; checking, confirming and saving happen outside.
 */
@Composable
fun NewTransactionScreen(
    form: TransactionForm, options: TransactionOptions, onSave: () -> Unit, onNewAccount: () -> Unit,
    onCreateTag: (TagDraft) -> Unit = {}, onCreatePerson: (PersonDraft) -> Unit = {},
) {
    var choosing by rememberSaveable { mutableStateOf<Choosing?>(null) }
    var details by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().testTag("new-transaction-screen")) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l, vertical = Spacing.s),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            TypeSelector(form.type, form::choose)
            AmountDisplay(form, options)
            Choices(form, options, onChoose = { choosing = it }, onNewAccount = onNewAccount)
        }
        Box {
            Keypad(form, onSave)
            // UI-TRX-005: a small tab on the right edge, centered, opens the details.
            DetailsTab(Modifier.align(Alignment.CenterEnd)) { details = true }
        }
    }
    when (choosing) {
        Choosing.ACCOUNT, Choosing.TO_ACCOUNT -> {
            val to = choosing == Choosing.TO_ACCOUNT
            SearchSheet(
                stringResource(if (to) R.string.trx_to_account else if (form.type == TransactionType.TRANSFER) R.string.trx_from_account else R.string.trx_account),
                options.accountsFor(form.type).filter { !to || it.id != form.accountId }.map { a ->
                    SheetRow(a.id, a.name, "${stringResource(Labels.accountType(a.type))} · ${a.currency}" + if (a.joint) " · ${stringResource(R.string.acc_joint)}" else "", Labels.accountIcon(a.type.code),
                        colorOf(a.color, MaterialTheme.colorScheme.secondaryContainer), inkOn(a.color.takeIf { it.length == 7 } ?: "#888888").color,
                        selected = a.id == (if (to) form.toAccountId else form.accountId))
                },
                onPick = { id -> if (to) form.toAccountId = id else { form.accountId = id; if (form.toAccountId == id) form.toAccountId = null }; choosing = null },
                onDismiss = { choosing = null }, tag = if (to) "to-account" else "account",
            )
        }
        Choosing.CATEGORY -> CategoryPickerSheet(options, form.type, form.categoryId, onPick = { form.categoryId = it; choosing = null }, onDismiss = { choosing = null })
        Choosing.PERSON -> SearchSheet(
            stringResource(if (form.type == TransactionType.INCOME) R.string.trx_payer else R.string.trx_payee),
            options.people.map { SheetRow(it.id, it.name, selected = it.id == form.personId) },
            onPick = { form.personId = if (form.personId == it) null else it; choosing = null }, onDismiss = { choosing = null }, tag = "person",
            footer = { SecondaryButton(stringResource(R.string.cpt_new_title), { choosing = Choosing.NEW_PERSON }, Modifier.fillMaxWidth().testTag("person-new"), icon = "act_add") },
        )
        // Tags are chosen over the details, which stay open (TagPicker).
        Choosing.TAG, Choosing.NEW_TAG -> Unit
        Choosing.NEW_PERSON -> PersonSheet(PersonDraft(null, "", ""), onSave = { choosing = null; onCreatePerson(it) }, onDelete = null, onDismiss = { choosing = null })
        null -> Unit
    }
    if (details) DetailsSheet(form, options, onPerson = { details = false; choosing = Choosing.PERSON }, onCreateTag = onCreateTag) { details = false }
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

/** The amount, large, shrinking as it grows so it always fits; "+", "−" or two arrows by type. */
@Composable
private fun AmountDisplay(form: TransactionForm, options: TransactionOptions) {
    val currency = form.purchaseCurrency?.takeIf { form.foreignPurchase(options) } ?: form.account(options)?.currency ?: LocalDisplay.current.localCurrency
    val sign = when (form.type) { TransactionType.INCOME -> "+"; TransactionType.EXPENSE -> "−"; TransactionType.TRANSFER -> "⇄" }
    val color = when (form.type) {
        TransactionType.INCOME -> MaterialTheme.colorScheme.tertiary
        TransactionType.EXPENSE -> MaterialTheme.colorScheme.error
        TransactionType.TRANSFER -> MaterialTheme.colorScheme.onSurface
    }
    // DEC-190: with a gross amount the net amount is computed and cannot be typed.
    AmountBox(sign, form.shownAmount, currency, color, !form.grossMode && form.target == AmountTarget.AMOUNT, form, "amount", big = true) { if (!form.grossMode) form.target = AmountTarget.AMOUNT }
    if (form.grossMode) Text(stringResource(R.string.trx_net_computed), Modifier.fillMaxWidth().testTag("net-computed"), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End)
    // BR-ACC-004: more than an account holds is said while typing, not only when saving.
    val from = form.account(options)
    val typed = form.preview(form.amount)
    val available = from?.availableMinor
    if (form.type != TransactionType.INCOME && from != null && available != null && typed != null && typed > available) {
        Text(stringResource(if (from.type.isDebt) R.string.trx_more_than_limit else R.string.trx_more_than_balance, LocalDisplay.current.shown(available, from.currency)), Modifier.fillMaxWidth().testTag("amount-over-balance"),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.End)
    }
    // BR-XCT-001: an amount too large is said at once.
    val problem = form.amount.takeIf { it.isNotEmpty() }?.let { form.evaluate(it) as? com.yourfinanceapp.rules.RuleResult.Rejected }
    if (problem != null && problem.violation.detail == "result above the maximum") {
        Text(stringResource(R.string.amount_too_big), Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.End)
    }
    // DEC-173: a credit card purchase may be made in another of the user's currencies.
    if (form.allowsInstallments(options) && form.type == TransactionType.EXPENSE && options.currencies.size > 1) {
        var choosingCurrency by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        val cardCurrency = form.account(options)?.currency.orEmpty()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.trx_purchase_currency), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            com.yourfinanceapp.app.ui.components.AppChip(form.purchaseCurrency ?: cardCurrency, form.foreignPurchase(options), { choosingCurrency = true }, Modifier.testTag("purchase-currency"))
        }
        if (form.foreignPurchase(options)) {
            val converted = form.purchaseConverted
            Text(when {
                converted == null -> stringResource(R.string.trx_no_rate)
                else -> stringResource(R.string.trx_purchase_recorded, LocalDisplay.current.shown(converted, cardCurrency)) + (form.purchaseRate?.let { " · $it" } ?: "")
            }, Modifier.fillMaxWidth().testTag("purchase-converted"), style = MaterialTheme.typography.bodySmall,
                color = if (converted == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End)
        }
        if (choosingCurrency) {
            com.yourfinanceapp.app.ui.components.SearchSheet(stringResource(R.string.trx_purchase_currency),
                options.currencies.map { com.yourfinanceapp.app.ui.components.SheetRow(it, it, selected = it == (form.purchaseCurrency ?: cardCurrency)) },
                onPick = { form.purchaseCurrency = it.takeIf { c -> c != cardCurrency }; choosingCurrency = false }, onDismiss = { choosingCurrency = false }, tag = "purchase-currencies")
        }
    }
    if (form.needsReceived(options)) {
        Text(stringResource(R.string.trx_received), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // DEC-179: computed with the rate of the day, not typed.
        AmountBox("", form.received, form.toAccount(options)?.currency.orEmpty(), MaterialTheme.colorScheme.onSurface, false, form, "received") { }
        val conversion = form.conversion
        Text(if (form.noRate) stringResource(R.string.trx_no_rate) else conversion?.let { stringResource(R.string.trx_rate_used, it) }.orEmpty(),
            Modifier.fillMaxWidth().testTag("conversion-rate"), style = MaterialTheme.typography.bodySmall,
            color = if (form.noRate) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End)
    }
    if (form.type == TransactionType.INCOME) {
        Text(stringResource(R.string.trx_gross), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.trx_gross_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("gross-hint"))
        AmountBox("", form.gross, currency, MaterialTheme.colorScheme.onSurface, form.target == AmountTarget.GROSS, form, "gross") { form.target = AmountTarget.GROSS }
        if (form.grossMode) OperatingCostsEditor(form, currency)
    }
}

@Composable
private fun AmountBox(sign: String, text: String, currency: String, color: Color, active: Boolean, form: TransactionForm, tag: String, big: Boolean = false, onClick: () -> Unit) {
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
            Text(currency, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AnimatedVisibility(hasOperator && preview != null) {
            Text("= ${LocalDisplay.current.format.format(preview ?: 0)}", Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End)
        }
    }
}

/** What an account holds right now, so the user sees it while recording (masked when amounts are hidden). */
@Composable
private fun balanceOf(account: AccountOption?): String? = account?.let { stringResource(R.string.trx_balance_now, LocalDisplay.current.shown(it.balanceMinor, it.currency)) }

@Composable
private fun Choices(form: TransactionForm, options: TransactionOptions, onChoose: (Choosing) -> Unit, onNewAccount: () -> Unit) {
    if (options.accounts.isEmpty()) {
        ChoiceRow(stringResource(R.string.trx_account), stringResource(R.string.trx_create_account), "nav_accounts", "choose-account", onClick = onNewAccount)
        return
    }
    if (form.type == TransactionType.TRANSFER) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Box(Modifier.weight(1f)) {
                ChoiceRow(stringResource(R.string.trx_from_account), form.account(options)?.name, "nav_accounts", "choose-account", balanceOf(form.account(options))) { onChoose(Choosing.ACCOUNT) }
            }
            AppIcon("act_back", null, Modifier.size(20.dp).rotate(180f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Box(Modifier.weight(1f)) {
                ChoiceRow(stringResource(R.string.trx_to_account), form.toAccount(options)?.name, "nav_accounts", "choose-to-account", balanceOf(form.toAccount(options))) { onChoose(Choosing.TO_ACCOUNT) }
            }
        }
    } else {
        ChoiceRow(stringResource(R.string.trx_account), form.account(options)?.name, form.account(options)?.let { Labels.accountIcon(it.type.code) } ?: "nav_accounts", "choose-account", balanceOf(form.account(options))) { onChoose(Choosing.ACCOUNT) }
        val category = options.categories.firstOrNull { it.id == form.categoryId }
        ChoiceRow(stringResource(R.string.trx_category), category?.path, category?.icon ?: "nav_spending", "choose-category") { onChoose(Choosing.CATEGORY) }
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

@Composable
private fun DetailsTab(modifier: Modifier, onClick: () -> Unit) {
    val description = stringResource(R.string.trx_details)
    Box(
        modifier.width(24.dp).height(72.dp).clip(RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp)).background(MaterialTheme.colorScheme.primaryContainer)
            .clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = description }.testTag("details-tab"),
        contentAlignment = Alignment.Center,
    ) { AppIcon("act_back", null, size = 16.dp, tint = MaterialTheme.colorScheme.onPrimaryContainer) }
}

/** UI-TRX-005: note, tags, payer or payee, payment method, warranty, and installments on a credit card. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailsSheet(form: TransactionForm, options: TransactionOptions, onPerson: () -> Unit, onCreateTag: (TagDraft) -> Unit, onDismiss: () -> Unit) {
    var removing by remember { mutableStateOf<String?>(null) }
    // UI-TAG-001: like the warranty, the tags open over the details, which stay open behind them.
    var tags by rememberSaveable { mutableStateOf<Choosing?>(null) }
    val keep = keepLanguage()
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        keep {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).padding(bottom = Spacing.xl).testTag("details"),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Text(stringResource(R.string.trx_details), style = MaterialTheme.typography.titleLarge)
                AppTextField(form.note, { form.note = it }, stringResource(R.string.trx_note), Modifier.fillMaxWidth().testTag("note"), icon = "act_note", singleLine = false, text = com.yourfinanceapp.app.ui.components.TextSpec.note())
                // UI-TAG-001: each chosen tag in its color with an "x"; "Add tag" leaves after the third (BR-TRX-006).
                Label(R.string.trx_tags)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    form.tagIds.mapNotNull { id -> options.tags.firstOrNull { it.id == id } }.forEach { t -> ChosenTag(t) { removing = t.id } }
                }
                if (form.tagIds.size < MAX_TAGS) ChoiceRow(stringResource(R.string.trx_add_tag), null, "act_tag", "add-tag", onClick = { tags = Choosing.TAG })
                if (form.type != TransactionType.TRANSFER) {
                    ChoiceRow(stringResource(if (form.type == TransactionType.INCOME) R.string.trx_payer else R.string.trx_payee),
                        options.names[form.personId], "nav_profile", "choose-person", onClick = onPerson)
                }
                Label(R.string.trx_method)
                // DEC-178: the account sets the method, or offers cash and bank transfer.
                val accountType = form.account(options)?.type
                val methods = com.yourfinanceapp.rules.ledger.Transactions.paymentMethods(form.type, accountType)
                val forced = com.yourfinanceapp.rules.ledger.Transactions.forcedMethod(form.type, accountType)
                LaunchedEffect(form.type, accountType) { if (forced != null) form.method = forced else if (form.method !in methods) form.method = null }
                FlowChips(methods.map { it.code to stringResource(methodLabel(it)) }, setOfNotNull(form.method?.code), tag = "method") { code ->
                    val chosen = PaymentMethod.entries.first { it.code == code }
                    if (forced == null) form.method = if (form.method == chosen) null else chosen
                }
                if (forced != null) Text(stringResource(R.string.trx_method_by_account), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("method-by-account"))
                if (form.type == TransactionType.EXPENSE) {
                    // UI-WAR-001: the warranty is set in its own window, with "None", "Cancel" and "OK".
                    var warranty by rememberSaveable { mutableStateOf(false) }
                    WarrantyRow(form.warrantyMonths, form.warrantyProduct) { warranty = true }
                    if (warranty) WarrantyDialog(form.warrantyMonths, form.warrantyProduct,
                        onAccept = { m, p -> form.warrantyMonths = m.toString(); form.warrantyProduct = p; warranty = false },
                        onNone = { form.warrantyMonths = ""; form.warrantyProduct = ""; warranty = false },
                        onCancel = { warranty = false })
                }
                if (form.allowsInstallments(options)) {
                    Label(R.string.trx_installments)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ if (form.installments > 1) form.installments-- }, Modifier.testTag("installments-less")) { Text("−", style = MaterialTheme.typography.titleLarge) }
                        Text("${form.installments}", Modifier.width(48.dp).testTag("installments"), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge)
                        IconButton({ if (form.installments < 48) form.installments++ }, Modifier.testTag("installments-more")) { Text("+", style = MaterialTheme.typography.titleLarge) }
                    }
                }
            }
        }
    }
    when (tags) {
        // The tags with a search and a way to create one; each touch adds or removes a tag, up to three.
        Choosing.TAG -> SearchSheet(
            stringResource(R.string.trx_add_tag),
            options.tags.map { SheetRow(it.id, it.name, color = it.color?.let { c -> colorOf(c, MaterialTheme.colorScheme.secondaryContainer) }, selected = it.id in form.tagIds) },
            onPick = { id -> if (id in form.tagIds) form.tagIds.remove(id) else if (form.tagIds.size < MAX_TAGS) form.tagIds.add(id) }, onDismiss = { tags = null }, tag = "tags",
            footer = { SecondaryButton(stringResource(R.string.tag_new_title), { tags = Choosing.NEW_TAG }, Modifier.fillMaxWidth().testTag("tags-new"), icon = "act_add") },
        )
        // A new tag goes back to the details once saved; the confirmation and the creation happen outside.
        Choosing.NEW_TAG -> TagSheet(TagDraft(null, "", "#1565c0"), onSave = { tags = null; onCreateTag(it) }, onDelete = null, onDismiss = { tags = Choosing.TAG })
        else -> Unit
    }
    removing?.let { id ->
        ConfirmDialog(stringResource(R.string.trx_remove_tag), stringResource(R.string.trx_remove_tag_body), stringResource(R.string.action_remove), stringResource(R.string.action_cancel),
            onConfirm = { form.tagIds.remove(id); removing = null }, onDismiss = { removing = null }, destructive = true)
    }
}

@Composable
private fun ChosenTag(tag: NamedOption, onRemove: () -> Unit) {
    val hex = tag.color?.takeIf { it.length == 7 } ?: "#888888"
    val ink = inkOn(hex)
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(colorOf(hex, MaterialTheme.colorScheme.secondaryContainer)).padding(start = Spacing.m, end = Spacing.xs).testTag("chosen-tag-${tag.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(tag.name, style = MaterialTheme.typography.labelLarge.merge(ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
        IconButton(onRemove, Modifier.size(32.dp).testTag("remove-tag-${tag.id}")) { AppIcon("act_close", stringResource(R.string.action_remove), size = 16.dp, tint = ink.color) }
    }
}

private const val MAX_TAGS = com.yourfinanceapp.rules.ledger.Transactions.MAX_TAGS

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
fun NewTransactionRoute(accountId: String?, type: String? = null, editId: String? = null, model: NewTransactionViewModel = androidx.lifecycle.viewmodel.compose.viewModel()) {
    val options by model.options.collectAsState()
    val display = LocalDisplay.current
    val navigator = com.yourfinanceapp.app.ui.common.LocalNavigator.current
    val notice = com.yourfinanceapp.app.ui.common.LocalNotice.current
    // FR-DBT-003: a borrowing from a loan or a card opens as a transfer from that account.
    val form = remember(display.format) { TransactionForm(display.format, accountId).also { f -> type?.let { f.choose(TransactionType.fromCode(it)) } } }
    // FR-TRX-025: editing the latest transaction loads it and saves it in place.
    LaunchedEffect(editId) { editId?.let { model.loadForEdit(it, form) } }
    // DEC-173: a cash advance arrives by default in an account of the local currency.
    LaunchedEffect(options.accounts, form.type) {
        // BR-ACC-019: an income is never recorded in a joint account.
        if (form.type == TransactionType.INCOME && form.account(options)?.joint == true) form.accountId = null
        val card = form.account(options)
        if (form.type == TransactionType.TRANSFER && card?.type == com.yourfinanceapp.rules.ledger.AccountType.CREDIT_CARD && form.toAccountId == null) {
            form.toAccountId = options.accounts.firstOrNull { it.id != card.id && it.type != com.yourfinanceapp.rules.ledger.AccountType.CREDIT_CARD && it.currency == display.localCurrency }?.id
        }
    }
    // DEC-173: a purchase in another currency is converted into the card's at the stored rate of the day.
    val purchaseFrom = form.purchaseCurrency
    val cardCurrency = form.account(options)?.currency
    LaunchedEffect(form.foreignPurchase(options), typedAmount(form), purchaseFrom, cardCurrency) {
        if (!form.foreignPurchase(options) || purchaseFrom == null || cardCurrency == null) { form.purchaseConverted = null; form.purchaseRate = null; return@LaunchedEffect }
        val rate = model.rate(purchaseFrom, cardCurrency)
        val typed = form.preview(form.amount)
        form.purchaseConverted = if (rate != null && typed != null) com.yourfinanceapp.rules.currency.Conversion.convert(typed, rate.rate) else null
        form.purchaseRate = rate?.let { r -> "1 $purchaseFrom = ${display.format.format(com.yourfinanceapp.rules.currency.Conversion.convert(100, r.rate))} $cardCurrency" }
    }
    // DEC-179: the amount received between currencies follows the amount, at the stored rate of the day.
    val from = form.account(options)?.currency
    val to = form.toAccount(options)?.currency
    val typed = form.preview(form.amount)
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    LaunchedEffect(form.needsReceived(options), typed, from, to) {
        if (!form.needsReceived(options) || from == null || to == null) { form.conversion = null; form.noRate = false; return@LaunchedEffect }
        val rate = model.rate(from, to)
        form.noRate = rate == null
        form.setConverted(if (rate != null && typed != null) com.yourfinanceapp.rules.currency.Conversion.convert(typed, rate.rate) else null)
        form.conversion = rate?.let { r -> "1 $from = ${display.format.format(com.yourfinanceapp.rules.currency.Conversion.convert(100, r.rate))} $to" + (r.rateDate?.let { d -> " · " + d.format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).withLocale(locale)) } ?: "") }
    }
    com.yourfinanceapp.app.ui.shell.GuardBack(form)
    var confirming by remember { mutableStateOf<com.yourfinanceapp.app.transactions.domain.TransactionInput?>(null) }
    var newTag by remember { mutableStateOf<TagDraft?>(null) }
    var newPerson by remember { mutableStateOf<PersonDraft?>(null) }
    NewTransactionScreen(
        form, options,
        onSave = {
            when (val input = form.input(options)) {
                is com.yourfinanceapp.rules.RuleResult.Rejected -> notice.show(com.yourfinanceapp.app.core.UserMessages.refusal(input.violation.ruleId, input.violation.detail), true)
                is com.yourfinanceapp.rules.RuleResult.Ok -> {
                    val value = if (editId != null) input.value.copy(id = editId) else input.value
                    val answer: (SaveResult?) -> Unit = { refused -> if (refused != null) notice.show(refused.text, true) else confirming = value }
                    if (editId != null) model.checkEdit(value, answer) else model.check(value, answer)
                }
            }
        },
        onNewAccount = { navigator.open(com.yourfinanceapp.app.ui.shell.Route.EditAccount()) },
        onCreateTag = { d -> model.checkTag(d.name, d.color) { refused -> if (refused != null) notice.show(refused.text, true) else newTag = d } },
        onCreatePerson = { d -> val refused = model.checkPerson(d.first, d.last); if (refused != null) notice.show(refused.text, true) else newPerson = d },
    )
    newTag?.let { d ->
        ConfirmDialog(stringResource(R.string.tag_confirm_new), stringResource(R.string.tag_confirm_body), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { newTag = null; model.createTag(d.name, d.color) { r, id -> notice.show(r.text, r.error); if (id != null && form.tagIds.size < MAX_TAGS) form.tagIds.add(id) } },
            onDismiss = { newTag = null })
    }
    newPerson?.let { d ->
        fun create(saved: Boolean) { newPerson = null; model.createPerson(d.first, d.last, saved) { r, id -> notice.show(r.text, r.error); if (id != null) form.personId = id } }
        com.yourfinanceapp.app.ui.components.SaveContactDialog(stringResource(R.string.contact_save_title, "${d.first} ${d.last}"), stringResource(R.string.contact_save_body),
            onSave = { create(true) }, onOnlyOnce = { create(false) }, onCancel = { newPerson = null })
    }
    confirming?.let { input ->
        ConfirmDialog(
            stringResource(if (editId != null) R.string.trx_confirm_edit_title else R.string.trx_confirm_title), stringResource(R.string.trx_confirm_body), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = {
                confirming = null
                val after: (SaveResult) -> Unit = { result -> notice.show(result.text, result.error); if (result.done) navigator.back() }
                if (editId != null) model.edit(input, after) else model.record(input, after)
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
            Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().testTag("cost-sheet"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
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

private fun typedAmount(form: TransactionForm): String = form.amount

