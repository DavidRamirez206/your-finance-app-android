package com.yourfinanceapp.app.ui.transactions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yourfinanceapp.app.accounts.domain.CardExpense
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.ActionMessages
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.transactions.domain.HistoryFilterState
import com.yourfinanceapp.app.transactions.domain.HistoryFilters
import com.yourfinanceapp.app.transactions.domain.HistoryItem
import com.yourfinanceapp.app.transactions.domain.TransactionHistory
import com.yourfinanceapp.app.transactions.domain.TransactionUseCases
import com.yourfinanceapp.app.ui.home.AmountIn
import com.yourfinanceapp.app.ui.home.TransactionRow
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.CardPaymentIds
import com.yourfinanceapp.rules.ledger.History
import com.yourfinanceapp.rules.ledger.TransactionActions
import com.yourfinanceapp.rules.ledger.TransactionOrigin
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/** A line of the history as the screen draws it (UI-TRX-002). */
sealed interface HistoryLine {
    /** Over the first line of each day, which [first] is; [total] is null when nothing of that day adds or its rate is not known. */
    data class Day(val date: LocalDate, val first: String, val total: AmountIn?) : HistoryLine
    data class Recorded(val row: TransactionRow, val runningBalanceMinor: Long?) : HistoryLine
    data class Planned(val id: String, val name: String, val type: String, val dueDate: String, val amountMinor: Long, val currency: String, val icon: String?) : HistoryLine
}

/** An opened transaction: what it is, its tags, and what the user may do with it (FR-TRX-024). */
data class OpenedTransaction(val row: TransactionRow, val categoryId: String?, val tagIds: List<String>, val actions: TransactionActions, val facts: TransactionFacts = TransactionFacts())

/** What the detail of a transaction shows beyond its line: who, how, what it came from and whether it is uploaded. */
data class TransactionFacts(
    val person: String? = null,
    val method: String? = null,
    /** BR-TRX-028: the debit card it was paid with, while it exists. */
    val debitCard: String? = null,
    val installments: Int = 1,
    val warrantyMonths: Int? = null,
    val warrantyProduct: String? = null,
    val origin: String = "manual",
    /** BR-ACC-045: part of the payment of a whole credit card, and not of one of its installments. */
    val ofCardPayment: Boolean = false,
    val pending: Boolean = false,
    /** DEC-190: the gross amount of an income and its operating costs (concept and amount), in the order typed. */
    val grossMinor: Long? = null,
    val operatingCosts: List<Pair<String, Long>> = emptyList(),
    /** DEC-209: one of the user's own expenses, not split yet, can be split with friends. */
    val splittable: Boolean = false,
    /** BR-GRP-006: what of it is the user's and what others owe; null when it is not shared. */
    val shared: com.yourfinanceapp.app.groups.domain.SharedExpense? = null,
    /** BR-ACC-021: another member of the joint account who recorded it; empty once they deleted their data. */
    val author: String? = null,
    /** DEC-141: a repayment the lender rejected. */
    val rejected: Boolean = false,
    /** BR-TRX-030: when it was recorded, for one that happened another day. */
    val recordedLater: Long? = null,
    /** FR-TRX-030: recorded by the user, so it can be recorded again. */
    val repeatable: Boolean = false,
    /** FR-TRX-031: how much of the expense came back, and how much still can; 0 when nothing can. */
    val refundedMinor: Long = 0,
    val refundableMinor: Long = 0,
    /** Paid with a credit card, which may give cashback. */
    val onCard: Boolean = false,
    /** The planned payment of its installments, while some are still to be paid. */
    val installmentsPayment: String? = null,
    /** The expense this money came back from. */
    val refundOf: String? = null,
    val interestFree: Boolean = false,
    val interestInOne: Boolean = false,
    /** FR-ACC-038 A4: the credit card that still owes it in one installment, so it can be put in more. */
    val deferFrom: String? = null,
)

/** BR-XCT-010: a movement just recorded is taken back as it is deleted; what to tell, and whether it failed. */
suspend fun TransactionUseCases.undone(id: String): Pair<Int, Boolean> = delete(id).let { ActionMessages.of(Action.TRANSACTION_UNDONE, it) to (it is RuleResult.Rejected) }

/** [id] is the movement that was recorded, which can be taken back. */
data class HistoryResult(val text: Int, val error: Boolean, val id: String? = null)

/** A detail without the names of its tags is better than none. */
private const val CHOICES_MS = 1_000L

private val REPEATABLE = setOf(TransactionOrigin.MANUAL.code, TransactionOrigin.PLANNED_PAYMENT.code)

/** The day a line is listed under. */
private fun dayOf(line: HistoryLine): LocalDate = when (line) {
    is HistoryLine.Recorded -> Instant.ofEpochMilli(line.row.recordedAt).atZone(ZoneId.of(line.row.zone)).toLocalDate()
    is HistoryLine.Planned -> LocalDate.parse(line.dueDate)
    is HistoryLine.Day -> line.date
}

