package com.yourfinanceapp.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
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
    fun add(code: String, done: (CurrencyChange) -> Unit) = viewModelScope.launch { done(currencies.add(code)) }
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
fun CurrencySheet(all: List<CurrencyEntity>, selected: String, onPick: (String) -> Unit, onAdd: (String, (Boolean) -> Unit) -> Unit, onDismiss: () -> Unit, tag: String = "currency") {
    var adding by remember { mutableStateOf<String?>(null) }
    // The sheet makes way for the confirmation, so the dialog is never left behind it.
    if (adding == null) SearchSheet(stringResource(R.string.acc_currency), currencyRows(all, selected), onPick = { code ->
        if (all.firstOrNull { it.code == code }?.owned == true) onPick(code) else adding = code
    }, onDismiss = onDismiss, tag = tag)
    adding?.let { code ->
        ConfirmDialog(stringResource(R.string.cur_add_confirm, code), stringResource(R.string.cur_add_body), stringResource(R.string.action_add), stringResource(R.string.action_cancel),
            onConfirm = { adding = null; onAdd(code) { added -> if (added) onPick(code) else onDismiss() } }, onDismiss = { adding = null })
    }
}

/** [CurrencySheet] with the device's currencies and adding through the server. */
@Composable
fun CurrencyPickerSheet(selected: String, onPick: (String) -> Unit, onDismiss: () -> Unit, tag: String = "currency", model: CurrencyPickerViewModel = viewModel()) {
    val all by model.all.collectAsState()
    val notice = LocalNotice.current
    CurrencySheet(all, selected, onPick, onAdd = { code, done ->
        model.add(code) { change ->
            notice.show(ActionMessages.of(Action.CURRENCY_ADDED, change), change != CurrencyChange.Done)
            done(change == CurrencyChange.Done)
        }
    }, onDismiss = onDismiss, tag = tag)
}
