package com.yourfinanceapp.app.ui.planning

import androidx.compose.ui.test.assertTextContains
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.support.RouteTest
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** Creating a budget from its form (FR-BUD-001), with what is created on the way. */
class BudgetRouteTest : RouteTest() {
    @Test
    fun `AC-TAG-001-06 a tag created in the budget's form exists, is chosen, and the form stays as it was`() {
        me()
        currencies("COP" to "4000")
        show { EditBudgetRoute(null) }
        type("bud-name", "Coast")
        amount("bud-amount", "500000")
        tap("add-tag")
        type("tag-name", "Trip")
        tap("tag-sheet-save")
        confirm(Action.TAG_CREATED.done)
        val trip = runBlocking { db.ledger().tags().single { it.name == "Trip" } }
        node("chosen-tag-${trip.id}")
        node("bud-name").assertTextContains("Coast", substring = true)
        waitFor("the amount typed before") { shown("500.000", substring = true) }
        tap("bud-save")
        confirm(Action.BUDGET_CREATED.done)
        val budget = runBlocking { db.planning().budgets().single() }
        assertEquals("Coast" to 50_000_000L, budget.name to budget.amountMinor)
        assertEquals(1, backs)
    }
}
