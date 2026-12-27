package com.yourfinanceapp.app.shopping

import com.yourfinanceapp.app.shopping.domain.ItemInput
import com.yourfinanceapp.app.shopping.domain.ShoppingUseCases
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.rules.sharing.ListContribution
import com.yourfinanceapp.rules.shopping.ListRole
import com.yourfinanceapp.rules.shopping.ListTotals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Shopping lists on the device (FR-SHP-001 to FR-SHP-007). */
class ShoppingTest : SharedThingsTest() {
    private val shopping by lazy { ShoppingUseCases(db, com.yourfinanceapp.app.core.sync.Outbox(db.outbox()), clock, online) { isOnline } }

    private fun list(name: String = "Party", vararg items: ItemInput): String = runBlocking { ok(shopping.create(name, "For Saturday", "cop", items.toList())) }

    private fun types() = outbox().map { it.type }

    @Test
    fun `AC-SHP-001-01 a list is created with its items and queued`() = runBlocking {
        me()
        val id = list("Party", ItemInput("Bread", 500_000), ItemInput("Milk"))
        val stored = shopping.observeList(id).first()!!
        assertEquals(listOf("Party", "For Saturday", "COP", "me"), listOf(stored.name, stored.description, stored.currency, stored.ownerId))
        assertEquals(listOf("Bread", "Milk"), shopping.observeItems(id).first().map { it.name })
        assertEquals(listOf("CreateShoppingList"), types())
        assertEquals(2, kotlinx.serialization.json.Json.parseToJsonElement(outbox().single().payload).let { it as kotlinx.serialization.json.JsonObject }.getValue("items").jsonArray.size)
        assertEquals(listOf(id), shopping.observeLists().first().map { it.id })
        assertEquals(ListRole.OWNER, shopping.role(id))
    }

    @Test
    fun `AC-SHP-001-02 a list needs a name and one of the user's currencies`() = runBlocking {
        me()
        assertEquals("BR-SHP-001", rule(shopping.create("", null, "COP")))
        assertEquals("BR-SHP-001", rule(shopping.create("Party", null, "EUR")))
        assertEquals("BR-SHP-001", rule(shopping.create("Party", null, "COP", listOf(ItemInput("")))))
        assertEquals("BR-SHP-005", rule(shopping.create("Party", null, "COP", listOf(ItemInput("Bread", -1)))))
        assertTrue(outbox().isEmpty())
    }

    @Test
    fun `AC-SHP-003-05 BR-SHP-006 a list holds at most 50 items`() = runBlocking {
        me()
        assertEquals("BR-SHP-006", rule(shopping.create("Big", null, "COP", (1..51).map { ItemInput("Item $it") })))
        val id = list("Party", *(1..49).map { ItemInput("Item $it") }.toTypedArray())
        ok(shopping.addItem(id, ItemInput("Item 50")))
        assertEquals("BR-SHP-006", rule(shopping.addItem(id, ItemInput("Item 51"))))
        assertEquals(50, shopping.observeItems(id).first().size)
    }

    @Test
    fun `DEC-199 every item is marked bought, then none, to use the list again`() = runBlocking {
        me()
        val id = list("Party", ItemInput("Bread"), ItemInput("Milk", bought = true), ItemInput("Rice"))
        assertEquals(2, (shopping.checkAll(id, true) as com.yourfinanceapp.rules.RuleResult.Ok).value)
        assertEquals(listOf(true, true, true), shopping.observeItems(id).first().map { it.bought })
        assertEquals(3, (shopping.checkAll(id, false) as com.yourfinanceapp.rules.RuleResult.Ok).value)
        assertEquals(listOf(false, false, false), shopping.observeItems(id).first().map { it.bought })
    }

