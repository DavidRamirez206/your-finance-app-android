package com.yourfinanceapp.app.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performClick
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** UI-STA-001: touching a chart shows the detail of the point under the finger; touching it again hides it. */
@RunWith(RobolectricTestRunner::class)
class ChartTouchTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `UI-STA-001 a bar shows its detail when touched and hides it on a second touch`() {
        compose.setContent { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
            BarChart(listOf(BarGroup(listOf(10)), BarGroup(listOf(20)), BarGroup(listOf(30))), listOf(Color.Blue), tip = { "point $it" })
        } }
        compose.onNodeWithTag("chart-tip").assertDoesNotExist()
        compose.onNodeWithTag("bar-chart").performTouchInput { click(Offset(width * 0.9f, height / 2f)) }
        compose.onNodeWithText("point 2").assertExists()
        compose.onNodeWithTag("bar-chart").performTouchInput { click(Offset(width * 0.9f, height / 2f)) }
        compose.waitForIdle()
        compose.onNodeWithText("point 2").assertDoesNotExist()
    }

    @Test
    fun `UI-STA-001 a line shows the day under the finger`() {
        compose.setContent { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
            LineChart(listOf(1, 2, 3, 4), tip = { "day $it" })
        } }
        compose.onNodeWithTag("line-chart").performTouchInput { click(Offset(width * 0.1f, height / 2f)) }
        compose.onNodeWithText("day 0").assertExists()
    }

    @Test
    fun `UI-STA-001 a chart without details ignores touches`() {
        compose.setContent { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
            LineChart(listOf(1, 2, 3, 4))
        } }
        compose.onNodeWithTag("line-chart").performTouchInput { click(Offset(width * 0.1f, height / 2f)) }
        compose.onNodeWithTag("chart-tip").assertDoesNotExist()
    }

    @Test
    fun `UI-STA-001 a row of bars and a ring show their detail when touched`() {
        compose.setContent { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
            androidx.compose.foundation.layout.Column {
                HorizontalBars(listOf(BarRow("Visa", 80, "80 %"), BarRow("Master", 20, "20 %")), tip = { "card $it" })
                RingGauge(0.4f, Color.Green, tip = "ring detail")
            }
        } }
        compose.onNodeWithTag("bar-row-1").performClick()
        compose.onNodeWithText("card 1").assertExists()
        compose.onNodeWithTag("ring-gauge").performClick()
        compose.onNodeWithText("ring detail").assertExists()
    }

    @Test
    fun `UI-STA-001 a chart still answers touches after a filter changes its data`() {
        val data = androidx.compose.runtime.mutableStateOf(listOf(10L, 20L, 30L))
        compose.setContent { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
            BarChart(data.value.map { BarGroup(listOf(it)) }, listOf(Color.Blue), tip = { "point $it of ${data.value.sum()}" })
        } }
        // Same number of points, new values: the gesture must write to the chart's current state.
        data.value = listOf(40L, 50L, 60L)
        compose.waitForIdle()
        compose.onNodeWithTag("bar-chart").performTouchInput { click(Offset(width * 0.9f, height / 2f)) }
        compose.onNodeWithText("point 2 of 150").assertExists()
    }
}

