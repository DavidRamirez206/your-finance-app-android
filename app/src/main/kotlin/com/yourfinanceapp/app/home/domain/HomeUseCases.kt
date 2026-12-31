package com.yourfinanceapp.app.home.domain

import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.HomeLayoutEntity
import com.yourfinanceapp.app.core.db.OccurrenceEntity
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.app.core.safely
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.app.statistics.domain.StatisticsSource
import com.yourfinanceapp.app.statistics.domain.StatisticsUseCases
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.home.CardKind
import com.yourfinanceapp.rules.home.FixedCard
import com.yourfinanceapp.rules.home.HomeAccounts
import com.yourfinanceapp.rules.home.HomeLayout
import com.yourfinanceapp.rules.statistics.DebtToIncomeRatio
import com.yourfinanceapp.rules.statistics.Gauge
import com.yourfinanceapp.rules.statistics.KeyAmount
import com.yourfinanceapp.rules.time.PeriodOption
import androidx.room.withTransaction
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.LocalDate

/** The home as it is shown: the fixed cards, then the movable ones in order (FR-HOM-002). */
data class HomeView(val fixed: List<FixedCard>, val cards: List<CardKind>)

/** A card of the catalog and whether it is on the home (FR-HOM-004, BR-HOM-004). */
data class CatalogEntry(val kind: CardKind, val onHome: Boolean)

/**
 * The home (FR-HOM-002 to FR-HOM-014): its layout, stored in the profile and written through the outbox
 * (BR-HOM-006), and what each card shows, computed on the device like the statistics.
 */
