package com.yourfinanceapp.app.ui.transactions

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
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
    val model: HistoryViewModel = viewModel(key = "transaction-detail")
    val options by model.options.collectAsState()
    val navigator = LocalNavigator.current
    val notice = LocalNotice.current
    var opened by remember { mutableStateOf<OpenedTransaction?>(null) }
    var splitting by remember { mutableStateOf<OpenedTransaction?>(null) }
    val open: (String) -> Unit = { id -> model.open(id) { opened = it } }
    CompositionLocalProvider(LocalOpenTransaction provides open) { content() }
    opened?.let { o ->
        TransactionDialog(o, options,
            onReclassify = { note, category, tags -> opened = null; model.reclassify(o.row.id, note, category, tags) { notice.show(it.text, it.error) } },
            onDelete = { opened = null; model.delete(o.row.id) { notice.show(it.text, it.error) } },
            onClose = { opened = null },
            onFullEdit = { opened = null; navigator.open(Route.EditTransaction(o.row.id)) },
            onSplit = if (com.yourfinanceapp.app.core.Features.social) ({ opened = null; splitting = o }) else null)
    }
    splitting?.let { o -> com.yourfinanceapp.app.ui.debts.SplitWithFriends(o.row.id, o.row.amountMinor, o.row.currency, onDone = { splitting = null }) }
}
