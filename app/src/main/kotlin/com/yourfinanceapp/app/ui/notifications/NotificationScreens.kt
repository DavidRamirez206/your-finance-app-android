package com.yourfinanceapp.app.ui.notifications

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.ActionMessages
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.NotificationEntity
import com.yourfinanceapp.app.notifications.domain.NotificationUseCases
import com.yourfinanceapp.app.notifications.domain.UnsyncedNotifier
import com.yourfinanceapp.app.notifications.domain.unbroken
import com.yourfinanceapp.app.notifications.push.NoticeChannel
import com.yourfinanceapp.app.ui.common.LocalNavigator
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.EmptyState
import com.yourfinanceapp.app.ui.components.IconBadge
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.SwitchRow
import com.yourfinanceapp.app.ui.components.TimeDialog
import com.yourfinanceapp.app.ui.components.timeLabel
import com.yourfinanceapp.app.ui.home.shortDate
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.notification.NotificationType
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalTime
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** One type of the notification settings with its state and, for a reminder, its time (FR-NOT-003). */
/** [change] is null when it was already uploaded or given up; [blocking] is the stopped change holding the queue. [named] says what each one is. */
data class StuckUpload(val change: com.yourfinanceapp.app.core.db.OutboxEntity?, val blocking: com.yourfinanceapp.app.core.db.OutboxEntity?, val behind: Int,
    val named: Map<Long, com.yourfinanceapp.app.ui.sync.WaitingChange> = emptyMap())

data class PreferenceRow(val type: NotificationType, val enabled: Boolean, val time: LocalTime?, val days: List<Int>? = null)

/** DEC-204: the warranty reminders stored, or the default of 30 days. */
fun warrantyDays(stored: String?): List<Int> =
    stored?.split(',')?.mapNotNull { it.trim().toIntOrNull() }?.takeIf { it.isNotEmpty() } ?: com.yourfinanceapp.rules.warranty.Warranties.DEFAULT_REMINDER_DAYS

