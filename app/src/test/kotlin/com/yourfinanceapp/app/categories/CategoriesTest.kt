package com.yourfinanceapp.app.categories

import com.yourfinanceapp.app.core.db.upsertCategory
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.categories.domain.CategoryUseCases
import com.yourfinanceapp.app.categories.domain.ResourceCategoryNames
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.SchemaReset
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.planned.domain.InstallmentSchedules
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.transactions.domain.TransactionUseCases
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Default category names in the app, and editing categories (FR-CAT-001, FR-CAT-004), without a network. */
class CategoriesTest : DatabaseTest() {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val names by lazy { ResourceCategoryNames(context) }
    private val categories by lazy { CategoryUseCases(db, Outbox(db.outbox()), clock, names) }

    /** The default catalog of the database script: key, English name, Spanish name. */
    private fun catalog(): List<Triple<String, String, String>> {
        // The backend checkout next to this repository, or the one YFA_RULES_BUILD names (CI), relative to the repository root.
        val backend = System.getenv("YFA_RULES_BUILD")?.takeIf { it.isNotBlank() }?.let { File(it).takeIf(File::isAbsolute) ?: File("..", it) } ?: File("../../your-finance-app")
        val script = File(backend, "src/backend/src/main/resources/db/data.sql").readText()
        val start = script.indexOf("insert into app.default_category")
        val block = script.substring(start, script.indexOf(";", start))
        val row = Regex("""\('([a-z0-9_]+)', (?:null|'[a-z0-9_]+'), '(?:income|expense)', '[a-z]+', '[a-z0-9_]+', '((?:[^']|'')*)', '((?:[^']|'')*)', \d+\)""")
        return row.findAll(block).map { Triple(it.groupValues[1], it.groupValues[2].replace("''", "'"), it.groupValues[3].replace("''", "'")) }.toList()
    }

    @Test
    fun `ADR-0013 every default category has its name in English and Spanish`() {
        val catalog = catalog()
        assertEquals(85, catalog.size)
        RuntimeEnvironment.setQualifiers("en")
        for ((key, english, _) in catalog) assertEquals(english, names.of(key), key)
        RuntimeEnvironment.setQualifiers("es")
        for ((key, _, spanish) in catalog) assertEquals(spanish, names.of(key), key)
        assertNull(names.of("not_a_default_key"))
    }

    @Test
    fun `AC-CAT-001-02 names follow the language`() = runBlocking {
        val food = CategoryEntity("cat-food", null, "expense", null, "food_drinks", "need", "cat_food_food")
        val own = CategoryEntity("cat-own", null, "expense", "Mercado", null, icon = "cat_food_food")
        RuntimeEnvironment.setQualifiers("es")
        assertEquals("Comida y bebidas", names.nameOf(food))
        // AC-CAT-001-03: an own name stays as written.
        assertEquals("Mercado", names.nameOf(own))
        RuntimeEnvironment.setQualifiers("en")
        assertEquals("Food & drinks", names.nameOf(food))
        assertEquals("Mercado", names.nameOf(own))
    }

    private fun own(id: String, name: String) = runBlocking { db.ledger().upsertCategory(CategoryEntity(id, "cat-transport", "expense", name, null, icon = "cat_transport_taxi")) }

    private fun transportation() = runBlocking {
        db.ledger().upsertCategory(CategoryEntity("cat-transport", null, "expense", null, "transportation", "need", "cat_transport_transport"))
        db.ledger().upsertCategory(CategoryEntity("cat-taxi", "cat-transport", "expense", null, "transportation_taxi", "need", "cat_transport_taxi"))
        db.ledger().upsertCategory(CategoryEntity("cat-public", "cat-transport", "expense", null, "transportation_public_transport", "need", "cat_transport_bus"))
    }

    @Test
    fun `AC-CAT-004-01 rename an own category`() = runBlocking {
        transportation()
        own("cat-rides", "Rides")
        ok(categories.update("cat-rides", "Ride apps", "want", "cat_transport_bus"))
        val saved = db.ledger().category("cat-rides")!!
        assertEquals(listOf("Ride apps", "want", "cat_transport_bus"), listOf(saved.name, saved.nature, saved.icon))
        assertEquals("UpdateCategory", outbox().last().type)
        // AC-CAT-004-02: a default sibling counts by the name shown in the current language.
        assertEquals("BR-CAT-003", rule(categories.update("cat-rides", names.of("transportation_public_transport")!!.uppercase(), "none", "cat_transport_bus")))
        assertEquals("Ride apps", db.ledger().category("cat-rides")!!.name)
    }

