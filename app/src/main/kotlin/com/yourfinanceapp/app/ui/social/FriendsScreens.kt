package com.yourfinanceapp.app.ui.social

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.core.db.BlockedUserEntity
import com.yourfinanceapp.app.core.db.FriendEntity
import com.yourfinanceapp.app.core.db.FriendRequestEntity
import com.yourfinanceapp.app.core.db.InvitationEntity
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.sharing.domain.SharingUseCases
import com.yourfinanceapp.app.social.data.ProfileView
import com.yourfinanceapp.app.social.data.PublicProfile
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.social.domain.SocialAction
import com.yourfinanceapp.app.social.domain.SocialMessages
import com.yourfinanceapp.app.social.domain.SocialUseCases
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.EmptyState
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.ListRow
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.ProfilePhoto
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.SectionTitle
import com.yourfinanceapp.app.ui.components.TextSpec
import com.yourfinanceapp.app.ui.common.LocalNavigator
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.social.ReportReason
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** A person as the lists show them: names, username, icon and photo (BR-SOC-002). */
data class Person(val userId: String, val username: String, val firstName: String, val lastName: String, val icon: String, val photoVersion: Int?) {
    val name: String get() = "$firstName $lastName".trim()
}

fun PublicProfile.person() = Person(userId, username, firstName, lastName, profileIcon, photoVersion)
fun FriendEntity.person() = Person(userId, username, firstName, lastName, profileIcon, photoVersion)
fun FriendRequestEntity.person() = Person(userId, username, firstName, lastName, profileIcon, photoVersion)
fun BlockedUserEntity.person() = Person(userId, username, firstName, lastName, profileIcon, photoVersion)
fun InvitationEntity.person() = Person(otherUserId, otherUsername, otherFirstName, otherLastName, otherProfileIcon, otherPhotoVersion)

/** What the user search shows: nothing typed, searching, its results, or what went wrong (FR-SOC-001). */
data class SearchState(val query: String = "", val people: List<Person> = emptyList(), val more: Boolean = false, val loading: Boolean = false, val problem: Int? = null)

/** BR-XCT-017: the text after an action that is not one of [SocialAction]'s, success or not. */
fun answerText(done: Int, answer: SocialAnswer<*>): Int = when (answer) {
    is SocialAnswer.Done -> done
    is SocialAnswer.Refused -> UserMessages.refusal(answer.ruleId, answer.reason)
    SocialAnswer.Offline -> UserMessages.offline
    SocialAnswer.NoConnection -> UserMessages.noAnswer
}

