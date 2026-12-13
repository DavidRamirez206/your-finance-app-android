package com.yourfinanceapp.app.categories

import com.yourfinanceapp.app.categories.domain.CategoryChoices
import com.yourfinanceapp.app.categories.domain.CategoryLabels
import com.yourfinanceapp.app.categories.domain.CategoryUseCases
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.upsert
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.counterparties.data.CounterpartyApi
import com.yourfinanceapp.app.counterparties.data.LinkAnswer
import com.yourfinanceapp.app.counterparties.domain.CounterpartyUseCases
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Hiding, deleting and choosing categories on the device (FR-CAT-002 to FR-CAT-009). */
class CategoryChoicesTest : DatabaseTest() {
    private val names = mapOf(
        "food_drinks_groceries" to "Groceries", "food_drinks_restaurant" to "Restaurant, fast food", "income_salary" to "Salary, invoices",
        "life_hobbies" to "Hobbies", "life_lottery" to "Lottery, gambling", "income_lottery" to "Lottery, gambling", "religion" to "Religion", "religion_tithes" to "Tithes",
    )
    private val categories by lazy { CategoryUseCases(db, Outbox(db.outbox()), clock) { names[it] } }
    private val zone = ZoneId.of("America/Bogota")
    private val today = LocalDate.parse("2026-03-10")

    private fun default(id: String, key: String, type: String = "expense", parent: String? = null, visible: Boolean = true) = runBlocking {
        db.ledger().upsertCategory(CategoryEntity(id, parent, type, null, key, icon = "cat_other_other", visible = visible))
    }

    private fun choices(type: String, query: String = ""): CategoryChoices = runBlocking {
        CategoryLabels(db) { names[it] }.refresh()
        categories.observeChoices(type, query, { today }, { zone }).first()
    }

    private fun shown(type: String, query: String = "") = choices(type, query).all.map { it.name ?: names[it.defaultKey] }

    private fun create(name: String, parent: String? = null, type: String? = "expense"): String = runBlocking {
        ok(categories.create(name, "cat_transport_taxi", type = if (parent == null) type else null, parentId = parent))
    }

    private val wallet by lazy { account("Wallet", balance = 50_000_000_000) }

