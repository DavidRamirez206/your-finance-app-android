package com.yourfinanceapp.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import com.yourfinanceapp.app.ui.theme.Spacing

/** Which point of a chart the user is looking at; null while none is. */
@Composable
fun rememberChartPick(key: Any?): MutableState<Int?> = remember(key) { mutableStateOf(null) }

/**
 * A tap or a slide along the chart picks the point under the finger ([count] points spread evenly across
 * the width); a tap on the picked one lets it go. A chart without [enabled] ignores touches.
 */
fun Modifier.pickAlong(count: Int, pick: MutableState<Int?>, enabled: Boolean = true): Modifier =
    if (!enabled || count <= 0) this else this
        .pointerInput(count, pick) {
            detectTapGestures { offset ->
                val i = (offset.x / size.width * count).toInt().coerceIn(0, count - 1)
                pick.value = if (pick.value == i) null else i
            }
        }
        .pointerInput(count, pick) {
            detectHorizontalDragGestures { change, _ ->
                pick.value = (change.position.x / size.width * count).toInt().coerceIn(0, count - 1)
            }
        }

/** The detail of the picked point, above its chart; nothing when no point is picked. */
@Composable
fun ChartTip(text: String?, modifier: Modifier = Modifier) {
    AnimatedVisibility(text != null, enter = fadeIn(), exit = fadeOut()) {
        Surface(
            modifier.fillMaxWidth().padding(bottom = Spacing.xs).testTag("chart-tip"),
            shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.inverseSurface, contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        ) {
            Column(Modifier.padding(horizontal = Spacing.m, vertical = Spacing.s)) {
                Text(text.orEmpty(), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Start)
            }
        }
    }
}
