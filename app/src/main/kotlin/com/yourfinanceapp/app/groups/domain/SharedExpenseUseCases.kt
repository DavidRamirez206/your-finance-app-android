package com.yourfinanceapp.app.groups.domain

import androidx.room.withTransaction
import com.yourfinanceapp.app.core.RuleStop
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.DebtEntity
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.orStop
import com.yourfinanceapp.app.core.safely
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.debt.DebtSource
import com.yourfinanceapp.rules.debt.DebtStatus
import com.yourfinanceapp.rules.debt.Debts
import com.yourfinanceapp.rules.group.Groups
import com.yourfinanceapp.rules.group.Share
import com.yourfinanceapp.rules.group.ShareRequest
import com.yourfinanceapp.rules.group.SharedExpenses
import com.yourfinanceapp.rules.group.SplitMode
import com.yourfinanceapp.rules.ledger.TransactionOrigin
import com.yourfinanceapp.rules.ledger.TransactionType
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A part of one of the user's expenses: the debt it is, or a share a friend has not answered yet. */
data class ExpensePart(val name: String, val amountMinor: Long, val debtId: String?)

/** BR-GRP-006: how one of the user's expenses is shared: what is theirs and what others owe or were asked for. */
data class SharedExpense(val ownMinor: Long, val parts: List<ExpensePart>)

/**
 * Splitting an expense with friends, who accept their share online (FR-GRP-006), and with people without the app, whose part
 * is at once a debt they have with the user and works offline (FR-GRP-008). Each one counts only their part (BR-GRP-006).
 */
class SharedExpenseUseCases(private val db: AppDatabase, private val outbox: Outbox, private val clock: ServerClock, private val groups: GroupUseCases) {
    /** What the split is once worked out: the shares friends are asked, null without friends, and each person's part. */
    private class Plan(val mode: SplitMode, val friends: List<ShareInput>?, val people: List<Share>)

    suspend fun check(groupId: String?, transactionId: String, mode: SplitMode, shares: List<ShareInput>, dueDate: LocalDate?): SocialAnswer<Unit> =
        guardedSuspend("split.check", SocialAnswer.NoConnection) {
            when (val plan = plan(transactionId, mode, shares, dueDate)) {
                is RuleResult.Rejected -> refused(plan)
                is RuleResult.Ok -> plan.value.friends?.let { groups.checkProposeSplit(groupId, transactionId, plan.value.mode, it) } ?: SocialAnswer.Done(Unit)
            }
        }

    /** The friends are asked first, because that can be refused; then the debts of the others are created. */
    suspend fun split(groupId: String?, transactionId: String, mode: SplitMode, shares: List<ShareInput>, dueDate: LocalDate?): SocialAnswer<String> =
        guardedSuspend("split.send", SocialAnswer.NoConnection) {
            val plan = when (val worked = plan(transactionId, mode, shares, dueDate)) {
                is RuleResult.Rejected -> return@guardedSuspend refused(worked)
                is RuleResult.Ok -> worked.value
            }
            if (plan.friends != null) {
                val asked = groups.proposeSplit(groupId, transactionId, plan.mode, plan.friends)
                if (asked !is SocialAnswer.Done) return@guardedSuspend asked
            }
            when (val added = addPeople(transactionId, plan.people, dueDate)) {
                is RuleResult.Rejected -> refused(added)
                is RuleResult.Ok -> SocialAnswer.Done(transactionId)
            }
        }

    /** BR-GRP-003: everyone's part, worked out together; friends are asked for amounts when someone without the app takes part. */
    private suspend fun plan(transactionId: String, mode: SplitMode, shares: List<ShareInput>, dueDate: LocalDate?): RuleResult<Plan> {
        val people = shares.filter { it.person }
        if (people.isEmpty()) return RuleResult.ok(Plan(mode, shares, emptyList()))
        val me = db.profile().myId()
        val expense = db.groups().ownTransaction(transactionId) ?: return RuleResult.rejected("BR-XCT-008", "not_found")
        if (expense.type != TransactionType.EXPENSE.code || expense.origin == TransactionOrigin.DEBT.code) return RuleResult.rejected(Groups.SPLIT_RULE, "not_expense")
        com.yourfinanceapp.rules.ledger.Refunds.checkDivide(expense.refundedMinor).let { if (it is RuleResult.Rejected) return it }
        if (db.groups().isSplit(transactionId) || db.debts().partsOf(transactionId).isNotEmpty()) return RuleResult.rejected(Groups.SPLIT_RULE, "already_split")
        if (expense.accountId?.let { db.groups().ownAccount(it) } == null) return RuleResult.rejected(Groups.SPLIT_RULE, "joint_account")
        if (shares.count { it.userId != me } > Groups.MAX_FRIENDS_IN_SPLIT) return RuleResult.rejected(Groups.SPLIT_RULE, "too_many")
        val all = when (val split = Groups.split(mode, expense.amountMinor, me, shares.map { ShareRequest(it.userId, it.amountMinor, it.percent) })) {
            is RuleResult.Rejected -> return split
            is RuleResult.Ok -> split.value.associateBy { it.userId }
        }
        val theirs = people.map { all.getValue(it.userId) }
        for (part in theirs) {
            val checked = Debts.checkDefinition(DebtKind.LENT, DebtSource.PERSON, part.amountMinor, dueDate, today(), hasCounterparty = db.counterparties().counterparty(part.userId) != null, hasAccount = true, needsDueDate = true)
            if (checked is RuleResult.Rejected) return checked
        }
        // Whoever has no app is not known to the friends: their part travels inside the payer's.
        val friends = shares.filter { !it.person }.takeIf { list -> list.any { it.userId != me } }?.map { share ->
            val own = all.getValue(share.userId).amountMinor
            ShareInput(share.userId, amountMinor = if (share.userId == me) own + theirs.sumOf { it.amountMinor } else own)
        }
        return RuleResult.ok(Plan(if (friends == null) mode else SplitMode.AMOUNTS, friends, theirs))
    }

