package com.yourfinanceapp.app.ui.components

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

/** How far a finger travels sideways before the section changes. */
val SECTION_SWIPE = 72.dp

/**
 * Moves to the previous or the next section with a sideways swipe anywhere in the content. Interactive charts read
 * sideways drags themselves and consume them, so a drag that starts on one of them never changes the section.
 */
fun Modifier.swipeSections(index: Int, count: Int, onChange: (Int) -> Unit): Modifier = pointerInput(index, count) {
    var travelled = 0f
    val threshold = SECTION_SWIPE.toPx()
    detectHorizontalDragGestures(
        onDragStart = { travelled = 0f },
        onDragEnd = {
            val target = when {
                travelled <= -threshold -> index + 1
                travelled >= threshold -> index - 1
                else -> index
            }
            if (target != index && target in 0 until count) onChange(target)
        },
        onHorizontalDrag = { change, amount -> travelled += amount; change.consume() },
    )
}
