package com.yourfinanceapp.app.groups.domain

import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.GroupActivityEntity
import com.yourfinanceapp.app.core.db.GroupBudgetEntity
import com.yourfinanceapp.app.core.db.GroupEntity
import com.yourfinanceapp.app.core.db.GroupSharedAccountEntity
import com.yourfinanceapp.app.core.db.SharedAccountEntity
import com.yourfinanceapp.app.core.db.SharedTransactionEntity
import com.yourfinanceapp.app.core.db.SplitEntity
import com.yourfinanceapp.app.core.db.SplitShareEntity
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.sync.OnlineCommands
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.JointAccounts
import com.yourfinanceapp.rules.budget.BudgetPeriod
import com.yourfinanceapp.rules.budget.BudgetProgress
import com.yourfinanceapp.rules.budget.BudgetScope
import com.yourfinanceapp.rules.budget.BudgetTransaction
import com.yourfinanceapp.rules.budget.Budgets
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.debt.DebtSource
import com.yourfinanceapp.rules.debt.Debts
import com.yourfinanceapp.rules.group.GroupRole
import com.yourfinanceapp.rules.group.Groups
import com.yourfinanceapp.rules.group.ShareRequest
import com.yourfinanceapp.rules.group.SplitMode
import com.yourfinanceapp.rules.ledger.TransactionOrigin
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.sharing.Memberships
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** A group budget as the user typed it (FR-GRP-005, BR-BUD-001, BR-BUD-002). */
data class GroupBudgetInput(
    val name: String,
    val description: String? = null,
    val period: BudgetPeriod,
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val amountMinor: Long,
    val currency: String,
    val tendencyAlert: Boolean = false,
    val exceededAlert: Boolean = false,
)

/**
 * Someone chosen for a split, with the amount or percentage its mode needs (BR-GRP-003). [userId] is a friend's or a member's
 * id, or the counterparty's of someone without the app when [person] (FR-GRP-008).
 */
data class ShareInput(val userId: String, val amountMinor: Long? = null, val percent: BigDecimal? = null, val person: Boolean = false)

/**
 * Groups (FR-GRP-001 to FR-GRP-007, DEC-138). What a group shows comes from the change feed and is read
 * from the device database, also offline. Every change needs the server (BR-XCT-009): it is checked here
 * with the same rules, sent at once and never kept for later. Each change has a check that sends nothing,
 * run before asking to confirm (BR-XCT-010). Invitations, leaving and removing members are the common
 * sharing actions (FR-GRP-002, FR-GRP-003).
 */
class GroupUseCases(private val db: AppDatabase, private val online: OnlineCommands, private val rates: DeviceRates, private val clock: ServerClock) {
    fun observeGroups(): Flow<List<GroupEntity>> = db.groups().observeGroups()

    /** FR-GRP-004: which accounts are shared with the group, the user's own included. */
    fun observeShares(groupId: String): Flow<List<GroupSharedAccountEntity>> = db.groups().observeShares(groupId)

    /** BR-GRP-002: the accounts other members share, read only. */
    fun observeSharedAccounts(groupId: String): Flow<List<SharedAccountEntity>> = db.groups().observeSharedAccounts(groupId)

    fun observeSharedTransactions(accountId: String): Flow<List<SharedTransactionEntity>> = db.groups().observeSharedTransactions(accountId)

    fun observeBudgets(groupId: String): Flow<List<GroupBudgetEntity>> = db.groups().observeBudgets(groupId)

    fun observeSplits(groupId: String): Flow<List<SplitEntity>> = db.groups().observeSplits(groupId)

    /** FR-GRP-007: newest first. */
    fun observeActivity(groupId: String): Flow<List<GroupActivityEntity>> = db.groups().observeActivity(groupId)

