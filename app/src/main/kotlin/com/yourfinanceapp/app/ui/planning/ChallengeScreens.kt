package com.yourfinanceapp.app.ui.planning

import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.FriendEntity
import com.yourfinanceapp.app.core.db.InvitationEntity
import com.yourfinanceapp.app.goals.domain.ChallengeUseCases
import com.yourfinanceapp.app.goals.domain.ChallengeView
import com.yourfinanceapp.app.goals.domain.GoalUseCases
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.DayDialog
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.EmptyState
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.SearchSheet
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.SheetRow
import com.yourfinanceapp.app.ui.home.longDate
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.goal.Challenges
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** A goal the user can take part with: not reached and in no open challenge (BR-GOL-007). */
data class GoalChoice(val id: String, val name: String, val icon: String, val percent: Int)

/** What the user reads after a challenge action, or why it failed (BR-XCT-017). */
fun challengeMessage(done: Int, answer: SocialAnswer<*>): Int = when (answer) {
    is SocialAnswer.Done -> done
    is SocialAnswer.Refused -> UserMessages.refusal(answer.ruleId, answer.reason)
    SocialAnswer.Offline -> UserMessages.offline
    SocialAnswer.NoConnection -> UserMessages.noAnswer
}

@HiltViewModel
class ChallengesViewModel @Inject constructor(private val db: AppDatabase, private val challenges: ChallengeUseCases, private val goals: GoalUseCases, val api: com.yourfinanceapp.app.core.net.ApiClient) : ViewModel() {
    val views: StateFlow<List<ChallengeView>?> = challenges.observe().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val invitations: StateFlow<List<InvitationEntity>> = challenges.observeInvitations().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The user's own goals not reached and in no open challenge, and their friends. */
    fun load(done: (List<GoalChoice>, List<FriendEntity>, LocalDate) -> Unit) = viewModelScope.launch {
        val taken = challenges.goalsTaken()
        val choices = db.planning().goals().filter { it.ownerId == null && it.id !in taken }.mapNotNull { g ->
            val p = goals.progress(g.id) ?: return@mapNotNull null
            if (p.reached) null else GoalChoice(g.id, g.name, g.icon, Challenges.percent(p.savedMinor, p.targetMinor))
        }
        done(choices, db.social().friends(), challenges.today())
    }

    fun create(name: String, endsOn: LocalDate?, goalId: String, friends: List<String>, done: (Int, Boolean) -> Unit) = act(R.string.chl_created, done) { challenges.create(name, endsOn, goalId, friends) }
    fun rename(id: String, name: String, done: (Int, Boolean) -> Unit) = act(R.string.chl_renamed, done) { challenges.rename(id, name) }
    fun cancel(id: String, done: (Int, Boolean) -> Unit) = act(R.string.chl_cancelled, done) { challenges.cancel(id) }
    fun leave(id: String, done: (Int, Boolean) -> Unit) = act(R.string.chl_left, done) { challenges.leave(id) }
    fun join(invitation: InvitationEntity, goalId: String, done: (Int, Boolean) -> Unit) = act(R.string.chl_joined, done) { challenges.join(invitation, goalId) }
    fun decline(invitation: InvitationEntity, done: (Int, Boolean) -> Unit) = act(R.string.chl_declined, done) { challenges.decline(invitation) }

    /** An action is on its way: a second touch sends nothing. */
    val busy = kotlinx.coroutines.flow.MutableStateFlow(false)

    private fun act(ok: Int, done: (Int, Boolean) -> Unit, call: suspend () -> SocialAnswer<*>) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                val answer = call()
                done(challengeMessage(ok, answer), answer !is SocialAnswer.Done)
            } finally { busy.value = false }
        }
    }
}

class ChallengeActions(
    val onNew: () -> Unit = {},
    val onAccept: (InvitationEntity) -> Unit = {},
    val onDecline: (InvitationEntity) -> Unit = {},
    val onRename: (ChallengeView) -> Unit = {},
    val onCancel: (ChallengeView) -> Unit = {},
    val onLeave: (ChallengeView) -> Unit = {},
)

