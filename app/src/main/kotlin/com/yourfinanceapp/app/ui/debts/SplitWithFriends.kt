package com.yourfinanceapp.app.ui.debts

import com.yourfinanceapp.app.ui.components.DayDialog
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
import com.yourfinanceapp.app.groups.domain.SharedExpenseUseCases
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
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import androidx.compose.runtime.collectAsState
import com.yourfinanceapp.app.core.Features
import com.yourfinanceapp.app.ui.catalog.NewPerson
import com.yourfinanceapp.app.ui.catalog.PersonMaker
import com.yourfinanceapp.app.ui.catalog.rememberPersonMaker
import com.yourfinanceapp.app.ui.home.longDate
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.SearchSheet
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.SheetRow

/**
 * What the person splitting chose: the friends, the people without the app ([people], with the day they pay by), the mode, and the
 * amount or percentage of each one, the user included.
 */
data class SplitDraft(val friends: List<String>, val mode: SplitMode, val values: Map<String, String>, val people: List<String> = emptyList(), val due: LocalDate? = null)

/** The shares to send; null when a value the mode needs is missing or unreadable. The payer goes first as "me". */
fun SplitDraft.shares(me: String, format: NumberFormat): List<ShareInput>? {
    val people = listOf(me to ME) + (friends + this.people).map { it to it }
    val typed = when (mode) {
        SplitMode.EQUAL -> people.map { ShareInput(it.first) }
        SplitMode.AMOUNTS -> people.map { (p, key) -> ShareInput(p, amountMinor = parseMinor(format, values[key].orEmpty()) ?: return null) }
        SplitMode.PERCENTAGES -> people.map { (p, key) -> ShareInput(p, percent = format.parse(values[key].orEmpty())?.takeIf { it.signum() >= 0 } ?: return null) }
    }
    return typed.map { it.copy(person = it.userId in this.people) }
}

/** Someone without the app who can take part in a split (FR-GRP-008); not [saved] when created only for this one (DEC-182). */
data class SplitPerson(val id: String, val name: String, val saved: Boolean = true)

/** DEC-209: splits one of the user's expenses with friends, without a group. */
@HiltViewModel
class SplitWithFriendsViewModel @Inject constructor(private val db: AppDatabase, private val split: SharedExpenseUseCases, val api: com.yourfinanceapp.app.core.net.ApiClient) : ViewModel() {
    /** The user's friends, or the other members of [groupId] (BR-GRP-003). */
    fun load(groupId: String?, done: (String, List<FriendEntity>) -> Unit) = viewModelScope.launch {
        val me = db.profile().myId()
        val people = if (groupId == null) db.social().friends().takeIf { Features.social }.orEmpty()
        else db.sharing().members("group", groupId).filter { it.userId != me }.map { FriendEntity(it.id, it.userId, it.username, it.firstName, it.lastName, it.profileIcon, it.photoVersion, it.joinedAt) }
        done(me, people)
    }

