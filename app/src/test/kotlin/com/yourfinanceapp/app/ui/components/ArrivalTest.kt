package com.yourfinanceapp.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The figures that rise to their places when the app opens (DEC-322). */
@RunWith(RobolectricTestRunner::class)
class ArrivalTest {
    @get:Rule
    val compose = createComposeRule()

    private val arrival = Arrival()
    private var inSight by mutableStateOf(false)
    private var there by mutableStateOf(true)
    private var late by mutableStateOf(false)

    private fun show(still: Boolean = false) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = still)) {
                CompositionLocalProvider(LocalArrival provides arrival) {
                    if (inSight) LaunchedEffect(Unit) { arrival.begin() }
                    Column {
                        if (there) {
                            AmountText(FIRST, hidden = false)
                            AmountText(SECOND, hidden = false)
                        }
                        if (late) AmountText(LATE, hidden = false)
                    }
                }
            }
        }
        after(0)
    }

    private fun after(ms: Long) {
        compose.waitForIdle()
        if (ms == 0L) compose.mainClock.advanceTimeByFrame() else compose.mainClock.advanceTimeBy(ms)
    }

    private fun top(text: String) = compose.onNodeWithText(text).getUnclippedBoundsInRoot().top

    @Test
    fun `DEC-322 the figures wait below until they can be seen, and rise one after the other`() {
        show()
        val from = top(FIRST) to top(SECOND)
        after(2_000)
        assertEquals("nothing moves behind the icon the phone opens the app with", from, top(FIRST) to top(SECOND))
        inSight = true
        after(60)
        after(60)
        assertTrue("the first one is on its way", top(FIRST) < from.first)
        assertTrue("and it is ahead", from.first - top(FIRST) > from.second - top(SECOND))
        assertFalse(arrival.over)
        after(1_500)
        assertTrue(arrival.over)
        assertEquals(0f, top(FIRST).value, 0.5f)
        assertTrue(top(SECOND) < from.second - 10.dp)
    }

    @Test
    fun `DEC-322 a figure on its way is seen only in its own line, never over the one below`() {
        show()
        val line = compose.onNodeWithText(FIRST).getUnclippedBoundsInRoot().let { it.bottom - it.top }
        compose.onNodeWithText(FIRST).assertIsNotDisplayed()
        inSight = true
        after(60)
        after(60)
        val seen = compose.onNodeWithText(FIRST).getBoundsInRoot()
        assertTrue("some of it is out by now", seen.bottom > seen.top)
        assertTrue("and nothing of it below its line, which ends at $line: ${seen.bottom}", seen.bottom <= line + 0.5.dp)
    }

    @Test
    fun `DEC-322 the arrival ends with its last figure, not later`() {
        show()
        inSight = true
        after(0)
        after(400)
        assertFalse(arrival.over)
        after(350)
        assertTrue("two figures take less than a whole screen of them", arrival.over)
    }

    @Test
    fun `DEC-322 coming back to the screen, or to a figure further down, it is just there`() {
        show()
        inSight = true
        after(100)
        after(1_500)
        val place = top(SECOND)
        there = false
        after(100)
        there = true
        late = true
        after(0)
        assertEquals(0f, top(FIRST).value, 0.5f)
        assertEquals(place, top(SECOND))
        val further = top(LATE)
        after(1_000)
        assertEquals(further, top(LATE))
    }

    @Test
    fun `DEC-322 leaving halfway ends it`() {
        show()
        inSight = true
        after(100)
        assertFalse(arrival.over)
        inSight = false
        after(100)
        assertTrue(arrival.over)
    }

    @Test
    fun `ADR-0033 with the animations removed every figure is in its place from the start`() {
        show(still = true)
        assertEquals(0f, top(FIRST).value, 0.5f)
        val second = top(SECOND)
        inSight = true
        after(1_500)
        assertEquals(second, top(SECOND))
    }

    private companion object {
        const val FIRST = "100 COP"
        const val SECOND = "200 COP"
        const val LATE = "300 COP"
    }
}
