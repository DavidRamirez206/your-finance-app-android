package com.yourfinanceapp.app.sharing.domain

import com.yourfinanceapp.app.core.sync.OnlineCommands
import com.yourfinanceapp.rules.account.JointAccounts
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.sharing.ShareKind
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.InvitationEntity
import com.yourfinanceapp.app.core.db.MembershipEntity
import com.yourfinanceapp.app.sharing.data.SharingApi
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.sharing.InvitationContext
import com.yourfinanceapp.rules.sharing.LeaveWarning
import com.yourfinanceapp.rules.sharing.Memberships
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import java.time.Instant

/**
 * Invitations and members of every shared thing (FR-SHR-001 to FR-SHR-003, ADR-0030). Every change goes
 * to the server; the device learns its outcome from the change feed, downloaded right after it.
 *
 * BR-XCT-009 (DEC-128): offline, what the user shares stays readable, but every action is refused at once
 * with [SocialAnswer.Offline]: nothing is sent and nothing is queued.
 */
class SharingUseCases(
    private val db: AppDatabase,
    private val api: SharingApi,
    private val isOnline: () -> Boolean,
    private val refresh: suspend () -> Unit,
) {
    fun members(kind: String, thingId: String): Flow<List<MembershipEntity>> = db.sharing().observeMembers(kind, thingId)

    /** Invitations waiting for the user's answer. */
    fun received(): Flow<List<InvitationEntity>> = db.sharing().observeReceived()

    fun pendingOf(kind: String, thingId: String): Flow<List<InvitationEntity>> = db.sharing().observePendingOf(kind, thingId)

    /**
     * FR-SHR-001: the friends are checked here first with what the device knows (BR-SHR-001 to BR-SHR-003),
     * so a request that cannot pass is not sent; the server checks everything again.
     */
    suspend fun invite(kind: String, thingId: String, userIds: List<String>): SocialAnswer<List<String>> = guardedSuspend("sharing.invite", SocialAnswer.NoConnection) {
        if (!isOnline()) return@guardedSuspend SocialAnswer.Offline
        val me = db.profile().get()?.userId
        val members = db.sharing().members(kind, thingId)
        // The first invitation is what makes a thing shared: until then it has no members, only its owner.
        val owner = if (members.isEmpty()) ownsAlone(kind, thingId, me) else members.any { it.userId == me && it.role == OWNER }
        if (owner && kind == ShareKind.ACCOUNT.code) {
            val account = db.ledger().account(thingId) ?: return@guardedSuspend SocialAnswer.Refused("BR-SHR-001", "not_found")
            (JointAccounts.checkShareable(AccountType.fromCode(account.type), db.groups().isShared(thingId), db.pockets().of(thingId).size) as? RuleResult.Rejected)
                ?.let { return@guardedSuspend SocialAnswer.Refused(it.violation.ruleId, it.violation.detail) }
        }
        // BR-XCT-005: what is still waiting to be uploaded does not exist for the server yet.
        if (db.outbox().all().any { it.entityId == thingId }) return@guardedSuspend SocialAnswer.Refused(OnlineCommands.PENDING_RULE, "pending")
        var people = members.size.coerceAtLeast(1) + db.sharing().pendingCount(kind, thingId)
        for (userId in userIds.distinct()) {
            val context = InvitationContext(
                inviterIsOwner = owner, toSelf = userId == me, isFriend = db.social().isFriend(userId),
                blockedEitherWay = db.social().isBlocked(userId), alreadyMember = members.any { it.userId == userId },
                alreadyInvited = db.sharing().isInvited(kind, thingId, userId), people = people,
            )
            // The device never knows when a decline happened (BR-SHR-008): that check is the server's, so the time does not matter here.
            (Memberships.checkInvite(context, Instant.now()) as? RuleResult.Rejected)?.let { return@guardedSuspend SocialAnswer.Refused(it.violation.ruleId, it.violation.detail) }
            people++
        }
        return@guardedSuspend changing { api.invite(kind, thingId, userIds.distinct()) }
    }

    /** Whether the thing is the user's own and nobody else is in it yet. */
    private suspend fun ownsAlone(kind: String, thingId: String, me: String?): Boolean = when (ShareKind.of(kind)) {
        ShareKind.ACCOUNT -> db.groups().ownAccount(thingId) != null
        ShareKind.LIST -> db.shopping().list(thingId)?.ownerId == me
        else -> false
    }

    /**
     * BR-SHR-009 (DEC-129): asked before confirming that the user leaves; null when no warning is needed,
     * otherwise the owner is alone and the thing and its pending invitations would go.
     */
    suspend fun leaveWarning(kind: String, thingId: String): LeaveWarning? = guardedSuspend("sharing.leaveWarning", null) {
        val me = db.profile().get()?.userId ?: return@guardedSuspend null
        val members = db.sharing().members(kind, thingId).map { it.userId to it.role }
        return@guardedSuspend Memberships.leaveWarning(me, members, db.sharing().pendingCount(kind, thingId))
    }

    suspend fun accept(invitationId: String): SocialAnswer<Unit> = changing { api.answer(invitationId, accept = true) }

    suspend fun decline(invitationId: String): SocialAnswer<Unit> = changing { api.answer(invitationId, accept = false) }

    suspend fun cancel(invitationId: String): SocialAnswer<Unit> = changing { api.cancel(invitationId) }

    /** FR-SHR-003, BR-SHR-004: an owner's thing passes to the longest-standing member, or is deleted. */
    suspend fun leave(kind: String, thingId: String): SocialAnswer<Unit> = changing { api.leave(kind, thingId) }

    suspend fun remove(kind: String, thingId: String, userId: String): SocialAnswer<Unit> = changing { api.remove(kind, thingId, userId) }

    private suspend fun <T> changing(call: suspend () -> SocialAnswer<T>): SocialAnswer<T> {
        if (!isOnline()) return SocialAnswer.Offline
        val answer = guarded(call)
        if (answer is SocialAnswer.Done) {
            // The change is on the server already; a failed download is repaired by the next sync.
            guarded { refresh(); SocialAnswer.Done(Unit) }
        }
        return answer
    }

    private suspend fun <T> guarded(call: suspend () -> SocialAnswer<T>): SocialAnswer<T> = try {
        call()
    } catch (e: CancellationException) {
        // Only a real cancellation goes on; a closed database throws one too (see guardedSuspend).
        currentCoroutineContext().ensureActive()
        SocialAnswer.NoConnection
    } catch (e: Exception) {
        SocialAnswer.NoConnection
    }

    private companion object {
        const val OWNER = "owner"
    }
}
