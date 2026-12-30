package com.yourfinanceapp.app.ui.components

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.yourfinanceapp.app.R
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.rememberUpdatedState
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
 * hue bar, or its code typed); the sample shows live the text color the rule gives.
 */
@Composable
fun ColorPicker(selected: String, onSelect: (String) -> Unit, sampleText: String, modifier: Modifier = Modifier) {
    val theme = LocalThemeChoice.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(hex(selected)).padding(16.dp)) {
            Text(sampleText, style = MaterialTheme.typography.titleMedium.merge(inkOn(selected)))
        }
        EvenGrid(Palettes.of(theme.feminine), cell = 40.dp, gap = 8.dp) { color ->
            val chosen = color.hex.equals(selected, ignoreCase = true)
            // NFR-A11Y-001: told apart by its place, not by the sample letters.
            val named = stringResource(R.string.color_named, Palettes.of(theme.feminine).indexOf(color) + 1)
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(hex(color.hex))
                    .border(if (chosen) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                    .clickable { onSelect(color.hex) }.semantics { contentDescription = named; this.selected = chosen }.testTag("color-${color.key}"),
                contentAlignment = Alignment.Center,
            ) { Text("Aa", Modifier.clearAndSetSemantics { }, style = MaterialTheme.typography.labelMedium.merge(inkOn(color.hex))) }
        }
        // The colors of the theme come first; any other is one touch away.
        var free by rememberSaveable { mutableStateOf(false) }
        QuietButton(stringResource(if (free) R.string.color_less else R.string.color_other), { free = !free }, Modifier.testTag("color-other"))
        if (free) {
            FreeColor(selected, onSelect)
            ColorCode(selected, onSelect)
        }
    }
}

@Composable
private fun FreeColor(selected: String, onSelect: (String) -> Unit) {
    // The picker keeps its own hue, saturation and value while the finger moves: going back and forth through
    // "#rrggbb" would lose the hue at gray, black or white and make the dot jump. They follow [selected] only
    // when it changes from outside (a swatch), never when it is the color this picker just gave.
    val hsv = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(hex(selected).toArgb(), it) } }
    var hue by remember { mutableFloatStateOf(hsv[0]) }
    var saturation by remember { mutableFloatStateOf(hsv[1]) }
    var value by remember { mutableFloatStateOf(hsv[2]) }
    var given by remember { mutableStateOf(selected) }
    if (!selected.equals(given, ignoreCase = true)) {
        val outside = FloatArray(3).also { android.graphics.Color.colorToHSV(hex(selected).toArgb(), it) }
        hue = outside[0]; saturation = outside[1]; value = outside[2]; given = selected
    }
    val select by rememberUpdatedState(onSelect)
    fun emit() {
        val color = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, saturation, value))).hexString()
        given = color
        select(color)
    }
    fun square(o: Offset, width: Float, height: Float) {
        saturation = (o.x / width).coerceIn(0f, 1f); value = 1f - (o.y / height).coerceIn(0f, 1f); emit()
    }
    fun bar(x: Float, width: Float) { hue = (x / width * 360f).coerceIn(0f, 359.9f); emit() }
    Canvas(
        Modifier.fillMaxWidth().height(160.dp).clip(MaterialTheme.shapes.medium).testTag("color-square")
            .pointerInput(Unit) { detectTapGestures { square(it, size.width.toFloat(), size.height.toFloat()) } }
            .pointerInput(Unit) {
                detectDragGestures(onDragStart = { square(it, size.width.toFloat(), size.height.toFloat()) }) { change, _ ->
                    change.consume(); square(change.position, size.width.toFloat(), size.height.toFloat())
                }
            },
    ) {
        drawRect(Brush.horizontalGradient(listOf(Color.White, Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, 1f))))))
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
        drawCircle(Color.White, 12f, Offset(saturation * size.width, (1f - value) * size.height), style = androidx.compose.ui.graphics.drawscope.Stroke(4f))
    }
    Canvas(
        Modifier.fillMaxWidth().height(28.dp).clip(CircleShape).testTag("color-hue")
            .pointerInput(Unit) { detectTapGestures { bar(it.x, size.width.toFloat()) } }
            .pointerInput(Unit) {
                detectDragGestures(onDragStart = { bar(it.x, size.width.toFloat()) }) { change, _ -> change.consume(); bar(change.position.x, size.width.toFloat()) }
            },
    ) {
        drawRect(Brush.horizontalGradient((0..6).map { Color(android.graphics.Color.HSVToColor(floatArrayOf(it * 60f, 1f, 1f))) }))
        drawCircle(Color.White, size.height / 2.4f, Offset(hue / 360f * size.width, size.height / 2), style = androidx.compose.ui.graphics.drawscope.Stroke(5f))
    }
}