/** FR-GOL-009 to FR-GOL-011: invitations to answer, then every challenge with its standings. */
@Composable
fun ChallengesScreen(views: List<ChallengeView>?, invitations: List<InvitationEntity>, actions: ChallengeActions, api: com.yourfinanceapp.app.core.net.ApiClient? = null) {
    Box(Modifier.fillMaxSize().testTag("challenges")) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Spacing.l, end = Spacing.l, top = Spacing.s, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            items(invitations, key = { "i-" + it.id }) { inv ->
                AppCard(Modifier.fillMaxWidth().testTag("challenge-invitation-${inv.id}")) {
                    Text(stringResource(R.string.chl_invited, "${inv.otherFirstName} ${inv.otherLastName}".trim(), inv.thingName.orEmpty()), style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        SecondaryButton(stringResource(R.string.share_decline), { actions.onDecline(inv) }, Modifier.weight(1f).testTag("challenge-decline-${inv.id}"))
                        PrimaryButton(stringResource(R.string.share_accept), { actions.onAccept(inv) }, Modifier.weight(1f).testTag("challenge-accept-${inv.id}"))
                    }
                }
            }
            if (views != null && views.isEmpty() && invitations.isEmpty()) item(key = "empty") {
                EmptyState("nav_goals", stringResource(R.string.chl_empty_title), stringResource(R.string.chl_empty_body)) {
                    PrimaryButton(stringResource(R.string.chl_new), actions.onNew, Modifier.testTag("challenges-empty-new"), icon = "act_add")
                }
            }
            items(views.orEmpty(), key = { it.challenge.id }) { v -> ChallengeCard(v, actions, api) }
        }
        FloatingActionButton(actions.onNew, Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(Spacing.l).testTag("challenges-new"),
            containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
            AppIcon("act_add", stringResource(R.string.chl_new), tint = MaterialTheme.colorScheme.onPrimary)
        }
    }
}

/** BR-GOL-008: names and percentages only, highest first; the places are kept once closed. */
@Composable
private fun ChallengeCard(v: ChallengeView, actions: ChallengeActions, api: com.yourfinanceapp.app.core.net.ApiClient?) {
    val c = v.challenge
    AppCard(Modifier.fillMaxWidth().testTag("challenge-${c.id}")) {
        Text(c.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(if (v.closed) stringResource(R.string.chl_closed) else stringResource(R.string.chl_ends, longDate(c.endsOn)),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        v.standings.forEach { s ->
            Column(Modifier.fillMaxWidth().padding(top = Spacing.xs).testTag("standing-${c.id}-${s.row.userId}")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${s.place}", style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(24.dp))
                    com.yourfinanceapp.app.ui.components.ProfilePhoto(api, s.row.userId, s.row.photoVersion, 28.dp) { AppIcon(s.row.profileIcon ?: "nav_profile", null, size = 28.dp) }
                    Spacer(Modifier.width(Spacing.s))
                    val name = if (s.me) stringResource(R.string.split_me) else "${s.row.firstName.orEmpty()} ${s.row.lastName.orEmpty()}".trim().ifEmpty { s.row.username.orEmpty() }
                    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = if (s.me) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${s.row.percent} %", style = MaterialTheme.typography.titleSmall)
                }
                LinearProgressIndicator({ s.row.percent / 100f }, Modifier.fillMaxWidth().padding(start = 24.dp, top = 4.dp))
            }
        }
        if (!v.closed) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (v.creator) {
                QuietButton(stringResource(R.string.chl_rename), { actions.onRename(v) }, Modifier.testTag("challenge-rename-${c.id}"))
                QuietButton(stringResource(R.string.chl_cancel), { actions.onCancel(v) }, Modifier.testTag("challenge-cancel-${c.id}"))
            } else {
                QuietButton(stringResource(R.string.chl_leave), { actions.onLeave(v) }, Modifier.testTag("challenge-leave-${c.id}"))
            }
        }
    }
}

