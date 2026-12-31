package com.yourfinanceapp.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import com.yourfinanceapp.app.ui.theme.LocalThemeChoice
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * How a screen comes in when the app opens (DEC-322): its figures rise into their places, one shortly after the other, and its
 * needles move from zero. It happens once, the first time the screen has its data and can be seen; coming back to it later moves
 * nothing.
 */
@Stable
class Arrival {
    /** The figures are on their way: until then they wait, or they would rise behind the icon the phone opens the app with. */
    private var begun by mutableStateOf(false)

    /** Everything is in its place: what comes in from now on is just there. */
    var over by mutableStateOf(false)
        private set

    private var waiting = 0

    /** The turn of a figure: its place among the ones that wait, or at once when it comes in later, such as by scrolling. */
    suspend fun turn() {
        if (begun) return
        val place = waiting++
        snapshotFlow { begun }.first { it }
        delay(wait(place))
    }

    /** What a figure waits for the ones before it. */
    private fun wait(place: Int) = (place * STEP_MS).coerceIn(0L, LAST_MS)

    /** Lets the figures in, once the screen has its data and is in sight; it ends with the last one in its place. */
    suspend fun begin() {
        if (over) return
        try {
            // The ones drawn together with the data ask for their turn first.
            withFrameNanos { }
            begun = true
            delay(wait(waiting - 1) + SETTLE_MS)
        } finally {
            // Leaving the screen halfway ends it too: it is not seen twice.
            over = true
        }
    }

    private companion object {
        const val STEP_MS = 45L
        const val LAST_MS = 540L
        const val SETTLE_MS = 600L
    }
}

/** The arrival under way of the screen being drawn; null where nothing comes in. */
val LocalArrival = staticCompositionLocalOf<Arrival?> { null }

/** Whether what is drawn can be seen: false while the phone still shows the icon it opens the app with. */
val LocalInSight = compositionLocalOf { true }

/** The arrival what is composed now belongs to, or null when it is just there; always null with "remove animations" on (ADR-0033). */
@Composable
fun arriving(): Arrival? {
    val arrival = LocalArrival.current
    val still = LocalThemeChoice.current.reduceMotion
    return remember { arrival?.takeIf { !it.over && !still } }
}

/** A figure that comes in with its screen rises out of its own line, never over what is below; at any other moment it is just there. */
@Composable
fun Modifier.rising(): Modifier {
    val arrival = arriving() ?: return this
    val place = remember { Animatable(0f) }
    LaunchedEffect(arrival) {
        arrival.turn()
        place.animateTo(1f, spring(dampingRatio = 0.75f, stiffness = 180f))
    }
    return graphicsLayer { clip = place.value < 1f }.graphicsLayer {
        alpha = (place.value * 2).coerceIn(0f, 1f)
        translationY = (1f - place.value) * size.height
    }
}
