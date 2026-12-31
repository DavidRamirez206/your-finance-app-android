package com.yourfinanceapp.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.yourfinanceapp.app.ui.components.FlameLit
import com.yourfinanceapp.app.ui.components.StreakFlame
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StreakFlameTest {
    @get:Rule
    val compose = createComposeRule()

    private fun check(reduceMotion: Boolean, lively: Boolean) {
        var count by mutableIntStateOf(0)
        compose.mainClock.autoAdvance = false
        compose.setContent { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = reduceMotion)) { StreakFlame(count, lively = lively) } }
        for ((value, lit) in listOf(0 to false, 1 to true, 2 to true, 0 to false)) {
            count = value
            compose.waitForIdle()
            // Past the jump and more than one blink.
            compose.mainClock.advanceTimeBy(10_000)
            compose.onNodeWithTag("streak-flame").assert(SemanticsMatcher.expectValue(FlameLit, lit))
                // Read aloud, it would be an English word in any language: who shows the flame says how the streak is.
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        }
    }

    @Test
    fun `DEC-162 the flame is out at 0 and lit above`() = check(reduceMotion = false, lively = true)

    @Test
    fun `DEC-162 at rest in the bar it is the same flame`() = check(reduceMotion = false, lively = false)

    @Test
    fun `DEC-162 with reduce motion it stays still`() = check(reduceMotion = true, lively = true)
}
