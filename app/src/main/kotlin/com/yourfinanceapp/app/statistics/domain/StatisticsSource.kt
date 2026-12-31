package com.yourfinanceapp.app.statistics.domain

import com.yourfinanceapp.rules.statistics.CardDay
import com.yourfinanceapp.rules.statistics.CashMove
import com.yourfinanceapp.rules.statistics.CashStatements
import com.yourfinanceapp.rules.currency.Conversion
import com.yourfinanceapp.rules.money.Money
import com.yourfinanceapp.rules.debt.DebtAction
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.statistics.DebtHistory
import com.yourfinanceapp.rules.statistics.DebtDelta
import com.yourfinanceapp.rules.statistics.CreditLimits
import com.yourfinanceapp.rules.statistics.LimitChange
import com.yourfinanceapp.rules.statistics.DebtPayment
import com.yourfinanceapp.app.accounts.domain.CardBooks
import com.yourfinanceapp.app.core.Reading.Key.once
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.pocketedByAccount
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.rules.group.SharedExpenses
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.TransactionOrigin
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.statistics.Nature
import com.yourfinanceapp.rules.statistics.OccurrenceState
import com.yourfinanceapp.rules.statistics.PlannedOccurrence
import com.yourfinanceapp.rules.statistics.StatAccount
import com.yourfinanceapp.rules.statistics.StatTransaction
import com.yourfinanceapp.rules.time.Period
import com.yourfinanceapp.rules.time.PeriodCalculator
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One of the user's own transactions with what budgets and statistics need of it. */
class OwnTransaction(
    val id: String,
    val type: TransactionType,
    val origin: TransactionOrigin,
    val date: LocalDate,
    val amountMinor: Long,
    val grossAmountMinor: Long?,
    val currency: String,
    val storedLocalRate: String?,
    val accountId: String?,
    val accountExcluded: Boolean,
    val categoryId: String?,
    val topCategoryId: String?,
    val nature: Nature,
    val tagIds: Set<String>,
    val counterpartyId: String? = null,
    /** Recorded in a credit card, loan or mortgage account. */
    val onCredit: Boolean = false,
    /** Bought with a credit card in more than one installment. */
    val inInstallments: Boolean = false,
)

/** The everyday money (BR-STA-016) at the start and at the end of a period, and all that moved it, in the local currency. */
class EverydayMoney(val openingMinor: Long, val addedMinor: Long, val closingMinor: Long, val moves: List<CashMove>)

/** What has to be paid until a day (BR-STA-018), in the local currency; [cardsMinor] of it is asked for by the credit cards and is no planned payment. */
class DuePayments(val totalMinor: Long, val cardsMinor: Long)

/** The user's debts still outstanding, in the local currency. */
class DebtTotals(val lentMinor: Long, val overdueLentMinor: Long, val borrowedMinor: Long)

/**
 * What statistics and budgets read from the device database (STA, BUD), with or without a connection.
 * Only the user's own transactions count (BR-ACC-023): what other members recorded in a joint account is
 * in the account's history and balance, never in the user's spending, cash flow or budgets. Amounts in
 * another currency use the rate of their date (BR-CUR-005); what has no rate yet is left out. What several figures of one
 * reading ask for is read once.
 */
class StatisticsSource(private val db: AppDatabase, private val rates: DeviceRates, private val clock: ServerClock) {
    private companion object {
        /** The default category of loan interest (BR-STA-007). */
        const val LOANS_INTEREST = "financial_expenses_loans_interest"
    }

    suspend fun today(): LocalDate = clock.now().let { it.instant.atZone(ZoneId.of(it.zone)).toLocalDate() }

    private suspend fun zone(): ZoneId = ZoneId.of(clock.now().zone)

