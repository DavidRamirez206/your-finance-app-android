package com.yourfinanceapp.app.ui.warranties

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.app.warranties.domain.WarrantyRow
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WarrantiesScreenTest {
    @get:Rule val compose = createComposeRule()

    private fun show(rows: List<WarrantyRow>, onOpen: (String) -> Unit = {}) = compose.setContent {
        AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { WarrantiesScreen(rows, onOpen) }
    }

    @Test
    fun `FR-WAR-002 FR-WAR-005 each warranty shows its product, store, state and days left, and opens its expense`() {
        val opened = mutableListOf<String>()
        show(listOf(
            WarrantyRow("t1", "Phone", "Store", LocalDate.of(2027, 6, 1), 170, true),
            WarrantyRow("t2", null, null, LocalDate.of(2026, 1, 1), -300, false),
        )) { opened += it }
        compose.onNodeWithText("Phone").assertExists()
        compose.onNodeWithText("Store").assertExists()
        compose.onNodeWithText("170 days left").assertExists()
        compose.onNodeWithText("Active").assertExists()
        compose.onNodeWithText("Expired").assertExists()
        compose.onNodeWithText("Unnamed product").assertExists()
        compose.onNodeWithTag("warranty-t1").performClick()
        assertEquals(listOf("t1"), opened)
    }

    @Test
    fun `FR-WAR-002 without warranties the screen says how one appears`() {
        show(emptyList())
        compose.onNodeWithText("No warranties").assertExists()
    }

    @Test
    fun `FR-WAR-002 the day it ends it is still active and says so`() {
        show(listOf(WarrantyRow("t1", "Phone", null, LocalDate.of(2026, 12, 14), 0, true)))
        compose.onNodeWithText("Active").assertExists()
        compose.onNodeWithText("Last day").assertExists()
    }
}
