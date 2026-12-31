package com.yourfinanceapp.app.transactions

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.categories.domain.CategoryLabels
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.OccurrenceEntity
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.app.core.db.insertTransaction
import com.yourfinanceapp.app.core.db.updateTransaction
import com.yourfinanceapp.app.core.db.upsertTransaction
import com.yourfinanceapp.app.core.db.upsert
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.transactions.domain.HistoryFilterState
import com.yourfinanceapp.app.transactions.domain.HistoryFilters
import com.yourfinanceapp.app.transactions.domain.HistoryItem
import com.yourfinanceapp.app.transactions.domain.TransactionHistory
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.HistoryPeriod
import com.yourfinanceapp.rules.ledger.KindFilter
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.RollingPreset
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.time.CalendarUnit
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The transaction history on the device (FR-TRX-013 to FR-TRX-024). */
class HistoryTest : DatabaseTest() {
    private val zone = ZoneId.of("America/Bogota")
    private val history by lazy { TransactionHistory(db, { zone }, { deviceNow.atZone(zone).toLocalDate() }) }
    private val names = mapOf("food_drinks_groceries" to "Groceries", "food_drinks_restaurant" to "Restaurant, fast food", "income_salary" to "Salary, invoices")

    /** 10:00 in Bogota on [day]. */
    private fun at(day: String) {
        deviceNow = LocalDate.parse(day).atTime(10, 0).atZone(zone).toInstant()
    }

