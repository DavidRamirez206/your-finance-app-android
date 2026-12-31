package com.yourfinanceapp.app.ui.components

import android.provider.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.support.typeTime
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import java.time.LocalTime
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** BR-NOT-005: a time to the minute, chosen as in an alarm. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class TimeDialogTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    /** How large the phone writes. */
    private var letters = 1f

    private fun open(language: String = "en", initial: LocalTime = LocalTime.of(20, 0), other: Boolean = false) = compose.setContent {
        Localized(language) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, letters)) {
                AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
                    TimeDialog(timeLabel(initial), initial, { calls += it.toString() }, { calls += "closed" }, if (other) stringResource(R.string.pln_remind_general) to { calls += "general" } else null)
                }
            }
        }
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag, useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    @Test
    fun `BR-NOT-005 it opens on the time it has, and any minute can be typed`() {
        open()
        compose.onNodeWithTag("time-dial", useUnmergedTree = true).assertExists()
        tap("time-save")
        compose.typeTime("9", "47")
        compose.onNodeWithTag("time-dial", useUnmergedTree = true).assertDoesNotExist()
        tap("time-save")
        tap("time-cancel")
        assertEquals(listOf("20:00", "21:47", "closed"), calls)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `BR-NOT-005 back on the dial it starts by the hour, where its hand is`() {
        open()
        tap("time-mode")
        touchAndType(1, "15")
        tap("time-mode")
        compose.onNodeWithContentDescription("Select hour", substring = true).assertIsSelected()
        tap("time-save")
        assertEquals(listOf("20:15"), calls)
    }

    @Test
    fun `NFR-A11Y-001 the button that changes between the dial and the keyboard says what it does`() {
        open("es")
        val button = compose.onNodeWithTag("time-mode", useUnmergedTree = true)
        button.assertContentDescriptionEquals("Escribir la hora").performTouchInput { click() }
        compose.onNodeWithTag("time-input", useUnmergedTree = true).assertExists()
        button.assertContentDescriptionEquals("Elegirla en el reloj").performTouchInput { click() }
        compose.onNodeWithTag("time-dial", useUnmergedTree = true).assertExists()
        button.assertContentDescriptionEquals("Escribir la hora")
    }

    /** Touches the hour (0) or the minutes (1) near its end, where a finger would, and types [digits] one by one. */
    private fun touchAndType(field: Int, digits: String) {
        fun typed() = compose.onAllNodes(hasSetTextAction() and hasAnyAncestor(hasTestTag("time-input")), useUnmergedTree = true)[field]
        // The one that is not being typed is a number to touch; its field is not on the screen yet.
        val number = compose.onAllNodesWithContentDescription(listOf("Select hour", "Select minutes")[field], substring = true)
        val seen = if (number.fetchSemanticsNodes().isNotEmpty()) number[0] else typed()
        seen.assertIsDisplayed().performTouchInput { click(percentOffset(0.8f, 0.5f)) }
        compose.waitForIdle()
        digits.forEach { typed().performTextInput(it.toString()); compose.waitForIdle() }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `BR-NOT-005 what is typed after touching the hour or the minutes replaces what they had`() {
        open()
        tap("time-mode")
        touchAndType(1, "15")
        tap("time-save")
        // Again over what was just typed.
        touchAndType(1, "38")
        touchAndType(0, "9")
        tap("time-save")
        touchAndType(0, "11")
        touchAndType(1, "05")
        tap("time-save")
        assertEquals(listOf("20:15", "21:38", "23:05"), calls)
    }

    @Test
    fun `BR-NOT-005 on a phone with a 24 hour clock it goes from 0 to 23`() {
        Settings.System.putString(ApplicationProvider.getApplicationContext<android.app.Application>().contentResolver, Settings.System.TIME_12_24, "24")
        open()
        compose.onNodeWithText("20:00").assertExists()
        compose.typeTime("23", "5")
        tap("time-save")
        assertEquals(listOf("23:05"), calls)
    }

    @Test
    fun `DEC-311 a second answer, such as the general time, is offered when there is one, in the language of the app`() {
        open("es", LocalTime.of(9, 5), other = true)
        // Spanish joins "a. m." with a space that does not break the line.
        compose.onNodeWithText("9:05 a.\u00A0m.").assertExists()
        compose.onNodeWithText("Guardar").assertExists()
        tap("time-other")
        assertEquals(listOf("general"), calls)
    }

    /** Every answer is whole on the screen, whichever way the time is given. */
    private fun answersSeen(vararg answers: String) = answers.forEach { compose.onNodeWithTag(it, useUnmergedTree = true).assertIsDisplayed().assertWidthIsAtLeast(48.dp) }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h600dp")
    fun `BR-NOT-005 no answer is left out on a small phone, on the dial nor typing, nor with large letters`() {
        letters = 1.5f
        open("es", LocalTime.of(15, 45), other = true)
        compose.onNodeWithTag("time-dial", useUnmergedTree = true).assertIsDisplayed()
        answersSeen("time-other", "time-cancel", "time-save")
        tap("time-mode")
        compose.onNodeWithTag("time-input", useUnmergedTree = true).assertIsDisplayed()
        answersSeen("time-other", "time-cancel", "time-save")
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w411dp-h380dp")
    fun `BR-NOT-005 in half a screen the time is typed, so it can be saved`() {
        open("es", LocalTime.of(15, 45), other = true)
        compose.onNodeWithTag("time-dial", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("time-mode", useUnmergedTree = true).assertDoesNotExist()
        answersSeen("time-other", "time-cancel", "time-save")
        tap("time-save")
        assertEquals(listOf("15:45"), calls)
    }
}
