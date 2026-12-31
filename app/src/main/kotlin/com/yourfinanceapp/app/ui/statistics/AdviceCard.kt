package com.yourfinanceapp.app.ui.statistics

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.shell.StatisticsSection
import com.yourfinanceapp.app.ui.theme.LocalAppColors
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.statistics.Advice
import com.yourfinanceapp.rules.statistics.AdviceTone

/** Where a piece of advice leads, with the icon and the words of that way. */
class AdviceWay(val route: Route, val icon: String, val label: Int)

fun adviceWay(advice: Advice): AdviceWay = when (advice) {
    is Advice.Borrowing, is Advice.Overspending, is Advice.Wants -> AdviceWay(Route.Statistics(StatisticsSection.SPENDING), "nav_spending", R.string.adv_go_spending)
    is Advice.SmallOnes -> AdviceWay(Route.Statistics(StatisticsSection.SPENDING), "nav_spending", R.string.adv_go_small)
    is Advice.PaymentsShort -> AdviceWay(Route.PlannedPayments, "nav_planned_payments", R.string.adv_go_planned)
    is Advice.DebtLoad, is Advice.CardUse -> AdviceWay(Route.Statistics(StatisticsSection.CREDIT), "nav_credit", R.string.adv_go_credit)
    is Advice.BudgetOver, is Advice.BudgetPace -> AdviceWay(Route.Budgets, "nav_budgets", R.string.adv_go_budgets)
    is Advice.NoCushion, is Advice.Saving -> AdviceWay(Route.Goals, "nav_goals", R.string.adv_go_goals)
    Advice.RecordIncome -> AdviceWay(Route.NewTransaction(type = "income"), "nav_cash_flow", R.string.adv_go_income)
}

/** What the advice says and why, with its figures; hidden amounts stay hidden (BR-SET-002). */
@Composable
fun adviceTexts(advice: Advice): Pair<String, String> {
    val display = LocalDisplay.current
    val local = display.localCurrency
    fun money(minor: Long, currency: String = local) = display.shown(minor, currency)
    return when (advice) {
        is Advice.Borrowing -> stringResource(R.string.adv_borrowing) to
            stringResource(R.string.adv_borrowing_why, advice.days, money(advice.expensesMinor), money(advice.incomeMinor), money(advice.borrowedMinor))
        is Advice.PaymentsShort -> stringResource(R.string.adv_payments) to
            if (advice.cardsMinor > 0) stringResource(R.string.adv_payments_cards_why, money(advice.paymentsMinor), money(advice.reachMinor), money(advice.missingMinor), money(advice.cardsMinor))
            else stringResource(R.string.adv_payments_why, money(advice.paymentsMinor), money(advice.reachMinor), money(advice.missingMinor))
        is Advice.Overspending -> stringResource(R.string.adv_overspending) to stringResource(R.string.adv_overspending_why, advice.days, money(advice.excessMinor))
        is Advice.DebtLoad -> stringResource(R.string.adv_debt_load) to stringResource(R.string.adv_debt_load_why, display.decimal(advice.percent, 0))
        is Advice.CardUse -> stringResource(R.string.adv_card_use) to
            stringResource(R.string.adv_card_use_why, money(advice.credit.debtMinor), money(advice.credit.limitMinor), display.decimal(advice.credit.percent, 0))
        is Advice.BudgetOver -> stringResource(R.string.adv_budget_over, advice.name) to stringResource(R.string.adv_budget_over_why, money(advice.excessMinor, advice.currency))
        is Advice.BudgetPace -> stringResource(R.string.adv_budget_pace, advice.name) to
            pluralStringResource(R.plurals.adv_budget_pace_why, advice.daysLeft, money(advice.leftMinor, advice.currency), advice.daysLeft, money(advice.perDayMinor, advice.currency))
        is Advice.NoCushion -> stringResource(R.string.adv_cushion) to pluralStringResource(R.plurals.adv_cushion_why, advice.days, advice.days, money(advice.monthMinor))
        Advice.RecordIncome -> stringResource(R.string.adv_income) to stringResource(R.string.adv_income_why)
        is Advice.Wants -> stringResource(R.string.adv_wants) to stringResource(R.string.adv_wants_why, display.decimal(advice.percent, 0), advice.days)
        is Advice.SmallOnes -> stringResource(R.string.adv_small) to stringResource(R.string.adv_small_why, advice.count, money(advice.totalMinor), money(advice.yearlyMinor))
        is Advice.Saving -> stringResource(R.string.adv_saving) to stringResource(R.string.adv_saving_why, display.decimal(advice.percent, 0), advice.days)
    }
}

/** UI-STA-002: what to do, why, and where to do it. [onHide] hides it for a while; [more] is what the home adds. */
@Composable
fun AdviceCard(advice: Advice, onOpen: (Route) -> Unit, modifier: Modifier = Modifier, onHide: (() -> Unit)? = null, more: @Composable () -> Unit = {}) {
    val colors = LocalAppColors.current
    val tint: Color = when (advice.tone) { AdviceTone.URGENT -> colors.expense; AdviceTone.CARE -> MaterialTheme.colorScheme.primary; AdviceTone.GOOD -> colors.income }
    val (title, why) = adviceTexts(advice)
    val way = adviceWay(advice)
    AppCard(modifier.fillMaxWidth().testTag("advice-${advice.key}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(way.icon, null, tint = tint)
            Text(title, Modifier.weight(1f).padding(horizontal = Spacing.s), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (onHide != null) IconButton(onHide, Modifier.size(40.dp).testTag("advice-hide-${advice.key}")) { AppIcon("act_close", stringResource(R.string.adv_hide)) }
        }
        Text(why, Modifier.testTag("advice-why-${advice.key}"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        QuietButton(stringResource(way.label), { onOpen(way.route) }, Modifier.testTag("advice-go-${advice.key}"))
        more()
    }
}
