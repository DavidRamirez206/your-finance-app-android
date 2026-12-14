package com.yourfinanceapp.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yourfinanceapp.app.ui.theme.LocalThemeChoice
import com.yourfinanceapp.app.ui.theme.Spacing

/** The flame's colors (DEC-162): warm when lit, only black, white and gray when out; the same in every theme. */
private object FlameColors {
    val litOuter = listOf(Color(0xFFFF9F1C), Color(0xFFFF5A1F))
    val litInner = listOf(Color(0xFFFFF3B0), Color(0xFFFFD23F))
    val outOuter = listOf(Color(0xFF8A8A8A), Color(0xFF3C3C3C))
    val outInner = listOf(Color(0xFFE6E6E6), Color(0xFFB0B0B0))
    val pupil = Color(0xFF1E1E1E)
    val blush = Color(0x66FF6F91)
}

/**
 * The streak mascot (DEC-162, UI-STK-001): a friendly flame with eyes. Lit while [count] is above 0, with a
 * gentle sway and blinks; when [count] goes up while shown it jumps once and [onRise] is called (the caller plays
 * the streak sound). At 0 it is out: gray and sad. With reduce motion on it stays still and never jumps.
 */
@Composable
fun StreakFlame(count: Int, modifier: Modifier = Modifier, size: Dp = 48.dp, onRise: () -> Unit = {}) {
    val lit = count > 0
    val reduce = LocalThemeChoice.current.reduceMotion
    val jump = remember { Animatable(0f) }
    var previous by remember { mutableIntStateOf(count) }
    val rise by rememberUpdatedState(onRise)
    LaunchedEffect(count) {
        val went = count > previous
        previous = count
        if (!went) return@LaunchedEffect
        rise()
        if (!reduce) {
            jump.snapTo(0f)
            jump.animateTo(1f, tween(650, easing = LinearEasing))
            jump.snapTo(0f)
        }
    }
    val idle = if (lit && !reduce) idleMotion() else null
    Canvas(
        modifier.size(size, size * 1.2f).testTag("streak-flame")
            .semantics { stateDescription = if (lit) "lit" else "out" }
            .graphicsLayer {
                val p = jump.value
                // Squash before take-off, stretch in the air, squash on landing.
                val lift = if (p in 0.15f..0.85f) kotlin.math.sin((p - 0.15f) / 0.7f * Math.PI).toFloat() else 0f
                translationY = -lift * this.size.height * 0.35f
                val squash = when {
                    p == 0f -> 0f
                    p < 0.15f -> -0.15f * (p / 0.15f)
                    p > 0.85f -> -0.12f * kotlin.math.sin((p - 0.85f) / 0.15f * Math.PI).toFloat()
                    else -> 0.08f * lift
                }
                scaleY = 1f + squash + (idle?.breath?.value ?: 0f)
                scaleX = 1f - squash * 0.6f
                rotationZ = idle?.sway?.value ?: 0f
                transformOrigin = TransformOrigin(0.5f, 1f)
            },
    ) {
        val w = this.size.width
        val h = this.size.height
        val outer = if (lit) FlameColors.litOuter else FlameColors.outOuter
        val inner = if (lit) FlameColors.litInner else FlameColors.outInner
        drawPath(flame(w, h), Brush.verticalGradient(outer))
        withTransform({ scale(0.62f, 0.62f, Offset(w * 0.5f, h * 0.98f)) }) {
            drawPath(flame(w, h), Brush.verticalGradient(inner))
        }
        face(lit, idle?.blink?.value ?: 1f)
    }
}