    /** FR-GRP-008: the people who are not one of the user's friends in the app. */
    val people: StateFlow<List<SplitPerson>> = combine(db.counterparties().observeAll(), db.social().observeFriends()) { all, friends ->
        val names = friends.map { it.username }.toSet()
        all.filter { it.kind == "person" && (it.linkedUsername == null || it.linkedUsername !in names) }
            .map { SplitPerson(it.id, "${it.firstName} ${it.lastName}".trim(), it.saved) }.sortedBy { it.name.lowercase() }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun check(transactionId: String, shares: List<ShareInput>, mode: SplitMode, groupId: String? = null, due: LocalDate? = null, done: (Int?) -> Unit) = viewModelScope.launch {
        val answer = split.check(groupId, transactionId, mode, shares, due)
        done(if (answer is SocialAnswer.Done) null else shareMessage(R.string.split_sent, answer))
    }

    /** Sending is on its way: a second touch sends nothing. */
    val busy = kotlinx.coroutines.flow.MutableStateFlow(false)

    fun send(transactionId: String, shares: List<ShareInput>, mode: SplitMode, groupId: String? = null, due: LocalDate? = null, done: (Int, Boolean) -> Unit) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                val answer = split.split(groupId, transactionId, mode, shares, due)
                done(shareMessage(if (shares.any { it.person }) R.string.split_done else R.string.split_sent, answer), answer !is SocialAnswer.Done)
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
    var confirming by remember { mutableStateOf<Pair<SplitDraft, List<ShareInput>>?>(null) }
    val people by model.people.collectAsState()
    LaunchedEffect(Unit) { model.load(groupId) { id, list -> me = id; friends = list } }
    val list = friends ?: return
    SplitWithFriendsSheet(list, amountMinor, currency, onSplit = { draft ->
        val shares = draft.shares(me.orEmpty(), format)
        if (shares == null) notice.show(R.string.split_missing_value, true)
        else model.check(transactionId, shares, draft.mode, groupId, draft.due) { refused -> if (refused != null) notice.show(refused, true) else confirming = draft to shares }
    }, onDismiss = onDone, api = model.api, people = people, maker = if (groupId == null) rememberPersonMaker() else null)
    confirming?.let { (draft, shares) ->
        val body = listOfNotNull(R.string.split_confirm_body.takeIf { draft.friends.isNotEmpty() }, R.string.split_confirm_people.takeIf { draft.people.isNotEmpty() }).map { stringResource(it) }.joinToString("\n")
        ConfirmDialog(stringResource(R.string.split_confirm), body, stringResource(R.string.split_action), stringResource(R.string.action_cancel),
            onConfirm = { confirming = null; model.send(transactionId, shares, draft.mode, groupId, draft.due) { text, error -> notice.show(text, error); if (!error) onDone() } },
            onDismiss = { confirming = null })
    }
}

@Composable
fun SplitWithFriendsSheet(
    friends: List<FriendEntity>, amountMinor: Long, currency: String, onSplit: (SplitDraft) -> Unit, onDismiss: () -> Unit, api: com.yourfinanceapp.app.core.net.ApiClient? = null,
    /** FR-GRP-008: the saved people without the app, and creating one; without [maker] only friends take part. */
    people: List<SplitPerson> = emptyList(), maker: PersonMaker? = null,
) {
    val keep = keepLanguage()
    val display = LocalDisplay.current
    val chosen = rememberSaveable { mutableStateOf(listOf<String>()) }
    var mode by rememberSaveable { mutableStateOf(SplitMode.EQUAL) }
    var values by rememberSaveable { mutableStateOf(mapOf<String, String>()) }
    var persons by rememberSaveable { mutableStateOf(listOf<String>()) }
    var due by rememberSaveable { mutableStateOf(LocalDate.now().plusDays(DAYS_TO_PAY)) }
    var choosing by rememberSaveable { mutableStateOf<String?>(null) }
    val count = chosen.value.size + persons.size
    FormSheet(onDismiss, holds = listOf(chosen.value, mode, values, persons, due)) {
        keep {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.m), modifier = Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = Spacing.l).padding(bottom = Spacing.l).navigationBarsPadding().imePadding().testTag("split-friends")) {
                Text(stringResource(R.string.split_with_friends), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(display.shown(amountMinor, currency), style = MaterialTheme.typography.titleMedium)
                if (friends.isEmpty() && maker == null) {
                    // UI-SOC-001: without friends there is nobody to split with.
                    EmptyState("nav_group_sharing", stringResource(R.string.split_no_friends), stringResource(R.string.friends_empty_body), Modifier.testTag("split-no-friends"))
                    return@Column
                }
                Text(stringResource(R.string.split_hint), style = MaterialTheme.typography.bodySmall,
                    color = if (count >= Groups.MAX_FRIENDS_IN_SPLIT) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                // The friends, searched like any list (BR-XCT-003); the chosen ones first, each with a check.
                var query by rememberSaveable { mutableStateOf("") }
                if (friends.size > 5) AppTextField(query, { query = it }, stringResource(R.string.split_search_friends), Modifier.fillMaxWidth().testTag("split-search"),
                    icon = "act_search", hint = stringResource(R.string.soc_search_hint), text = com.yourfinanceapp.app.ui.components.TextSpec.query())
                val shown = friends.filter { com.yourfinanceapp.rules.text.Search.matches(query, listOf(it.firstName, it.lastName, it.username)) }
                    .sortedByDescending { it.userId in chosen.value }
                if (shown.isEmpty() && friends.isNotEmpty()) Text(stringResource(R.string.soc_search_none), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("split-search-none"))
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    shown.forEach { f ->
                        val on = f.userId in chosen.value
                        val toggle = {
                            chosen.value = when {
                                on -> chosen.value - f.userId
                                count < Groups.MAX_FRIENDS_IN_SPLIT -> chosen.value + f.userId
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
                if (maker != null) PeopleWithoutApp(people.filter { it.id in persons }, due, full = count >= Groups.MAX_FRIENDS_IN_SPLIT, onAdd = { choosing = "person" }, onRemove = { persons = persons - it }, onDue = { choosing = "due" })
                Text(stringResource(R.string.split_mode), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    listOf(SplitMode.EQUAL to R.string.split_mode_equal, SplitMode.AMOUNTS to R.string.split_mode_amounts, SplitMode.PERCENTAGES to R.string.split_mode_percentages).forEach { (m, label) ->
                        AppChip(stringResource(label), mode == m, { mode = m }, Modifier.testTag("split-mode-${m.code}"))
                    }
                }
                if (mode != SplitMode.EQUAL && count > 0) {
                    val names = friends.associate { it.userId to "${it.firstName} ${it.lastName}".trim().ifEmpty { it.username } } + people.associate { it.id to it.name }
                    (listOf(ME) + chosen.value + persons).forEach { p ->
                        val who = if (p == ME) stringResource(R.string.split_me) else names[p].orEmpty()
                        val label = if (mode == SplitMode.AMOUNTS) "$who ($currency)" else "$who (%)"
                        AmountField(values[p].orEmpty(), { values = values + (p to it) }, label, Modifier.fillMaxWidth().testTag("split-value-$p"),
                            hint = stringResource(if (mode == SplitMode.AMOUNTS) R.string.split_amount_hint else R.string.split_percent_hint))
                    }
                }
                PrimaryButton(stringResource(R.string.split_action), {
                    onSplit(SplitDraft(chosen.value, mode, values, persons, due.takeIf { persons.isNotEmpty() }))
                }, Modifier.fillMaxWidth().testTag("split-save"), enabled = count > 0)
            }
        }
    }
    when (choosing) {
        "person" -> SearchSheet(stringResource(R.string.split_add_person), people.filter { it.saved && it.id !in persons }.map { SheetRow(it.id, it.name, icon = "nav_profile") },
            onPick = { persons = persons + it; choosing = null }, onDismiss = { choosing = null }, tag = "split-people",
            footer = { SecondaryButton(stringResource(R.string.cpt_new_split), { choosing = "new" }, Modifier.fillMaxWidth().testTag("split-person-new"), icon = "act_add") })
        "new" -> maker?.let { NewPerson(it, onlyPeople = true, onCreated = { id -> persons = persons + id }, onClose = { choosing = null }) }
        // BR-DBT-005.
        "due" -> DayDialog(due, onPick = { due = it; choosing = null }, onDismiss = { choosing = null }, from = LocalDate.now())
    }
}

/** FR-GRP-008: the people without the app who take part, and by when they pay. */
@Composable
private fun PeopleWithoutApp(chosen: List<SplitPerson>, due: LocalDate, full: Boolean, onAdd: () -> Unit, onRemove: (String) -> Unit, onDue: () -> Unit) {
    Column(Modifier.fillMaxWidth().testTag("split-people-section"), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(stringResource(R.string.split_people_section), style = MaterialTheme.typography.labelLarge)
        Text(stringResource(R.string.split_people_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        chosen.forEach { p ->
            Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.m).testTag("split-person-${p.id}"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                AppIcon("nav_profile", null, tint = MaterialTheme.colorScheme.primary)
                Text(p.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                QuietButton(stringResource(R.string.action_remove), { onRemove(p.id) }, Modifier.testTag("split-person-remove-${p.id}"))
            }
        }
        SecondaryButton(stringResource(R.string.split_add_person), onAdd, Modifier.fillMaxWidth().testTag("split-person-add"), icon = "act_add", enabled = !full)
        if (chosen.isNotEmpty()) SecondaryButton("${stringResource(R.string.split_due)}: ${longDate(due.toString())}", onDue, Modifier.fillMaxWidth().testTag("split-due"), icon = "act_calendar")
    }
}

/** How long someone without the app has to pay their part, unless the user says otherwise. */
private const val DAYS_TO_PAY = 30L

/** The key of the user's own value in [SplitDraft.values]. */
const val ME = "me"
