package com.yourfinanceapp.app.ui.catalog

import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.tags.domain.TagUseCases
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** The tags screen on the real database: creating, renaming, deleting and coming back to it. */
class TagsRouteTest : RouteTest() {
    private val cases by lazy { TagUseCases(db, Outbox(db.outbox()), clock) }
    private val model by lazy { TagsViewModel(cases) }

    private fun stored(name: String) = runBlocking { ok(cases.create(name, "#1565c0")).also { db.outbox().deleteAll() } }

    @Test
    fun `AC-TAG-001-02 a name already used is refused before asking, and stays written`() {
        me(); stored("Trip")
        show { TagsRoute(model) }
        tap("tags-new")
        type("tag-name", "trip")
        tap("tag-sheet-save")
        waitFor("the refusal") { notices.singleOrNull()?.second == true }
        assertTrue(!exists("confirm-yes") && exists("tag-name") && outbox().isEmpty())
    }

    @Test
    fun `AC-TAG-003-01 renamed after confirming, the list shows the new name`() {
        me(); val id = stored("Trip")
        show { TagsRoute(model) }
        tap("tag-$id")
        type("tag-name", "Holidays")
        tap("tag-sheet-save")
        tap("confirm-yes")
        closed("tag-name")
        waitFor("the new name") { shown("Holidays") && !shown("Trip") }
        assertEquals("UpdateTag", outbox().single().type)
    }

    @Test
    fun `AC-TAG-004-03 a tag without use is deleted after confirming, and declining keeps it`() {
        me(); val id = stored("Trip")
        show { TagsRoute(model) }
        tap("tag-$id")
        declined("tag-sheet-delete", "tag-name")
        assertTrue(outbox().isEmpty())
        tap("tag-sheet-delete")
        tap("confirm-yes")
        closed("tag-name")
        waitFor("the tag to go") { !exists("tag-$id") }
    }

    @Test
    fun `BR-TAG-002 a tag in use is not deleted and it is said before asking`() {
        me(); val id = stored("Trip")
        val wallet = account("Wallet", balance = 50_00)
        runBlocking { ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 10_00, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH, tagIds = listOf(id)))) }
        show { TagsRoute(model) }
        tap("tag-$id")
        tap("tag-sheet-delete")
        waitFor("the refusal") { notices.singleOrNull()?.second == true }
        assertTrue(!exists("confirm-yes") && exists("tag-name"))
    }

    @Test
    fun `AC-TAG-002-01 the search leaves the ones that match, and says so when none does`() {
        me(); val trip = stored("Trip"); val home = stored("Home")
        show { TagsRoute(model) }
        node("tag-$home")
        type("tags-search", "tri")
        waitFor("only the trip") { exists("tag-$trip") && !exists("tag-$home") }
        type("tags-search", "zz")
        waitFor("nothing") { !exists("tag-$trip") }
    }

    @Test
    fun `BR-SET-001 the tag being written and its question are still there when Android restores the app`() {
        me()
        val restore = showRestorable { TagsRoute(model) }
        tap("tags-new")
        type("tag-name", "Trip")
        restore()
        assertTrue(exists("tag-name") && shown("Trip"))
        tap("tag-sheet-save")
        node("confirm-yes")
        restore()
        tap("confirm-yes")
        closed("tag-name")
        waitFor("the tag") { shown("Trip") }
        assertEquals("CreateTag", outbox().single().type)
    }
}
