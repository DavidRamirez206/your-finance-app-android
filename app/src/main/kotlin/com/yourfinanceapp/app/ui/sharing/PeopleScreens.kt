package com.yourfinanceapp.app.ui.sharing

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.accounts.data.MemberAlerts
import com.yourfinanceapp.app.core.db.ActivityEntity
import com.yourfinanceapp.app.core.db.FriendEntity
import com.yourfinanceapp.app.core.db.InvitationEntity
import com.yourfinanceapp.app.core.db.MembershipEntity
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNavigator
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.AmountField
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.SectionTitle
import com.yourfinanceapp.app.ui.components.SwitchRow
import com.yourfinanceapp.app.ui.components.TextSpec
import com.yourfinanceapp.app.ui.debts.parseMinor
import com.yourfinanceapp.app.ui.home.longDate
import com.yourfinanceapp.app.ui.notifications.NotifyOff
import com.yourfinanceapp.app.ui.notifications.canNotify
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.social.Person
import com.yourfinanceapp.app.ui.social.PersonPhoto
import com.yourfinanceapp.app.ui.social.person
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.notification.NotificationType
import com.yourfinanceapp.rules.sharing.ShareKind
import com.yourfinanceapp.rules.text.Search
import java.time.Instant
import java.time.ZoneId

class PeopleActions(
    val onInvite: () -> Unit = {},
    val onOpen: (Person) -> Unit = {},
    val onCancel: (InvitationEntity) -> Unit = {},
    val onRemove: (MembershipEntity) -> Unit = {},
    val onLeave: () -> Unit = {},
    val onAlerts: () -> Unit = {},
)

/** FR-SHR-001: on the detail of something that can be shared: who is in it, or the invitation to share it. */
@Composable
fun PeopleCard(state: PeopleState?, onOpen: () -> Unit, api: ApiClient? = null) {
    // Nothing to offer: a debt account, or something the user neither shares nor owns.
    if (state == null || (!state.shared && !state.canInvite)) return
    AppCard(Modifier.fillMaxWidth().testTag("people-card"), onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.ppl_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    if (state.shared) stringResource(R.string.ppl_count, state.members.size) else stringResource(aloneText(state.kind)),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (state.shared) Row {
                state.members.take(MAX_FACES).forEachIndexed { i, m -> Box(Modifier.offset(x = (-8 * i).dp)) { PersonPhoto(api, m.person(), 32.dp) } }
            } else AppIcon("act_invite", null, size = 24.dp, tint = MaterialTheme.colorScheme.primary)
        }
    }
}

private const val MAX_FACES = 4

private fun aloneText(kind: ShareKind): Int = when (kind) {
    ShareKind.ACCOUNT -> R.string.ppl_alone_account
    ShareKind.LIST -> R.string.ppl_alone_list
    else -> R.string.ppl_alone_group
}

