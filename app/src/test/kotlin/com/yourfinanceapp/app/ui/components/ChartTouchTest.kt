package com.yourfinanceapp.app.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.ui.platform.LocalView
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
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
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun `DEC-321 a line drawn with the scale of others is as high as its money`() {
        var scale by mutableStateOf<List<Long?>>(listOf(0, 100))
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { LineChart(listOf(0, 10, null), color = Color.Red, scale = scale) }
        }
        /** How far from its top the line gets, from 0 to 1. */
        fun top(): Float {
            val chart = compose.onNodeWithTag("line-chart").fetchSemanticsNode().boundsInRoot
            val drawn = drawn(view)
            val first = (chart.top.toInt() until chart.bottom.toInt()).first { y -> (0 until drawn.width).any { x -> drawn.getPixel(x, y) == RED } }
            return (first - chart.top) / chart.height
        }
        // A tenth of the largest one stays near the bottom; alone it would reach the top.
        assertTrue(top() > 0.75f)
        scale = listOf(0, 10)
        assertTrue(top() < 0.1f)
    }

    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun `DEC-321 a line fills as far as zero, so one at zero fills nothing beside a period that lost money`() {
        var values by mutableStateOf<List<Long?>>(listOf(0, 0))
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { LineChart(values, color = Color.Red, scale = listOf(0, -100)) }
        }
        fun middle() = compose.onNodeWithTag("line-chart").fetchSemanticsNode().boundsInRoot.let { drawn(view).getPixel(it.center.x.toInt(), it.center.y.toInt()) }
        assertEquals(0, middle())
        values = listOf(-100, -100)
        assertTrue(middle() != 0)
    }

    private fun drawn(view: View): Bitmap {
        compose.waitForIdle()
        return Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { compose.runOnUiThread { view.draw(Canvas(it)) } }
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

    private companion object {
        const val RED = 0xFFFF0000.toInt()
    }
}
