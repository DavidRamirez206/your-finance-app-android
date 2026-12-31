package com.yourfinanceapp.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.MutatorMutex
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import com.yourfinanceapp.app.streaks.domain.StreakRise
import com.yourfinanceapp.app.streaks.domain.StreakStanding
import com.yourfinanceapp.app.ui.feedback.SoundEvent
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** UI-STK-001: the personal streak as the home shows it. */
class HomeStreak(
    /** Null until something is known of it. */
    val standing: StreakStanding? = null,
    /** The day to celebrate as soon as the home is seen. */
    val rise: StreakRise? = null,
    /** Whether the home shows what the user has and nothing over it waits for an answer. */
    val ready: Boolean = true,
    val onCelebrated: (LocalDate) -> Unit = {},
) {
    /** What the bar shows at rest: a day that was not celebrated yet has not turned the number. */
    val number: Int? get() = rise?.let { it.count - 1 } ?: standing?.count

    /** Whether it can be seen now, given that the [home] is what the user has in front. */
    fun seen(home: Boolean): Boolean = home && ready
}

/** The streak in the middle of the screen: the [rise] of the day it celebrates, or null when the user only looks at it. */
data class BigStreak(val standing: StreakStanding, val rise: StreakRise? = null)

/** How the streak plays: whether it moves, how long a text that leaves by itself stays, and what sounds. */
class StreakPlay(val moves: Boolean, val lasting: (Long) -> Long, val sound: (SoundEvent) -> Unit)

/**
 * UI-STK-001: what the streak of the home is doing now. The flame of the bar, its sparks, the bubble that tells the day and
 * the big flame draw from here, so a celebration is one movement that starts at the bar and ends there. One plays at a time.
 */
@Stable
class StreakStage {
    private val playing = MutatorMutex()
    private var closing = CompletableDeferred<Unit>()

    /** Where the flame of the bar is, in the root. */
    var bar by mutableStateOf(Rect.Zero)

    /** The number while a day is celebrated: one below until the flame jumps. Null at rest. */
    var number by mutableStateOf<Int?>(null)
        private set

    /** The day told under the flame, for a moment. */
    var told by mutableStateOf<StreakRise?>(null)
        private set

    /** The streak in the middle of the screen, while it is there. */
    var big by mutableStateOf<BigStreak?>(null)
        private set

    /** From 0 to 1 each time the flame jumps. */
    val sparks = Animatable(1f)

    /** The big flame: 0 at the bar, 1 in the middle of the screen. */
    val flight = Animatable(0f)

    /** The user closed what is shown. */
    fun close() { closing.complete(Unit) }

    /** DEC-317: the day that counted, in the bar; the special ones in the middle of the screen. [onSeen] as soon as the number turns. */
    suspend fun celebrate(rise: StreakRise, standing: StreakStanding, play: StreakPlay, onSeen: () -> Unit) = try {
        playing.mutate { day(rise, standing, play, onSeen) }
    } catch (e: CancellationException) {
        // Opened by the user meanwhile, who saw it there: the days that come after are still celebrated.
        currentCoroutineContext().ensureActive()
    }

    private suspend fun day(rise: StreakRise, standing: StreakStanding, play: StreakPlay, onSeen: () -> Unit) {
        coroutineScope {
            try {
                number = rise.count - 1
                closing = CompletableDeferred()
                delay(SETTLE_MS)
                if (rise.special) {
                    fly(BigStreak(standing, rise), play) {
                        turn(rise, play, onSeen)
                        delay(CHEER_MS)
                        play.sound(SoundEvent.STREAK_CHEER)
                        stay(play.lasting(SPECIAL_MS))
                    }
                } else {
                    turn(rise, play, onSeen)
                    told = rise
                    stay(play.lasting(TOLD_MS))
                }
            } finally {
                rest()
            }
        }
    }

    /** The user touched the flame: the streak big, until they close it; with a day not celebrated yet, that is its celebration. */
    suspend fun open(standing: StreakStanding, rise: StreakRise?, play: StreakPlay, onSeen: () -> Unit) = playing.mutate {
        coroutineScope {
            try {
                number = rise?.let { it.count - 1 }
                closing = CompletableDeferred()
                fly(BigStreak(standing, rise), play) {
                    if (rise != null) turn(rise, play, onSeen)
                    stay(null)
                }
            } finally {
                rest()
            }
        }
    }

    private suspend fun fly(what: BigStreak, play: StreakPlay, there: suspend () -> Unit) {
        flight.snapTo(0f)
        big = what
        if (play.moves) flight.animateTo(1f, tween(TAKE_OFF_MS, easing = Overshoot)) else flight.snapTo(1f)
        there()
        if (play.moves) flight.animateTo(0f, tween(RETURN_MS, easing = FastOutSlowInEasing))
    }

    /** The flame jumps and the number turns: from here on the day was seen, whatever happens to the app. */
    private fun CoroutineScope.turn(rise: StreakRise, play: StreakPlay, onSeen: () -> Unit) {
        number = rise.count
        onSeen()
        play.sound(SoundEvent.STREAK_UP)
        if (play.moves) launch { sparks.snapTo(0f); sparks.animateTo(1f, tween(SPARKS_MS, easing = LinearOutSlowInEasing)) }
    }

    private suspend fun stay(ms: Long?) {
        if (ms == null) closing.await() else withTimeoutOrNull(ms) { closing.await() }
    }

    private fun rest() { number = null; told = null; big = null }

    companion object {
        /** The home finishes appearing before anything moves on it. */
        const val SETTLE_MS = 900L
        const val TAKE_OFF_MS = 640
        const val RETURN_MS = 420
        const val SPARKS_MS = 1_100

        /** The cheer sounds after the flame lands. */
        const val CHEER_MS = 550L

        /** How long the bubble and the special days stay before they leave by themselves. */
        const val TOLD_MS = 3_600L
        const val SPECIAL_MS = 4_200L

        /** Passes its end a little and comes back, as something that lands. */
        private val Overshoot = CubicBezierEasing(0.34f, 1.28f, 0.64f, 1f)
    }
}
