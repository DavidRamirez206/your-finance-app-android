package com.yourfinanceapp.app.ui.transactions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.ActionMessages
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.transactions.domain.HistoryFilterState
import com.yourfinanceapp.app.transactions.domain.HistoryFilters
import com.yourfinanceapp.app.transactions.domain.HistoryItem
import com.yourfinanceapp.app.transactions.domain.TransactionHistory
import com.yourfinanceapp.app.transactions.domain.TransactionUseCases
import com.yourfinanceapp.app.ui.home.TransactionRow
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.ledger.TransactionActions
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** A line of the history as the screen draws it (UI-TRX-002). */
sealed interface HistoryLine {
    data class Recorded(val row: TransactionRow, val runningBalanceMinor: Long?) : HistoryLine
    data class Planned(val id: String, val name: String, val type: String, val dueDate: String, val amountMinor: Long, val currency: String, val icon: String?) : HistoryLine
}

/** An opened transaction: what it is, its tags, and what the user may do with it (FR-TRX-024). */
data class OpenedTransaction(val row: TransactionRow, val categoryId: String?, val tagIds: List<String>, val actions: TransactionActions, val facts: TransactionFacts = TransactionFacts())

/** What the detail of a transaction shows beyond its line: who, how, what it came from and whether it is uploaded. */
data class TransactionFacts(
    val person: String? = null,
    val method: String? = null,
    val receivedMinor: Long? = null,
    val receivedCurrency: String? = null,
    val installments: Int = 1,
    val warrantyMonths: Int? = null,
    val warrantyProduct: String? = null,
    val origin: String = "manual",
    val pending: Boolean = false,
    /** DEC-190: the gross amount of an income and its operating costs (concept and amount), in the order typed. */
    val grossMinor: Long? = null,
    val operatingCosts: List<Pair<String, Long>> = emptyList(),
    /** DEC-209: one of the user's own expenses, not split yet, can be split with friends. */
    val splittable: Boolean = false,
    /** BR-ACC-021: another member of the joint account who recorded it; empty once they deleted their data. */
    val author: String? = null,
    /** DEC-141: a repayment the lender rejected. */
    val rejected: Boolean = false,
)

data class HistoryResult(val text: Int, val error: Boolean)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val db: AppDatabase,
    history: TransactionHistory,
    private val state: HistoryFilterState,
    private val transactions: TransactionUseCases,
    private val names: DefaultCategoryNames,
    private val debts: com.yourfinanceapp.app.debts.domain.DebtUseCases,
) : ViewModel() {
    val filters: StateFlow<HistoryFilters> = state.filters

    val lines: StateFlow<List<HistoryLine>?> = history.observe(state).map { items -> items.map { line(it) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _options = MutableStateFlow(TransactionOptions())
    val options: StateFlow<TransactionOptions> = _options.asStateFlow()

    init {
        viewModelScope.launch {
            val categories = db.ledger().categories().filter { it.visible }
            val byId = categories.associateBy { it.id }
            _options.value = TransactionOptions(
                accounts = db.ledger().observeAccountsOnce().map { AccountOption(it.id, it.name, com.yourfinanceapp.rules.ledger.AccountType.fromCode(it.type), it.currency, it.shownColor, it.balanceMinor) },
                categories = categories.filter { it.type == "income" || it.type == "expense" }.mapNotNull { c ->
                    val own = names.nameOf(c) ?: return@mapNotNull null
                    CategoryOption(c.id, c.parentId?.let { p -> byId[p]?.let(names::nameOf)?.let { "$it › $own" } } ?: own, com.yourfinanceapp.rules.ledger.TransactionType.fromCode(c.type), c.icon)
                }.sortedBy { it.path.lowercase() },
                tags = db.ledger().tags().map { NamedOption(it.id, it.name, it.color) },
            )
        }
    }

    private suspend fun line(item: HistoryItem): HistoryLine = when (item) {
        is HistoryItem.Recorded -> HistoryLine.Recorded(row(item.transaction), item.runningBalanceMinor)
        is HistoryItem.Planned -> HistoryLine.Planned(item.occurrence.id, item.payment.name, item.payment.type, item.occurrence.dueDate, item.payment.amountMinor, item.payment.currency,
            item.payment.categoryId?.let { db.ledger().category(it) }?.icon)
    }

    private suspend fun row(t: com.yourfinanceapp.app.core.db.TransactionEntity): TransactionRow {
        val category = t.categoryId?.let { db.ledger().category(it) }
        return TransactionRow(t.id, t.type, category?.let(names::nameOf), category?.icon, (t.accountId ?: t.sourceAccountId)?.let { db.ledger().account(it)?.name },
            t.destinationAccountId?.let { db.ledger().account(it)?.name }, t.amountMinor, t.currency, t.note, t.recordedAt, t.recordedZone)
    }

    fun update(change: (HistoryFilters) -> HistoryFilters) = state.update(change)
    fun openFromAccount(accountId: String) = state.openFromAccountDetail(accountId)
    fun leaveToAccount() = state.returnToAccountDetail()

    fun open(id: String, onOpened: (OpenedTransaction?) -> Unit) = viewModelScope.launch {
        val t = db.ledger().transaction(id) ?: return@launch onOpened(null)
        val destination = t.destinationAccountId?.let { db.ledger().account(it) }
        val facts = TransactionFacts(
            person = t.counterpartyId?.let { db.counterparties().counterparty(it)?.let { c -> "${c.firstName} ${c.lastName}".trim() } },
            method = t.paymentMethod,
            receivedMinor = t.destinationAmountMinor?.takeIf { destination != null && destination.currency != t.currency },
            receivedCurrency = destination?.currency?.takeIf { it != t.currency },
            installments = t.installments,
            warrantyMonths = t.warrantyMonths,
            warrantyProduct = t.warrantyProduct,
            origin = t.origin,
            pending = t.syncState != com.yourfinanceapp.app.core.db.SyncState.SYNCED,
            grossMinor = t.grossAmountMinor,
            operatingCosts = db.ledger().operatingCosts(id).map { it.concept to it.amountMinor },
            splittable = t.type == com.yourfinanceapp.rules.ledger.TransactionType.EXPENSE.code && t.recordedBy == null && t.authorKnown && !t.deleted && !db.groups().isSplit(id),
            author = if (!t.authorKnown) "" else t.recordedBy?.let { t.authorName.orEmpty() },
            rejected = t.rejectedRepayment,
        )
        onOpened(OpenedTransaction(row(t), t.categoryId, db.ledger().tagIds(id), transactions.actions(id), facts))
    }

    fun reclassify(id: String, note: String?, categoryId: String?, tagIds: List<String>, done: (HistoryResult) -> Unit) = viewModelScope.launch {
        val r = transactions.reclassify(id, note, categoryId, tagIds)
        done(HistoryResult(ActionMessages.of(Action.TRANSACTION_RECLASSIFIED, r), r is RuleResult.Rejected))
    }

    fun delete(id: String, done: (HistoryResult) -> Unit) = viewModelScope.launch {
        // DEC-175: a debt's movement is deleted through its debt, which reverts the debt or the record too.
        val debtMovement = db.ledger().transaction(id)?.origin == com.yourfinanceapp.rules.ledger.TransactionOrigin.DEBT.code
        val r = if (debtMovement) debts.deleteMovement(id) else transactions.delete(id)
        done(HistoryResult(ActionMessages.of(Action.TRANSACTION_DELETED, r), r is RuleResult.Rejected))
    }
}