    /** BR-GRP-001: who the user is in the group. */
    suspend fun role(groupId: String): GroupRole {
        val me = db.profile().myId()
        return when (db.sharing().members(GROUP, groupId).firstOrNull { it.userId == me }?.role) {
            "owner" -> GroupRole.OWNER
            "member" -> GroupRole.MEMBER
            else -> GroupRole.NONE
        }
    }

    // ---- the group ----

    suspend fun checkCreate(name: String, color: String?): SocialAnswer<Unit> = checked { created(name, color, "") }

    /** FR-GRP-001, BR-GRP-004: the user owns the new group; nobody is in more than 5. */
    suspend fun create(name: String, color: String?, id: String = UUID.randomUUID().toString()): SocialAnswer<String> = sent(id) { created(name, color, id) }

    private suspend fun created(name: String, color: String?, id: String): Command {
        val group = Groups.checkGroup(name, color).orRefuse()
        Memberships.checkJoinGroup(db.groups().groupCount()).orRefuse()
        return Command("CreateGroup", id, buildJsonObject { put("id", id); put("name", group.name); put("color", group.color) })
    }

    suspend fun checkUpdate(id: String, name: String, color: String?): SocialAnswer<Unit> = checked { updated(id, name, color) }

    /** FR-GRP-001, BR-GRP-001: only the owner. */
    suspend fun update(id: String, name: String, color: String?): SocialAnswer<String> = sent(id) { updated(id, name, color) }

    private suspend fun updated(id: String, name: String, color: String?): Command {
        Groups.checkOwner(role(id)).orRefuse()
        val group = Groups.checkGroup(name, color).orRefuse()
        return Command("UpdateGroup", id, buildJsonObject { put("id", id); put("name", group.name); put("color", group.color) })
    }

    suspend fun checkDelete(id: String): SocialAnswer<Unit> = checked { deleted(id) }

    /** FR-GRP-003, BR-GRP-005: only the owner; debts of accepted splits remain. */
    suspend fun delete(id: String): SocialAnswer<String> = sent(id) { deleted(id) }

    private suspend fun deleted(id: String): Command {
        Groups.checkOwner(role(id)).orRefuse()
        return Command("DeleteGroup", id, buildJsonObject { put("id", id) })
    }

    // ---- shared accounts and attached expenses ----

    /** FR-GRP-004, BR-GRP-002, BR-ACC-018: one of the user's own accounts, never a joint one. */
    suspend fun shareAccount(groupId: String, accountId: String): SocialAnswer<String> = sent(accountId) {
        Groups.checkMember(role(groupId)).orRefuse()
        val account = db.groups().ownAccount(accountId) ?: throw refusal("BR-XCT-008", "not_found")
        JointAccounts.checkShareWithGroup(db.sharing().isJoint(account.id)).orRefuse()
        Command("ShareAccountWithGroup", accountId, buildJsonObject { put("groupId", groupId); put("accountId", accountId) })
    }

    /** FR-GRP-004, BR-GRP-005: the others stop seeing it. */
    suspend fun stopSharing(groupId: String, accountId: String): SocialAnswer<String> = sent(accountId) {
        Command("StopSharingAccount", accountId, buildJsonObject { put("groupId", groupId); put("accountId", accountId) })
    }

    /** FR-GRP-005, DEC-138: attaches one of the user's expenses to a group, or detaches it with a null group. */
    suspend fun attachExpense(transactionId: String, groupId: String?): SocialAnswer<String> = sent(transactionId) {
        val expense = db.groups().ownTransaction(transactionId) ?: throw refusal("BR-XCT-008", "not_found")
        if (expense.type != TransactionType.EXPENSE.code) throw refusal("BR-GRP-002", "not_expense")
        if (groupId != null) Groups.checkMember(role(groupId)).orRefuse()
        Command("AttachExpenseToGroup", transactionId, buildJsonObject { put("transactionId", transactionId); put("groupId", groupId) })
    }

    // ---- budgets ----

    suspend fun checkSaveBudget(groupId: String, input: GroupBudgetInput): SocialAnswer<Unit> = checked { savedBudget(groupId, input, "") }