/** What an income adds or an expense takes in [local]; a transfer or a debt is neither. */
private fun counts(line: HistoryLine): Boolean = line is HistoryLine.Recorded && line.row.type != "transfer" && line.row.category != null

private fun inLocal(row: TransactionRow, local: String?): Long? =
    listOfNotNull(AmountIn(row.amountMinor, row.currency), row.original, row.worth).firstOrNull { it.currency == local }?.minor?.let { if (row.type == "income") it else -it }

/** The lines with the header of each day over its own (UI-TRX-002). */
fun byDay(lines: List<HistoryLine>, local: String?): List<HistoryLine> {
    val out = ArrayList<HistoryLine>()
    var from = 0
    while (from < lines.size) {
        val day = dayOf(lines[from])
        var to = from
        while (to < lines.size && dayOf(lines[to]) == day) to++
        val group = lines.subList(from, to)
        val amounts = group.filter(::counts).map { inLocal((it as HistoryLine.Recorded).row, local) }
        val total = if (local == null || amounts.isEmpty() || null in amounts) null else AmountIn(amounts.sumOf { it ?: 0 }, local)
        val first = when (val line = group.first()) { is HistoryLine.Recorded -> line.row.id; is HistoryLine.Planned -> line.id; is HistoryLine.Day -> line.first }
        out += HistoryLine.Day(day, first, total)
        out += group
        from = to
    }
    return out
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val db: AppDatabase,
    history: TransactionHistory,
    private val state: HistoryFilterState,
    private val transactions: TransactionUseCases,
    private val names: DefaultCategoryNames,
    private val debts: com.yourfinanceapp.app.debts.domain.DebtUseCases,
    private val categoryCases: com.yourfinanceapp.app.categories.domain.CategoryUseCases,
    private val split: com.yourfinanceapp.app.groups.domain.SharedExpenseUseCases,
    private val cardDebts: com.yourfinanceapp.app.accounts.domain.CardDebtUseCases,
) : ViewModel() {
    val filters: StateFlow<HistoryFilters> = state.filters

    val lines: StateFlow<List<HistoryLine>?> = history.observe(state).map { items ->
        val rows = TransactionRows.of(db, names)
        val accounts = state.filters.value.accountIds
        byDay(items.map { line(it, rows, accounts) }, rows.local)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _options = MutableStateFlow(TransactionOptions())
    val options: StateFlow<TransactionOptions> = _options.asStateFlow()

    /** BR-SET-004: the day the user's months start, for the name of an earlier one. */
    val monthStartDay: StateFlow<Int> = db.preferences().observe().map { it?.monthStartDay ?: 1 }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 1)

    init {
        // An account that is gone, as a joint one the user left, no longer filters: it could not be seen nor taken off.
        viewModelScope.launch {
            _options.collect { o -> if (o.loaded) state.update { f -> f.copy(accountIds = f.accountIds intersect o.accounts.map { it.id }.toSet()) } }
        }
        viewModelScope.launch { _options.value = runCatching { options() }.getOrDefault(_options.value) }
        // A tag created while a transaction is reclassified, or a category added elsewhere, is offered at once.
        viewModelScope.keepOptionsFresh(db, _options) { options() }
    }

    private suspend fun options() = loadTransactionOptions(db, names, categoryCases, disabled = true)

    private suspend fun line(item: HistoryItem, rows: TransactionRows, accounts: Set<String>): HistoryLine = when (item) {
        is HistoryItem.Recorded -> item.transaction.let { t ->
            // Filtered by accounts, a transfer is seen from the one whose running balance it shows (BR-TRX-017).
            val seenFrom = if (accounts.isEmpty()) null else History.balanceAccount(t.accountId, t.sourceAccountId, t.destinationAccountId, accounts)
            HistoryLine.Recorded(rows.of(t, seenFrom), item.runningBalanceMinor)
        }
        is HistoryItem.Planned -> HistoryLine.Planned(item.occurrence.id, item.payment.name, item.payment.type, item.occurrence.dueDate, item.occurrence.amountMinor(item.payment), item.payment.currency,
            item.payment.categoryId?.let(rows.categories::get)?.icon)
    }

    fun update(change: (HistoryFilters) -> HistoryFilters) = state.update(change)
    fun openFromAccount(accountId: String) = state.openFromAccountDetail(accountId)
    fun leaveToAccount() = state.returnToAccountDetail()
    fun openWeek(monday: LocalDate) = state.openWeek(monday, LocalDate.now())
    fun leaveWeek() = state.leaveWeek()

    fun open(id: String, onOpened: (OpenedTransaction?) -> Unit) = viewModelScope.launch {
        val t = db.ledger().transaction(id) ?: return@launch onOpened(null)
        val facts = TransactionFacts(
            person = t.counterpartyId?.let { db.counterparties().counterparty(it)?.let { c -> "${c.firstName} ${c.lastName}".trim() } },
            method = t.paymentMethod,
            debitCard = t.debitCardId?.let { db.cards().card(it) }?.name,
            installments = t.installments,
            warrantyMonths = t.warrantyMonths,
            warrantyProduct = t.warrantyProduct,
            origin = t.origin,
            ofCardPayment = t.originRef?.let { id in CardPaymentIds.of(it) } == true,
            pending = t.syncState != com.yourfinanceapp.app.core.db.SyncState.SYNCED,
            grossMinor = t.grossAmountMinor,
            operatingCosts = db.ledger().operatingCosts(id).map { it.concept to it.amountMinor },
            splittable = t.type == com.yourfinanceapp.rules.ledger.TransactionType.EXPENSE.code && t.origin != com.yourfinanceapp.rules.ledger.TransactionOrigin.DEBT.code && t.recordedBy == null && t.authorKnown && !t.deleted && !db.groups().isSplit(id) && db.debts().partsOf(id).isEmpty() && t.refundedMinor == 0L &&
                t.accountId?.let { db.groups().ownAccount(it) } != null,
            shared = split.of(id),
            author = if (!t.authorKnown) "" else t.recordedBy?.let { t.authorName.orEmpty() },
            rejected = t.rejectedRepayment,
            recordedLater = t.recordedAt.takeIf { t.occurredOn != null },
            repeatable = t.recordedBy == null && t.authorKnown && !t.deleted && !t.rejectedRepayment && t.origin in REPEATABLE,
            refundedMinor = t.refundedMinor,
            refundableMinor = transactions.refundable(id)?.takeIf { com.yourfinanceapp.rules.ledger.Refunds.checkExpense(it) is RuleResult.Ok }?.leftMinor ?: 0,
            onCard = t.accountId?.let { db.ledger().account(it) }?.type == com.yourfinanceapp.rules.ledger.AccountType.CREDIT_CARD.code,
            installmentsPayment = com.yourfinanceapp.rules.interest.PlanIds.payment(com.yourfinanceapp.rules.interest.PlanIds.forTransaction(id))
                .takeIf { payment -> com.yourfinanceapp.rules.ledger.Transactions.hasPlan(t.installments, t.interestInOne) && db.plans().occurrencesOf(payment).any { it.state == "pending" } },
            refundOf = t.originRef.takeIf { TransactionOrigin.fromCode(t.origin).givesBack },
            interestFree = t.interestFree, interestInOne = t.interestInOne,
            deferFrom = (t.accountId ?: t.sourceAccountId)?.takeIf { cardDebts.deferrable(it, id) != null },
        )
        val row = TransactionRows.of(db, names).of(t)
        // Its tags are named with the choices, which are read at the same time as the first one opened.
        withTimeoutOrNull(CHOICES_MS) { _options.first { it.loaded } }
        onOpened(OpenedTransaction(row, t.categoryId, db.ledger().tagIds(id), transactions.actions(id), facts))
    }

    fun reclassify(id: String, note: String?, categoryId: String?, tagIds: List<String>, done: (HistoryResult) -> Unit) = viewModelScope.launch {
        val r = transactions.reclassify(id, note, categoryId, tagIds)
        done(HistoryResult(ActionMessages.of(Action.TRANSACTION_RECLASSIFIED, r), r is RuleResult.Rejected))
    }

    /** FR-ACC-037: the expense [id] of a credit card, to see what money that comes back does to its next payments. */
    suspend fun refunding(id: String): CardExpense? = transactions.refunding(id)

    /** FR-TRX-031: money of the expense [id] that came back. */
    fun refund(id: String, amountMinor: Long, cashback: Boolean, done: (HistoryResult) -> Unit) = viewModelScope.launch {
        val r = transactions.refund(id, amountMinor, cashback)
        done(HistoryResult(ActionMessages.of(Action.EXPENSE_REFUNDED, r), r is RuleResult.Rejected, (r as? RuleResult.Ok)?.value))
    }

    suspend fun undo(id: String): Pair<Int, Boolean> = transactions.undone(id)

    fun delete(id: String, done: (HistoryResult) -> Unit) = viewModelScope.launch {
        // DEC-175: a debt's movement is deleted through its debt, which reverts the debt or the record too.
        val debtMovement = db.ledger().transaction(id)?.origin == com.yourfinanceapp.rules.ledger.TransactionOrigin.DEBT.code
        val r = if (debtMovement) debts.deleteMovement(id) else transactions.delete(id)
        done(HistoryResult(ActionMessages.of(Action.TRANSACTION_DELETED, r), r is RuleResult.Rejected))
    }
}