    private fun expense(account: String, amount: Long = 1_000_000, note: String? = null, category: String = groceries, counterparty: String? = null, tags: List<String> = emptyList()): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = account, categoryId = category, note = note, paymentMethod = PaymentMethod.CASH, counterpartyId = counterparty, tagIds = tags)))
    }

    private fun income(account: String, amount: Long, note: String? = null): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.INCOME, amountMinor = amount, accountId = account, categoryId = salary, note = note, paymentMethod = PaymentMethod.CASH)))
    }

    private fun transfer(source: String, destination: String, amount: Long): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = amount, sourceAccountId = source, destinationAccountId = destination, paymentMethod = PaymentMethod.BANK_TRANSFER)))
    }

    private fun listed(filters: HistoryFilters = HistoryFilters(period = com.yourfinanceapp.rules.ledger.HistoryPeriod.All)): List<HistoryItem> = runBlocking { history.observe(filters).first() }

    private fun ids(filters: HistoryFilters = HistoryFilters(period = com.yourfinanceapp.rules.ledger.HistoryPeriod.All)): List<String> = listed(filters).map {
        when (it) {
            is HistoryItem.Recorded -> it.transaction.id
            is HistoryItem.Planned -> it.payment.name
        }
    }

    private fun labels() = runBlocking { CategoryLabels(db) { names[it] }.refresh() }

    @Test
    fun `AC-TRX-013-01 newest first`() {
        val wallet = account("Wallet", balance = 50_000_000)
        val nine = expense(wallet)
        later(3 * 3600)
        val noon = expense(wallet)
        later(6 * 3600)
        val six = expense(wallet)
        assertEquals(listOf(six, noon, nine), ids())
    }

    @Test
    fun `AC-TRX-013-02 same time ordered by recording`() = runBlocking {
        val wallet = account("Wallet", balance = 50_000_000)
        fun row(id: String) = TransactionEntity(id = id, type = "expense", amountMinor = 1, currency = "COP", accountId = wallet, categoryId = groceries, paymentMethod = "cash", recordedAt = deviceNow.toEpochMilli() + 60_000, recordedZone = "America/Bogota")
        db.ledger().insertTransaction(row("A"))
        db.ledger().insertTransaction(row("B"))
        assertEquals(listOf("B", "A"), ids().take(2))
    }

    @Test
    fun `AC-TRX-013-03 deleted not listed`() = runBlocking {
        val wallet = account("Wallet", balance = 50_000_000)
        val expense = expense(wallet)
        later()
        ok(transactions.delete(expense))
        assertTrue(expense !in ids())
    }

    @Test
    fun `AC-TRX-014-01 fragments across fields`() {
        val wallet = account("Wallet", balance = 50_000_000)
        val airport = tag("Airport")
        val first = expense(wallet, note = "taxi", tags = listOf(airport))
        expense(wallet, note = "taxi")
        expense(wallet, note = "coffee")
        assertEquals(listOf(first), ids(HistoryFilters(period = com.yourfinanceapp.rules.ledger.HistoryPeriod.All, query = "air taxi")))
        assertEquals(listOf(first), ids(HistoryFilters(period = com.yourfinanceapp.rules.ledger.HistoryPeriod.All, query = "taxi  AIR")))
    }

    @Test
    fun `AC-TRX-014-02 history order kept`() {
        val wallet = account("Wallet", balance = 50_000_000)
        val older = expense(wallet, note = "taxi airport")
        val newer = expense(wallet, note = "taxi")
        assertEquals(listOf(newer, older), ids(HistoryFilters(period = com.yourfinanceapp.rules.ledger.HistoryPeriod.All, query = "taxi")))
    }

    @Test
    fun `AC-TRX-014-03 fields searched`() = runBlocking {
        labels()
        val wallet = account("Wallet", balance = 50_000_000)
        db.counterparties().upsert(CounterpartyEntity("cp-ana", "Ana", "Pérez"))
        val expense = expense(wallet, counterparty = "cp-ana", tags = listOf(tag("Family")))
        for (query in listOf("family", "groceries", "ana", "wallet", "pérez fam")) assertEquals(listOf(expense), ids(HistoryFilters(period = com.yourfinanceapp.rules.ledger.HistoryPeriod.All, query = query)), query)
        // A fragment found nowhere: nothing.
        assertEquals(emptyList(), ids(HistoryFilters(period = com.yourfinanceapp.rules.ledger.HistoryPeriod.All, query = "ana zz")))
    }

    @Test
    fun `AC-TRX-007-01 payee on an expense`() = runBlocking {
        val wallet = account("Wallet", balance = 50_000_000)
        db.counterparties().upsert(CounterpartyEntity("cp-ana", "Ana", "Pérez"))
        val expense = expense(wallet, counterparty = "cp-ana")
        expense(wallet)
        assertEquals(listOf(expense), ids(HistoryFilters(period = com.yourfinanceapp.rules.ledger.HistoryPeriod.All, query = "Ana")))
    }

    @Test
    fun `AC-TRX-014-04 search within filters`() {
        val wallet = account("Wallet", balance = 50_000_000)
        val checking = account("Checking", type = AccountType.CHECKING, balance = 50_000_000)
        val inWallet = expense(wallet, note = "taxi")
        expense(checking, note = "taxi")
        expense(wallet, note = "lunch")
        assertEquals(listOf(inWallet), ids(HistoryFilters(period = com.yourfinanceapp.rules.ledger.HistoryPeriod.All, accountIds = setOf(wallet), query = "taxi")))
    }

    @Test
    fun `AC-TRX-015-01 running balance`() {
        val wallet = account("Wallet", balance = 10_000_000)
        expense(wallet, amount = 3_000_000)
        income(wallet, 5_000_000)
        val balances = listed(HistoryFilters(period = com.yourfinanceapp.rules.ledger.HistoryPeriod.All, showRunningBalance = true)).filterIsInstance<HistoryItem.Recorded>().map { it.runningBalanceMinor }
        assertEquals(listOf<Long?>(12_000_000, 7_000_000), balances)
        // Off: no balance.
        assertEquals(listOf<Long?>(null, null), listed().filterIsInstance<HistoryItem.Recorded>().map { it.runningBalanceMinor })
    }

    @Test
    fun `AC-TRX-015-02 transfer without account filter`() {
        val checking = account("Checking", type = AccountType.CHECKING, balance = 50_000_000)
        val savings = account("Savings", type = AccountType.SAVINGS)
        transfer(checking, savings, 20_000_000)
        assertEquals(30_000_000L, assertIs<HistoryItem.Recorded>(listed(HistoryFilters(period = com.yourfinanceapp.rules.ledger.HistoryPeriod.All, showRunningBalance = true)).first()).runningBalanceMinor)
    }

    @Test
    fun `AC-TRX-015-03 transfer filtered by destination`() {
        val checking = account("Checking", type = AccountType.CHECKING, balance = 50_000_000)
        val savings = account("Savings", type = AccountType.SAVINGS)
        transfer(checking, savings, 20_000_000)
        val item = assertIs<HistoryItem.Recorded>(listed(HistoryFilters(period = com.yourfinanceapp.rules.ledger.HistoryPeriod.All, accountIds = setOf(savings), showRunningBalance = true)).first())
        assertEquals(20_000_000L, item.runningBalanceMinor)
    }

    @Test
    fun `AC-TRX-016-01 planned occurrence shown apart`() = runBlocking {
        val wallet = account("Wallet", balance = 50_000_000)
        db.plans().upsertPayment(PlannedPaymentEntity(id = "pp-rent", type = "expense", name = "Rent", categoryId = groceries, accountId = wallet, amountMinor = 150_000_000, currency = "COP", paymentMethod = "cash", paymentDate = "2026-03-15"))
        db.plans().upsertOccurrence(OccurrenceEntity(id = "oc-rent", plannedPaymentId = "pp-rent", dueDate = "2026-03-15"))
        val expense = expense(wallet)
        assertEquals(listOf(expense), ids())
        assertEquals(listOf("Rent", expense), ids(HistoryFilters(period = com.yourfinanceapp.rules.ledger.HistoryPeriod.All, showPlannedPayments = true)))
        assertEquals(49_000_000L, balance(wallet))
    }

    @Test
    fun `AC-TRX-016-02 an installment shown with its own amount`() = runBlocking {
        val wallet = account("Wallet", balance = 50_000_000)
        val plan = PlannedPaymentEntity(id = "pp-tv", type = "expense", name = "TV", categoryId = groceries, accountId = wallet, amountMinor = 12_400_000, currency = "COP", paymentMethod = "cash", paymentDate = "2026-03-15", installmentPlanId = "plan")
        db.plans().upsertPayment(plan)
        db.plans().upsertOccurrence(OccurrenceEntity("oc-1", "pp-tv", "2026-03-15", principalMinor = 10_000_000, interestMinor = 2_400_000))
        db.plans().upsertOccurrence(OccurrenceEntity("oc-2", "pp-tv", "2026-03-25", principalMinor = 10_000_000, interestMinor = 2_200_000, insuranceMinor = 100_000))
        val shown = listed(HistoryFilters(period = com.yourfinanceapp.rules.ledger.HistoryPeriod.All, showPlannedPayments = true)).filterIsInstance<HistoryItem.Planned>()
        assertEquals(setOf(12_400_000L, 12_300_000L), shown.map { it.occurrence.amountMinor(it.payment) }.toSet())
    }

    @Test
    fun `AC-TRX-017-01 last 7 days`() {
        val wallet = account("Wallet", balance = 50_000_000)
        at("2026-03-03")
        val old = expense(wallet)
        at("2026-03-04")
        val recent = expense(wallet)
        at("2026-03-10")
        assertEquals(listOf(recent), ids(HistoryFilters(period = HistoryPeriod.Rolling(RollingPreset.DAYS_7))))
        assertTrue(old in ids())
    }

    @Test
    fun `AC-TRX-019-01 both dates included`() {
        at("2026-02-28")
        val wallet = account("Wallet", balance = 50_000_000)
        at("2026-03-01")
        val first = expense(wallet)
        deviceNow = LocalDate.parse("2026-03-05").atTime(23, 50).atZone(zone).toInstant()
        val last = expense(wallet)
        at("2026-03-06")
        expense(wallet)
        assertEquals(listOf(last, first), ids(HistoryFilters(period = HistoryPeriod.Custom(LocalDate.parse("2026-03-01"), LocalDate.parse("2026-03-05")))))
    }

    @Test
    fun `AC-TRX-020-01 selected accounts only`() {
        val wallet = account("Wallet", balance = 50_000_000)
        val checking = account("Checking", type = AccountType.CHECKING, balance = 50_000_000)
        val savings = account("Savings", type = AccountType.SAVINGS, balance = 50_000_000)
        val a = expense(wallet)
        expense(checking)
        val c = expense(savings)
        assertEquals(listOf(c, a), ids(HistoryFilters(period = com.yourfinanceapp.rules.ledger.HistoryPeriod.All, accountIds = setOf(wallet, savings))))
    }

    @Test
    fun `AC-TRX-020-02 transfers of a selected account`() {
        val checking = account("Checking", type = AccountType.CHECKING, balance = 50_000_000)
        val savings = account("Savings", type = AccountType.SAVINGS)
        val moved = transfer(checking, savings, 20_000_000)
        assertEquals(listOf(moved), ids(HistoryFilters(period = com.yourfinanceapp.rules.ledger.HistoryPeriod.All, accountIds = setOf(savings))))
    }

    @Test
    fun `AC-TRX-020-03 search accounts`() = runBlocking {
        account("Bank savings", type = AccountType.SAVINGS)
        account("Wallet")
        assertEquals(listOf("Wallet"), history.observeAccounts("wal").first().map { it.name })
    }

    @Test
    fun `AC-TRX-011-02 search`() = runBlocking {
        account("Bank savings", type = AccountType.SAVINGS)
        account("Wallet")
        assertEquals(listOf("Bank savings"), history.observeAccounts("bank", TransactionType.INCOME).first().map { it.name })
    }

    @Test
    fun `AC-TRX-011-01 filter by type`() = runBlocking {
        account("Wallet")
        visa()
        ok(accounts.create(AccountInput(name = "Mortgage", description = "Mortgage", type = AccountType.MORTGAGE, currency = "COP", color = "#2E7D32", interestRate = BigDecimal("12.00"), rateType = RateType.EA, termMonths = 240)))
        assertEquals(listOf("Mortgage", "Wallet"), history.observeAccounts("", TransactionType.INCOME).first().map { it.name })
    }

    @Test
    fun `AC-TRX-021-01 no transfers`() {
        val checking = account("Checking", type = AccountType.CHECKING, balance = 50_000_000)
        val savings = account("Savings", type = AccountType.SAVINGS)
        val earned = income(checking, 1_000_000)
        val spent = expense(checking)
        transfer(checking, savings, 1_000_000)
        assertEquals(listOf(spent, earned), ids(HistoryFilters(period = com.yourfinanceapp.rules.ledger.HistoryPeriod.All, kind = KindFilter.NO_TRANSFERS)))
    }

    @Test
    fun `AC-TRX-021-02 from planned payments`() = runBlocking {
        val wallet = account("Wallet", balance = 50_000_000)
        expense(wallet)
        later()
        val rent = TransactionEntity(id = "trx-rent", type = "expense", amountMinor = 1, currency = "COP", accountId = wallet, categoryId = groceries, paymentMethod = "cash", origin = "planned_payment", recordedAt = deviceNow.toEpochMilli(), recordedZone = "America/Bogota")
        db.ledger().insertTransaction(rent)
        assertEquals(listOf("trx-rent"), ids(HistoryFilters(period = com.yourfinanceapp.rules.ledger.HistoryPeriod.All, kind = KindFilter.FROM_PLANNED_PAYMENTS)))
    }

    @Test
    fun `AC-TRX-022-01 all filters combined`() {
        at("2026-02-27")
        val wallet = account("Wallet", balance = 50_000_000)
        val checking = account("Checking", type = AccountType.CHECKING, balance = 50_000_000)
        expense(wallet)
        at("2026-03-02")
        val walletExpense = expense(wallet)
        transfer(wallet, checking, 1_000_000)
        expense(checking)
        at("2026-03-10")
        val filters = HistoryFilters(period = HistoryPeriod.Calendar(CalendarUnit.MONTH), accountIds = setOf(wallet), kind = KindFilter.NO_TRANSFERS)
        assertEquals(listOf(walletExpense), ids(filters))
    }

    @Test
    fun `AC-TRX-022-02 immediate`() = runBlocking {
        val wallet = account("Wallet", balance = 50_000_000)
        val checking = account("Checking", type = AccountType.CHECKING, balance = 50_000_000)
        val a = expense(wallet)
        val b = expense(checking)
        val state = HistoryFilterState()
        assertEquals(listOf(b, a), (history.observe(state).first()).map { (it as HistoryItem.Recorded).transaction.id })
        state.update { it.copy(accountIds = setOf(wallet)) }
        assertEquals(listOf(a), (history.observe(state).first()).map { (it as HistoryItem.Recorded).transaction.id })
    }

    @Test
    fun `AC-TRX-023-01 kept between visits`() {
        val state = HistoryFilterState()
        state.update { it.copy(period = HistoryPeriod.Rolling(RollingPreset.DAYS_30), kind = KindFilter.NO_TRANSFERS) }
        // Leaving the history and coming back reads the same state.
        assertEquals(HistoryPeriod.Rolling(RollingPreset.DAYS_30), state.filters.value.period)
        assertEquals(KindFilter.NO_TRANSFERS, state.filters.value.kind)
    }

    @Test
    fun `AC-TRX-023-02 reset on app start`() {
        HistoryFilterState().update { it.copy(period = HistoryPeriod.Rolling(RollingPreset.DAYS_30)) }
        // A new process creates a new state.
        // A new process creates a new state, on the current month (DEC-196).
        assertEquals(HistoryFilters(), HistoryFilterState().filters.value)
    }

    @Test
    fun `AC-TRX-023-03 AC-ACC-008-03 account detail filter cleared`() {
        val state = HistoryFilterState()
        state.update { it.copy(kind = KindFilter.NO_TRANSFERS) }
        state.openFromAccountDetail("wallet")
        assertEquals(setOf("wallet"), state.filters.value.accountIds)
        state.returnToAccountDetail()
        assertEquals(emptySet(), state.filters.value.accountIds)
        assertEquals(KindFilter.NO_TRANSFERS, state.filters.value.kind)
    }

    @Test
    fun `AC-NOT-011-05 the summary of a week opens its transactions, and the filters the user had come back`() {
        val state = HistoryFilterState()
        state.update { it.copy(kind = KindFilter.NO_TRANSFERS, query = "rent") }
        val before = state.filters.value
        val wednesday = LocalDate.parse("2026-03-11")
        state.openWeek(LocalDate.parse("2026-03-02"), wednesday)
        assertEquals(HistoryFilters(period = HistoryPeriod.Calendar(CalendarUnit.WEEK, -1)), state.filters.value)
        // Opened the week after, it is still that week; what is chosen meanwhile is not kept.
        state.openWeek(LocalDate.parse("2026-03-02"), wednesday.plusWeeks(1))
        assertEquals(HistoryPeriod.Calendar(CalendarUnit.WEEK, -2), state.filters.value.period)
        state.update { it.copy(kind = KindFilter.FROM_PLANNED_PAYMENTS) }
        state.leaveWeek()
        assertEquals(before, state.filters.value)
        // Nothing to bring back twice, nor of the account that was here before.
        state.leaveWeek()
        assertEquals(before, state.filters.value)
        state.openWeek(LocalDate.parse("2026-03-02"), wednesday)
        state.reset()
        state.leaveWeek()
        assertEquals(HistoryFilters(), state.filters.value)
    }

    @Test
    fun `AC-TRX-024-01 latest transaction offers everything`() = runBlocking {
        val wallet = account("Wallet", balance = 50_000_000)
        val expense = expense(wallet)
        val actions = transactions.actions(expense)
        assertEquals(listOf(true, true, true), listOf(actions.fullEdit, actions.reclassify, actions.delete))
    }

    @Test
    fun `AC-TRX-024-02 older transaction limited`() = runBlocking {
        val wallet = account("Wallet", balance = 50_000_000)
        val expense = expense(wallet)
        income(wallet, 1_000_000)
        val actions = transactions.actions(expense)
        assertEquals(listOf(false, true, false), listOf(actions.fullEdit, actions.reclassify, actions.delete))
    }

    @Test
    fun `BR-TRX-025 order survives the download of the same rows`() = runBlocking {
        val wallet = account("Wallet", balance = 50_000_000)
        val first = expense(wallet)
        val second = expense(wallet)
        val stored = db.ledger().transaction(first)!!
        // The server sends the older one again, at the very same time as the newer one.
        db.ledger().upsertTransaction(stored.copy(recordedAt = db.ledger().transaction(second)!!.recordedAt))
        assertEquals(listOf(second, first), ids())
        assertTrue(Instant.ofEpochMilli(db.ledger().transaction(first)!!.recordedAt) == Instant.ofEpochMilli(db.ledger().transaction(second)!!.recordedAt))
    }

    @Test
    fun `BR-TRX-025 movements put on the same earlier day follow the order they were recorded in, whichever arrived first`() = runBlocking {
        val wallet = account("Wallet", balance = 50_000_000)
        val day = java.time.LocalDate.ofInstant(deviceNow, java.time.ZoneId.of("America/Bogota")).minusDays(2)
        val made = List(3) { later(); ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 1_000, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH, occurredOn = day))) }
        // The first one reaches this phone last, as when another phone recorded it.
        val first = db.ledger().transaction(made[0])!!
        db.ledger().updateTransactionRow(first.copy(recordSeq = 99))
        assertEquals(made.reversed(), ids())
    }

    @Test
    fun `BR-TRX-025 movements of the same instant follow the order of their account on every phone`() = runBlocking {
        val wallet = account("Wallet", balance = 50_000_000)
        // An installment and its interest: one action, one instant, one after the other in the account.
        val principal = expense(wallet); val interest = expense(wallet)
        db.ledger().updateTransaction(db.ledger().transaction(principal)!!.copy(recordedAt = db.ledger().transaction(interest)!!.recordedAt))
        assertEquals(listOf(interest, principal), ids())
        // Another phone received the interest first, because the principal was classified later.
        db.ledger().updateTransactionRow(db.ledger().transaction(principal)!!.copy(recordSeq = 99))
        assertEquals(listOf(principal, interest), ids())
        db.ledger().orderSameInstant()
        assertEquals(listOf(interest, principal), ids())
    }

    @Test
    fun `AC-TRX-010-06 a movement of another day takes its place in the history, with the balance of that day`() = runBlocking {
        val all = com.yourfinanceapp.rules.ledger.HistoryPeriod.All
        val wallet = account("Wallet", balance = 10_000_000)
        later(5 * 86_400)
        val recent = expense(wallet, amount = 3_000_000)
        later()
        val today = java.time.LocalDate.ofInstant(deviceNow, java.time.ZoneId.of("America/Bogota"))
        val before = ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 1_000_000, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH, occurredOn = today.minusDays(3))))
        val lines = listed(HistoryFilters(period = all, showRunningBalance = true)).filterIsInstance<HistoryItem.Recorded>()
        assertEquals(listOf(recent to 6_000_000L, before to 9_000_000L), lines.map { it.transaction.id to it.runningBalanceMinor })
    }
}