    /** FR-GRP-005, DEC-139: only the owner creates or changes a budget of the group; every member sees it. */
    suspend fun saveBudget(groupId: String, input: GroupBudgetInput, id: String = UUID.randomUUID().toString()): SocialAnswer<String> =
        sent(id) { savedBudget(groupId, input, id) }

    private suspend fun savedBudget(groupId: String, input: GroupBudgetInput, id: String): Command {
        Groups.checkOwner(role(groupId)).orRefuse()
        Budgets.checkDefinition(input.name, input.amountMinor, input.period, input.startDate, input.endDate, input.description).orRefuse()
        val currency = input.currency.trim().uppercase()
        if (db.currencies().owned().none { it.code == currency }) throw refusal("BR-BUD-001", "currency")
        return Command(
            "SaveGroupBudget", id,
            buildJsonObject {
                put("id", id); put("groupId", groupId); put("name", input.name.trim()); put("description", input.description.orEmpty().trim().ifEmpty { null })
                put("period", input.period.code); put("startDate", input.startDate?.toString()); put("endDate", input.endDate?.toString())
                put("amountMinor", input.amountMinor); put("currency", currency); put("tendencyAlert", input.tendencyAlert); put("exceededAlert", input.exceededAlert)
            },
        )
    }

    suspend fun deleteBudget(budgetId: String): SocialAnswer<String> = sent(budgetId) {
        val budget = db.groups().budget(budgetId) ?: throw refusal("BR-XCT-008", "not_found")
        Groups.checkOwner(role(budget.groupId)).orRefuse()
        Command("DeleteGroupBudget", budgetId, buildJsonObject { put("id", budgetId); put("groupId", budget.groupId) })
    }

    /**
     * FR-GRP-005, BR-GRP-002: what the group spent in the budget's current period: every expense attached
     * to the group, the user's and the others', in the budget's currency at the rate of each expense's
     * date (BR-BUD-005). An expense without a known rate does not count. Null when the budget is gone.
     */
    suspend fun budgetProgress(budgetId: String): BudgetProgress? = guardedSuspend("groups.budgetProgress", null) {
        val budget = db.groups().budget(budgetId) ?: return@guardedSuspend null
        val zone = runCatching { ZoneId.of(budget.timeZone) }.getOrDefault(ZoneOffset.UTC)
        val period = Budgets.currentPeriod(
            BudgetPeriod.fromCode(budget.period), clock.now().instant.atZone(zone).toLocalDate(), budget.monthStartDay,
            budget.startDate?.let(LocalDate::parse), budget.endDate?.let(LocalDate::parse),
        )
        val mine = db.groups().attachedByMe(budget.groupId).map { Attached(it.type, it.origin, it.amountMinor - it.refundedMinor, it.currency, it.happenedAt) }
        val others = db.groups().attachedByOthers(budget.groupId).map { Attached(it.type, TransactionOrigin.MANUAL.code, it.amountMinor - it.refundedMinor, it.currency, it.recordedAt) }
        val counted = (mine + others).mapNotNull { expense ->
            val date = Instant.ofEpochMilli(expense.recordedAt).atZone(zone).toLocalDate()
            val rate = rates.rate(expense.currency, budget.currency, date)?.rate ?: return@mapNotNull null
            BudgetTransaction(
                TransactionType.fromCode(expense.type), TransactionOrigin.fromCode(expense.origin), deleted = false, accountExcludedFromStatistics = false,
                date = date, amountMinor = expense.amountMinor, rateToBudgetCurrency = rate, categoryId = null, parentCategoryId = null, accountId = null,
            )
        }
        Budgets.progress(budget.amountMinor, Budgets.spentMinor(BudgetScope(), period, counted))
    }

    private class Attached(val type: String, val origin: String, val amountMinor: Long, val currency: String, val recordedAt: Long)

    // ---- splits ----

