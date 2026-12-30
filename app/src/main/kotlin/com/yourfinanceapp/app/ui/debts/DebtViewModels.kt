package com.yourfinanceapp.app.ui.debts

import com.yourfinanceapp.app.ui.transactions.keepOptionsFresh
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yourfinanceapp.app.categories.domain.CategoryUseCases
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.ActionMessages
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.DebtDueDateChangeEntity
import com.yourfinanceapp.app.core.db.DebtEntity
import com.yourfinanceapp.app.core.db.DebtRecordEntity
import com.yourfinanceapp.app.counterparties.domain.CounterpartyUseCases
import com.yourfinanceapp.app.currencies.domain.Exchange
import com.yourfinanceapp.app.currencies.domain.between
import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.debts.domain.DebtListEntry
import com.yourfinanceapp.app.debts.domain.DebtRecordInput
import com.yourfinanceapp.app.debts.domain.DebtUseCases
import com.yourfinanceapp.app.debts.domain.NetDebtUseCases
import com.yourfinanceapp.app.debts.domain.NetSettlement
import com.yourfinanceapp.app.debts.domain.NetWithPerson
import com.yourfinanceapp.app.ui.catalog.Outcome
import com.yourfinanceapp.app.ui.transactions.TransactionOptions
import com.yourfinanceapp.app.ui.transactions.loadTransactionOptions
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.debt.DebtAction
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.debt.DebtStatus
import com.yourfinanceapp.rules.money.Money
import com.yourfinanceapp.rules.money.NumberFormat
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

private fun outcome(action: Action, r: RuleResult<*>) = Outcome(ActionMessages.of(action, r), r is RuleResult.Rejected, r is RuleResult.Ok)

private fun onlineOutcome(text: Int, answer: com.yourfinanceapp.app.social.data.SocialAnswer<*>): Outcome {
    val done = answer is com.yourfinanceapp.app.social.data.SocialAnswer.Done
    return Outcome(com.yourfinanceapp.app.ui.social.answerText(text, answer), !done, done)
}

/** Parses an amount typed in the user's number format; null when it is not one. */
fun parseMinor(format: NumberFormat, text: String): Long? = format.parse(text)
    ?.takeIf { it.scale() <= Money.DECIMALS && it.signum() >= 0 && it <= Money.fromMinor(Money.MAX_AMOUNT_MINOR) }?.let(Money::toMinor)

