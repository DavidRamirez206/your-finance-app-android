package com.yourfinanceapp.app.ui.sharing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.accounts.data.MemberAlerts
import com.yourfinanceapp.app.accounts.domain.JointAccountUseCases
import com.yourfinanceapp.app.core.db.ActivityEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.DataChanges
import com.yourfinanceapp.app.core.db.FriendEntity
import com.yourfinanceapp.app.core.db.InvitationEntity
import com.yourfinanceapp.app.core.db.MembershipEntity
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.sharing.domain.SharingAction
import com.yourfinanceapp.app.sharing.domain.SharingMessages
import com.yourfinanceapp.app.sharing.domain.SharingUseCases
import com.yourfinanceapp.app.shopping.domain.ShoppingUseCases
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.ui.social.answerText
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.sharing.Memberships
import com.yourfinanceapp.rules.sharing.ShareKind
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What one person put into the thing (BR-SHR-007): [userId] null is a deleted user, [name] null someone who left. */
data class ContributionLine(val userId: String?, val name: String?, val amountMinor: Long, val items: Int? = null)

/** Everyone in a shared thing, or in one that can be shared, and what the user may do about it. */
data class PeopleState(
    val kind: ShareKind,
    val thingId: String,
    val name: String,
    /** The currency of its amounts; null when it has none. */
    val currency: String?,
    val me: String,
    val owner: Boolean,
    /** BR-ACC-018: a debt account is never shared, nor a disabled one offered. */
    val shareable: Boolean = true,
    val members: List<MembershipEntity> = emptyList(),
    val pending: List<InvitationEntity> = emptyList(),
    /** The friends who are neither in it nor invited. */
    val invitable: List<FriendEntity> = emptyList(),
    val hasFriends: Boolean = false,
    val contributions: List<ContributionLine> = emptyList(),
    val activity: List<ActivityEntity> = emptyList(),
    /** FR-ACC-020: the user's own alerts on a joint account of someone else; null when they do not apply. */
    val alerts: MemberAlerts? = null,
) {
    val shared: Boolean get() = members.size > 1

    /** BR-SHR-002: how many more fit. */
    val room: Int get() = (Memberships.MAX_PEOPLE - members.size.coerceAtLeast(1) - pending.size).coerceAtLeast(0)
    val canInvite: Boolean get() = owner && shareable
}

/** Reads [PeopleState] from the device; null when the thing is not on it (any more). */
suspend fun peopleOf(db: AppDatabase, joint: JointAccountUseCases, shopping: ShoppingUseCases, kind: ShareKind, thingId: String): PeopleState? {
    val me = db.profile().myId()
    val members = db.sharing().members(kind.code, thingId)
    val ownerByRole = members.any { it.userId == me && it.role == "owner" }
    val base = when (kind) {
        ShareKind.ACCOUNT -> db.ledger().account(thingId)?.let {
            PeopleState(kind, thingId, it.name, it.currency, me, owner = it.ownerId == null, shareable = !AccountType.fromCode(it.type).isDebt && !it.disabled)
        }
        ShareKind.LIST -> db.shopping().list(thingId)?.let { PeopleState(kind, thingId, it.name, it.currency, me, owner = it.ownerId == me) }
        ShareKind.GROUP -> db.groups().group(thingId)?.let { PeopleState(kind, thingId, it.name, null, me, owner = ownerByRole) }
        else -> null
    } ?: return null
    val pending = db.sharing().observePendingOf(kind.code, thingId).first()
    val friends = db.social().friends()
    val inside = (members.map { it.userId } + pending.map { it.otherUserId }).toSet()
    val names = members.associate { it.userId to "${it.firstName} ${it.lastName}".trim() }
    val contributions = if (members.size < 2) emptyList() else when (kind) {
        ShareKind.ACCOUNT -> {
            val known = db.activity().authorsOf(thingId).associate { it.userId to it.name } + names
            joint.contributions(thingId, 0, Long.MAX_VALUE).map { (id, amount) -> ContributionLine(id, known[id], amount) }
        }
        ShareKind.LIST -> shopping.contributions(thingId).map { (id, c) -> ContributionLine(id, names[id], c.totalMinor, c.items) }
        else -> emptyList()
    }
    return base.copy(
        members = members, pending = pending, invitable = friends.filter { it.userId !in inside }, hasFriends = friends.isNotEmpty(),
        contributions = contributions.sortedByDescending { it.amountMinor },
        // A group tells its own activity, with its budgets and shared expenses (FR-GRP-007).
        activity = if (members.size < 2 || kind == ShareKind.GROUP) emptyList() else joint.observeActivity(kind.code, thingId).first(),
        alerts = if (kind != ShareKind.ACCOUNT || base.owner || members.isEmpty()) null
        else joint.observeAlerts(thingId).first()?.let { MemberAlerts(it.minAlertEnabled, it.minAlertThresholdMinor, it.maxAlertEnabled, it.maxAlertThresholdMinor) } ?: MemberAlerts(false, null, false, null),
    )
}

