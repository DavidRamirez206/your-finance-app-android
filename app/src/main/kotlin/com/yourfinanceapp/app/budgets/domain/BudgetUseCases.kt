package com.yourfinanceapp.app.budgets.domain

import androidx.room.withTransaction
import com.yourfinanceapp.app.core.db.checkEnabled
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.BudgetEntity
import com.yourfinanceapp.app.core.db.BudgetScopeEntity
import com.yourfinanceapp.app.core.dryRun
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.safely
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.notifications.domain.BudgetStanding
import com.yourfinanceapp.app.statistics.domain.StatisticsSource
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.budget.BudgetListItem
import com.yourfinanceapp.rules.budget.BudgetPeriod
import com.yourfinanceapp.rules.budget.BudgetProgress
import com.yourfinanceapp.rules.budget.BudgetProjection
import com.yourfinanceapp.rules.budget.BudgetScope
import com.yourfinanceapp.rules.budget.BudgetTransaction
import com.yourfinanceapp.rules.budget.Budgets
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** A budget as the user typed it, with its scope (FR-BUD-001, BR-BUD-003). */
data class BudgetInput(
    val name: String,
    val description: String? = null,
    val period: BudgetPeriod,
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val amountMinor: Long,
    val currency: String,
    val categoryIds: List<String> = emptyList(),
    val accountIds: List<String> = emptyList(),
    val tagIds: List<String> = emptyList(),
    val tendencyAlert: Boolean = false,
    val exceededAlert: Boolean = false,
)

/**
 * A budget with where it stands in its current period, which starts on [periodStart] (FR-BUD-003, BR-BUD-006).
 * [kept]: the last period that ended without being exceeded, to share as an achievement (DEC-211); null otherwise.
 */
class BudgetStatus(val budget: BudgetEntity, val progress: BudgetProgress, val projection: BudgetProjection, val kept: KeptPeriod? = null, val periodStart: LocalDate? = null)

/** DEC-211: a budget period that ended without being exceeded. */
data class KeptPeriod(val start: LocalDate, val end: LocalDate, val spentMinor: Long)

/**
 * Budgets on the device (FR-BUD-001 to FR-BUD-005), offline: each change is written here and queued; the
 * server sends the alerts and the phone also raises them by itself (FR-BUD-006, FR-BUD-007, ADR-0044). Progress is computed here from the user's own
 * transactions (BR-ACC-023). Each change has a check that writes nothing, run before asking to confirm.
 */
