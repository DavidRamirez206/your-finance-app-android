package com.yourfinanceapp.app.transactions.domain

import kotlinx.coroutines.flow.distinctUntilChanged
import com.yourfinanceapp.rules.settings.MonthStart
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.DatedEntry
import com.yourfinanceapp.app.core.db.OccurrenceEntity
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.core.db.SearchSql
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.rules.ledger.History
import com.yourfinanceapp.rules.ledger.HistoryPeriod
import com.yourfinanceapp.rules.ledger.KindFilter
import com.yourfinanceapp.rules.ledger.Transactions
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.text.Search
import com.yourfinanceapp.rules.time.PeriodCalculator
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map

/** Every filter of the history, combined with "and" (FR-TRX-022). */
data class HistoryFilters(
    /** DEC-196: the history opens on the current month. */
    val period: HistoryPeriod = HistoryPeriod.Calendar(com.yourfinanceapp.rules.time.CalendarUnit.MONTH, 0),
    /** Empty: every account (FR-TRX-020). */
    val accountIds: Set<String> = emptySet(),
    val kind: KindFilter = KindFilter.NONE,
    /** Empty: every category. A transaction without category (transfers, debt movements) matches none. */
    val categoryIds: Set<String> = emptySet(),
    val query: String = "",
    val showRunningBalance: Boolean = false,
    val showPlannedPayments: Boolean = false,
)

/** One line of the history. */
sealed interface HistoryItem {
    /** [runningBalanceMinor] is set when the option is on (BR-TRX-017). */
    data class Recorded(val transaction: TransactionEntity, val runningBalanceMinor: Long? = null) : HistoryItem

    /** A pending occurrence shown apart: it changes no balance (FR-TRX-016). */
    data class Planned(val occurrence: OccurrenceEntity, val payment: PlannedPaymentEntity) : HistoryItem
}

/**
 * The transaction history (FR-TRX-013 to FR-TRX-022), read from the device database: newest first, ties
 * by recording order (BR-TRX-025), deleted ones left out (BR-TRX-013). The search looks for every
 * fragment of the query (BR-XCT-012) in the note, the category and its parent, the accounts, the
 * counterparty and the tags (BR-TRX-018).
 */
