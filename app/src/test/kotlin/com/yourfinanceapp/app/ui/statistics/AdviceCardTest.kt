package com.yourfinanceapp.app.ui.statistics

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import com.yourfinanceapp.app.statistics.domain.AdviceView
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.home.HomeActions
import com.yourfinanceapp.app.ui.home.HomeScreen
import com.yourfinanceapp.app.ui.home.HomeState
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.shell.StatisticsSection
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.rules.money.NumberFormat
import com.yourfinanceapp.rules.statistics.Advice
import com.yourfinanceapp.rules.statistics.Utilization
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The words of each piece of advice, where it leads and how it is hidden (FR-STA-027). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class AdviceCardTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private val every = listOf(
        Advice.Borrowing(90, 270_000_000, 240_000_000, 20_000_000), Advice.PaymentsShort(200_000_000, 185_000_000), Advice.Overspending(90, 30_000_000), Advice.DebtLoad(BigDecimal("55.4")),
        Advice.CardUse(Utilization(BigDecimal("55"), 110_000_000, 200_000_000)), Advice.BudgetOver("b1", "Food", 50_000, "USD"), Advice.BudgetPace("b2", "Fun", 40_000, 20, "COP"),
        Advice.NoCushion(10, 90_000_000), Advice.RecordIncome, Advice.Wants(BigDecimal("45"), 90), Advice.SmallOnes(30, 11_000_000, 129_000_000), Advice.Saving(BigDecimal("20.0"), 90),
    )

    private fun content(language: String = "en", hide: Boolean = false, body: @androidx.compose.runtime.Composable () -> Unit) = compose.setContent {
        Localized(language) {
            CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.DOT_COMMA, hide, "COP", language)) { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { body() } }
        }
    }

    private fun all(language: String = "en", hide: Boolean = false) = content(language, hide) {
        Column(Modifier.verticalScroll(rememberScrollState())) { every.forEach { one -> AdviceCard(one, { calls += it.toString() }, onHide = { calls += "hide:${one.key}" }) } }
    }

    private fun tap(tag: String) { compose.onNodeWithTag(tag, useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick); compose.waitForIdle() }
    private fun reads(text: String) = compose.onNodeWithText(text, useUnmergedTree = true).assertExists()

    @Test
    fun `AC-STA-027-11 the payments that are not covered say how much of them the cards ask for`() {
        content { AdviceCard(Advice.PaymentsShort(200_000_000, 185_000_000, cardsMinor = 60_000_000), {}) }
        reads("Up to 30 days from now you have payments for 2.000.000 COP and can count on 1.850.000 COP, pockets included: 150.000 COP are missing. Of those payments, your cards ask for 600.000 COP for what is not in installments. If you expect an income, add it as a planned payment")
    }

    @Test
    fun `AC-STA-027-08 each piece of advice says why with its figures`() {
        all()
        reads("You borrow to cover your expenses")
        reads("In the last 90 days you spent 2.700.000 COP, earned 2.400.000 COP and borrowed 200.000 COP. What you borrow also has to be paid back: before borrowing again, look for an expense you can lower")
        reads("Of every 100 you earn, 55 go to paying debts. Above 43 it is hard to keep up: finish one before taking another")
        reads("You owe 1.100.000 COP of a limit of 2.000.000 COP, 55 %. Try to stay under 30 % to keep room for an emergency")
        reads("You went over the budget Food")
        reads("You have spent 500,00 USD more than you set yourself. See which expenses can wait for the next period")
        reads("You have 400 COP left for 20 days: about 20 COP a day")
        reads("You kept 20 % of what you earned in the last 90 days. Put it in a goal or pay off a debt before it gets spent")
    }

    @Test
    fun `AC-STA-027-08 the same in Spanish, each leading to where something can be done`() {
        all("es")
        reads("Pides prestado para cubrir tus gastos")
        reads("De aquí a 30 días tienes pagos por 2.000.000 COP y cuentas con 1.850.000 COP, incluidos tus bolsillos: te faltan 150.000 COP. Si esperas un ingreso, agrégalo como pago planificado")
        reads("Lo que tienes disponible y en bolsillos cubre 10 días de tus gastos. Aparta algo cada vez que ganes, hasta juntar un mes de ellos: 900.000 COP")
        reads("En los últimos 30 días fueron 30 y sumaron 110.000 COP. A este ritmo son 1.290.000 COP en un año: prueba a quitar la mitad")
        every.forEach { tap("advice-go-${it.key}") }
        val spending = Route.Statistics(StatisticsSection.SPENDING)
        val credit = Route.Statistics(StatisticsSection.CREDIT)
        assertEquals(
            listOf(spending, Route.PlannedPayments, spending, credit, credit, Route.Budgets, Route.Budgets, Route.Goals, Route.NewTransaction(type = "income"), spending, spending, Route.Goals).map { it.toString() }, calls,
        )
        calls.clear()
        tap("advice-hide-budget_pace:b2")
        assertEquals(listOf("hide:budget_pace:b2"), calls)
    }

    @Test
    fun `AC-STA-027-10 with hidden amounts no figure of money can be read`() {
        all(hide = true)
        listOf(",00", "COP", "USD").forEach { compose.onAllNodesWithText(it, substring = true, useUnmergedTree = true).assertCountEquals(0) }
        reads("You went over the budget Food")
    }

    @Test
    fun `AC-STA-027-09 the area lists the advice, says when there is none and brings the hidden ones back`() {
        var shown by androidx.compose.runtime.mutableStateOf(AdviceView(every.take(2), hidden = 3))
        content {
            StatisticsScreen(StatisticsSection.ADVICE, emptyList(), StatisticsActions(onAdvice = { calls += "go" }, onHideAdvice = { calls += "hide:${it.key}" }, onHiddenAdvice = { calls += "all" }), advice = shown)
        }
        tap("advice-go-borrowing"); tap("advice-hide-payments_short"); tap("advice-show-hidden")
        assertEquals(listOf("go", "hide:payments_short", "all"), calls)
        reads("Show the hidden ones (3)")
        shown = AdviceView()
        compose.waitForIdle()
        reads("Nothing to correct for now")
        shown = AdviceView(enoughDays = false)
        compose.waitForIdle()
        reads("With 30 days of transactions there will be advice about what you earn and spend")
    }

    @Test
    fun `AC-STA-027-08 the home shows the most pressing one and the way to the others`() {
        var advice by androidx.compose.runtime.mutableStateOf(every.take(3))
        content { HomeScreen(HomeState(loading = false, advice = advice), HomeActions(onAdvice = { calls += it.toString() }, onHideAdvice = { calls += "hide:${it.key}" })) }
        reads("You borrow to cover your expenses")
        compose.onNodeWithTag("advice-payments_short", useUnmergedTree = true).assertDoesNotExist()
        tap("advice-all"); tap("advice-hide-borrowing")
        assertEquals(listOf(Route.Statistics(StatisticsSection.ADVICE).toString(), "hide:borrowing"), calls)
        advice = every.take(1)
        compose.waitForIdle()
        compose.onNodeWithTag("advice-all", useUnmergedTree = true).assertDoesNotExist()
        advice = emptyList()
        compose.waitForIdle()
        compose.onNodeWithTag("advice-borrowing", useUnmergedTree = true).assertDoesNotExist()
    }
}
