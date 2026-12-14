package com.yourfinanceapp.app.ui.debts

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.FriendEntity
import com.yourfinanceapp.app.groups.domain.GroupUseCases
import com.yourfinanceapp.app.groups.domain.ShareInput
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.AmountField
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.EmptyState
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.group.Groups
import com.yourfinanceapp.rules.group.SplitMode
import com.yourfinanceapp.rules.money.NumberFormat
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.launch

/** What the person splitting chose: the friends, the mode, and the amount or percentage of each person, the user included. */
data class SplitDraft(val friends: List<String>, val mode: SplitMode, val values: Map<String, String>)

/** The shares to send; null when a value the mode needs is missing or unreadable. The payer goes first as "me". */
fun SplitDraft.shares(me: String, format: NumberFormat): List<ShareInput>? {
    val people = listOf(me to ME) + friends.map { it to it }
    return when (mode) {
        SplitMode.EQUAL -> people.map { ShareInput(it.first) }
        SplitMode.AMOUNTS -> people.map { (p, key) -> ShareInput(p, amountMinor = parseMinor(format, values[key].orEmpty()) ?: return null) }
        SplitMode.PERCENTAGES -> people.map { (p, key) -> ShareInput(p, percent = format.parse(values[key].orEmpty())?.takeIf { it.signum() >= 0 } ?: return null) }
    }
}

/** DEC-209: splits one of the user's expenses with friends, without a group. */
@HiltViewModel
class SplitWithFriendsViewModel @Inject constructor(private val db: AppDatabase, private val groups: GroupUseCases) : ViewModel() {
    fun load(done: (String, List<FriendEntity>) -> Unit) = viewModelScope.launch { done(db.profile().myId(), db.social().friends()) }

    fun check(transactionId: String, shares: List<ShareInput>, mode: SplitMode, done: (Int?) -> Unit) = viewModelScope.launch {
        val answer = groups.checkProposeSplit(null, transactionId, mode, shares)
        done(if (answer is SocialAnswer.Done) null else shareMessage(R.string.split_sent, answer))
    }

    fun send(transactionId: String, shares: List<ShareInput>, mode: SplitMode, done: (Int, Boolean) -> Unit) = viewModelScope.launch {
        val answer = groups.proposeSplit(null, transactionId, mode, shares)
        done(shareMessage(R.string.split_sent, answer), answer !is SocialAnswer.Done)
    }
}

/** Chooses friends and how to split, asks to confirm, then sends; closes once sent. */
@Composable
fun SplitWithFriends(transactionId: String, amountMinor: Long, currency: String, onDone: () -> Unit, model: SplitWithFriendsViewModel = viewModel()) {
    val notice = LocalNotice.current
    val format = LocalDisplay.current.format
    var me by remember { mutableStateOf<String?>(null) }
    var friends by remember { mutableStateOf<List<FriendEntity>?>(null) }
    var confirming by remember { mutableStateOf<Pair<SplitMode, List<ShareInput>>?>(null) }
    LaunchedEffect(Unit) { model.load { id, list -> me = id; friends = list } }
    val list = friends ?: return
    SplitWithFriendsSheet(list, amountMinor, currency, onSplit = { draft ->
        val shares = draft.shares(me.orEmpty(), format)
        if (shares == null) notice.show(R.string.split_missing_value, true)
        else model.check(transactionId, shares, draft.mode) { refused -> if (refused != null) notice.show(refused, true) else confirming = draft.mode to shares }
    }, onDismiss = onDone)
    confirming?.let { (mode, shares) ->
        ConfirmDialog(stringResource(R.string.split_confirm), stringResource(R.string.split_confirm_body), stringResource(R.string.split_action), stringResource(R.string.action_cancel),
            onConfirm = { confirming = null; model.send(transactionId, shares, mode) { text, error -> notice.show(text, error); if (!error) onDone() } },
            onDismiss = { confirming = null })
    }
}

@Composable
fun SplitWithFriendsSheet(friends: List<FriendEntity>, amountMinor: Long, currency: String, onSplit: (SplitDraft) -> Unit, onDismiss: () -> Unit) {
    val keep = keepLanguage()
    val display = LocalDisplay.current
    val chosen = remember { mutableStateOf(listOf<String>()) }
    var mode by remember { mutableStateOf(SplitMode.EQUAL) }
    val values = remember { mutableStateMapOf<String, String>() }
    FormSheet(onDismiss, dirty = chosen.value.isNotEmpty()) {
        keep {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.m), modifier = Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = Spacing.l).padding(bottom = Spacing.l).navigationBarsPadding().imePadding().testTag("split-friends")) {
                Text(stringResource(R.string.split_with_friends), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(display.shown(amountMinor, currency), style = MaterialTheme.typography.titleMedium)
                if (friends.isEmpty()) {
                    // UI-SOC-001: without friends there is nobody to split with.
                    EmptyState("nav_group_sharing", stringResource(R.string.split_no_friends), stringResource(R.string.friends_empty_body), Modifier.testTag("split-no-friends"))
                    return@Column
                }
                Text(stringResource(R.string.split_hint), style = MaterialTheme.typography.bodySmall,
                    color = if (chosen.value.size >= Groups.MAX_FRIENDS_IN_SPLIT) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    friends.forEach { f ->
                        val on = f.userId in chosen.value
                        AppChip("${f.firstName} ${f.lastName}".trim().ifEmpty { f.username }, on, {
                            chosen.value = when {
                                on -> chosen.value - f.userId
                                chosen.value.size < Groups.MAX_FRIENDS_IN_SPLIT -> chosen.value + f.userId
                                else -> chosen.value
                            }
                        }, Modifier.testTag("split-friend-${f.userId}"))
                    }
                }
                Text(stringResource(R.string.split_mode), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    listOf(SplitMode.EQUAL to R.string.split_mode_equal, SplitMode.AMOUNTS to R.string.split_mode_amounts, SplitMode.PERCENTAGES to R.string.split_mode_percentages).forEach { (m, label) ->
                        AppChip(stringResource(label), mode == m, { mode = m }, Modifier.testTag("split-mode-${m.code}"))
                    }
                }
                if (mode != SplitMode.EQUAL && chosen.value.isNotEmpty()) {
                    val names = friends.associate { it.userId to "${it.firstName} ${it.lastName}".trim().ifEmpty { it.username } }
                    (listOf(ME) + chosen.value).forEach { p ->
                        val who = if (p == ME) stringResource(R.string.split_me) else names[p].orEmpty()
                        val label = if (mode == SplitMode.AMOUNTS) "$who ($currency)" else "$who (%)"
                        AmountField(values[p].orEmpty(), { values[p] = it }, label, Modifier.fillMaxWidth().testTag("split-value-$p"),
                            hint = stringResource(if (mode == SplitMode.AMOUNTS) R.string.split_amount_hint else R.string.split_percent_hint))
                    }
                }
                PrimaryButton(stringResource(R.string.split_action), {
                    onSplit(SplitDraft(chosen.value, mode, values.toMap()))
                }, Modifier.fillMaxWidth().testTag("split-save"), enabled = chosen.value.isNotEmpty())
            }
        }
    }
}

/** The key of the user's own value in [SplitDraft.values]. */
const val ME = "me"