    private suspend fun addPeople(transactionId: String, parts: List<Share>, dueDate: LocalDate?): RuleResult<String> = change("split.people") {
        val now = clock.now()
        val expense = db.groups().ownTransaction(transactionId) ?: throw RuleStop("BR-XCT-008", "not_found")
        for (part in parts) {
            val asked = db.debts().partsOf(transactionId).sumOf { it.sharedMinor ?: 0 }
            SharedExpenses.checkFits(expense.amountMinor, asked + part.amountMinor).orStop()
            val id = UUID.randomUUID().toString()
            db.debts().upsert(
                DebtEntity(
                    id = id, kind = DebtKind.LENT.code, counterpartyId = part.userId, accountId = expense.accountId ?: throw RuleStop("BR-XCT-008", "not_found"),
                    currency = expense.currency, principalMinor = part.amountMinor, outstandingMinor = part.amountMinor, dueDate = dueDate.toString(),
                    status = DebtStatus.ACTIVE.code, originTransactionId = null, createdAt = now.instant.toEpochMilli(), sharedMinor = part.amountMinor, sharedTransactionId = transactionId,
                ),
            )
            outbox.enqueue(
                "ShareWithPerson", id,
                buildJsonObject {
                    put("id", id); put("transactionId", transactionId); put("counterpartyId", part.userId); put("amountMinor", part.amountMinor); put("dueDate", dueDate.toString())
                },
                now,
            )
        }
        transactionId
    }

    /** How the user's own expense [transactionId] is shared; null when it is not. */
    suspend fun of(transactionId: String): SharedExpense? = guardedSuspend("split.of", null) {
        val expense = db.groups().ownTransaction(transactionId) ?: return@guardedSuspend null
        val debts = db.debts().partsOf(transactionId)
        val me = db.profile().myId()
        val waiting = db.groups().pendingSharesOf(transactionId).filter { it.userId != me }
        if (debts.isEmpty() && waiting.isEmpty()) return@guardedSuspend null
        SharedExpense(
            SharedExpenses.ownPart(expense.amountMinor, debts.sumOf { it.sharedMinor ?: 0 }),
            debts.map { ExpensePart(db.counterparties().counterparty(it.counterpartyId)?.let { c -> "${c.firstName} ${c.lastName}".trim() }.orEmpty(), it.sharedMinor ?: 0, it.id) } +
                waiting.map { share -> ExpensePart(db.social().friend(share.userId.orEmpty())?.let { "${it.firstName} ${it.lastName}".trim() }.orEmpty(), share.amountMinor, null) },
        )
    }

    suspend fun checkGiveUp(debtId: String): RuleResult<Unit> = guardedSuspend("split.checkGiveUp", RuleResult.rejected("BR-XCT-008", "not_found")) {
        val debt = db.debts().debt(debtId)?.takeIf { it.kind == DebtKind.LENT.code && it.sharedMinor != null } ?: return@guardedSuspend RuleResult.rejected("BR-XCT-008", "not_found")
        SharedExpenses.checkGiveUp(db.links().linkOf(debt.id) != null, db.debts().records(debt.id).size)
    }

    /** FR-GRP-008: the user no longer expects that part: the debt goes and the expense is theirs again. */
    suspend fun giveUp(debtId: String): RuleResult<String> = change("split.giveUp") {
        checkGiveUp(debtId).orStop()
        db.debts().deleteDueDateChangesOf(debtId)
        db.debts().delete(debtId)
        outbox.enqueue("GiveUpPart", debtId, buildJsonObject { put("id", debtId) }, clock.now())
        debtId
    }

    /** BR-GRP-006: what the user spent their part of somebody else's expense on; it changes no money. */
    suspend fun classify(debtId: String, categoryId: String): RuleResult<String> = change("split.classify") {
        val debt = db.debts().debt(debtId)?.takeIf { it.sharedAt != null } ?: throw RuleStop("BR-XCT-008", "not_found")
        if (db.ledger().category(categoryId)?.typeIn(TransactionType.EXPENSE) != TransactionType.EXPENSE) throw RuleStop("BR-CAT-008", "type")
        db.debts().upsert(debt.copy(sharedCategoryId = categoryId))
        outbox.enqueue("ClassifyPart", debtId, buildJsonObject { put("id", debtId); put("categoryId", categoryId) }, clock.now())
        debtId
    }

    private suspend fun today(): LocalDate = clock.now().let { it.instant.atZone(ZoneId.of(it.zone)).toLocalDate() }

    private fun refused(rejected: RuleResult.Rejected) = SocialAnswer.Refused(rejected.violation.ruleId, rejected.violation.detail)

    private suspend fun change(where: String, block: suspend () -> String): RuleResult<String> = safely(where) {
        try {
            RuleResult.ok(db.withTransaction { block() })
        } catch (e: RuleStop) {
            e.result
        }
    }
}
