package com.yourfinanceapp.app.ui.groups

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.yourfinanceapp.app.core.db.GroupActivityEntity
import com.yourfinanceapp.app.core.db.GroupBudgetEntity
import com.yourfinanceapp.app.core.db.GroupEntity
import com.yourfinanceapp.app.core.db.SharedAccountEntity
import com.yourfinanceapp.app.core.db.SplitShareEntity
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.rules.money.NumberFormat
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** FR-GRP-001 to FR-GRP-007: a group as each member sees it. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class GroupScreensTest {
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

    private val home = GroupEntity("g-home", "me", "Home", "#2E7D32")

    private val actions = GroupActions(
        onEdit = { calls += "edit" }, onDelete = { calls += "delete" }, onShare = { calls += "share" }, onOpenAccount = { calls += "account ${it.id}" },
        onNewBudget = { calls += "new budget" }, onOpenBudget = { calls += "budget ${it.id}" }, onAttach = { calls += "attach" },
        onDetach = { calls += "detach ${it.id}" }, onSplit = { calls += "split ${it.id}" }, onCancelSplit = { calls += "cancel ${it.id}" },
    )

    private fun expense(id: String, who: String? = null, split: GroupSplit? = null) = GroupExpense(id, who, "Groceries", null, 1_000_000, "COP", 0, split)

    private fun state(owner: Boolean = true) = GroupState(
        home, "me", owner, names = mapOf("me" to "Ana Pérez", "u-luis" to "Luis Gómez"),
        others = listOf(SharedAccountEntity("a-1", "u-luis", "Savings", "savings", "COP", "#2E7D32", 5_000_000)),
        budgets = listOf(GroupBudgetEntity("b-1", "g-home", "me", "Food", null, "monthly", null, null, 10_000_000, "COP", false, true, 1, "America/Bogota") to null),
        expenses = listOf(expense("mine"), expense("theirs", "Luis Gómez"),
            expense("shared", split = GroupSplit("s-1", listOf(SplitShareEntity("sh-1", "s-1", "me", 500_000, "accepted"), SplitShareEntity("sh-2", "s-1", "u-luis", 500_000, "pending")), cancellable = true))),
        activity = listOf(GroupActivityEntity("v-1", "g-home", "u-luis", "joined", null, 0), GroupActivityEntity("v-2", "g-home", null, "transaction", null, 0),
            GroupActivityEntity("v-3", "g-home", null, "budget_exceeded", "b-1", 0)),
    )

    private fun reach(tag: String) = compose.onNodeWithTag("group").performScrollToNode(hasTestTag(tag))

    @Test
    fun `BR-GRP-001 the owner changes the group and its budgets`() {
        content { GroupScreen(state(), busy = false, actions) }
        tap("group-edit")
        tap("group-delete")
        listOf("group-budget-new", "group-budget-b-1").forEach { reach(it); tap(it) }
        assertEquals(listOf("edit", "delete", "new budget", "budget b-1"), calls)
    }

    @Test
    fun `BR-GRP-001 a member sees them and changes neither`() {
        content { GroupScreen(state(owner = false), busy = false, actions) }
        compose.onNodeWithTag("group-edit").assertDoesNotExist()
        reach("group-budget-b-1")
        compose.onNodeWithTag("group-budget-new").assertDoesNotExist()
        reach("group-account-a-1")
        tap("group-account-a-1")
        assertEquals(listOf("account a-1"), calls)
    }

    @Test
    fun `BR-GRP-003 only the payer splits, cancels or detaches an expense`() {
        content { GroupScreen(state(), busy = false, actions) }
        reach("group-expense-mine")
        tap("group-split-mine")
        tap("group-detach-mine")
        reach("group-expense-theirs")
        compose.onNodeWithTag("group-split-theirs").assertDoesNotExist()
        compose.onNodeWithTag("group-detach-theirs").assertDoesNotExist()
        reach("group-expense-shared")
        compose.onNodeWithText("Luis Gómez", substring = true, useUnmergedTree = true)
        tap("group-split-cancel-shared")
        assertEquals(listOf("split mine", "detach mine", "cancel s-1"), calls)
    }

    @Test
    fun `FR-GRP-007 the activity names each member, and nobody who deleted their profile`() {
        content { Column { state().activity.forEach { androidx.compose.material3.Text(groupEventText(it, state())) } } }
        compose.onNodeWithText("Luis Gómez joined").assertExists()
        compose.onNodeWithText("Food", substring = true).assertExists()
        compose.onNodeWithText("Deleted user", substring = true).assertExists()
    }

    @Test
    fun `FR-GRP-001 a group needs a name`() {
        content { GroupSheet(null, onSave = { name, color -> calls += "$name $color" }, onDismiss = {}) }
        compose.onNodeWithTag("group-save").assertIsNotEnabled()
        compose.onNodeWithTag("group-name").performTextInput("Trip")
        tap("group-save")
        assertEquals(listOf("Trip #1565C0"), calls)
    }

    @Test
    fun `FR-GRP-001 the friends screen lists the groups and creates one`() {
        content { GroupsSection(listOf(home), onOpen = { calls += it }, onNew = { calls += "new" }) }
        tap("group-g-home")
        tap("group-new")
        assertEquals(listOf("g-home", "new"), calls)
    }
}
