package com.yourfinanceapp.app.goals.domain

import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.ChallengeEntity
import com.yourfinanceapp.app.core.db.InvitationEntity
import com.yourfinanceapp.app.core.db.StandingRow
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.sync.OnlineCommands
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.app.sharing.domain.SharingUseCases
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.goal.ChallengeEntry
import com.yourfinanceapp.rules.goal.Challenges
import com.yourfinanceapp.rules.sharing.ShareKind
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** A person in the standings: their public fields, percentage and place (BR-GOL-008). */
data class Standing(val row: StandingRow, val place: Int, val me: Boolean)

/** A challenge as the user sees it: whether they created it and everyone's place. */
data class ChallengeView(val challenge: ChallengeEntity, val creator: Boolean, val standings: List<Standing>) {
    val closed get() = challenge.closedAt != null
}

/** Savings challenges between friends (DEC-210, FR-GOL-009 to FR-GOL-011). Every action is online (BR-GOL-007). */
class ChallengeUseCases(
    private val db: AppDatabase,
    private val online: OnlineCommands,
    private val sharing: SharingUseCases,
    private val clock: ServerClock,
) {
    private val kind = ShareKind.CHALLENGE.code

    suspend fun today(): LocalDate = clock.now().let { it.instant.atZone(ZoneId.of(it.zone)).toLocalDate() }

    /** FR-GOL-011: every challenge with its standings; the closed ones keep the places they closed with. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(): Flow<List<ChallengeView>> = db.challenges().observeChallenges().flatMapLatest { list ->
        if (list.isEmpty()) return@flatMapLatest flowOf(emptyList())
        val me = db.profile().myId()
        combine(list.map { c -> db.challenges().observeStandings(c.id).map { rows -> view(c, rows, me) } }) { it.toList() }
    }

    private fun view(c: ChallengeEntity, rows: List<StandingRow>, me: String): ChallengeView {
        val places = Challenges.standings(rows.map { ChallengeEntry(it.userId, it.percent) }).associate { it.userId to it.place }
        val standings = rows.map { Standing(it, it.place ?: places.getValue(it.userId), it.userId == me) }.sortedWith(compareBy({ it.place }, { it.row.userId }))
        return ChallengeView(c, c.ownerId == me, standings)
    }

    /** FR-GOL-010: the challenge invitations waiting for the user's answer. */
    fun observeInvitations(): Flow<List<InvitationEntity>> = db.sharing().observeReceived().map { list -> list.filter { it.kind == kind } }

    /** BR-GOL-007: the user's goals already in an open challenge. */
    suspend fun goalsTaken(): Set<String> = db.challenges().goalsInOpenChallenges(db.profile().myId()).toSet()

    /** BR-GOL-007: what can be checked before sending; the server checks the goal again. */
    suspend fun check(name: String, endsOn: LocalDate?, friends: List<String>): RuleResult<String> {
        val checked = Challenges.checkName(name)
        if (checked is RuleResult.Rejected) return checked
        if (endsOn == null) return RuleResult.rejected(Challenges.RULE, "end_date")
        Challenges.checkEndDate(endsOn, today()).let { if (it is RuleResult.Rejected) return it }
        Challenges.checkInvitees(friends.distinct().size).let { if (it is RuleResult.Rejected) return it }
        return checked
    }

    /** FR-GOL-009: creates the challenge with one of the user's goals and invites the friends. */
    suspend fun create(name: String, endsOn: LocalDate?, goalId: String, friends: List<String>, id: String = UUID.randomUUID().toString()): SocialAnswer<String> {
        val checked = check(name, endsOn, friends)
        if (checked is RuleResult.Rejected) return SocialAnswer.Refused(checked.violation.ruleId, checked.violation.detail)
        if (goalId in goalsTaken()) return SocialAnswer.Refused(Challenges.RULE, "goal_taken")
        return sent(id, "CreateChallenge", buildJsonObject {
            put("id", id); put("name", (checked as RuleResult.Ok).value); put("endsOn", endsOn.toString()); put("goalId", goalId)
            putJsonArray("invitees") { friends.distinct().forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
        })
    }

    /** FR-GOL-010: the creator renames it. */
    suspend fun rename(id: String, name: String): SocialAnswer<String> {
        val checked = Challenges.checkName(name)
        if (checked is RuleResult.Rejected) return SocialAnswer.Refused(checked.violation.ruleId, checked.violation.detail)
        return sent(id, "RenameChallenge", buildJsonObject { put("id", id); put("name", (checked as RuleResult.Ok).value) })
    }

    /** FR-GOL-010: the creator cancels it; everyone else is told. */
    suspend fun cancel(id: String): SocialAnswer<String> = sent(id, "CancelChallenge", buildJsonObject { put("id", id) })

    /** FR-GOL-010: accepts the invitation with one of the user's goals. */
    suspend fun join(invitation: InvitationEntity, goalId: String): SocialAnswer<String> {
        if (goalId in goalsTaken()) return SocialAnswer.Refused(Challenges.RULE, "goal_taken")
        return sent(invitation.thingId, "JoinChallenge", buildJsonObject { put("id", invitation.thingId); put("invitationId", invitation.id); put("goalId", goalId) })
    }

    suspend fun decline(invitation: InvitationEntity): SocialAnswer<Unit> = sharing.decline(invitation.id)

    /** BR-GOL-007: anyone but the creator leaves. */
    suspend fun leave(id: String): SocialAnswer<Unit> = sharing.leave(kind, id)

    private suspend fun sent(id: String, type: String, payload: JsonObject): SocialAnswer<String> = guardedSuspend("challenges.$type", SocialAnswer.NoConnection) {
        when (val answer = online.send(type, id, payload)) {
            is SocialAnswer.Done -> SocialAnswer.Done(id)
            is SocialAnswer.Refused -> answer
            SocialAnswer.Offline -> SocialAnswer.Offline
            SocialAnswer.NoConnection -> SocialAnswer.NoConnection
        }
    }
}
