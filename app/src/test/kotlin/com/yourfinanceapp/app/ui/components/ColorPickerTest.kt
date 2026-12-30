package com.yourfinanceapp.app.ui.components

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class ColorPickerTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `DEC-160 dragging in the square keeps the chosen hue and follows the finger`() {
        var color by mutableStateOf("#2e7d32")
        val seen = mutableListOf<String>()
        compose.setContent {
            AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
                ColorPicker(color, { color = it; seen += it }, "Aa")
            }
        }
        compose.onNodeWithTag("color-other").performClick()
        // A blue hue first, then a drag across the square: the color stays blue, never back to the start.
        compose.onNodeWithTag("color-hue").performTouchInput { swipe(Offset(width * 0.6f, centerY), Offset(width * 0.66f, centerY)) }
        val blue = color
        compose.onNodeWithTag("color-square").performTouchInput { swipe(Offset(width * 0.2f, height * 0.2f), Offset(width * 0.9f, height * 0.3f)) }
        assertNotEquals("#2e7d32", color)
        val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(android.graphics.Color.parseColor(color), it) }
        val start = FloatArray(3).also { android.graphics.Color.colorToHSV(android.graphics.Color.parseColor(blue), it) }
        assertEquals(start[0], hsv[0], 3f)
        assertEquals(true, seen.size > 3)
    }

    @Test
    fun `AC-ACC-003-01 AC-ACC-003-02 AC-ACC-003-07 a color is typed by its hexadecimal code or its red, green and blue`() {
        var color by mutableStateOf("#2e7d32")
        compose.setContent { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) { ColorPicker(color, { color = it }, "Aa") } } }
        fun tap(tag: String) { compose.onNodeWithTag(tag).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); compose.waitForIdle() }
        fun write(tag: String, text: String) { compose.onNodeWithTag(tag).performTextReplacement(text); compose.waitForIdle() }
        tap("color-other")
        compose.onNodeWithTag("color-hex").assertTextContains("2E7D32")
        // Pasted with its "#", and in small letters.
        write("color-hex", "#1a73e8")
        assertEquals("#1A73E8", color)
        // An incomplete code changes nothing.
        write("color-hex", "1A73")
        assertEquals("#1A73E8", color)
        write("color-hex", "xyz")
        assertEquals("#1A73E8", color)
        tap("color-as-rgb")
        listOf("26", "115", "232").forEachIndexed { i, value -> compose.onNodeWithTag("color-rgb-$i").assertTextContains(value) }
        write("color-rgb-0", "300")
        assertEquals("#1A73E8", color)
        write("color-rgb-0", "")
        assertEquals("#1A73E8", color)
        write("color-rgb-0", "255")
        write("color-rgb-1", "0")
        assertEquals("#FF00E8", color)
        tap("color-as-hex")
        compose.onNodeWithTag("color-hex").assertTextContains("FF00E8")
        // Chosen in another way, the code follows it.
        compose.runOnIdle { color = "#00943e" }
        compose.onNodeWithTag("color-hex").assertTextContains("00943E")
    }

    @Test
    fun `NFR-A11Y-001 each color of the theme is named for a screen reader and says whether it is the chosen one`() {
        var color by mutableStateOf("#123456")
        compose.setContent { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { ColorPicker(color, { color = it }, "Sample") } }
        val third = com.yourfinanceapp.app.ui.theme.Palettes.of(false)[2].hex
        compose.onNodeWithContentDescription("Color 3").assertIsNotSelected().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        assertEquals(third, color)
        compose.onNodeWithContentDescription("Color 3").assertIsSelected()
        compose.onNodeWithText("Aa").assertDoesNotExist()
    }
}
