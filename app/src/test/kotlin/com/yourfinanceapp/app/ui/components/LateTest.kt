package com.yourfinanceapp.app.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LateTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `DEC-322 what comes soon is never told to be on its way, and each thing awaited has its own wait`() {
        compose.mainClock.autoAdvance = false
        var section by mutableStateOf("balance")
        var told = false
        compose.setContent { told = late(section) }
        after(LATE_MS - 50)
        assertFalse(told)
        after(100)
        assertTrue(told)
        section = "spending"
        after(LATE_MS - 50)
        assertFalse(told)
        after(100)
        assertTrue(told)
    }

    private fun after(ms: Long) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }
}
