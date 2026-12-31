package com.yourfinanceapp.app.goals.domain

import androidx.room.withTransaction
import com.yourfinanceapp.app.core.db.checkEnabled
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.GoalAccountEntity
import com.yourfinanceapp.app.core.db.GoalEntity
import com.yourfinanceapp.app.core.db.GoalPocketEntity
import com.yourfinanceapp.app.core.db.PocketEntity
import com.yourfinanceapp.app.core.dryRun
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.safely
import com.yourfinanceapp.app.core.sync.OnlineCommands
import com.yourfinanceapp.app.core.sync.asResult
import com.yourfinanceapp.app.core.sync.inOnlineWrite
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.sharing.domain.MemberContributions
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.Accounts
import com.yourfinanceapp.rules.goal.GoalAccount
import com.yourfinanceapp.rules.goal.GoalPocket
import com.yourfinanceapp.rules.goal.GoalProgress
import com.yourfinanceapp.rules.goal.Goals
import com.yourfinanceapp.rules.goal.LinkedBalance
import com.yourfinanceapp.rules.ledger.AccountType
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** A goal as the user typed it (FR-GOL-001). */
data class GoalInput(
    val name: String,
    val description: String? = null,
    val targetMinor: Long,
    val currency: String,
    val manualSavedMinor: Long = 0,
    val desiredDate: LocalDate,
    val color: String,
    val icon: String,
    val accountIds: List<String> = emptyList(),
    val pocketIds: List<String> = emptyList(),
)

/** A pocket offered to a goal, with the account it is in. */
data class PocketOption(val pocket: PocketEntity, val account: AccountEntity)

/** A member's part of a shared goal; [name] is null for a deleted user (BR-GOL-005). */
data class GoalContribution(val userId: String?, val name: String?, val amountMinor: Long)

/**
 * Goals on the device (FR-GOL-001 to FR-GOL-005), offline: each change is written here and queued for the
 * server; when a goal is reached both tell it, once (FR-GOL-006, BR-NOT-010). Each change has a check that writes nothing,
 * run before asking to confirm (BR-XCT-010).
 */