@HiltViewModel
class NotificationsViewModel @Inject constructor(
    private val db: AppDatabase,
    private val notifications: NotificationUseCases,
    private val uploader: com.yourfinanceapp.app.core.sync.OutboxUploader,
    private val giveUp: com.yourfinanceapp.app.ui.sync.GiveUpQuestion,
) : ViewModel() {
    val inbox: StateFlow<List<NotificationEntity>?> = notifications.inbox().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Every type in its order (BR-NOT-001); a type the device has not downloaded yet shows its default. */
    val preferences: StateFlow<List<PreferenceRow>> = notifications.preferences().map { stored ->
        val byType = stored.associateBy { it.type }
        NotificationType.entries.filter { com.yourfinanceapp.app.core.Features.social || it !in SOCIAL_TYPES }.map { type ->
            val row = byType[type.code]
            PreferenceRow(
                type, row?.enabled ?: type.enabledByDefault, if (type.scheduled) row?.reminderTime?.let(LocalTime::parse) ?: type.defaultTime else null,
                if (type == NotificationType.WARRANTIES) warrantyDays(row?.reminderDays) else null,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** BR-NOT-004: opening marks it read; the route of what it is about, or null when that no longer exists. */
    fun open(id: String, done: (Route?, Boolean) -> Unit) = viewModelScope.launch {
        val opened = notifications.open(id) ?: return@launch done(null, false)
        // The change that did not upload is explained in a dialog, not by opening the records.
        if (opened.targetType == UnsyncedNotifier.TARGET && opened.targetId != null) { stuck.value = stuckOf(opened.targetId); return@launch done(null, false) }
        val route = when (val target = NotificationTargets.of(db, opened.targetType, opened.targetId)) {
            is Target.Open -> target.route
            Target.Gone -> return@launch done(null, true)
            Target.Nowhere -> null
        }
        done(route, false)
    }

    /** The change an unsynced notification is about, what blocks the queue and how many wait behind it. */
    val stuck = kotlinx.coroutines.flow.MutableStateFlow<StuckUpload?>(null)

    private suspend fun stuckOf(commandId: String): StuckUpload {
        val queue = db.outbox().all().sortedBy { it.position }
        val change = queue.firstOrNull { it.commandId == commandId }
        val blocking = queue.firstOrNull { it.state == com.yourfinanceapp.app.core.db.OutboxState.FAILED }
        val behind = if (blocking == null) 0 else queue.count { it.position > blocking.position }
        return StuckUpload(change, blocking, behind, listOfNotNull(change, blocking).associate { it.position to giveUp.describe(it) })
    }

    fun retry(position: Long, then: () -> Unit) = viewModelScope.launch { uploader.retry(position); stuck.value = null; then() }
    val asked: StateFlow<com.yourfinanceapp.app.ui.sync.GiveUp?> = giveUp.asked
    fun askToDiscard(position: Long) = viewModelScope.launch { giveUp.ask(position) }
    fun keep() = giveUp.dismiss()
    fun discard(then: () -> Unit) = viewModelScope.launch { if (giveUp.accept()) { stuck.value = null; then() } }

    fun markAllRead() = viewModelScope.launch { notifications.markAllRead() }

    /** FR-NOT-007: clears the inbox; it never fails here (the clearing is uploaded later). */
    fun clear(done: () -> Unit) = viewModelScope.launch { notifications.clear(); done() }

    fun setEnabled(type: NotificationType, on: Boolean, done: (RuleResult<Unit>) -> Unit) = viewModelScope.launch { done(notifications.setEnabled(type.code, on)) }

    fun setTime(type: NotificationType, time: LocalTime, done: (RuleResult<Unit>) -> Unit) = viewModelScope.launch { done(notifications.setReminderTime(type.code, time)) }

    fun setWarrantyDays(days: List<Int>, done: (RuleResult<Unit>) -> Unit) = viewModelScope.launch { done(notifications.setWarrantyReminders(days)) }
}

/** UI-NOT-001: newest first, unread marked, "Mark all as read", and the settings at the top right. */
@Composable
fun NotificationsScreen(items: List<NotificationEntity>?, zone: String, onOpen: (String) -> Unit, onMarkAll: () -> Unit, onSettings: () -> Unit, onClear: () -> Unit = {}) {
    // FR-NOT-007: clearing asks first; declining keeps every entry (AC-NOT-007-02).
    var clearing by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    if (clearing) com.yourfinanceapp.app.ui.components.ConfirmDialog(stringResource(R.string.not_clear_confirm), stringResource(R.string.not_clear_body),
        stringResource(R.string.not_clear), stringResource(R.string.action_cancel),
        onConfirm = { clearing = false; onClear() }, onDismiss = { clearing = false }, destructive = true)
    Column(Modifier.fillMaxSize().testTag("notifications")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.l), verticalAlignment = Alignment.CenterVertically) {
            if (items.orEmpty().any { !it.read }) QuietButton(stringResource(R.string.not_mark_all), onMarkAll, Modifier.testTag("not-mark-all"))
            Spacer(Modifier.weight(1f))
            // FR-NOT-007: clearing the history, while there is something to clear.
            if (items.orEmpty().isNotEmpty()) QuietButton(stringResource(R.string.not_clear), { clearing = true }, Modifier.testTag("not-clear"))
            IconButton(onSettings, Modifier.testTag("not-settings")) { AppIcon("nav_settings", stringResource(R.string.not_settings_title)) }
        }
        NotifyOffBar()
        if (items != null && items.isEmpty()) {
            EmptyState("nav_notifications", stringResource(R.string.not_empty_title), stringResource(R.string.not_empty_body), Modifier.padding(Spacing.l)) {}
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Spacing.l, end = Spacing.l, bottom = Spacing.xxl), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            items(items.orEmpty(), key = { it.id }) { n ->
                AppCard(Modifier.fillMaxWidth().animateItem().testTag("not-${n.id}"), onClick = { onOpen(n.id) }) {
                    Row(verticalAlignment = Alignment.Top) {
                        NoticeIcon(n)
                        Spacer(Modifier.width(Spacing.m))
                        Column(Modifier.weight(1f)) {
                            Text(n.title.unbroken(), style = MaterialTheme.typography.bodyLarge, fontWeight = if (n.read) FontWeight.Normal else FontWeight.SemiBold)
                            Text(n.body.unbroken(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(shortDate(n.createdAt, zone), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

/** UI-NOT-001: what an entry is about, by the icon of its type, and a dot while it is unread; one of a type the app does not know has the bell. */
@Composable
private fun NoticeIcon(entry: NotificationEntity) {
    val key = NotificationType.entries.firstOrNull { it.code == entry.type }?.let(::typeIcon) ?: "nav_notifications"
    val colors = MaterialTheme.colorScheme
    Box {
        if (entry.read) IconBadge(key, colors.surfaceVariant, colors.onSurfaceVariant) else IconBadge(key, colors.primaryContainer, colors.onPrimaryContainer)
        if (!entry.read) Box(Modifier.align(Alignment.TopEnd).size(14.dp).clip(CircleShape).background(colors.surface).padding(2.dp).clip(CircleShape).background(colors.primary).testTag("not-unread-${entry.id}"))
    }
}

fun typeIcon(type: NotificationType): String = NoticeChannel.ICON + type.code

/** DEC-214: the types about friends and shared things, left out of a build without social features. */
val SOCIAL_TYPES = setOf(NotificationType.SHARING, NotificationType.JOINT_ACCOUNT_ACTIVITY, NotificationType.FRIENDS)

fun typeLabel(type: NotificationType): Int = when (type) {
    NotificationType.USAGE_REMINDER -> R.string.nt_usage_reminder
    NotificationType.WEEKLY_SUMMARY -> R.string.nt_weekly_summary
    NotificationType.ACCOUNTS -> R.string.nt_accounts
    NotificationType.UNSYNCED -> R.string.nt_unsynced
    NotificationType.BUDGETS -> R.string.nt_budgets
    NotificationType.PLANNED_PAYMENTS -> R.string.nt_planned_payments
    NotificationType.DEBTS -> R.string.nt_debts
    NotificationType.GOALS -> R.string.nt_goals
    NotificationType.SHARING -> R.string.nt_sharing
    NotificationType.JOINT_ACCOUNT_ACTIVITY -> R.string.nt_joint_account_activity
    NotificationType.FRIENDS -> R.string.nt_friends
    NotificationType.WARRANTIES -> R.string.nt_warranties
}

/** When each type comes, in one line. */
fun typeAbout(type: NotificationType): Int = when (type) {
    NotificationType.USAGE_REMINDER -> R.string.nt_usage_reminder_about
    NotificationType.WEEKLY_SUMMARY -> R.string.nt_weekly_summary_about
    NotificationType.ACCOUNTS -> R.string.nt_accounts_about
    NotificationType.UNSYNCED -> R.string.nt_unsynced_about
    NotificationType.BUDGETS -> R.string.nt_budgets_about
    NotificationType.PLANNED_PAYMENTS -> R.string.nt_planned_payments_about
    NotificationType.DEBTS -> R.string.nt_debts_about
    NotificationType.GOALS -> R.string.nt_goals_about
    NotificationType.SHARING -> R.string.nt_sharing_about
    NotificationType.JOINT_ACCOUNT_ACTIVITY -> R.string.nt_joint_account_activity_about
    NotificationType.FRIENDS -> R.string.nt_friends_about
    NotificationType.WARRANTIES -> R.string.nt_warranties_about
}

/** What brings the text of a quiet button under the name of its type, after the icon. */
private val UNDER_NAME = 28.dp

/**
 * FR-NOT-003, UI-NOT-002: one switch per type; reminders show their time, chosen on a clock (BR-NOT-005). What the phone
 * does not let the app notify cannot be changed until it does, and says why (FR-NOT-008).
 */
@Composable
fun NotificationSettingsScreen(
    rows: List<PreferenceRow>, onToggle: (NotificationType, Boolean) -> Unit, onTime: (NotificationType, LocalTime) -> Unit, onDays: (List<Int>) -> Unit = {},
) {
    val notify = LocalNotify.current
    var choosing by rememberSaveable { mutableStateOf<String?>(null) }
    var choosingDays by rememberSaveable { mutableStateOf(false) }
    var timing by rememberSaveable { mutableStateOf<Pair<String, String>?>(null) }
    LazyColumn(Modifier.fillMaxSize().testTag("notification-settings"), contentPadding = PaddingValues(horizontal = Spacing.l, vertical = Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        if (!notify.state.allowed) item(key = "off") {
            AppCard(Modifier.fillMaxWidth()) { NotifyReason(stringResource(R.string.notify_off), stringResource(R.string.notify_activate), { notify.activate(null) }, tag = "notify-off") }
        }
        // ADR-0044: restricted, the phone keeps the reminders until the app is opened.
        if (notify.state.allowed && notify.state.restricted) item(key = "restricted") {
            AppCard(Modifier.fillMaxWidth()) { NotifyReason(stringResource(R.string.notify_restricted), stringResource(R.string.notify_battery_open), notify.allowBackground, tag = "notify-restricted") }
        }
        // ADR-0044: without it the phone chooses when a reminder comes, within the minutes after its time.
        if (notify.state.allowed && !notify.state.exact) item(key = "exact") {
            AppCard(Modifier.fillMaxWidth()) { NotifyReason(stringResource(R.string.notify_exact), stringResource(R.string.notify_exact_allow), notify.allowExact, tag = "notify-exact") }
        }
        items(rows, key = { it.type.code }) { row ->
            val can = notify.state.can(row.type)
            AppCard(Modifier.fillMaxWidth()) {
                SwitchRow(stringResource(typeLabel(row.type)), row.enabled, { onToggle(row.type, it) }, Modifier.testTag("nt-${row.type.code}"), stringResource(typeAbout(row.type)), typeIcon(row.type), can)
                row.time?.let { t ->
                    QuietButton(stringResource(if (row.type == NotificationType.WEEKLY_SUMMARY) R.string.not_time_monday else R.string.not_time, timeLabel(t)), { choosing = row.type.code }, Modifier.padding(start = UNDER_NAME).testTag("nt-time-${row.type.code}"), enabled = can)
                }
                row.days?.let { d -> QuietButton(warrantyDaysLabel(d), { choosingDays = true }, Modifier.padding(start = UNDER_NAME).testTag("nt-days-${row.type.code}"), enabled = can) }
                // The whole app says it above; a kind that the user silenced on its own, here.
                if (notify.state.allowed) NotifyOff(row.type)
            }
        }
        // Some makers close the apps by themselves without telling them: where to allow it, always at hand. After the types:
        // alone until they are read, the list would stay on it, at the end.
        if (notify.state.allowed && !notify.state.restricted && rows.isNotEmpty()) item(key = "battery") {
            Column(Modifier.fillMaxWidth().padding(vertical = Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(stringResource(R.string.notify_battery), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                QuietButton(stringResource(R.string.notify_battery_open), notify.allowBackground, Modifier.testTag("notify-battery"))
            }
        }
    }
    // FR-NOT-008: what was open to change it closes when the phone stops letting it notify.
    NotificationType.entries.firstOrNull { it.code == choosing && notify.state.can(it) }?.let { type ->
        val current = rows.firstOrNull { it.type == type }?.time ?: return@let
        TimeDialog(stringResource(typeLabel(type)), current, onPick = { choosing = null; if (it != current) timing = type.code to it.toString() }, onDismiss = { choosing = null })
    }
    if (choosingDays && notify.state.can(NotificationType.WARRANTIES)) WarrantyRemindersSheet(rows.firstOrNull { it.type == NotificationType.WARRANTIES }?.days.orEmpty(), onSave = { choosingDays = false; onDays(it) }, onDismiss = { choosingDays = false })
    // DEC-166: a switch applies at once; a reminder time is not in that list, so it asks first.
    timing?.let { (code, time) ->
        val t = NotificationType.entries.first { it.code == code }
        if (!notify.state.can(t)) return@let
        val question = if (t == NotificationType.WEEKLY_SUMMARY) R.string.not_time_monday_confirm else R.string.not_time_confirm
        ConfirmDialog(stringResource(question, timeLabel(LocalTime.parse(time))), stringResource(typeLabel(t)), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { timing = null; onTime(t, LocalTime.parse(time)) }, onDismiss = { timing = null })
    }
}

@Composable
fun NotificationsRoute(model: NotificationsViewModel = viewModel()) {
    val items by model.inbox.collectAsState()
    val navigator = LocalNavigator.current
    val notice = LocalNotice.current
    val stuck by model.stuck.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    NotificationsScreen(items, ZoneId.systemDefault().id, onOpen = { id ->
        model.open(id) { route, gone -> if (gone) notice.show(R.string.msg_rule_xct_008_not_found, true) else route?.let(navigator::open) }
    }, onMarkAll = model::markAllRead, onSettings = { navigator.open(Route.NotificationSettings) }, onClear = { model.clear { notice.show(R.string.not_cleared, false) } })
    stuck?.let { s ->
        StuckUploadDialog(s, ZoneId.systemDefault().id,
            onRetry = { p -> model.retry(p) { com.yourfinanceapp.app.core.sync.UploadWorker.schedule(context) } },
            onDiscard = { p -> model.askToDiscard(p) },
            onAll = { model.stuck.value = null; navigator.open(Route.PendingChanges) },
            onClose = { model.stuck.value = null })
    }
    val asked by model.asked.collectAsState()
    asked?.let { question ->
        com.yourfinanceapp.app.ui.sync.GiveUpDialog(question, ZoneId.systemDefault().id, onConfirm = {
            model.discard { com.yourfinanceapp.app.core.sync.UploadWorker.schedule(context); notice.show(question.done, false) }
        }, onDismiss = model::keep)
    }
}

@Composable
fun NotificationSettingsRoute(model: NotificationsViewModel = viewModel()) {
    val rows by model.preferences.collectAsState()
    val notice = LocalNotice.current
    fun report(r: RuleResult<Unit>) = notice.show(ActionMessages.of(com.yourfinanceapp.app.core.Action.NOTIFICATION_SETTINGS_SAVED, r), r is RuleResult.Rejected)
    NotificationSettingsScreen(rows, onToggle = { t, on -> model.setEnabled(t, on, ::report) }, onTime = { t, time -> model.setTime(t, time, ::report) },
        onDays = { model.setWarrantyDays(it, ::report) })
}

/**
 * FR-XCT-007: what did not upload and why, which change is holding the others, and how many wait behind it.
 * The stopped change can be sent again or given up right here; [onDiscard] asks first.
 */
@Composable
fun StuckUploadDialog(stuck: StuckUpload, zone: String, onRetry: (Long) -> Unit, onDiscard: (Long) -> Unit, onAll: () -> Unit, onClose: () -> Unit) {
    val keep = com.yourfinanceapp.app.ui.shell.keepLanguage()
    val blocking = stuck.blocking
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose, modifier = Modifier.testTag("stuck-dialog"),
        title = { keep { Text(stringResource(R.string.stuck_title)) } },
        text = {
            keep {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    val change = stuck.change
                    if (change == null) Text(stringResource(R.string.stuck_already_gone), modifier = Modifier.testTag("stuck-gone"))
                    else {
                        StuckLine(R.string.stuck_what, stuck.named[change.position], change, zone)
                        val reason = com.yourfinanceapp.app.core.UserMessages.uploadReason(change.failureRuleId, change.failureMessageKey, change.state == com.yourfinanceapp.app.core.db.OutboxState.FAILED)
                        StuckLine(R.string.stuck_why, stringResource(reason))
                    }
                    if (blocking != null) {
                        val same = blocking.commandId == stuck.change?.commandId
                        if (same) StuckLine(R.string.stuck_blocking, stringResource(R.string.stuck_blocking_this))
                        else StuckLine(R.string.stuck_blocking, stuck.named[blocking.position], blocking, zone)
                        if (stuck.behind > 0) Text(androidx.compose.ui.res.pluralStringResource(R.plurals.stuck_behind, stuck.behind, stuck.behind), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("stuck-behind"))
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                            PrimaryButton(stringResource(R.string.pending_retry), { onRetry(blocking.position) }, Modifier.weight(1f).testTag("stuck-retry"), icon = "act_sync")
                            SecondaryButton(stringResource(R.string.pending_discard), { onDiscard(blocking.position) }, Modifier.weight(1f).testTag("stuck-discard"), icon = "act_delete")
                        }
                    } else if (stuck.change != null) Text(stringResource(R.string.stuck_nothing_blocks), style = MaterialTheme.typography.bodyMedium)
                    QuietButton(stringResource(R.string.stuck_all), onAll, Modifier.testTag("stuck-all"))
                }
            }
        },
        confirmButton = { keep { QuietButton(stringResource(R.string.action_close), onClose, Modifier.testTag("stuck-close")) } },
    )
}

@Composable
private fun StuckLine(label: Int, value: String) {
    Column {
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

/** BR-XCT-017: a change under its [label], as the user recognizes it. */
@Composable
private fun StuckLine(label: Int, named: com.yourfinanceapp.app.ui.sync.WaitingChange?, change: com.yourfinanceapp.app.core.db.OutboxEntity, zone: String) {
    Column {
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        com.yourfinanceapp.app.ui.sync.ChangeLines(named ?: com.yourfinanceapp.app.ui.sync.WaitingChange(change.position, change.type, change.recordedAt), zone)
    }
}

/** DEC-204: "30, 15 and 3 days before". */
@Composable
fun warrantyDaysLabel(days: List<Int>): String {
    val list = days.joinToString(", ").let { text ->
        if (days.size < 2) text else days.dropLast(1).joinToString(", ") + " " + stringResource(R.string.war_reminders_and) + " " + days.last()
    }
    return androidx.compose.ui.res.pluralStringResource(R.plurals.war_reminders_label, days.last(), list)
}

/** The days a warranty reminder can be chosen among (DEC-204). */
val WARRANTY_REMINDER_CHOICES = listOf(365, 180, 120, 90, 60, 45, 30, 20, 15, 10, 7, 5, 3, 2, 1)

/**
 * DEC-204: up to three reminders before a warranty expires, each equal to or fewer days than the one before.
 * Each one is chosen from a list that only offers what keeps that order; saving asks to confirm.
 */
@Composable
fun WarrantyRemindersSheet(initial: List<Int>, onSave: (List<Int>) -> Unit, onDismiss: () -> Unit) {
    var days by rememberSaveable { mutableStateOf(initial.ifEmpty { com.yourfinanceapp.rules.warranty.Warranties.DEFAULT_REMINDER_DAYS }) }
    var picking by rememberSaveable { mutableStateOf<Int?>(null) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    val keep = com.yourfinanceapp.app.ui.shell.keepLanguage()
    com.yourfinanceapp.app.ui.components.FormSheet(onDismiss, holds = listOf(days)) {
        keep {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(Spacing.l).testTag("war-reminders"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.war_reminders_title), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.war_reminders_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                days.forEachIndexed { i, d ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        com.yourfinanceapp.app.ui.components.ListRow(
                            stringResource(R.string.war_reminder_n, i + 1), Modifier.weight(1f).testTag("war-reminder-$i"),
                            subtitle = androidx.compose.ui.res.pluralStringResource(R.plurals.war_days_before, d, d), onClick = { picking = i },
                        )
                        if (days.size > 1) IconButton({ days = days.filterIndexed { j, _ -> j != i } }, Modifier.testTag("war-reminder-remove-$i")) {
                            AppIcon("act_delete", stringResource(R.string.war_reminder_remove))
                        }
                    }
                }
                if (days.size < com.yourfinanceapp.rules.warranty.Warranties.MAX_REMINDERS && days.last() > 1) {
                    QuietButton(stringResource(R.string.war_reminder_add), {
                        days = days + (WARRANTY_REMINDER_CHOICES.firstOrNull { it < days.last() } ?: 1)
                    }, Modifier.testTag("war-reminder-add"))
                }
                com.yourfinanceapp.app.ui.components.PrimaryButton(stringResource(R.string.action_save), { if (days == initial) onDismiss() else confirming = true }, Modifier.fillMaxWidth().testTag("war-reminders-save"), icon = "act_save")
            }
        }
    }
    picking?.let { i ->
        // Only what stays equal to or fewer days than the reminder before, and not fewer than the one after.
        val upper = days.getOrNull(i - 1) ?: com.yourfinanceapp.rules.warranty.Warranties.MAX_REMINDER_DAYS
        val lower = days.getOrNull(i + 1) ?: 1
        val choices = (WARRANTY_REMINDER_CHOICES + days[i]).distinct().filter { it in lower..upper }.sortedDescending()
        com.yourfinanceapp.app.ui.components.SearchSheet(stringResource(R.string.war_reminder_n, i + 1),
            choices.map { c -> com.yourfinanceapp.app.ui.components.SheetRow(c.toString(), androidx.compose.ui.res.pluralStringResource(R.plurals.war_days_before, c, c), selected = c == days[i]) },
            onPick = { v -> days = days.toMutableList().also { it[i] = v.toInt() }; picking = null }, onDismiss = { picking = null }, tag = "war-reminder-days")
    }
    if (confirming) {
        com.yourfinanceapp.app.ui.components.ConfirmDialog(warrantyDaysLabel(days), stringResource(R.string.war_reminders_title), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { confirming = false; onSave(days) }, onDismiss = { confirming = false })
    }
}