    private fun expense(category: String): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 1_000, accountId = wallet, categoryId = category, paymentMethod = PaymentMethod.CASH)))
    }

    @Test
    fun `AC-CAT-002-04 cancel`() = runBlocking {
        assertIs<RuleResult.Ok<*>>(categories.checkCreate("Tolls", "cat_transport_taxi", type = "expense"))
        assertTrue(db.ledger().categories().none { it.name == "Tolls" })
        assertTrue(outbox().none { it.type == "CreateCategory" })
    }

    @Test
    fun `AC-CAT-003-05 confirmation`() = runBlocking {
        assertIs<RuleResult.Ok<*>>(categories.checkCreate("Tolls", "cat_transport_taxi", parentId = restaurant))
        assertTrue(db.ledger().categories().none { it.name == "Tolls" })
    }

    @Test
    fun `AC-CAT-003-04 default nature`() = runBlocking {
        val tolls = create("Tolls", parent = restaurant)
        assertEquals("none", db.ledger().category(tolls)!!.nature)
    }

    @Test
    fun `AC-CAT-004-03 cancel`() = runBlocking {
        val tolls = create("Tolls", parent = restaurant)
        assertIs<RuleResult.Ok<*>>(categories.checkUpdate(tolls, "Road tolls", "must", "cat_vehicle_car"))
        val kept = db.ledger().category(tolls)!!
        assertEquals(listOf("Tolls", "none", "cat_transport_taxi"), listOf(kept.name, kept.nature, kept.icon))
    }

    @Test
    fun `AC-CAT-005-01 not offered when hidden`() = runBlocking {
        default("cat-religion", "religion")
        default("cat-tithes", "religion_tithes", parent = "cat-religion")
        assertTrue("Tithes" in shown("expense"))
        ok(categories.setVisibility("cat-religion", false))
        assertTrue("Religion" !in shown("expense") && "Tithes" !in shown("expense"))
        assertEquals(false, db.ledger().category("cat-tithes")!!.visible)
        assertEquals("BR-CAT-006", rule(categories.setVisibility("cat-tithes", true)))
        assertEquals("SetCategoryVisibility", outbox().last().type)
    }

    @Test
    fun `AC-CAT-005-02 kept on history`() = runBlocking {
        default("cat-religion", "religion")
        default("cat-tithes", "religion_tithes", parent = "cat-religion")
        val tithe = expense("cat-tithes")
        ok(categories.setVisibility("cat-religion", false))
        assertEquals("cat-tithes", db.ledger().transaction(tithe)!!.categoryId)
        assertEquals("cat-religion", db.ledger().category(db.ledger().transaction(tithe)!!.categoryId!!)!!.parentId)
    }

    @Test
    fun `AC-CAT-006-01 delete unused`() = runBlocking {
        val tolls = create("Tolls", parent = restaurant)
        ok(categories.delete(tolls))
        assertNull(db.ledger().category(tolls))
        assertEquals("DeleteCategory", outbox().last().type)
    }

    @Test
    fun `AC-CAT-006-02 used by a deleted transaction`() = runBlocking {
        val taxi = create("Taxi", parent = restaurant)
        val expense = expense(taxi)
        later()
        ok(transactions.delete(expense))
        val refused = assertIs<RuleResult.Rejected>(categories.delete(taxi))
        assertEquals("BR-CAT-004" to "in_use", refused.violation.ruleId to refused.violation.detail)
        assertTrue(db.ledger().category(taxi) != null)
    }

    @Test
    fun `AC-CAT-006-03 has subcategories`() = runBlocking {
        val vehicle = create("Vehicle")
        val fuel = create("Fuel", parent = vehicle)
        assertEquals("has_subcategories", assertIs<RuleResult.Rejected>(categories.delete(vehicle)).violation.detail)
        ok(categories.delete(fuel))
        ok(categories.delete(vehicle))
        Unit
    }

    @Test
    fun `AC-CAT-006-04 confirmation`() = runBlocking {
        val tolls = create("Tolls", parent = restaurant)
        assertIs<RuleResult.Ok<*>>(categories.checkDelete(tolls))
        assertTrue(db.ledger().category(tolls) != null)
    }

    @Test
    fun `AC-CAT-007-01 most frequent`() = runBlocking {
        val ids = listOf("Taxi", "Fuel", "Internet", "Pharmacy, drugstore", "Hobbies").associateWith { create(it, parent = restaurant) }
        // 120 days ago: 20 in "Taxi", outside the window.
        deviceNow = today.minusDays(120).atTime(10, 0).atZone(zone).toInstant()
        repeat(20) { expense(ids.getValue("Taxi")) }
        deviceNow = today.minusDays(30).atTime(10, 0).atZone(zone).toInstant()
        repeat(12) { expense(groceries) }
        repeat(8) { expense(ids.getValue("Taxi")) }
        repeat(5) { expense(ids.getValue("Fuel")) }
        repeat(3) { expense(ids.getValue("Internet")) }
        repeat(2) { expense(ids.getValue("Pharmacy, drugstore")) }
        repeat(1) { expense(ids.getValue("Hobbies")) }
        assertEquals(listOf("Groceries", "Taxi", "Fuel", "Internet", "Pharmacy, drugstore"), choices("expense").mostFrequent.map { it.name ?: names[it.defaultKey] })
        // While searching, only the matches.
        assertEquals(emptyList(), choices("expense", "fu").mostFrequent)
    }

    @Test
    fun `AC-CAT-007-02 only matching type`() {
        assertTrue(choices("income").all.all { it.type == "income" })
        assertEquals(listOf("Salary, invoices"), shown("income"))
    }

    @Test
    fun `AC-CAT-007-03 hidden not offered`() = runBlocking {
        default("cat-hobbies", "life_hobbies", visible = false)
        assertEquals(emptyList(), shown("expense", "hobbies"))
    }

    @Test
    fun `AC-CAT-007-04 search by fragments`() {
        create("TV, streaming", parent = restaurant)
        create("Books, audio, subscriptions", parent = restaurant)
        assertEquals(listOf("Books, audio, subscriptions"), shown("expense", "audio, sub"))
        assertEquals(listOf("Books, audio, subscriptions"), shown("expense", "SUB  books"))
        assertEquals(emptyList(), shown("expense", "audio zz"))
    }

    @Test
    fun `AC-CAT-008-01 budget uses expense categories`() {
        assertTrue("Salary, invoices" !in shown("expense"))
    }

    @Test
    fun `AC-CAT-008-02 lottery in both types`() = runBlocking {
        default("cat-life-lottery", "life_lottery")
        default("cat-income-lottery", "income_lottery", type = "income")
        assertEquals(listOf("cat-income-lottery"), choices("income", "lottery").all.map { it.id })
    }

    @Test
    fun `AC-CAT-009-02 works offline`() = runBlocking {
        // DEC-176: a default category is not edited; hiding it works offline and stays on this user's copy.
        ok(categories.setVisibility(groceries, false))
        assertEquals(false, db.ledger().category(groceries)!!.visible)
        assertEquals("SetCategoryVisibility", outbox().last().type)
    }

    @Test
    fun `AC-CPT-004-04 only deleted transactions`() = runBlocking {
        db.counterparties().upsert(CounterpartyEntity("cp-luis", "Luis", "Gómez"))
        val counterparties = CounterpartyUseCases(
            db, Outbox(db.outbox()), clock,
            object : CounterpartyApi {
                override suspend fun link(counterpartyId: String, username: String): LinkAnswer = LinkAnswer.NoConnection
            },
        )
        later()
        val expense = ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 1_000, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH, counterpartyId = "cp-luis")))
        assertEquals("BR-CPT-004", rule(counterparties.delete("cp-luis")))
        later()
        ok(transactions.delete(expense))
        ok(counterparties.delete("cp-luis"))
        assertNull(db.counterparties().counterparty("cp-luis"))
        assertNull(db.ledger().transaction(expense)!!.counterpartyId)
    }
}
