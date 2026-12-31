package com.yourfinanceapp.app.ui.entry

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

/** The first download of an account on a phone (FR-AUT-017, UI-AUT-004). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class PreparingTest {
    @get:Rule
    val compose = createComposeRule()

    private var arriving by mutableStateOf<Float?>(null)
    private val idle = MutableStateFlow(false)

    /** While it is there, what the app opens with is being read. */
    private var reading: CompletableDeferred<Unit>? = null

    private fun show(arriving: Float?, still: Boolean = false, language: String = "en", feminine: Boolean = false, dark: Boolean = false) {
        this.arriving = arriving
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Localized(language) {
                AppTheme(ThemeChoice(feminine = feminine, dark = dark, reduceMotion = still)) {
                    val download = firstDownload(this.arriving, idle, prepare = { reading?.await() })
                    if (download == null) Text(HOME) else Preparing(download)
                }
            }
        }
        frame()
    }

    private fun frame() = compose.mainClock.advanceTimeByFrame()

    private fun after(ms: Long) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(ms)
    }

    private fun told(percent: Int) {
        compose.onNodeWithTag("preparing-percent").assertTextEquals("$percent %")
        compose.onNodeWithTag("preparing-bar").assertRangeInfoEquals(ProgressBarRangeInfo(percent / 100f, 0f..1f, 0))
        compose.onNodeWithText(HOME).assertDoesNotExist()
    }

    @Test
    fun `AC-AUT-017-01 half of the data is 50 %, and nothing of it is shown`() {
        show(0f)
        told(0)
        arriving = 0.5f
        after(1_500)
        told(50)
        compose.onNodeWithTag("preparing").assertExists()
        compose.onNodeWithText("Preparing your finances…").assertExists()
        compose.onNodeWithTag("preparing-waiting").assertDoesNotExist()
    }

    @Test
    fun `AC-AUT-017-02 when it is all here the bar fills, and then the home opens`() {
        show(0.99f)
        arriving = null
        after(400)
        told(100)
        after(400)
        compose.onNodeWithText(HOME).assertExists()
        // It ended: a later synchronization brings nothing of this back.
        arriving = 0.2f
        after(100)
        compose.onNodeWithText(HOME).assertExists()
    }

    @Test
    fun `DEC-322 the full bar stays until the home has its data, 1,5 seconds at most`() {
        reading = CompletableDeferred()
        show(0.99f)
        arriving = null
        after(1_000)
        told(100)
        reading!!.complete(Unit)
        after(100)
        compose.onNodeWithText(HOME).assertExists()
    }

    @Test
    fun `DEC-322 a home that takes longer is seen coming`() {
        reading = CompletableDeferred()
        show(0.99f)
        arriving = null
        after(1_400)
        told(100)
        after(200)
        compose.onNodeWithText(HOME).assertExists()
    }

    @Test
    fun `AC-AUT-017-03 with the data on the phone the home is there from the first moment`() {
        show(null)
        compose.onNodeWithText(HOME).assertExists()
        compose.onNodeWithTag("preparing").assertDoesNotExist()
    }

    @Test
    fun `AC-AUT-017-04 without an answer it says so, and the user may go in with what is here`() {
        show(0.4f, language = "es", feminine = true, dark = true)
        idle.value = true
        after(3_000)
        // Between one try and the next there is a moment without any: it is not said yet.
        compose.onNodeWithTag("preparing-waiting").assertDoesNotExist()
        after(1_500)
        frame()
        compose.onNodeWithTag("preparing-waiting").assertTextEquals("Sin respuesta por ahora. El resto de tus datos llega cuando vuelva la conexión")
        idle.value = false
        after(100)
        frame()
        compose.onNodeWithTag("preparing-waiting").assertDoesNotExist()
        idle.value = true
        after(4_500)
        frame()
        compose.onNodeWithTag("preparing-enter").performClick()
        after(100)
        compose.onNodeWithText(HOME).assertExists()
    }

    @Test
    fun `AC-AUT-017-05 opened again halfway, the bar starts where it was`() {
        show(0.4f)
        told(40)
    }

    @Test
    fun `ADR-0033 with the animations removed the bar jumps to each value`() {
        show(0f, still = true)
        arriving = 0.7f
        after(50)
        told(70)
    }

    @Test
    fun `UI-AUT-004 the coin goes from the first bar to the last one, always on them or over them, without a jump`() {
        val moments = (0 until Climb.LOOP_MS.toInt()).map { it.toFloat() }
        assertEquals(0f, Climb.coin(0f).x)
        assertEquals(Climb.BARS - 1f, Climb.coin(Climb.REST_MS).x)
        for ((now, next) in moments.zipWithNext()) {
            val a = Climb.coin(now)
            val b = Climb.coin(next)
            assertTrue("at $now", abs(a.x - b.x) < 0.02f && abs(a.y - b.y) < 0.04f)
            assertTrue("at $now", a.x in 0f..Climb.BARS - 1f && a.y in 0.2f..1.4f)
            if (a.x % 1f == 0f) assertTrue("on its bar at $now", abs(a.y - Climb.height(a.x.toInt(), now)) < 0.04f)
        }
        // It ends where it starts: the loop has no seam.
        assertTrue(abs(Climb.coin(Climb.LOOP_MS - 0.01f).y - Climb.coin(0f).y) < 0.02f)
        (0 until Climb.BARS).forEach { assertTrue(Climb.height(it, Climb.REST_MS) in 0.25f..1.01f) }
    }

    private companion object {
        const val HOME = "home"
    }
}
