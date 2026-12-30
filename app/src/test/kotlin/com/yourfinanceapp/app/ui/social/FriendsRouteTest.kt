package com.yourfinanceapp.app.ui.social

import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.social.domain.SocialAction
import com.yourfinanceapp.app.social.domain.SocialMessages
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.ui.shell.Route
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

/** The friends area and the profile of someone else over their view models; only the server is played (FR-SOC-001 to FR-SOC-007). */
class FriendsRouteTest : RouteTest() {
    private fun done(action: SocialAction) = SocialMessages.of(action, SocialAnswer.Done(Unit))
    private fun people(range: IntRange) = range.map { socialApi.person("u-$it", "Ana$it") }

    @Test
    fun `BR-SOC-001 more people come in pages, and who moved between two of them appears once`() {
        me()
        // Someone signed up in between: the last one of the first page comes again in the second.
        socialApi.pages = listOf(people(1..3), people(3..5))
        val restore = showRestorable { FriendsRoute() }
        type("friends-search", "ana")
        waitFor("the first page") { exists("result-u-3") }
        tap("search-more")
        waitFor("the second page") { exists("result-u-5") }
        assertTrue((1..5).all { exists("result-u-$it") })
        restore()
        waitFor("what was typed") { shown("ana") && exists("result-u-1") }
        tap("result-u-1")
        assertEquals(listOf<Route>(Route.UserProfile("u-1")), opened)
    }

    @Test
    fun `AC-SOC-001-07 a search that fails says why without the people of the one before, and is tried again`() {
        me()
        socialApi.pages = listOf(people(1..1))
        show { FriendsRoute() }
        type("friends-search", "ana")
        waitFor("the result") { exists("result-u-1") }
        socialApi.problem = SocialAnswer.NoConnection
        type("friends-search", "luis")
        waitFor("the problem") { exists("search-problem") }
        assertFalse(exists("result-u-1"))
        assertFalse(exists("search-none"))
        socialApi.problem = null
        socialApi.pages = listOf(listOf(socialApi.person("u-luis", "Luis")))
        tap("search-retry")
        waitFor("the result") { exists("result-u-luis") }
        assertFalse(exists("search-problem"))
    }

    @Test
    fun `BR-SOC-005 a blocked person is asked first and has no profile left to see`() {
        me()
        socialApi.relation = "friend"
        show { UserProfileRoute("u-luis") }
        tap("profile-block")
        tap("confirm-no")
        assertFalse("block u-luis" in socialApi.calls)
        socialApi.problem = SocialAnswer.NoConnection
        tap("profile-block")
        confirm(com.yourfinanceapp.app.core.UserMessages.noAnswer, error = true)
        assertEquals(0, backs)
        socialApi.problem = null
        tap("profile-block")
        confirm(done(SocialAction.BLOCK))
        waitFor("the profile to close") { backs == 1 }
    }

    @Test
    fun `AC-SOC-003-01 a friend request is sent after confirming, and the profile offers to cancel it`() {
        me()
        show { UserProfileRoute("u-luis") }
        tap("profile-add")
        confirm(done(SocialAction.SEND_REQUEST))
        waitFor("the request to cancel") { exists("profile-cancel") && !exists("profile-add") }
    }

    @Test
    fun `FR-SOC-007 a report needs a reason, and once sent offers to block`() {
        me()
        val restore = showRestorable { UserProfileRoute("u-luis") }
        tap("profile-report")
        tap("report-send")
        waitFor("the reason asked") { notices.singleOrNull()?.second == true }
        assertTrue(exists("report-sheet"))
        tap("reason-spam")
        tap("report-send")
        waitFor("the offer") { exists("confirm-yes") && !exists("report-sheet") }
        restore()
        confirm(done(SocialAction.BLOCK))
        waitFor("the profile to close") { backs == 1 }
        assertEquals(listOf("report u-luis spam", "block u-luis"), socialApi.calls.filter { it.startsWith("report") || it.startsWith("block") })
    }
}