    @Test
    fun `DEC-203 a list keeps its icon, changed or removed by the owner`() = runBlocking {
        me()
        val id = (shopping.create("Party", null, "COP", icon = "nav_shopping_lists") as com.yourfinanceapp.rules.RuleResult.Ok).value
        assertEquals("nav_shopping_lists", shopping.observeList(id).first()!!.icon)
        ok(shopping.update(id, "Party", null, "COP", null))
        assertEquals(null, shopping.observeList(id).first()!!.icon)
    }

    @Test
    fun `AC-SHP-001-04 declining the confirmation creates nothing`() = runBlocking {
        me()
        ok(shopping.checkCreate("Party", null, "COP", listOf(ItemInput("Bread"))))
        ok(shopping.checkCreate("Party", null, "COP"))
        assertTrue(shopping.observeLists().first().isEmpty())
        assertTrue(outbox().isEmpty())
        // Without a profile nothing can be owned.
        db.clearAllTables()
        assertEquals("BR-XCT-008", rule(shopping.create("Party", null, "COP")))
    }

    @Test
    fun `AC-SHP-003-01 the owner changes the list, and declining leaves it as it was`() = runBlocking {
        me()
        val id = list()
        ok(shopping.checkUpdate(id, "Dinner", null, "COP"))
        assertEquals("Party", shopping.observeList(id).first()!!.name)
        ok(shopping.update(id, "Dinner", null, "COP"))
        assertEquals("Dinner" to null, shopping.observeList(id).first()!!.let { it.name to it.description })
        assertEquals("BR-SHP-001", rule(shopping.update(id, "", null, "COP")))
        assertEquals("BR-XCT-008", rule(shopping.update("l-none", "x", null, "COP")))
        assertEquals(listOf("CreateShoppingList", "UpdateShoppingList"), types())
    }

    @Test
    fun `AC-SHP-003-04 declining the confirmation of an edit changes nothing`() = runBlocking {
        me()
        val id = list()
        ok(shopping.checkUpdate(id, "Dinner", "New", "COP"))
        assertEquals("Party" to "For Saturday", shopping.observeList(id).first()!!.let { it.name to it.description })
        assertEquals(listOf("CreateShoppingList"), types())
    }

    @Test
    fun `AC-SHP-002-01 items are added, changed, checked off and removed`() = runBlocking {
        me()
        val id = list()
        val bread = ok(shopping.addItem(id, ItemInput(" Bread ", 500_000)))
        later()
        val milk = ok(shopping.addItem(id, ItemInput("Milk", 300_000)))
        assertEquals(ListTotals(800_000, 800_000), shopping.observeTotals(id).first())
        ok(shopping.check(bread, true))
        ok(shopping.updateItem(milk, "Oat milk", 400_000))
        assertEquals(ListTotals(900_000, 400_000), shopping.observeTotals(id).first())
        assertEquals(mapOf<String?, ListContribution>("me" to ListContribution(2, 900_000)), shopping.contributions(id))
        ok(shopping.checkRemoveItem(milk))
        assertEquals(2, shopping.observeItems(id).first().size)
        ok(shopping.removeItem(milk))
        assertEquals(listOf("Bread"), shopping.observeItems(id).first().map { it.name })
        assertEquals("BR-SHP-001", rule(shopping.addItem(id, ItemInput("x".repeat(51)))))
        assertEquals("BR-SHP-005", rule(shopping.updateItem(bread, "Bread", -5)))
        for (gone in listOf(shopping.updateItem("i-none", "x", 0), shopping.check("i-none", true), shopping.removeItem("i-none"), shopping.addItem("l-none", ItemInput("x")))) {
            assertEquals("BR-XCT-008", rule(gone))
        }
        assertEquals(listOf("CreateShoppingList", "AddShoppingItem", "AddShoppingItem", "CheckShoppingItem", "UpdateShoppingItem", "RemoveShoppingItem"), types())
    }

