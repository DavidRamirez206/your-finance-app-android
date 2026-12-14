package com.yourfinanceapp.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.yourfinanceapp.app.ui.components.StreakBadge
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StreakFlameTest {
    @get:Rule
    val compose = createComposeRule()

    private fun state(value: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, value)

    private fun check(reduceMotion: Boolean) {
        var count by mutableIntStateOf(0)
        var rises = 0
        compose.setContent {
            AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = reduceMotion)) { StreakBadge(count, onRise = { rises++ }) }
        }
        compose.onNodeWithTag("streak-flame", useUnmergedTree = true).assert(state("out"))
        count = 1
        compose.waitForIdle()
        compose.onNodeWithTag("streak-flame", useUnmergedTree = true).assert(state("lit"))
        count = 2
        compose.waitForIdle()
        count = 0
        compose.waitForIdle()
        compose.onNodeWithTag("streak-flame", useUnmergedTree = true).assert(state("out"))
        assertEquals(2, rises)
    }

    @Test
    fun `DEC-162 the flame is out at 0, lit above, and each rise is announced`() = check(reduceMotion = false)

    @Test
    fun `DEC-162 with reduce motion the rise is still announced`() = check(reduceMotion = true)
}