class TransactionHistory(
    private val db: AppDatabase,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val today: () -> LocalDate = { LocalDate.now(zone()) },
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(state: HistoryFilterState): Flow<List<HistoryItem>> = state.filters.flatMapLatest { observe(it) }

    /** Calendar months start on the user's month start day, read again when it changes (BR-SET-004). */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(filters: HistoryFilters): Flow<List<HistoryItem>> =
        db.preferences().observe().map { it?.monthStartDay ?: MonthStart.DEFAULT }.distinctUntilChanged()
            .flatMapLatest { day -> observe(filters, day) }

    private fun observe(filters: HistoryFilters, monthStartDay: Int): Flow<List<HistoryItem>> {
        val zone = zone()
        val today = today()
        val period = History.period(filters.period, today, PeriodCalculator(monthStartDay))
        val conditions = mutableListOf("not t.deleted")
        val args = mutableListOf<Any>()
        if (period != null) {
            conditions += "t.happenedAt >= ? and t.happenedAt < ?"
            args += period.start.atStartOfDay(zone).toInstant().toEpochMilli()
            args += period.end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        }
        if (filters.accountIds.isNotEmpty()) {
            val marks = filters.accountIds.joinToString(",") { "?" }
            conditions += "t.accountId in ($marks) or t.sourceAccountId in ($marks) or t.destinationAccountId in ($marks)"
            repeat(3) { args.addAll(filters.accountIds) }
        }
        when (filters.kind) {
            KindFilter.NONE -> Unit
            KindFilter.NO_TRANSFERS -> conditions += "t.type <> 'transfer'"
            KindFilter.FROM_PLANNED_PAYMENTS -> conditions += "t.origin = 'planned_payment'"
        }
        if (filters.categoryIds.isNotEmpty()) {
            conditions += "t.categoryId in (${filters.categoryIds.joinToString(",") { "?" }})"
            args.addAll(filters.categoryIds)
        }
        val query = SearchSql.query(
            select = """
                select t.* from `transaction` t
                left join category c on c.id = t.categoryId
                left join category p on p.id = c.parentId
                left join account a on a.id = t.accountId
                left join account s on s.id = t.sourceAccountId
                left join account d on d.id = t.destinationAccountId
                left join counterparty cp on cp.id = t.counterpartyId
            """.trimIndent(),
            query = filters.query,
            fields = FIELDS,
            extra = conditions.joinToString(") and (", "(", ")"),
            extraArgs = args,
            orderBy = "t.happenedAt desc, t.recordedAt desc, t.recordSeq desc, t.id desc",
        )
        return db.ledger().observeHistoryQuery(query).map { rows ->
            val balances = mutableMapOf<String, Map<String, Long>>()
            val recorded = rows.map { transaction ->
                HistoryItem.Recorded(transaction, if (filters.showRunningBalance) runningBalance(transaction, filters.accountIds, balances) else null)
            }
            if (!filters.showPlannedPayments) return@map recorded
            val planned = planned(filters, period?.start ?: today, period?.end ?: today.plusDays(PLANNED_DAYS))
            // Placed by due date among the transactions, newest first.
            (recorded.map { it to it.transaction.happenedAt } + planned.map { it to LocalDate.parse(it.occurrence.dueDate).atStartOfDay(zone).toInstant().toEpochMilli() })
                .sortedByDescending { it.second }
                .map { it.first }
        }
    }

    /** BR-TRX-017: the balance of the shown account right after the transaction; [balances] keeps those of the accounts already read. */
    private suspend fun runningBalance(transaction: TransactionEntity, filteredAccounts: Set<String>, balances: MutableMap<String, Map<String, Long>>): Long? {
        val account = History.balanceAccount(transaction.accountId, transaction.sourceAccountId, transaction.destinationAccountId, filteredAccounts)
        if (account == null) return null
        return balances.getOrPut(account) { balancesOf(account) }[transaction.id]
    }

    /** What the account held after each of its movements in the order they happened (BR-TRX-030), back from what it holds now. */
    private suspend fun balancesOf(account: String): Map<String, Long> {
        var balance = db.ledger().account(account)?.balanceMinor ?: return emptyMap()
        return db.ledger().datedEntries(account).sortedWith(compareByDescending(DatedEntry::happenedAt).thenByDescending(DatedEntry::sequence))
            .associate { entry -> (entry.transactionId to balance).also { balance -= entry.deltaMinor } }
    }

    /** FR-TRX-016: pending occurrences due from [from] to [to], under the same filters. */
    private suspend fun planned(filters: HistoryFilters, from: LocalDate, to: LocalDate): List<HistoryItem.Planned> =
        db.plans().pendingBetween(from.toString(), to.toString()).mapNotNull { occurrence ->
            val payment = db.plans().payment(occurrence.plannedPaymentId) ?: return@mapNotNull null
            val type = TransactionType.fromCode(payment.type)
            val shown = (filters.accountIds.isEmpty() || payment.accountId in filters.accountIds || payment.destinationAccountId in filters.accountIds) &&
                History.kindMatches(filters.kind, type, com.yourfinanceapp.rules.ledger.TransactionOrigin.PLANNED_PAYMENT) &&
                (filters.categoryIds.isEmpty() || payment.categoryId in filters.categoryIds) &&
                Search.matches(filters.query, listOf(payment.name, payment.description))
            if (shown) HistoryItem.Planned(occurrence, payment) else null
        }

    /** BR-TRX-003, FR-TRX-011, FR-TRX-020: accounts to choose, by name, searched; for [type] only those that accept it. */
    fun observeAccounts(query: String, type: TransactionType? = null): Flow<List<AccountEntity>> =
        db.ledger().observeAccountQuery(SearchSql.query("select * from account", query, listOf(SearchSql.like("nameKey")), orderBy = "nameKey"))
            .map { accounts ->
                if (type == null || type == TransactionType.TRANSFER) accounts
                else accounts.filter { Transactions.accepts(com.yourfinanceapp.rules.ledger.AccountType.fromCode(it.type), type) }
            }

    private companion object {
        /** FR-TRX-016: without a period filter, the next 30 days. */
        const val PLANNED_DAYS = 30L

        val FIELDS = listOf(
            SearchSql.like("t.noteKey"), SearchSql.like("c.nameKey"), SearchSql.like("p.nameKey"),
            SearchSql.like("a.nameKey"), SearchSql.like("s.nameKey"), SearchSql.like("d.nameKey"),
            SearchSql.like("cp.firstNameKey"), SearchSql.like("cp.lastNameKey"),
            "exists (select 1 from transaction_tag tt join tag g on g.id = tt.tagId where tt.transactionId = t.id and g.nameKey like ? escape '\\')",
        )
    }
}
