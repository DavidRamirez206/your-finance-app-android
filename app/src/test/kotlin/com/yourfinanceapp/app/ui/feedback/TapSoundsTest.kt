package com.yourfinanceapp.app.ui.feedback

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TapSoundsTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `ADR-0034 a click on any element sounds, a touch on nothing or a drag stays silent`() {
        val played = mutableListOf<SoundEvent>()
        var clicks = 0
        compose.setContent {
            CompositionLocalProvider(LocalSound provides { played += it }) {
                Column(Modifier.tapSounds()) {
                    Box(Modifier.size(80.dp).testTag("element").clickable { clicks++ })
                    Box(Modifier.size(80.dp).testTag("nothing"))
                }
            }
        }
        compose.onNodeWithTag("element").performClick()
        assertEquals(1, clicks)
        assertEquals(listOf(SoundEvent.TAP), played)
        compose.onNodeWithTag("nothing").performClick()
        compose.onNodeWithTag("nothing").performTouchInput { swipeLeft() }
        assertEquals(listOf(SoundEvent.TAP), played)
    }
}