    suspend fun checkProposeSplit(groupId: String?, transactionId: String, mode: SplitMode, shares: List<ShareInput>): SocialAnswer<Unit> =
        checked { proposed(groupId, transactionId, mode, shares, "") }

    /** FR-GRP-006, BR-GRP-003: the payer splits one of their expenses among members of the group, or among friends without one (DEC-209). */
    suspend fun proposeSplit(groupId: String?, transactionId: String, mode: SplitMode, shares: List<ShareInput>, id: String = UUID.randomUUID().toString()): SocialAnswer<String> =
        sent(id) { proposed(groupId, transactionId, mode, shares, id) }

    private suspend fun proposed(groupId: String?, transactionId: String, mode: SplitMode, shares: List<ShareInput>, id: String): Command {
        groupId?.let { Groups.checkMember(role(it)).orRefuse() }
        val me = db.profile().myId()
        val expense = db.groups().ownTransaction(transactionId) ?: throw refusal("BR-XCT-008", "not_found")
        if (expense.type != TransactionType.EXPENSE.code || expense.origin == TransactionOrigin.DEBT.code) throw refusal(Groups.SPLIT_RULE, "not_expense")
        if (db.groups().isSplit(transactionId) || db.debts().partsOf(transactionId).isNotEmpty()) throw refusal(Groups.SPLIT_RULE, "already_split")
        com.yourfinanceapp.rules.ledger.Refunds.checkDivide(expense.refundedMinor).orRefuse()
        // The debt of the payer is theirs alone, so it needs an account of theirs.
        if (expense.accountId?.let { db.groups().ownAccount(it) } == null) throw refusal(Groups.SPLIT_RULE, "joint_account")
        if (groupId != null) {
            val members = db.sharing().members(GROUP, groupId).map { it.userId }.toSet()
            if (shares.any { it.userId !in members }) throw refusal(Groups.SPLIT_RULE, "not_member")
        } else {
            // DEC-209: without a group, 1 to 9 friends of the payer.
            val others = shares.map { it.userId }.filter { it != me }.distinct()
            if (others.size > Groups.MAX_FRIENDS_IN_SPLIT) throw refusal(Groups.SPLIT_RULE, "too_many")
            if (others.any { !db.social().isFriend(it) }) throw refusal("BR-SHR-003", "not_friend")
        }
        Groups.split(mode, expense.amountMinor, me, shares.map { ShareRequest(it.userId, it.amountMinor, it.percent) }).orRefuse()
        return Command(
            "ProposeSplit", id,
            buildJsonObject {
                put("id", id); groupId?.let { put("groupId", it) }; put("transactionId", transactionId); put("mode", mode.code)
                putJsonArray("shares") {
                    shares.forEach { addJsonObject { put("userId", it.userId); put("amountMinor", it.amountMinor); put("percent", it.percent?.toPlainString()) } }
                }
            },
        )
    }

    suspend fun checkAcceptShare(shareId: String, accountId: String, dueDate: LocalDate, categoryId: String?): SocialAnswer<Unit> =
        checked { accepted(shareId, accountId, dueDate, categoryId) }

    /**
     * FR-GRP-006, DEC-138: the user accepts their share into one of their accounts, with a due date; both debts are created.
     * BR-GRP-006: the share is an expense of theirs in [categoryId].
     */
    suspend fun acceptShare(shareId: String, accountId: String, dueDate: LocalDate, categoryId: String?): SocialAnswer<String> =
        sent(shareId) { accepted(shareId, accountId, dueDate, categoryId) }

    /** BR-GRP-003: a declined share creates no debt. */
    suspend fun declineShare(shareId: String): SocialAnswer<String> = sent(shareId) {
        val (_, split) = pendingShare(shareId)
        Command("AnswerSplitShare", shareId, buildJsonObject { put("groupId", split.groupId); put("shareId", shareId); put("accept", false) })
    }