/** What the creator fills in (FR-GOL-009); [onCreate] gets the name, the end date, the goal and the friends. */
@Composable
fun NewChallengeSheet(goals: List<GoalChoice>, friends: List<FriendEntity>, today: LocalDate, onCreate: (String, LocalDate, String, List<String>) -> Unit, onDismiss: () -> Unit) {
    val keep = keepLanguage()
    var name by rememberSaveable { mutableStateOf("") }
    var endsOn by rememberSaveable { mutableStateOf(today.plusMonths(1)) }
    var goal by rememberSaveable { mutableStateOf(goals.firstOrNull()?.id) }
    var chosen by rememberSaveable { mutableStateOf(listOf<String>()) }
    var choosing by rememberSaveable { mutableStateOf<String?>(null) }
    FormSheet(onDismiss, holds = listOf(name, endsOn, goal, chosen)) {
        keep {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.m), modifier = Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = Spacing.l).padding(bottom = Spacing.l).navigationBarsPadding().imePadding().testTag("new-challenge")) {
                Text(stringResource(R.string.chl_new), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                when {
                    // UI-SOC-001: without friends there is nobody to challenge.
                    friends.isEmpty() -> EmptyState("nav_group_sharing", stringResource(R.string.split_no_friends), stringResource(R.string.friends_empty_body), Modifier.testTag("challenge-no-friends"))
                    goals.isEmpty() -> EmptyState("nav_goals", stringResource(R.string.chl_no_goal), stringResource(R.string.chl_no_goal_body), Modifier.testTag("challenge-no-goal"))
                    else -> {
                        Text(stringResource(R.string.chl_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        AppTextField(name, { name = it }, stringResource(R.string.acc_name), Modifier.fillMaxWidth().testTag("challenge-name"),
                            hint = stringResource(R.string.chl_name_hint), text = com.yourfinanceapp.app.ui.components.TextSpec.name())
                        SecondaryButton("${stringResource(R.string.chl_end_date)}: ${longDate(endsOn.toString())}", { choosing = "date" }, Modifier.fillMaxWidth().testTag("challenge-end"), icon = "act_calendar")
                        Text(stringResource(R.string.chl_end_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        SecondaryButton("${stringResource(R.string.chl_goal)}: ${goals.firstOrNull { it.id == goal }?.name ?: "–"}", { choosing = "goal" }, Modifier.fillMaxWidth().testTag("challenge-goal"), icon = "nav_goals")
                        Text(stringResource(R.string.chl_goal_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(stringResource(R.string.chl_friends_hint), style = MaterialTheme.typography.labelLarge,
                            color = if (chosen.size >= Challenges.MAX_FRIENDS) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                            friends.forEach { f ->
                                val on = f.userId in chosen
                                AppChip("${f.firstName} ${f.lastName}".trim().ifEmpty { f.username }, on, {
                                    chosen = when { on -> chosen - f.userId; chosen.size < Challenges.MAX_FRIENDS -> chosen + f.userId; else -> chosen }
                                }, Modifier.testTag("challenge-friend-${f.userId}"))
                            }
                        }
                        PrimaryButton(stringResource(R.string.chl_create), { goal?.let { onCreate(name, endsOn, it, chosen) } }, Modifier.fillMaxWidth().testTag("challenge-save"),
                            enabled = goal != null && chosen.isNotEmpty() && name.isNotBlank())
                    }
                }
            }
        }
    }
    when (choosing) {
        "date" -> DayDialog(endsOn, onPick = { endsOn = it; choosing = null }, onDismiss = { choosing = null },
            // BR-GOL-007.
            from = today.plusDays(Challenges.MIN_DAYS), to = today.plusMonths(Challenges.MAX_MONTHS))
        "goal" -> GoalPicker(goals, goal, onPick = { goal = it; choosing = null }, onDismiss = { choosing = null })
    }
}

@Composable
fun GoalPicker(goals: List<GoalChoice>, selected: String?, onPick: (String) -> Unit, onDismiss: () -> Unit) =
    SearchSheet(stringResource(R.string.chl_goal), goals.map { SheetRow(it.id, it.name, "${it.percent} %", it.icon, selected = it.id == selected) }, onPick = onPick, onDismiss = onDismiss, tag = "challenge-goals")

@Composable
fun ChallengesRoute(model: ChallengesViewModel = viewModel()) {
    val views by model.views.collectAsState()
    val invitations by model.invitations.collectAsState()
    val notice = LocalNotice.current
    val show: (Int, Boolean) -> Unit = { text, error -> notice.show(text, error) }
    var form by remember { mutableStateOf<Triple<List<GoalChoice>, List<FriendEntity>, LocalDate>?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var acceptingId by rememberSaveable { mutableStateOf<String?>(null) }
    val accepting = invitations.firstOrNull { it.id == acceptingId }
    var needGoal by rememberSaveable { mutableStateOf(false) }
    val navigator = com.yourfinanceapp.app.ui.common.LocalNavigator.current
    var confirm by remember { mutableStateOf<Pair<Int, () -> Unit>?>(null) }
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(creating, acceptingId) { if (creating || acceptingId != null) model.load { g, f, t -> form = Triple(g, f, t) } }
    ChallengesScreen(views, invitations, ChallengeActions(
        // The goals are read again each time: one used in a challenge just created is not free any more.
        onNew = { form = null; creating = true },
        onAccept = { form = null; acceptingId = it.id },
        onDecline = { inv -> confirm = R.string.chl_confirm_decline to { model.decline(inv, show) } },
        onRename = { renaming = it.challenge.id },
        onCancel = { v -> confirm = R.string.chl_confirm_cancel to { model.cancel(v.challenge.id, show) } },
        onLeave = { v -> confirm = R.string.chl_confirm_leave to { model.leave(v.challenge.id, show) } },
    ), model.api)
    val loaded = form
    // BR-GOL-007: taking part takes an own goal not reached and in no open challenge; without one, it is offered.
    if (needGoal) NeedGoalDialog(onCreate = { needGoal = false; navigator.open(com.yourfinanceapp.app.ui.shell.Route.EditGoal()) }, onDismiss = { needGoal = false })
    if (creating && loaded != null && loaded.first.isEmpty()) { creating = false; needGoal = true }
    if (creating && loaded != null) {
        NewChallengeSheet(loaded.first, loaded.second, loaded.third, onCreate = { name, ends, goal, friends ->
            confirm = R.string.chl_confirm_create to { model.create(name, ends, goal, friends) { text, error -> show(text, error); if (!error) creating = false } }
        }, onDismiss = { creating = false })
    }
    accepting?.let { inv ->
        if (loaded != null) {
            if (loaded.first.isEmpty()) { needGoal = true; acceptingId = null }
            else GoalPicker(loaded.first, null, onPick = { goal -> acceptingId = null; confirm = R.string.chl_confirm_join to { model.join(inv, goal, show) } }, onDismiss = { acceptingId = null })
        }
    }
    views.orEmpty().firstOrNull { it.challenge.id == renaming }?.let { v ->
        var name by rememberSaveable(v.challenge.id) { mutableStateOf(v.challenge.name) }
        FormSheet({ renaming = null }, holds = listOf(name)) {
            keepLanguage()({
                Column(Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = Spacing.l).padding(bottom = Spacing.l).navigationBarsPadding().imePadding(), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                    AppTextField(name, { name = it }, stringResource(R.string.acc_name), Modifier.fillMaxWidth().testTag("challenge-rename-name"),
                        hint = stringResource(R.string.chl_name_hint), text = com.yourfinanceapp.app.ui.components.TextSpec.name())
                    PrimaryButton(stringResource(R.string.action_save), {
                        // BR-XCT-010: asked like any other change; the sheet stays under the question.
                        confirm = R.string.chl_confirm_rename to { model.rename(v.challenge.id, name) { text, error -> show(text, error); if (!error) renaming = null } }
                    }, Modifier.fillMaxWidth().testTag("challenge-rename-save"))
                }
            })
        }
    }
    confirm?.let { (title, action) ->
        ConfirmDialog(stringResource(title), stringResource(R.string.chl_confirm_body), stringResource(R.string.action_confirm), stringResource(R.string.action_cancel),
            onConfirm = { confirm = null; action() }, onDismiss = { confirm = null })
    }
}

/** The way into the challenges from the goals: how many are open and how many invitations wait. */
@Composable
fun ChallengesEntry(open: Int, invited: Int, onOpen: () -> Unit) {
    AppCard(Modifier.fillMaxWidth().testTag("challenges-entry"), onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon("nav_group_sharing", null, size = 28.dp)
            Spacer(Modifier.width(Spacing.m))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.chl_title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    when {
                        invited > 0 -> stringResource(R.string.chl_entry_invited, invited)
                        open > 0 -> stringResource(R.string.chl_entry_open, open)
                        else -> stringResource(R.string.chl_entry_none)
                    },
                    style = MaterialTheme.typography.bodySmall, color = if (invited > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** BR-GOL-007: without a goal of the user's own not reached, joining or creating offers to create one. */
@Composable
fun NeedGoalDialog(onCreate: () -> Unit, onDismiss: () -> Unit) =
    ConfirmDialog(stringResource(R.string.chl_need_goal_title), stringResource(R.string.chl_need_goal_body), stringResource(R.string.gol_new_title), stringResource(R.string.action_cancel),
        onConfirm = onCreate, onDismiss = onDismiss)
