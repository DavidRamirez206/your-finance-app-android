package com.yourfinanceapp.app.core

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** What the app does beside its screens waits for the first one, and never for good. */
@OptIn(ExperimentalCoroutinesApi::class)
class OpeningTest {
    private val opening = Opening(screenMs = 1_000, limitMs = 5_000)
    private var others = false

    private fun TestScope.waits() {
        launch { opening.over(); others = true }
        runCurrent()
    }

    @Test
    fun `NFR-PERF-001 the rest waits until the first screen is whole`() = runTest {
        opening.begin()
        waits()
        advanceTimeBy(4_000)
        assertFalse(others)
        opening.end()
        runCurrent()
        assertTrue(others)
    }

    @Test
    fun `NFR-PERF-001 without a screen on its way there is nothing to wait for`() = runTest {
        opening.over()
        assertEquals(1_000, currentTime)
    }

    @Test
    fun `NFR-PERF-001 a first screen that takes too long keeps nobody waiting`() = runTest {
        waits()
        advanceTimeBy(900)
        opening.begin()
        advanceTimeBy(4_900)
        assertFalse(others)
        advanceTimeBy(200)
        assertTrue(others)
    }

    @Test
    fun `NFR-PERF-001 once it is over nobody waits again`() = runTest {
        opening.end()
        opening.over()
        opening.over()
        assertEquals(0, currentTime)
    }
}
