package com.yourfinanceapp.app.ui.transactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.yourfinanceapp.app.ui.components.FormSheet
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.ListRow
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.TextSpec
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing

/** The warranty of an expense as the form shows it: "None", or its months and product (UI-WAR-001, FR-WAR-001). */
@Composable
fun WarrantyRow(months: String, product: String, onClick: () -> Unit) {
    val n = months.toIntOrNull()
    val summary = if (n == null) stringResource(R.string.war_none_set)
    else listOf(pluralStringResource(R.plurals.war_months, n, n), product.trim().ifEmpty { stringResource(R.string.war_no_product) }).joinToString(" · ")
    ListRow(stringResource(R.string.war_title), Modifier.testTag("warranty-row"), subtitle = summary, leading = { AppIcon("nav_warranties", null) }, onClick = onClick,
        trailing = { Text(stringResource(if (n == null) R.string.war_add else R.string.action_edit), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) })
}

/** UI-WAR-001: the months of the warranty and what it covers, with "None", "Cancel" and "OK". */
@Composable
fun WarrantyDialog(months: String, product: String, onAccept: (Int, String) -> Unit, onNone: () -> Unit, onCancel: () -> Unit) {
    var chosen by rememberSaveable { mutableIntStateOf(months.toIntOrNull() ?: 12) }
    var name by rememberSaveable { mutableStateOf(product) }
    val keep = keepLanguage()
    FormSheet(onCancel, dirty = chosen != (months.toIntOrNull() ?: 12) || name != product) {
        keep {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().padding(bottom = Spacing.l).testTag("warranty-dialog"),
                verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.war_title), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.war_dialog_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    IconButton({ if (chosen > 1) chosen-- }, Modifier.testTag("warranty-less")) { Text("−", style = MaterialTheme.typography.headlineSmall) }
                    Text(pluralStringResource(R.plurals.war_months, chosen, chosen), Modifier.width(140.dp).testTag("warranty-months-value"), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge)
                    IconButton({ if (chosen < MAX_MONTHS) chosen++ }, Modifier.testTag("warranty-more")) { Text("+", style = MaterialTheme.typography.headlineSmall) }
                }
                Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    listOf(3, 6, 12, 24, 36).forEach { m -> AppChip(pluralStringResource(R.plurals.war_months, m, m), chosen == m, { chosen = m }, Modifier.testTag("warranty-quick-$m")) }
                }
                AppTextField(name, { name = it }, stringResource(R.string.war_product), Modifier.fillMaxWidth().testTag("warranty-product"),
                    hint = stringResource(R.string.war_product_hint), text = TextSpec.name(required = false))
                PrimaryButton(stringResource(R.string.action_ok), { onAccept(chosen, name.trim()) }, Modifier.fillMaxWidth().testTag("warranty-accept"), icon = "act_save")
                SecondaryButton(stringResource(R.string.war_none), onNone, Modifier.fillMaxWidth().testTag("warranty-none"))
                QuietButton(stringResource(R.string.action_cancel), onCancel, Modifier.fillMaxWidth().testTag("warranty-cancel"))
            }
        }
    }
}

/** BR-WAR-001: a warranty lasts from 1 to 120 months. */
private const val MAX_MONTHS = 120
