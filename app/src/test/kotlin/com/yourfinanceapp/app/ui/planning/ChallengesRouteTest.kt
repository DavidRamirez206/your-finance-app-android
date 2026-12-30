package com.yourfinanceapp.app.ui.planning

import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.db.InvitationEntity
import com.yourfinanceapp.app.goals.domain.GoalInput
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.ui.shell.Route
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** The savings challenges over their view model; only the server is played (FR-GOL-009 to FR-GOL-011). */
class ChallengesRouteTest : RouteTest() {
    private fun goal(name: String): String = runBlocking { later(); ok(goals.create(GoalInput(name, null, 1_000_000_00, "COP", 0, java.time.LocalDate.parse("2027-12-31"), "#2E7D32", "nav_goals", emptyList(), emptyList()))) }

    private fun invited() = runBlocking {
        db.sharing().upsertInvitation(InvitationEntity("i-1", "challenge", "c-2", "December saving", true, "u-luis", "me", "u-luis", "luis.x", "Luis", "G", "avatar_fox", null, "pending", 0))
    }

    /** The server takes the challenge with [goalId] and it comes in the change feed. */
    private fun takes(goalId: String) {
        feed.row("challenge", """{"id":"c-1","owner_id":"me","name":"December saving","ends_on":"2099-01-10","closed_at":null}""")
        feed.row("challenge_entry", """{"id":"e-me","challenge_id":"c-1","user_id":"me","goal_id":"$goalId","percent":0,"place":null}""")
        download()
        member("challenge", "c-1", "me", "owner")
    }

    @Test
    fun `BR-GOL-007 a goal already in a challenge is not offered for the next one`() {
        me(); friend()
        val trip = goal("Trip"); val bike = goal("Bike")
        show { ChallengesRoute() }
        tap("challenges-new")
        type("challenge-name", "December saving")
        tap("challenge-goal")
        tap("challenge-goals-$trip")
        tap("challenge-friend-u-luis")
        tap("challenge-end")
        tap("day-save")
        declined("challenge-save", "challenge-name")
        assertTrue(api.types().isEmpty())
        tap("challenge-save")
        confirm(R.string.chl_created)
        assertEquals("CreateChallenge", api.types().last())
        closed("challenge-name")
        takes(trip)
        waitFor("the challenge") { exists("challenge-c-1") }
        tap("challenges-new")
        tap("challenge-goal")
        node("challenge-goals-$bike")
        assertFalse(exists("challenge-goals-$trip"))
    }

    @Test
    fun `BR-GOL-007 joining takes a goal of the user's own, asks first and survives a restore`() {
        me(); invited()
        val trip = goal("Trip")
        val restore = showRestorable { ChallengesRoute() }
        tap("challenge-accept-i-1")
        node("challenge-goals-$trip")
        restore()
        tap("challenge-goals-$trip")
        confirm(R.string.chl_joined)
        assertEquals("JoinChallenge", api.types().last())
    }

    @Test
    fun `BR-GOL-007 without a free goal joining offers to create one`() {
        me(); invited()
        show { ChallengesRoute() }
        tap("challenge-accept-i-1")
        tap("confirm-yes")
        waitFor("the new goal") { opened.lastOrNull() == Route.EditGoal() }
        assertTrue(api.types().isEmpty())
    }

    @Test
    fun `BR-GOL-007 the creator renames or cancels it after confirming, and without a connection it is told`() {
        me()
        takes(goal("Trip"))
        show { ChallengesRoute() }
        tap("challenge-rename-c-1")
        type("challenge-rename-name", "January saving")
        declined("challenge-rename-save", "challenge-rename-name")
        tap("challenge-rename-save")
        confirm(R.string.chl_renamed)
        closed("challenge-rename-name")
        tap("challenge-cancel-c-1")
        confirm(R.string.chl_cancelled)
        assertEquals(listOf("RenameChallenge", "CancelChallenge"), api.types().takeLast(2))
        isOnline = false
        tap("challenge-cancel-c-1")
        confirm(com.yourfinanceapp.app.core.UserMessages.offline, error = true)
    }
}