    @Test
    fun `AC-SHP-006-03 declining the confirmation keeps the list, confirming deletes it`() = runBlocking {
        me()
        val id = list("Party", ItemInput("Bread"))
        ok(shopping.checkDelete(id))
        assertEquals(1, shopping.observeLists().first().size)
        ok(shopping.delete(id))
        assertNull(shopping.observeList(id).first())
        assertTrue(shopping.observeItems(id).first().isEmpty())
        assertEquals(ListRole.NONE, shopping.role(id))
    }

    @Test
    fun `BR-SHP-002 a member changes items but not the list`() = runBlocking {
        me()
        feed.row("shopping_list", """{"id":"l-1","owner_id":"u-luis","name":"Fiesta","description":null,"currency":"COP"}""")
        feed.row("shopping_item", """{"id":"i-1","list_id":"l-1","name":"Pan","price_minor":1000,"bought":false,"created_by":"u-luis","created_at":"2026-03-01T10:00:00Z"}""")
        download()
        member("list", "l-1", "u-luis", "owner")
        member("list", "l-1", "me")
        assertEquals(ListRole.MEMBER, shopping.role("l-1"))
        assertEquals("BR-SHP-002", rule(shopping.update("l-1", "Mine", null, "COP")))
        assertEquals("BR-SHP-002", rule(shopping.delete("l-1")))
        ok(shopping.check("i-1", true))
        assertEquals(mapOf<String?, ListContribution>("u-luis" to ListContribution(1, 1000)), shopping.contributions("l-1"))
    }

    @Test
    fun `BR-XCT-009 a shared list is changed only with a connection`() = runBlocking {
        me()
        val id = list("Party", ItemInput("Bread"))
        val item = shopping.observeItems(id).first().single().id
        member("list", id, "me", "owner")
        member("list", id, "u-luis")
        isOnline = false
        assertEquals("BR-XCT-009", rule(shopping.addItem(id, ItemInput("Milk"))))
        assertEquals("BR-XCT-009", rule(shopping.check(item, true)))
        assertEquals("BR-XCT-009", rule(shopping.delete(id)))
        assertEquals("BR-XCT-009", rule(shopping.updateItem(item, "Loaf", 100)))
        assertEquals("BR-XCT-009", rule(shopping.removeItem(item)))
        assertEquals("BR-XCT-009", rule(shopping.update(id, "Dinner", null, "COP")))
        assertEquals(listOf("CreateShoppingList"), types())
        isOnline = true
        // With a connection the change is sent at once and never queued; the download brings it (DEC-140).
        ok(shopping.check(item, true))
        assertEquals(listOf("CreateShoppingList", "CheckShoppingItem"), api.types())
        assertTrue(outbox().isEmpty())
        assertEquals(false, shopping.observeItems(id).first().single().bought)
        ok(shopping.addItem(id, ItemInput("Milk")))
        ok(shopping.updateItem(item, "Loaf", 100))
        ok(shopping.removeItem(item))
        ok(shopping.update(id, "Dinner", null, "COP"))
        ok(shopping.delete(id))
        assertEquals(listOf("AddShoppingItem", "UpdateShoppingItem", "RemoveShoppingItem", "UpdateShoppingList", "DeleteShoppingList"), api.types().drop(2))
        // The checks before confirming send nothing.
        ok(shopping.checkUpdate(id, "Supper", null, "COP"))
        ok(shopping.checkDelete(id))
        ok(shopping.checkRemoveItem(item))
        assertEquals(7, api.sent.size)
        // What the server refuses is told with its rule.
        api.willAnswer(com.yourfinanceapp.app.core.sync.CommandResult.Rejected("BR-SHP-002", "error.br_shp_002.not_member"))
        assertEquals("BR-SHP-002", rule(shopping.check(item, true)))
    }