/** A flame and its number, as the streaks are shown (FR-STK-001, FR-STK-002). */
@Composable
fun StreakBadge(count: Int, modifier: Modifier = Modifier, size: Dp = 32.dp, onRise: () -> Unit = {}) {
    Row(
        modifier.semantics(mergeDescendants = true) { contentDescription = "$count" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        StreakFlame(count, size = size, onRise = onRise)
        Text("$count", style = MaterialTheme.typography.titleMedium, color = if (count > 0) Color(0xFFFF7A1A) else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private class Idle(val sway: State<Float>, val breath: State<Float>, val blink: State<Float>)

@Composable
private fun idleMotion(): Idle {
    val t = rememberInfiniteTransition(label = "flame")
    val sway = t.animateFloat(-3f, 3f, infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "sway")
    val breath = t.animateFloat(-0.02f, 0.04f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "breath")
    val blink = t.animateFloat(
        1f, 1f,
        infiniteRepeatable(keyframes { durationMillis = 3600; 1f at 3300; 0.1f at 3420; 1f at 3540 }),
        label = "blink",
    )
    return remember(t) { Idle(sway, breath, blink) }
}

/** The flame's outline: a round body with a tall tip and a smaller tongue on the left. */
private fun flame(w: Float, h: Float) = Path().apply {
    fun x(v: Float) = v * w
    fun y(v: Float) = v * h / 1.2f
    moveTo(x(0.5f), y(1.17f))
    cubicTo(x(0.17f), y(1.17f), x(0.03f), y(0.94f), x(0.08f), y(0.66f))
    cubicTo(x(0.11f), y(0.48f), x(0.24f), y(0.40f), x(0.27f), y(0.22f))
    cubicTo(x(0.38f), y(0.31f), x(0.43f), y(0.40f), x(0.45f), y(0.47f))
    cubicTo(x(0.48f), y(0.28f), x(0.57f), y(0.12f), x(0.66f), y(0.02f))
    cubicTo(x(0.73f), y(0.24f), x(0.97f), y(0.43f), x(0.94f), y(0.74f))
    cubicTo(x(0.92f), y(1.0f), x(0.78f), y(1.17f), x(0.5f), y(1.17f))
    close()
}

/** Eyes, cheeks and mouth: a smile when lit, a sad face when out. */
private fun DrawScope.face(lit: Boolean, open: Float) {
    val w = size.width
    val h = size.height
    val eyeY = h * 0.70f
    val eyeR = w * 0.085f
    listOf(0.37f, 0.63f).forEach { ex ->
        val c = Offset(w * ex, eyeY)
        withTransform({ scale(1f, open, c) }) {
            drawCircle(Color.White, eyeR, c)
            // Lit eyes look up and a little to the side; sad eyes look down.
            val look = if (lit) Offset(w * 0.012f, -h * 0.012f) else Offset(0f, h * 0.02f)
            drawCircle(FlameColors.pupil, eyeR * 0.58f, c + look)
            drawCircle(Color.White, eyeR * 0.2f, c + look + Offset(-eyeR * 0.22f, -eyeR * 0.25f))
        }
    }
    val stroke = Stroke(width = w * 0.04f, cap = StrokeCap.Round)
    if (lit) {
        drawCircle(FlameColors.blush, w * 0.06f, Offset(w * 0.26f, h * 0.80f))
        drawCircle(FlameColors.blush, w * 0.06f, Offset(w * 0.74f, h * 0.80f))
        drawArc(FlameColors.pupil, 20f, 140f, false, Offset(w * 0.42f, h * 0.74f), Size(w * 0.16f, h * 0.09f), style = stroke)
    } else {
        // Sad brows and a frown.
        // Sad brows rise toward the middle (lowered toward the middle would read as angry), and one tear.
        drawLine(FlameColors.pupil, Offset(w * 0.27f, h * 0.635f), Offset(w * 0.42f, h * 0.595f), stroke.width, StrokeCap.Round)
        drawLine(FlameColors.pupil, Offset(w * 0.73f, h * 0.635f), Offset(w * 0.58f, h * 0.595f), stroke.width, StrokeCap.Round)
        drawCircle(Color.White, w * 0.035f, Offset(w * 0.30f, h * 0.81f))
        drawArc(FlameColors.pupil, 200f, 140f, false, Offset(w * 0.42f, h * 0.83f), Size(w * 0.16f, h * 0.08f), style = stroke)
    }
}