@HiltViewModel
class FriendsViewModel @Inject constructor(private val social: SocialUseCases, private val sharing: SharingUseCases, val api: ApiClient) : ViewModel() {
    val friends: StateFlow<List<FriendEntity>?> = social.friends().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val received: StateFlow<List<FriendRequestEntity>> = social.received().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val sent: StateFlow<List<FriendRequestEntity>> = social.sent().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val blocked: StateFlow<List<BlockedUserEntity>> = social.blocked().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val invitations: StateFlow<List<InvitationEntity>> = sharing.received().map { all -> all.filter { it.incoming && it.state == "pending" } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val typed = MutableStateFlow("")
    val search = MutableStateFlow(SearchState())
    private var page = 0

    init {
        // BR-SOC-001: results follow the typing; a short pause keeps a word from costing one search per letter.
        @OptIn(FlowPreview::class)
        viewModelScope.launch {
            typed.debounce(300).collectLatest { query ->
                page = 0
                if (query.isBlank()) { search.value = SearchState(query); return@collectLatest }
                search.value = search.value.copy(query = query, loading = true, problem = null)
                show(query, social.search(query, 0), append = false)
            }
        }
    }

    fun type(query: String) { search.value = search.value.copy(query = query); typed.value = query }

    /** BR-SOC-001: the next 20. */
    fun more() = viewModelScope.launch {
        val query = search.value.query
        search.value = search.value.copy(loading = true)
        show(query, social.search(query, page + 1), append = true)
    }

    private fun show(query: String, answer: SocialAnswer<com.yourfinanceapp.app.social.data.UserPage>, append: Boolean) {
        if (search.value.query != query) return
        search.value = when (answer) {
            is SocialAnswer.Done -> {
                if (append) page++
                val found = answer.value.users.map { it.person() }
                SearchState(query, if (append) search.value.people + found else found, answer.value.more)
            }
            else -> search.value.copy(loading = false, problem = SocialMessages.problem(answer))
        }
    }

    fun accept(id: String, done: (Int, Boolean) -> Unit) = act(SocialAction.ACCEPT, done) { social.accept(id) }
    fun decline(id: String, done: (Int, Boolean) -> Unit) = act(SocialAction.DECLINE, done) { social.decline(id) }
    fun cancel(id: String, done: (Int, Boolean) -> Unit) = act(SocialAction.CANCEL, done) { social.cancel(id) }
    fun unblock(userId: String, done: (Int, Boolean) -> Unit) = act(SocialAction.UNBLOCK, done) { social.unblock(userId) }

    fun acceptInvitation(id: String, done: (Int, Boolean) -> Unit) = viewModelScope.launch {
        val answer = sharing.accept(id); done(answerText(R.string.inv_accepted, answer), answer !is SocialAnswer.Done)
    }
    fun declineInvitation(id: String, done: (Int, Boolean) -> Unit) = viewModelScope.launch {
        val answer = sharing.decline(id); done(answerText(R.string.inv_declined, answer), answer !is SocialAnswer.Done)
    }

    private fun act(action: SocialAction, done: (Int, Boolean) -> Unit, call: suspend () -> SocialAnswer<*>) = viewModelScope.launch {
        val answer = call()
        done(SocialMessages.of(action, answer), answer !is SocialAnswer.Done)
    }
}

/** A person's photo, or their profile icon while there is none. */
@Composable
fun PersonPhoto(api: ApiClient?, person: Person, size: Dp = 40.dp) {
    ProfilePhoto(api, person.userId, person.photoVersion, size) { AppIcon(person.icon.ifBlank { "nav_profile" }, null, size = size) }
}

/** The name of a kind of shared thing (ADR-0030). */
@Composable
fun kindName(kind: String): String = stringResource(
    when (kind) {
        "list" -> R.string.inv_kind_list
        "group" -> R.string.inv_kind_group
        "account" -> R.string.inv_kind_account
        "goal" -> R.string.inv_kind_goal
        "shared_plan" -> R.string.inv_kind_shared_plan
        "challenge" -> R.string.inv_kind_challenge
        else -> R.string.inv_kind_other
    },
)

class FriendsActions(
    val onType: (String) -> Unit = {},
    val onMore: () -> Unit = {},
    val onOpen: (Person) -> Unit = {},
    val onAccept: (FriendRequestEntity) -> Unit = {},
    val onDecline: (FriendRequestEntity) -> Unit = {},
    val onCancel: (FriendRequestEntity) -> Unit = {},
    val onUnblock: (BlockedUserEntity) -> Unit = {},
    val onAcceptInvitation: (InvitationEntity) -> Unit = {},
    val onDeclineInvitation: (InvitationEntity) -> Unit = {},
)

/** What the friends area lists while nothing is searched. */
data class FriendsLists(
    val friends: List<FriendEntity>? = null,
    val received: List<FriendRequestEntity> = emptyList(),
    val sent: List<FriendRequestEntity> = emptyList(),
    val invitations: List<InvitationEntity> = emptyList(),
    val blocked: List<BlockedUserEntity> = emptyList(),
)

/**
 * FR-SOC-001 to FR-SOC-006, FR-SHR-002: the user search; with nothing typed, the invitations and requests to
 * answer, the friends, the requests sent and the blocked users. UI-SOC-001: without friends, what they are for.
 */
@Composable
fun FriendsScreen(search: SearchState, lists: FriendsLists, actions: FriendsActions, api: ApiClient? = null) {
    LazyColumn(Modifier.fillMaxSize().imePadding().testTag("friends"), contentPadding = PaddingValues(start = Spacing.l, end = Spacing.l, top = Spacing.s, bottom = Spacing.xl)) {
        item(key = "search") {
            AppTextField(search.query, actions.onType, stringResource(R.string.soc_search), Modifier.fillMaxWidth().testTag("friends-search"),
                icon = "act_search", hint = stringResource(R.string.soc_search_hint), text = TextSpec.query())
        }
        if (search.query.isNotBlank()) {
            search.problem?.let { problem -> item(key = "problem") { Text(stringResource(problem), Modifier.padding(vertical = Spacing.m).testTag("search-problem"), color = MaterialTheme.colorScheme.error) } }
            items(search.people, key = { "s-" + it.userId }) { p -> PersonRow(api, p, Modifier.testTag("result-${p.userId}"), onClick = { actions.onOpen(p) }) }
            if (!search.loading && search.problem == null && search.people.isEmpty()) item(key = "none") {
                Text(stringResource(R.string.soc_search_none), Modifier.padding(vertical = Spacing.m).testTag("search-none"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (search.loading) item(key = "loading") { Box(Modifier.fillMaxWidth().padding(Spacing.m), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
            else if (search.more) item(key = "more") { QuietButton(stringResource(R.string.soc_more), actions.onMore, Modifier.fillMaxWidth().testTag("search-more")) }
            return@LazyColumn
        }
        if (lists.invitations.isNotEmpty()) {
            item(key = "inv-title") { SectionTitle(stringResource(R.string.inv_title)) }
            items(lists.invitations, key = { "i-" + it.id }) { inv ->
                AppCard(Modifier.fillMaxWidth().padding(bottom = Spacing.s).testTag("invitation-${inv.id}")) {
                    Text(stringResource(R.string.inv_from, inv.person().name, kindName(inv.kind), inv.thingName.orEmpty()), style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        SecondaryButton(stringResource(R.string.share_decline), { actions.onDeclineInvitation(inv) }, Modifier.weight(1f).testTag("invitation-decline-${inv.id}"))
                        PrimaryButton(stringResource(R.string.share_accept), { actions.onAcceptInvitation(inv) }, Modifier.weight(1f).testTag("invitation-accept-${inv.id}"))
                    }
                }
            }
        }
        if (lists.received.isNotEmpty()) {
            item(key = "rec-title") { SectionTitle(stringResource(R.string.soc_received)) }
            items(lists.received, key = { "r-" + it.id }) { r ->
                AppCard(Modifier.fillMaxWidth().padding(bottom = Spacing.s).testTag("received-${r.id}")) {
                    PersonRow(api, r.person(), onClick = { actions.onOpen(r.person()) })
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        SecondaryButton(stringResource(R.string.share_decline), { actions.onDecline(r) }, Modifier.weight(1f).testTag("request-decline-${r.id}"))
                        PrimaryButton(stringResource(R.string.share_accept), { actions.onAccept(r) }, Modifier.weight(1f).testTag("request-accept-${r.id}"))
                    }
                }
            }
        }
        item(key = "fr-title") { SectionTitle(stringResource(R.string.soc_friends)) }
        val friends = lists.friends
        if (friends != null && friends.isEmpty()) item(key = "empty") {
            EmptyState("nav_group_sharing", stringResource(R.string.soc_empty_title), stringResource(R.string.friends_empty_body), Modifier.testTag("friends-empty"))
        }
        items(friends.orEmpty(), key = { "f-" + it.friendshipId }) { f -> PersonRow(api, f.person(), Modifier.testTag("friend-${f.userId}"), onClick = { actions.onOpen(f.person()) }) }
        if (lists.sent.isNotEmpty()) {
            item(key = "sent-title") { SectionTitle(stringResource(R.string.soc_sent)) }
            items(lists.sent, key = { "o-" + it.id }) { r ->
                PersonRow(api, r.person(), Modifier.testTag("sent-${r.id}"), onClick = { actions.onOpen(r.person()) }) {
                    QuietButton(stringResource(R.string.soc_cancel_request), { actions.onCancel(r) }, Modifier.testTag("request-cancel-${r.id}"))
                }
            }
        }
        if (lists.blocked.isNotEmpty()) {
            item(key = "blocked-title") { SectionTitle(stringResource(R.string.soc_blocked)) }
            items(lists.blocked, key = { "b-" + it.blockId }) { b ->
                PersonRow(api, b.person(), Modifier.testTag("blocked-${b.userId}")) {
                    QuietButton(stringResource(R.string.soc_unblock), { actions.onUnblock(b) }, Modifier.testTag("unblock-${b.userId}"))
                }
            }
        }
    }
}

@Composable
private fun PersonRow(api: ApiClient?, person: Person, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) {
    // The whole row opens the person; the tag and the click are on the same node.
    val row = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).let { m -> if (onClick != null) m.clickable(onClick = onClick) else m }.then(modifier)
    Box(row) { ListRow(person.name, subtitle = "@${person.username}", leading = { PersonPhoto(api, person) }, trailing = trailing?.let { t -> { t() } }) }
}

@Composable
fun FriendsRoute(model: FriendsViewModel = viewModel()) {
    val navigator = LocalNavigator.current
    val notice = LocalNotice.current
    val search by model.search.collectAsState()
    val lists = FriendsLists(
        model.friends.collectAsState().value, model.received.collectAsState().value, model.sent.collectAsState().value,
        model.invitations.collectAsState().value, model.blocked.collectAsState().value,
    )
    var confirm by remember { mutableStateOf<Pending?>(null) }
    val shown: (Int, Boolean) -> Unit = { text, error -> notice.show(text, error) }
    FriendsScreen(search, lists, FriendsActions(
        onType = model::type, onMore = { model.more() },
        onOpen = { navigator.open(Route.UserProfile(it.userId)) },
        onAccept = { r -> confirm = Pending(R.string.soc_confirm_accept, R.string.share_accept, false) { model.accept(r.id, shown) } },
        onDecline = { r -> confirm = Pending(R.string.soc_confirm_decline, R.string.share_decline, true) { model.decline(r.id, shown) } },
        onCancel = { r -> confirm = Pending(R.string.soc_confirm_cancel, R.string.soc_cancel_request, true) { model.cancel(r.id, shown) } },
        onUnblock = { b -> confirm = Pending(R.string.soc_confirm_unblock, R.string.soc_unblock, false) { model.unblock(b.userId, shown) } },
        // DEC-210: joining a challenge takes a goal, chosen where the challenges are.
        onAcceptInvitation = { inv ->
            if (inv.kind == "challenge") navigator.open(Route.Challenges)
            else confirm = Pending(R.string.inv_confirm_accept, R.string.share_accept, false) { model.acceptInvitation(inv.id, shown) }
        },
        onDeclineInvitation = { inv -> confirm = Pending(R.string.inv_confirm_decline, R.string.share_decline, true) { model.declineInvitation(inv.id, shown) } },
    ), model.api)
    confirm?.let { p ->
        ConfirmDialog(stringResource(p.title), "", stringResource(p.button), stringResource(R.string.action_cancel),
            onConfirm = { confirm = null; p.run() }, onDismiss = { confirm = null }, destructive = p.destructive)
    }
}

private class Pending(val title: Int, val button: Int, val destructive: Boolean, val run: () -> Unit)

// ---------------------------------------------------------------- public profile

@HiltViewModel
class UserProfileViewModel @Inject constructor(private val social: SocialUseCases, val api: ApiClient) : ViewModel() {
    val view = MutableStateFlow<ProfileView?>(null)
    val problem = MutableStateFlow<Int?>(null)

    fun load(userId: String) = viewModelScope.launch {
        when (val answer = social.profile(userId)) {
            is SocialAnswer.Done -> { view.value = answer.value; problem.value = null }
            else -> problem.value = SocialMessages.problem(answer)
        }
    }

    fun act(action: SocialAction, userId: String, done: (Int, Boolean) -> Unit) = viewModelScope.launch {
        val requestId = view.value?.requestId
        val answer: SocialAnswer<*> = when (action) {
            SocialAction.SEND_REQUEST -> social.sendRequest(userId)
            SocialAction.ACCEPT -> social.accept(requestId ?: return@launch)
            SocialAction.DECLINE -> social.decline(requestId ?: return@launch)
            SocialAction.CANCEL -> social.cancel(requestId ?: return@launch)
            SocialAction.UNFRIEND -> social.unfriend(userId)
            SocialAction.BLOCK -> social.block(userId)
            SocialAction.UNBLOCK -> social.unblock(userId)
            else -> return@launch
        }
        done(SocialMessages.of(action, answer), answer !is SocialAnswer.Done)
        if (answer is SocialAnswer.Done) load(userId)
    }

    fun report(userId: String, reason: String?, text: String?, done: (Int, Boolean) -> Unit) = viewModelScope.launch {
        val answer = social.report(userId, reason, text)
        done(SocialMessages.of(SocialAction.REPORT, answer), answer !is SocialAnswer.Done)
    }
}

class ProfileActions(
    val onAction: (SocialAction) -> Unit = {},
    val onReport: () -> Unit = {},
    val onRetry: () -> Unit = {},
)

/** FR-SOC-002: photo, names, username and personal streak, with what the relation allows (FR-SOC-003 to FR-SOC-007). */
@Composable
fun UserProfileScreen(view: ProfileView?, problem: Int?, actions: ProfileActions, api: ApiClient? = null) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.l).navigationBarsPadding().testTag("user-profile"),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        if (view == null) {
            if (problem != null) {
                Text(stringResource(problem), Modifier.testTag("profile-problem"), textAlign = TextAlign.Center)
                SecondaryButton(stringResource(R.string.soc_retry), actions.onRetry, Modifier.testTag("profile-retry"))
            } else CircularProgressIndicator()
            return@Column
        }
        val p = view.profile.person()
        PersonPhoto(api, p, 96.dp)
        Text(p.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text("@${p.username}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Stat(stringResource(R.string.soc_streak_current), view.currentStreak, Modifier.weight(1f).testTag("streak-current"))
            Stat(stringResource(R.string.soc_streak_best), view.bestStreak, Modifier.weight(1f).testTag("streak-best"))
        }
        if (view.relation == "self") return@Column
        when (view.relation) {
            "friend" -> SecondaryButton(stringResource(R.string.soc_unfriend), { actions.onAction(SocialAction.UNFRIEND) }, Modifier.fillMaxWidth().testTag("profile-unfriend"))
            "request_sent" -> SecondaryButton(stringResource(R.string.soc_cancel_request), { actions.onAction(SocialAction.CANCEL) }, Modifier.fillMaxWidth().testTag("profile-cancel"))
            "request_received" -> Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                SecondaryButton(stringResource(R.string.share_decline), { actions.onAction(SocialAction.DECLINE) }, Modifier.weight(1f).testTag("profile-decline"))
                PrimaryButton(stringResource(R.string.share_accept), { actions.onAction(SocialAction.ACCEPT) }, Modifier.weight(1f).testTag("profile-accept"))
            }
            else -> PrimaryButton(stringResource(R.string.soc_add_friend), { actions.onAction(SocialAction.SEND_REQUEST) }, Modifier.fillMaxWidth().testTag("profile-add"), icon = "act_add")
        }
        QuietButton(stringResource(R.string.soc_block), { actions.onAction(SocialAction.BLOCK) }, Modifier.fillMaxWidth().testTag("profile-block"))
        QuietButton(stringResource(R.string.soc_report), actions.onReport, Modifier.fillMaxWidth().testTag("profile-report"))
    }
}

@Composable
private fun Stat(label: String, value: Int, modifier: Modifier) {
    AppCard(modifier) {
        Text("$value", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** BR-SOC-006: a reason and an optional text of up to 500 characters. */
@Composable
fun ReportSheet(onSend: (String?, String) -> Unit, onDismiss: () -> Unit) {
    var reason by remember { mutableStateOf<String?>(null) }
    var text by remember { mutableStateOf("") }
    val keep = keepLanguage()
    FormSheet(onDismiss, dirty = reason != null || text.isNotEmpty()) {
        keep {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).padding(bottom = Spacing.l).navigationBarsPadding().imePadding().testTag("report-sheet"),
                verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.soc_report_title), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.soc_report_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    ReportReason.entries.forEach { r -> AppChip(stringResource(reasonLabel(r)), reason == r.code, { reason = r.code }, Modifier.testTag("reason-${r.code}")) }
                }
                AppTextField(text, { text = it }, stringResource(R.string.soc_report_text), Modifier.fillMaxWidth().testTag("report-text"),
                    hint = stringResource(R.string.soc_report_text_hint), singleLine = false, text = TextSpec.note())
                PrimaryButton(stringResource(R.string.soc_report_send), { onSend(reason, text) }, Modifier.fillMaxWidth().testTag("report-send"))
            }
        }
    }
}

