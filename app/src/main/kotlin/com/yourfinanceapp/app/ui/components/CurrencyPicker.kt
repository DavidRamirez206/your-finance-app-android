package com.yourfinanceapp.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.size
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.ActionMessages
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.CurrencyEntity
import com.yourfinanceapp.app.currencies.domain.CurrencyChange
import com.yourfinanceapp.app.currencies.domain.CurrencyUseCases
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNotice
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class CurrencyPickerViewModel @Inject constructor(db: AppDatabase, private val currencies: CurrencyUseCases) : ViewModel() {
    val all: StateFlow<List<CurrencyEntity>> = db.currencies().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** FR-CUR-002: a currency the user does not have yet is added first (it needs a connection). */
    /** The job adding it: cancelling it stops waiting for the server (what it already did stays). */
    fun add(code: String, done: (CurrencyChange) -> Unit): kotlinx.coroutines.Job = viewModelScope.launch { done(currencies.add(code)) }
}

/** A currency's row: its code and name in the app's language, searchable by both; one not added yet says so. */
@Composable
fun currencyRows(all: List<CurrencyEntity>, selected: String): List<SheetRow> {
    val spanish = LocalDisplay.current.language == "es"
    val notAdded = stringResource(R.string.cur_not_added)
    return all.map { c -> SheetRow(c.code, "${c.code} · ${if (spanish) c.nameEs else c.nameEn}", if (c.owned) c.symbol else notAdded, selected = c.code == selected) }
}

/**
 * The currency of an account, budget or goal: every currency of the app, searchable by code or name. A
 * currency the user does not have yet is added after confirming ([onAdd] says whether it was added), and
 * then chosen.
 */
@Composable
fun CurrencySheet(all: List<CurrencyEntity>, selected: String, onPick: (String) -> Unit, onAdd: (String, (Boolean) -> Unit) -> (() -> Unit), onDismiss: () -> Unit, tag: String = "currency") {
    var adding by remember { mutableStateOf<String?>(null) }
    // While the server adds it, a wait that can be cancelled (BR-XCT-009: it needs a connection).
    var waiting by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    // The sheet makes way for the confirmation, so the dialog is never left behind it.
    if (adding == null && waiting == null) SearchSheet(stringResource(R.string.acc_currency), currencyRows(all, selected), onPick = { code ->
        if (all.firstOrNull { it.code == code }?.owned == true) onPick(code) else adding = code
    }, onDismiss = onDismiss, tag = tag)
    adding?.let { code ->
        ConfirmDialog(stringResource(R.string.cur_add_confirm, code), stringResource(R.string.cur_add_body), stringResource(R.string.action_add), stringResource(R.string.action_cancel),
            onConfirm = {
                adding = null
                val cancel = onAdd(code) { added -> waiting = null; if (added) onPick(code) else onDismiss() }
                waiting = code to cancel
            }, onDismiss = { adding = null })
    }
    waiting?.let { (code, cancel) -> WaitDialog(stringResource(R.string.cur_adding, code)) { cancel(); waiting = null; onDismiss() } }
}

/** [CurrencySheet] with the device's currencies and adding through the server. */
@Composable
fun CurrencyPickerSheet(selected: String, onPick: (String) -> Unit, onDismiss: () -> Unit, tag: String = "currency", model: CurrencyPickerViewModel = viewModel()) {
    val all by model.all.collectAsState()
    val notice = LocalNotice.current
    CurrencySheet(all, selected, onPick, onAdd = { code, done ->
        val job = model.add(code) { change ->
            notice.show(ActionMessages.of(Action.CURRENCY_ADDED, change), change != CurrencyChange.Done)
            done(change == CurrencyChange.Done)
        }
        val cancel: () -> Unit = { job.cancel() }
        cancel
    }, onDismiss = onDismiss, tag = tag)
}

/**
 * DEC-227: the currency an amount is typed in, beside it. Touching it offers the others, adding one that is not the
 * user's yet without leaving the form; without [onPick] it only says which one it is.
 */
@Composable
fun CurrencyPill(currency: String, onPick: ((String) -> Unit)?, tag: String = "amount-currency") {
    if (onPick == null) {
        androidx.compose.material3.Text(currency, androidx.compose.ui.Modifier.testTag(tag), style = androidx.compose.material3.MaterialTheme.typography.titleMedium, color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val change = stringResource(R.string.cur_change_hint, currency)
    androidx.compose.foundation.layout.Row(
        androidx.compose.ui.Modifier.clip(androidx.compose.foundation.shape.CircleShape).background(androidx.compose.material3.MaterialTheme.colorScheme.secondaryContainer)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = change) { choosing = true }
            .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp).testTag(tag),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Text(currency, style = androidx.compose.material3.MaterialTheme.typography.titleMedium, color = androidx.compose.material3.MaterialTheme.colorScheme.onSecondaryContainer)
        AppIcon("act_expand", null, androidx.compose.ui.Modifier.size(18.dp), tint = androidx.compose.material3.MaterialTheme.colorScheme.onSecondaryContainer)
    }
    if (choosing) CurrencyPickerSheet(currency, onPick = { choosing = false; onPick(it) }, onDismiss = { choosing = false }, tag = "$tag-list")
}

/** A short wait for the server, with what is happening and a way out. */
@Composable
fun WaitDialog(text: String, onCancel: () -> Unit) {
    val keep = com.yourfinanceapp.app.ui.shell.keepLanguage()
    androidx.compose.material3.AlertDialog(
        onDismissRequest = {}, modifier = androidx.compose.ui.Modifier.testTag("wait-dialog"),
        text = {
            keep {
                androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    androidx.compose.material3.CircularProgressIndicator(androidx.compose.ui.Modifier.size(28.dp))
                    androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.width(com.yourfinanceapp.app.ui.theme.Spacing.m))
                    androidx.compose.material3.Text(text)
                }
            }
        },
        confirmButton = {},
        dismissButton = { keep { QuietButton(stringResource(R.string.action_cancel), onCancel, androidx.compose.ui.Modifier.testTag("wait-cancel")) } },
    )
}
