package com.yourfinanceapp.app.ui.accounts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FloatingActionButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.cards.domain.CardView
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.rules.card.CardKind
import com.yourfinanceapp.app.accounts.domain.CardToPay
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.ui.common.Labels
import com.yourfinanceapp.app.ui.common.LocalNavigator
import com.yourfinanceapp.app.ui.common.Money
import com.yourfinanceapp.app.ui.common.colorOf
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.EmptyState
import com.yourfinanceapp.app.ui.components.IconBadge
import com.yourfinanceapp.app.ui.components.LineChart
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.inkOn
import com.yourfinanceapp.app.ui.currencies.LocalWorth
import com.yourfinanceapp.app.ui.home.TransactionLine
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.text.Search

/** UI-ACC-004: every account with its icon, a search, the totals by currency, and a new account. */
@Composable
fun AccountsScreen(
    accounts: List<AccountEntity>?, onOpen: (String) -> Unit, onNew: () -> Unit,
    totals: AccountTotals? = null, currencies: List<com.yourfinanceapp.app.core.db.CurrencyEntity> = emptyList(), onToggleCurrency: (String) -> Boolean = { true },
    cards: List<CardView> = emptyList(), onCard: (String) -> Unit = {}, onNewDebit: () -> Unit = {}, onNewCredit: () -> Unit = {},
) {
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(accounts, query) { Search.filter(accounts.orEmpty(), query) { listOf(it.name, it.description, it.currency) } }
    Box(Modifier.fillMaxSize().testTag("accounts")) {
        LazyColumn(Modifier.fillMaxSize().testTag("accounts-list"), contentPadding = PaddingValues(start = Spacing.l, end = Spacing.l, top = Spacing.s, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            item(key = "search") {
                AppTextField(query, { query = it }, stringResource(R.string.entry_search), Modifier.fillMaxWidth().testTag("accounts-search"), icon = "act_search", text = com.yourfinanceapp.app.ui.components.TextSpec.query())
            }
            if (accounts != null && accounts.isNotEmpty()) {
                item(key = "totals") { Totals(accounts, totals, currencies, onToggleCurrency) }
            }
            if (accounts != null && accounts.isEmpty()) {
                item(key = "empty") {
                    EmptyState("nav_accounts", stringResource(R.string.home_no_accounts_title), stringResource(R.string.home_no_accounts_body)) {
                        PrimaryButton(stringResource(R.string.acc_new_title), onNew, Modifier.testTag("accounts-empty-new"), icon = "act_add")
                    }
                }
            } else if (accounts != null && shown.isEmpty() && Search.filter(cards, query) { listOf(it.name, it.account?.name) }.isEmpty()) {
                item(key = "none") { Text(stringResource(R.string.search_none), Modifier.padding(Spacing.m), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            // DEC-247: the accounts, and apart from them the cards: the debit ones, and the credit ones with what they owe.
            val (credit, own) = shown.partition { it.type == AccountType.CREDIT_CARD.code }
            val debit = Search.filter(cards.filter { it.kind == CardKind.DEBIT }, query) { listOf(it.name, it.account?.name) }
            if (own.isNotEmpty()) item(key = "title-accounts") { ListTitle(R.string.menu_accounts) }
            items(own, key = { it.id }) { AccountRow(it, Modifier.animateItem()) { onOpen(it.id) } }
            if (accounts != null && (query.isBlank() || credit.isNotEmpty() || debit.isNotEmpty())) item(key = "title-cards") { ListTitle(R.string.card_section) }
            items(debit, key = { "card-${it.id}" }) { CardRow(it, Modifier.animateItem()) { onCard(it.id) } }
            items(credit, key = { it.id }) { AccountRow(it, Modifier.animateItem()) { onOpen(it.id) } }
            if (accounts != null && query.isBlank()) item(key = "new-card") {
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    AppChip("+ ${stringResource(R.string.method_debit_card)}", false, onNewDebit, Modifier.testTag("cards-new-debit"))
                    AppChip("+ ${stringResource(R.string.acc_type_credit_card)}", false, onNewCredit, Modifier.testTag("cards-new-credit"))
                }
            }
        }
        FloatingActionButton(onNew, Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(Spacing.l).testTag("accounts-new"),
            containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
            AppIcon("act_add", stringResource(R.string.acc_new_title), tint = MaterialTheme.colorScheme.onPrimary)
        }
    }
}

/**
 * DEC-201: everything the user has in the local currency (the enabled accounts at today's stored rate), and the
 * balance in each of up to three currencies the user chooses, searched among their currencies. The overall
 * balance is the sum of the accounts (SRC L130).
 */
@Composable
private fun Totals(accounts: List<AccountEntity>, totals: AccountTotals?, currencies: List<com.yourfinanceapp.app.core.db.CurrencyEntity>, onToggle: (String) -> Boolean) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    val notice = com.yourfinanceapp.app.ui.common.LocalNotice.current
    val spanish = com.yourfinanceapp.app.ui.common.LocalDisplay.current.language == "es"
    AppCard(Modifier.fillMaxWidth().testTag("accounts-totals")) {
        if (totals == null) {
            // Before the conversion is ready: one total per currency.
            Text(stringResource(R.string.acc_total), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            accounts.groupBy { it.currency }.mapValues { (_, list) -> list.sumOf { it.balanceMinor } }.toSortedMap().forEach { (currency, total) -> Money(total, currency, style = MaterialTheme.typography.headlineSmall) }
            return@AppCard
        }
        Text(stringResource(R.string.acc_total_local, totals.local), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Money(totals.localMinor, totals.local, Modifier.testTag("accounts-total-local"), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.acc_total_local_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (totals.missing.isNotEmpty()) Text(stringResource(R.string.acc_total_missing, totals.missing.joinToString(", ")), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("accounts-total-missing"))
        androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = Spacing.xs))
        Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { choosing = true }.testTag("accounts-choose-currencies"), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.acc_total_by_currency), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            AppIcon("act_expand", stringResource(R.string.acc_choose_currencies), size = 20.dp, modifier = Modifier.padding(Spacing.xs))
        }
        totals.byCurrency.forEach { (code, total) ->
            Row(Modifier.fillMaxWidth().testTag("accounts-total-$code"), verticalAlignment = Alignment.CenterVertically) {
                Text(code, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Money(total, code, style = MaterialTheme.typography.titleMedium)
            }
        }
    }
    if (choosing) {
        val shown = totals?.byCurrency?.map { it.first }.orEmpty().toSet()
        com.yourfinanceapp.app.ui.components.SearchSheet(
            stringResource(R.string.acc_choose_currencies),
            currencies.map { com.yourfinanceapp.app.ui.components.SheetRow(it.code, it.code, if (spanish) it.nameEs else it.nameEn, selected = it.code in shown) },
            onPick = { code -> if (!onToggle(code)) notice.show(R.string.acc_currencies_full, true) },
            onDismiss = { choosing = false }, tag = "pick-currency",
        )
    }
}

@Composable
private fun ListTitle(text: Int) = Text(stringResource(text), Modifier.padding(top = Spacing.s), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

@Composable
private fun AccountRow(account: AccountEntity, modifier: Modifier, onClick: () -> Unit) {
    val type = AccountType.fromCode(account.type)
    AppCard(modifier.fillMaxWidth().testTag("account-row-${account.id}"), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Labels.accountIcon(account.type), colorOf(account.shownColor, MaterialTheme.colorScheme.primaryContainer), inkOn(safeHex(account.color)).color)
            Spacer(Modifier.width(Spacing.m))
            Column(Modifier.weight(1f)) {
                Text(account.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val joint = if (account.ownerId != null) " · ${stringResource(R.string.acc_joint)}" else ""
                Text(stringResource(Labels.accountType(type)) + joint + if (account.disabled) " · " + stringResource(R.string.acc_disabled_label) else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(horizontalAlignment = Alignment.End) {
                Money(account.balanceMinor, account.currency, style = MaterialTheme.typography.titleSmall)
                LocalWorth(account.balanceMinor, account.currency)
            }
        }
    }
}

/** A stored color that is not "#rrggbb" is shown with a neutral gray rather than failing. */
fun safeHex(color: String): String = color.takeIf { Regex("^#[0-9a-fA-F]{6}$").matches(it) } ?: "#888888"

/** UI-ACC-001: name, icon and type; the 30-day balance chart; the 5 newest transactions and "Show more". */
@Composable
fun AccountDetailScreen(
    detail: AccountDetail?, onEdit: () -> Unit, onNewTransaction: () -> Unit, onShowMore: () -> Unit, onEnable: () -> Unit = {},
    onPay: (CardToPay) -> Unit = {}, onInstallments: () -> Unit = {}, onAdjust: ((com.yourfinanceapp.rules.account.BalanceAdjustment) -> Unit)? = null, people: @Composable () -> Unit = {}, cards: @Composable () -> Unit = {}, onCashback: ((Long) -> Unit)? = null, pockets: @Composable () -> Unit = {},
) {
    if (detail == null) return
    val account = detail.account
    val type = AccountType.fromCode(account.type)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("account-detail"),
        verticalArrangement = Arrangement.spacedBy(Spacing.l),
    ) {
        val color = colorOf(account.shownColor, MaterialTheme.colorScheme.primaryContainer)
        val ink = inkOn(safeHex(account.shownColor))
        Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(color).padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(Labels.accountIcon(account.type), null, size = 28.dp, tint = ink.color, accent = ink.color)
                Spacer(Modifier.width(Spacing.m))
                Column(Modifier.weight(1f)) {
                    Text(account.name, style = MaterialTheme.typography.titleLarge.merge(ink), fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(Labels.accountType(type)), style = MaterialTheme.typography.bodyMedium.merge(ink))
                }
            }
            Money(account.balanceMinor, account.currency, style = MaterialTheme.typography.headlineMedium.merge(ink), color = ink.color)
            LocalWorth(account.balanceMinor, account.currency, style = MaterialTheme.typography.bodyMedium.merge(ink), color = ink.color)
            // BR-ACC-032: what of the balance can be spent.
            if (detail.pocketedMinor > 0) {
                val display = com.yourfinanceapp.app.ui.common.LocalDisplay.current
                Text(stringResource(R.string.pck_available_now, display.shown(account.balanceMinor - detail.pocketedMinor, account.currency), display.shown(detail.pocketedMinor, account.currency)),
                    Modifier.testTag("account-available"), style = MaterialTheme.typography.bodyMedium.merge(ink))
            }
            if (account.description.isNotBlank()) Text(account.description, style = MaterialTheme.typography.bodyMedium.merge(ink))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            // DEC-195: a disabled account takes no new transactions.
            PrimaryButton(stringResource(R.string.home_new_transaction), onNewTransaction, Modifier.weight(1f).testTag("account-new-transaction"), icon = "act_add", enabled = !account.disabled)
            if (account.ownerId == null) SecondaryButton(stringResource(R.string.action_edit), onEdit, Modifier.weight(1f).testTag("account-edit"), icon = "act_edit")
        }
        if (onAdjust != null && !account.disabled) {
            var adjusting by rememberSaveable { mutableStateOf(false) }
            QuietButton(stringResource(R.string.acc_adjust), { adjusting = true }, Modifier.testTag("account-adjust"))
            if (adjusting) AdjustBalanceSheet(type, account.balanceMinor, account.currency, onAdjust = { adjusting = false; onAdjust(it) }, onDismiss = { adjusting = false })
        }
        if (account.disabled && account.ownerId == null) {
            Text(stringResource(R.string.acc_enable_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SecondaryButton(stringResource(R.string.acc_enable), onEnable, Modifier.fillMaxWidth().testTag("account-enable"), icon = "act_add")
        }
        detail.card?.let { CardOwed(it, account.currency, onPay = { onPay(it) }, onInstallments) }
        if (onCashback != null && type == AccountType.CREDIT_CARD && !account.disabled) {
            var recording by rememberSaveable { mutableStateOf(false) }
            SecondaryButton(stringResource(R.string.trx_card_cashback), { recording = true }, Modifier.fillMaxWidth().testTag("card-cashback"), icon = "act_add")
            if (recording) com.yourfinanceapp.app.ui.transactions.CardCashbackSheet(account.name, account.currency, onConfirm = { recording = false; onCashback(it) }, onDismiss = { recording = false })
        }
        pockets()
        cards()
        people()
        AppCard(Modifier.fillMaxWidth().testTag("account-chart")) {
            Text(stringResource(R.string.acc_chart), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            val points = detail.chart?.points.orEmpty()
            val display = com.yourfinanceapp.app.ui.common.LocalDisplay.current
            val tips = points.map { "${com.yourfinanceapp.app.ui.home.longDate(it.date.toString())}: ${it.balanceMinor?.let { b -> display.shown(b, account.currency) } ?: "–"}" }
            LineChart(points.map { it.balanceMinor }, color = MaterialTheme.colorScheme.primary, tip = { tips[it] })
            Text(stringResource(R.string.sta_touch_hint), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AppCard(Modifier.fillMaxWidth().testTag("account-latest")) {
            Text(stringResource(R.string.card_latest_transactions), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (detail.latest.isEmpty()) {
                Text(stringResource(R.string.home_latest_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            detail.latest.forEach { TransactionLine(it) }
            QuietButton(stringResource(R.string.home_show_more), onShowMore, Modifier.testTag("account-show-more"))
        }
        Spacer(Modifier.navigationBarsPadding())
    }
}

@Composable
fun AccountsRoute(model: AccountsViewModel = viewModel(), cardsModel: CardsViewModel = viewModel()) {
    val cards by cardsModel.all.collectAsState()
    val spending by cardsModel.accounts.collectAsState()
    var newDebit by rememberSaveable { mutableStateOf(false) }
    val accounts by model.accounts.collectAsState()
    val navigator = LocalNavigator.current
    val totals by model.totals.collectAsState()
    val currencies by model.currencies.collectAsState()
    AccountsScreen(accounts, onOpen = { navigator.open(Route.AccountDetail(it)) }, onNew = { navigator.open(Route.EditAccount()) },
        totals = totals, currencies = currencies, onToggleCurrency = model::toggle, cards = cards.orEmpty(), onCard = { navigator.open(Route.Card(it)) },
        onNewDebit = { newDebit = true }, onNewCredit = { navigator.open(Route.EditAccount(type = AccountType.CREDIT_CARD.code)) })
    // BR-ACC-027: without a savings or checking account it is created first; back here, the sheet goes on with it.
    val newAccount = rememberAccountMaker(spending.orEmpty(), loaded = spending != null) { newDebit = true }
    if (newDebit && spending != null) DebitCardSheet(spending.orEmpty(), rememberDebitCardMaker(cardsModel), onSaved = { newDebit = false }, onDismiss = { newDebit = false },
        onNewAccount = { type, _ -> newDebit = false; newAccount(type) })
}

/** FR-ACC-023, DEC-236: what the card owes, what of it goes by installments, and the rest, paid by a transfer that is no expense. */
@Composable
private fun CardOwed(card: CardToPay, currency: String, onPay: () -> Unit, onInstallments: () -> Unit) = AppCard(Modifier.fillMaxWidth().testTag("card-owed")) {
    Text(stringResource(R.string.dbt_you_owe), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Money(card.debt.owedMinor, currency, Modifier.testTag("card-owed-total"), style = MaterialTheme.typography.headlineSmall)
    if (card.debt.inInstallmentsMinor > 0) {
        Part(R.string.acc_card_in_installments, card.debt.inInstallmentsMinor, currency, "card-in-installments")
        Part(R.string.acc_card_without_installments, card.debt.toPayMinor, currency, "card-to-pay")
    }
    card.statement?.let { statement ->
        // BR-ACC-034: what the last statement still asks for and until when; what was bought later is in the next one.
        val pay = com.yourfinanceapp.app.ui.home.longDate(statement.payBy.toString())
        if (statement.billedMinor > 0) {
            Part(R.string.acc_card_billed, statement.billedMinor, currency, "card-billed")
            val late = statement.payBy.isBefore(java.time.LocalDate.now())
            Text(stringResource(if (late) R.string.acc_card_pay_late else R.string.acc_card_pay_by, pay), Modifier.testTag("card-pay-by"), style = MaterialTheme.typography.bodyMedium,
                color = if (late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        }
        Text(stringResource(R.string.acc_card_next_cut, com.yourfinanceapp.app.ui.home.longDate(statement.nextCut.toString())), Modifier.testTag("card-next-cut"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Text(stringResource(R.string.acc_card_once), Modifier.testTag("card-once"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (card.debt.toPayMinor > 0) PrimaryButton(stringResource(R.string.acc_card_pay), onPay, Modifier.fillMaxWidth().testTag("card-pay"), icon = "act_check")
    if (card.debt.inInstallmentsMinor > 0) SecondaryButton(stringResource(R.string.acc_card_see_installments), onInstallments, Modifier.fillMaxWidth().testTag("card-installments"), icon = "nav_planned_payments")
}

@Composable
private fun Part(label: Int, minor: Long, currency: String, tag: String) = Row(Modifier.fillMaxWidth().testTag(tag), verticalAlignment = Alignment.CenterVertically) {
    Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Money(minor, currency, style = MaterialTheme.typography.bodyMedium)
}

@Composable
fun AccountDetailRoute(accountId: String, model: AccountDetailViewModel = viewModel()) {
    LaunchedEffect(accountId) { model.watch(accountId) }
    val detail by model.detail.collectAsState()
    val gone by model.gone.collectAsState()
    val navigator = LocalNavigator.current
    // A deleted account (here or on another device) leaves its detail.
    LaunchedEffect(gone) { if (gone) navigator.back() }
    val notice = com.yourfinanceapp.app.ui.common.LocalNotice.current
    var enabling by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    val adjustNote = stringResource(R.string.acc_adjust_note)
    AccountDetailScreen(
        detail,
        onEdit = { navigator.open(Route.EditAccount(accountId)) },
        onNewTransaction = { navigator.open(Route.NewTransaction(accountId)) },
        onShowMore = { navigator.open(Route.AccountHistory(accountId)) },
        onEnable = { enabling = true },
        onPay = { navigator.open(Route.NewTransaction(it.payFrom, type = "transfer", toAccountId = accountId, amountMinor = it.amountMinor)) },
        onInstallments = { navigator.open(Route.PlannedPayments) },
        onAdjust = { navigator.open(Route.NewTransaction(accountId, type = it.type.code, amountMinor = it.amountMinor, note = adjustNote)) },
        onCashback = { amount -> model.cashback(accountId, amount) { r -> r.id?.let { notice.undoable(r.text) { model.undo(it) } } ?: notice.show(r.text, r.error) } },
        people = { com.yourfinanceapp.app.ui.sharing.PeopleCardRoute(com.yourfinanceapp.rules.sharing.ShareKind.ACCOUNT, accountId) },
        cards = { AccountCardsRoute(accountId) },
        pockets = { PocketsRoute(accountId) },
    )
    if (enabling) {
        com.yourfinanceapp.app.ui.components.ConfirmDialog(stringResource(R.string.acc_confirm_enable), stringResource(R.string.acc_confirm_enable_body),
            stringResource(R.string.acc_enable), stringResource(R.string.action_cancel),
            onConfirm = { enabling = false; model.enable(accountId) { r -> notice.show(r.text, r.error) } }, onDismiss = { enabling = false })
    }
}
