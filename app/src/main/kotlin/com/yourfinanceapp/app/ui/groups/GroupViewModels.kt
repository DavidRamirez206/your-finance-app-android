package com.yourfinanceapp.app.ui.groups

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.DataChanges
import com.yourfinanceapp.app.core.db.GroupActivityEntity
import com.yourfinanceapp.app.core.db.GroupBudgetEntity
import com.yourfinanceapp.app.core.db.GroupEntity
import com.yourfinanceapp.app.core.db.SharedAccountEntity
import com.yourfinanceapp.app.core.db.SharedTransactionEntity
import com.yourfinanceapp.app.core.db.SplitShareEntity
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.groups.domain.GroupBudgetInput
import com.yourfinanceapp.app.groups.domain.GroupUseCases
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.ui.social.answerText
import com.yourfinanceapp.rules.budget.BudgetProgress
import com.yourfinanceapp.rules.group.GroupRole
import com.yourfinanceapp.rules.ledger.TransactionType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** An expense attached to the group (FR-GRP-005): [who] is null when it is the user's own. */
data class GroupExpense(
    val id: String,
    val who: String?,
    val category: String?,
    /** Only the user's own note: the others' never arrive. */
    val note: String?,
    val amountMinor: Long,
    val currency: String,
    val recordedAt: Long,
    val split: GroupSplit? = null,
)

/** How an expense of the group is split; [cancellable] while it is the user's and nobody accepted (DEC-138). */
data class GroupSplit(val id: String, val shares: List<SplitShareEntity>, val cancellable: Boolean)

/** Everything a group shows (FR-GRP-001 to FR-GRP-007). */
data class GroupState(
    val group: GroupEntity,
    val me: String,
    val owner: Boolean,
    /** The names of its members, by user id. */
    val names: Map<String, String> = emptyMap(),
    val myAccounts: List<AccountEntity> = emptyList(),
    /** The user's accounts that can still be shared with it. */
    val shareable: List<AccountEntity> = emptyList(),
    val others: List<SharedAccountEntity> = emptyList(),
    val budgets: List<Pair<GroupBudgetEntity, BudgetProgress?>> = emptyList(),
    val expenses: List<GroupExpense> = emptyList(),
    /** The user's recent expenses that are in no group, newest first. */
    val attachable: List<GroupExpense> = emptyList(),
    val activity: List<GroupActivityEntity> = emptyList(),
)

private const val RECENT = 50

/** Reads [GroupState] from the device; null when the group is not on it (any more). */
suspend fun groupOf(db: AppDatabase, groups: GroupUseCases, names: DefaultCategoryNames, groupId: String): GroupState? {
    val group = db.groups().group(groupId) ?: return null
    val me = db.profile().myId()
    val members = db.sharing().members("group", groupId)
    val shared = groups.observeShares(groupId).first().map { it.accountId }.toSet()
    val own = db.ledger().observeAccountsOnce().filter { it.ownerId == null }
    val people = members.associate { it.userId to "${it.firstName} ${it.lastName}".trim() }
    val splits = groups.observeSplits(groupId).first().associateBy { it.transactionId }
    suspend fun splitOf(transactionId: String) = splits[transactionId]?.let { s ->
        val shares = db.groups().shares(s.id)
        GroupSplit(s.id, shares, cancellable = s.userId == me && shares.none { it.userId != me && it.state == "accepted" })
    }
    suspend fun mine(t: TransactionEntity) =
        GroupExpense(t.id, null, t.categoryId?.let { db.ledger().category(it) }?.let(names::nameOf), t.note, t.amountMinor, t.currency, t.recordedAt, splitOf(t.id))
    suspend fun other(t: SharedTransactionEntity): GroupExpense {
        val category = t.categoryId?.let { db.groups().category(it) }
        return GroupExpense(t.id, people[t.userId].orEmpty(), category?.let { it.defaultKey?.let(names::of) ?: it.name }, null, t.amountMinor, t.currency, t.recordedAt, splitOf(t.id))
    }
    return GroupState(
        group = group, me = me, owner = groups.role(groupId) == GroupRole.OWNER, names = people,
        myAccounts = own.filter { it.id in shared },
        // BR-ACC-018: a joint account is never shared with a group.
        shareable = own.filter { it.id !in shared && !it.disabled && !db.sharing().isJoint(it.id) },
        others = groups.observeSharedAccounts(groupId).first(),
        budgets = groups.observeBudgets(groupId).first().map { it to groups.budgetProgress(it.id) },
        expenses = (db.groups().attachedByMe(groupId).map { mine(it) } + db.groups().attachedByOthers(groupId).map { other(it) }).sortedByDescending { it.recordedAt },
        attachable = db.ledger().observeHistory().first()
            .filter { it.type == TransactionType.EXPENSE.code && it.recordedBy == null && it.authorKnown && it.groupId == null }.take(RECENT).map { mine(it) },
        activity = groups.observeActivity(groupId).first(),
    )
}

/** The groups the user is in, and creating one (FR-GRP-001). */
@HiltViewModel
class GroupsViewModel @Inject constructor(private val groups: GroupUseCases) : ViewModel() {
    val list: StateFlow<List<GroupEntity>> = groups.observeGroups().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    fun check(name: String, color: String, refused: (Int?) -> Unit) = viewModelScope.launch { refused(refusalOf(groups.checkCreate(name, color))) }

