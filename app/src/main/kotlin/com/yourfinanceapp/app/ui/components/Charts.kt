package com.yourfinanceapp.app.ui.components

import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.setValue

import androidx.compose.runtime.getValue

import androidx.compose.ui.graphics.graphicsLayer

import androidx.compose.foundation.clickable

import androidx.compose.ui.platform.testTag

import androidx.compose.foundation.gestures.detectTapGestures

import androidx.compose.ui.input.pointer.pointerInput

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yourfinanceapp.app.ui.theme.LocalThemeChoice
import com.yourfinanceapp.app.ui.theme.Spacing

/** 0 → 1 once when [key] changes (ADR-0033); at once when animations are removed. */
@Composable
private fun growth(key: Any?): Animatable<Float, *> {
    val reduce = LocalThemeChoice.current.reduceMotion
    val progress = remember(key) { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(key) { if (!reduce) progress.animateTo(1f, tween(650)) }
    return progress
}

/** A group of bars of one position: one value per series, each in its color. */
data class BarGroup(val values: List<Long>)

/**
 * Vertical bars, one group per position and one bar per series, growing from a zero line; negative values
 * go below it. An optional [line] (one value per group) is drawn over them as a smooth curve (UI-STA-001).
 */
@Composable
fun BarChart(
    groups: List<BarGroup>, colors: List<Color>, modifier: Modifier = Modifier, height: Dp = 160.dp, line: List<Long>? = null,
    lineColor: Color = MaterialTheme.colorScheme.onSurface, tip: ((Int) -> String)? = null,
    /** One color per group instead of one per series, when each bar means something different. */
    groupColors: List<Color>? = null,
) {
    val progress = growth(groups)
    val axis = MaterialTheme.colorScheme.outlineVariant
    // A touched group is shown in full and the others fade, with its detail above (UI-STA-001).
    val pick = rememberChartPick(groups)
    val picked = pick.value?.takeIf { it < groups.size }
    if (tip != null) ChartTip(picked?.let(tip))
    Canvas(modifier.fillMaxWidth().height(height).testTag("bar-chart").pickAlong(groups.size, pick, tip != null)) {
        if (groups.isEmpty()) return@Canvas
        val all = groups.flatMap { it.values } + line.orEmpty()
        val max = maxOf(all.maxOrNull() ?: 0L, 0L).toFloat()
        val min = minOf(all.minOrNull() ?: 0L, 0L).toFloat()
        val span = (max - min).takeIf { it > 0f } ?: 1f
        fun y(v: Float) = size.height * 0.95f - (v - min) / span * size.height * 0.9f
        val zero = y(0f)
        drawLine(axis, Offset(0f, zero), Offset(size.width, zero), strokeWidth = 1.dp.toPx())
        val slot = size.width / groups.size
        val series = groups.maxOf { it.values.size }.coerceAtLeast(1)
        val bar = (slot * 0.7f / series).coerceAtMost(28.dp.toPx())
        val start = (slot - bar * series) / 2
        groups.forEachIndexed { g, group ->
            group.values.forEachIndexed { s, v ->
                val top = y(v * progress.value)
                val x = g * slot + start + s * bar
                val (from, to) = if (top < zero) top to zero else zero to top
                val color = (groupColors?.getOrNull(g) ?: colors[s % colors.size]).let { if (picked != null && picked != g) it.copy(alpha = 0.35f) else it }
                drawRoundRect(color, Offset(x + 1.dp.toPx(), from), Size(bar - 2.dp.toPx(), (to - from).coerceAtLeast(1f)), CornerRadius(3.dp.toPx()))
            }
        }
        if (line != null && line.size == groups.size) {
            val points = line.mapIndexed { i, v -> Offset(i * slot + slot / 2, y(v * progress.value)) }
            val path = Path().apply {
                moveTo(points.first().x, points.first().y)
                // A gentle curve through every point: control points halfway between neighbours.
                for (i in 1 until points.size) {
                    val a = points[i - 1]
                    val b = points[i]
                    cubicTo((a.x + b.x) / 2, a.y, (a.x + b.x) / 2, b.y, b.x, b.y)
                }
            }
            drawPath(path, lineColor, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            points.forEach { drawCircle(lineColor, 3.dp.toPx(), it) }
        }
    }
}

/** How much of a ring's diameter its middle can use without touching the ring: the ring takes 16 % of it on each side. */
private const val RING_ROOM = 0.6f

/** A ring split by [values], with [center] written in its middle, which has only the room inside the ring (UI-STA-001 pie charts). */
@Composable
fun DonutChart(values: List<Long>, colors: List<Color>, modifier: Modifier = Modifier, size: Dp = 140.dp, onPick: ((Int?) -> Unit)? = null, picked: Int? = null, center: @Composable () -> Unit = {}) {
    val progress = growth(values)
    val track = MaterialTheme.colorScheme.surfaceVariant
    // The latest choice and callback, so a filter that changes them never leaves the ring answering stale ones.
    val currentPick by androidx.compose.runtime.rememberUpdatedState(onPick)
    val currentPicked by androidx.compose.runtime.rememberUpdatedState(picked)
    val touch = if (onPick == null) Modifier else Modifier.pointerInput(values) {
        detectTapGestures { p ->
            // The slice under the finger, by its angle from the top, clockwise.
            val total = values.filter { it > 0 }.sum().toFloat()
            if (total <= 0f) return@detectTapGestures
            val dx = p.x - this.size.width / 2f
            val dy = p.y - this.size.height / 2f
            val angle = ((Math.toDegrees(kotlin.math.atan2(dy, dx).toDouble()) + 90.0 + 360.0) % 360.0).toFloat()
            var from = 0f
            val hit = values.indices.firstOrNull { i -> val v = values[i]; if (v <= 0) false else { val to = from + v / total * 360f; (angle in from..to).also { from = to } } }
            currentPick?.invoke(if (hit == currentPicked) null else hit)
        }
    }
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size).testTag("donut-chart").then(touch)) {
            val stroke = this.size.minDimension * 0.16f
            val inset = stroke / 2
            val arc = Size(this.size.width - stroke, this.size.height - stroke)
            drawArc(track, 0f, 360f, false, Offset(inset, inset), arc, style = Stroke(stroke))
            val total = values.filter { it > 0 }.sum().toFloat()
            if (total <= 0f) return@Canvas
            var angle = -90f
            values.forEachIndexed { i, v ->
                if (v <= 0) return@forEachIndexed
                val sweep = v / total * 360f * progress.value
                val color = colors[i % colors.size].let { if (picked != null && picked != i) it.copy(alpha = 0.35f) else it }
                drawArc(color, angle, sweep, false, Offset(inset, inset), arc, style = Stroke(if (picked == i) stroke * 1.25f else stroke))
                angle += sweep
            }
        }
        Box(Modifier.size(size * RING_ROOM), contentAlignment = Alignment.Center) { center() }
    }
}

