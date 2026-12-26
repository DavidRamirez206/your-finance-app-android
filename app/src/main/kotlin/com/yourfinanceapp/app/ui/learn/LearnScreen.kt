package com.yourfinanceapp.app.ui.learn

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.common.LocalNavigator
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.shell.StatisticsSection
import com.yourfinanceapp.app.ui.theme.Spacing

/** One idea about money, in plain words: what it is, an example, and where the app uses it (FR-XCT-013). */
data class Lesson(val key: String, val icon: String, val title: Int, val body: Int, val example: Int, val action: Int, val route: Route)

/** From the first thing a new user meets to what they need later. */
val LESSONS = listOf(
    Lesson("available", "nav_balance", R.string.learn_available, R.string.learn_available_body, R.string.learn_available_example, R.string.menu_home, Route.Home),
    Lesson("transfer", "nav_accounts", R.string.learn_transfer, R.string.learn_transfer_body, R.string.learn_transfer_example, R.string.menu_accounts, Route.Accounts),
    Lesson("importance", "nav_spending", R.string.learn_importance, R.string.learn_importance_body, R.string.learn_importance_example, R.string.menu_spending, Route.Statistics(StatisticsSection.SPENDING)),
    Lesson("budget", "nav_budgets", R.string.learn_budget, R.string.learn_budget_body, R.string.learn_budget_example, R.string.menu_budgets, Route.Budgets),
    Lesson("planned", "nav_planned_payments", R.string.learn_planned, R.string.learn_planned_body, R.string.learn_planned_example, R.string.menu_planned_payments, Route.PlannedPayments),
    Lesson("cushion", "nav_goals", R.string.learn_cushion, R.string.learn_cushion_body, R.string.learn_cushion_example, R.string.menu_goals, Route.Goals),
    Lesson("saving", "nav_goals", R.string.learn_saving, R.string.learn_saving_body, R.string.learn_saving_example, R.string.menu_goals, Route.Goals),
    Lesson("card", "nav_credit", R.string.learn_card, R.string.learn_card_body, R.string.learn_card_example, R.string.menu_credit, Route.Statistics(StatisticsSection.CREDIT)),
    Lesson("interest", "act_currency", R.string.learn_interest, R.string.learn_interest_body, R.string.learn_interest_example, R.string.menu_planned_payments, Route.PlannedPayments),
    Lesson("borrowing", "nav_debts", R.string.learn_borrowing, R.string.learn_borrowing_body, R.string.learn_borrowing_example, R.string.menu_debts, Route.Debts),
    Lesson("net_worth", "nav_assets", R.string.learn_net_worth, R.string.learn_net_worth_body, R.string.learn_net_worth_example, R.string.menu_assets, Route.Statistics(StatisticsSection.ASSETS)),
)

/** UI-XCT-011: the ideas, one open at a time. */
@Composable
fun LearnScreen(onOpen: (Route) -> Unit) {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize().testTag("learn"), contentPadding = PaddingValues(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        item(key = "intro") { Text(stringResource(R.string.learn_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(LESSONS, key = { it.key }) { lesson ->
            val shown = open == lesson.key
            AppCard(Modifier.fillMaxWidth().testTag("lesson-${lesson.key}"), onClick = { open = lesson.key.takeIf { !shown } }) {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(lesson.icon, null, tint = MaterialTheme.colorScheme.primary)
                    Text(stringResource(lesson.title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    AppIcon(if (shown) "act_collapse" else "act_expand", null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                AnimatedVisibility(shown) {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        Text(stringResource(lesson.body), style = MaterialTheme.typography.bodyMedium)
                        Text(stringResource(lesson.example), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        QuietButton(stringResource(R.string.learn_open, stringResource(lesson.action)), { onOpen(lesson.route) }, Modifier.testTag("lesson-open-${lesson.key}"))
                    }
                }
            }
        }
    }
}

@Composable
fun LearnRoute() {
    val navigator = LocalNavigator.current
    LearnScreen(onOpen = navigator::open)
}