/** What the debts screen filters by (FR-DBT-005, FR-DBT-006). */
data class DebtFilters(val query: String = "", val kind: DebtKind? = null, val showAll: Boolean = false)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DebtsViewModel @Inject constructor(
    private val db: AppDatabase,
    private val debts: DebtUseCases,
    private val linked: com.yourfinanceapp.app.debts.domain.LinkedDebtUseCases,
    private val names: DefaultCategoryNames,
    private val categories: CategoryUseCases,
    private val net: NetDebtUseCases,
) : ViewModel() {
    val filters = MutableStateFlow(DebtFilters())

    /** FR-DBT-016: the people who owe the user and are owed by them. */
    val nets: StateFlow<List<NetWithPerson>> = net.observe().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun checkNet(settlement: NetSettlement, done: (Outcome?) -> Unit) = viewModelScope.launch {
        val r = net.check(settlement)
        done(if (r is RuleResult.Rejected) outcome(Action.DEBTS_NETTED, r) else null)
    }

    fun settleNet(settlement: NetSettlement, done: (Outcome) -> Unit) = viewModelScope.launch {
        val r = net.settle(settlement)
        done(if (r is RuleResult.Ok && r.value.done < r.value.total) Outcome(com.yourfinanceapp.app.R.string.net_done_part, true, true) else outcome(Action.DEBTS_NETTED, r))
    }

    /** BR-DBT-008: the 10 most recent active debts, or all of them once "View all" is chosen. */
    val active: StateFlow<List<DebtListEntry>?> = filters.flatMapLatest { f -> debts.observe(DebtStatus.ACTIVE, f.kind, f.query, recentOnly = !f.showAll) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val closed: StateFlow<List<DebtListEntry>?> = filters.flatMapLatest { f -> debts.observe(DebtStatus.CLOSED, f.kind, f.query) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _options = MutableStateFlow(TransactionOptions())
    val options: StateFlow<TransactionOptions> = _options.asStateFlow()

    init {
        viewModelScope.launch { _options.value = runCatching { loadTransactionOptions(db, names, categories).withoutJoint() }.getOrDefault(TransactionOptions()) }
        viewModelScope.keepOptionsFresh(db, _options) { loadTransactionOptions(db, names, categories).withoutJoint() }
    }

    fun checkRecord(input: DebtRecordInput, done: (Outcome?) -> Unit) = viewModelScope.launch {
        val r = if (linked.linkOf(input.debtId) == null) debts.checkRecord(input) else linked.checkRepay(input)
        done(if (r is RuleResult.Rejected) outcome(Action.DEBT_RECORD_ADDED, r) else null)
    }

    /** BR-DBT-014: the repayment of a linked debt goes online and reaches the other person; any other works offline. */
    fun addRecord(input: DebtRecordInput, done: (Outcome) -> Unit) = viewModelScope.launch {
        if (linked.linkOf(input.debtId) == null) return@launch done(outcome(Action.DEBT_RECORD_ADDED, debts.addRecord(input)))
        done(onlineOutcome(com.yourfinanceapp.app.R.string.lnk_done_repay, linked.repay(input)))
    }

    /** What can be recorded on a debt: of a linked one only repayments (BR-DBT-014), once the other person accepted it. */
    fun draftOf(debt: DebtEntity, done: (RecordDraft?) -> Unit) = viewModelScope.launch {
        val link = linked.linkOf(debt.id)
        done(when { link == null -> RecordDraft(debt); link.borrowerDebtId != null -> RecordDraft(debt, repayOnly = true); else -> null })
    }
}

/** One debt with its records and the history of its due date (FR-DBT-007). */
data class DebtDetail(val debt: DebtEntity, val person: String, val account: String?, val records: List<DebtRecordEntity>, val dueChanges: List<DebtDueDateChangeEntity>, /** FR-DBT-013: its due date moves only when both agree. */ val linked: Boolean = false,
    /** BR-GRP-006: the name of the category the user's part of an expense counts in; null without one. */ val category: String? = null,
    /** FR-GRP-008: a part of an expense nobody accepted in the app and without payments can be given up. */ val canGiveUp: Boolean = false)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DebtDetailViewModel @Inject constructor(
    private val db: AppDatabase, private val debts: DebtUseCases, private val split: com.yourfinanceapp.app.groups.domain.SharedExpenseUseCases,
    private val names: DefaultCategoryNames, private val categories: CategoryUseCases,
) : ViewModel() {
    /** BR-GRP-006: the categories the user's part of an expense can be in. */
    val options: StateFlow<TransactionOptions> = kotlinx.coroutines.flow.flow { emit(loadTransactionOptions(db, names, categories)) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TransactionOptions())

    private val id = MutableStateFlow<String?>(null)
    fun watch(debtId: String) { id.value = debtId }

    private val _gone = MutableStateFlow(false)
    val gone: StateFlow<Boolean> = _gone.asStateFlow()

    val detail: StateFlow<DebtDetail?> = combine(id, db.debts().observeAll(), db.links().observeLinks()) { debtId, all, _ -> all.firstOrNull { it.id == debtId }.also { if (debtId != null && it == null) _gone.value = true } }
        .mapLatest { d ->
            d ?: return@mapLatest null
            val person = db.counterparties().counterparty(d.counterpartyId)?.let { "${it.firstName} ${it.lastName}".trim() }.orEmpty()
            DebtDetail(d, person, db.ledger().account(d.accountId)?.name, db.debts().records(d.id), db.debts().dueDateChanges(d.id), linked = db.links().linkOf(d.id) != null,
                category = d.sharedCategoryId?.let { db.ledger().category(it) }?.let(names::nameOf), canGiveUp = d.sharedMinor != null && split.checkGiveUp(d.id) is RuleResult.Ok)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun giveUp(debtId: String, done: (Outcome) -> Unit) = viewModelScope.launch { done(outcome(Action.PART_GIVEN_UP, split.giveUp(debtId))) }

    fun classify(debtId: String, categoryId: String, done: (Outcome) -> Unit) = viewModelScope.launch { done(outcome(Action.PART_CLASSIFIED, split.classify(debtId, categoryId))) }

    fun checkExtend(debtId: String, date: LocalDate, done: (Outcome?) -> Unit) = viewModelScope.launch {
        val r = debts.checkExtend(debtId, date)
        done(if (r is RuleResult.Rejected) outcome(Action.DEBT_EXTENDED, r) else null)
    }

    fun checkForgive(debtId: String, undo: Boolean, done: (Outcome?) -> Unit) = viewModelScope.launch {
        val r = debts.checkForgive(debtId, undo)
        done(if (r is RuleResult.Rejected) outcome(Action.DEBT_FORGIVEN, r) else null)
    }

    fun checkDelete(debtId: String, done: (Outcome?) -> Unit) = viewModelScope.launch {
        val r = debts.checkDeleteDebt(debtId)
        done(if (r is RuleResult.Rejected) outcome(Action.DEBT_DELETED, r) else null)
    }

    fun delete(debtId: String, done: (Outcome) -> Unit) = viewModelScope.launch { done(outcome(Action.DEBT_DELETED, debts.deleteDebt(debtId))) }

    /** FR-DBT-018: what is still owed is given up or, with [undo], owed again. */
    fun forgive(debtId: String, undo: Boolean, done: (Outcome) -> Unit) = viewModelScope.launch {
        done(outcome(if (undo) Action.DEBT_OWED_AGAIN else Action.DEBT_FORGIVEN, debts.forgive(debtId, undo)))
    }

    fun extend(debtId: String, date: LocalDate, done: (Outcome) -> Unit) = viewModelScope.launch { done(outcome(Action.DEBT_EXTENDED, debts.extend(debtId, date))) }
}

/** A new debt with a person as the user fills it (FR-DBT-001, FR-DBT-002). */
class DebtForm(val kind: DebtKind) {
    var personId by mutableStateOf<String?>(null)
    var accountId by mutableStateOf<String?>(null)
    var amount by mutableStateOf("")

    /** BR-DBT-003: the currency chosen for the debt; null is the account's. */
    var currency by mutableStateOf<String?>(null)
    /** BR-DBT-005: null is a debt without one. */
    var dueDate by mutableStateOf<LocalDate?>(null)

    /** FR-DBT-017: whether it has interest, and what each month costs, in percent. */
    var interest by mutableStateOf(false)
    var rate by mutableStateOf("")
    var note by mutableStateOf("")

    /** DEC-174: the automatic description is still to be added before the note; false once the user chose. */
    var automaticNote by mutableStateOf(true)

    /** BR-DBT-020: it was owed before recording it, so its account does not move. */
    var existed by mutableStateOf(false)

    /** FR-DBT-010: offered to the friend the person is, who accepts it and repays it. */
    var shared by mutableStateOf(false)

    /** FR-DBT-010: a debt shared with a friend needs a due date, a month from [today] unless there is one, and has no interest (BR-DBT-018). */
    fun share(on: Boolean, today: LocalDate = LocalDate.now()) {
        shared = on
        if (on) { interest = false; existed = false; if (dueDate == null) dueDate = today.plusMonths(1) }
    }

    /** The rate typed, or null without interest or while it is not a valid one. */
    fun monthlyRate(format: NumberFormat): java.math.BigDecimal? =
        if (!interest) null else com.yourfinanceapp.app.ui.components.RateInput.value(rate, format)?.takeIf { com.yourfinanceapp.rules.debt.DebtInterest.check(it) is RuleResult.Ok }

    /** The currency of the debt: the chosen one or the account's; null until there is either. */
    fun currency(options: TransactionOptions): String? = currency ?: options.accounts.firstOrNull { it.id == accountId }?.currency

    fun typeIn(chosen: String, options: TransactionOptions) { currency = chosen.takeIf { it != options.accounts.firstOrNull { a -> a.id == accountId }?.currency } }

    /** A debt in another currency than its account moves in the account what [exchange] says, never typed (BR-DBT-003). */
    fun input(format: NumberFormat, options: TransactionOptions, exchange: Exchange? = null): RuleResult<DebtInput> {
        val account = options.accounts.firstOrNull { it.id == accountId } ?: return RuleResult.rejected("BR-TRX-002", "the account is required")
        val minor = parseMinor(format, amount) ?: return RuleResult.rejected("BR-XCT-001", "amount")
        val percent = monthlyRate(format)
        if (interest && percent == null) return RuleResult.rejected(com.yourfinanceapp.rules.debt.DebtInterest.RULE, "rate")
        val inDebt = currency ?: account.currency
        val other = if (existed || inDebt == account.currency) null
        else when (val recorded = exchange.between(inDebt, account.currency).record(minor)) { is RuleResult.Ok -> recorded.value; is RuleResult.Rejected -> return recorded }
        return RuleResult.ok(DebtInput(kind = kind, counterpartyId = personId, accountId = account.id, amountMinor = minor, currency = inDebt,
            accountAmountMinor = other, dueDate = dueDate, note = note.trim().ifEmpty { null }.takeIf { !existed }, monthlyRate = percent, existed = existed))
    }
}

@HiltViewModel
class NewDebtViewModel @Inject constructor(
    private val db: AppDatabase,
    private val debts: DebtUseCases,
    private val people: CounterpartyUseCases,
    private val names: DefaultCategoryNames,
    private val categories: CategoryUseCases,
    private val linked: com.yourfinanceapp.app.debts.domain.LinkedDebtUseCases,
    private val advisor: com.yourfinanceapp.app.statistics.domain.AdviceUseCases,
) : ViewModel() {
    private val _options = MutableStateFlow(TransactionOptions())
    val options: StateFlow<TransactionOptions> = _options.asStateFlow()

    /** FR-STA-027: what is worth knowing before borrowing; it warns and never stops. */
    val warning: StateFlow<com.yourfinanceapp.rules.statistics.Advice?> = kotlinx.coroutines.flow.flow { emit(runCatching { advisor.beforeBorrowing() }.getOrNull()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        viewModelScope.launch { _options.value = runCatching { loadTransactionOptions(db, names, categories).withoutJoint() }.getOrDefault(TransactionOptions()) }
        viewModelScope.keepOptionsFresh(db, _options) { loadTransactionOptions(db, names, categories).withoutJoint() }
    }

    fun check(input: DebtInput, done: (Outcome?) -> Unit) = viewModelScope.launch {
        val r = debts.checkCreate(input)
        done(if (r is RuleResult.Rejected) outcome(Action.DEBT_CREATED, r) else null)
    }

    fun create(input: DebtInput, shared: Boolean = false, done: (Outcome) -> Unit) = viewModelScope.launch {
        done(if (shared) onlineOutcome(com.yourfinanceapp.app.R.string.lnk_done_offer, linked.lend(input)) else outcome(Action.DEBT_CREATED, debts.create(input)))
    }

    /** The name of the friend a contact is linked to, watched so linking it here shows at once; null for anyone else. */
    fun friendOf(personId: String?): kotlinx.coroutines.flow.Flow<String?> = combine(db.counterparties().observeAll(), db.social().observeFriends()) { _, _ -> personId }
        .map { linked.friendOf(it)?.let { f -> "${f.firstName} ${f.lastName}".trim() } }

    /** DEC-172: the banks saved, to choose the one that lent. */
    val banks: StateFlow<List<com.yourfinanceapp.app.core.db.CounterpartyEntity>> = people.observeBanks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun checkBank(name: String): Outcome? = (com.yourfinanceapp.rules.counterparty.Counterparties.checkBankName(name) as? RuleResult.Rejected)?.let { outcome(Action.COUNTERPARTY_CREATED, it) }

    fun createBank(name: String, saved: Boolean = true, done: (Outcome, String?) -> Unit) = viewModelScope.launch {
        val r = people.createBank(name, saved = saved)
        done(outcome(Action.COUNTERPARTY_CREATED, r), (r as? RuleResult.Ok)?.value)
    }
}

/** DEC-172: a bank loan as its form fills it: the bank, where the money arrived, the amount and the terms. */
class BankLoanForm {
    var bankId by mutableStateOf<String?>(null)
    var accountId by mutableStateOf<String?>(null)
    var amount by mutableStateOf("")
    var rate by mutableStateOf("")
    var rateType by mutableStateOf(com.yourfinanceapp.rules.interest.RateType.EA)
    var term by mutableStateOf("")
    /** BR-DBT-021: what the bank charges each month for the insurance of the loan, besides the installment. */
    var insurance by mutableStateOf("")
    /** BR-DBT-020: the amount and the term are what is left today, and no money arrives. */
    var existed by mutableStateOf(false)
    var note by mutableStateOf("")
    var automaticNote by mutableStateOf(true)

    fun input(format: NumberFormat, options: TransactionOptions): RuleResult<DebtInput> {
        val account = options.accounts.firstOrNull { it.id == accountId } ?: return RuleResult.rejected("BR-TRX-002", "the account is required")
        if (bankId == null) return RuleResult.rejected("BR-DBT-007", "bank required")
        val minor = parseMinor(format, amount) ?: return RuleResult.rejected("BR-XCT-001", "amount")
        val percent = com.yourfinanceapp.app.ui.components.RateInput.value(rate, format) ?: return RuleResult.rejected("BR-DBT-015", if (rate.isBlank()) "rate required" else "rate")
        val months = term.trim().toIntOrNull() ?: return RuleResult.rejected("BR-DBT-015", "term required")
        val monthly = if (insurance.isBlank()) 0 else parseMinor(format, insurance) ?: return RuleResult.rejected("BR-XCT-001", "amount")
        return RuleResult.ok(DebtInput(kind = DebtKind.BORROWED, counterpartyId = bankId, accountId = account.id, amountMinor = minor, currency = account.currency,
            dueDate = null, note = note.trim().ifEmpty { null }.takeIf { !existed }, existed = existed, source = com.yourfinanceapp.rules.debt.DebtSource.BANK_LOAN, interestRate = percent, rateType = rateType, termMonths = months, insuranceMinor = monthly))
    }
}

data class RecordDraft(val debt: DebtEntity, val action: DebtAction = DebtAction.REPAY, /** A linked debt changes by adjustments, never by increases (DEC-142). */ val repayOnly: Boolean = false)
