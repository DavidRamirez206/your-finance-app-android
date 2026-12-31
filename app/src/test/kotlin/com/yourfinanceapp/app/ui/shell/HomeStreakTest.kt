package com.yourfinanceapp.app.ui.shell

import android.view.View
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.yourfinanceapp.app.streaks.domain.StreakRise
import com.yourfinanceapp.app.streaks.domain.StreakStanding
import com.yourfinanceapp.app.ui.components.HomeStreak
import com.yourfinanceapp.app.ui.components.StreakStage
import com.yourfinanceapp.app.ui.components.wayToSpecial
import com.yourfinanceapp.app.ui.feedback.SoundEvent
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** FR-STK-003, UI-STK-001, UI-STK-002: the streak at the top of the home and how each day is celebrated. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class HomeStreakTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 31)
    private val stack = NavBackStack<NavKey>(Route.Home)
    private val seen = mutableListOf<LocalDate>()
    private val sounds = mutableListOf<SoundEvent>()
    private lateinit var back: OnBackPressedDispatcher
    private lateinit var root: View
    private var standing by mutableStateOf<StreakStanding?>(null)
    private var rise by mutableStateOf<StreakRise?>(null)
    private var ready by mutableStateOf(true)

    private fun show(count: Int?, best: Int = count ?: 0, counted: Boolean = true, celebrate: Boolean = true, moves: Boolean = true, language: String = "en", letters: Float = 1f) {
        standing = count?.let { StreakStanding(it, best, counted) }
        rise = count?.takeIf { celebrate }?.let { StreakRise(it, today) }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            root = LocalView.current.rootView
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, letters)) { Localized(language) {
                AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = !moves)) {
                    AppShell(
                        ShellState("Ana Pérez", "avatar_fox", 0, dark = false, hideAmounts = false), ShellActions({}, {}), stack, onSound = { sounds += it },
                        streak = HomeStreak(standing, rise, ready, onCelebrated = { seen += it; rise = null }),
                    )
                }
            } }
        }
        pass(50)
    }

    /** What the test changed is applied first, and then [ms] go by. */
    private fun pass(ms: Long) { compose.waitForIdle(); compose.mainClock.advanceTimeBy(ms); compose.waitForIdle() }

    private fun number(value: String) = compose.onNode(hasText(value) and hasAnyAncestor(hasTestTag("home-streak")), useUnmergedTree = true)

    private fun big(value: String) = compose.onNode(hasText(value) and (hasTestTag("streak-number") or hasAnyAncestor(hasTestTag("streak-number"))), useUnmergedTree = true)

    private fun tap(tag: String) { compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); pass(16) }

    /** As the system says that another window, such as a sheet, took the focus from the app's or gave it back. */
    private fun focused(on: Boolean) = compose.runOnUiThread {
        ReflectionHelpers.callInstanceMethod<Any>(root.viewTreeObserver, "dispatchOnWindowFocusChange", ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, on))
    }

    private fun nothing(vararg tags: String) = tags.forEach { compose.onNodeWithTag(it, useUnmergedTree = true).assertDoesNotExist() }

    @Test
    fun `BR-STK-004 the way to the next special day is full on the special day, and begins again the day after`() {
        assertEquals(listOf(0f to 1f / 3, 2f / 3 to 1f, 0f to 0.25f, 0.75f to 1f, 0f to 1f / 7), listOf(1, 3, 4, 7, 8).map(::wayToSpecial))
    }

    @Test
    fun `AC-STK-003-01 the day turns the number, tells how many in a row and leaves by itself`() {
        show(5)
        // Until it is celebrated, the home shows the day before.
        number("4").assertExists()
        pass(StreakStage.SETTLE_MS + 900)
        number("5").assertExists()
        compose.onNodeWithText("5 days in a row").assertIsDisplayed()
        compose.onNodeWithText("2 more days to reach 7").assertIsDisplayed()
        assertEquals(listOf(SoundEvent.STREAK_UP), sounds)
        nothing("streak-big")
        // Seen from the moment it turned: closing the app now does not repeat it.
        assertEquals(listOf(today), seen)
        pass(StreakStage.TOLD_MS + 600)
        nothing("streak-told", "streak-big")
        // It does not come back.
        pass(10_000)
        assertEquals(listOf(today), seen)
        assertEquals(1, sounds.size)
    }

    @Test
    @Config(qualifiers = "w320dp-h521dp")
    fun `UI-STK-002 on a small screen with big letters no word is cut and the flame takes the room they leave`() {
        show(7, language = "es", letters = 1.3f)
        pass(StreakStage.SETTLE_MS + StreakStage.TAKE_OFF_MS + 1_000)
        fun place(tag: String) = compose.onNode(hasTestTag(tag) and hasAnyAncestor(hasTestTag("streak-big")), useUnmergedTree = true).getUnclippedBoundsInRoot()
        val places = listOf("streak-cheer", "streak-flame", "streak-number", "streak-how").map(::place) + compose.onNodeWithText("Toca la pantalla para continuar", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("one under the other, inside the screen: $places", places.zipWithNext().all { (above, below) -> above.bottom <= below.top } && places.first().top >= 0.dp && places.last().bottom <= 521.dp)
        assertTrue("the flame can be seen: $places", places[1].height >= 70.dp)
    }

    @Test
    fun `AC-STK-003-02 the first day says that the streak starts, in the user's language`() {
        show(1, best = 5, language = "es")
        number("0").assertExists()
        compose.onNodeWithTag("home-streak").assertContentDescriptionEquals("Tu racha está apagada")
        pass(StreakStage.SETTLE_MS + 900)
        compose.onNodeWithText("Tu racha empieza hoy").assertIsDisplayed()
        compose.onNodeWithText("2 días más para llegar a 3").assertIsDisplayed()
        compose.onNodeWithTag("home-streak").assertContentDescriptionEquals("1 día seguido")
    }

    @Test
    fun `AC-STK-003-03 it waits for the home to have its data and for the question over it to be closed`() {
        ready = false
        show(5)
        pass(10_000)
        number("4").assertExists()
        nothing("streak-told")
        assertEquals(emptyList<LocalDate>(), seen)
        ready = true
        pass(StreakStage.SETTLE_MS + 900)
        compose.onNodeWithTag("streak-told").assertExists()
    }

    @Test
    fun `AC-STK-003-03 it waits for the home, and left before the number turns it is celebrated the next time`() {
        stack.add(Route.Goals)
        show(5)
        pass(5_000)
        nothing("home-streak", "streak-told")
        stack.removeAt(1)
        pass(StreakStage.SETTLE_MS - 400)
        number("4").assertExists()
        stack.add(Route.Goals)
        pass(5_000)
        assertEquals(emptyList<LocalDate>(), seen)
        assertEquals(emptyList<SoundEvent>(), sounds)
        stack.removeAt(1)
        pass(StreakStage.SETTLE_MS + 900)
        compose.onNodeWithTag("streak-told").assertExists()
        // Left after it turned, it was seen.
        stack.add(Route.Goals)
        pass(1_000)
        assertEquals(listOf(today), seen)
        nothing("streak-told")
    }

    @Test
    fun `AC-STK-003-03 something over the home, as a sheet or a prompt of the phone, makes it wait too`() {
        show(null)
        focused(false)
        standing = StreakStanding(5, 5, counted = true); rise = StreakRise(5, today)
        pass(5_000)
        nothing("streak-told")
        number("4").assertExists()
        focused(true)
        pass(StreakStage.SETTLE_MS + 900)
        compose.onNodeWithTag("streak-told").assertExists()
    }

    @Test
    fun `AC-STK-003-06 a day that begins with the home open is celebrated there, also after looking at the streak`() {
        show(5)
        tap("home-streak")
        pass(2_000)
        tap("streak-big")
        pass(StreakStage.RETURN_MS + 200L)
        assertEquals(listOf(today), seen)
        standing = StreakStanding(6, 6, counted = true); rise = StreakRise(6, today.plusDays(1))
        pass(StreakStage.SETTLE_MS + 900)
        compose.onNodeWithText("6 days in a row").assertExists()
        assertEquals(listOf(today, today.plusDays(1)), seen)
    }

    @Test
    fun `AC-STK-003-03 the open menu makes it wait too`() {
        show(null)
        compose.onNodeWithTag("open-menu").performSemanticsAction(SemanticsActions.OnClick)
        pass(1_000)
        standing = StreakStanding(5, 5, counted = true); rise = StreakRise(5, today)
        pass(5_000)
        nothing("streak-told")
        compose.runOnUiThread { back.onBackPressed() }
        pass(StreakStage.SETTLE_MS + 1_500)
        compose.onNodeWithTag("streak-told").assertExists()
    }

    @Test
    fun `AC-STK-003-04 a special day fills the screen, cheers and leaves by itself`() {
        show(7)
        pass(StreakStage.SETTLE_MS + StreakStage.TAKE_OFF_MS + StreakStage.CHEER_MS + 400)
        big("7").assertExists()
        compose.onNodeWithTag("streak-cheer", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("7 days in a row").assertExists()
        compose.onNodeWithText("7 more days to reach 14").assertExists()
        compose.onNodeWithText("Come back tomorrow to keep your streak").assertExists()
        assertEquals(listOf(SoundEvent.STREAK_UP, SoundEvent.STREAK_CHEER), sounds)
        nothing("streak-told")
        pass(StreakStage.SPECIAL_MS + StreakStage.RETURN_MS + 200)
        nothing("streak-big")
        number("7").assertExists()
        assertEquals(listOf(today), seen)
    }

    @Test
    fun `AC-STK-003-04 a touch or the phone's back closes a special day before its time`() {
        show(3)
        pass(StreakStage.SETTLE_MS + StreakStage.TAKE_OFF_MS + StreakStage.CHEER_MS + 400)
        tap("streak-big")
        pass(StreakStage.RETURN_MS + 200L)
        nothing("streak-big")
        rise = StreakRise(14, today.plusDays(1)); standing = StreakStanding(14, 14, counted = true)
        pass(StreakStage.SETTLE_MS + StreakStage.TAKE_OFF_MS + StreakStage.CHEER_MS + 400)
        compose.onNodeWithTag("streak-big").assertExists()
        compose.runOnUiThread { back.onBackPressed() }
        pass(StreakStage.RETURN_MS + 200L)
        nothing("streak-big")
        assertEquals(listOf(today, today.plusDays(1)), seen)
        assertEquals(listOf<NavKey>(Route.Home), stack.toList())
    }

    @Test
    fun `AC-STK-003-08 a touch shows the streak, the best one and how it is kept until it is closed`() {
        show(5, best = 9, celebrate = false)
        tap("home-streak")
        pass(20_000)
        big("5").assertExists()
        compose.onNodeWithText("Best streak: 9 days").assertExists()
        compose.onNodeWithText("2 more days to reach 7").assertExists()
        compose.onNodeWithTag("streak-how", useUnmergedTree = true).assertTextEquals("Each day you open the app with a connection counts")
        nothing("streak-cheer")
        assertEquals(emptyList<SoundEvent>(), sounds)
        tap("streak-big")
        pass(StreakStage.RETURN_MS + 200L)
        nothing("streak-big")
        assertEquals(emptyList<LocalDate>(), seen)
    }

    @Test
    fun `AC-STK-003-08 it says when today does not count yet, and how to light a streak that is out`() {
        show(5, best = 9, counted = false, celebrate = false)
        tap("home-streak")
        pass(2_000)
        compose.onNodeWithTag("streak-how", useUnmergedTree = true).assertTextEquals("Today does not count yet: a connection is needed")
        tap("streak-big")
        pass(1_000)
        standing = StreakStanding(0, 9, counted = false)
        pass(1_000)
        tap("home-streak")
        pass(2_000)
        compose.onNodeWithText("Your streak is out").assertExists()
        compose.onNodeWithTag("streak-how", useUnmergedTree = true).assertTextEquals("Open the app with a connection to light it up")
    }

    @Test
    fun `UI-STK-002 touched before its day is celebrated, that is its celebration`() {
        show(5)
        tap("home-streak")
        pass(2_000)
        big("5").assertExists()
        assertEquals(listOf(SoundEvent.STREAK_UP), sounds)
        tap("streak-big")
        pass(StreakStage.RETURN_MS + 200L)
        assertEquals(listOf(today), seen)
        pass(5_000)
        nothing("streak-told", "streak-big")
    }

    @Test
    fun `UI-STK-002 the bubble opens the streak big`() {
        show(5)
        pass(StreakStage.SETTLE_MS + 900)
        tap("streak-told")
        pass(2_000)
        big("5").assertExists()
        assertEquals(listOf(today), seen)
    }

    @Test
    fun `UI-STK-002 with reduce motion the texts come and go without moving`() {
        show(5, moves = false)
        pass(StreakStage.SETTLE_MS + 20)
        number("5").assertExists()
        compose.onNodeWithTag("streak-told").assertExists()
        nothing("streak-sparks")
        pass(StreakStage.TOLD_MS + 50)
        nothing("streak-told")
        rise = StreakRise(7, today.plusDays(1)); standing = StreakStanding(7, 7, counted = true)
        pass(StreakStage.SETTLE_MS + 50)
        big("7").assertExists()
        pass(StreakStage.CHEER_MS + StreakStage.SPECIAL_MS + 50)
        nothing("streak-big")
        assertEquals(2, seen.size)
    }

    @Test
    fun `UI-STK-001 the streak is only on the home, and not before anything is known of it`() {
        show(null)
        nothing("home-streak")
        standing = StreakStanding(5, 5, counted = true)
        pass(100)
        compose.onNodeWithTag("home-streak").assertContentDescriptionEquals("5 days in a row")
        stack.add(Route.Goals)
        pass(1_000)
        nothing("home-streak")
    }
}
