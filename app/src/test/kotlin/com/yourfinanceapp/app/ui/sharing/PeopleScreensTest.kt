package com.yourfinanceapp.app.ui.sharing

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import com.yourfinanceapp.app.core.db.ActivityEntity
import com.yourfinanceapp.app.core.db.FriendEntity
import com.yourfinanceapp.app.core.db.InvitationEntity
import com.yourfinanceapp.app.core.db.MembershipEntity
import com.yourfinanceapp.app.core.sync.OnlineState
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.shell.OnlineBanner
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.rules.money.NumberFormat
import com.yourfinanceapp.rules.sharing.ShareKind
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** FR-SHR-001 to FR-SHR-007: the people of a shared thing, what each put in and its activity. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class PeopleScreensTest {
    @get:Rule
    val compose = createComposeRule()
    private val calls = mutableListOf<String>()

    private fun content(hide: Boolean = false, body: @Composable () -> Unit) = compose.setContent {
        Localized("en") {
            CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.DOT_COMMA, hide, "COP", "en")) {
                AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { Column { body() } }
            }
        }
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag, useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun member(id: String, first: String, role: String = "member") = MembershipEntity("m-$id", "account", "a-1", id, role, 0, "$id.x", first, "G", "avatar_fox", null)

    private fun state(owner: Boolean = true, members: List<MembershipEntity> = listOf(member("me", "Ana", if (owner) "owner" else "member"), member("u-luis", "Luis"))) =
        PeopleState(ShareKind.ACCOUNT, "a-1", "House", "COP", "me", owner, members = members, hasFriends = true, contributions = listOf(ContributionLine("me", "Ana G", 5_000_000)))

    private val actions = PeopleActions(onInvite = { calls += "invite" }, onRemove = { calls += "remove ${it.userId}" }, onLeave = { calls += "leave" })

    @Test
    fun `AC-SHR-001-01 the owner invites and removes members`() {
        content { PeopleScreen(state(), busy = false, actions) }
        tap("people-invite")
        tap("member-remove-u-luis")
        compose.onNodeWithTag("member-remove-me").assertDoesNotExist()
        assertEquals(listOf("invite", "remove u-luis"), calls)
    }

    @Test
    fun `FR-SHR-003 a member neither invites nor removes`() {
        content { PeopleScreen(state(owner = false), busy = false, actions) }
        compose.onNodeWithTag("people-invite").assertDoesNotExist()
        compose.onNodeWithTag("member-remove-u-luis").assertDoesNotExist()
    }

    @Test
    fun `BR-SHR-002 ten people at most, the invited included`() {
        val nine = (1..9).map { member("u-$it", "P$it") }
        assertEquals(1, state(members = nine).room)
        assertEquals(9, state(members = emptyList()).room)
        assertEquals(0, state(members = nine + member("me", "Ana")).room)
    }

    @Test
    fun `AC-SHR-007-01 the activity tells who joined, spent and left`() {
        val entries = listOf("joined" to null, "spent" to 4_000_000L, "left" to null, "withdrew" to 100L).mapIndexed { i, (event, amount) ->
            ActivityEntity("e-$i", "c-1", "u-luis", "Luis G", event, amount, amount?.let { "COP" }, 0, 1)
        }
        content { entries.forEach { androidx.compose.material3.Text(eventText(it)) } }
        compose.onNodeWithText("Luis G joined").assertExists()
        compose.onNodeWithText("Luis G spent 40.000 COP").assertExists()
        compose.onNodeWithText("Luis G left").assertExists()
    }

    @Test
    @Config(qualifiers = "w320dp-h480dp")
    fun `FR-SHR-001 on a small phone many friends are searched and moved, and the invitation is always at hand`() {
        val friends = (1..30).map { FriendEntity("f-$it", "u-$it", "friend$it", "Friend", "N$it", "avatar_fox", null, 0) }
        content { FriendPickerSheet(friends, 2, "Up to 2", null, onSend = { calls += it.toString() }, onDismiss = {}) }
        compose.onNodeWithTag("friend-picker-send").assertIsDisplayed()
        compose.onNodeWithTag("friend-picker-search").performTextInput("n27")
        tap("pick-friend-u-27")
        tap("friend-picker-send")
        assertEquals(listOf("[u-27]"), calls)
    }

    @Test
    fun `BR-ACC-006 BR-ACC-007 the lowest balance of a member starts at zero and the highest one needs its amount`() {
        content { MemberAlertsSheet(com.yourfinanceapp.app.accounts.data.MemberAlerts(false, null, false, null), "COP", onSave = { calls += it.toString() }, onDismiss = {}) }
        tap("alert-min")
        compose.onNodeWithTag("alerts-save").assertIsEnabled()
        tap("alert-max")
        compose.onNodeWithTag("alerts-save").assertIsNotEnabled()
        tap("alert-max-amount")
        listOf("calc-C", "calc-5", "calc-0", "amount-save").forEach(::tap)
        tap("alerts-save")
        assertEquals(listOf(com.yourfinanceapp.app.accounts.data.MemberAlerts(true, 0, true, 5_000).toString()), calls)
    }

    @Test
    fun `FR-SHR-001 friends are chosen before sending`() {
        val friends = listOf(FriendEntity("f-1", "u-luis", "luis.x", "Luis", "G", "avatar_fox", null, 0))
        content { FriendPickerSheet(friends, 1, "Up to 1", null, onSend = { calls += it.toString() }, onDismiss = {}) }
        compose.onNodeWithTag("friend-picker-send").assertIsNotEnabled()
        tap("pick-friend-u-luis")
        tap("friend-picker-send")
        assertEquals(listOf("[u-luis]"), calls)
    }

    @Test
    fun `DEC-140 a change that was not saved is sent again or given up after asking`() {
        content { OnlineBanner(OnlineState.NotSaved, onRetry = { calls += "retry" }, onGiveUp = { calls += "give up" }) }
        tap("online-retry")
        tap("online-discard")
        assertEquals(listOf("retry"), calls)
    }

    @Test
    fun `DEC-140 the banner shows only while there is something to tell`() {
        content { OnlineBanner(OnlineState.Idle, {}, {}); OnlineBanner(OnlineState.Sending, {}, {}) }
        compose.onNodeWithTag("online-sending").assertExists()
        compose.onNodeWithTag("online-not-saved").assertDoesNotExist()
    }
}
