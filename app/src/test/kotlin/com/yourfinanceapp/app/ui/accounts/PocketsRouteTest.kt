package com.yourfinanceapp.app.ui.accounts

import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.pockets.domain.PocketInput
import com.yourfinanceapp.app.ui.planning.EditGoalRoute
import com.yourfinanceapp.app.ui.transactions.NewTransactionRoute
import com.yourfinanceapp.rules.ledger.AccountType
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** The pockets of an account, from its detail (UI-ACC-006). */
class PocketsRouteTest : RouteTest() {
    private fun pocket(account: String, name: String = "Trip", minor: Long = 0): String = runBlocking {
        ok(pockets.create(PocketInput(account, name, "#2e7d32", "cat_finance_savings"))).also { if (minor > 0) ok(pockets.put(it, minor)) }
    }
    private fun held(id: String) = runBlocking { db.pockets().pocket(id)?.amountMinor }

    @Test
    fun `AC-ACC-027-04 the account shows what is available and what is in each pocket`() {
        me()
        val nequi = account("Nequi", AccountType.SAVINGS, 500_000_00)
        val trip = pocket(nequi, minor = 200_000_00)
        show { AccountDetailRoute(nequi) }
        node("pocket-$trip")
        waitFor("the figures") { shown("Available: ", substring = true) && shown("300.000", substring = true) && shown("200.000", substring = true) && shown("500.000", substring = true) }
        node("account-available"); node("pockets-available"); node("pockets-total")
    }

    @Test
    fun `AC-ACC-027-01 a pocket is created, filled, emptied and deleted from the account, each change asked and told`() {
        me()
        val nequi = account("Nequi", AccountType.SAVINGS, 500_000_00)
        show { AccountDetailRoute(nequi) }
        node("pockets-what")
        tap("pocket-new")
        tap("pocket-save")
        told(R.string.msg_c_name_missing)
        type("pocket-name", "Trip")
        tap("pocket-icon")
        reach("icon-grid", "icon-cat_travel_beach")
        tap("icon-cat_travel_beach")
        closed("icon-picker")
        tap("pocket-save")
        confirm(R.string.pck_created)
        val trip = runBlocking { db.pockets().all().single().also { assertEquals("cat_travel_beach", it.icon) }.id }
        tap("pocket-$trip")
        // Empty, it is only filled.
        assertFalse(exists("pocket-take"))
        waitFor("no history") { shown("Nothing put in yet") }
        var told = notices.size
        tap("pocket-move")
        told(R.string.msg_c_amount_malformed, before = told)
        amount("pocket-typed", "600000")
        waitFor("what is wrong") { shown("More than what is available in the account") }
        told = notices.size
        tap("pocket-move")
        told(R.string.msg_pck_not_available, before = told)
        amount("pocket-typed", "200000")
        tap("pocket-move")
        confirm(R.string.pck_put_done)
        assertEquals(200_000_00L, held(trip))
        waitFor("the history") { shown("Put in") }
        tap("pocket-take")
        tap("pocket-all")
        tap("pocket-move")
        confirm(R.string.pck_take_done)
        assertEquals(0L, held(trip))
        waitFor("both movements") { shown("Taken out") && shown("Put in") }
        tap("pocket-edit")
        type("pocket-name", "Beach")
        tap("pocket-save")
        confirm(R.string.pck_updated)
        assertEquals("Beach", runBlocking { db.pockets().pocket(trip)!!.name })
        tap("pocket-delete")
        confirm(R.string.pck_deleted)
        assertTrue(runBlocking { db.pockets().all().isEmpty() })
        waitFor("the account without pockets") { exists("pockets-what") && !exists("pocket-detail") }
    }

    @Test
    fun `BR-ACC-032 an account that cannot have pockets does not offer them`() {
        me()
        val fund = account("Fund", AccountType.INVESTMENT, 100)
        show { AccountDetailRoute(fund) }
        node("account-detail"); compose.waitForIdle()
        assertFalse(exists("account-pockets"))
    }

