package com.yourfinanceapp.app.ui.transactions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yourfinanceapp.app.categories.domain.CategoryUseCases
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.counterparties.domain.CounterpartyUseCases
import com.yourfinanceapp.app.tags.domain.TagUseCases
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
    private val tags: TagUseCases,
    private val people: CounterpartyUseCases,
) : ViewModel() {
    private val _options = MutableStateFlow(TransactionOptions())
    val options: StateFlow<TransactionOptions> = _options.asStateFlow()

    init {
        reload()
    }

    private fun reload(then: () -> Unit = {}) = viewModelScope.launch { _options.value = runCatching { load() }.getOrDefault(TransactionOptions()); then() }

    private suspend fun load(): TransactionOptions {
        val categories = db.ledger().categories().filter { it.visible }
        val byId = categories.associateBy { it.id }
        fun name(id: String?): String? = byId[id]?.let { names.nameOf(it) }
        return TransactionOptions(
            accounts = db.ledger().observeAccountsOnce().filter { it.ownerId == null }
                .map { AccountOption(it.id, it.name, AccountType.fromCode(it.type), it.currency, it.color, it.balanceMinor) },
            categories = categories.filter { it.type == "income" || it.type == "expense" }.mapNotNull { c ->
                val own = names.nameOf(c) ?: return@mapNotNull null
                val path = c.parentId?.let { parent -> name(parent)?.let { "$it › $own" } } ?: own
                CategoryOption(c.id, path, TransactionType.fromCode(c.type), c.icon, c.parentId, own)
            }.sortedBy { it.path.lowercase() },
            tags = db.ledger().tags().map { NamedOption(it.id, it.name, it.color) },
            frequent = listOf(TransactionType.INCOME, TransactionType.EXPENSE).associateWith { t ->
                runCatching { categoryCases.observeChoices(t.code).first().mostFrequent.map { it.id } }.getOrDefault(emptyList())
            },
            people = db.counterparties().all().map { NamedOption(it.id, listOf(it.firstName, it.lastName).filter(String::isNotBlank).joinToString(" ")) }.sortedBy { it.name.lowercase() },
        )
    }

    /** Checks without writing, so the confirmation is only asked for something that can be saved. */
    fun check(input: TransactionInput, onResult: (SaveResult?) -> Unit) {
        viewModelScope.launch {
            when (val r = transactions.checkRecord(input)) {
                is RuleResult.Ok -> onResult(null)
                is RuleResult.Rejected -> onResult(SaveResult(ActionMessages.of(Action.TRANSACTION_RECORDED, r), error = true, done = false))
            }
        }
    }

    fun record(input: TransactionInput, onResult: (SaveResult) -> Unit) {
        viewModelScope.launch {
            val r = transactions.record(input)
            onResult(SaveResult(ActionMessages.of(Action.TRANSACTION_RECORDED, r), r is RuleResult.Rejected, r is RuleResult.Ok))
        }
    }

    /** UI-TAG-001: a tag created from the transaction; it is offered at once, chosen. */
    fun checkTag(name: String, color: String, done: (SaveResult?) -> Unit) = viewModelScope.launch {
        val r = tags.checkCreate(name, color)
        done(if (r is RuleResult.Rejected) SaveResult(ActionMessages.of(Action.TAG_CREATED, r), true, false) else null)
    }

    fun createTag(name: String, color: String, done: (SaveResult, String?) -> Unit) = viewModelScope.launch {
        val r = tags.create(name, color)
        val result = SaveResult(ActionMessages.of(Action.TAG_CREATED, r), r is RuleResult.Rejected, r is RuleResult.Ok)
        if (r is RuleResult.Ok) reload { done(result, r.value) } else done(result, null)
    }

    /** UI-CPT-001: a person registered from the transaction; chosen at once. */
    fun checkPerson(first: String, last: String): SaveResult? =
        (people.check(first, last) as? RuleResult.Rejected)?.let { SaveResult(ActionMessages.of(Action.COUNTERPARTY_CREATED, it), true, false) }

    fun createPerson(first: String, last: String, done: (SaveResult, String?) -> Unit) = viewModelScope.launch {
        val r = people.create(first, last)
        val result = SaveResult(ActionMessages.of(Action.COUNTERPARTY_CREATED, r), r is RuleResult.Rejected, r is RuleResult.Ok)
        if (r is RuleResult.Ok) reload { done(result, r.value) } else done(result, null)
    }
}
