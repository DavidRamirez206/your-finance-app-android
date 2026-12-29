package com.yourfinanceapp.app.ui.shopping

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performTextInput
import com.yourfinanceapp.app.core.db.ShoppingItemEntity
import com.yourfinanceapp.app.core.db.ShoppingListEntity
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.rules.money.NumberFormat
import com.yourfinanceapp.rules.shopping.ListRole
import com.yourfinanceapp.rules.shopping.ListTotals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ShoppingScreensTest {
    @get:Rule val compose = createComposeRule()

    private val list = ShoppingListEntity("l1", "me", "Groceries", "groceries", "Weekly", "COP")
    private val milk = ShoppingItemEntity("i1", "l1", "Milk", 500_000, false, "me", 1)
    private val rice = ShoppingItemEntity("i2", "l1", "Rice", 0, true, "me", 2)

    private fun themed(content: @androidx.compose.runtime.Composable () -> Unit) = compose.setContent {
        AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
            CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.COMMA_DOT, false, "COP", "en")) { content() }
        }
    }

    @Test
    fun `FR-SHP-001 the lists show their name and currency and open`() {
        val opened = mutableListOf<String>()
        themed { ShoppingListsScreen(listOf(list), onOpen = { opened += it }, onNew = {}) }
        compose.onNodeWithText("Groceries").assertExists()
        compose.onNodeWithTag("shopping-list-l1").performClick()
        assertEquals(listOf("l1"), opened)
    }

    @Test
    fun `DEC-203 the lists are searched by name and description`() {
        val other = ShoppingListEntity("l2", "me", "Pharmacy", "pharmacy", null, "COP", icon = "nav_shopping_lists")
        themed { ShoppingListsScreen(listOf(list, other), onOpen = {}, onNew = {}) }
        compose.onNodeWithTag("shopping-search").performTextInput("weekly")
        compose.onNodeWithTag("shopping-list-l1").assertExists()
        compose.onNodeWithTag("shopping-list-l2").assertDoesNotExist()
    }

    @Test
    fun `FR-SHP-001 without lists a new one can be created`() {
        var created = 0
        themed { ShoppingListsScreen(emptyList(), onOpen = {}, onNew = { created++ }) }
        compose.onNodeWithTag("shopping-empty-new").performClick()
        assertEquals(1, created)
    }

    @Test
    fun `FR-SHP-003 FR-SHP-004 FR-SHP-005 items are added and checked, with the total and what is left`() {
        val added = mutableListOf<Triple<String, Long, Int>>()
        val checked = mutableListOf<Pair<String, Boolean>>()
        themed {
            ShoppingListScreen(list, listOf(milk, rice), ListTotals(500_000, 500_000), ListRole.OWNER,
                onAdd = { n, p, q, done -> added += Triple(n, p, q); done(true) }, onCheck = { i, b -> checked += i.id to b }, onEditItem = {}, onEditList = {}, onDeleteList = {})
        }
        compose.onNodeWithTag("shopping-add").assertIsNotEnabled()
        compose.onNodeWithTag("shopping-item-name").performTextInput("Eggs")
        compose.onNodeWithTag("shopping-list").performScrollToNode(hasTestTag("shopping-add"))
        compose.onNodeWithTag("shopping-add").performClick()
        assertEquals(listOf(Triple("Eggs", 0L, 1)), added)
        compose.onNodeWithTag("shopping-list").performScrollToNode(hasTestTag("shopping-check-i1"))
        compose.onNodeWithText("Milk").assertExists()
        compose.onNodeWithTag("shopping-check-i1").performClick()
        assertEquals(listOf("i1" to true), checked)
    }

    @Test
    fun `BR-XCT-009 while a shared list waits for the server an item cannot be added twice, and a failure keeps what was typed`() {
        val sent = mutableListOf<String>()
        var answer: (Boolean) -> Unit = {}
        themed {
            ShoppingListScreen(list, listOf(milk), ListTotals(500_000, 500_000), ListRole.MEMBER,
                onAdd = { n, _, _, done -> sent += n; answer = done }, onCheck = { _, _ -> }, onEditItem = {}, onEditList = {}, onDeleteList = {})
        }
        compose.onNodeWithTag("shopping-item-name").performTextInput("Milk")
        compose.onNodeWithTag("shopping-list").performScrollToNode(hasTestTag("shopping-add"))
        compose.onNodeWithTag("shopping-add").performClick()
        compose.onNodeWithTag("shopping-add").assertIsNotEnabled().performClick()
        assertEquals(listOf("Milk"), sent)
        compose.runOnIdle { answer(false) }
        compose.onNodeWithTag("shopping-add").performClick()
        assertEquals(listOf("Milk", "Milk"), sent)
        compose.runOnIdle { answer(true) }
        compose.onNodeWithTag("shopping-add").assertIsNotEnabled()
    }

    @Test
    fun `FR-SHP-009 a member does not edit or delete the list`() {
        themed {
            ShoppingListScreen(list, listOf(milk), ListTotals(500_000, 500_000), ListRole.MEMBER,
                onAdd = { _, _, _, _ -> }, onCheck = { _, _ -> }, onEditItem = {}, onEditList = {}, onDeleteList = {})
        }
        compose.onNodeWithTag("shopping-delete").assertDoesNotExist()
        compose.onNodeWithTag("shopping-add-card").assertExists()
    }

    @Test
    fun `AC-SHP-010-01 what is bought can be recorded, and nothing bought offers nothing`() {
        var recorded = 0
        var totals by androidx.compose.runtime.mutableStateOf(ListTotals(800_000, 800_000))
        themed {
            ShoppingListScreen(list, listOf(milk, rice), totals, ListRole.MEMBER,
                onAdd = { _, _, _, _ -> }, onCheck = { _, _ -> }, onEditItem = {}, onEditList = {}, onDeleteList = {}, onRecord = { recorded++ })
        }
        compose.onNodeWithTag("shopping-record").assertDoesNotExist()
        totals = ListTotals(800_000, 300_000)
        compose.waitForIdle()
        compose.onNodeWithTag("shopping-record").performClick()
        assertEquals(1, recorded)
    }

    @Test
    fun `AC-SHP-005-02 the quantity is typed, and an item says how many and what they cost`() {
        val added = mutableListOf<Triple<String, Long, Int>>()
        themed {
            ShoppingListScreen(list, listOf(milk.copy(quantity = 3), rice.copy(quantity = 2)), ListTotals(1_500_000, 1_500_000), ListRole.OWNER,
                onAdd = { n, p, q, done -> added += Triple(n, p, q); done(true) }, onCheck = { _, _ -> }, onEditItem = {}, onEditList = {}, onDeleteList = {})
        }
        compose.onNodeWithTag("shopping-item-name").performTextInput("Eggs")
        compose.onNodeWithTag("shopping-list").performScrollToNode(hasTestTag("shopping-item-quantity"))
        compose.onNodeWithTag("shopping-item-quantity").performTextReplacement("12")
        compose.onNodeWithTag("shopping-list").performScrollToNode(hasTestTag("shopping-add"))
        compose.onNodeWithTag("shopping-add").performClick()
        assertEquals(listOf(Triple("Eggs", 0L, 12)), added)
        compose.onNodeWithTag("shopping-list").performScrollToNode(hasTestTag("shopping-item-i1"))
        compose.onNodeWithTag("shopping-details-i1", useUnmergedTree = true).assertTextContains("3 × ", substring = true)
        compose.onNodeWithTag("shopping-list").performScrollToNode(hasTestTag("shopping-item-i2"))
        compose.onNodeWithTag("shopping-details-i2", useUnmergedTree = true).assertTextContains("2 units")
    }

    @Test
    fun `AC-SHP-010-03 what was recorded says so and is not offered again`() {
        themed {
            ShoppingListScreen(list, listOf(milk.copy(bought = true, recorded = true)), ListTotals(500_000, 0, 0), ListRole.OWNER,
                onAdd = { _, _, _, _ -> }, onCheck = { _, _ -> }, onEditItem = {}, onEditList = {}, onDeleteList = {})
        }
        compose.onNodeWithTag("shopping-record").assertDoesNotExist()
        compose.onNodeWithTag("shopping-recorded-all").assertExists()
        compose.onNodeWithTag("shopping-list").performScrollToNode(hasTestTag("shopping-item-i1"))
        compose.onNodeWithTag("shopping-details-i1", useUnmergedTree = true).assertTextContains("Already recorded")
    }
}