    /** The day of [millis] where the user is. */
    suspend fun dayOf(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(zone()).toLocalDate()

    /** BR-SET-006: months start on the user's month start day. */
    suspend fun monthStartDay(): Int = db.preferences().get()?.monthStartDay ?: 1

    suspend fun calculator(): PeriodCalculator = PeriodCalculator(monthStartDay())

    suspend fun localCurrency(): String? = once("local") { db.currencies().local()?.code }

    // What most figures start from, whatever they tell and whatever the days they look at.

    private suspend fun accountRows() = once("account rows") { db.planning().accounts() }

    private suspend fun categories(): Map<String, CategoryEntity> = once("category rows") { db.ledger().categories().associateBy { it.id } }

    private suspend fun debtRows() = once("debt rows") { db.planning().debts() }

    /** What a transaction moved in an account and its day, for the balance of any past day. */
    private class DayMove(val transactionId: String, val day: LocalDate, val deltaMinor: Long)

    private suspend fun movesOf(accountId: String): List<DayMove> = once("moves" to accountId) {
        val zone = zone()
        db.ledger().datedEntries(accountId).map { DayMove(it.transactionId, Instant.ofEpochMilli(it.happenedAt).atZone(zone).toLocalDate(), it.deltaMinor) }
    }

    /** BR-STA-017: the limit of small expenses the user chose; null while it is the suggested one or was chosen in another local currency. */
    suspend fun smallExpenseLimit(): Long? = db.preferences().get()?.let { p -> p.smallExpenseMinor?.takeIf { p.smallExpenseCurrency == localCurrency() } }

    /**
     * BR-ACC-023, BR-GRP-006: the user's own transactions. Of an expense shared with others only their part counts, and
     * their part of an expense somebody else paid is an expense of theirs too, on credit until they pay it back.
     */
    suspend fun ownTransactions(): List<OwnTransaction> = once("own") { readOwnTransactions() }

    private suspend fun readOwnTransactions(): List<OwnTransaction> {
        val zone = zone()
        val accounts = accountRows().associateBy { it.id }
        val categories = categories()
        val tags = db.planning().transactionTags().groupBy({ it.transactionId }, { it.tagId })
        val debts = debtRows()
        val owed = othersParts(debts)
        val mine = db.planning().ownTransactions().filter { !it.deleted && !TransactionOrigin.fromCode(it.origin).givesBack }.mapNotNull { row ->
            // BR-TRX-031: what came back of an expense was not spent, on the day of the expense.
            val spent = SharedExpenses.ownPart(row.amountMinor, (owed[row.id] ?: 0) + row.refundedMinor)
            if (spent == 0L && (row.id in owed || row.refundedMinor > 0)) return@mapNotNull null
            val category = categories[row.categoryId]
            val top = category?.parentId?.let(categories::get) ?: category
            OwnTransaction(
                id = row.id, type = TransactionType.fromCode(row.type), origin = TransactionOrigin.fromCode(row.origin),
                date = Instant.ofEpochMilli(row.happenedAt).atZone(zone).toLocalDate(), amountMinor = spent, grossAmountMinor = row.grossAmountMinor,
                currency = row.currency, storedLocalRate = row.localRate, accountId = row.accountId,
                accountExcluded = accounts[row.accountId]?.excludedFromStatistics == true, categoryId = row.categoryId, topCategoryId = top?.id,
                nature = nature(category, top), tagIds = tags[row.id].orEmpty().toSet(), counterpartyId = row.counterpartyId,
                onCredit = accounts[row.accountId]?.let { AccountType.fromCode(it.type).isDebt } == true, inInstallments = row.installments > 1,
            )
        }
        return mine + debts.filter { it.sharedAt != null && (it.sharedMinor ?: 0) > 0 }.map { part ->
            val category = categories[part.sharedCategoryId]
            val top = category?.parentId?.let(categories::get) ?: category
            OwnTransaction(
                id = part.id, type = TransactionType.EXPENSE, origin = TransactionOrigin.MANUAL, date = Instant.ofEpochMilli(part.sharedAt!!).atZone(zone).toLocalDate(),
                amountMinor = part.sharedMinor!!, grossAmountMinor = null, currency = part.currency, storedLocalRate = null, accountId = part.accountId,
                accountExcluded = accounts[part.accountId]?.excludedFromStatistics == true, categoryId = part.sharedCategoryId, topCategoryId = top?.id,
                nature = nature(category, top), tagIds = emptySet(), counterpartyId = part.counterpartyId, onCredit = true,
            )
        }
    }

    /** BR-GRP-006: what others owe of each of the user's expenses. */
    private fun othersParts(debts: List<com.yourfinanceapp.app.core.db.DebtEntity>): Map<String, Long> =
        debts.filter { it.sharedTransactionId != null }.groupBy({ it.sharedTransactionId!! }, { it.sharedMinor ?: 0 }).mapValues { it.value.sum() }

    /** BR-CAT-003: a subcategory without a nature of its own takes its category's. */
    private fun nature(category: CategoryEntity?, top: CategoryEntity?): Nature {
        val own = category?.nature?.let(Nature::fromCode)?.takeIf { it != Nature.NONE }
        return Nature.resolve(own, top?.nature?.let(Nature::fromCode) ?: Nature.NONE)
    }

    /** The user's own transactions in the local currency, for the statistics rules. */
    suspend fun transactions(): List<StatTransaction> = once("transactions") { readTransactions() }

    private suspend fun readTransactions(): List<StatTransaction> {
        val local = localCurrency() ?: return emptyList()
        return ownTransactions().mapNotNull { own ->
            val rate = own.storedLocalRate?.let(::BigDecimal) ?: rates.rate(own.currency, local, own.date)?.rate ?: return@mapNotNull null
            StatTransaction(
                own.id, own.type, own.origin, deleted = false, accountExcluded = own.accountExcluded, date = own.date, amountMinor = own.amountMinor,
                rateToLocal = rate, grossAmountMinor = own.grossAmountMinor, categoryId = own.categoryId, topCategoryId = own.topCategoryId, nature = own.nature,
                tagIds = own.tagIds, counterpartyId = own.counterpartyId, onCredit = own.onCredit, inInstallments = own.inInstallments,
            )
        }
    }

    /**
     * FR-STA-025, BR-STA-016: the balances of the everyday accounts, included in statistics, at the end of the day before
     * [period] and at its last day, each at the rate of its day (BR-CUR-006), and what every transaction of the period added
     * to them or took from them. An account created in the period adds what it had then. An account without a rate at
     * those days is left out whole.
     */
    suspend fun everydayMoney(period: Period): EverydayMoney = once("everyday" to period) { readEverydayMoney(period) }

    private suspend fun readEverydayMoney(period: Period): EverydayMoney {
        val local = localCurrency() ?: return EverydayMoney(0, 0, 0, emptyList())
        val zone = zone()
        fun dayOf(millis: Long) = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
        val before = period.start.minusDays(1)
        val accounts = accountRows().associateBy { it.id }
        val everyday = accounts.values.filter { !it.excludedFromStatistics && CashStatements.isEveryday(AccountType.fromCode(it.type)) }.associateBy { it.id }
        val rows = db.planning().transactionsSince(period.start.atStartOfDay(zone).toInstant().toEpochMilli()).associateBy { it.id }
        val categories = categories()
        val owed = othersParts(debtRows())
        val debts = debtRows().associate { it.id to DebtKind.fromCode(it.kind) }
        var opening = BigDecimal.ZERO
        var added = BigDecimal.ZERO
        var closing = BigDecimal.ZERO
        val moves = mutableListOf<CashMove>()
        for (account in everyday.values) {
            val created = account.createdAt?.let(::dayOf)
            if (created?.isAfter(period.end) == true) continue
            val isNew = created?.isAfter(before) == true
            val first = rates.rateOfDay(account.currency, local, if (isNew) created!! else before)?.rate ?: continue
            val last = rates.rateOfDay(account.currency, local, period.end)?.rate ?: continue
            val (inside, after) = movesOf(account.id).filter { it.day.isAfter(before) }.partition { !it.day.isAfter(period.end) }
            val atEnd = account.balanceMinor - after.sumOf { it.deltaMinor }
            val atStart = Conversion.convertExact(atEnd - inside.sumOf { it.deltaMinor }, first)
            if (isNew) added += atStart else opening += atStart
            closing += Conversion.convertExact(atEnd, last)
            inside.flatMapTo(moves) { entry ->
                val day = entry.day
                val row = rows[entry.transactionId]
                val category = categories[row?.categoryId]
                val stored = row?.localRate?.takeIf { row.currency == account.currency }?.let(::BigDecimal)
                val otherId = if (row?.sourceAccountId == account.id) row.destinationAccountId else row?.sourceAccountId
                val move = CashMove(
                    day, entry.deltaMinor, row?.let { TransactionType.fromCode(it.type) } ?: TransactionType.EXPENSE,
                    stored ?: rates.rateOfDay(account.currency, local, day)?.rate ?: last,
                    row?.let { TransactionOrigin.fromCode(it.origin) } ?: TransactionOrigin.MANUAL,
                    // An income keeps the category chosen; an expense counts under its top-level one, as in the other cards.
                    categoryId = if (row?.type == TransactionType.EXPENSE.code || row != null && TransactionOrigin.fromCode(row.origin).givesBack) category?.parentId ?: category?.id else category?.id,
                    debt = debts[row?.originRef],
                    // An account the user no longer sees is just another account.
                    other = if (otherId in everyday) null else accounts[otherId]?.let { AccountType.fromCode(it.type) } ?: AccountType.GENERAL,
                    byOthers = row == null || row.recordedBy != null,
                )
                CashStatements.shared(move, owed[entry.transactionId] ?: 0)
            }
        }
        return EverydayMoney(Money.toMinor(opening), Money.toMinor(added), Money.toMinor(closing), moves)
    }

    /**
     * The accounts that count in the user's balances: their own and the joint ones they are in, whose
     * balance counts in every member's total (BR-ACC-023), at the latest rate. Accounts a group only shows
     * are never here (FR-GRP-004).
     */
    suspend fun accounts(): List<StatAccount> = once("accounts") { readAccounts() }

    private suspend fun readAccounts(): List<StatAccount> {
        val local = localCurrency() ?: return emptyList()
        val today = today()
        val inPockets = db.pockets().pocketedByAccount()
        return accountRows().mapNotNull { account ->
            val rate = rates.rate(account.currency, local, today)?.rate ?: return@mapNotNull null
            StatAccount(
                account.id, AccountType.fromCode(account.type), account.currency, account.balanceMinor, rate, account.excludedFromStatistics, account.creditLimitMinor,
                pocketedMinor = inPockets[account.id] ?: 0,
            )
        }
    }

    /** BR-CUR-008: the currencies of the money that [accounts] leaves out because they have no rate yet. */
    suspend fun withoutRate(): List<String> {
        val local = localCurrency() ?: return emptyList()
        val today = today()
        return accountRows().filter { it.balanceMinor != 0L && !it.excludedFromStatistics }.map { it.currency }.distinct().filter { rates.rate(it, local, today) == null }.sorted()
    }

    /**
     * FR-STA-004: the same accounts as [accounts] as they stood at the end of [day]: today's balance less
     * what was recorded after that day, at that day's rate (BR-CUR-006). An account created after that
     * day is not there yet.
     */
    suspend fun accountsAt(day: LocalDate): List<StatAccount> = once("accounts" to day) { readAccountsAt(day) }

    private suspend fun readAccountsAt(day: LocalDate): List<StatAccount> {
        val local = localCurrency() ?: return emptyList()
        val zone = zone()
        return accountRows().mapNotNull { account ->
            if (account.createdAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }?.isAfter(day) == true) return@mapNotNull null
            val rate = rates.rateOfDay(account.currency, local, day)?.rate ?: return@mapNotNull null
            val later = movesOf(account.id).sumOf { if (it.day.isAfter(day)) it.deltaMinor else 0L }
            StatAccount(account.id, AccountType.fromCode(account.type), account.currency, account.balanceMinor - later, rate, account.excludedFromStatistics, account.creditLimitMinor)
        }
    }

