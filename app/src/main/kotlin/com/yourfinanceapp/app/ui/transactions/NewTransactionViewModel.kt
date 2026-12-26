package com.yourfinanceapp.app.ui.transactions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yourfinanceapp.app.categories.domain.CategoryUseCases
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.counterparties.domain.CounterpartyUseCases
import kotlinx.coroutines.flow.first
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.ActionMessages
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.transactions.domain.TransactionUseCases
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.TransactionType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** A save ended or was refused: the text that tells it and whether it failed. */
data class SaveResult(val text: Int, val error: Boolean, val done: Boolean)

@HiltViewModel
class NewTransactionViewModel @Inject constructor(
    private val db: AppDatabase,
    private val transactions: TransactionUseCases,
    private val names: DefaultCategoryNames,
    private val categoryCases: CategoryUseCases,
    private val people: CounterpartyUseCases,
) : ViewModel() {
    private val _options = MutableStateFlow(TransactionOptions())
    val options: StateFlow<TransactionOptions> = _options.asStateFlow()

    private val rates = com.yourfinanceapp.app.currencies.domain.DeviceRates(db)

    /** DEC-179: the stored rate of today (or the latest earlier one) from [from] to [to]. */
    suspend fun rate(from: String, to: String) = rates.rate(from, to, java.time.LocalDate.now())

    init {
        reload()
        viewModelScope.keepOptionsFresh(db, _options) { load() }
    }

    private fun reload(then: () -> Unit = {}) = viewModelScope.launch { _options.value = runCatching { load() }.getOrDefault(TransactionOptions()); then() }

    private suspend fun load(): TransactionOptions = loadTransactionOptions(db, names, categoryCases)

    /** Checks without writing, so the confirmation is only asked for something that can be saved. */
    fun check(input: TransactionInput, onResult: (SaveResult?) -> Unit) {
        viewModelScope.launch {
            when (val r = transactions.checkRecord(input)) {
                is RuleResult.Ok -> onResult(null)
                is RuleResult.Rejected -> onResult(SaveResult(ActionMessages.of(Action.TRANSACTION_RECORDED, r), error = true, done = false))
            }
        }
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

    fun record(input: TransactionInput, onResult: (SaveResult) -> Unit) {
        viewModelScope.launch {
            val r = transactions.record(input)
            onResult(SaveResult(ActionMessages.of(Action.TRANSACTION_RECORDED, r), r is RuleResult.Rejected, r is RuleResult.Ok))
        }
    }

    /** UI-CPT-001: a person registered from the transaction; chosen at once. */
    fun checkPerson(first: String, last: String): SaveResult? =
        (people.check(first, last) as? RuleResult.Rejected)?.let { SaveResult(ActionMessages.of(Action.COUNTERPARTY_CREATED, it), true, false) }

    fun createPerson(first: String, last: String, saved: Boolean = true, done: (SaveResult, String?) -> Unit) = viewModelScope.launch {
        val r = people.create(first, last, saved = saved)
        val result = SaveResult(ActionMessages.of(Action.COUNTERPARTY_CREATED, r), r is RuleResult.Rejected, r is RuleResult.Ok)
        if (r is RuleResult.Ok) reload { done(result, r.value) } else done(result, null)
    }
}
