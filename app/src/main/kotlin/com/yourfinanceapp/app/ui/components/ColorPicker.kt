package com.yourfinanceapp.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.yourfinanceapp.app.ui.theme.Ink
import com.yourfinanceapp.app.ui.theme.LocalThemeChoice
import com.yourfinanceapp.app.ui.theme.Palettes
import com.yourfinanceapp.app.ui.theme.hex

/** "#rrggbb" of a Compose color. */
fun Color.hexString(): String = "#%06x".format(toArgb() and 0xFFFFFF)

/** DEC-160: the text color and shadow for a colored surface, in the current theme. */
@Composable
fun inkOn(color: String): TextStyle {
    val theme = LocalThemeChoice.current
    val ink = Ink.choose(color, theme.feminine, theme.whiteText)
    return TextStyle(
        color = if (ink.white) Color.White else Color.Black,
        shadow = if (ink.shadow) Shadow(Color.Black.copy(alpha = 0.35f), Offset(0f, 1f), 2f) else null,
    )
}

/**
 * DEC-160: the color picker. The theme's 20 swatches, and a free choice (saturation and value square plus a
 * hue bar); the sample shows live the text color the rule gives.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColorPicker(selected: String, onSelect: (String) -> Unit, sampleText: String, modifier: Modifier = Modifier) {
    val theme = LocalThemeChoice.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(hex(selected)).padding(16.dp)) {
            Text(sampleText, style = MaterialTheme.typography.titleMedium.merge(inkOn(selected)))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Palettes.of(theme.feminine).forEach { color ->
                val chosen = color.hex.equals(selected, ignoreCase = true)
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(hex(color.hex))
                        .border(if (chosen) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                        .clickable { onSelect(color.hex) },
                    contentAlignment = Alignment.Center,
                ) { Text("Aa", style = MaterialTheme.typography.labelMedium.merge(inkOn(color.hex))) }
            }
        }
        FreeColor(selected, onSelect)
    }
}

@Composable
private fun FreeColor(selected: String, onSelect: (String) -> Unit) {
    val hsv = remember(selected) { FloatArray(3).also { android.graphics.Color.colorToHSV(hex(selected).toArgb(), it) } }
    var hue by remember(selected) { mutableFloatStateOf(hsv[0]) }
    var saturation by remember(selected) { mutableFloatStateOf(hsv[1]) }
    var value by remember(selected) { mutableFloatStateOf(hsv[2]) }
    var dragging by remember { mutableStateOf(false) }
    fun emit() = onSelect(Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, saturation, value))).hexString())
    Canvas(
        Modifier.fillMaxWidth().height(160.dp).clip(MaterialTheme.shapes.medium)
            .pointerInput(Unit) {
                fun at(o: Offset) { saturation = (o.x / size.width).coerceIn(0f, 1f); value = 1f - (o.y / size.height).coerceIn(0f, 1f); emit() }
                detectTapGestures { at(it) }
            }
            .pointerInput(Unit) {
                detectDragGestures(onDragStart = { dragging = true }, onDragEnd = { dragging = false }) { change, _ ->
                    saturation = (change.position.x / size.width).coerceIn(0f, 1f); value = 1f - (change.position.y / size.height).coerceIn(0f, 1f); emit()
                }
            },
    ) {
        drawRect(Brush.horizontalGradient(listOf(Color.White, Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, 1f))))))
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
        drawCircle(Color.White, 12f, Offset(saturation * size.width, (1f - value) * size.height), style = androidx.compose.ui.graphics.drawscope.Stroke(4f))
    }
    Canvas(
        Modifier.fillMaxWidth().height(28.dp).clip(CircleShape)
            .pointerInput(Unit) { detectTapGestures { hue = (it.x / size.width * 360f).coerceIn(0f, 359.9f); emit() } }
            .pointerInput(Unit) { detectDragGestures { change, _ -> hue = (change.position.x / size.width * 360f).coerceIn(0f, 359.9f); emit() } },
    ) {
        drawRect(Brush.horizontalGradient((0..6).map { Color(android.graphics.Color.HSVToColor(floatArrayOf(it * 60f, 1f, 1f))) }))
        drawCircle(Color.White, size.height / 2.4f, Offset(hue / 360f * size.width, size.height / 2), style = androidx.compose.ui.graphics.drawscope.Stroke(5f))
    }
}
