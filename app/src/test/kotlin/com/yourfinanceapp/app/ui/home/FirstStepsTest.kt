package com.yourfinanceapp.app.ui.home

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.budgets.domain.BudgetInput
import com.yourfinanceapp.app.budgets.domain.BudgetUseCases
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.home.domain.FirstStep
import com.yourfinanceapp.app.home.domain.FirstSteps
import com.yourfinanceapp.app.statistics.domain.StatisticsSource
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.learn.LESSONS
import com.yourfinanceapp.app.ui.learn.LearnScreen
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.rules.budget.BudgetPeriod
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Which first steps were taken, from what is on the device (FR-HOM-016). */
class FirstStepsTest : SharedThingsTest() {
    private val steps by lazy { FirstSteps(ApplicationProvider.getApplicationContext(), db) }

    @Test
    fun `AC-HOM-016-01 each step is checked once taken, and the last one ends the guide`() = runBlocking {
        me()
        assertEquals(emptySet(), steps.view())
        val wallet = account("Wallet", balance = 100_000_000)
        assertEquals(setOf(FirstStep.ACCOUNT), steps.view())
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 1_000_000, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH)))
        db.plans().upsertPayment(PlannedPaymentEntity(id = "rent", type = "expense", name = "Rent", categoryId = groceries, accountId = wallet, amountMinor = 6_000_000, currency = "COP", paymentMethod = "cash", paymentDate = "2026-04-01"))
        assertEquals(setOf(FirstStep.ACCOUNT, FirstStep.TRANSACTION, FirstStep.PLANNED), steps.view())
        val source = StatisticsSource(db, DeviceRates(db), clock)
        ok(BudgetUseCases(db, Outbox(db.outbox()), clock, DeviceRates(db), source).create(BudgetInput(name = "Food", period = BudgetPeriod.MONTHLY, amountMinor = 1_000_000, currency = "COP", categoryIds = listOf(groceries))))
        assertNull(steps.view())
    }

    @Test
    fun `AC-HOM-016-02 hidden, they do not come back`() = runBlocking {
        me()
        steps.hide()
        assertNull(steps.view())
        assertNull(FirstSteps(ApplicationProvider.getApplicationContext(), db).view())
    }
}

/** The card of the first steps and the lessons, as the user reads them (FR-HOM-016, FR-XCT-013). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h2400dp")
class GuideScreensTest {
    @get:Rule
    val compose = createComposeRule()
    private val calls = mutableListOf<Any>()

    private fun content(language: String, body: @androidx.compose.runtime.Composable () -> Unit) = compose.setContent {
        Localized(language) {
            CompositionLocalProvider(LocalDisplay provides Display(language = language)) { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { body() } }
        }
    }
    private fun tap(tag: String) { compose.onNodeWithTag(tag, useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick); compose.waitForIdle() }

    @Test
    fun `AC-HOM-016-01 without an account every step leads to it, and then each to its own`() {
        val done = androidx.compose.runtime.mutableStateOf(emptySet<FirstStep>())
        content("es") { HomeScreen(HomeState(loading = false, steps = done.value), HomeActions(onStep = { calls += it }, onHideSteps = { calls += "hide" })) }
        tap("step-budget"); tap("step-account")
        assertEquals(listOf<Any>(Route.EditAccount(), Route.EditAccount()), calls)
        calls.clear()
        done.value = setOf(FirstStep.ACCOUNT)
        compose.waitForIdle()
        compose.onNodeWithTag("step-account", useUnmergedTree = true).assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
        compose.onNodeWithText("Ponle un límite a tus gastos", useUnmergedTree = true).assertExists()
        listOf("step-transaction", "step-planned", "step-budget", "steps-learn", "steps-hide").forEach(::tap)
        assertEquals(listOf(Route.NewTransaction(), Route.EditPlanned(), Route.EditBudget(), Route.Learn, "hide"), calls)
    }

    @Test
    fun `AC-HOM-016-02 without steps left there is no card`() {
        content("en") { HomeScreen(HomeState(loading = false), HomeActions()) }
        compose.onNodeWithTag("first-steps", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `AC-XCT-013-01 each idea opens with its example and leads to where the app uses it`() {
        content("es") { LearnScreen(onOpen = { calls += it }) }
        LESSONS.forEach { lesson ->
            compose.onNodeWithTag("lesson-open-${lesson.key}", useUnmergedTree = true).assertDoesNotExist()
            tap("lesson-${lesson.key}")
            tap("lesson-open-${lesson.key}")
        }
        assertEquals(LESSONS.map { it.route as Any }, calls)
        // One open at a time, and touching it again closes it.
        compose.onNodeWithTag("lesson-open-available", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Ejemplo: tienes 2.000 y debes 500. Tu patrimonio es 1.500", useUnmergedTree = true).assertExists()
        tap("lesson-net_worth")
        compose.onNodeWithTag("lesson-open-net_worth", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `BR-SET-001 turning the phone keeps the idea that was open`() {
        val turned = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        turned.setContent { Localized("en") { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { LearnScreen(onOpen = {}) } } }
        tap("lesson-net_worth")
        turned.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("lesson-open-net_worth", useUnmergedTree = true).assertExists()
    }
}
