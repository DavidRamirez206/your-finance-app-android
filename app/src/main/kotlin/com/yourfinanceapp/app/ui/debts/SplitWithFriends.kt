package com.yourfinanceapp.app.ui.debts

import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.AppIcon
import androidx.compose.ui.unit.dp

import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
class SplitWithFriendsViewModel @Inject constructor(private val db: AppDatabase, private val groups: GroupUseCases, val api: com.yourfinanceapp.app.core.net.ApiClient) : ViewModel() {
    /** The user's friends, or the other members of [groupId] (BR-GRP-003). */
    fun load(groupId: String?, done: (String, List<FriendEntity>) -> Unit) = viewModelScope.launch {
        val me = db.profile().myId()
        val people = if (groupId == null) db.social().friends()
        else db.sharing().members("group", groupId).filter { it.userId != me }.map { FriendEntity(it.id, it.userId, it.username, it.firstName, it.lastName, it.profileIcon, it.photoVersion, it.joinedAt) }
        done(me, people)
    }

    fun check(transactionId: String, shares: List<ShareInput>, mode: SplitMode, groupId: String? = null, done: (Int?) -> Unit) = viewModelScope.launch {
        val answer = groups.checkProposeSplit(groupId, transactionId, mode, shares)
        done(if (answer is SocialAnswer.Done) null else shareMessage(R.string.split_sent, answer))
    }

    /** Sending is on its way: a second touch sends nothing. */
    val busy = kotlinx.coroutines.flow.MutableStateFlow(false)

    fun send(transactionId: String, shares: List<ShareInput>, mode: SplitMode, groupId: String? = null, done: (Int, Boolean) -> Unit) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                val answer = groups.proposeSplit(groupId, transactionId, mode, shares)
                done(shareMessage(R.string.split_sent, answer), answer !is SocialAnswer.Done)
            } finally { busy.value = false }
        }
    }
}

/** Chooses friends and how to split, asks to confirm, then sends; closes once sent. */
@Composable
fun SplitWithFriends(transactionId: String, amountMinor: Long, currency: String, onDone: () -> Unit, groupId: String? = null, model: SplitWithFriendsViewModel = viewModel()) {
    val notice = LocalNotice.current
    val format = LocalDisplay.current.format
    var me by remember { mutableStateOf<String?>(null) }
    var friends by remember { mutableStateOf<List<FriendEntity>?>(null) }
    var confirming by remember { mutableStateOf<Pair<SplitMode, List<ShareInput>>?>(null) }
    LaunchedEffect(Unit) { model.load(groupId) { id, list -> me = id; friends = list } }
    val list = friends ?: return
    SplitWithFriendsSheet(list, amountMinor, currency, onSplit = { draft ->
        val shares = draft.shares(me.orEmpty(), format)
        if (shares == null) notice.show(R.string.split_missing_value, true)
        else model.check(transactionId, shares, draft.mode, groupId) { refused -> if (refused != null) notice.show(refused, true) else confirming = draft.mode to shares }
    }, onDismiss = onDone, api = model.api)
    confirming?.let { (mode, shares) ->
        ConfirmDialog(stringResource(R.string.split_confirm), stringResource(R.string.split_confirm_body), stringResource(R.string.split_action), stringResource(R.string.action_cancel),
            onConfirm = { confirming = null; model.send(transactionId, shares, mode, groupId) { text, error -> notice.show(text, error); if (!error) onDone() } },
            onDismiss = { confirming = null })
    }
}

@Composable
fun SplitWithFriendsSheet(friends: List<FriendEntity>, amountMinor: Long, currency: String, onSplit: (SplitDraft) -> Unit, onDismiss: () -> Unit, api: com.yourfinanceapp.app.core.net.ApiClient? = null) {
    val keep = keepLanguage()
    val display = LocalDisplay.current
    val chosen = rememberSaveable { mutableStateOf(listOf<String>()) }
    var mode by rememberSaveable { mutableStateOf(SplitMode.EQUAL) }
    var values by rememberSaveable { mutableStateOf(mapOf<String, String>()) }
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
                // The friends, searched like any list (BR-XCT-003); the chosen ones first, each with a check.
                var query by rememberSaveable { mutableStateOf("") }
                if (friends.size > 5) AppTextField(query, { query = it }, stringResource(R.string.split_search_friends), Modifier.fillMaxWidth().testTag("split-search"),
                    icon = "act_search", hint = stringResource(R.string.soc_search_hint), text = com.yourfinanceapp.app.ui.components.TextSpec.query())
                val shown = friends.filter { com.yourfinanceapp.rules.text.Search.matches(query, listOf(it.firstName, it.lastName, it.username)) }
                    .sortedByDescending { it.userId in chosen.value }
                if (shown.isEmpty()) Text(stringResource(R.string.soc_search_none), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("split-search-none"))
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    shown.forEach { f ->
                        val on = f.userId in chosen.value
                        val toggle = {
                            chosen.value = when {
                                on -> chosen.value - f.userId
                                chosen.value.size < Groups.MAX_FRIENDS_IN_SPLIT -> chosen.value + f.userId
                                else -> chosen.value
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                                .background(if (on) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                                .clickable(onClick = toggle).padding(horizontal = Spacing.m, vertical = Spacing.s).testTag("split-friend-${f.userId}"),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m),
                        ) {
                            com.yourfinanceapp.app.ui.social.PersonPhoto(api, com.yourfinanceapp.app.ui.social.Person(f.userId, f.username, f.firstName, f.lastName, f.profileIcon, f.photoVersion))
                            Column(Modifier.weight(1f)) {
                                Text("${f.firstName} ${f.lastName}".trim().ifEmpty { f.username }, style = MaterialTheme.typography.titleMedium)
                                Text("@${f.username}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (on) AppIcon("act_check", null, size = 22.dp, tint = MaterialTheme.colorScheme.primary)
                        }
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
                        AmountField(values[p].orEmpty(), { values = values + (p to it) }, label, Modifier.fillMaxWidth().testTag("split-value-$p"),
                            hint = stringResource(if (mode == SplitMode.AMOUNTS) R.string.split_amount_hint else R.string.split_percent_hint))
                    }
                }
                PrimaryButton(stringResource(R.string.split_action), {
                    onSplit(SplitDraft(chosen.value, mode, values))
                }, Modifier.fillMaxWidth().testTag("split-save"), enabled = chosen.value.isNotEmpty())
            }
        }
    }
}

/** The key of the user's own value in [SplitDraft.values]. */
const val ME = "me"
