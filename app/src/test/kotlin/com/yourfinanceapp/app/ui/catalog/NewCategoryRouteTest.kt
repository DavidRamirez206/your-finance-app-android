package com.yourfinanceapp.app.ui.catalog

import androidx.compose.ui.test.assertTextContains
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.ui.planned.EditPlannedRoute
import com.yourfinanceapp.app.ui.planning.EditBudgetRoute
import com.yourfinanceapp.app.ui.transactions.NewTransactionRoute
import com.yourfinanceapp.rules.ledger.PaymentMethod
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** A category that is missing, created where it is chosen (FR-CAT-007, DEC-232). */
class NewCategoryRouteTest : RouteTest() {
    private fun category(name: String): CategoryEntity = runBlocking { db.ledger().categories().single { it.name == name } }

    @Test
    fun `AC-CAT-007-05 what an income is from is written while recording it, and the form stays as it was`() {
        me()
        val cash = account("Wallet", balance = 0)
        show { NewTransactionRoute(cash, "income") }
        "250000".forEach { tap("key-$it") }
        tap("choose-category")
        type("category-search", "Tutoring")
        waitFor("nothing found") { shown("No results") }
        tap("category-new")
        // The name already written is not typed again, and the nature, only for spending, is not asked.
        node("cat-name").assertTextContains("Tutoring", substring = true)
        assertFalse(exists("cat-nature-must"))
        tap("cat-serves-both")
        node("cat-nature-must")
        tap("cat-save")
        confirm(Action.CATEGORY_CREATED.done)
        val created = category("Tutoring")
        assertEquals("income" to true, created.type to created.bothTypes)
        waitFor("the category in the form") { !exists("category-picker") && shown("Tutoring") }
        tap("method-${PaymentMethod.CASH.code}")
        tap("save-transaction")
        confirm(Action.TRANSACTION_RECORDED.done)
        assertEquals(25_000_000L, balance(cash))
        val recorded = runBlocking { db.ledger().transaction(db.ledger().latestEntry(cash)!!.transactionId)!! }
        assertEquals("income" to created.id, recorded.type to recorded.categoryId)
    }

    @Test
    fun `BR-CAT-003 a name already taken is told and what was typed stays`() {
        me()
        val cash = account("Wallet", balance = 1_000_000)
        runBlocking { ok(categories.create("Side job", "cat_other_other", type = "expense")) }
        show { NewTransactionRoute(cash) }
        tap("choose-category")
        tap("category-new")
        type("cat-name", "SIDE JOB")
        tap("cat-save")
        told(R.string.msg_c_category_name_taken)
        node("cat-name").assertTextContains("SIDE JOB", substring = true)
        type("cat-name", "Repairs")
        tap("cat-save")
        // Declining the question creates nothing and keeps the sheet.
        tap("confirm-no")
        node("cat-name").assertTextContains("Repairs", substring = true)
        assertEquals(0, runBlocking { db.ledger().categories().count { it.name == "Repairs" } })
    }

    @Test
    fun `FR-CAT-003 inside a category, a subcategory of it is created`() {
        me()
        val cash = account("Wallet", balance = 1_000_000)
        val job = runBlocking { ok(categories.create("Side job", "cat_other_other", type = "expense")).also { ok(categories.create("Tips", "cat_other_other", parentId = it)) } }
        show { NewTransactionRoute(cash) }
        tap("choose-category")
        reach("category-list", "pick-$job")
        tap("pick-$job")
        tap("category-new")
        type("cat-name", "Tools")
        tap("cat-save")
        confirm(Action.CATEGORY_CREATED.done)
        assertEquals(job, category("Tools").parentId)
        waitFor("the subcategory in the form") { shown("Side job › Tools") }
    }

    @Test
    fun `AC-CAT-007-05 a budget takes the category created from its list`() {
        me()
        currencies("COP" to "4000")
        show { EditBudgetRoute(null) }
        type("bud-name", "Street food")
        amount("bud-amount", "100000")
        tap("bud-categories")
        tap("category-new")
        type("cat-name", "Empanadas")
        tap("cat-save")
        confirm(Action.CATEGORY_CREATED.done)
        val created = category("Empanadas")
        waitFor("the category among the chosen ones") { shown("Empanadas", substring = true) }
        // The list stays open to choose more; it is closed by the user.
        assertEquals(true, exists("category-picker"))
        assertEquals("expense" to false, created.type to created.bothTypes)
    }

    @Test
    fun `AC-CAT-007-05 a planned payment takes the category created from its list`() {
        me()
        account("Wallet", balance = 1_000_000)
        show { EditPlannedRoute(null) }
        type("pln-name", "Class")
        tap("pln-category")
        tap("category-new")
        type("cat-name", "Tutoring")
        tap("cat-save")
        confirm(Action.CATEGORY_CREATED.done)
        waitFor("the category in the form") { !exists("category-picker") && shown("Tutoring", substring = true) }
        node("pln-name").assertTextContains("Class", substring = true)
    }
}
