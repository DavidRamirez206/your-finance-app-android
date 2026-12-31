package com.yourfinanceapp.app.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.budgets.domain.BudgetInput
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.settings.WidgetSectionRoute
import com.yourfinanceapp.app.ui.transactions.HistoryViewModel
import com.yourfinanceapp.app.ui.transactions.TransactionDetailHost
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.shell.StatisticsSection
import com.yourfinanceapp.rules.budget.BudgetPeriod
import com.yourfinanceapp.rules.home.CardKind
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.statistics.GaugeKind
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.robolectric.annotation.Config

/** The home on the data of the device: what it computes, what it saves and where it leads. */
// Tall, so every card is on the screen and nothing depends on scrolling.
@Config(qualifiers = "w411dp-h3200dp")
class HomeRouteTest : RouteTest() {
    private fun record(type: TransactionType, amount: Long, account: String, category: String) = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = type, amountMinor = amount, accountId = account, categoryId = category, paymentMethod = PaymentMethod.CASH)))
    }

    @Test
    fun `AC-HOM-016-01 the guide follows what the user does, and AC-HOM-016-02 goes when hidden`() {
        me()
        show { HomeRoute() }
        tap("step-transaction")
        assertEquals(listOf<Route>(Route.EditAccount()), opened)
        // The account appears while the home is open, and its step is done.
        val wallet = account("Wallet", balance = 100_000_00)
        waitFor("the account step") { runCatching { tap("step-transaction"); opened.last() == Route.NewTransaction() }.getOrDefault(false) }
        record(TransactionType.EXPENSE, 20_000_00, wallet, groceries)
        waitFor("the available money") { shown("80.000 COP") }
        tap("steps-hide")
        told(R.string.steps_hidden, error = false)
        waitFor("the guide leaves") { !exists("first-steps") }
    }

    @Test
    fun `AC-STK-003-03 the home says that it is ready only when it shows what the user has`() {
        me()
        account("Wallet", balance = 100_000_00)
        var ready = 0
        val still = mutableListOf<Int>()
        show { HomeRoute(onLoaded = { ready++ }, onStill = { still += ready }) }
        waitFor("the home is ready") { compose.waitForIdle(); ready > 0 }
        assertTrue(shown("100.000 COP"), "its money is on it by then")
        assertEquals(1, ready, "it says it once")
        waitFor("its figures are in their places") { compose.waitForIdle(); still.isNotEmpty() }
        assertEquals(listOf(1), still, "after it is ready, and once")
    }

    @Test
    fun `DEC-322 the figures come in again for who signs in next, and not when coming back to the home`() {
        me()
        account("Wallet", balance = 100_000_00)
        var there by mutableStateOf(true)
        lateinit var home: HomeViewModel
        show { home = viewModel(); if (there) HomeRoute(model = home) }
        fun open(on: Boolean) { there = on; compose.waitForIdle() }
        waitFor("the figures are in their places") { compose.waitForIdle(); home.arrival.over }
        open(false)
        open(true)
        assertTrue(home.arrival.over)
        open(false)
        home.left()
        assertFalse(home.arrival.over)
        open(true)
        waitFor("they come in again") { compose.waitForIdle(); home.arrival.over }
    }

    @Test
    fun `DEC-322 whoever waits for the home opens it with everything the phone has by then`() {
        me()
        account("Wallet", balance = 100_000_00)
        lateinit var home: HomeViewModel
        show { home = viewModel() }
        // Just made, and later on, as when another account comes in without the app having been closed.
        runBlocking { withTimeout(10_000) { home.ready() } }
        assertEquals(listOf("Wallet"), home.state.value.ownAccounts.map { it.name })
        account("Savings", balance = 50_000_00)
        runBlocking { withTimeout(10_000) { home.ready() } }
        assertEquals(setOf("Wallet", "Savings"), home.state.value.ownAccounts.map { it.name }.toSet())
    }

    @Test
    fun `NFR-PERF-001 what the detail of a transaction needs is read when the first one is opened, and its tags are named at once`() {
        me()
        val wallet = account("Wallet", balance = 100_000_00)
        val trip = tag("Trip")
        later()
        val taxi = runBlocking {
            ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 20_000_00, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH, tagIds = listOf(trip))))
        }
        show { TransactionDetailHost { HomeRoute() } }
        node("trx-$taxi")
        assertFalse(made(HistoryViewModel::class.java))
        tap("trx-$taxi")
        node("transaction-dialog")
        assertTrue(shown("Trip"))
        tap("transaction-close")
        closed("transaction-dialog")
        tap("trx-$taxi")
        node("transaction-dialog")
    }

    @Test
    fun `AC-HOM-002-04 the available money counts a digital wallet, and not an investment, and says what it leaves out`() {
        me()
        account("Nequi", AccountType.GENERAL, balance = 200_000_00)
        account("Bank", AccountType.SAVINGS, balance = 60_000_00)
        account("Fund", AccountType.INVESTMENT, balance = 650_000_00)
        show { HomeRoute() }
        waitFor("the available money") { shown("260.000 COP") }
        assertEquals(true, shown("What you keep in pockets is not included", substring = true))
    }

    @Test
    fun `AC-STA-027-09 the most pressing advice is on the home until it is hidden`() {
        me()
        val wallet = account("Wallet", balance = 100_000_000)
        record(TransactionType.INCOME, 50_000_000, wallet, salary)
        record(TransactionType.EXPENSE, 80_000_000, wallet, groceries)
        deviceNow = Instant.parse("2026-04-15T15:00:00Z")
        show { HomeRoute() }
        node("gauges")
        waitFor("the advice") { exists("advice-overspending") }
        tap("advice-go-overspending")
        assertEquals(Route.Statistics(StatisticsSection.SPENDING), opened.last())
        tap("advice-hide-overspending")
        told(R.string.adv_hidden, error = false)
        waitFor("it leaves") { !exists("advice-overspending") }
    }

    @Test
    fun `AC-STA-025-04 the cash flow of the home is detailed with its switch, and stays so in the statistics`() {
        me()
        val wallet = account("Wallet", balance = 100_000_000)
        record(TransactionType.EXPENSE, 20_000_000, wallet, groceries)
        show { HomeRoute() }
        tap("add-cards")
        type("catalog-search", "cash flow")
        tap("catalog-${CardKind.CASH_FLOW.code}")
        confirm(Action.HOME_CARD_ADDED.done)
        assertFalse(exists("sta-statement"))
        tap("sta-flow-detailed")
        waitFor("the detailed cash flow") { exists("sta-statement") }
        assertTrue(choice().on)
        tap("sta-flow-detailed")
        waitFor("the simple one") { !exists("sta-statement") }
    }

    @Test
    fun `FR-HOM-004 a card is added and FR-HOM-005 taken away, each told and saved`() {
        me()
        account("Wallet")
        show { HomeRoute() }
        tap("add-cards")
        type("catalog-search", "own and owe")
        tap("catalog-${CardKind.ASSETS.code}")
        confirm(Action.HOME_CARD_ADDED.done)
        node("card-${CardKind.ASSETS.code}")
        assertTrue(CardKind.ASSETS.code in runBlocking { db.home().get()!!.cards.split(',') })
        node("card-${CardKind.ASSETS.code}")
        tap("more-${CardKind.ASSETS.code}")
        assertEquals(Route.Statistics(StatisticsSection.ASSETS), opened.last())
        tap("menu-${CardKind.ASSETS.code}")
        tap("remove-${CardKind.ASSETS.code}")
        confirm(Action.HOME_CARD_REMOVED.done)
        assertFalse(CardKind.ASSETS.code in runBlocking { db.home().get()!!.cards.split(',') })
    }

    @Test
    fun `FR-HOM-006 a card moves one place up or down, also past the fixed latest transactions`() {
        me()
        account("Wallet")
        show { HomeRoute() }
        fun order() = runBlocking { db.home().get()?.cards.orEmpty() }.split(',') - CardKind.LATEST_TRANSACTIONS.code
        val (first, second) = CardKind.SPENDING_BREAKDOWN.code to CardKind.UPCOMING_PLANNED_PAYMENTS.code
        tap("menu-$first")
        tap("down-$first")
        waitFor("it goes down") { order() == listOf(second, first) }
        tap("drag-tip-close")
        waitFor("and is drawn there") { runCatching { node("card-$second").fetchSemanticsNode().positionInRoot.y < node("card-$first").fetchSemanticsNode().positionInRoot.y }.getOrDefault(false) }
        tap("menu-$first")
        tap("up-$first")
        waitFor("and up again") { order() == listOf(first, second) }
        // Moving is seen, so it is not told.
        assertEquals(emptyList(), notices)
    }

    @Test
    fun `FR-HOM-008 AC-XCT-002-07 the accounts shown are saved at once, and the last one stays`() {
        me()
        val wallet = account("Wallet")
        val savings = account("Savings", AccountType.SAVINGS)
        show { HomeRoute() }
        node("accounts-card")
        waitFor("both accounts") { exists("account-$wallet") && exists("account-$savings") }
        tap("account-$wallet")
        assertEquals(Route.AccountDetail(wallet), opened.last())
        tap("choose-accounts")
        tap("pick-account-$wallet")
        told(Action.HOME_CARDS_CHANGED.done, error = false)
        waitFor("only one") { !exists("account-$wallet") }
        assertFalse(exists("confirm-yes"))
        val before = notices.size
        tap("pick-account-$savings")
        waitFor("the refusal") { notices.size > before }
        assertTrue(notices.last().second)
        assertTrue(exists("account-$savings"))
    }

    @Test
    fun `FR-HOM-010 what was recorded and planned is on the home, with the net worth`() {
        me()
        val wallet = account("Wallet", balance = 100_000_00)
        record(TransactionType.EXPENSE, 20_000_00, wallet, groceries)
        runBlocking {
            db.plans().upsertPayment(PlannedPaymentEntity(id = "rent", type = "expense", name = "Rent", categoryId = groceries, accountId = wallet, amountMinor = 6_000_00, currency = "COP", paymentMethod = "cash", paymentDate = "2026-03-12"))
            db.plans().upsertOccurrence(com.yourfinanceapp.app.core.db.OccurrenceEntity("o-1", "rent", "2026-03-12"))
            ok(budgets.create(BudgetInput(name = "Food", period = BudgetPeriod.MONTHLY, amountMinor = 1_000_000, currency = "COP", categoryIds = listOf(groceries))))
        }
        show { HomeRoute() }
        waitFor("the figures") { exists("net-worth-value") && shown("80.000 COP") }
        node("net-worth-value").assert(hasText("80.000 COP") or hasAnyDescendant(hasText("80.000 COP")))
        // Every step taken: there is no guide.
        assertFalse(exists("first-steps"))
        tap("more-latest_transactions")
        assertEquals(Route.Records, opened.last())
        node("card-${CardKind.UPCOMING_PLANNED_PAYMENTS.code}")
        waitFor("the planned payment") { exists("upcoming-o-1") }
        tap("new-transaction")
        assertEquals(Route.NewTransaction(), opened.last())
    }

    @Test
    fun `UI-HOM-004 every card and UI-HOM-007 every gauge lead to where they are explained`() {
        val sections = CardKind.entries.map { showMore(it) }
        assertEquals(CardKind.entries.size, sections.size)
        assertEquals(setOf(Route.Records, Route.PlannedPayments), sections.filterNot { it is Route.Statistics }.toSet())
        assertEquals(Route.Statistics(StatisticsSection.CREDIT), showMore(CardKind.UTILIZATION_BY_CARD))
        assertEquals(
            listOf(StatisticsSection.BALANCE, StatisticsSection.CASH_FLOW, StatisticsSection.OUTLOOK, StatisticsSection.SPENDING, StatisticsSection.CREDIT).map { Route.Statistics(it) } + listOf(Route.Debts, Route.Debts),
            listOf(GaugeKind.BALANCE, GaugeKind.CASH_FLOW, GaugeKind.OUTLOOK, GaugeKind.EXPENSES, GaugeKind.CREDIT, GaugeKind.RECEIVABLES, GaugeKind.PAYABLES).map { gaugeRoute(it) },
        )
    }

    private fun phonePlacesWidgets(can: Boolean) = org.robolectric.Shadows.shadowOf(android.appwidget.AppWidgetManager.getInstance(androidx.test.core.app.ApplicationProvider.getApplicationContext())).setRequestPinAppWidgetSupported(can)

    @Test
    fun `AC-HOM-015-05 a phone that can place widgets offers them, seen with the figures of the user`() {
        phonePlacesWidgets(true)
        show { WidgetSectionRoute() }
        tap("widget-summary")
        tap("widget-payments")
        assertFalse(exists("widget-by-hand"))
    }

    @Test
    fun `AC-HOM-015-05 a phone that cannot explains how to do it by hand`() {
        phonePlacesWidgets(false)
        show { WidgetSectionRoute() }
        assertTrue(exists("widget-by-hand"))
        assertFalse(exists("widget-hint"))
    }
}