    /** BR-STA-001: the planned payments and installments of the accounts included in statistics. */
    private suspend fun plannedPayments(): Map<String, PlannedPaymentEntity> = once("planned") { readPlannedPayments() }

    private suspend fun readPlannedPayments(): Map<String, PlannedPaymentEntity> {
        val excluded = accountRows().filter { it.excludedFromStatistics }.map { it.id }.toSet()
        return db.planning().plannedPayments().filter { it.accountId !in excluded }.associateBy { it.id }
    }

    /** The occurrences of the user's planned payments and installments, in the local currency. */
    suspend fun occurrences(): List<PlannedOccurrence> = once("occurrences") { readOccurrences() }

    private suspend fun readOccurrences(): List<PlannedOccurrence> {
        val local = localCurrency() ?: return emptyList()
        val today = today()
        val payments = plannedPayments()
        val categories = categories()
        return db.planning().occurrences().mapNotNull { occurrence ->
            // BR-PLN-019: a planned transfer is neither an income nor an expense.
            val payment = payments[occurrence.plannedPaymentId]?.takeIf { it.type != TransactionType.TRANSFER.code } ?: return@mapNotNull null
            val rate = rates.rate(payment.currency, local, today)?.rate ?: return@mapNotNull null
            val category = categories[payment.categoryId]
            PlannedOccurrence(
                occurrence.id, TransactionType.fromCode(payment.type), OccurrenceState.fromCode(occurrence.state), LocalDate.parse(occurrence.dueDate), occurrence.amountMinor(payment), rate,
                category?.parentId ?: category?.id,
            )
        }
    }

