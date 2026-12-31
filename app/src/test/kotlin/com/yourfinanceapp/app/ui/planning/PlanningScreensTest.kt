package com.yourfinanceapp.app.ui.planning

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.yourfinanceapp.app.budgets.domain.BudgetStatus
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.BudgetEntity
import com.yourfinanceapp.app.core.db.GoalEntity
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.app.ui.transactions.AccountOption
import com.yourfinanceapp.app.ui.transactions.CategoryOption
import com.yourfinanceapp.app.ui.transactions.TransactionOptions
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.budget.BudgetPeriod
import com.yourfinanceapp.rules.budget.BudgetProgress
import com.yourfinanceapp.rules.budget.BudgetProjection
import com.yourfinanceapp.rules.goal.GoalProgress
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.money.NumberFormat
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.yourfinanceapp.app.support.PlayedTags

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class PlanningScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 10)
    private val calls = mutableListOf<String>()
    private fun budget(id: String, name: String) = BudgetEntity(id, name, null, "monthly", null, null, 1_000_000_00, "COP", false, false)

    private fun content(language: String = "en", hide: Boolean = false, body: @androidx.compose.runtime.Composable () -> Unit) = compose.setContent {
        Localized(language) {
            CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.DOT_COMMA, hide, "COP", language)) {
                AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { body() }
            }
        }
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag, useUnmergedTree = true).also { runCatching { it.performScrollTo() } }.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    /** FR-XCT-001: an amount is typed on the calculator keys and saved. */
    private fun typeAmount(tag: String, keys: String) {
        tap(tag)
        tap("calc-C")
        keys.forEach { tap("calc-$it") }
        tap("amount-save")
    }

    @Test
    fun `FR-BUD-003 each budget shows spent, left and percentage, an exceeded one what is over, and one at risk is marked`() {
        val rows = listOf(
            BudgetStatus(budget("b1", "Food"), BudgetProgress(1_000_000_00, 1_200_000_00), BudgetProjection(1_500_000_00, 10, 31, atRisk = true)),
            BudgetStatus(budget("b2", "Fun"), BudgetProgress(1_000_000_00, 250_000_00), BudgetProjection(800_000_00, 10, 31, atRisk = false)),
            BudgetStatus(budget("b3", "Taxi"), BudgetProgress(1_000_000_00, 500_000_00), BudgetProjection(1_200_000_00, 10, 31, atRisk = true)),
        )
        content { BudgetsScreen(rows, today, onOpen = { calls += it }, onNew = { calls += "new" }) }
        compose.onNodeWithText("200.000 COP over").assertExists()
        compose.onNodeWithText("750.000 COP left").assertExists()
        compose.onNodeWithText("25 %").assertExists()
        compose.onNodeWithTag("budget-risk-b1", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("budget-risk-b3", useUnmergedTree = true).assertExists()
        tap("budget-b2")
        tap("budgets-new")
        assertEquals(listOf("b2", "new"), calls)
    }

    @Test
    fun `FR-BUD-002 without budgets a welcome offers to create one`() {
        content { BudgetsScreen(emptyList(), today, onOpen = {}, onNew = { calls += "new" }) }
        compose.onNodeWithText("Welcome to budgets").assertExists()
        tap("budgets-empty-new")
        assertEquals(listOf("new"), calls)
    }

    @Test
    fun `UI-BUD-001 the form sets period, amount, scope and alerts`() {
        val form = BudgetForm(NumberFormat.DOT_COMMA).apply { currency = "COP" }
        val options = TransactionOptions(
            accounts = listOf(AccountOption("a1", "Wallet", AccountType.CASH, "COP", "#2e7d32", 0)),
            categories = listOf(CategoryOption("c1", "Food", TransactionType.EXPENSE, "cat_food_food_drinks"), CategoryOption("c2", "Salary", TransactionType.INCOME, "cat_income_salary")),
        )
        val tags = PlayedTags()
        content { EditBudgetScreen(form, options, listOf("COP"), onSave = { calls += "save" }, onDelete = null, tags = tags) }
        compose.onNodeWithTag("bud-name").performTextInput("Food")
        tap("bud-period-one_time")
        compose.onNodeWithTag("bud-start").assertExists()
        tap("bud-period-weekly")
        typeAmount("bud-amount", "300000")
        tap("bud-categories")
        // The transaction picker, expense categories only, staying open to choose several.
        compose.onNodeWithTag("pick-c2", useUnmergedTree = true).assertDoesNotExist()
        tap("pick-c1")
        compose.onNodeWithTag("category-picker", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("bud-delete").assertDoesNotExist()
        // UI-TAG-001: a tag is created here too, and stays in the budget.
        tap("add-tag")
        compose.onNodeWithTag("tag-name", useUnmergedTree = true).performTextInput("Trip")
        tap("tag-sheet-save")
        tap("confirm-yes")
        assertEquals(listOf("new-1"), form.tagIds.toList())
        val input = (form.input() as RuleResult.Ok).value
        assertEquals(BudgetPeriod.WEEKLY, input.period)
        assertNull(input.startDate)
        assertEquals(30_000_000L, input.amountMinor)
        assertEquals(listOf("c1"), input.categoryIds)
    }

    @Test
    fun `AC-XCT-010-01 a budget name keeps 30 of 31 typed characters`() {
        val form = BudgetForm(NumberFormat.DOT_COMMA).apply { currency = "COP" }
        content { EditBudgetScreen(form, TransactionOptions(), listOf("COP"), onSave = {}, onDelete = null, tags = PlayedTags()) }
        compose.onNodeWithTag("bud-name").performTextInput("a".repeat(31))
        compose.waitForIdle()
        assertEquals("a".repeat(30), form.name)
    }

    @Test
    fun `FR-BUD-004 a budget is filled back with its scope and alerts`() {
        val form = BudgetForm(NumberFormat.COMMA_DOT)
        form.fill(BudgetEntity("b1", "Trip", "Spain", "one_time", "2027-01-01", "2027-01-31", 5_000_00, "EUR", true, false), listOf("c1"), emptyList(), listOf("t1"))
        assertEquals(BudgetPeriod.ONE_TIME, form.period)
        assertEquals("5000.00", form.amount)
        assertEquals(LocalDate.of(2027, 1, 31), form.end)
        assertTrue(form.tendency)
        assertFalse(form.exceeded)
        assertEquals(listOf("t1"), form.tagIds.toList())
    }

    @Test
    fun `FR-GOL-003 each goal shows saved of target and percentage, a reached one says so`() {
        val rows = listOf(
            GoalRow(GoalEntity("g1", "Car", null, 10_000_000_00, "COP", 0, "2027-12-01", "#1565c0", "cat_vehicle_car"), GoalProgress(10_000_000_00, 2_500_000_00), missing = listOf("EUR")),
            GoalRow(GoalEntity("g2", "Trip", null, 1_000_00, "COP", 0, "2027-06-01", "#e91e63", "cat_travel_travel"), GoalProgress(1_000_00, 1_000_00)),
        )
        content { GoalsScreen(rows, onOpen = { calls += it }, onNew = {}) }
        // AC-GOL-003-04: only the goal that leaves something out says it.
        compose.onNodeWithText("Left out, without a stored rate: EUR", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("25 %").assertExists()
        compose.onNodeWithText("2.500.000 COP of 10.000.000 COP").assertExists()
        compose.onNodeWithText("Reached").assertExists()
        tap("goal-g1")
        assertEquals(listOf("g1"), calls)
    }

    @Test
    fun `AC-GOL-012-01 a reached goal is shared as an achievement card with its name, icon and date`() {
        val trip = GoalRow(GoalEntity("g2", "Trip", null, 1_000_00, "COP", 0, "2027-06-01", "#e91e63", "cat_travel_travel"), GoalProgress(1_000_00, 1_000_00))
        val car = GoalRow(GoalEntity("g1", "Car", null, 10_000_000_00, "COP", 0, "2027-12-01", "#1565c0", "cat_vehicle_car"), GoalProgress(10_000_000_00, 2_500_000_00))
        var shared by androidx.compose.runtime.mutableStateOf<GoalRow?>(null)
        content {
            GoalsScreen(listOf(car, trip), onOpen = {}, onNew = {}, onAchievement = { shared = it })
            shared?.let { com.yourfinanceapp.app.ui.common.AchievementCard(goalAchievement(it, today)) }
        }
        compose.onNodeWithTag("goal-share-g1", useUnmergedTree = true).assertDoesNotExist()
        tap("goal-share-g2")
        compose.onNodeWithText("Goal reached").assertExists()
        compose.onNodeWithTag("achievement-amount", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `AC-GOL-012-02 with hidden amounts the achievement shows no amount`() {
        val trip = GoalRow(GoalEntity("g2", "Trip", null, 1_000_00, "COP", 0, "2027-06-01", "#e91e63", "cat_travel_travel"), GoalProgress(1_000_00, 1_000_00))
        content(hide = true) { com.yourfinanceapp.app.ui.common.AchievementCard(goalAchievement(trip, today)) }
        compose.onNodeWithText("Trip").assertExists()
        compose.onNodeWithTag("achievement-amount", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `AC-BUD-008-01 a kept budget offers its achievement with name and period`() {
        val food = BudgetStatus(budget("b1", "Food"), BudgetProgress(1_000_000_00, 0), BudgetProjection(0, 1, 31, atRisk = false),
            com.yourfinanceapp.app.budgets.domain.KeptPeriod(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), 380_000_00))
        val fun_ = BudgetStatus(budget("b2", "Fun"), BudgetProgress(1_000_000_00, 0), BudgetProjection(0, 1, 31, atRisk = false))
        var shared by androidx.compose.runtime.mutableStateOf<BudgetStatus?>(null)
        content {
            BudgetsScreen(listOf(food, fun_), today, onOpen = {}, onNew = {}, onAchievement = { shared = it })
            shared?.let { s -> budgetAchievement(s)?.let { com.yourfinanceapp.app.ui.common.AchievementCard(it) } }
        }
        compose.onNodeWithTag("budget-share-b2", useUnmergedTree = true).assertDoesNotExist()
        tap("budget-share-b1")
        compose.onNodeWithText("Budget kept").assertExists()
        compose.onNodeWithText("380.000 COP of 1.000.000 COP").assertExists()
    }

    @Test
    fun `BR-GOL-003 linking an account replaces the amount typed as saved`() {
        val form = GoalForm(NumberFormat.DOT_COMMA).apply { currency = "COP" }
        val savings = AccountEntity("s1", "Savings", "savings", "", "savings", "COP", "#2e7d32", 0, 0)
        content { EditGoalScreen(form, listOf(savings), listOf("COP"), readOnly = false, onSave = { calls += "save" }, onDelete = null) }
        compose.onNodeWithText("What are you saving for?").assertExists()
        compose.onNodeWithTag("gol-name").performTextInput("House")
        typeAmount("gol-target", "80000000")
        typeAmount("gol-saved", "1000")
        tap("gol-accounts")
        tap("gol-account-list-s1")
        compose.onNodeWithTag("gol-saved").assertDoesNotExist()
        val input = (form.input() as RuleResult.Ok).value
        assertEquals(8_000_000_000L, input.targetMinor)
        assertEquals(0L, input.manualSavedMinor)
        assertEquals(listOf("s1"), input.accountIds)
    }

    @Test
    fun `BR-GOL-006 a shared goal of someone else is only seen`() {
        content { EditGoalScreen(GoalForm(NumberFormat.DOT_COMMA), emptyList(), emptyList(), readOnly = true, onSave = {}, onDelete = {}) }
        compose.onNodeWithTag("goal-read-only").assertExists()
        compose.onNodeWithTag("gol-save").assertDoesNotExist()
        compose.onNodeWithTag("gol-delete").assertDoesNotExist()
    }

    @Test
    fun `ADR-0013 budgets speak the app language`() {
        content("es") { BudgetsScreen(emptyList(), today, onOpen = {}, onNew = {}) }
        compose.onNodeWithText("Bienvenido a presupuestos").assertExists()
    }
}
