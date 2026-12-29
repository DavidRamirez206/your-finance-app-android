package com.yourfinanceapp.app.ui.components

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The calendar of the app, which every screen that asks for a day opens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class DayDialogTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `BR-PLN-002 a day before the first one allowed cannot be chosen, and one allowed is`() {
        val picked = mutableListOf<LocalDate>()
        compose.setContent { DayDialog(LocalDate.of(2026, 3, 10), { picked += it }, {}, from = LocalDate.of(2026, 3, 10), to = LocalDate.of(2026, 3, 20)) }
        fun day(name: String) = compose.onNode(hasText(name, substring = true))
        day("Monday, March 9, 2026").assertIsNotEnabled()
        day("Saturday, March 21, 2026").assertIsNotEnabled()
        day("Thursday, March 12, 2026").assertIsEnabled().performClick()
        compose.onNodeWithTag("day-save").performClick()
        assertEquals(listOf(LocalDate.of(2026, 3, 12)), picked)
    }
}