class BudgetUseCases(
    private val db: AppDatabase,
    private val outbox: Outbox,
    private val clock: ServerClock,
    private val rates: DeviceRates,
    private val source: StatisticsSource,
) {
    fun observe(): Flow<List<BudgetEntity>> = db.planning().observeBudgets()

    /** BR-BUD-002: exactly these periods are offered. */
    val periods: List<BudgetPeriod> = BudgetPeriod.entries

    /**
     * FR-BUD-002, FR-BUD-003: every budget with its progress, exceeded ones first and finished one-time
     * budgets last; an empty list is the welcome message.
     */
    suspend fun list(): List<BudgetStatus> = guardedSuspend("budgets.list", emptyList()) {
        val today = source.today()
        val own = source.ownTransactions()
        val statuses = db.planning().budgets().mapNotNull { status(it.id, own) }
        val order = Budgets.listOrder(
            statuses.map { BudgetListItem(it.budget.id, it.budget.name, it.progress.amountMinor, it.progress.spentMinor, it.budget.endDate?.let(LocalDate::parse)?.isBefore(today) == true) },
        ).map { it.id }
        statuses.sortedBy { order.indexOf(it.budget.id) }
    }

    /**
     * FR-BUD-003: spent, left and percentage of the budget's current period, and its projection. Only the
     * user's own expenses that match the scope count, in the budget's currency at the rate of each
     * expense's date (BR-BUD-003 to BR-BUD-005); one without a known rate does not count yet.
     */
    suspend fun status(budgetId: String): BudgetStatus? = status(budgetId, null)

    /** FR-BUD-006, FR-BUD-007: where the budgets with an alert on stand, for the phone to tell it (ADR-0044). */
    suspend fun alerted(): List<BudgetStanding> {
        val watched = db.planning().budgets().filter { it.tendencyAlert || it.exceededAlert }
        if (watched.isEmpty()) return emptyList()
        val own = source.ownTransactions()
        return watched.mapNotNull { status(it.id, own) }.map {
            BudgetStanding(
                it.budget.id, it.budget.name, it.periodStart!!, atRisk = it.projection.atRisk, exceeded = it.progress.spentMinor > it.progress.amountMinor,
                tendencyAlert = it.budget.tendencyAlert, exceededAlert = it.budget.exceededAlert,
            )
        }
    }

    /** [own]: the user's transactions, when they were already read for several budgets. */
    private suspend fun status(budgetId: String, own: List<com.yourfinanceapp.app.statistics.domain.OwnTransaction>?): BudgetStatus? = guardedSuspend("budgets.status", null) {
        val budget = db.planning().budget(budgetId) ?: return@guardedSuspend null
        val today = source.today()
        val period = Budgets.currentPeriod(
            BudgetPeriod.fromCode(budget.period), today, source.monthStartDay(), budget.startDate?.let(LocalDate::parse), budget.endDate?.let(LocalDate::parse),
        )
        val scope = BudgetScope(
            db.planning().scope(budgetId, CATEGORY).toSet(), db.planning().scope(budgetId, ACCOUNT).toSet(), db.planning().scope(budgetId, TAG).toSet(),
        )
        val counted = (own ?: source.ownTransactions()).mapNotNull { t ->
            val rate = rates.rate(t.currency, budget.currency, t.date)?.rate ?: return@mapNotNull null
            BudgetTransaction(
                t.type, t.origin, deleted = false, accountExcludedFromStatistics = t.accountExcluded, date = t.date, amountMinor = t.amountMinor,
                rateToBudgetCurrency = rate, categoryId = t.categoryId, parentCategoryId = t.topCategoryId, accountId = t.accountId, tagIds = t.tagIds,
            )
        }
        val spent = Budgets.spentMinor(scope, period, counted)
        // DEC-211: the period just ended (the previous one, or a one-time budget already finished), when it was kept;
        // a period without any spending in the scope, or that ended before the budget existed, is not an achievement.
        val created = budget.createdAt?.let { source.dayOf(it) }
        val ended = if (period.end.isBefore(today)) period
            else if (BudgetPeriod.fromCode(budget.period) == BudgetPeriod.ONE_TIME) null
            else Budgets.currentPeriod(BudgetPeriod.fromCode(budget.period), period.start.minusDays(1), source.monthStartDay())
        val kept = ended?.takeIf { created == null || !created.isAfter(it.end) }?.let { p -> Budgets.spentMinor(scope, p, counted).takeIf { it in 1..budget.amountMinor }?.let { KeptPeriod(p.start, p.end, it) } }
        BudgetStatus(budget, Budgets.progress(budget.amountMinor, spent), Budgets.projection(budget.amountMinor, spent, period, today), kept, period.start)
    }

    /** BR-BUD-003: the categories, accounts and tags a budget counts, to fill its form again. */
    suspend fun scopeOf(budgetId: String): BudgetScope =
        BudgetScope(db.planning().scope(budgetId, CATEGORY).toSet(), db.planning().scope(budgetId, ACCOUNT).toSet(), db.planning().scope(budgetId, TAG).toSet())

    suspend fun create(input: BudgetInput, id: String = UUID.randomUUID().toString()): RuleResult<String> = save("CreateBudget", id, input, exists = false)

    suspend fun update(id: String, input: BudgetInput): RuleResult<String> = save("UpdateBudget", id, input, exists = true)

    suspend fun delete(id: String): RuleResult<String> = safely("budgets.delete") {
        val time = clock.now()
        db.withTransaction {
            db.planning().budget(id) ?: return@withTransaction GONE
            db.planning().clearScope(id)
            db.planning().deleteBudget(id)
            outbox.enqueue("DeleteBudget", id, buildJsonObject { put("id", id) }, time)
            RuleResult.ok(id)
        }
    }

    suspend fun checkCreate(input: BudgetInput): RuleResult<String> = db.dryRun { create(input) }

    suspend fun checkUpdate(id: String, input: BudgetInput): RuleResult<String> = db.dryRun { update(id, input) }

    suspend fun checkDelete(id: String): RuleResult<String> = db.dryRun { delete(id) }

    /** BR-BUD-001 to BR-BUD-003. */
    private suspend fun save(type: String, id: String, input: BudgetInput, exists: Boolean): RuleResult<String> = safely("budgets.save") {
        val time = clock.now()
        db.withTransaction {
            val before = db.planning().budget(id)
            if (exists && before == null) return@withTransaction GONE
            (Budgets.checkDefinition(input.name, input.amountMinor, input.period, input.startDate, input.endDate, input.description) as? RuleResult.Rejected)
                ?.let { return@withTransaction it }
            val currency = input.currency.trim().uppercase()
            if (db.currencies().owned().none { it.code == currency }) return@withTransaction RuleResult.rejected("BR-BUD-001", "currency")
            val categories = input.categoryIds.distinct()
            val accounts = input.accountIds.distinct()
            val tags = input.tagIds.distinct()
            val known = categories.all { db.ledger().category(it) != null } && accounts.all { db.ledger().account(it) != null } && db.ledger().tagsFound(tags) == tags.size
            if (!known) return@withTransaction GONE
            // DEC-195: a closed account is not chosen; one it had before closing stays.
            (db.ledger().checkEnabled(*(accounts - db.planning().scope(id, ACCOUNT).toSet()).toTypedArray()) as? RuleResult.Rejected)?.let { return@withTransaction it }
            val dates = input.period == BudgetPeriod.ONE_TIME
            val description = input.description.orEmpty().trim().ifEmpty { null }
            val start = input.startDate?.toString().takeIf { dates }
            val end = input.endDate?.toString().takeIf { dates }
            db.planning().upsertBudget(BudgetEntity(id, input.name.trim(), description, input.period.code, start, end, input.amountMinor, currency, input.tendencyAlert, input.exceededAlert,
                createdAt = if (before == null) time.instant.toEpochMilli() else before.createdAt))
            db.planning().clearScope(id)
            db.planning().addScope(
                categories.map { BudgetScopeEntity(id, CATEGORY, it) } + accounts.map { BudgetScopeEntity(id, ACCOUNT, it) } + tags.map { BudgetScopeEntity(id, TAG, it) },
            )
            outbox.enqueue(
                type, id,
                buildJsonObject {
                    put("id", id); put("name", input.name.trim()); put("description", description); put("period", input.period.code)
                    put("startDate", start); put("endDate", end); put("amountMinor", input.amountMinor); put("currency", currency)
                    putJsonArray("categoryIds") { categories.forEach { add(JsonPrimitive(it)) } }
                    putJsonArray("accountIds") { accounts.forEach { add(JsonPrimitive(it)) } }
                    putJsonArray("tagIds") { tags.forEach { add(JsonPrimitive(it)) } }
                    put("tendencyAlert", input.tendencyAlert); put("exceededAlert", input.exceededAlert)
                },
                time,
            )
            RuleResult.ok(id)
        }
    }

    private companion object {
        const val CATEGORY = "category"
        const val ACCOUNT = "account"
        const val TAG = "tag"
        val GONE = RuleResult.rejected("BR-XCT-008", "it no longer exists")
    }
}
