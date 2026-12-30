package com.yourfinanceapp.app.ui.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.OutboxEntity
import com.yourfinanceapp.app.core.sync.OutboxUploader
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.home.AmountIn
import com.yourfinanceapp.app.ui.home.shortDate
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import javax.inject.Inject
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** One change that waits, as the user recognizes it: what it is, its name and its amount when it has them, and its day. */
data class WaitingChange(val position: Long, val type: String, val recordedAt: Long, val name: String? = null, val amount: AmountIn? = null)

/** DEC-286: the stopped change the user wants to give up, and the ones that would go with it. */
data class GiveUp(val position: Long, val dependents: List<WaitingChange> = emptyList()) {
    /** What the user is told once it is given up. */
    val done: Int get() = if (dependents.isEmpty()) R.string.pending_discarded else R.string.pending_discarded_all
}

/** Asks before giving up a stopped change, with what goes with it, and gives up exactly what was shown (DEC-286). */
class GiveUpQuestion @Inject constructor(private val db: AppDatabase, private val uploader: OutboxUploader, private val names: DefaultCategoryNames) {
    private val current = MutableStateFlow<GiveUp?>(null)
    val asked: StateFlow<GiveUp?> = current

    suspend fun ask(position: Long) {
        current.value = uploader.givenUpWith(position)?.let { dependents -> GiveUp(position, dependents.map { describe(it) }) }
    }

    fun dismiss() { current.value = null }

    /** True once it is given up. When something else came to depend on it meanwhile, it asks again with the new list. */
    suspend fun accept(): Boolean {
        val question = current.value ?: return false
        if (uploader.discard(question.position, question.dependents.map { it.position })) { current.value = null; return true }
        ask(question.position)
        return false
    }

    /** [change] as the user recognizes it. */
    suspend fun describe(change: OutboxEntity): WaitingChange {
        val payload = runCatching { Json.parseToJsonElement(change.payload).jsonObject }.getOrNull()
        fun text(key: String) = (payload?.get(key) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        val shown = WaitingChange(change.position, change.type, change.recordedAt)
        val pocket = text("pocketId")?.let { db.pockets().pocket(it) }
        if (pocket != null) return shown.copy(name = pocket.name, amount = db.ledger().account(pocket.accountId)?.let { AmountIn(abs(text("deltaMinor")?.toLongOrNull() ?: 0), it.currency) })
        if (change.type == "PayCard") {
            val card = text("accountId")?.let { db.ledger().account(it) } ?: return shown
            return shown.copy(name = card.name, amount = text("amountMinor")?.toLongOrNull()?.let { AmountIn(it, card.currency) })
        }
        val movement = db.ledger().transaction(change.entityId) ?: db.ledger().installmentTransactions(change.entityId).firstOrNull()
            ?: return shown.copy(name = text("name") ?: text("firstName") ?: db.ledger().account(change.entityId)?.name)
        val name = movement.note?.takeIf { it.isNotBlank() } ?: movement.categoryId?.let { db.ledger().category(it) }?.let(names::nameOf)
            ?: (movement.accountId ?: movement.sourceAccountId)?.let { db.ledger().account(it) }?.name
        return shown.copy(name = name, amount = AmountIn(movement.amountMinor, movement.currency))
    }
}

/** BR-XCT-017: what a change is, in two lines: its name and amount, and its kind and day. */
@Composable
fun ChangeLines(change: WaitingChange, zone: String) {
    val display = LocalDisplay.current
    Text(listOfNotNull(change.name ?: stringResource(changeLabel(change.type)), change.amount?.let { display.shown(it.minor, it.currency) }).joinToString(" · "),
        style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
    Text(listOfNotNull(change.name?.let { stringResource(changeLabel(change.type)) }, shortDate(change.recordedAt, zone)).joinToString(" · "),
        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** BR-XCT-005, DEC-286: asks to give up a stopped change; when others depend on it, says which ones go too. */
@Composable
fun GiveUpDialog(question: GiveUp, zone: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val keep = keepLanguage()
    val dependents = question.dependents
    AlertDialog(
        onDismissRequest = onDismiss, shape = MaterialTheme.shapes.large, modifier = Modifier.testTag("give-up"),
        title = { keep { Text(if (dependents.isEmpty()) stringResource(R.string.pending_discard_confirm) else pluralStringResource(R.plurals.pending_discard_with, dependents.size, dependents.size), style = MaterialTheme.typography.titleLarge) } },
        text = {
            keep {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    Text(stringResource(if (dependents.isEmpty()) R.string.pending_discard_body else R.string.pending_discard_with_body), style = MaterialTheme.typography.bodyMedium)
                    if (dependents.isNotEmpty()) Column(Modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        dependents.forEach { change ->
                            Column(Modifier.fillMaxWidth().testTag("give-up-${change.position}")) { ChangeLines(change, zone) }
                        }
                    }
                }
            }
        },
        confirmButton = { keep { SecondaryButton(if (dependents.isEmpty()) stringResource(R.string.pending_discard) else stringResource(R.string.pending_discard_all), onConfirm, Modifier.testTag("confirm-yes")) } },
        dismissButton = { keep { QuietButton(stringResource(R.string.action_cancel), onDismiss, Modifier.testTag("confirm-no")) } },
    )
}
