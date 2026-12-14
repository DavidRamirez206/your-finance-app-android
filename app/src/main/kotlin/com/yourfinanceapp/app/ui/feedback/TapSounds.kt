package com.yourfinanceapp.app.ui.feedback

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/**
 * ADR-0034: every touch that something on the screen takes as a click sounds, whatever the element: a
 * button, an icon, a row, a chip, a menu item or a choice. A clickable element consumes the release of its
 * click; here, after every element has seen it, a release that was consumed and did not move plays TAP. A
 * drag, a scroll or a touch on nothing stays silent. Put once on each window: the screen and each sheet.
 */
@Composable
fun Modifier.tapSounds(): Modifier {
    val sound by rememberUpdatedState(LocalSound.current)
    return this.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
            var moved = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Final)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                if (!change.pressed) {
                    if (change.isConsumed && !moved) sound(SoundEvent.TAP)
                    break
                }
            }
        }
    }
}