    /** [done] gets the new group's id once it exists on the server. */
    fun create(name: String, color: String, done: (Int, String?) -> Unit) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            try {
                val answer = groups.create(name, color)
                done(answerText(R.string.grp_created, answer), (answer as? SocialAnswer.Done)?.value)
            } finally {
                _busy.value = false
            }
        }
    }
}

/** The text of a check that failed; null when the change can be confirmed. */
@StringRes
private fun refusalOf(answer: SocialAnswer<*>): Int? = if (answer is SocialAnswer.Done) null else answerText(0, answer)

/** One group: what it shows and every change of it, online (BR-XCT-009). */
@HiltViewModel
class GroupViewModel @Inject constructor(
    private val db: AppDatabase,
    private val groups: GroupUseCases,
    private val names: DefaultCategoryNames,
) : ViewModel() {
    private val _state = MutableStateFlow<GroupState?>(null)
    val state: StateFlow<GroupState?> = _state.asStateFlow()
    private val _gone = MutableStateFlow(false)
    val gone: StateFlow<Boolean> = _gone.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    val currencies: StateFlow<List<String>> = db.currencies().observeOwned().map { l -> l.sortedByDescending { it.isLocal }.map { it.code } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private var watching: Job? = null
    private var id: String? = null

    fun watch(groupId: String) {
        if (id == groupId) return
        id = groupId
        watching?.cancel()
        watching = viewModelScope.launch {
            DataChanges.observeShared(db).collectLatest {
                // A failed read keeps what was shown.
                val read = guardedSuspend<Result<GroupState?>>("group.load", Result.failure(IllegalStateException())) { Result.success(groupOf(db, groups, names, groupId)) }
                if (read.isFailure) return@collectLatest
                _state.value = read.getOrNull()
                _gone.value = read.getOrNull() == null
            }
        }
    }

    /** The movements of an account another member shares (BR-GRP-002), newest first. */
    suspend fun movements(accountId: String): List<GroupExpense> = guardedSuspend("group.movements", emptyList()) {
        groups.observeSharedTransactions(accountId).first().map { t ->
            val category = t.categoryId?.let { db.groups().category(it) }
            GroupExpense(t.id, null, category?.let { it.defaultKey?.let(names::of) ?: it.name }, t.note, t.amountMinor, t.currency, t.recordedAt)
        }
    }

    suspend fun budget(budgetId: String): GroupBudgetEntity? = guardedSuspend("group.budget", null) { db.groups().budget(budgetId) }

    fun checkUpdate(name: String, color: String, refused: (Int?) -> Unit) = check(refused) { groups.checkUpdate(it, name, color) }
    fun update(name: String, color: String, done: (Int, Boolean) -> Unit) = run(R.string.grp_updated, done) { groups.update(it, name, color) }
    fun delete(done: (Int, Boolean) -> Unit) = run(R.string.grp_deleted, done) { groups.delete(it) }
    fun share(accountId: String, done: (Int, Boolean) -> Unit) = run(R.string.grp_share_done, done) { groups.shareAccount(it, accountId) }
    fun stopSharing(accountId: String, done: (Int, Boolean) -> Unit) = run(R.string.grp_unshare_done, done) { groups.stopSharing(it, accountId) }
    fun attach(transactionId: String, done: (Int, Boolean) -> Unit) = run(R.string.grp_attach_done, done) { groups.attachExpense(transactionId, it) }
    fun detach(transactionId: String, done: (Int, Boolean) -> Unit) = run(R.string.grp_detach_done, done) { groups.attachExpense(transactionId, null) }
    fun checkCancelSplit(splitId: String, refused: (Int?) -> Unit) = check(refused) { groups.checkCancelSplit(splitId) }
    fun cancelSplit(splitId: String, done: (Int, Boolean) -> Unit) = run(R.string.grp_split_cancel_done, done) { groups.cancelSplit(splitId) }

    fun checkBudget(input: GroupBudgetInput, refused: (Int?) -> Unit) = check(refused) { groups.checkSaveBudget(it, input) }
    fun saveBudget(budgetId: String?, input: GroupBudgetInput, done: (Int, Boolean) -> Unit) =
        run(if (budgetId == null) Action.BUDGET_CREATED.done else Action.BUDGET_UPDATED.done, done) { group ->
            if (budgetId == null) groups.saveBudget(group, input) else groups.saveBudget(group, input, budgetId)
        }
    fun deleteBudget(budgetId: String, done: (Int, Boolean) -> Unit) = run(Action.BUDGET_DELETED.done, done) { groups.deleteBudget(budgetId) }

    private fun check(refused: (Int?) -> Unit, call: suspend (String) -> SocialAnswer<*>) {
        val group = id ?: return
        viewModelScope.launch { refused(refusalOf(call(group))) }
    }

    private fun run(@StringRes text: Int, done: (Int, Boolean) -> Unit, call: suspend (String) -> SocialAnswer<*>) {
        val group = id ?: return
        // An action is on its way: a second touch sends nothing.
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            try {
                val answer = call(group)
                done(answerText(text, answer), answer !is SocialAnswer.Done)
            } finally {
                _busy.value = false
            }
        }
    }
}
