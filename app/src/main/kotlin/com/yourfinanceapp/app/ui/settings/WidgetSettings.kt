package com.yourfinanceapp.app.ui.settings

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.guarded
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.widget.RecordWidget
import com.yourfinanceapp.app.widget.SummaryWidget

/** UI-HOM-009: the two widgets; [onAdd] is null when the phone only lets the user add them by hand. */
@Composable
fun WidgetSection(onAdd: ((Class<*>) -> Unit)?) {
    Text(stringResource(R.string.widget_section), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = Spacing.s))
    if (onAdd == null) {
        Text(stringResource(R.string.widget_by_hand), Modifier.testTag("widget-by-hand"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    WidgetOption("nav_balance", R.string.widget_summary_name, R.string.widget_summary_description, "widget-summary") { onAdd(SummaryWidget::class.java) }
    WidgetOption("act_add", R.string.widget_record_name, R.string.widget_record_description, "widget-record") { onAdd(RecordWidget::class.java) }
}

@Composable
private fun WidgetOption(icon: String, title: Int, description: Int, tag: String, onClick: () -> Unit) {
    AppCard(Modifier.fillMaxWidth().testTag(tag), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(Spacing.m))
            Column(Modifier.weight(1f)) {
                Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(description), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** The phone asks where to put it and confirms by itself. */
@Composable
fun WidgetSectionRoute() {
    val context = LocalContext.current.applicationContext
    val manager = remember(context) { AppWidgetManager.getInstance(context) }
    val supported = remember(manager) { guarded("widget support", false) { manager?.isRequestPinAppWidgetSupported == true } }
    WidgetSection(if (supported) { widget -> guarded("add widget", Unit) { manager.requestPinAppWidget(ComponentName(context, widget), null, null) } } else null)
}
