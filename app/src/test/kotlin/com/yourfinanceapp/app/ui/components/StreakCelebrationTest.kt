package com.yourfinanceapp.app.ui.components

import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.yourfinanceapp.app.streaks.domain.StreakRise
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StreakCelebrationTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `UI-STK-001 a rise fills the screen, cheers, and a touch anywhere closes it`() {
        var cheers = 0
        var closed = false
        compose.setContent { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { StreakCelebration(StreakRise(4, "Luis"), { cheers++ }, { closed = true }) } }
        compose.onNodeWithText("4 day streak with Luis!").assertExists()
        compose.onNodeWithTag("streak-cheer", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("streak-celebration-count", useUnmergedTree = true).assertExists()
        assertEquals(1, cheers)
        compose.onNodeWithTag("streak-celebration").performClick()
        assertEquals(true, closed)
    }

    @Test
    fun `UI-STK-001 with motion the celebration fades out before it closes`() {
        var closed = false
        compose.mainClock.autoAdvance = false
        compose.setContent { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = false)) { StreakCelebration(StreakRise(4), {}, { closed = true }) } }
        compose.mainClock.advanceTimeBy(3_000)
        compose.onNodeWithTag("streak-celebration").performClick()
        compose.mainClock.advanceTimeBy(100)
        assertEquals(false, closed)
        compose.mainClock.advanceTimeBy(600)
        assertEquals(true, closed)
    }

    @Test
    fun `UI-STK-001 seeing the streak again keeps the day's number, without counting up`() {
        compose.mainClock.autoAdvance = false
        compose.setContent { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = false)) { StreakCelebration(StreakRise(3, replay = true), {}, {}) } }
        compose.mainClock.advanceTimeBy(16)
        compose.onNodeWithTag("streak-celebration-count", useUnmergedTree = true).assertTextEquals("3")
    }
}

