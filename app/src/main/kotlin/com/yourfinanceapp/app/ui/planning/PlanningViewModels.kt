package com.yourfinanceapp.app.ui.planning

import com.yourfinanceapp.app.ui.transactions.keepOptionsFresh
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yourfinanceapp.app.budgets.domain.BudgetInput
import com.yourfinanceapp.app.budgets.domain.BudgetStatus
import com.yourfinanceapp.app.budgets.domain.BudgetUseCases
import com.yourfinanceapp.app.categories.domain.CategoryUseCases
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.ActionMessages
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.GoalEntity
import com.yourfinanceapp.app.goals.domain.GoalInput
import com.yourfinanceapp.app.goals.domain.GoalUseCases
import com.yourfinanceapp.app.goals.domain.PocketOption
import com.yourfinanceapp.app.ui.catalog.Outcome
import com.yourfinanceapp.app.ui.debts.parseMinor
import com.yourfinanceapp.app.ui.transactions.TransactionOptions
import com.yourfinanceapp.app.ui.transactions.loadTransactionOptions
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.budget.BudgetPeriod
import com.yourfinanceapp.rules.goal.GoalProgress
import com.yourfinanceapp.rules.money.NumberFormat
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import com.yourfinanceapp.app.core.Reading.Key.reading
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

private fun outcome(action: Action, r: RuleResult<*>) = Outcome(ActionMessages.of(action, r), r is RuleResult.Rejected, r is RuleResult.Ok)

private fun text(format: NumberFormat, minor: Long) = format.format(minor).replace(format.thousands.toString(), "")