/** FR-SHR-001 to FR-SHR-007: members, pending invitations, what each one put in, and the activity. */
@Composable
fun PeopleScreen(state: PeopleState?, busy: Boolean, actions: PeopleActions, api: ApiClient? = null) {
    if (state == null) return
    val display = LocalDisplay.current
    LazyColumn(Modifier.fillMaxSize().testTag("people"), contentPadding = PaddingValues(start = Spacing.l, end = Spacing.l, top = Spacing.s, bottom = Spacing.xl)) {
        if (busy) item(key = "busy") { LinearProgressIndicator(Modifier.fillMaxWidth().testTag("people-busy")) }
        item(key = "head") {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(state.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                if (state.canInvite) {
                    PrimaryButton(stringResource(R.string.ppl_invite), actions.onInvite, Modifier.fillMaxWidth().testTag("people-invite"), icon = "act_invite", enabled = !busy && state.room > 0)
                    Text(stringResource(R.string.ppl_invite_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (state.members.isNotEmpty()) item(key = "members") { SectionTitle(stringResource(R.string.ppl_members)) }
        items(state.members, key = { "m-" + it.userId }) { m ->
            val self = m.userId == state.me
            PersonLine(
                api, m.person(), if (self) stringResource(R.string.ppl_you, m.person().name) else m.person().name,
                stringResource(if (m.role == "owner") R.string.ppl_owner else R.string.ppl_member), Modifier.testTag("member-${m.userId}"),
                onClick = if (self) null else ({ actions.onOpen(m.person()) }),
            ) {
                if (state.owner && !self) QuietButton(stringResource(R.string.ppl_remove), { actions.onRemove(m) }, Modifier.testTag("member-remove-${m.userId}"), enabled = !busy)
            }
        }
        if (state.pending.isNotEmpty()) item(key = "pending") { SectionTitle(stringResource(R.string.ppl_pending)) }
        items(state.pending, key = { "i-" + it.id }) { i ->
            PersonLine(api, i.person(), i.person().name, "@${i.otherUsername}", Modifier.testTag("pending-${i.id}")) {
                if (state.owner) QuietButton(stringResource(R.string.ppl_cancel_invitation), { actions.onCancel(i) }, Modifier.testTag("pending-cancel-${i.id}"), enabled = !busy)
            }
        }
        if (state.contributions.isNotEmpty()) item(key = "contributions") {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                SectionTitle(stringResource(R.string.ppl_contributions))
                Text(stringResource(if (state.kind == ShareKind.LIST) R.string.ppl_contributions_list_hint else R.string.ppl_contributions_account_hint),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                state.contributions.forEach { c ->
                    Row(Modifier.fillMaxWidth().testTag("contribution-${c.userId}"), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(contributorName(c, state.me), style = MaterialTheme.typography.bodyLarge)
                            c.items?.let { Text(stringResource(R.string.ppl_items, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                        Text(display.shown(c.amountMinor, state.currency.orEmpty()), style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
        }
        state.alerts?.let { a ->
            item(key = "alerts") {
                // FR-NOT-008: alerts nobody would see cannot be set.
                AppCard(Modifier.fillMaxWidth().padding(top = Spacing.l).testTag("people-alerts"), onClick = actions.onAlerts.takeIf { canNotify(NotificationType.ACCOUNTS) }) {
                    Text(stringResource(R.string.ppl_alerts), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    NotifyOff(NotificationType.ACCOUNTS)
                    Text(stringResource(R.string.ppl_alerts_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (a.minEnabled) Text("${stringResource(R.string.ppl_alerts_min)}: ${display.shown(a.minThresholdMinor ?: 0, state.currency.orEmpty())}", style = MaterialTheme.typography.bodyMedium)
                    if (a.maxEnabled) Text("${stringResource(R.string.ppl_alerts_max)}: ${display.shown(a.maxThresholdMinor ?: 0, state.currency.orEmpty())}", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        if (state.shared && state.kind != ShareKind.GROUP) {
            item(key = "activity") { SectionTitle(stringResource(R.string.ppl_activity)) }
            if (state.activity.isEmpty()) item(key = "no-activity") {
                Text(stringResource(R.string.ppl_activity_empty), Modifier.testTag("activity-empty"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(state.activity, key = { "a-" + it.id }) { e ->
                Column(Modifier.fillMaxWidth().padding(vertical = Spacing.xs).testTag("activity-${e.id}")) {
                    Text(eventText(e), style = MaterialTheme.typography.bodyMedium)
                    Text(longDate(Instant.ofEpochMilli(e.receivedAt).atZone(ZoneId.systemDefault()).toLocalDate().toString()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (state.shared) item(key = "leave") {
            SecondaryButton(stringResource(R.string.ppl_leave), actions.onLeave, Modifier.fillMaxWidth().padding(top = Spacing.xl).navigationBarsPadding().testTag("people-leave"), icon = "act_logout", enabled = !busy)
        }
    }
}

@Composable
private fun contributorName(line: ContributionLine, me: String): String = when {
    line.userId == null -> stringResource(R.string.activity_deleted_user)
    line.userId == me && line.name != null -> stringResource(R.string.ppl_you, line.name)
    else -> line.name ?: stringResource(R.string.ppl_former)
}

/** BR-SHR-010: what happened, written in the reader's language; amounts hidden when the user hides them. */
@Composable
fun eventText(entry: ActivityEntity): String {
    val display = LocalDisplay.current
    val who = entry.authorName ?: stringResource(R.string.activity_deleted_user)
    val amount = entry.amountMinor?.let { display.shown(it, entry.currency.orEmpty()) }.orEmpty()
    return when (entry.event) {
        "joined" -> stringResource(R.string.ppl_event_joined, who)
        "left" -> stringResource(R.string.ppl_event_left, who)
        "spent" -> stringResource(R.string.ppl_event_spent, who, amount)
        "withdrew" -> stringResource(R.string.ppl_event_withdrew, who, amount)
        else -> stringResource(R.string.ppl_event_other, who)
    }
}

@Composable
fun PersonLine(api: ApiClient?, person: Person, title: String, detail: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).let { if (onClick != null) it.clickable(onClick = onClick) else it }.then(modifier).padding(vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        PersonPhoto(api, person)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing()
    }
}

/** Chooses one or more people among [friends], at most [max]; searched by name and username (BR-XCT-012). */
@Composable
fun FriendPickerSheet(friends: List<FriendEntity>, max: Int, hint: String, api: ApiClient?, onSend: (List<String>) -> Unit, onDismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var chosen by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val shown = remember(friends, query) { Search.filter(friends, query) { listOf(it.firstName, it.lastName, it.username) } }
    val keep = keepLanguage()
    FormSheet(onDismiss, holds = listOf(chosen)) {
        keep {
            Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.l).padding(bottom = Spacing.l).navigationBarsPadding().imePadding().testTag("friend-picker"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.ppl_invite), style = MaterialTheme.typography.titleLarge)
                Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                AppTextField(query, { query = it }, stringResource(R.string.entry_search), Modifier.fillMaxWidth().testTag("friend-picker-search"), icon = "act_search", text = TextSpec.query())
                if (shown.isEmpty()) Text(stringResource(if (friends.isEmpty()) R.string.ppl_invite_none else R.string.search_none), color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 360.dp)) {
                    items(shown, key = { it.userId }) { f ->
                        val on = f.userId in chosen
                        val toggle = { if (on) chosen = chosen - f.userId else if (chosen.size < max) chosen = chosen + f.userId }
                        PersonLine(api, f.person(), f.person().name, "@${f.username}", Modifier.testTag("pick-friend-${f.userId}"), onClick = toggle) {
                            Checkbox(on, { toggle() }, enabled = on || chosen.size < max)
                        }
                    }
                }
                PrimaryButton(stringResource(R.string.ppl_invite_send, chosen.size), { onSend(chosen) }, Modifier.fillMaxWidth().testTag("friend-picker-send"), icon = "act_invite", enabled = chosen.isNotEmpty())
            }
        }
    }
}

/** FR-ACC-020: a member's own low and high balance alerts on a joint account. */
@Composable
fun MemberAlertsSheet(initial: MemberAlerts, currency: String, onSave: (MemberAlerts) -> Unit, onDismiss: () -> Unit) {
    val format = LocalDisplay.current.format
    fun text(minor: Long?) = minor?.let { format.format(it).replace(format.thousands.toString(), "") }.orEmpty()
    var minOn by rememberSaveable { mutableStateOf(initial.minEnabled) }
    var min by rememberSaveable { mutableStateOf(text(initial.minThresholdMinor)) }
    var maxOn by rememberSaveable { mutableStateOf(initial.maxEnabled) }
    var max by rememberSaveable { mutableStateOf(text(initial.maxThresholdMinor)) }
    val keep = keepLanguage()
    // BR-ACC-006: the lowest balance without an amount is zero; the highest one needs it (BR-ACC-007).
    val value = MemberAlerts(minOn, if (minOn) (if (min.isBlank()) 0 else parseMinor(format, min)) else null, maxOn, if (maxOn) parseMinor(format, max) else null)
    FormSheet(onDismiss, holds = listOf(minOn, min, maxOn, max)) {
        keep {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).padding(bottom = Spacing.l).navigationBarsPadding().imePadding().testTag("alerts-sheet"),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Text(stringResource(R.string.ppl_alerts), style = MaterialTheme.typography.titleLarge)
                SwitchRow(stringResource(R.string.ppl_alerts_min), minOn, { minOn = it }, Modifier.testTag("alert-min"), description = stringResource(R.string.ppl_alerts_min_hint))
                if (minOn) AmountField(min, { min = it }, "${stringResource(R.string.ppl_alerts_min)} ($currency)", Modifier.fillMaxWidth().testTag("alert-min-amount"))
                SwitchRow(stringResource(R.string.ppl_alerts_max), maxOn, { maxOn = it }, Modifier.testTag("alert-max"), description = stringResource(R.string.ppl_alerts_max_hint))
                if (maxOn) AmountField(max, { max = it }, "${stringResource(R.string.ppl_alerts_max)} ($currency)", Modifier.fillMaxWidth().testTag("alert-max-amount"))
                PrimaryButton(stringResource(R.string.action_save), { onSave(value) }, Modifier.fillMaxWidth().testTag("alerts-save"), icon = "act_save",
                    enabled = (!minOn || value.minThresholdMinor != null) && (!maxOn || value.maxThresholdMinor != null))
            }
        }
    }
}

/** The card of [PeopleCard] wired: it opens the people of the thing. Nothing while the social part is off. */
@Composable
fun PeopleCardRoute(kind: ShareKind, thingId: String, model: PeopleViewModel = viewModel(key = "people-${kind.code}-$thingId")) {
    if (!com.yourfinanceapp.app.core.Features.social) return
    LaunchedEffect(kind, thingId) { model.watch(kind, thingId) }
    val state by model.state.collectAsState()
    val navigator = LocalNavigator.current
    PeopleCard(state, onOpen = { navigator.open(Route.SharedPeople(kind.code, thingId)) }, api = model.api)
}

private class Asked(val title: String, val body: String, val button: String, val destructive: Boolean = true, val run: () -> Unit)

@Composable
fun PeopleRoute(kindCode: String, thingId: String, model: PeopleViewModel = viewModel(key = "people-$kindCode-$thingId")) {
    val kind = ShareKind.of(kindCode) ?: return
    LaunchedEffect(kind, thingId) { model.watch(kind, thingId) }
    val state by model.state.collectAsState()
    val busy by model.busy.collectAsState()
    val gone by model.gone.collectAsState()
    val navigator = LocalNavigator.current
    val notice = LocalNotice.current
    LaunchedEffect(gone) { if (gone) navigator.back() }
    var asked by remember { mutableStateOf<Asked?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var alerting by rememberSaveable { mutableStateOf(false) }
    val shown: (Int, Boolean) -> Unit = { text, error -> notice.show(text, error) }
    val s = state
    val name = s?.name.orEmpty()
    val context = androidx.compose.ui.platform.LocalContext.current
    PeopleScreen(s, busy, PeopleActions(
        // Without friends there is nobody to invite: the friends screen is where they are found.
        onInvite = { if (s?.hasFriends == false) { notice.show(R.string.ppl_no_friends, true); navigator.open(Route.GroupSharing) } else picking = true },
        onOpen = { navigator.open(Route.UserProfile(it.userId)) },
        onCancel = { i -> asked = Asked(context.getString(R.string.ppl_cancel_confirm), context.getString(R.string.ppl_cancel_body, i.person().name), context.getString(R.string.ppl_cancel_invitation)) { model.cancel(i.id, shown) } },
        onRemove = { m -> asked = Asked(context.getString(R.string.ppl_remove_confirm, m.person().name), context.getString(R.string.ppl_remove_body), context.getString(R.string.ppl_remove)) { model.remove(m.userId, shown) } },
        onLeave = { asked = Asked(context.getString(R.string.ppl_leave_confirm, name), if (s?.owner == true) context.getString(R.string.ppl_leave_owner_body) else context.getString(R.string.ppl_leave_body), context.getString(R.string.ppl_leave)) { model.leave(shown) } },
        onAlerts = { alerting = true },
    ), model.api)
    if (picking && s != null) FriendPickerSheet(s.invitable, s.room, if (kind == ShareKind.ACCOUNT) context.getString(R.string.ppl_invite_account_hint) else context.getString(R.string.ppl_invite_hint), model.api, onDismiss = { picking = false }, onSend = { ids ->
        asked = Asked(context.getString(R.string.ppl_invite_confirm), if (kind == ShareKind.ACCOUNT) context.getString(R.string.ppl_invite_account_hint) else "", context.getString(R.string.ppl_invite), destructive = false) { model.invite(ids) { text, error -> shown(text, error); if (!error) picking = false } }
    })
    val alerts = s?.alerts
    if (alerting && alerts != null && canNotify(NotificationType.ACCOUNTS)) MemberAlertsSheet(alerts, s.currency.orEmpty(), onDismiss = { alerting = false }, onSave = { a ->
        asked = Asked(context.getString(R.string.ppl_alerts_confirm), "", context.getString(R.string.action_save), destructive = false) { model.setAlerts(a) { text, error -> shown(text, error); if (!error) alerting = false } }
    })
    asked?.let { a ->
        ConfirmDialog(a.title, a.body, a.button, stringResource(R.string.action_cancel), onConfirm = { asked = null; a.run() }, onDismiss = { asked = null }, destructive = a.destructive)
    }
}
