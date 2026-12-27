package com.yourfinanceapp.app.ui.components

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
}
