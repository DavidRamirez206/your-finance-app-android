package com.yourfinanceapp.app.ui.warranties

import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.DataChanges
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.EmptyState
import com.yourfinanceapp.app.ui.home.longDate
import com.yourfinanceapp.app.ui.notifications.NotifyOff
import com.yourfinanceapp.app.ui.notifications.canNotify
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.warranties.domain.WarrantyRow
import com.yourfinanceapp.app.warranties.domain.WarrantyUseCases
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import com.yourfinanceapp.rules.notification.NotificationType

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class WarrantiesViewModel @Inject constructor(db: AppDatabase, warranties: WarrantyUseCases) : ViewModel() {
    /** Recomputed with every change of the history, so a new warranty shows at once (FR-WAR-002). */
    val rows: StateFlow<List<WarrantyRow>?> = DataChanges.observe(db).mapLatest { warranties.list() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

/** FR-WAR-002, FR-WAR-005: the warranties of the user's expenses, active first and soonest to expire first. */
@Composable
fun WarrantiesScreen(rows: List<WarrantyRow>, onOpen: (String) -> Unit, reminders: List<Int>? = null, remindersOn: Boolean = true, onReminders: () -> Unit = {}) {
    // DEC-204: when the user is reminded, changed from here as in the notification settings.
    val remindersRow: @Composable () -> Unit = {
        reminders?.let { d ->
            Column {
                com.yourfinanceapp.app.ui.components.ListRow(stringResource(R.string.war_reminders_title), Modifier.testTag("war-reminders-open"),
                    subtitle = if (remindersOn) com.yourfinanceapp.app.ui.notifications.warrantyDaysLabel(d) else stringResource(R.string.war_reminders_off), leading = { com.yourfinanceapp.app.ui.components.AppIcon("nav_notifications", null) },
                    enabled = canNotify(NotificationType.WARRANTIES), onClick = onReminders)
                // FR-NOT-008: reminders nobody would see cannot be set.
                NotifyOff(NotificationType.WARRANTIES)
            }
        }
    }
    if (rows.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(Spacing.l).testTag("warranties"), verticalArrangement = Arrangement.Center) {
            EmptyState("nav_warranties", stringResource(R.string.war_empty_title), stringResource(R.string.war_empty_body))
            remindersRow()
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize().testTag("warranties"), contentPadding = androidx.compose.foundation.layout.PaddingValues(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        item { Text(stringResource(R.string.war_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        item { remindersRow() }
        items(rows, key = { it.transactionId }) { row -> WarrantyCard(row) { onOpen(row.transactionId) } }
    }
}

@Composable
private fun WarrantyCard(row: WarrantyRow, onClick: () -> Unit) {
    AppCard(Modifier.fillMaxWidth().testTag("warranty-${row.transactionId}"), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon("nav_warranties", null)
            Spacer(Modifier.width(Spacing.m))
            Column(Modifier.weight(1f)) {
                Text(row.product ?: stringResource(R.string.war_no_product), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                row.store?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                Text(stringResource(if (row.active) R.string.war_until else R.string.war_ended, longDate(row.expiryDate.toString())), style = MaterialTheme.typography.bodySmall)
            }
            Column(horizontalAlignment = Alignment.End) {
                val color = if (row.active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                Text(stringResource(if (row.active) R.string.war_active else R.string.war_expired), Modifier.clip(CircleShape).background(color.copy(alpha = 0.15f)).padding(horizontal = Spacing.s, vertical = dp4()).testTag("warranty-state-${row.transactionId}"),
                    style = MaterialTheme.typography.labelMedium, color = color)
                if (row.active) Text(if (row.daysLeft == 0L) stringResource(R.string.war_last_day) else pluralStringResource(R.plurals.war_days_left, row.daysLeft.toInt(), row.daysLeft.toInt()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun dp4() = androidx.compose.ui.unit.Dp(2f)

@Composable
fun WarrantiesRoute(model: WarrantiesViewModel = viewModel(), notifications: com.yourfinanceapp.app.ui.notifications.NotificationsViewModel = viewModel()) {
    val rows by model.rows.collectAsState()
    val preferences by notifications.preferences.collectAsState()
    val open = com.yourfinanceapp.app.ui.transactions.LocalOpenTransaction.current
    val notice = com.yourfinanceapp.app.ui.common.LocalNotice.current
    var choosing by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    val navigator = com.yourfinanceapp.app.ui.common.LocalNavigator.current
    val preference = preferences.firstOrNull { it.type == com.yourfinanceapp.rules.notification.NotificationType.WARRANTIES }
    val days = preference?.days
    val on = preference?.enabled != false
    WarrantiesScreen(rows ?: return, onOpen = { id -> open?.invoke(id) }, reminders = days, remindersOn = on,
        // Turned off, choosing the days would change nothing: they are turned on where every notification is.
        onReminders = { if (on) choosing = true else navigator.open(com.yourfinanceapp.app.ui.shell.Route.NotificationSettings) })
    if (choosing && canNotify(NotificationType.WARRANTIES)) com.yourfinanceapp.app.ui.notifications.WarrantyRemindersSheet(days.orEmpty(), onSave = { d ->
        choosing = false
        notifications.setWarrantyDays(d) { r -> notice.show(com.yourfinanceapp.app.core.ActionMessages.of(com.yourfinanceapp.app.core.Action.NOTIFICATION_SETTINGS_SAVED, r), r is com.yourfinanceapp.rules.RuleResult.Rejected) }
    }, onDismiss = { choosing = false })
}
