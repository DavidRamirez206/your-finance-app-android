package com.yourfinanceapp.app.ui.sync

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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.OutboxEntity
import com.yourfinanceapp.app.core.db.OutboxState
import com.yourfinanceapp.app.core.sync.OutboxUploader
import com.yourfinanceapp.app.core.sync.UploadWorker
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.EmptyState
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.home.shortDate
import com.yourfinanceapp.app.ui.theme.Spacing
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class PendingChangesViewModel @Inject constructor(db: AppDatabase, private val uploader: OutboxUploader) : ViewModel() {
    val changes: StateFlow<List<OutboxEntity>?> = db.outbox().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    fun retry(position: Long, then: () -> Unit) = viewModelScope.launch { uploader.retry(position); then() }
    fun discard(position: Long, then: () -> Unit) = viewModelScope.launch { uploader.discard(position); then() }
}

/** The kind of change, in words, from its command. */
fun changeLabel(type: String): Int = when {
    type.contains("Transaction") || type.contains("Occurrence") -> R.string.pending_kind_transaction
    type.contains("Debt") -> R.string.pending_kind_debt
    type.contains("Account") -> R.string.pending_kind_account
    type.contains("Counterparty") -> R.string.pending_kind_person
    type.contains("Category") -> R.string.pending_kind_category
    type.contains("Tag") -> R.string.pending_kind_tag
    type.contains("Budget") -> R.string.pending_kind_budget
    type.contains("Goal") -> R.string.pending_kind_goal
    type.contains("Planned") -> R.string.pending_kind_planned
    else -> R.string.pending_kind_setting
}

/**
 * BR-XCT-005, FR-XCT-005: the changes still to upload, in order. A stopped one says why and can be sent again
 * or given up, so the ones after it continue.
 */
@Composable
fun PendingChangesScreen(changes: List<OutboxEntity>?, zone: String, onRetry: (Long) -> Unit, onDiscard: (Long) -> Unit) {
    LazyColumn(Modifier.fillMaxSize().testTag("pending-changes"), contentPadding = PaddingValues(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        item { Text(stringResource(R.string.pending_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (changes != null && changes.isEmpty()) item { EmptyState("act_sync", stringResource(R.string.pending_empty_title), stringResource(R.string.pending_empty_body)) {} }
        items(changes.orEmpty(), key = { it.position }) { change ->
            val stopped = change.state == OutboxState.FAILED
            AppCard(Modifier.fillMaxWidth().testTag("pending-${change.position}")) {
                Text(stringResource(changeLabel(change.type)), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Text(shortDate(change.recordedAt, zone), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (stopped) {
                    val reason = change.failureRuleId?.let { UserMessages.refusal(it, change.failureMessageKey) } ?: R.string.pending_upload_failed
                    Text(stringResource(reason), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("pending-reason-${change.position}"))
                    val canDiscard = com.yourfinanceapp.app.core.sync.OutboxUploader.discardable(change, changes.orEmpty())
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        PrimaryButton(stringResource(R.string.pending_retry), { onRetry(change.position) }, Modifier.weight(1f).testTag("pending-retry-${change.position}"), icon = "act_sync")
                        if (canDiscard) SecondaryButton(stringResource(R.string.pending_discard), { onDiscard(change.position) }, Modifier.weight(1f).testTag("pending-discard-${change.position}"), icon = "act_delete")
                    }
                    if (!canDiscard) Text(stringResource(R.string.pending_chained), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("pending-chained-${change.position}"))
                } else {
                    Text(stringResource(R.string.pending_waiting), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
fun PendingChangesRoute(model: PendingChangesViewModel = viewModel()) {
    val changes by model.changes.collectAsState()
    val context = LocalContext.current
    var discarding by remember { mutableStateOf<Long?>(null) }
    PendingChangesScreen(changes, ZoneId.systemDefault().id, onRetry = { model.retry(it) { UploadWorker.schedule(context) } }, onDiscard = { discarding = it })
    discarding?.let { position ->
        ConfirmDialog(stringResource(R.string.pending_discard_confirm), stringResource(R.string.pending_discard_body), stringResource(R.string.pending_discard), stringResource(R.string.action_cancel),
            onConfirm = { discarding = null; model.discard(position) { UploadWorker.schedule(context) } }, onDismiss = { discarding = null }, destructive = true)
    }
}
