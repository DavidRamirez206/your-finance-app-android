package com.yourfinanceapp.app.notifications

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.budgets.domain.BudgetInput
import com.yourfinanceapp.app.budgets.domain.BudgetUseCases
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.goals.domain.GoalInput
import com.yourfinanceapp.app.goals.domain.GoalUseCases
import com.yourfinanceapp.app.notifications.domain.MoneyAlerts
import com.yourfinanceapp.app.notifications.domain.Notice
import com.yourfinanceapp.app.statistics.domain.StatisticsSource
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.budget.BudgetPeriod
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.notification.AlertKind
import com.yourfinanceapp.rules.notification.NotificationKeys
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import com.yourfinanceapp.app.pockets.domain.PocketInput
import com.yourfinanceapp.app.pockets.domain.PocketUseCases
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test

/** The alerts of the user's money that the phone raises by itself, without a connection (ADR-0044): each change waits in the queue. */
class MoneyAlertsTest : NoticeTest() {
    private val rates by lazy { DeviceRates(db) }
    private val budgets by lazy { BudgetUseCases(db, Outbox(db.outbox()), clock, rates, StatisticsSource(db, rates, clock)) }
    private val goals by lazy { GoalUseCases(db, Outbox(db.outbox()), clock, rates, online) }
    private var signedIn = true
    private val alerts by lazy { MoneyAlerts(db, board, budgets::alerted, goals::progress, { signedIn }, { deviceNow }) }

    private fun look() = runBlocking { alerts.look() }

    private fun input(name: String, type: AccountType, balance: Long, min: Long? = null, max: Long? = null, limit: Long? = null) = AccountInput(
        name = name, description = name, type = type, currency = "COP", color = "#2E7D32", initialBalanceMinor = balance, minAlertEnabled = min != null, minAlertThresholdMinor = min,
        maxAlertEnabled = max != null, maxAlertThresholdMinor = max, creditLimitMinor = limit,
    )

    private fun watched(name: String = "Wallet", type: AccountType = AccountType.CASH, balance: Long = 10_000_000, min: Long? = null, max: Long? = null): String =
        runBlocking { ok(accounts.create(input(name, type, balance, min, max))) }

    private fun move(type: TransactionType, account: String, amount: Long): String = runBlocking {
        later()
        val category = if (type == TransactionType.EXPENSE) groceries else salary
        val method = db.ledger().account(account)!!.type.let { if (it == AccountType.CREDIT_CARD.code) PaymentMethod.CREDIT_CARD else if (it == AccountType.SAVINGS.code) PaymentMethod.BANK_TRANSFER else PaymentMethod.CASH }
        ok(transactions.record(TransactionInput(type = type, amountMinor = amount, accountId = account, categoryId = category, paymentMethod = method)))
        outbox().last().commandId
    }

    private fun spend(account: String, amount: Long) = move(TransactionType.EXPENSE, account, amount)
    private fun earn(account: String, amount: Long) = move(TransactionType.INCOME, account, amount)

    @Before
    fun user() = me()

    @Test
    fun `AC-NOT-009-02 an expense that leaves an account at its minimum is told at once without a connection, once each time it is reached`() {
        val wallet = watched(min = 5_000_000)
        look()
        val command = spend(wallet, 6_000_000)
        look()
        val notice = told.single()
        // With the identity the server gives it when the change is uploaded (BR-NOT-010).
        assertEquals(idOf(NotificationKeys.balance(AlertKind.MINIMUM, wallet, command)), notice.id)
        assertEquals("Minimum balance reached" to "The balance of Wallet is $ 40,000", notice.title to notice.body)
        assertEquals(listOf("accounts", "account", wallet), listOf(notice.type, notice.targetType, notice.targetId))
        // Below it, more expenses say nothing; above it and below again, it is told again.
        look()
        spend(wallet, 1_000_000)
        look()
        assertEquals(1, told.size)
        earn(wallet, 10_000_000)
        look()
        val again = spend(wallet, 9_000_000)
        look()
        assertEquals(listOf(command, again).map { idOf(NotificationKeys.balance(AlertKind.MINIMUM, wallet, it)) }, told.map { it.id })
    }

    @Test
    fun `AC-NOT-009-03 what was uploaded before the phone looked is told by the server, and what both tell comes once`() {
        val wallet = watched(min = 5_000_000)
        look()
        val command = spend(wallet, 6_000_000)
        runBlocking { db.outbox().deleteAll() }
        look()
        assertTrue(told.isEmpty())
        // The push of the server brings it.
        val id = idOf(NotificationKeys.balance(AlertKind.MINIMUM, wallet, command))
        runBlocking { board.raise(Notice(id, "accounts", "Minimum balance reached", "Body", "account", wallet)) }
        assertEquals(listOf(id), told.map { it.id })
        // And one raised here does not come again with the push.
        earn(wallet, 10_000_000); look()
        val here = spend(wallet, 10_000_000); look()
        runBlocking { board.raise(Notice(idOf(NotificationKeys.balance(AlertKind.MINIMUM, wallet, here)), "accounts", "Minimum balance reached", "Body")) }
        assertEquals(2, told.size)
    }