    /** The user's own share, still waiting for an answer, and its split. */
    private suspend fun pendingShare(shareId: String): Pair<SplitShareEntity, SplitEntity> {
        val share = db.groups().shareOf(shareId, db.profile().myId()) ?: throw refusal("BR-XCT-008", "not_found")
        val split = db.groups().split(share.splitId) ?: throw refusal("BR-XCT-008", "not_found")
        Groups.checkAnswer(share.state).orRefuse()
        return share to split
    }

    private suspend fun accepted(shareId: String, accountId: String, dueDate: LocalDate, categoryId: String?): Command {
        val (share, split) = pendingShare(shareId)
        val today = clock.now().let { it.instant.atZone(ZoneId.of(it.zone)).toLocalDate() }
        val hasAccount = db.ledger().account(accountId) != null
        Debts.checkDefinition(DebtKind.BORROWED, DebtSource.PERSON, share.amountMinor, dueDate, today, hasCounterparty = true, hasAccount = hasAccount, needsDueDate = true).orRefuse()
        if (categoryId == null) throw refusal("BR-GRP-006", "category")
        if (db.ledger().category(categoryId)?.typeIn(TransactionType.EXPENSE) != TransactionType.EXPENSE) throw refusal("BR-CAT-008", "type")
        return Command(
            "AnswerSplitShare", shareId,
            buildJsonObject {
                put("groupId", split.groupId); put("shareId", shareId); put("accept", true); put("accountId", accountId); put("dueDate", dueDate.toString()); put("categoryId", categoryId)
                put("debtId", UUID.randomUUID().toString()); put("payerDebtId", UUID.randomUUID().toString())
            },
        )
    }

    suspend fun checkCancelSplit(splitId: String): SocialAnswer<Unit> = checked { cancelled(splitId) }

    /** DEC-138: the payer cancels a split while no other member has accepted. */
    suspend fun cancelSplit(splitId: String): SocialAnswer<String> = sent(splitId) { cancelled(splitId) }

    private suspend fun cancelled(splitId: String): Command {
        val me = db.profile().myId()
        val split = db.groups().splitOf(splitId, me) ?: throw refusal("BR-XCT-008", "not_found")
        Groups.checkCancel(db.groups().acceptedByOthers(splitId, me)).orRefuse()
        return Command("CancelSplit", splitId, buildJsonObject { put("id", splitId); put("groupId", split.groupId) })
    }

    // ---- plumbing ----

    private class Command(val type: String, val entityId: String, val payload: JsonObject)

    private class Refusal(val answer: SocialAnswer.Refused) : RuntimeException()

    /** Thrown where the check fails, so everything built so far is dropped. */
    private fun refusal(ruleId: String, reason: String) = Refusal(SocialAnswer.Refused(ruleId, reason))

    private fun <T> RuleResult<T>.orRefuse(): T = when (this) {
        is RuleResult.Ok -> value
        is RuleResult.Rejected -> throw refusal(violation.ruleId, violation.detail)
    }

    /** Every check of a change, and nothing sent: for asking to confirm (BR-XCT-010). */
    private suspend fun checked(build: suspend () -> Command): SocialAnswer<Unit> = guardedSuspend("groups.check", SocialAnswer.NoConnection) {
        try {
            build()
            SocialAnswer.Done(Unit)
        } catch (e: Refusal) {
            e.answer
        }
    }

    private suspend fun sent(id: String, build: suspend () -> Command): SocialAnswer<String> = guardedSuspend("groups.send", SocialAnswer.NoConnection) {
        val command = try {
            build()
        } catch (e: Refusal) {
            return@guardedSuspend e.answer
        }
        when (val answer = online.send(command.type, command.entityId, command.payload)) {
            is SocialAnswer.Done -> SocialAnswer.Done(id)
            is SocialAnswer.Refused -> answer
            SocialAnswer.Offline -> SocialAnswer.Offline
            SocialAnswer.NoConnection -> SocialAnswer.NoConnection
        }
    }

    private companion object {
        const val GROUP = "group"
    }
}
