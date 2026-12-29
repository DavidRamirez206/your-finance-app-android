package com.yourfinanceapp.app.ui.planning

import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.goals.domain.GoalInput
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.rules.ledger.AccountType
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** The goals of the user, from the list to the form and back (FR-GOL-001 to FR-GOL-005). */
class GoalRouteTest : RouteTest() {
    private fun goal(name: String, accounts: List<String> = emptyList(), saved: Long = 0): String =
        runBlocking { ok(goals.create(GoalInput(name, null, 1_000_000_00, "COP", saved, LocalDate.now().plusYears(2), "#2e7d32", "goal_trip", accounts))) }

    @Test
    fun `FR-GOL-002 a goal follows what its account holds, opens to be changed, and the list offers a new one`() {
        me()
        val savings = account("Savings", AccountType.SAVINGS, 250_000_00)
        val japan = goal("Japan", listOf(savings))
        show { GoalsRoute() }
        waitFor("its progress") { shown("25 %") }
        tap("goal-$japan")
        assertEquals(Route.EditGoal(japan), opened.last())
        tap("goals-new")
        assertEquals(Route.EditGoal(), opened.last())
    }

    @Test
    fun `BR-GOL-001 what is missing is told, declining keeps the form, and what was typed outlives a restore`() {
        me()
        val restore = showRestorable { EditGoalRoute(null) }
        tap("gol-save")
        told(R.string.msg_c_amount_malformed)
        amount("gol-target", "1000000")
        tap("gol-save")
        waitFor("the name asked") { notices.size == 2 }
        type("gol-name", "Japan")
        amount("gol-saved", "250000")
        restore()
        declined("gol-save", "edit-goal")
        assertEquals(0, runBlocking { db.planning().goals().size })
        tap("gol-save")
        confirm(Action.GOAL_CREATED.done)
        assertEquals(listOf<Any>("Japan", 1_000_000_00L, 250_000_00L), runBlocking { db.planning().goals().single() }.let { listOf(it.name, it.targetMinor, it.manualSavedMinor) })
        assertEquals(1, backs)
    }

    @Test
    fun `FR-GOL-001 a goal takes its description, its icon and the day it is wanted for`() {
        me()
        show { EditGoalRoute(null) }
        type("gol-name", "Japan")
        type("gol-description", "In spring")
        amount("gol-target", "1000000")
        tap("gol-icon")
        reach("icon-grid", "icon-cat_travel_beach")
        tap("icon-cat_travel_beach")
        closed("icon-picker")
        tap("gol-date")
        tap("day-save")
        tap("gol-save")
        confirm(Action.GOAL_CREATED.done)
        val saved = runBlocking { db.planning().goals().single() }
        assertEquals(listOf<Any?>("In spring", "cat_travel_beach"), listOf(saved.description, saved.icon))
        assertEquals(true, LocalDate.parse(saved.desiredDate).isAfter(LocalDate.now()))
    }

    @Test
    fun `DEC-195 a goal names the account closed since, and keeps it when it changes`() {
        me()
        val old = account("Old", AccountType.SAVINGS)
        val other = account("Other closed", AccountType.SAVINGS)
        val japan = goal("Japan", listOf(old))
        runBlocking { ok(accounts.disable(old)); ok(accounts.disable(other)) }
        show { EditGoalRoute(japan) }
        waitFor("its account") { shown("Old", substring = true) }
        assertEquals(listOf("Old"), runBlocking { goals.linkableAccounts(japan) }.map { it.name })
        assertEquals(emptyList(), runBlocking { goals.linkableAccounts(null) }.map { it.name })
        type("gol-name", "Tokyo")
        tap("gol-save")
        confirm(Action.GOAL_UPDATED.done)
        assertEquals(listOf(old), runBlocking { db.planning().goalAccounts(japan) })
    }

    @Test
    fun `AC-GOL-005-01 a goal is deleted after confirming, also when Android closed the app at the question`() {
        me()
        val savings = account("Savings", AccountType.SAVINGS, 250_000_00)
        val japan = goal("Japan", listOf(savings))
        val restore = showRestorable { EditGoalRoute(japan) }
        tap("gol-delete")
        tap("confirm-no")
        assertEquals(1, runBlocking { db.planning().goals().size })
        tap("gol-delete")
        restore()
        confirm(Action.GOAL_DELETED.done)
        assertEquals(0, runBlocking { db.planning().goals().size })
        assertEquals(250_000_00L, balance(savings))
    }
}