class GoalUseCases(
    private val db: AppDatabase,
    private val outbox: Outbox,
    private val clock: ServerClock,
    private val rates: DeviceRates,
    private val online: OnlineCommands,
) {
    /** FR-GOL-002: the nearest desired date first; an empty list is the welcome message. */
    fun observe(): Flow<List<GoalEntity>> = db.planning().observeGoals()

    /**
     * FR-GOL-003, BR-GOL-003, BR-GOL-009: saved, left and percentage. With linked accounts and pockets the amount saved
     * is the sum of what they hold at the latest rate; one without a known rate adds nothing yet. Null when the goal is gone.
     */
    suspend fun progress(goalId: String): GoalProgress? = guardedSuspend("goals.progress", null) {
        val goal = db.planning().goal(goalId) ?: return@guardedSuspend null
        val today = today()
        val linked = held(goalId).mapNotNull { (amount, currency) -> rates.rate(currency, goal.currency, today)?.let { LinkedBalance(amount, it.rate) } }
        Goals.progress(goal.targetMinor, Goals.savedMinor(linked, goal.manualSavedMinor))
    }

    /** What each linked account and pocket of the goal holds, and its currency. */
    private suspend fun held(goalId: String): List<Pair<Long, String>> =
        db.planning().goalAccounts(goalId).mapNotNull { db.ledger().account(it) }.map { it.balanceMinor to it.currency } +
            db.pockets().ofGoal(goalId).mapNotNull { db.pockets().pocket(it) }.mapNotNull { pocket -> db.ledger().account(pocket.accountId)?.let { pocket.amountMinor to it.currency } }

    /** BR-CUR-008: the currencies of what the goal holds that [progress] leaves out because they have no rate yet. */
    suspend fun withoutRate(goalId: String): List<String> = guardedSuspend("goals.rates", emptyList()) {
        val goal = db.planning().goal(goalId) ?: return@guardedSuspend emptyList()
        val today = today()
        held(goalId).filter { it.first != 0L }.map { it.second }.distinct().filter { rates.rate(it, goal.currency, today) == null }.sorted()
    }

    /** BR-GOL-003: the amount saved is typed only while no account nor pocket is linked. */
    suspend fun manualSavedEditable(goalId: String): Boolean = Goals.manualSavedEditable(db.planning().goalAccounts(goalId).size + db.pockets().ofGoal(goalId).size)

    /** BR-GOL-002: the user's own savings accounts that no other goal holds, offered when linking to [goalId]. */
    suspend fun linkableAccounts(goalId: String?): List<AccountEntity> {
        // DEC-195: a disabled account cannot be linked; one the goal had before closing stays, and is named.
        val linked = goalId?.let { db.planning().goalAccounts(it) }.orEmpty()
        val own = db.planning().accounts().filter { it.ownerId == null && (!it.disabled || it.id in linked) }
        val offered = Goals.linkableAccounts(own.map { candidate(it) }, goalId.orEmpty()).map { it.id }.toSet()
        return own.filter { it.id in offered }.sortedBy { it.nameKey }
    }

    /** BR-GOL-009: the pockets no other goal holds, nor its whole account, offered when linking to [goalId]. */
    suspend fun linkablePockets(goalId: String?): List<PocketOption> {
        val accounts = db.planning().accounts().associateBy { it.id }
        return db.pockets().all().mapNotNull { pocket -> accounts[pocket.accountId]?.let { PocketOption(pocket, it) } }
            .filter { Goals.checkPocketLink(candidate(it.pocket), goalId.orEmpty(), emptyList()) is RuleResult.Ok }
    }

    suspend fun create(input: GoalInput, id: String = UUID.randomUUID().toString()): RuleResult<String> =
        shared(id, input.accountIds) { save("CreateGoal", id, input, exists = false) }

    suspend fun update(id: String, input: GoalInput): RuleResult<String> = shared(id, input.accountIds) { save("UpdateGoal", id, input, exists = true) }

    suspend fun delete(id: String): RuleResult<String> = shared(id, emptyList()) { deleteLocal(id) }

    /**
     * FR-GOL-008, BR-SHR-007: what each member put into a shared goal: their transfers into its joint account
     * and incomes in it minus the outflows they recorded, with their name; someone who left keeps theirs, and a deleted user
     * has none. Empty for a goal that is not shared.
     */
    suspend fun contributions(goalId: String): List<GoalContribution> = guardedSuspend("goals.contributions", emptyList()) {
        val account = db.planning().jointAccountOf(goalId) ?: return@guardedSuspend emptyList()
        // The names of those who left come with their transactions; the members' and the user's own, from the device.
        val names = db.activity().authorsOf(account).associate { it.userId to it.name } +
            db.sharing().members("account", account).associate { it.userId to "${it.firstName} ${it.lastName}" } +
            listOfNotNull(db.profile().get()).associate { it.userId to "${it.firstName} ${it.lastName}" }
        MemberContributions(db).ofAccount(account).map { (userId, amount) -> GoalContribution(userId, names[userId], amount) }.sortedByDescending { it.amountMinor }
    }

    /**
     * BR-XCT-009, DEC-140: a goal on a joint account is a shared thing: its change is checked here, sent at
     * once and stored when the download brings it, never queued. A goal of the user alone is changed here.
     */
    private suspend fun shared(goalId: String, accounts: List<String>, change: suspend () -> RuleResult<String>): RuleResult<String> {
        val touched = accounts + db.planning().goalAccounts(goalId)
        // Inside a check ([dryRun]) the change only runs: nothing is sent before the user confirms.
        if (inOnlineWrite() || touched.none { db.sharing().isJoint(it) }) return change()
        return online.sendChange(OnlineCommands.COMMANDS, change).asResult()
    }

    /** FR-GOL-005: the linked accounts are released and not modified. */
    private suspend fun deleteLocal(id: String): RuleResult<String> = safely("goals.delete") {
        val time = clock.now()
        db.withTransaction {
            val goal = db.planning().goal(id) ?: return@withTransaction GONE
            (Goals.checkOwner(goal.ownerId == null) as? RuleResult.Rejected)?.let { return@withTransaction it }
            db.planning().unlinkAccounts(id)
            db.pockets().unlinkGoal(id)
            db.planning().deleteGoal(id)
            outbox.enqueue("DeleteGoal", id, buildJsonObject { put("id", id) }, time)
            RuleResult.ok(id)
        }
    }

    suspend fun checkCreate(input: GoalInput): RuleResult<String> = db.dryRun { save("CreateGoal", UUID.randomUUID().toString(), input, exists = false) }

    suspend fun checkUpdate(id: String, input: GoalInput): RuleResult<String> = db.dryRun { save("UpdateGoal", id, input, exists = true) }

    suspend fun checkDelete(id: String): RuleResult<String> = db.dryRun { deleteLocal(id) }

    /** BR-GOL-001, BR-GOL-002, BR-GOL-004. */
    private suspend fun save(type: String, id: String, input: GoalInput, exists: Boolean): RuleResult<String> = safely("goals.save") {
        val time = clock.now()
        db.withTransaction {
            if (exists) {
                val current = db.planning().goal(id) ?: return@withTransaction GONE
                // BR-GOL-006: a shared goal someone else owns is seen, never changed.
                (Goals.checkOwner(current.ownerId == null) as? RuleResult.Rejected)?.let { return@withTransaction it }
            }
            (Goals.checkDefinition(input.name, input.targetMinor, input.desiredDate, today(), input.manualSavedMinor, input.description) as? RuleResult.Rejected)
                ?.let { return@withTransaction it }
            val currency = input.currency.trim().uppercase()
            if (db.currencies().owned().none { it.code == currency }) return@withTransaction RuleResult.rejected(RULE, "currency")
            val color = when (val checked = Accounts.checkColor(input.color)) {
                is RuleResult.Ok -> checked.value
                is RuleResult.Rejected -> return@withTransaction RuleResult.rejected(RULE, "color")
            }
            if (input.icon.isBlank()) return@withTransaction RuleResult.rejected(RULE, "icon")
            val accounts = input.accountIds.distinct()
            // DEC-195: a closed account is not chosen; one it had before closing stays.
            (db.ledger().checkEnabled(*(accounts - db.planning().goalAccounts(id).toSet()).toTypedArray()) as? RuleResult.Rejected)?.let { return@withTransaction it }
            for (accountId in accounts) {
                val account = db.groups().ownAccount(accountId) ?: return@withTransaction GONE
                (Goals.checkLink(candidate(account), id) as? RuleResult.Rejected)?.let { return@withTransaction it }
                (Goals.checkAccountPockets(db.pockets().goalsOfAccount(accountId), id) as? RuleResult.Rejected)?.let { return@withTransaction it }
            }
            val pockets = input.pocketIds.distinct()
            for (pocketId in pockets) {
                val pocket = db.pockets().pocket(pocketId) ?: return@withTransaction GONE
                (Goals.checkPocketLink(candidate(pocket), id, accounts) as? RuleResult.Rejected)?.let { return@withTransaction it }
            }
            // BR-GOL-005: a goal on a joint account is that account's alone.
            (Goals.checkShared(accounts.size + pockets.size, accounts.count { db.sharing().isJoint(it) }) as? RuleResult.Rejected)?.let { return@withTransaction it }
            // BR-GOL-003: with linked accounts or pockets the amount saved is theirs; the typed one is not kept.
            val manual = if (Goals.manualSavedEditable(accounts.size + pockets.size)) input.manualSavedMinor else 0
            val description = input.description.orEmpty().trim().ifEmpty { null }
            db.planning().upsertGoal(GoalEntity(id, input.name.trim(), description, input.targetMinor, currency, manual, input.desiredDate.toString(), color, input.icon))
            db.planning().unlinkAccounts(id)
            db.planning().linkAccounts(accounts.map { GoalAccountEntity(id, it) })
            db.pockets().unlinkGoal(id)
            db.pockets().link(pockets.map { GoalPocketEntity(id, it) })
            outbox.enqueue(
                type, id,
                buildJsonObject {
                    put("id", id); put("name", input.name.trim()); put("description", description); put("targetMinor", input.targetMinor); put("currency", currency)
                    put("manualSavedMinor", manual); put("desiredDate", input.desiredDate.toString()); put("color", color); put("icon", input.icon)
                    putJsonArray("accountIds") { accounts.forEach { add(JsonPrimitive(it)) } }
                    putJsonArray("pocketIds") { pockets.forEach { add(JsonPrimitive(it)) } }
                },
                time,
            )
            RuleResult.ok(id)
        }
    }

    private suspend fun candidate(account: AccountEntity) = GoalAccount(account.id, AccountType.fromCode(account.type), db.planning().goalOf(account.id))

    private suspend fun candidate(pocket: PocketEntity) = GoalPocket(pocket.id, pocket.accountId, db.pockets().goalOf(pocket.id), db.planning().goalOf(pocket.accountId))

    private suspend fun today(): LocalDate = clock.now().let { it.instant.atZone(ZoneId.of(it.zone)).toLocalDate() }

    private companion object {
        const val RULE = "BR-GOL-001"
        val GONE = RuleResult.rejected("BR-XCT-008", "it no longer exists")
    }
}