    /**
     * BR-STA-018: what has to be paid until [day], in the local currency: the planned payments, overdue ones included, and
     * what the credit cards ask for (BR-ACC-038), with their installments and their handling fee. What is planned to be
     * charged to a card is paid with its statement; in a card without its days, nobody knows when, so it counts on its date.
     */
    suspend fun duePayments(day: LocalDate): DuePayments {
        val local = localCurrency() ?: return DuePayments(0, 0)
        val now = clock.now()
        val zone = ZoneId.of(now.zone)
        val today = now.instant.atZone(zone).toLocalDate()
        val payments = plannedPayments()
        val cards = accountRows().filter { it.type == AccountType.CREDIT_CARD.code && !it.excludedFromStatistics }.associateBy { it.id }
        var planned = 0L
        // Of the cards, what the user already sees among the planned payments.
        val listed = mutableMapOf<String, Long>()
        for (occurrence in db.plans().pendingBetween(LocalDate.ofEpochDay(0).toString(), day.toString())) {
            val payment = payments[occurrence.plannedPaymentId]?.takeIf { it.type == TransactionType.EXPENSE.code } ?: continue
            val amount = rates.propose(occurrence.amountMinor(payment), payment.currency, local, today) ?: continue
            val card = cards[payment.accountId]
            val paidOn = card?.cycle?.let { it.paymentOf(it.cutOf(maxOf(today, LocalDate.parse(occurrence.dueDate)))) }
            when {
                card != null && (payment.installmentPlanId != null || payment.cardId == card.id) -> listed.merge(card.id, amount, Long::plus)
                paidOn == null || paidOn <= day -> planned += amount
            }
        }
        val books = CardBooks(db)
        var asked = 0L
        var besides = 0L
        for (card in cards.values) {
            val amount = rates.propose(books.of(card, today, zone)?.asksUntil(day) ?: 0, card.currency, local, today) ?: continue
            asked += amount
            besides += maxOf(0, amount - (listed[card.id] ?: 0))
        }
        return DuePayments(planned + asked, besides)
    }

