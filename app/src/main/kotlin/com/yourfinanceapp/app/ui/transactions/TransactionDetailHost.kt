package com.yourfinanceapp.app.ui.transactions

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.accounts.domain.CardExpense
import com.yourfinanceapp.app.ui.catalog.rememberTagMaker
import com.yourfinanceapp.app.ui.common.LocalNavigator
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.shell.Route

/** Opens a transaction's detail; null outside a [TransactionDetailHost]. */
val LocalOpenTransaction = staticCompositionLocalOf<((String) -> Unit)?> { null }

/**
 * Opens the detail of a transaction from any list (the latest transactions of the home or of an account, a debt's
 * records): the same detail, edit and delete the history gives (FR-TRX-024). Every [com.yourfinanceapp.app.ui.home.TransactionLine] inside opens it.
 */
@Composable
fun TransactionDetailHost(content: @Composable () -> Unit) {
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    // NFR-PERF-001: every screen is inside one of these, so what a detail needs is read when the first one is opened. From then on it
    // stays: what is started from it, such as a split, goes on after it closes.
    var used by rememberSaveable { mutableStateOf(false) }
    CompositionLocalProvider(LocalOpenTransaction provides { id -> used = true; opened = id }) { content() }
    if (used) TransactionDetail(opened, viewModel(key = "transaction-detail")) { opened = null }
}

/** The detail of the transaction [id], or nothing while there is none; only its id is kept, so it is read again when the phone turns. */
@Composable
fun TransactionDetail(id: String?, model: HistoryViewModel, onClose: () -> Unit) {
    val options by model.options.collectAsState()
    val navigator = LocalNavigator.current
    val notice = LocalNotice.current
    var opened by remember(id) { mutableStateOf<OpenedTransaction?>(null) }
    // Its id, amount and currency: what the split needs, kept when the phone turns.
    var splitting by rememberSaveable { mutableStateOf<Triple<String, Long, String>?>(null) }
    var refunding by rememberSaveable { mutableStateOf<RefundTarget?>(null) }
    // Its card and its id (FR-ACC-038 A4).
    var deferring by rememberSaveable { mutableStateOf<Pair<String, String>?>(null) }
    // From what came back to its expense.
    var shown by rememberSaveable(id) { mutableStateOf(id) }
    LaunchedEffect(shown) { if (shown != null) model.open(shown!!) { if (it == null) onClose() else opened = it } }
    opened?.let { o ->
        TransactionDialog(o, options, rememberTagMaker(),
            onReclassify = { note, category, tags -> onClose(); model.reclassify(o.row.id, note, category, tags) { notice.show(it.text, it.error) } },
            onDelete = { onClose(); model.delete(o.row.id) { notice.show(it.text, it.error) } },
            onClose = onClose,
            onFullEdit = { onClose(); navigator.open(Route.EditTransaction(o.row.id)) },
            onRepeat = { onClose(); navigator.open(Route.NewTransaction(repeatId = o.row.id)) },
            onSplit = { onClose(); splitting = Triple(o.row.id, o.row.amountMinor, o.row.currency) },
            onRefund = { onClose(); refunding = RefundTarget(o.row.id, o.facts.refundableMinor, o.row.currency, o.row.account.orEmpty(), o.facts.onCard, o.facts.installmentsPayment != null) },
            onDefer = { onClose(); o.facts.deferFrom?.let { deferring = it to o.row.id } },
            onInstallments = { onClose(); navigator.open(Route.PlannedDetail(it)) },
            onOpen = { opened = null; shown = it },
            onPart = { debt -> onClose(); navigator.open(Route.DebtDetail(debt)) })
    }
    refunding?.let { target ->
        val card by produceState<CardExpense?>(null, target.id) { value = model.refunding(target.id) }
        RefundSheet(target, card = card, onConfirm = { amount, cashback -> refunding = null; model.refund(target.id, amount, cashback) { r -> r.id?.let { notice.undoable(r.text) { model.undo(it) } } ?: notice.show(r.text, r.error) } }, onDismiss = { refunding = null })
    }
    deferring?.let { (card, id) -> com.yourfinanceapp.app.ui.accounts.DeferRoute(card, id, onDone = { deferring = null }) }
    splitting?.let { (expense, amount, currency) -> com.yourfinanceapp.app.ui.debts.SplitWithFriends(expense, amount, currency, onDone = { splitting = null }) }
}
