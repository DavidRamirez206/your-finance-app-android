package com.yourfinanceapp.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** How many cells of [cell] fit in [width] with [gap] between them, at least one. */
fun gridColumns(width: Dp, cell: Dp, gap: Dp): Int = maxOf(1, ((width + gap) / (cell + gap)).toInt())

/**
 * A grid that fills the width evenly: as many columns as fit, the free space shared between them so the
 * matrix is centered and its edges line up with the rest of the screen. The last row keeps the same columns.
 */
@Composable
fun <T> EvenGrid(items: List<T>, cell: Dp, modifier: Modifier = Modifier, gap: Dp = 12.dp, content: @Composable (T) -> Unit) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val columns = gridColumns(maxWidth, cell, gap)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
            items.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    row.forEach { content(it) }
                    repeat(columns - row.size) { Spacer(Modifier.size(cell)) }
                }
            }
        }
    }
}