    @Test
    fun `AC-ACC-004-07 what goes to a pocket can no longer be used, so it can reach the minimum`() {
        val savings = watched("Savings", AccountType.SAVINGS, balance = 50_000_000, min = 10_000_000)
        val pockets = PocketUseCases(db, Outbox(db.outbox()), clock)
        val trip = runBlocking { ok(pockets.create(PocketInput(savings, "Trip", "#1565C0", "nav_goals"))) }
        look()
        fun move(command: suspend () -> com.yourfinanceapp.rules.RuleResult<String>): String = runBlocking { later(); ok(command()); outbox().last().commandId }
        move { pockets.put(trip, 30_000_000) }
        look()
        assertTrue(told.isEmpty())
        val put = move { pockets.put(trip, 15_000_000) }
        look()
        assertEquals(idOf(NotificationKeys.balance(AlertKind.MINIMUM, savings, put)) to "Savings has $ 50,000 without its pockets", told.single().let { it.id to it.body })
        // Once the money is out of the pocket it can be told again.
        move { pockets.take(trip, 45_000_000) }
        look()
        move { pockets.put(trip, 45_000_000) }
        look()
        assertEquals(2, told.size)
    }

    @Test
    fun `AC-NOT-009-05 the first time the phone only notes where each account stands`() {
        val wallet = watched(min = 5_000_000)
        spend(wallet, 6_000_000)
        look()
        spend(wallet, 1_000_000)
        look()
        assertTrue(told.isEmpty())
    }

    @Test
    fun `BR-ACC-006 turning an alert on while it already holds says nothing, nor does the next expense`() {
        val wallet = watched()
        look()
        runBlocking { ok(accounts.update(input("Wallet", AccountType.CASH, 10_000_000, min = 20_000_000).copy(id = wallet))) }
        look()
        spend(wallet, 1_000_000)
        look()
        assertTrue(told.isEmpty())
    }

    @Test
    fun `BR-ACC-007 an income that reaches the maximum is told, and a type turned off is not`() {
        val wallet = watched(max = 20_000_000)
        look()
        earn(wallet, 10_000_000)
        look()
        assertEquals("Maximum balance reached" to "The balance of Wallet is $ 200,000", told.single().let { it.title to it.body })
        spend(wallet, 10_000_000); look()
        runBlocking { ok(settings.setEnabled("accounts", false)) }
        earn(wallet, 10_000_000); look()
        // Turned on again it does not tell late what happened meanwhile.
        runBlocking { ok(settings.setEnabled("accounts", true)) }
        look()
        assertEquals(1, told.size)
    }

    @Test
    fun `BR-ACC-006 the alert of a credit card watches the credit that is left`() {
        val visa = runBlocking { ok(accounts.create(input("Visa", AccountType.CREDIT_CARD, 0, min = 20_000_000, limit = 100_000_000).copy(interestRate = BigDecimal("24.00"), rateType = RateType.NAMV))) }
        look()
        spend(visa, 85_000_000)
        look()
        assertEquals("Low available credit" to "Visa has $ 150,000 of available credit", told.single().let { it.title to it.body })
    }

    @Test
    fun `BR-ACC-020 a joint account of someone else is told by the server`() {
        feed.row(
            "account",
            """{"id":"a-house","user_id":"u-ana","name":"House","description":null,"type":"savings","currency":"COP","color":"#2E7D32","initial_balance_minor":0,"balance_minor":100,
               "excluded_from_statistics":false,"min_alert_enabled":true,"min_alert_threshold_minor":5000,"max_alert_enabled":false,"last_sequence":0,"access":"joint"}""",
        )
        look()
        download()
        val wallet = watched()
        spend(wallet, 100)
        look()
        assertTrue(told.isEmpty())
    }

    @Test
    fun `FR-BUD-006 FR-BUD-007 a budget at risk and an exceeded one are told once in each period`() {
        val wallet = watched(balance = 900_000_000)
        val food = runBlocking {
            ok(budgets.create(BudgetInput("Food", null, BudgetPeriod.MONTHLY, amountMinor = 31_000_000, currency = "COP", categoryIds = listOf(groceries), tendencyAlert = true, exceededAlert = true)))
        }
        look()
        // Ten days of March: more than 100.000 spent is at risk of more than 310.000 in the month.
        val risky = spend(wallet, 11_000_000); look()
        assertEquals(listOf(idOf(NotificationKeys.budget(false, food, risky))), told.map { it.id })
        val over = spend(wallet, 21_000_000); look()
        assertEquals(idOf(NotificationKeys.budget(true, food, over)), told.last().id)
        assertEquals(listOf("budgets", "budget", food), told.last().let { listOf(it.type, it.targetType, it.targetId) })
        spend(wallet, 1_000_000); look()
        assertEquals(2, told.size)
        // April starts again.
        later(30L * 24 * 3600)
        look()
        spend(wallet, 32_000_000); look()
        assertEquals(4, told.size)
    }

