package com.yourfinanceapp.app.ui.catalog

import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.TagEntity
import com.yourfinanceapp.app.ui.settings.SettingsScreen
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class CatalogScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val food = CategoryItem("c1", null, "expense", "Food & drinks", "need", "cat_food_food_drinks", true, isDefault = true)
    private val bar = CategoryItem("c2", "c1", "expense", "Bar, café", "want", "cat_food_bar", false, isDefault = true)
    private val salary = CategoryItem("c3", null, "income", "Salary", "none", "cat_income_salary", true, isDefault = false)
    private val calls = mutableListOf<String>()

    private fun content(language: String = "en", body: @androidx.compose.runtime.Composable () -> Unit) = compose.setContent {
        Localized(language) { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { body() } }
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag, useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    @Test
    fun `FR-CAT-008 the list shows one type at a time, subcategories under their category, hidden ones marked`() {
        content { CategoriesScreen(listOf(food, bar, salary), onOpen = { calls += "open $it" }, onNew = { calls += "new $it" }) }
        compose.onNodeWithTag("category-c1").assertExists()
        compose.onNodeWithTag("category-hidden-c2", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("category-c3").assertDoesNotExist()
        tap("categories-income")
        compose.onNodeWithTag("category-c3").assertExists()
        tap("category-c3")
        tap("categories-new")
        assertEquals(listOf("open c3", "new income"), calls)
    }

    @Test
    fun `BR-XCT-012 the category search finds by any fragment`() {
        content { CategoriesScreen(listOf(food, bar, salary), onOpen = {}, onNew = {}) }
        compose.onNodeWithTag("categories-search").performTextInput("cafe")
        compose.onNodeWithTag("category-c2").assertExists()
        compose.onNodeWithTag("category-c1").assertDoesNotExist()
    }

    @Test
    fun `UI-CAT-002 the detail shows nature, the show switch and the subcategories`() {
        val visible = mutableListOf<Boolean>()
        content {
            CategoryDetailScreen(food, listOf(bar), CategoryDetailActions(onEdit = { calls += "edit" }, onVisible = { visible += it }, onOpen = { calls += "open $it" },
                onNewSubcategory = { calls += "sub" }, onDelete = { calls += "delete" }))
        }
        compose.onNodeWithText("Expense · Need").assertExists()
        tap("category-show")
        tap("category-c2")
        tap("category-new-sub")
        // DEC-176: a default category is neither edited nor deleted.
        compose.onNodeWithTag("category-edit").assertDoesNotExist()
        compose.onNodeWithTag("category-delete").assertDoesNotExist()
        assertEquals(listOf(false), visible)
        assertEquals(listOf("open c2", "sub"), calls)
    }

    @Test
    fun `DEC-176 an own category is edited and deleted from its detail`() {
        content {
            CategoryDetailScreen(food.copy(id = "c9", isDefault = false), emptyList(), CategoryDetailActions(onEdit = { calls += "edit" }, onVisible = {}, onOpen = {},
                onNewSubcategory = {}, onDelete = { calls += "delete" }))
        }
        tap("category-edit")
        tap("category-delete")
        assertEquals(listOf("edit", "delete"), calls)
    }

    @Test
    fun `BR-CAT-007 a default category keeps its name and nature, and its icon is chosen by theme`() {
        val form = CategoryForm.of(food)
        content { EditCategoryScreen(form, null, onSave = { calls += "save" }) }
        compose.onNodeWithTag("cat-name").assertDoesNotExist()
        tap("cat-nature-want")
        assertEquals("need", form.nature)
        assertNull(form.nameOrNull())
        tap("cat-icon")
        // NFR-A11Y-001: a screen reader tells one icon from another.
        compose.onNodeWithContentDescription("Food, icon 1").assertExists()
        compose.onNodeWithTag("icon-grid").performScrollToNode(hasTestTag("icon-cat_travel_beach"))
        tap("icon-cat_travel_beach")
        assertEquals("cat_travel_beach", form.icon)
        tap("cat-save")
        assertEquals(listOf("save"), calls)
    }

    @Test
    fun `FR-CAT-002 a new category takes a name and a nature`() {
        val form = CategoryForm(type = "income")
        content { EditCategoryScreen(form, null, onSave = {}) }
        compose.onNodeWithTag("cat-name").performTextInput("Tips")
        tap("cat-nature-must")
        assertEquals("Tips", form.nameOrNull())
        assertEquals("must", form.nature)
    }

    @Test
    fun `AC-CAT-002-05 a category serves for expense, for income or for both`() {
        val form = CategoryForm(type = "expense")
        content { EditCategoryScreen(form, null, onSave = {}) }
        assertEquals("expense" to false, form.type to form.both)
        tap("cat-serves-both")
        assertEquals("expense" to true, form.type to form.both)
        compose.onNodeWithTag("cat-serves-both").assertIsSelected()
        compose.onNodeWithTag("cat-serves-expense").assertIsNotSelected()
        tap("cat-serves-income")
        assertEquals("income" to false, form.type to form.both)
        compose.onNodeWithTag("cat-serves-income").assertIsSelected()
    }

    @Test
    fun `BR-CAT-011 one for both is in the two lists, and its subcategories say they follow it`() {
        val job = CategoryItem("c5", null, "expense", "Side job", "need", "cat_other_other", true, isDefault = false, both = true)
        content {
            CategoriesScreen(listOf(food, salary, job, job.copy(id = "c6", parentId = "c5", name = "Tips")), onOpen = {}, onNew = {})
        }
        for (tab in listOf("categories-expense", "categories-income")) {
            tap(tab)
            compose.onNodeWithTag("category-c5").assertExists()
            compose.onNodeWithTag("category-c6").assertExists()
        }
        compose.onNodeWithTag("category-c1").assertDoesNotExist()
        compose.onNodeWithText("Expense and income · Need").assertExists()
    }

    @Test
    fun `FR-CAT-003 a subcategory shows what its category serves for and cannot change it`() {
        val form = CategoryForm(parentId = "c5", type = "expense", both = true)
        content { EditCategoryScreen(form, "Side job", onSave = {}) }
        compose.onNodeWithText("Expense and income · In Side job").assertExists()
        compose.onNodeWithTag("cat-serves-income").assertDoesNotExist()
    }

    @Test
    fun `FR-TAG-001 the tags list creates and opens a tag with its color`() {
        val drafts = mutableListOf<TagDraft>()
        content { TagsScreen(listOf(TagEntity("g1", "Trip", "trip", "#e91e63")), "", {}, onEdit = { drafts += it }) }
        tap("tag-g1")
        tap("tags-new")
        assertEquals(listOf(TagDraft("g1", "Trip", "#e91e63"), TagDraft(null, "", "#1565c0")), drafts)
    }

    @Test
    fun `FR-TAG-003 the tag sheet returns the typed name and the chosen color`() {
        var saved: TagDraft? = null
        var deleted = false
        content { TagSheet(TagDraft("g1", "Trip", "#e91e63"), onSave = { saved = it }, onDelete = { deleted = true }, onDismiss = {}) }
        compose.onNodeWithTag("tag-name").performTextInput("Road ")
        tap("tag-sheet-save")
        assertTrue(saved!!.name.contains("Road") && saved!!.name.contains("Trip"))
        assertEquals("#e91e63", saved!!.color)
        tap("tag-sheet-delete")
        assertTrue(deleted)
    }

    @Test
    fun `AC-XCT-002-01 declining the confirmation creates no tag and keeps the form`() {
        val saved = mutableListOf<TagDraft>()
        content { TagEditor(TagDraft(null, "", "#1565c0"), check = { _, ok -> ok() }, save = { saved += it }, onDelete = null, onClose = {}) }
        compose.onNodeWithTag("tag-name").performTextInput("Trip")
        tap("tag-sheet-save")
        tap("confirm-no")
        assertTrue(saved.isEmpty())
        compose.onNodeWithTag("tag-name").assertTextContains("Trip")
        tap("tag-sheet-save")
        tap("confirm-yes")
        assertEquals(listOf("Trip"), saved.map { it.name })
    }

    @Test
    fun `FR-CPT-001 people are listed by full name and a new one takes first and last name`() {
        val drafts = mutableListOf<PersonDraft>()
        content { PeopleScreen(listOf(CounterpartyEntity("p1", "Ana", "Gómez", linkedUsername = "ana")), "", {}, onEdit = { drafts += it }) }
        compose.onNodeWithText("Ana Gómez").assertExists()
        compose.onNodeWithText("@ana").assertExists()
        tap("people-new")
        assertEquals(listOf(PersonDraft(null, "", "")), drafts)
    }

    @Test
    fun `AC-CPT-001-05 a company is asked only for its name, and who is a friend is a person`() {
        var saved: PersonDraft? = null
        content { PersonSheet(PersonDraft(null, "", ""), onSave = { saved = it }, onDelete = null, onDismiss = {}) }
        tap("person-kind-company")
        compose.onNodeWithTag("person-last").assertDoesNotExist()
        compose.onNodeWithTag("person-first").performTextInput("Netflix")
        tap("person-sheet-save")
        assertEquals(PersonDraft(null, "Netflix", "", com.yourfinanceapp.rules.counterparty.CounterpartyKind.COMPANY), saved)
    }

    @Test
    fun `FR-CPT-003 the person sheet returns both names`() {
        var saved: PersonDraft? = null
        content { PersonSheet(PersonDraft(null, "", ""), onSave = { saved = it }, onDelete = null, onDismiss = {}) }
        compose.onNodeWithTag("person-first").performTextInput("Luis")
        compose.onNodeWithTag("person-last").performTextInput("Pérez")
        compose.onNodeWithTag("person-sheet-delete").assertDoesNotExist()
        tap("person-sheet-save")
        assertEquals(PersonDraft(null, "Luis", "Pérez"), saved)
    }

    @Test
    fun `UI-SET-001 the general settings open accounts, categories, tags and people in the app language`() {
        val opened = mutableListOf<Route>()
        content("es") { SettingsScreen(onOpen = { opened += it }) }
        compose.onNodeWithText("Categorías").assertExists()
        tap("settings-categories")
        tap("settings-tags")
        tap("settings-people")
        tap("settings-accounts")
        assertEquals(listOf(Route.Categories, Route.Tags, Route.People, Route.Accounts), opened)
    }
}