    /**
     * BR-STA-007: recurring debt payments in the local currency: the installments (principal plus interest)
     * of credit card, loan and mortgage plans, and recurring planned payments in "Loans, interest". A skipped
     * occurrence is not a payment.
     */
    suspend fun debtPayments(): List<DebtPayment> {
        val local = localCurrency() ?: return emptyList()
        val today = today()
        val payments = plannedPayments()
        val categories = categories()
        return db.planning().occurrences().mapNotNull { occurrence ->
            val payment = payments[occurrence.plannedPaymentId] ?: return@mapNotNull null
            val loanInterest = payment.frequency == "recurring" && categories[payment.categoryId]?.defaultKey == LOANS_INTEREST
            if (occurrence.state == "skipped" || (payment.installmentPlanId == null && !loanInterest)) return@mapNotNull null
            val converted = rates.propose(occurrence.amountMinor(payment), payment.currency, local, today) ?: return@mapNotNull null
            DebtPayment(payment.installmentPlanId ?: payment.id, LocalDate.parse(occurrence.dueDate), converted, recurring = true)
        }
    }

    /** The name of each group of [debtPayments]: the planned payment, or the installment plan's first one. */
    suspend fun debtPaymentNames(): Map<String, String> =
        db.planning().plannedPayments().flatMap { listOfNotNull(it.id to it.name, it.installmentPlanId?.let { plan -> plan to it.name }) }.toMap()