/** A ring filled to [fraction] (0 to 1) of [color], with [center] in its middle. */
@Composable
fun RingGauge(fraction: Float, color: Color, modifier: Modifier = Modifier, size: Dp = 120.dp, tip: String? = null, center: @Composable () -> Unit = {}) {
    val rest = (1f - fraction).coerceAtLeast(0f)
    var shown by remember { androidx.compose.runtime.mutableStateOf(false) }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (tip != null) ChartTip(tip.takeIf { shown }, Modifier.width(size + 40.dp))
        DonutChart(listOf((fraction.coerceIn(0f, 1f) * 1000).toLong(), (rest * 1000).toLong()), listOf(color, Color.Transparent),
            modifier.then(if (tip == null) Modifier else Modifier.testTag("ring-gauge").clickable { shown = !shown }), size, center = center)
    }
}

/** One row of [HorizontalBars]: a label, its value and the text shown for it. */
data class BarRow(val label: String, val value: Long, val text: String, val color: Color? = null)

/** Labelled bars side by side with their amounts, longest first as given; each bar relative to the largest. */
@Composable
fun HorizontalBars(rows: List<BarRow>, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary, tip: ((Int) -> String)? = null, colors: List<Color> = emptyList()) {
    val progress = growth(rows)
    val max = rows.maxOfOrNull { kotlin.math.abs(it.value) }?.takeIf { it > 0 } ?: 1L
    // A touched row shows its detail above the bars and the others fade (UI-STA-001).
    val pick = rememberChartPick(rows)
    val picked = pick.value?.takeIf { it < rows.size }
    if (tip != null) ChartTip(picked?.let(tip))
    Column(modifier.fillMaxWidth().testTag("horizontal-bars"), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        rows.forEachIndexed { i, row ->
            val touch = if (tip == null) Modifier else Modifier.clickable { pick.value = if (pick.value == i) null else i }
            Column(touch.testTag("bar-row-$i").graphicsLayer { alpha = if (picked != null && picked != i) 0.4f else 1f }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(row.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.width(Spacing.s))
                    Text(row.text, style = MaterialTheme.typography.bodyMedium, color = if (row.value < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                }
                Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)) {
                    Box(Modifier.fillMaxWidth(kotlin.math.abs(row.value).toFloat() / max * progress.value).fillMaxHeight().clip(CircleShape)
                        // Each bar takes the next color of the series, so bars are told apart (UI-STA-001).
                        .background(if (row.value < 0) MaterialTheme.colorScheme.error else row.color ?: colors.getOrNull(i % colors.size.coerceAtLeast(1)) ?: color))
                }
            }
        }
    }
}

/** The color of a legend entry, readable by tests and accessibility tools. */
val LegendColor = androidx.compose.ui.semantics.SemanticsPropertyKey<Color>("LegendColor")
var androidx.compose.ui.semantics.SemanticsPropertyReceiver.legendColor by LegendColor

/** A small colored dot with its label, for chart legends. */
@Composable
fun LegendItem(color: Color, label: String, modifier: Modifier = Modifier) {
    Row(modifier.semantics(mergeDescendants = true) { legendColor = color }, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(Spacing.xs))
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