class HomeUseCases(
    private val db: AppDatabase,
    private val outbox: Outbox,
    private val clock: ServerClock,
    private val source: StatisticsSource,
    private val statistics: StatisticsUseCases,
) {
    private suspend fun stored(): HomeLayoutEntity =
        db.home().get() ?: HomeLayoutEntity(cards = HomeLayout.DEFAULT.joinToString(",") { it.code })

    private fun split(text: String): List<String> = text.split(',').filter { it.isNotEmpty() }

    private suspend fun cards(): List<CardKind> = split(stored().cards).mapNotNull(CardKind::fromCode)

    private suspend fun periods(): Map<CardKind, PeriodOption> = split(stored().periods).mapNotNull { pair ->
        val (card, period) = pair.split('=', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
        val kind = CardKind.fromCode(card) ?: return@mapNotNull null
        kind to (PeriodOption.entries.firstOrNull { it.code == period } ?: return@mapNotNull null)
    }.toMap()

    /** FR-HOM-002, FR-HOM-003: gauges, accounts, then the movable cards. */
    suspend fun view(): HomeView = HomeView(HomeLayout.FIXED, cards())

    /** FR-HOM-004: every card of the catalog, marked when it is on the home. */
    suspend fun catalog(): List<CatalogEntry> = cards().let { on -> CardKind.entries.map { CatalogEntry(it, it in on) } }

    /** FR-HOM-004: the card goes last; one already on the home is refused (BR-HOM-004). */
    suspend fun add(kind: CardKind): RuleResult<List<CardKind>> = safely("home.add") {
        when (val added = HomeLayout.add(cards(), kind)) {
            is RuleResult.Rejected -> added
            is RuleResult.Ok -> saveCards(added.value)
        }
    }

    /** FR-HOM-005: after the user confirmed (BR-XCT-010). */
    suspend fun remove(kind: CardKind): RuleResult<List<CardKind>> = safely("home.remove") { saveCards(HomeLayout.remove(cards(), kind)) }

    /**
     * FR-HOM-006: [kind] moves to [index] among the movable cards. The latest transactions are fixed (DEC-185) and
     * still in the stored order: they do not count as a place, or moving a card past them would change nothing.
     */
    suspend fun move(kind: CardKind, index: Int): RuleResult<List<CardKind>> = safely("home.move") {
        val stored = cards()
        val fixed = stored.indexOf(CardKind.LATEST_TRANSACTIONS)
        if (fixed < 0 || kind == CardKind.LATEST_TRANSACTIONS) saveCards(HomeLayout.move(stored, kind, index))
        else saveCards(HomeLayout.move(stored - CardKind.LATEST_TRANSACTIONS, kind, index).toMutableList().apply { add(fixed, CardKind.LATEST_TRANSACTIONS) })
    }

    private suspend fun saveCards(cards: List<CardKind>): RuleResult<List<CardKind>> {
        val time = clock.now()
        db.withTransaction {
            db.home().upsert(stored().copy(cards = cards.joinToString(",") { it.code }))
            outbox.enqueue("SetHomeCards", ENTITY, buildJsonObject { putJsonArray("cards") { cards.forEach { add(it.code) } } }, time)
        }
        return RuleResult.ok(cards)
    }

    /** FR-HOM-012, FR-STA-023: the period the card shows, the same on the home and in statistics (DEC-153). */
    suspend fun period(kind: CardKind): PeriodOption? = HomeLayout.periodOf(kind, periods())

    suspend fun setPeriod(kind: CardKind, period: PeriodOption): RuleResult<PeriodOption> = safely("home.period") {
        when (val checked = HomeLayout.checkPeriod(kind, period)) {
            is RuleResult.Rejected -> checked
            is RuleResult.Ok -> {
                val time = clock.now()
                val chosen = periods() + (kind to period)
                db.withTransaction {
                    db.home().upsert(stored().copy(periods = chosen.entries.joinToString(",") { "${it.key.code}=${it.value.code}" }))
                    outbox.enqueue("SetCardPeriod", ENTITY, buildJsonObject { put("card", kind.code); put("period", period.code) }, time)
                }
                checked
            }
        }
    }

    /** The user's own accounts, newest first (BR-HOM-001). */
    private suspend fun ownNewestFirst(): List<AccountEntity> =
        db.ledger().observeAccountsOnce().filter { it.ownerId == null && !it.disabled }.sortedWith(compareByDescending<AccountEntity> { it.createdAt ?: Long.MIN_VALUE }.thenBy { it.nameKey })

    /** FR-HOM-007, BR-HOM-001: 1 to 3 accounts; the newest ones until the user chooses; none without accounts. */
    suspend fun shownAccounts(): List<AccountEntity> {
        val own = ownNewestFirst()
        val ids = HomeAccounts.shown(split(stored().accounts), own.map { it.id })
        return ids.mapNotNull { id -> own.firstOrNull { it.id == id } }
    }

    /** FR-HOM-008: a fourth account is refused (A1). */
    suspend fun selectAccount(id: String): RuleResult<List<String>> = safely("home.select") {
        when (val chosen = HomeAccounts.select(shownAccounts().map { it.id }, id)) {
            is RuleResult.Rejected -> chosen
            is RuleResult.Ok -> saveAccounts(chosen.value)
        }
    }

    /** FR-HOM-008: the last account stays (A2). */
    suspend fun deselectAccount(id: String): RuleResult<List<String>> = safely("home.deselect") {
        when (val chosen = HomeAccounts.deselect(shownAccounts().map { it.id }, id)) {
            is RuleResult.Rejected -> chosen
            is RuleResult.Ok -> saveAccounts(chosen.value)
        }
    }

    private suspend fun saveAccounts(ids: List<String>): RuleResult<List<String>> {
        val time = clock.now()
        db.withTransaction {
            db.home().upsert(stored().copy(accounts = ids.joinToString(",")))
            outbox.enqueue("SetHomeAccounts", ENTITY, buildJsonObject { putJsonArray("accountIds") { ids.forEach { add(it) } } }, time)
        }
        return RuleResult.ok(ids)
    }

    /** FR-HOM-009: expenses of the card's period by top-level category, as in statistics. */
    suspend fun spendingBreakdown(): List<KeyAmount> = statistics.expensesByCategory(period(CardKind.SPENDING_BREAKDOWN)!!)

    /** FR-HOM-010, BR-HOM-003: the 5 newest transactions that are not deleted. */
    suspend fun latestTransactions(): List<TransactionEntity> = db.home().latest(LATEST)

    /** FR-HOM-011: pending occurrences to the end of the card's period, the overdue ones first (BR-STA-019). */
    suspend fun upcomingPlannedPayments(): List<OccurrenceEntity> {
        val window = HomeLayout.upcoming(period(CardKind.UPCOMING_PLANNED_PAYMENTS)!!, source.today(), source.calculator())
        return db.plans().pendingBetween(LocalDate.ofEpochDay(0).toString(), window.end.toString())
    }

    /** Today by the time the app records with: what is due before it is overdue. */
    suspend fun today(): LocalDate = source.today()

    /** FR-STA-017 on the home: the same ratio as the payables gauge (DEC-154). */
    suspend fun debtToIncome(): DebtToIncomeRatio = statistics.debtToIncome()

    /** FR-HOM-014: the seven gauges (BR-STA-014). */
    suspend fun gauges(): List<Gauge> = statistics.gauges()

    companion object {
        /** The outbox entity of every home change, so a download does not overwrite one still waiting. */
        const val ENTITY = "home"
        const val LATEST = 5
    }
}