    @Test
    fun `AC-ACC-027-01 the history of a pocket goes 10 at a time`() {
        me()
        val nequi = account("Nequi", AccountType.SAVINGS, 500_000_00)
        val trip = runBlocking { ok(pockets.create(com.yourfinanceapp.app.pockets.domain.PocketInput(accountId = nequi, name = "Trip", icon = "cat_travel_beach", color = "#2e7d32"))) }
        repeat(12) { runBlocking { later(); ok(pockets.put(trip, 1_000_00)) } }
        val moves = runBlocking { pockets.moves(trip).first() }
        show { AccountDetailRoute(nequi) }
        tap("pocket-$trip")
        waitFor("the latest ones") { moves.count { exists("pocket-move-${it.id}") } == 10 }
        tap("pocket-more")
        waitFor("every one") { moves.all { exists("pocket-move-${it.id}") } }
        assertFalse(exists("pocket-more"))
    }

    @Test
    fun `AC-ACC-028-03 recording an expense says while typing that the money is in a pocket`() {
        me()
        val nequi = account("Nequi", AccountType.SAVINGS, 500_000_00)
        pocket(nequi, minor = 200_000_00)
        show { NewTransactionRoute(nequi, amountMinor = 300_000_01) }
        waitFor("what is available") { shown("In pockets: ", substring = true) }
        waitFor("why it does not fit") { shown("Take the rest out of a pocket first", substring = true) }
    }

    @Test
    fun `AC-GOL-001-06 a goal picks the pocket it saves in, which then stays`() {
        me()
        val nequi = account("Nequi", AccountType.SAVINGS, 500_000_00)
        val trip = pocket(nequi, minor = 200_000_00)
        val body = androidx.compose.runtime.mutableStateOf(true)
        show { if (body.value) EditGoalRoute(null) else AccountDetailRoute(nequi) }
        type("gol-name", "Japan")
        amount("gol-target", "1000000")
        tap("gol-pockets")
        tap("gol-pocket-list-$trip")
        node("gol-saved-linked")
        val goal = runBlocking { db.pockets().goalOf(trip) }
        assertEquals(null, goal)
        compose.runOnIdle { body.value = false }
        runBlocking { ok(goals.create(com.yourfinanceapp.app.goals.domain.GoalInput("Japan", null, 1_000_000_00, "COP", 0, java.time.LocalDate.now().plusYears(2), "#2e7d32", "goal_trip", pocketIds = listOf(trip)))) }
        tap("pocket-$trip")
        waitFor("its goal") { shown("Saves for the goal Japan") }
        val before = notices.size
        tap("pocket-delete")
        told(R.string.msg_pck_goal, before = before)
    }

    @Test
    fun `AC-ACC-031-01 a pocket is created taking part of each income, and the income says where it goes`() {
        me()
        val nequi = account("Nequi", AccountType.SAVINGS, 0)
        val body = androidx.compose.runtime.mutableStateOf(true)
        show { if (body.value) AccountDetailRoute(nequi) else NewTransactionRoute(nequi, amountMinor = 1_000_000_00, type = "income") }
        tap("pocket-new")
        type("pocket-name", "Trip")
        assertFalse(exists("pocket-percent"))
        tap("pocket-share")
        var before = notices.size
        tap("pocket-save")
        told(R.string.msg_pck_percent, before = before)
        type("pocket-percent", "101")
        waitFor("what is wrong") { shown("Type a percentage between 0.01 and 100") }
        tap("pocket-share-10")
        tap("pocket-save")
        confirm(R.string.pck_created)
        val trip = runBlocking { db.pockets().all().single() }
        assertEquals("10.00", trip.incomePercent)
        waitFor("its part") { shown("10 % of each income") }
        compose.runOnIdle { body.value = false }
        waitFor("where it goes") { shown("go to the pocket Trip", substring = true) }
    }

    @Test
    fun `AC-ACC-027-06 a pocket with money is not deleted, and its money is ready to go back`() {
        me()
        val nequi = account("Nequi", AccountType.SAVINGS, 500_000_00)
        val trip = pocket(nequi, minor = 200_000_00)
        show { AccountDetailRoute(nequi) }
        tap("pocket-$trip")
        val before = notices.size
        tap("pocket-delete")
        told(R.string.msg_pck_not_empty, before = before)
        tap("pocket-move")
        confirm(R.string.pck_take_done)
        assertEquals(0L, held(trip))
        tap("pocket-delete")
        confirm(R.string.pck_deleted)
        assertEquals(null, held(trip))
    }
}
