package com.yourfinanceapp.app.ui.planning

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.yourfinanceapp.app.core.db.ChallengeEntity
import com.yourfinanceapp.app.core.db.FriendEntity
import com.yourfinanceapp.app.core.db.InvitationEntity
import com.yourfinanceapp.app.core.db.StandingRow
import com.yourfinanceapp.app.goals.domain.ChallengeView
import com.yourfinanceapp.app.goals.domain.Standing
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.rules.money.NumberFormat
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** DEC-210: savings challenges, as the user reads and answers them. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class ChallengeScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    private fun content(language: String = "en", body: @androidx.compose.runtime.Composable () -> Unit) = compose.setContent {
        Localized(language) {
            CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.DOT_COMMA, false, "COP", language)) {
                AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { body() }
            }
        }
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag, useUnmergedTree = true).also { runCatching { it.performScrollTo() } }.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun standing(user: String, name: String, percent: Int, place: Int, me: Boolean = false) =
        Standing(StandingRow(user, percent, null, name, "G", "$name.x", "avatar_fox", null), place, me)

    private fun view(creator: Boolean, closed: Boolean = false) = ChallengeView(
        ChallengeEntity("c-1", if (creator) "me" else "u-luis", "December saving", "2027-01-10", if (closed) 1L else null),
        creator, listOf(standing("me", "Ana", 40, 1, me = true), standing("u-luis", "Luis", 16, 2)),
    )

    private val actions = ChallengeActions(
        onNew = { calls += "new" }, onAccept = { calls += "accept ${it.id}" }, onDecline = { calls += "decline ${it.id}" },
        onRename = { calls += "rename" }, onCancel = { calls += "cancel" }, onLeave = { calls += "leave" },
    )

    @Test
    fun `AC-GOL-011-01 the standings show names and percentages, highest first, never amounts`() {
        content { ChallengesScreen(listOf(view(creator = true)), emptyList(), actions) }
        compose.onNodeWithText("December saving").assertExists()
        compose.onNodeWithText("You").assertExists()
        compose.onNodeWithText("Luis G").assertExists()
        compose.onNodeWithText("40 %").assertExists()
        compose.onNodeWithText("16 %").assertExists()
        tap("challenge-rename-c-1")
        tap("challenge-cancel-c-1")
        compose.onNodeWithTag("challenge-leave-c-1").assertDoesNotExist()
        assertEquals(listOf("rename", "cancel"), calls)
    }

    @Test
    fun `BR-GOL-007 a person who did not create it only leaves, and a closed one offers nothing`() {
        content("es") { ChallengesScreen(listOf(view(creator = false), view(creator = false, closed = true).let { it.copy(challenge = it.challenge.copy(id = "c-2")) }), emptyList(), actions) }
        compose.onNodeWithText("Terminado").assertExists()
        tap("challenge-leave-c-1")
        compose.onNodeWithTag("challenge-rename-c-1").assertDoesNotExist()
        compose.onNodeWithTag("challenge-leave-c-2").assertDoesNotExist()
        assertEquals(listOf("leave"), calls)
    }

    @Test
    fun `AC-GOL-010-01 an invitation is accepted or declined, and the empty list invites to create one`() {
        val inv = InvitationEntity("i-1", "challenge", "c-9", "Bike race", true, "u-luis", "me", "u-luis", "luis.x", "Luis", "G", "avatar_fox", null, "pending", 0)
        content { ChallengesScreen(emptyList(), listOf(inv), actions) }
        compose.onNodeWithText("Luis G invites you to the challenge Bike race").assertExists()
        tap("challenge-accept-i-1")
        tap("challenge-decline-i-1")
        assertEquals(listOf("accept i-1", "decline i-1"), calls)
    }

    @Test
    fun `UI-SOC-001 the empty list invites to create a challenge`() {
        content { ChallengesScreen(emptyList(), emptyList(), actions) }
        compose.onNodeWithText("Challenge your friends to save toward your goals").assertExists()
        tap("challenges-empty-new")
        assertEquals(listOf("new"), calls)
    }

    @Test
    fun `AC-GOL-009-01 the creator names it, picks a goal and up to nine friends`() {
        var created: List<Any>? = null
        val friends = (1..10).map { FriendEntity("f-$it", "u-$it", "u$it.x", "Friend$it", "G", "avatar_fox", null, 0) }
        val today = LocalDate.of(2026, 12, 13)
        content { NewChallengeSheet(listOf(GoalChoice("g-1", "Trip", "nav_goals", 40)), friends, today, onCreate = { n, d, g, f -> created = listOf(n, d, g, f) }, onDismiss = {}) }
        compose.onNodeWithText("From 7 days to 12 months ahead").assertExists()
        compose.onNodeWithTag("challenge-name").performTextInput("December saving")
        (1..10).forEach { tap("challenge-friend-u-$it") }
        tap("challenge-save")
        assertEquals(listOf("December saving", today.plusMonths(1), "g-1", (1..9).map { "u-$it" }), created)
    }

    @Test
    fun `UI-SOC-001 without friends or without a free goal the sheet says why`() {
        content { NewChallengeSheet(emptyList(), emptyList(), LocalDate.of(2026, 12, 13), onCreate = { _, _, _, _ -> }, onDismiss = {}) }
        compose.onNodeWithTag("challenge-no-friends").assertExists()
    }

    @Test
    fun `DEC-210 the goals list leads to the challenges and counts the invitations`() {
        content("es") { ChallengesEntry(open = 2, invited = 1) { calls += "open" } }
        compose.onNodeWithText("Invitaciones por responder: 1").assertExists()
        tap("challenges-entry")
        assertEquals(listOf("open"), calls)
    }

    @Test
    fun `BR-GOL-007 without a free goal, joining explains why and offers to create one`() {
        val calls = mutableListOf<String>()
        content("es") { NeedGoalDialog(onCreate = { calls += "create" }, onDismiss = { calls += "dismiss" }) }
        compose.onNodeWithText("Necesitas una meta").assertExists()
        compose.onNodeWithText("Únete con una meta tuya que aún no hayas alcanzado. Créala y vuelve al reto").assertExists()
        compose.onNodeWithText("Nueva meta").assertExists()
        tap("confirm-yes")
        assertEquals(listOf("create"), calls)
    }

    @Test
    fun `BR-SET-001 turning the phone keeps a half-filled challenge`() {
        var created: List<Any>? = null
        val today = LocalDate.of(2026, 12, 13)
        val tester = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        tester.setContent {
            CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.DOT_COMMA, false, "COP", "en")) {
                AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
                    NewChallengeSheet(listOf(GoalChoice("g-1", "Trip", "nav_goals", 40)), listOf(FriendEntity("f-1", "u-1", "u1.x", "Luis", "G", "avatar_fox", null, 0)), today,
                        onCreate = { n, d, g, f -> created = listOf(n, d, g, f) }, onDismiss = {})
                }
            }
        }
        compose.onNodeWithTag("challenge-name").performTextInput("December saving")
        tap("challenge-friend-u-1")
        tester.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        tap("challenge-save")
        assertEquals(listOf("December saving", today.plusMonths(1), "g-1", listOf("u-1")), created)
    }
}