    /**
     * BR-STA-009, DEC-164: what each credit card owed at the end of each day of [days], with the limit in
     * force at the end of that day; days before the card's first recorded limit use its current limit.
     */
    suspend fun cardDays(days: List<LocalDate>): Map<com.yourfinanceapp.app.core.db.AccountEntity, List<CardDay>> {
        val zone = zone()
        fun dayOf(millis: Long) = java.time.Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
        return accountRows().filter { it.type == AccountType.CREDIT_CARD.code && !it.excludedFromStatistics && (it.creditLimitMinor ?: 0) > 0 }.associate { card ->
            val entries = movesOf(card.id)
            val limits = db.creditLimits().of(card.id).map { LimitChange(java.time.Instant.ofEpochMilli(it.effectiveAt), it.limitMinor) }
            val created = card.createdAt?.let(::dayOf)
            card to days.filter { created == null || !it.isBefore(created) }.map { day ->
                CardDay(-(card.balanceMinor - entries.sumOf { if (it.day.isAfter(day)) it.deltaMinor else 0L }), CreditLimits.limitOn(day, zone, limits, card.creditLimitMinor!!))
            }
        }
    }

    /**
     * BR-STA-015, DEC-165: the debts with people, linked ones included, as they stood at the end of [day], in
     * the local currency at that day's rate (BR-CUR-006); a debt without that rate is left out.
     */
    suspend fun debtsAt(day: LocalDate): DebtTotals = once("debts" to day) { readDebtsAt(day) }

    private suspend fun readDebtsAt(day: LocalDate): DebtTotals {
        val local = localCurrency() ?: return DebtTotals(0, 0, 0)
        val zone = zone()
        var lent = 0L
        var borrowed = 0L
        for (debt in debtRows()) {
            val outstanding = DebtHistory.outstandingAt(day, zone, java.time.Instant.ofEpochMilli(debt.createdAt), debt.outstandingMinor, changes(debt.id))
            if (outstanding == 0L) continue
            val rate = rates.rateOfDay(debt.currency, local, day)?.rate ?: continue
            val amount = Conversion.convert(outstanding, rate)
            if (debt.kind == "lent") lent += amount else borrowed += amount
        }
        return DebtTotals(lent, 0, borrowed)
    }

    /** What was added to a debt and paid of it, and when, for what was left of it any past day. */
    private suspend fun changes(debtId: String): List<DebtDelta> = once("changes" to debtId) {
        db.debts().records(debtId).map { record ->
            // A movement counts from the time of its transaction, the one the user saw it happen.
            val at = db.ledger().transaction(record.transactionId)?.happenedAt ?: record.createdAt
            DebtDelta(java.time.Instant.ofEpochMilli(at), if (record.action == DebtAction.REPAY.code) -record.amountMinor else record.amountMinor)
        } + db.links().linkOf(debtId)?.let { link ->
            db.links().acceptedAdjustments(link.id).mapNotNull { e -> e.amountMinor?.let { DebtDelta(java.time.Instant.ofEpochMilli(e.decidedAt ?: e.createdAt), it) } }
        }.orEmpty()
    }

    /** Debts with people still outstanding (BR-STA-007); a lent debt past its due date is overdue. */
    suspend fun debts(): DebtTotals = once("debts") { readDebts() }

    private suspend fun readDebts(): DebtTotals {
        val local = localCurrency() ?: return DebtTotals(0, 0, 0)
        val today = today()
        var lent = 0L
        var overdue = 0L
        var borrowed = 0L
        for (debt in debtRows()) {
            val amount = rates.propose(debt.outstandingMinor, debt.currency, local, today) ?: continue
            if (debt.kind == "lent") {
                lent += amount
                if (debt.dueDate != null && LocalDate.parse(debt.dueDate).isBefore(today)) overdue += amount
            } else {
                borrowed += amount
            }
        }
        return DebtTotals(lent, overdue, borrowed)
    }
}
