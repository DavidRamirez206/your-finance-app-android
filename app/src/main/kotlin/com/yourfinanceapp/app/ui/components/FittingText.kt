package com.yourfinanceapp.app.ui.components

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/**
 * One line of text that never goes past the room it has. [versions] say the same in ever shorter ways: the first
 * one that fits is written, shrinking down to [smallest] before the next is tried; the last one shrinks as much
 * as it needs.
 */
@Composable
fun FittingText(versions: List<String>, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.titleMedium, color: Color = Color.Unspecified, smallest: TextUnit = 12.sp) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val room = constraints.maxWidth
        val (text, size) = remember(versions, style, room, smallest, measurer) { fit(measurer, versions, style, room, smallest) }
        Text(text, style = style.copy(fontSize = size), color = color, maxLines = 1, softWrap = false)
    }
}

/** The version to write and its size: the longest one that is still readable in [room] pixels. */
internal fun fit(measurer: TextMeasurer, versions: List<String>, style: TextStyle, room: Int, smallest: TextUnit): Pair<String, TextUnit> {
    fun fits(text: String, size: Float) = measurer.measure(text, style.copy(fontSize = size.sp), maxLines = 1, softWrap = false).size.width <= room
    val largest = style.fontSize.value
    versions.forEachIndexed { i, text ->
        var size = largest
        val floor = if (i == versions.lastIndex) 1f else minOf(smallest.value, largest)
        while (size >= floor) {
            if (fits(text, size)) return text to size.sp
            size -= 1f
        }
    }
    return versions.last() to 1.sp
}