    @Test
    fun `ADR-0002 a list with a change still waiting keeps what the user has`() = runBlocking {
        me()
        val id = list()
        feed.row("shopping_list", """{"id":"$id","owner_id":"me","name":"Old name","description":null,"currency":"COP"}""")
        download()
        assertEquals("Party", shopping.observeList(id).first()!!.name)
        // Once nothing waits, the server's row is taken; a deleted list goes with its items.
        db.outbox().deleteAll()
        feed.row("shopping_list", """{"id":"$id","owner_id":"me","name":"Server name","description":"d","currency":"COP "}""")
        feed.row("shopping_item", """{"id":"i-9","list_id":"$id","name":"Pan","price_minor":1000,"bought":true,"created_by":null,"created_at":"2026-03-01T10:00:00Z"}""")
        download()
        assertEquals("Server name" to "COP", shopping.observeList(id).first()!!.let { it.name to it.currency })
        assertEquals(mapOf<String?, ListContribution>(null to ListContribution(1, 1000)), shopping.contributions(id))
        feed.gone("shopping_item", "i-9")
        download()
        assertTrue(shopping.observeItems(id).first().isEmpty())
        feed.row("shopping_item", """{"id":"i-10","list_id":"$id","name":"Pan","price_minor":"${1}","bought":false,"created_by":"me","created_at":"2026-03-01T10:00:00Z"}""")
        feed.gone("shopping_list", id)
        download()
        assertNull(shopping.observeList(id).first())
        assertTrue(shopping.observeItems(id).first().isEmpty())
    }

    @Test
    fun `AC-XCT-005-04 offline, adding an item to the shared list "Party" is refused and nothing waits`() = runBlocking {
        me()
        val id = list("Party", ItemInput("Bread"))
        member("list", id, "me", "owner")
        member("list", id, "u-luis")
        isOnline = false
        assertEquals("BR-XCT-009", rule(shopping.addItem(id, ItemInput("Ice"))))
        assertEquals(listOf("CreateShoppingList"), types())
        assertEquals(listOf("Bread"), shopping.observeItems(id).first().map { it.name })
    }

    @Test
    fun `AC-SHP-005-02 BR-SHP-007 an item costs its price by its quantity, here and for who added it`() = runBlocking {
        me()
        val id = list("Market", ItemInput("Eggs", 400_000, quantity = 3))
        val milk = ok(shopping.addItem(id, ItemInput("Milk", 100_000, quantity = 2)))
        assertEquals(ListTotals(1_400_000, 1_400_000, 0), shopping.observeTotals(id).first())
        assertEquals(mapOf<String?, ListContribution>("me" to ListContribution(2, 1_400_000)), shopping.contributions(id))
        ok(shopping.updateItem(milk, "Milk", 150_000))
        assertEquals(2, db.shopping().item(milk)!!.quantity)
        ok(shopping.updateItem(milk, "Milk", 150_000, 5))
        assertEquals(5, db.shopping().item(milk)!!.quantity)
        assertEquals("BR-SHP-007", rule(shopping.updateItem(milk, "Milk", 150_000, 0)))
        assertEquals("BR-SHP-007", rule(shopping.addItem(id, ItemInput("Rice", 1, quantity = 1_000))))
    }

    @Test
    fun `AC-SHP-010-03 BR-SHP-008 only what is bought is recorded, once, until it is bought again`() = runBlocking {
        me()
        val id = list("Market", ItemInput("Eggs", 400_000, bought = true), ItemInput("Milk", 100_000))
        val (eggs, milk) = db.shopping().items(id).map { it.id }
        ok(shopping.markRecorded(id, listOf(eggs, milk)))
        ok(shopping.markRecorded(id, listOf(eggs, milk)))
        assertEquals(listOf(true, false), db.shopping().items(id).map { it.recorded })
        assertEquals(ListTotals(500_000, 100_000, 0), shopping.observeTotals(id).first())
        assertEquals(listOf("CreateShoppingList", "RecordShoppingItems"), types())
        ok(shopping.check(eggs, false))
        ok(shopping.check(eggs, true))
        assertEquals(ListTotals(500_000, 100_000, 400_000), shopping.observeTotals(id).first())
        assertEquals("BR-XCT-008", rule(shopping.markRecorded("l-none", listOf(eggs))))
    }
}
