package com.yourfinanceapp.app.ui.catalog

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.counterparties.data.CounterpartyApi
import com.yourfinanceapp.app.counterparties.domain.CounterpartyUseCases
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.shopping.domain.ItemInput
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.tags.domain.TagUseCases
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.shopping.ShoppingListRoute
import com.yourfinanceapp.app.ui.shopping.ShoppingListsRoute
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** BR-XCT-010: saying no to the question of a sheet returns to it with what was typed; saying yes closes it. */
class DeclinedQuestionTest : RouteTest() {
    @Test
    fun `BR-XCT-010 a tag is asked about and declining keeps its name`() {
        me()
        val model = TagsViewModel(TagUseCases(db, Outbox(db.outbox()), clock))
        show { TagsRoute(model) }
        tap("tags-new")
        type("tag-name", "Trip")
        declined("tag-sheet-save", "tag-name")
        assertTrue(outbox().isEmpty())
        tap("tag-sheet-save")
        tap("confirm-yes")
        closed("tag-name")
        waitFor("the tag") { shown("Trip") }
        assertEquals("CreateTag", outbox().single().type)
    }

    @Test
    fun `BR-XCT-010 a contact is asked about and declining keeps its name, also when it is going to be deleted`() {
        me()
        val model = PeopleViewModel(CounterpartyUseCases(db, Outbox(db.outbox()), clock, CounterpartyApi { _, _ -> error("offline") }))
        show { PeopleRoute(model) }
        tap("people-new")
        type("person-first", "Marta")
        type("person-last", "Gómez")
        declined("person-sheet-save", "person-first")
        assertTrue(outbox().isEmpty())
        tap("person-sheet-save")
        tap("confirm-yes")
        closed("person-first")
        waitFor("the contact") { shown("Marta Gómez") }
        tap("person-" + runBlocking { db.counterparties().all() }.single().id)
        declined("person-sheet-delete", "person-first")
        tap("person-sheet-delete")
        tap("confirm-yes")
        closed("person-first")
        waitFor("the contact to go") { !shown("Marta Gómez") }
    }

    @Test
    fun `BR-XCT-010 a shopping list is asked about and declining keeps its name`() {
        me()
        show { ShoppingListsRoute() }
        tap("shopping-empty-new")
        type("shopping-name", "Market")
        declined("shopping-save", "shopping-name")
        assertTrue(outbox().isEmpty())
        tap("shopping-save")
        tap("confirm-yes")
        closed("shopping-name")
        waitFor("the list to open") { opened.filterIsInstance<Route.ShoppingListDetail>().size == 1 }
    }

    /** The list may still be filling above the item, which moves it out of the screen again. */
    private fun open(item: String) = waitFor("the sheet of the item") {
        runCatching {
            compose.onNodeWithTag("shopping-list").performScrollToNode(hasTestTag("shopping-item-$item"))
            compose.onNodeWithTag("shopping-item-$item", useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        }
        exists("shopping-item-sheet")
    }

    @Test
    fun `DEC-197 editing an item asks first, and removing it too`() {
        me()
        val list = runBlocking { ok(shopping.create("Market", null, "COP", listOf(ItemInput("Rice", 500_000)))) }
        val item = runBlocking { db.shopping().items(list) }.single().id
        show { ShoppingListRoute(list) }
        open(item)
        type("shopping-item-edit-name", "Brown rice")
        declined("shopping-item-save", "shopping-item-edit-name")
        assertEquals("Rice", runBlocking { db.shopping().items(list) }.single().name)
        tap("shopping-item-save")
        confirm(R.string.shp_item_saved)
        closed("shopping-item-sheet")
        assertEquals("Brown rice", runBlocking { db.shopping().items(list) }.single().name)
        open(item)
        declined("shopping-item-remove", "shopping-item-sheet")
        tap("shopping-item-remove")
        confirm(R.string.shp_item_removed)
        closed("shopping-item-sheet")
        assertTrue(runBlocking { db.shopping().items(list) }.isEmpty())
    }
}
