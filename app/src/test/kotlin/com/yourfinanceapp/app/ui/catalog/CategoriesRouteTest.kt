package com.yourfinanceapp.app.ui.catalog

import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** The list, the detail and the form of the categories on the real database. */
class CategoriesRouteTest : RouteTest() {
    private val model by lazy { CategoriesViewModel(db, names, categories) }

    private fun stored(name: String, parent: String? = null) =
        runBlocking { ok(categories.create(name, "cat_other_other", "none", "expense", parent, false)).also { db.outbox().deleteAll() } }

    private fun category(id: String): CategoryEntity? = runBlocking { db.ledger().category(id) }
    private fun refused() = waitFor("the refusal") { notices.singleOrNull()?.second == true }

    // ---- list ----

    @Test
    fun `FR-CAT-008 a category opens its detail, and a new one starts with the type being seen`() {
        me(); val pets = stored("Pets")
        show { CategoriesRoute(model) }
        tap("category-$pets")
        tap("categories-income")
        tap("categories-new")
        assertEquals(listOf(Route.CategoryDetail(pets), Route.EditCategory(type = "income")), opened)
    }

    // ---- form ----

    @Test
    fun `FR-CAT-002 a category is created after confirming, and declining keeps what was typed`() {
        me()
        show { EditCategoryRoute(null, null, "expense", model) }
        type("cat-name", "Pets")
        declined("cat-save", "cat-name")
        assertTrue(outbox().isEmpty() && shown("Pets") && backs == 0)
        tap("cat-save")
        tap("confirm-yes")
        waitFor("the form to leave") { backs == 1 }
        assertEquals("CreateCategory", outbox().single().type)
    }

    @Test
    fun `BR-CAT-003 a name already used, or none, is refused before asking`() {
        me(); stored("Pets")
        show { EditCategoryRoute(null, null, "expense", model) }
        type("cat-name", "pets")
        tap("cat-save")
        refused()
        type("cat-name", " ")
        tap("cat-save")
        waitFor("the second refusal") { notices.size == 2 && notices.all { it.second } }
        assertTrue(!exists("confirm-yes") && backs == 0 && outbox().isEmpty())
    }

    @Test
    fun `FR-CAT-004 an own category is renamed after confirming`() {
        me(); val pets = stored("Pets")
        show { EditCategoryRoute(pets, null, null, model) }
        type("cat-name", "Animals")
        tap("cat-nature-want")
        tap("cat-save")
        tap("confirm-yes")
        waitFor("the form to leave") { backs == 1 }
        assertEquals("Animals" to "want", category(pets)!!.let { it.name to it.nature })
    }

    @Test
    fun `BR-SET-001 the category being written and its question are still there when Android restores the app`() {
        me()
        val restore = showRestorable { EditCategoryRoute(null, null, "expense", model) }
        type("cat-name", "Pets")
        tap("cat-save")
        node("confirm-yes")
        restore()
        assertTrue(shown("Pets"))
        tap("confirm-yes")
        waitFor("the form to leave") { backs == 1 }
        assertEquals("CreateCategory", outbox().single().type)
    }

    // ---- detail ----

    @Test
    fun `BR-CAT-006 AC-XCT-002-07 hiding a category at once hides its subcategories, and one of them is not shown alone`() {
        me(); val pets = stored("Pets"); val vet = stored("Vet", pets)
        show { CategoryDetailRoute(pets, model) }
        tap("category-show")
        waitFor("both hidden") { !category(pets)!!.visible }
        assertFalse(exists("confirm-yes"))
        assertFalse(category(vet)!!.visible)
        assertTrue(runBlocking { categories.setVisibility(vet, true) } is RuleResult.Rejected)
        tap("category-$vet")
        tap("category-new-sub")
        tap("category-edit")
        assertEquals(listOf(Route.CategoryDetail(vet), Route.EditCategory(parentId = pets), Route.EditCategory(pets)), opened)
    }

    @Test
    fun `FR-CAT-006 deleted after confirming, the detail leaves once`() {
        me(); val pets = stored("Pets"); stored("Gym")
        show { CategoryDetailRoute(pets, model) }
        tap("category-delete")
        tap("confirm-no")
        assertTrue(category(pets) != null)
        tap("category-delete")
        tap("confirm-yes")
        waitFor("the detail to leave") { backs == 1 }
        // The list changing afterwards does not take out the screen behind it.
        stored("Garden")
        waitFor("the change to arrive") { model.items.value!!.any { it.name == "Garden" } }
        compose.waitForIdle()
        assertEquals(1, backs)
    }

    @Test
    fun `AC-CAT-006-03 one in use or with subcategories is not deleted and it is said before asking`() {
        me(); val pets = stored("Pets"); stored("Vet", pets); val gym = stored("Gym")
        val wallet = account("Wallet", balance = 50_00)
        runBlocking { ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 10_00, accountId = wallet, categoryId = gym, paymentMethod = PaymentMethod.CASH))) }
        for (id in listOf(pets, gym)) assertTrue(runBlocking { categories.checkDelete(id) } is RuleResult.Rejected)
        show { CategoryDetailRoute(gym, model) }
        tap("category-delete")
        refused()
        assertTrue(!exists("confirm-yes") && backs == 0)
    }
}
