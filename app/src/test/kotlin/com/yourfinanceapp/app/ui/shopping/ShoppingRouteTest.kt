package com.yourfinanceapp.app.ui.shopping

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performScrollTo
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.shopping.domain.ItemInput
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.ui.shell.Route
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.robolectric.annotation.Config

/** The shopping lists on the real database: creating, filling, recording and deleting one. */
class ShoppingRouteTest : RouteTest() {
    private fun market(vararg items: ItemInput) = runBlocking { ok(shopping.create("Market", null, "COP", items.toList())).also { db.outbox().deleteAll() } }
    private fun items(list: String) = runBlocking { db.shopping().items(list) }
    private fun refused() = waitFor("the refusal") { notices.lastOrNull()?.second == true }
    private fun typed(tag: String) = node(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text

    // ---- the lists ----

    @Test
    fun `BR-SET-001 the list being created and its question are still there when Android restores the app`() {
        me()
        val restore = showRestorable { ShoppingListsRoute() }
        tap("shopping-empty-new")
        type("shopping-name", "Market")
        tap("shopping-save")
        node("confirm-yes")
        restore()
        assertTrue(exists("shopping-name"))
        confirm(R.string.shp_created)
        waitFor("the list to open") { opened.singleOrNull() is Route.ShoppingListDetail }
    }

    // ---- one list ----

    @Test
    fun `FR-SHP-003 an item is added at once and the fields are ready for the next one`() {
        me(); val list = market()
        show { ShoppingListRoute(list) }
        type("shopping-item-name", "Rice")
        type("shopping-item-quantity", "2")
        tap("shopping-add")
        waitFor("the item") { items(list).singleOrNull()?.let { it.name == "Rice" && it.quantity == 2 } == true }
        waitFor("the empty fields") { typed("shopping-item-name") == "" && typed("shopping-item-quantity") == "1" }
        assertEquals("AddShoppingItem", outbox().single().type)
    }

    @Test
    fun `BR-SHP-006 a refused item keeps what was typed`() {
        me(); val list = market(*Array(50) { ItemInput("Item $it", 0) })
        show { ShoppingListRoute(list) }
        waitFor("the list") { exists("shopping-item-name") }
        type("shopping-item-name", "Rice")
        tap("shopping-add")
        refused()
        assertEquals("Rice" to 50, typed("shopping-item-name") to items(list).size)
    }

    @Test
    fun `DEC-203 a list is renamed after confirming, and declining keeps what was typed`() {
        me(); val list = market()
        show { ShoppingListRoute(list) }
        tap("shopping-edit")
        type("shopping-name", "Weekly")
        declined("shopping-save", "shopping-name")
        assertTrue(outbox().isEmpty())
        tap("shopping-save")
        confirm(R.string.shp_updated)
        closed("shopping-name")
        waitFor("the new name") { shown("Weekly") }
    }

    @Test
    fun `AC-SHP-006-03 the list is deleted after confirming and the screen leaves once`() {
        me(); val list = market(ItemInput("Rice", 500_000))
        show { ShoppingListRoute(list) }
        tap("shopping-delete")
        tap("confirm-no")
        assertTrue(outbox().isEmpty())
        tap("shopping-delete")
        confirm(R.string.shp_deleted)
        waitFor("the screen to leave") { backs == 1 }
        compose.waitForIdle()
        assertEquals(1, backs)
    }

    @Test
    fun `AC-SHP-010-01 what is bought opens the expense with its total and its items`() {
        me(); val list = market(ItemInput("Rice", 500_000), ItemInput("Milk", 300_000))
        val rice = items(list).first { it.name == "Rice" }.id
        runBlocking { ok(shopping.check(rice, true)) }
        show { ShoppingListRoute(list) }
        tap("shopping-record")
        assertEquals(listOf<Route>(Route.NewTransaction(type = "expense", amountMinor = 500_000, currency = "COP", note = "Market", listId = list, itemIds = listOf(rice))), opened)
    }

    @Test
    fun `BR-SET-001 the item being edited and its question are still there when Android restores the app`() {
        me(); val list = market(ItemInput("Rice", 500_000))
        val item = items(list).single().id
        val restore = showRestorable { ShoppingListRoute(list) }
        waitFor("the sheet") { runCatching { reach("shopping-list", "shopping-item-$item"); tap("shopping-item-$item") }; exists("shopping-item-sheet") }
        type("shopping-item-edit-name", "Brown rice")
        tap("shopping-item-save")
        node("confirm-yes")
        restore()
        confirm(R.string.shp_item_saved)
        closed("shopping-item-sheet")
        assertEquals("Brown rice" to 500_000L, items(list).single().let { it.name to it.priceMinor })
    }

    @Test
    @Config(qualifiers = "w320dp-h480dp")
    fun `FR-SHP-001 DEC-203 on a small phone a list takes its icon, its description and its currency, and is saved`() {
        me(); currencies("USD" to "1", "COP" to "4000")
        show { ShoppingListsRoute() }
        tap("shopping-empty-new")
        type("shopping-name", "Trip")
        type("shopping-description", "For the beach")
        tap("shopping-icon")
        reach("icon-grid", "icon-cat_travel_beach")
        tap("icon-cat_travel_beach")
        closed("icon-picker")
        tap("shopping-icon-remove")
        assertTrue(!exists("shopping-icon-remove"))
        tap("shopping-icon")
        reach("icon-grid", "icon-cat_travel_beach")
        tap("icon-cat_travel_beach")
        closed("icon-picker")
        tap("shopping-currency-USD")
        // What does not fit is reached by moving the sheet.
        node("shopping-save").performScrollTo().assertIsDisplayed()
        tap("shopping-save")
        confirm(R.string.shp_created)
        val list = runBlocking { db.shopping().list((opened.last() as Route.ShoppingListDetail).listId)!! }
        assertEquals(listOf<Any?>("Trip", "For the beach", "USD", "cat_travel_beach"), listOf(list.name, list.description, list.currency, list.icon))
    }

    @Test
    fun `FR-SHP-003 DEC-199 an item is added with its price, which can change, and every one is unmarked at once`() {
        me(); val list = market()
        show { ShoppingListRoute(list) }
        type("shopping-item-name", "Rice")
        amount("shopping-item-price", "5000")
        tap("shopping-add")
        waitFor("the item") { items(list).singleOrNull()?.priceMinor == 500_000L }
        val item = items(list).single().id
        waitFor("the sheet") { runCatching { reach("shopping-list", "shopping-item-$item"); tap("shopping-item-$item") }; exists("shopping-item-sheet") }
        amount("shopping-item-edit-price", "6000")
        tap("shopping-item-save")
        confirm(R.string.shp_item_saved)
        assertEquals(600_000L, items(list).single().priceMinor)
        reach("shopping-list", "shopping-check-all")
        tap("shopping-check-all")
        waitFor("it bought") { items(list).single().bought }
        tap("shopping-uncheck-all")
        waitFor("it unmarked") { !items(list).single().bought }
    }
}
