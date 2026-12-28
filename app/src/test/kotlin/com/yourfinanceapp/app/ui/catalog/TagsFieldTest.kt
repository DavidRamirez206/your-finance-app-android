package com.yourfinanceapp.app.ui.catalog

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.yourfinanceapp.app.support.PlayedTags
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.app.ui.transactions.NamedOption
import com.yourfinanceapp.rules.money.NumberFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** UI-TAG-001: the tags of a transaction, a planned payment, a budget or a reclassified transaction. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class TagsFieldTest {
    @get:Rule
    val compose = createComposeRule()

    private val all = listOf(NamedOption("t1", "Trip", "#e91e63"), NamedOption("t2", "Work"), NamedOption("t3", "Kids"), NamedOption("t4", "Home"))
    private val chosen = mutableStateListOf<String>()
    private val tags = PlayedTags(refused = setOf("Trip"))

    private fun show(options: List<NamedOption> = all, max: Int? = 3, empty: String? = null) = compose.setContent {
        Localized("en") {
            CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.DOT_COMMA, false, "COP", "en")) {
                AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
                    Column { TagsField("Tags", options, chosen, { chosen.clear(); chosen.addAll(it) }, tags, max = max, empty = empty) }
                }
            }
        }
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag, useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun write(name: String) = compose.onNodeWithTag("tag-name", useUnmergedTree = true).performTextInput(name)

    @Test
    fun `BR-TRX-006 the list adds and takes out tags, and offers no more after the third`() {
        show()
        tap("add-tag")
        tap("tags-t1")
        tap("tags-t2")
        tap("tags-t2")
        tap("tags-t3")
        tap("tags-t4")
        assertEquals(listOf("t1", "t3", "t4"), chosen.toList())
        tap("tags-t2")
        assertEquals(listOf("t1", "t3", "t4"), chosen.toList())
        compose.onNodeWithTag("add-tag").assertDoesNotExist()
    }

    @Test
    fun `UI-TAG-001 the x asks before taking a tag out`() {
        chosen.addAll(listOf("t1", "t2"))
        show()
        tap("remove-tag-t1")
        tap("confirm-no")
        assertEquals(listOf("t1", "t2"), chosen.toList())
        tap("remove-tag-t1")
        tap("confirm-yes")
        assertEquals(listOf("t2"), chosen.toList())
    }

    @Test
    fun `UI-TAG-001 without any tag, adding one goes straight to creating it`() {
        show(options = emptyList(), empty = "All")
        compose.onNodeWithText("All").assertExists()
        tap("add-tag")
        write("Trip to the coast")
        tap("tag-sheet-save")
        tap("confirm-yes")
        assertEquals(TagDraft(null, "Trip to the coast", NEW_TAG_COLOR), tags.created.single())
        assertEquals(listOf("new-1"), chosen.toList())
        compose.onNodeWithTag("tag-sheet").assertDoesNotExist()
    }

    @Test
    fun `AC-XCT-002-01 declining, or a name that is not accepted, creates no tag and keeps what was typed`() {
        show()
        tap("add-tag")
        tap("tags-new")
        write("Trip")
        tap("tag-sheet-save")
        compose.onNodeWithTag("confirm-yes").assertDoesNotExist()
        write("s ")
        tap("tag-sheet-save")
        tap("confirm-no")
        assertTrue(tags.created.isEmpty())
        assertTrue(chosen.isEmpty())
        compose.onNodeWithTag("tag-sheet").assertExists()
    }

    @Test
    fun `FR-BUD-004 a budget takes as many tags as the user wants`() {
        chosen.addAll(listOf("t1", "t2", "t3"))
        show(max = null)
        tap("add-tag")
        tap("tags-t4")
        assertEquals(listOf("t1", "t2", "t3", "t4"), chosen.toList())
    }
}
