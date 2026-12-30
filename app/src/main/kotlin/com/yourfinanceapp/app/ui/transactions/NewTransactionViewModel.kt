package com.yourfinanceapp.app.ui.transactions

import com.yourfinanceapp.app.R
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yourfinanceapp.app.categories.domain.CategoryUseCases
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.ActionMessages
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.transactions.domain.TransactionUseCases
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.CardCharging
import com.yourfinanceapp.rules.ledger.AccountType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The items of a shopping list whose purchase is being recorded (BR-SHP-008). */
data class RecordedList(val id: String, val items: List<String>)

/** A save ended or was refused: the text that tells it and whether it failed. */
data class SaveResult(val text: Int, val error: Boolean, val done: Boolean)

@HiltViewModel
class NewTransactionViewModel @Inject constructor(
    private val db: AppDatabase,
    private val transactions: TransactionUseCases,
    private val names: DefaultCategoryNames,
    private val categoryCases: CategoryUseCases,
    private val shopping: com.yourfinanceapp.app.shopping.domain.ShoppingUseCases,
    private val accounts: com.yourfinanceapp.app.accounts.domain.AccountUseCases,
) : ViewModel() {
    private val _options = MutableStateFlow(TransactionOptions())
    val options: StateFlow<TransactionOptions> = _options.asStateFlow()

    init {
        viewModelScope.launch { _options.value = runCatching { load() }.getOrDefault(TransactionOptions()) }
        viewModelScope.keepOptionsFresh(db, _options) { load() }
    }

    private suspend fun load(): TransactionOptions = loadTransactionOptions(db, names, categoryCases).let { options ->
        options.copy(accounts = options.accounts.map { if (it.type == AccountType.CREDIT_CARD) it.copy(book = accounts.cardBook(it.id)) else it })
    }

    /** FR-TRX-025: puts the transaction being edited in [form]. */
    suspend fun fill(id: String, form: TransactionForm) {
        db.ledger().transaction(id)?.let { form.fill(it, db.ledger().tagIds(id), db.ledger().operatingCosts(id).map { c -> com.yourfinanceapp.rules.ledger.OperatingCost(c.concept, c.amountMinor) }) }
    }

    fun checkEdit(input: TransactionInput, onResult: (SaveResult?) -> Unit) = viewModelScope.launch {
        when (val r = transactions.checkEdit(input)) {
            is RuleResult.Ok -> onResult(null)
            is RuleResult.Rejected -> onResult(SaveResult(ActionMessages.of(Action.TRANSACTION_EDITED, r), error = true, done = false))
        }
    }

    fun edit(input: TransactionInput, onResult: (SaveResult) -> Unit) = viewModelScope.launch {
        val r = transactions.edit(input)
        onResult(SaveResult(ActionMessages.of(Action.TRANSACTION_EDITED, r), r is RuleResult.Rejected, r is RuleResult.Ok))
    }

    /** FR-ACC-033: what a card remembers from now on, which stays when the movement is taken back. */
    private suspend fun keep(card: Pair<String, CardCharging>?) { card?.let { (id, charging) -> accounts.setCharging(id, charging) } }

    /** BR-TRX-033: a transfer with its cost; [onResult] also gets what taking it back removes. */
    fun recordTransfer(input: TransactionInput, costMinor: Long, card: Pair<String, CardCharging>? = null, onResult: (SaveResult, List<String>) -> Unit) {
        viewModelScope.launch {
            val r = transactions.recordTransfer(input, costMinor)
            if (r is RuleResult.Ok) keep(card)
            onResult(SaveResult(ActionMessages.of(Action.TRANSACTION_RECORDED, r), r is RuleResult.Rejected, r is RuleResult.Ok), (r as? RuleResult.Ok)?.value.orEmpty())
        }
    }

    /** The expense is recorded even when the [list] cannot be marked, which a shared one needs a connection for: that is told. */
    fun record(input: TransactionInput, list: RecordedList? = null, card: Pair<String, CardCharging>? = null, onResult: (SaveResult) -> Unit) {
        viewModelScope.launch {
            val r = transactions.record(input)
            if (r is RuleResult.Ok) keep(card)
            val unmarked = r is RuleResult.Ok && list != null && shopping.markRecorded(list.id, list.items) is RuleResult.Rejected
            onResult(SaveResult(if (unmarked) R.string.shp_record_unmarked else ActionMessages.of(Action.TRANSACTION_RECORDED, r), r is RuleResult.Rejected, r is RuleResult.Ok))
        }
    }

    /** The movements recorded together are taken back from the newest; it stops at the first that cannot be. */
    suspend fun undoAll(ids: List<String>): Pair<Int, Boolean> {
        var told = R.string.msg_done_trx_undone to false
        for (id in ids) { told = undo(id); if (told.second) break }
        return told
    }

    /** BR-XCT-010: takes back what was just recorded, with the rules of deleting it. */
    suspend fun undo(id: String, list: RecordedList? = null): Pair<Int, Boolean> = transactions.undone(id).also { (_, failed) ->
        if (!failed && list != null) shopping.markRecorded(list.id, list.items, recorded = false)
    }
}