fun reasonLabel(reason: ReportReason): Int = when (reason) {
    ReportReason.SPAM -> R.string.soc_reason_spam
    ReportReason.HARASSMENT -> R.string.soc_reason_harassment
    ReportReason.SEXUAL_OR_VIOLENT -> R.string.soc_reason_sexual_or_violent
    ReportReason.IMPERSONATION -> R.string.soc_reason_impersonation
    ReportReason.OTHER -> R.string.soc_reason_other
}

@Composable
fun UserProfileRoute(userId: String, model: UserProfileViewModel = viewModel(key = "profile-$userId")) {
    val notice = LocalNotice.current
    val view by model.view.collectAsState()
    val problem by model.problem.collectAsState()
    LaunchedEffect(userId) { model.load(userId) }
    var confirming by remember { mutableStateOf<SocialAction?>(null) }
    var reporting by remember { mutableStateOf(false) }
    var offerBlock by remember { mutableStateOf(false) }
    UserProfileScreen(view, problem, ProfileActions(onAction = { confirming = it }, onReport = { reporting = true }, onRetry = { model.load(userId) }), model.api)
    confirming?.let { action ->
        val (title, button, destructive) = when (action) {
            SocialAction.SEND_REQUEST -> Triple(R.string.soc_confirm_send, R.string.soc_add_friend, false)
            SocialAction.ACCEPT -> Triple(R.string.soc_confirm_accept, R.string.share_accept, false)
            SocialAction.DECLINE -> Triple(R.string.soc_confirm_decline, R.string.share_decline, true)
            SocialAction.CANCEL -> Triple(R.string.soc_confirm_cancel, R.string.soc_cancel_request, true)
            SocialAction.UNFRIEND -> Triple(R.string.soc_confirm_unfriend, R.string.soc_unfriend, true)
            SocialAction.BLOCK -> Triple(R.string.soc_confirm_block, R.string.soc_block, true)
            else -> Triple(R.string.soc_confirm_unblock, R.string.soc_unblock, false)
        }
        val body = when (action) {
            SocialAction.UNFRIEND -> stringResource(R.string.soc_confirm_unfriend_body)
            SocialAction.BLOCK -> stringResource(R.string.soc_confirm_block_body)
            else -> ""
        }
        ConfirmDialog(stringResource(title), body, stringResource(button), stringResource(R.string.action_cancel),
            onConfirm = { confirming = null; model.act(action, userId) { t, e -> notice.show(t, e) } }, onDismiss = { confirming = null }, destructive = destructive)
    }
    if (reporting) ReportSheet(onSend = { reason, text ->
        model.report(userId, reason, text.ifBlank { null }) { t, e ->
            notice.show(t, e)
            if (!e) { reporting = false; offerBlock = true }
        }
    }, onDismiss = { reporting = false })
    // FR-SOC-007: after a report, blocking is offered.
    if (offerBlock) ConfirmDialog(stringResource(R.string.soc_confirm_block), stringResource(R.string.soc_confirm_block_body), stringResource(R.string.soc_block), stringResource(R.string.soc_not_now),
        onConfirm = { offerBlock = false; model.act(SocialAction.BLOCK, userId) { t, e -> notice.show(t, e) } }, onDismiss = { offerBlock = false }, destructive = true)
}
