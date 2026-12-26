package com.yourfinanceapp.app.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.home.domain.FirstStep
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.theme.Spacing

/** Where each first step is taken; the ones after the account need it, so they lead to it until there is one. */
fun stepRoute(step: FirstStep, done: Set<FirstStep>): Route = when {
    FirstStep.ACCOUNT !in done || step == FirstStep.ACCOUNT -> Route.EditAccount()
    step == FirstStep.TRANSACTION -> Route.NewTransaction()
    step == FirstStep.PLANNED -> Route.EditPlanned()
    else -> Route.EditBudget()
}

private fun stepTexts(step: FirstStep): Pair<Int, Int> = when (step) {
    FirstStep.ACCOUNT -> R.string.steps_account to R.string.steps_account_why
    FirstStep.TRANSACTION -> R.string.steps_transaction to R.string.steps_transaction_why
    FirstStep.PLANNED -> R.string.steps_planned to R.string.steps_planned_why
    FirstStep.BUDGET -> R.string.steps_budget to R.string.steps_budget_why
}

/** UI-HOM-010: the first steps of a new user, each checked once taken. */
@Composable
fun FirstStepsCard(done: Set<FirstStep>, onOpen: (Route) -> Unit, onHide: () -> Unit) {
    AppCard(Modifier.fillMaxWidth().testTag("first-steps")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.steps_title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            IconButton(onHide, Modifier.testTag("steps-hide")) { AppIcon("act_close", stringResource(R.string.steps_hide), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        FirstStep.entries.forEach { step ->
            val taken = step in done
            val (title, why) = stepTexts(step)
            val row = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
            Row(
                (if (taken) row else row.clickable { onOpen(stepRoute(step, done)) }).testTag("step-${step.code}").padding(vertical = Spacing.s),
                horizontalArrangement = Arrangement.spacedBy(Spacing.m), verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon(if (taken) "act_check" else "act_add", if (taken) stringResource(R.string.steps_done) else null, tint = if (taken) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f)) {
                    Text(stringResource(title), style = MaterialTheme.typography.bodyLarge, color = if (taken) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                    if (!taken) Text(stringResource(why), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        QuietButton(stringResource(R.string.steps_learn), { onOpen(Route.Learn) }, Modifier.testTag("steps-learn"))
    }
}
