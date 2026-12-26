package com.yourfinanceapp.app.ui.social

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.yourfinanceapp.app.core.db.BlockedUserEntity
import com.yourfinanceapp.app.core.db.FriendEntity
import com.yourfinanceapp.app.core.db.FriendRequestEntity
import com.yourfinanceapp.app.core.db.InvitationEntity
import com.yourfinanceapp.app.social.data.ProfileView
import com.yourfinanceapp.app.social.data.PublicProfile
import com.yourfinanceapp.app.social.domain.SocialAction
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** FR-SOC-001 to FR-SOC-007, FR-SHR-002, UI-SOC-001: the friends area and a public profile. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class FriendsScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    private fun content(language: String = "en", body: @androidx.compose.runtime.Composable () -> Unit) = compose.setContent {
        Localized(language) { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { body() } }
    }

    private fun tap(tag: String) {
        // A row's tag sits on the node that also holds its click, which the merged tree shows.
        compose.onNodeWithTag(tag).also { runCatching { it.performScrollTo() } }.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private val actions = FriendsActions(
        onType = { calls += "type:$it" }, onMore = { calls += "more" }, onOpen = { calls += "open:${it.userId}" },
        onAccept = { calls += "accept:${it.id}" }, onDecline = { calls += "decline:${it.id}" }, onCancel = { calls += "cancel:${it.id}" },
        onUnblock = { calls += "unblock:${it.userId}" },
        onAcceptInvitation = { calls += "inv-accept:${it.id}" }, onDeclineInvitation = { calls += "inv-decline:${it.id}" },
    )

    private fun request(id: String, incoming: Boolean, user: String, name: String) =
        FriendRequestEntity(id, incoming, user, name.lowercase(), name, "Pérez", "avatar_fox", null, "pending", 0)

    @Test
    fun `UI-SOC-001 without friends the area says what friends are for and offers the search`() {
        content("es") { FriendsScreen(SearchState(), FriendsLists(friends = emptyList()), actions) }
        compose.onNodeWithTag("friends-empty").assertExists()
        compose.onNodeWithText("Ahorra, presupuesta y divide gastos con tu gente").assertExists()
        compose.onNodeWithTag("friends-search").performTextInput("a")
        assertEquals(listOf("type:a"), calls)
    }

    @Test
    fun `AC-SOC-001-06 a search result shows names and username only, and opens the profile`() {
        val luis = Person("u-luis", "lperez", "Luis", "Pérez", "avatar_fox", null)
        content { FriendsScreen(SearchState("luis", listOf(luis), more = true), FriendsLists(friends = emptyList()), actions) }
        compose.onNodeWithText("Luis Pérez").assertExists()
        compose.onNodeWithText("@lperez").assertExists()
        compose.onNodeWithTag("friends-empty").assertDoesNotExist()
        tap("result-u-luis")
        tap("search-more")
        assertEquals(listOf("open:u-luis", "more"), calls)
    }

    @Test
    fun `AC-SOC-001-07 offline the search says a connection is needed`() {
        content("es") { FriendsScreen(SearchState("luis", problem = com.yourfinanceapp.app.core.UserMessages.offline), FriendsLists(), actions) }
        compose.onNodeWithTag("search-problem").assertExists()
        compose.onNodeWithText("Sin conexión").assertExists()
    }

    @Test
    fun `AC-SOC-004-01 AC-SOC-003-03 AC-SOC-006-03 requests are answered or cancelled and blocked users unblocked`() {
        val lists = FriendsLists(
            friends = listOf(FriendEntity("f-1", "u-marta", "marta", "Marta", "Ruiz", "avatar_fox", null, 0)),
            received = listOf(request("r-1", true, "u-luis", "Luis")),
            sent = listOf(request("r-2", false, "u-pedro", "Pedro")),
            blocked = listOf(BlockedUserEntity("b-1", "u-juan", "juan", "Juan", "Gil", "avatar_fox", null)),
        )
        content { FriendsScreen(SearchState(), lists, actions) }
        compose.onNodeWithText("Marta Ruiz").assertExists()
        tap("request-accept-r-1")
        tap("request-decline-r-1")
        tap("request-cancel-r-2")
        tap("unblock-u-juan")
        tap("friend-u-marta")
        assertEquals(listOf("accept:r-1", "decline:r-1", "cancel:r-2", "unblock:u-juan", "open:u-marta"), calls)
    }

    @Test
    fun `AC-SHR-002-01 AC-SHR-002-02 an invitation says who invites and to what, and is answered`() {
        val inv = InvitationEntity("i-1", "list", "l-1", "Party", true, "u-ana", "me", "u-ana", "ana", "Ana", "Pérez", "avatar_fox", null, "pending", 0)
        content("es") { FriendsScreen(SearchState(), FriendsLists(friends = emptyList(), invitations = listOf(inv)), actions) }
        compose.onNodeWithText("Ana Pérez te invita a la lista de compras Party").assertExists()
        tap("invitation-accept-i-1")
        tap("invitation-decline-i-1")
        assertEquals(listOf("inv-accept:i-1", "inv-decline:i-1"), calls)
    }

    private fun profile(relation: String) = ProfileView(PublicProfile("u-luis", "lperez", "Luis", "Pérez", "avatar_fox", null), relation, "r-1", 12, 40)

    private fun profileActions() = ProfileActions(onAction = { calls += it.name }, onReport = { calls += "report" })

    @Test
    fun `AC-SOC-002-01 a profile shows names, username and both streaks`() {
        content { UserProfileScreen(profile("none"), null, profileActions()) }
        compose.onNodeWithText("Luis Pérez").assertExists()
        compose.onNodeWithText("@lperez").assertExists()
        compose.onNodeWithText("12").assertExists()
        compose.onNodeWithText("40").assertExists()
    }

    @Test
    fun `AC-SOC-003-01 FR-SOC-006 FR-SOC-007 a stranger is added, blocked or reported`() {
        content { UserProfileScreen(profile("none"), null, profileActions()) }
        tap("profile-add")
        tap("profile-block")
        tap("profile-report")
        assertEquals(listOf(SocialAction.SEND_REQUEST.name, SocialAction.BLOCK.name, "report"), calls)
    }

    @Test
    fun `AC-SOC-005-01 AC-SOC-004-02 the actions follow the relation`() {
        var relation by androidx.compose.runtime.mutableStateOf("friend")
        content { UserProfileScreen(profile(relation), null, profileActions()) }
        tap("profile-unfriend")
        compose.onNodeWithTag("profile-add").assertDoesNotExist()
        relation = "request_received"; compose.waitForIdle()
        tap("profile-decline")
        tap("profile-accept")
        relation = "request_sent"; compose.waitForIdle()
        tap("profile-cancel")
        relation = "self"; compose.waitForIdle()
        compose.onNodeWithTag("profile-block").assertDoesNotExist()
        assertEquals(listOf("UNFRIEND", "DECLINE", "ACCEPT", "CANCEL"), calls)
    }

    @Test
    fun `AC-SOC-002-03 offline the profile is not shown and a connection is asked for`() {
        content("es") { UserProfileScreen(null, com.yourfinanceapp.app.core.UserMessages.offline, ProfileActions(onRetry = { calls += "retry" })) }
        compose.onNodeWithText("Sin conexión").assertExists()
        tap("profile-retry")
        assertEquals(listOf("retry"), calls)
    }

    @Test
    fun `AC-SOC-007-01 the report offers the five reasons and sends reason and text`() {
        var sent: Pair<String?, String>? = null
        content { ReportSheet(onSend = { r, t -> sent = r to t }, onDismiss = {}) }
        listOf("spam", "harassment", "sexual_or_violent", "impersonation", "other").forEach { compose.onNodeWithTag("reason-$it", useUnmergedTree = true).assertExists() }
        tap("reason-harassment")
        compose.onNodeWithTag("report-text").performTextInput("Rude")
        tap("report-send")
        assertEquals("harassment" to "Rude", sent)
    }

    @Test
    fun `AC-SOC-004-01 while an answer is on its way every button waits, so a second touch sends nothing`() {
        val inv = InvitationEntity("i-1", "list", "l-1", "Party", true, "u-ana", "me", "u-ana", "ana", "Ana", "Pérez", "avatar_fox", null, "pending", 0)
        val lists = FriendsLists(
            friends = emptyList(), received = listOf(request("r-1", true, "u-luis", "Luis")), sent = listOf(request("r-2", false, "u-pedro", "Pedro")),
            invitations = listOf(inv), busy = true,
        )
        content { FriendsScreen(SearchState(), lists, actions) }
        compose.onNodeWithTag("friends-busy", useUnmergedTree = true).assertExists()
        listOf("request-accept-r-1", "request-decline-r-1", "invitation-accept-i-1", "invitation-decline-i-1").forEach {
            compose.onNodeWithTag(it, useUnmergedTree = true).assertIsNotEnabled()
        }
    }

    @Test
    fun `AC-SOC-002-01 a friend's profile says since when, what they share and that money stays private`() {
        val since = java.time.LocalDate.of(2026, 3, 5).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        content("es") { UserProfileScreen(profile("friend"), null, profileActions(), together = Together(since, challenges = 2, things = 3)) }
        compose.onNodeWithTag("profile-relation", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Amigos desde", substring = true).assertExists()
        compose.onNodeWithText("Retos de ahorro juntos: 2").assertExists()
        compose.onNodeWithText("Cosas compartidas: 3").assertExists()
        compose.onNodeWithText("Los saldos y movimientos de otras personas nunca se muestran").assertExists()
    }

    @Test
    fun `AC-SOC-003-01 while an action is on its way the profile buttons wait`() {
        content { UserProfileScreen(profile("none"), null, profileActions(), busy = true) }
        compose.onNodeWithTag("profile-busy", useUnmergedTree = true).assertExists()
        listOf("profile-add", "profile-block", "profile-report").forEach { compose.onNodeWithTag(it, useUnmergedTree = true).assertIsNotEnabled() }
    }

    @Test
    fun `BR-SET-001 turning the phone keeps the reason and the text of a report`() {
        var sent: Pair<String?, String>? = null
        val tester = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        tester.setContent { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { ReportSheet(onSend = { r, t -> sent = r to t }, onDismiss = {}) } }
        tap("reason-spam")
        compose.onNodeWithTag("report-text").performTextInput("Sells things")
        tester.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        tap("report-send")
        assertEquals("spam" to "Sells things", sent)
    }
}
