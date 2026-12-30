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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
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
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.EmptyState
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.theme.Spacing
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class PendingChangesViewModel @Inject constructor(db: AppDatabase, private val uploader: OutboxUploader, private val giveUp: GiveUpQuestion) : ViewModel() {
    val changes: StateFlow<List<OutboxEntity>?> = db.outbox().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** What each change is, by its position. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val named: StateFlow<Map<Long, WaitingChange>> = db.outbox().observeAll().mapLatest { queue -> queue.associate { it.position to giveUp.describe(it) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())
    fun retry(position: Long, then: () -> Unit) = viewModelScope.launch { uploader.retry(position); then() }
    val asked: StateFlow<GiveUp?> = giveUp.asked
    fun askToDiscard(position: Long) = viewModelScope.launch { giveUp.ask(position) }
    fun keep() = giveUp.dismiss()
    fun discard(then: () -> Unit) = viewModelScope.launch { if (giveUp.accept()) then() }
}

/** The kind of change, in words, from its command. */
fun changeLabel(type: String): Int = when {
    type.startsWith("SetHome") || type == "SetCardPeriod" -> R.string.pending_kind_setting
    type == "PayCard" -> R.string.trx_origin_card
    type.contains("Transaction") || type.contains("Occurrence") || type == "RefundExpense" || type == "RecordCardCashback" -> R.string.pending_kind_transaction
    type.contains("Debt") || type.contains("Part") || type == "ShareWithPerson" -> R.string.pending_kind_debt
    type.contains("Pocket") -> R.string.pending_kind_pocket
    type.contains("Shopping") -> R.string.shp_detail_title
    type.contains("Card") -> R.string.sample_card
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
 * or given up, with the ones that depend on it (DEC-286), so the rest continue.
 */
@Composable
fun PendingChangesScreen(changes: List<OutboxEntity>?, zone: String, onRetry: (Long) -> Unit, onDiscard: (Long) -> Unit, named: Map<Long, WaitingChange> = emptyMap()) {
    LazyColumn(Modifier.fillMaxSize().testTag("pending-changes"), contentPadding = PaddingValues(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        item { Text(stringResource(R.string.pending_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (changes != null && changes.isEmpty()) item { EmptyState("act_sync", stringResource(R.string.pending_empty_title), stringResource(R.string.pending_empty_body)) {} }
        items(changes.orEmpty(), key = { it.position }) { change ->
            val stopped = change.state == OutboxState.FAILED
            AppCard(Modifier.fillMaxWidth().testTag("pending-${change.position}")) {
                ChangeLines(named[change.position] ?: WaitingChange(change.position, change.type, change.recordedAt), zone)
                if (stopped) {
                    val reason = UserMessages.uploadReason(change.failureRuleId, change.failureMessageKey, failed = true)
                    Text(stringResource(reason), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("pending-reason-${change.position}"))
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        PrimaryButton(stringResource(R.string.pending_retry), { onRetry(change.position) }, Modifier.weight(1f).testTag("pending-retry-${change.position}"), icon = "act_sync")
                        SecondaryButton(stringResource(R.string.pending_discard), { onDiscard(change.position) }, Modifier.weight(1f).testTag("pending-discard-${change.position}"), icon = "act_delete")
                    }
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
    val asked by model.asked.collectAsState()
    val zone = ZoneId.systemDefault().id
    val named by model.named.collectAsState()
    val notice = LocalNotice.current
    PendingChangesScreen(changes, zone, named = named, onRetry = { model.retry(it) { UploadWorker.schedule(context) } }, onDiscard = { model.askToDiscard(it) })
    asked?.let { GiveUpDialog(it, zone, onConfirm = { model.discard { UploadWorker.schedule(context); notice.show(it.done, false) } }, onDismiss = model::keep) }
}
