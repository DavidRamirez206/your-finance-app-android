package com.yourfinanceapp.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yourfinanceapp.app.ui.theme.LocalThemeChoice

/**
 * A line of values drawn from left to right, with a soft fill under it; a null value is a gap (a day before
 * the account existed). A line that ends before the last place has a dot at its end. [scale] are the values that set its height:
 * lines drawn one over the other share theirs. It draws itself in once (ADR-0033), at once when animations are removed.
 */
@Composable
fun LineChart(values: List<Long?>, modifier: Modifier = Modifier, height: Dp = 140.dp, color: Color = MaterialTheme.colorScheme.primary, tip: ((Int) -> String)? = null, scale: List<Long?> = values) {
    val reduce = LocalThemeChoice.current.reduceMotion
    val progress = remember(values) { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(values) { if (!reduce) progress.animateTo(1f, tween(700)) }
    val known = values.filterNotNull()
    val heights = scale.filterNotNull()
    val axis = MaterialTheme.colorScheme.outlineVariant
    // The touched day gets a guide and a dot, with its detail above.
    val pick = rememberChartPick(values)
    val picked = pick.value?.takeIf { it < values.size && values[it] != null }
    if (tip != null) ChartTip(picked?.let(tip))
    Canvas(modifier.fillMaxWidth().height(height).testTag("line-chart").pickAlong(values.size, pick, tip != null)) {
        if (known.isEmpty() || values.size < 2) return@Canvas
        val min = minOf(heights.min(), 0L).toFloat()
        val max = heights.max().toFloat().let { if (it == min) min + 1f else it }
        fun x(i: Int) = size.width * i / (values.size - 1)
        fun y(v: Long) = size.height - (v - min) / (max - min) * size.height * 0.9f - size.height * 0.05f
        if (min < 0) drawLine(axis, Offset(0f, y(0)), Offset(size.width, y(0)), strokeWidth = 1.dp.toPx())
        val line = Path()
        var started = false
        var firstX = 0f
        var lastX = 0f
        values.forEachIndexed { i, v ->
            if (v == null) return@forEachIndexed
            if (!started) { line.moveTo(x(i), y(v)); started = true; firstX = x(i) } else line.lineTo(x(i), y(v))
            lastX = x(i)
        }
        clipRect(right = size.width * progress.value) {
            // As far as zero, above it or below: a line at zero fills nothing (DEC-321).
            val fill = Path().apply { addPath(line); lineTo(lastX, y(0)); lineTo(firstX, y(0)); close() }
            drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.28f), color.copy(alpha = 0f))))
            drawPath(line, color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            values.indexOfLast { it != null }.takeIf { it < values.lastIndex }?.let { drawCircle(color, 4.dp.toPx(), Offset(x(it), y(values[it]!!))) }
        }
        picked?.let { i ->
            drawLine(axis, Offset(x(i), 0f), Offset(x(i), size.height), strokeWidth = 1.dp.toPx())
            drawCircle(color, 5.dp.toPx(), Offset(x(i), y(values[i]!!)))
        }
    }
}
