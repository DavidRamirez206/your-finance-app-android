package com.yourfinanceapp.app.goals

import com.yourfinanceapp.app.core.db.InvitationEntity
import com.yourfinanceapp.app.goals.domain.ChallengeUseCases
import com.yourfinanceapp.app.sharing.data.SharingApi
import com.yourfinanceapp.app.sharing.domain.SharingUseCases
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.support.SharedThingsTest
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/** Savings challenges on the device (DEC-210): read from the feed, changed only online. */
class ChallengesTest : SharedThingsTest() {
    private val calls = mutableListOf<String>()
    private val sharingApi = object : SharingApi {
        override suspend fun invite(kind: String, thingId: String, userIds: List<String>) = SocialAnswer.Done(emptyList<String>())
        override suspend fun answer(invitationId: String, accept: Boolean) = SocialAnswer.Done(Unit).also { calls += "answer $invitationId $accept" }
        override suspend fun cancel(invitationId: String) = SocialAnswer.Done(Unit)
        override suspend fun leave(kind: String, thingId: String) = SocialAnswer.Done(Unit).also { calls += "leave $kind $thingId" }
        override suspend fun remove(kind: String, thingId: String, userId: String) = SocialAnswer.Done(Unit)
    }
    private val challenges by lazy { ChallengeUseCases(db, online, SharingUseCases(db, sharingApi, { isOnline }) { }, clock) }

    private val today: LocalDate get() = runBlocking { challenges.today() }

    private fun refused(answer: SocialAnswer<*>): String = assertIs<SocialAnswer.Refused>(answer, answer.toString()).let { "${it.ruleId} ${it.reason}" }

    private fun <T> done(answer: SocialAnswer<T>): T = assertIs<SocialAnswer.Done<T>>(answer, answer.toString()).value

    private fun challengeRows(closed: Boolean = false) {
        feed.row("challenge", """{"id":"c-1","owner_id":"me","name":"December saving","ends_on":"2027-01-10","closed_at":${if (closed) "\"2027-01-11T00:00:00Z\"" else "null"}}""")
        feed.row("challenge_entry", """{"id":"e-me","challenge_id":"c-1","user_id":"me","goal_id":"g-trip","percent":40,"place":${if (closed) 2 else "null"}}""")
        feed.row("challenge_entry", """{"id":"e-luis","challenge_id":"c-1","user_id":"u-luis","goal_id":"g-other","percent":${if (closed) 55 else 16},"place":${if (closed) 1 else "null"}}""")
        download()
        member("challenge", "c-1", "me", "owner")
        member("challenge", "c-1", "u-luis")
    }

    @Test
    fun `AC-GOL-009-01 the challenge is created online with the creator's goal and the friends`() = runBlocking {
        me()
        assertEquals("BR-GOL-007 end_date", refused(challenges.create("December saving", today.plusDays(3), "g-trip", listOf("u-luis"))))
        assertEquals("BR-GOL-007 name", refused(challenges.create(" ", today.plusDays(30), "g-trip", listOf("u-luis"))))
        assertEquals("BR-GOL-007 nobody", refused(challenges.create("December saving", today.plusDays(30), "g-trip", emptyList())))
        assertEquals("BR-GOL-007 too_many", refused(challenges.create("December saving", today.plusDays(30), "g-trip", (1..10).map { "u-$it" })))
        assertTrue(api.types().isEmpty())
        done(challenges.create(" December saving ", today.plusDays(30), "g-trip", listOf("u-luis", "u-luis")))
        assertEquals(listOf("CreateChallenge"), api.types())
        val payload = api.payload()
        assertEquals("December saving", payload.getValue("name").jsonPrimitive.content)
        assertEquals(listOf("u-luis"), payload.getValue("invitees").jsonArray.map { it.jsonPrimitive.content })
    }

    @Test
    fun `AC-GOL-011-01 AC-GOL-009-03 the standings come from the feed, highest first, and a goal in an open challenge is not offered again`() = runBlocking {
        me()
        challengeRows()
        val view = challenges.observe().first().single()
        assertTrue(view.creator)
        assertEquals(listOf("me" to 1, "u-luis" to 2), view.standings.map { it.row.userId to it.place })
        assertEquals(listOf(40, 16), view.standings.map { it.row.percent })
        assertEquals("u-luis", view.standings[1].row.firstName)
        assertEquals(setOf("g-trip"), challenges.goalsTaken())
        assertEquals("BR-GOL-007 goal_taken", refused(challenges.create("Another", today.plusDays(30), "g-trip", listOf("u-luis"))))
    }

    @Test
    fun `AC-GOL-011-02 a closed challenge keeps the places it closed with`() = runBlocking {
        me()
        challengeRows(closed = true)
        val view = challenges.observe().first().single()
        assertTrue(view.closed)
        assertEquals(listOf("u-luis" to 1, "me" to 2), view.standings.map { it.row.userId to it.place })
        assertEquals(emptySet(), challenges.goalsTaken())
    }

    @Test
    fun `AC-GOL-010-01 an invitation is accepted with a goal, declined or left`() = runBlocking {
        me()
        val invitation = InvitationEntity("i-1", "challenge", "c-2", "December saving", true, "u-luis", "me", "u-luis", "luis.x", "Luis", "G", "avatar_fox", null, "pending", 0)
        db.sharing().upsertInvitation(invitation)
        assertEquals(listOf("i-1"), challenges.observeInvitations().first().map { it.id })
        done(challenges.join(invitation, "g-bike"))
        val payload = api.payload()
        assertEquals("i-1", payload.getValue("invitationId").jsonPrimitive.content)
        assertEquals("g-bike", payload.getValue("goalId").jsonPrimitive.content)
        done(challenges.decline(invitation))
        done(challenges.leave("c-2"))
        assertEquals(listOf("answer i-1 false", "leave challenge c-2"), calls)
    }

    @Test
    fun `BR-GOL-007 the creator renames or cancels online, and a cancelled challenge leaves nothing on the device`() = runBlocking {
        me()
        challengeRows()
        assertEquals("BR-GOL-007 name", refused(challenges.rename("c-1", "x".repeat(31))))
        done(challenges.rename("c-1", "January saving"))
        done(challenges.cancel("c-1"))
        assertEquals(listOf("RenameChallenge", "CancelChallenge"), api.types())
        feed.gone("challenge", "c-1")
        download()
        assertTrue(challenges.observe().first().isEmpty())
        assertEquals(emptyList(), db.challenges().observeEntries().first())
    }
}
