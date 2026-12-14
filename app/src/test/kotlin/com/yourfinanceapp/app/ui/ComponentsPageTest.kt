package com.yourfinanceapp.app.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.yourfinanceapp.app.ComponentsPage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The components page draws in the four combinations of theme and mode, with "White text" (DEC-160). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h4000dp-xxhdpi")
class ComponentsPageTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `DEC-160 DEC-161 the components page draws in every theme and mode`() {
        compose.setContent { ComponentsPage() }
        compose.onNodeWithTag("swatch-red").assertExists()
        compose.onNodeWithTag("mode-dark").performClick()
        compose.onNodeWithTag("toggle-Feminine theme").performClick()
        compose.onNodeWithTag("swatch-raspberry").assertExists()
        compose.onNodeWithTag("icons-lilac_heaven").performClick()
        compose.onNodeWithTag("mode-light").performClick()
        compose.onNodeWithTag("icons-lilac_heaven").assertDoesNotExist()
        compose.onNodeWithTag("toggle-White text").performClick()
        compose.onNodeWithTag("swatch-coral").assertExists()
    }
}