    @Test
    fun `FR-BUD-006 the day that changes tells nothing by itself, the server does`() {
        val wallet = watched(balance = 900_000_000)
        runBlocking { ok(budgets.create(BudgetInput("Food", null, BudgetPeriod.MONTHLY, amountMinor = 31_000_000, currency = "COP", categoryIds = listOf(groceries), tendencyAlert = false, exceededAlert = true))) }
        spend(wallet, 32_000_000)
        runBlocking { db.outbox().deleteAll() }
        look()
        later(24 * 3600)
        look()
        assertTrue(told.isEmpty())
    }

    @Test
    fun `FR-GOL-006 a goal is told the first time it is reached and never again`() {
        val fund = watched("Trip fund", AccountType.SAVINGS)
        val trip = runBlocking { ok(goals.create(GoalInput("Trip", null, 20_000_000, "COP", 0, LocalDate.parse("2027-06-30"), "#2E7D32", "goal_trip", listOf(fund)))) }
        look()
        val command = earn(fund, 10_000_000)
        look()
        assertEquals(idOf(NotificationKeys.goal(trip, command)), told.single().id)
        assertEquals("Goal reached" to "You reached your goal Trip", told.single().let { it.title to it.body })
        spend(fund, 5_000_000); look()
        earn(fund, 5_000_000); look()
        assertEquals(1, told.size)
    }

    private fun goal(name: String, target: Long, fund: String) =
        runBlocking { ok(goals.create(GoalInput(name, null, target, "COP", 0, LocalDate.parse("2027-06-30"), "#2E7D32", "goal_trip", listOf(fund)))) }

    @Test
    fun `AC-GOL-006-03 half of a goal is told once, with what brought it there`() {
        val fund = watched("Car fund", AccountType.SAVINGS, balance = 140_000_000)
        val car = goal("Car", 300_000_000, fund)
        look()
        val command = earn(fund, 10_000_000)
        look()
        assertEquals(idOf(NotificationKeys.goalHalfway(car, command)), told.single().id)
        assertEquals("Halfway there" to "You already have half of your goal Car", told.single().let { it.title to it.body })
        assertEquals("goal" to car, told.single().targetType to told.single().targetId)
        spend(fund, 5_000_000); look()
        earn(fund, 5_000_000); look()
        assertEquals(1, told.size)
        // Reached later, that is told too.
        earn(fund, 150_000_000); look()
        assertEquals("Goal reached", told.last().title)
        assertEquals(2, told.size)
    }

    @Test
    fun `AC-GOL-006-04 a goal that already had half when it was created, or that is reached at once, is not told of it`() {
        val car = watched("Car fund", AccountType.SAVINGS, balance = 150_000_000)
        val trip = watched("Trip fund", AccountType.SAVINGS, balance = 10_000_000)
        look()
        goal("Car", 300_000_000, car)
        goal("Trip", 100_000_000, trip)
        look()
        earn(car, 10_000_000); look()
        assertTrue(told.isEmpty())
        earn(trip, 90_000_000); look()
        assertEquals(listOf("Goal reached"), told.map { it.title })
        // Below its half and back, it has nothing new to say.
        spend(trip, 60_000_000); look()
        earn(trip, 20_000_000); look()
        assertEquals(1, told.size)
    }

    @Test
    fun `ADR-0044 a change saved while the phone looks is looked at again, so it is not lost`() {
        val wallet = watched(min = 5_000_000)
        look()
        var pending = true
        // The balances were read when the expense arrives, and the queue already has it.
        val busy = MoneyAlerts(db, board, { if (pending) { pending = false; spend(wallet, 6_000_000) }; emptyList() }, { null }, { true }, { deviceNow })
        runBlocking { busy.look() }
        assertEquals(1, told.size)
    }

    @Test
    fun `AC-NOT-009-07 with the session ended or nobody signed in no alert is told`() {
        val wallet = watched(min = 5_000_000)
        look()
        signedIn = false
        spend(wallet, 6_000_000)
        look()
        assertTrue(told.isEmpty())
        signedIn = true
        look()
        assertEquals(1, told.size)
        db.clearAllTables()
        look()
        assertEquals(1, told.size)
    }
}
