package com.yourfinanceapp.app.ui.planning

import androidx.compose.ui.test.assertTextContains
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.budgets.domain.BudgetInput
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.rules.budget.BudgetPeriod
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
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

    private fun budget(name: String, minor: Long, categories: List<String> = emptyList(), accounts: List<String> = emptyList()): String =
        runBlocking { ok(budgets.create(BudgetInput(name, null, BudgetPeriod.MONTHLY, null, null, minor, "COP", categories, accounts))) }

    @Test
    fun `FR-BUD-002 a budget shows what was spent as soon as it is, opens to be changed, and the list offers a new one`() {
        me()
        val wallet = account("Wallet", AccountType.CASH, 10_000_00)
        val food = budget("Food", 2_000_00, listOf(groceries))
        show { BudgetsRoute() }
        waitFor("nothing spent") { shown("0 %") }
        runBlocking { later(); ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 500_00, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH))) }
        waitFor("what was spent") { shown("25 %") }
        tap("budget-$food")
        assertEquals(Route.EditBudget(food), opened.last())
        tap("budgets-new")
        assertEquals(Route.EditBudget(), opened.last())
    }

    @Test
    fun `DEC-195 a budget names the account closed and the category hidden since, and keeps counting only them`() {
        me()
        account("Wallet", AccountType.CASH)
        val old = account("Old", AccountType.SAVINGS)
        val food = budget("Food", 2_000_00, listOf(groceries), listOf(old))
        runBlocking { ok(accounts.disable(old)); ok(categories.setVisibility(groceries, false)) }
        val restore = showRestorable { EditBudgetRoute(food) }
        waitFor("its account") { shown("Old", substring = true) }
        assertEquals(false, shown("Categories: All"))
        amount("bud-amount", "3000")
        restore()
        tap("bud-save")
        confirm(Action.BUDGET_UPDATED.done)
        assertEquals(3_000_00L, runBlocking { db.planning().budget(food)!!.amountMinor })
        assertEquals(setOf(groceries) to setOf(old), runBlocking { budgets.scopeOf(food).let { it.categoryIds to it.accountIds } })
    }

    @Test
    fun `AC-BUD-001-03 a budget of one time takes its two days, its account and its alerts`() {
        me()
        val wallet = ready(account("Wallet"))
        val today = java.time.LocalDate.now()
        show { EditBudgetRoute(null) }
        type("bud-name", "Trip")
        type("bud-description", "Beach")
        amount("bud-amount", "500")
        tap("bud-period-one_time")
        tap("bud-save")
        waitFor("the days asked") { notices.singleOrNull()?.second == true }
        tap("bud-start"); tap("day-save")
        tap("bud-end"); tap("day-save")
        tap("bud-accounts")
        tap("bud-account-list-$wallet")
        compose.runOnUiThread { org.robolectric.shadows.ShadowDialog.getShownDialogs().last { it.isShowing }.onBackPressed() }
        closed("bud-account-list-$wallet")
        tap("bud-tendency")
        tap("bud-save")
        confirm(Action.BUDGET_CREATED.done)
        val saved = runBlocking { db.planning().budgets().single() }
        assertEquals(listOf<Any?>("Beach", "one_time", "$today", "$today", true), listOf(saved.description, saved.period, saved.startDate, saved.endDate, saved.tendencyAlert))
        assertEquals(listOf(wallet), runBlocking { db.planning().scope(saved.id, "account") })
    }

    @Test
    fun `BR-BUD-001 what is missing is told and nothing is created, and declining keeps the form`() {
        me()
        show { EditBudgetRoute(null) }
        tap("bud-save")
        told(com.yourfinanceapp.app.R.string.msg_c_amount_malformed)
        amount("bud-amount", "500")
        tap("bud-save")
        waitFor("the name asked") { notices.size == 2 }
        assertEquals(true, notices.last().second)
        type("bud-name", "Food")
        declined("bud-save", "edit-budget")
        assertEquals(0, runBlocking { db.planning().budgets().size })
        tap("bud-save")
        confirm(Action.BUDGET_CREATED.done)
        assertEquals(1, backs)
    }

    @Test
    fun `AC-BUD-005-01 a budget is deleted after confirming, also when Android closed the app at the question`() {
        me()
        val food = budget("Food", 2_000_00)
        val restore = showRestorable { EditBudgetRoute(food) }
        tap("bud-delete")
        tap("confirm-no")
        assertEquals(1, runBlocking { db.planning().budgets().size })
        tap("bud-delete")
        restore()
        confirm(Action.BUDGET_DELETED.done)
        assertEquals(0, runBlocking { db.planning().budgets().size })
    }
}