    @Test
    fun `AC-CAT-003-06 default names count in both languages`() = runBlocking {
        db.ledger().upsertCategory(CategoryEntity("cat-food", null, "expense", null, "food_drinks", "need", "cat_food_food"))
        db.ledger().upsertCategory(CategoryEntity("cat-groceries", "cat-food", "expense", null, "food_drinks_groceries", "need", "cat_food_groceries"))
        RuntimeEnvironment.setQualifiers("en")
        assertEquals("BR-CAT-003", rule(categories.create("comestibles", "cat_food_groceries", parentId = "cat-food")))
        assertEquals("BR-CAT-003", rule(categories.create("GROCERIES", "cat_food_groceries", parentId = "cat-food")))
        assertTrue(outbox().isEmpty())
        // AC-CAT-003-01: a subcategory takes the type of its category.
        val snacks = ok(categories.create("Snacks", "cat_food_groceries", nature = "want", parentId = "cat-food"))
        assertEquals(listOf("expense", "cat-food", "want"), db.ledger().category(snacks)!!.let { listOf(it.type, it.parentId, it.nature) })
        assertEquals("CreateCategory", outbox().single().type)
        // AC-CAT-003-02: no third level.
        assertEquals("BR-CAT-002", rule(categories.create("Chips", "cat_food_groceries", parentId = snacks)))
        assertEquals("BR-CAT-003", rule(categories.update(snacks, "Comestibles", "want", "cat_food_groceries")))
    }

    @Test
    fun `AC-CAT-004-05 name and nature of a default are fixed`() = runBlocking {
        transportation()
        assertEquals("BR-CAT-009", rule(categories.update("cat-taxi", "Ride apps", "need", "cat_transport_taxi")))
        assertEquals("BR-CAT-009", rule(categories.update("cat-taxi", null, "want", "cat_transport_taxi")))
        // AC-CAT-004-04, DEC-176: not even its icon changes, and a default is never deleted (AC-CAT-006-05).
        assertEquals("BR-CAT-009", rule(categories.update("cat-taxi", null, "need", "cat_transport_bus")))
        assertEquals("BR-CAT-009", rule(categories.delete("cat-taxi")))
        assertTrue(outbox().isEmpty())
    }

    @Test
    fun `AC-ACC-014-10 automatic name follows the language until edited`() = runBlocking {
        RuntimeEnvironment.setQualifiers("en")
        val withNames = TransactionUseCases(db, Outbox(db.outbox()), clock, names)
        val card = visa()
        later()
        val id = ok(
            withNames.record(
                TransactionInput(type = TransactionType.EXPENSE, amountMinor = 120_000_000, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD, installments = 3),
            ),
        )
        val paymentId = PlanIds.payment(PlanIds.forTransaction(id))
        // AC-ACC-014-09: without a note, the catalog name of the category, offline.
        assertEquals("Visa · Restaurant, fast food", db.plans().payment(paymentId)!!.name)
        RuntimeEnvironment.setQualifiers("es")
        InstallmentSchedules(db, names).refreshNames()
        assertEquals("Visa · Restaurante, comida ráp", db.plans().payment(paymentId)!!.name)
        // A name the user edited is no longer automatic and stays.
        db.plans().upsertPayment(db.plans().payment(paymentId)!!.copy(name = "My laptop", nameAuto = false))
        RuntimeEnvironment.setQualifiers("en")
        InstallmentSchedules(db, names).refreshNames()
        ok(withNames.reclassify(id, "Work laptop", restaurant, emptyList()))
        assertEquals("My laptop", db.plans().payment(paymentId)!!.name)
    }

    @Test
    fun `ADR-0011 a debug schema reset says whether changes are lost`() {
        assertTrue(SchemaReset.message(2, 3, 4).contains("4 change(s) that were never uploaded are LOST"))
        assertTrue(SchemaReset.message(2, 3, 0).contains("No change was waiting"))
    }
}
