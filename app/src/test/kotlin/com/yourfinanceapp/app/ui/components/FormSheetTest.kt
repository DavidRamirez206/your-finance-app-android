package com.yourfinanceapp.app.ui.components

import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FormSheetTest {
    @get:Rule val compose = createComposeRule()

    private fun open(dirty: Boolean, onDismiss: () -> Unit) = compose.setContent {
        AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { FormSheet(onDismiss, dirty) { Text("Sheet body") } }
    }

    @Test
    fun `DEC-192 a sheet with something typed asks before closing when dragged down`() {
        var closed = 0
        open(dirty = true) { closed++ }
        compose.onNodeWithText("Sheet body").assertExists()
        compose.onNodeWithText("Sheet body").performTouchInput { swipeDown(startY = top, endY = top + 2000f, durationMillis = 300) }
        compose.waitForIdle()
        compose.onNodeWithText("Discard unsaved changes?").assertExists()
        assertEquals(0, closed)
        compose.onNodeWithText("Discard").performClick()
        compose.waitForIdle()
        assertEquals(1, closed)
    }

    @Test
    fun `DEC-192 a sheet with nothing typed closes when dragged down without asking`() {
        var closed = 0
        open(dirty = false) { closed++ }
        compose.onNodeWithText("Sheet body").performTouchInput { swipeDown(startY = top, endY = top + 2000f, durationMillis = 300) }
        compose.waitForIdle()
        compose.onNodeWithText("Discard unsaved changes?").assertDoesNotExist()
        assertEquals(1, closed)
    }
}