/** The people of a shared thing (FR-SHR-001 to FR-SHR-007). */
@HiltViewModel
class PeopleViewModel @Inject constructor(
    private val db: AppDatabase,
    private val sharing: SharingUseCases,
    private val joint: JointAccountUseCases,
    private val shopping: ShoppingUseCases,
    val api: ApiClient,
) : ViewModel() {
    private val _state = MutableStateFlow<PeopleState?>(null)
    val state: StateFlow<PeopleState?> = _state.asStateFlow()

    /** The user is no longer in it, or it was deleted. */
    private val _gone = MutableStateFlow(false)
    val gone: StateFlow<Boolean> = _gone.asStateFlow()

    /** An action is on its way: the others wait, so a second touch sends nothing. */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private var watching: Job? = null
    private var key: Pair<ShareKind, String>? = null

    fun watch(kind: ShareKind, thingId: String) {
        if (key == kind to thingId) return
        key = kind to thingId
        watching?.cancel()
        watching = viewModelScope.launch {
            DataChanges.observeShared(db).collectLatest {
                // A failed read keeps what was shown.
                val read = guardedSuspend<Result<PeopleState?>>("people.load", Result.failure(IllegalStateException())) { Result.success(peopleOf(db, joint, shopping, kind, thingId)) }
                if (read.isFailure) return@collectLatest
                _state.value = read.getOrNull()
                _gone.value = read.getOrNull() == null
            }
        }
    }

    fun invite(userIds: List<String>, done: (Int, Boolean) -> Unit) = act(SharingAction.INVITE, done) { kind, id -> sharing.invite(kind, id, userIds) }
    fun cancel(invitationId: String, done: (Int, Boolean) -> Unit) = act(SharingAction.CANCEL, done) { _, _ -> sharing.cancel(invitationId) }
    fun remove(userId: String, done: (Int, Boolean) -> Unit) = act(SharingAction.REMOVE, done) { kind, id -> sharing.remove(kind, id, userId) }
    fun leave(done: (Int, Boolean) -> Unit) = act(SharingAction.LEAVE, done) { kind, id -> sharing.leave(kind, id) }

    fun setAlerts(alerts: MemberAlerts, done: (Int, Boolean) -> Unit) = run({ answerText(R.string.ppl_alerts_saved, it) }, done) { _, id -> joint.setAlerts(id, alerts) }

    private fun act(action: SharingAction, done: (Int, Boolean) -> Unit, call: suspend (String, String) -> SocialAnswer<*>) = run({ SharingMessages.of(action, it) }, done, call)

    private fun run(text: (SocialAnswer<*>) -> Int, done: (Int, Boolean) -> Unit, call: suspend (String, String) -> SocialAnswer<*>) {
        val (kind, id) = key ?: return
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            try {
                val answer = call(kind.code, id)
                done(text(answer), answer !is SocialAnswer.Done)
            } finally {
                _busy.value = false
            }
        }
    }
}