// ---------------------------------------------------------------- budgets

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class BudgetsViewModel @Inject constructor(db: AppDatabase, budgets: BudgetUseCases) : ViewModel() {
    /** FR-BUD-002, FR-BUD-003: recomputed when a budget or a transaction changes. */
    val rows: StateFlow<List<BudgetStatus>?> = combine(budgets.observe(), com.yourfinanceapp.app.core.db.DataChanges.observe(db)) { _, _ -> Unit }
        .debounce(80).mapLatest { reading { budgets.list() } }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

/** A budget as the form of UI-BUD-001 fills it. */
class BudgetForm(private val format: NumberFormat) {
    var id by mutableStateOf<String?>(null)
    var name by mutableStateOf("")
    var description by mutableStateOf("")
    var period by mutableStateOf(BudgetPeriod.MONTHLY)
    var start by mutableStateOf<LocalDate?>(null)
    var end by mutableStateOf<LocalDate?>(null)
    var amount by mutableStateOf("")
    var currency by mutableStateOf("")
    val categoryIds = mutableStateListOf<String>()
    val accountIds = mutableStateListOf<String>()
    val tagIds = mutableStateListOf<String>()

    /** What it counted when it was opened: offered here even if the category is hidden or the account closed since (DEC-195). */
    var counted by mutableStateOf<List<String>>(emptyList())
        private set
    var tendency by mutableStateOf(false)
    var exceeded by mutableStateOf(false)

    fun input(): RuleResult<BudgetInput> {
        val minor = parseMinor(format, amount) ?: return RuleResult.rejected("BR-XCT-001", "malformed")
        val oneTime = period == BudgetPeriod.ONE_TIME
        return RuleResult.ok(BudgetInput(name.trim(), description.trim().ifEmpty { null }, period, if (oneTime) start else null, if (oneTime) end else null, minor, currency,
            categoryIds.toList(), accountIds.toList(), tagIds.toList(), tendency, exceeded))
    }

    fun fill(b: com.yourfinanceapp.app.core.db.BudgetEntity, categories: List<String>, accounts: List<String>, tags: List<String>) {
        id = b.id; name = b.name; description = b.description.orEmpty(); period = BudgetPeriod.fromCode(b.period)
        start = b.startDate?.let(LocalDate::parse); end = b.endDate?.let(LocalDate::parse); amount = text(format, b.amountMinor); currency = b.currency
        categoryIds.clear(); categoryIds.addAll(categories); accountIds.clear(); accountIds.addAll(accounts); tagIds.clear(); tagIds.addAll(tags); counted = ArrayList(categories + accounts)
        tendency = b.tendencyAlert; exceeded = b.exceededAlert
    }

    /** A group's budget (FR-GRP-005). */
    fun fill(b: com.yourfinanceapp.app.core.db.GroupBudgetEntity) {
        id = b.id; name = b.name; description = b.description.orEmpty(); period = BudgetPeriod.fromCode(b.period)
        start = b.startDate?.let(LocalDate::parse); end = b.endDate?.let(LocalDate::parse); amount = text(format, b.amountMinor); currency = b.currency
        tendency = b.tendencyAlert; exceeded = b.exceededAlert
    }
}

@HiltViewModel
class EditBudgetViewModel @Inject constructor(
    private val db: AppDatabase,
    private val budgets: BudgetUseCases,
    private val names: DefaultCategoryNames,
    private val categories: CategoryUseCases,
) : ViewModel() {
    private val _options = MutableStateFlow(TransactionOptions())
    val options: StateFlow<TransactionOptions> = _options.asStateFlow()
    val currencies: StateFlow<List<String>> = db.currencies().observeOwned().map { l -> l.sortedByDescending { it.isLocal }.map { it.code } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    init {
        viewModelScope.launch {
            _options.value = runCatching { loadTransactionOptions(db, names, categories) }.getOrDefault(TransactionOptions())
            viewModelScope.keepOptionsFresh(db, _options) { loadTransactionOptions(db, names, categories) }
        }
    }

    /** The budget as it is stored, or the local currency for a new one. */
    suspend fun fill(form: BudgetForm, id: String?) {
        val budget = id?.let { db.planning().budget(it) }
        if (budget != null) budgets.scopeOf(budget.id).let { scope -> form.fill(budget, scope.categoryIds.toList(), scope.accountIds.toList(), scope.tagIds.toList()) }
        else db.currencies().local()?.let { form.currency = it.code }
    }

    fun check(id: String?, input: BudgetInput, done: (Outcome?) -> Unit) = viewModelScope.launch {
        val r = if (id == null) budgets.checkCreate(input) else budgets.checkUpdate(id, input)
        done(if (r is RuleResult.Rejected) outcome(if (id == null) Action.BUDGET_CREATED else Action.BUDGET_UPDATED, r) else null)
    }

    fun save(id: String?, input: BudgetInput, done: (Outcome) -> Unit) = viewModelScope.launch {
        done(if (id == null) outcome(Action.BUDGET_CREATED, budgets.create(input)) else outcome(Action.BUDGET_UPDATED, budgets.update(id, input)))
    }

    fun delete(id: String, done: (Outcome) -> Unit) = viewModelScope.launch { done(outcome(Action.BUDGET_DELETED, budgets.delete(id))) }
}

// ---------------------------------------------------------------- goals

/** A goal with its progress (FR-GOL-003), null while it cannot be computed yet; [missing] are the currencies it leaves out for lack of a rate (BR-CUR-008). */
data class GoalRow(val goal: GoalEntity, val progress: GoalProgress?, val missing: List<String> = emptyList())

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class GoalsViewModel @Inject constructor(db: AppDatabase, goals: GoalUseCases) : ViewModel() {
    val rows: StateFlow<List<GoalRow>?> = combine(goals.observe(), com.yourfinanceapp.app.core.db.DataChanges.observe(db)) { list, _ -> list }
        .debounce(80).mapLatest { list -> reading { list.map { GoalRow(it, goals.progress(it.id), goals.withoutRate(it.id)) } } }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

/** A goal as the form of UI-GOL-001 fills it. */
class GoalForm(private val format: NumberFormat) {
    var id by mutableStateOf<String?>(null)
    var name by mutableStateOf("")
    var description by mutableStateOf("")
    var target by mutableStateOf("")
    var currency by mutableStateOf("")
    var saved by mutableStateOf("")
    var date by mutableStateOf(LocalDate.now().plusYears(1))
    var color by mutableStateOf("#2e7d32")
    var icon by mutableStateOf("cat_finance_savings")
    val accountIds = mutableStateListOf<String>()
    val pocketIds = mutableStateListOf<String>()

    /** BR-GOL-003: the amount saved is typed only while no account nor pocket is linked. */
    val savedEditable: Boolean get() = accountIds.isEmpty() && pocketIds.isEmpty()

    fun input(): RuleResult<GoalInput> {
        val targetMinor = parseMinor(format, target) ?: return RuleResult.rejected("BR-XCT-001", "malformed")
        val savedMinor = if (!savedEditable || saved.isBlank()) 0 else parseMinor(format, saved) ?: return RuleResult.rejected("BR-XCT-001", "malformed")
        return RuleResult.ok(GoalInput(name.trim(), description.trim().ifEmpty { null }, targetMinor, currency, savedMinor, date, color, icon, accountIds.toList(), pocketIds.toList()))
    }

    fun fill(g: GoalEntity, accounts: List<String>, pockets: List<String>) {
        id = g.id; name = g.name; description = g.description.orEmpty(); target = text(format, g.targetMinor); currency = g.currency
        saved = if (g.manualSavedMinor > 0) text(format, g.manualSavedMinor) else ""; date = LocalDate.parse(g.desiredDate); color = g.color; icon = g.icon
        accountIds.clear(); accountIds.addAll(accounts); pocketIds.clear(); pocketIds.addAll(pockets)
    }
}

/** The contributions to a shared goal, in the currency of its joint account. */
data class SharedGoalState(val contributions: List<com.yourfinanceapp.app.goals.domain.GoalContribution>, val currency: String, val me: String)

@HiltViewModel
class EditGoalViewModel @Inject constructor(private val db: AppDatabase, private val goals: GoalUseCases) : ViewModel() {
    private val _linkable = MutableStateFlow<List<AccountEntity>>(emptyList())
    val linkable: StateFlow<List<AccountEntity>> = _linkable.asStateFlow()
    private val _pockets = MutableStateFlow<List<PocketOption>>(emptyList())

    /** BR-GOL-009: the pockets the goal can save in. */
    val pockets: StateFlow<List<PocketOption>> = _pockets.asStateFlow()
    val currencies: StateFlow<List<String>> = db.currencies().observeOwned().map { l -> l.sortedByDescending { it.isLocal }.map { it.code } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private val _readOnly = MutableStateFlow(false)
    private val _shared = MutableStateFlow<SharedGoalState?>(null)

    /** FR-GOL-008: what each member put in; null for a goal of the user alone. */
    val shared: StateFlow<SharedGoalState?> = _shared.asStateFlow()

    /** BR-GOL-006: a shared goal of someone else is only seen. */
    val readOnly: StateFlow<Boolean> = _readOnly.asStateFlow()
    /** What the screen of the goal shows besides the form: the accounts to link and who contributed. */
    fun watch(id: String?) = viewModelScope.launch {
        _linkable.value = goals.linkableAccounts(id)
        _pockets.value = goals.linkablePockets(id)
        _readOnly.value = id?.let { db.planning().goal(it) }?.ownerId != null
        id?.let { goalId -> db.planning().jointAccountOf(goalId) }?.let { db.ledger().account(it) }?.let { account ->
            _shared.value = SharedGoalState(goals.contributions(id), account.currency, db.profile().myId())
        }
    }

    /** The goal as it is stored, or the local currency for a new one. */
    suspend fun fill(form: GoalForm, id: String?) {
        val goal = id?.let { db.planning().goal(it) }
        if (goal != null) form.fill(goal, db.planning().goalAccounts(goal.id), db.pockets().ofGoal(goal.id))
        else db.currencies().local()?.let { form.currency = it.code }
    }

    fun check(id: String?, input: GoalInput, done: (Outcome?) -> Unit) = viewModelScope.launch {
        val r = if (id == null) goals.checkCreate(input) else goals.checkUpdate(id, input)
        done(if (r is RuleResult.Rejected) outcome(if (id == null) Action.GOAL_CREATED else Action.GOAL_UPDATED, r) else null)
    }

    fun save(id: String?, input: GoalInput, done: (Outcome) -> Unit) = viewModelScope.launch {
        done(if (id == null) outcome(Action.GOAL_CREATED, goals.create(input)) else outcome(Action.GOAL_UPDATED, goals.update(id, input)))
    }

    fun delete(id: String, done: (Outcome) -> Unit) = viewModelScope.launch { done(outcome(Action.GOAL_DELETED, goals.delete(id))) }
}
