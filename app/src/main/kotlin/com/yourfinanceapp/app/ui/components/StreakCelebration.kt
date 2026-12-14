package com.yourfinanceapp.app.ui.components

import kotlinx.coroutines.launch
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.streaks.domain.StreakRise
import com.yourfinanceapp.app.ui.theme.LocalThemeChoice
import com.yourfinanceapp.app.ui.theme.Spacing
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.sin

private val Orange = Color(0xFFFF7A1A)
private val Sparks = listOf(Color(0xFFFFD23F), Color(0xFFFF9F1C), Color(0xFFFF5A1F), Color(0xFFFF6F91), Color(0xFFFFF3B0))

/**
 * A streak that went up fills the screen (UI-STK-001): the flame lights up and jumps over a turning burst of
 * light, sparks fly, the number counts up and the flame cheers "u-juuu" ([onCheer] plays the sounds). A touch
 * anywhere, or back, closes it and the small streak stays where it always is. With reduce motion it is still.
 */
@Composable
fun StreakCelebration(rise: StreakRise, onCheer: () -> Unit, onDismiss: () -> Unit) {
    val reduce = LocalThemeChoice.current.reduceMotion
    val done by rememberUpdatedState(onDismiss)
    // Closing fades the screen out and shrinks it a little; with reduce motion it closes at once.
    val fade = remember(rise) { Animatable(1f) }
    val closing = androidx.compose.runtime.rememberCoroutineScope()
    var leaving by remember(rise) { mutableStateOf(false) }
    fun dismiss() {
        if (leaving) return
        leaving = true
        if (reduce) done() else closing.launch { fade.animateTo(0f, tween(320, easing = LinearEasing)); done() }
    }
    BackHandler { dismiss() }
    // The flame starts one below so it jumps (and lights up when the streak was out) as the screen opens.
    // Only a real rise counts up; seeing the streak again keeps the day's number.
    var shown by remember(rise) { mutableIntStateOf(if (reduce || rise.replay) rise.count else (rise.count - 1).coerceAtLeast(0)) }
    var talking by remember(rise) { mutableStateOf(reduce) }
    val entrance = remember(rise) { Animatable(if (reduce) 1f else 0.2f) }
    val sparks = remember(rise) { Animatable(0f) }
    LaunchedEffect(rise) {
        onCheer()
        if (reduce) return@LaunchedEffect
        entrance.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow))
        shown = rise.count
        talking = true
        sparks.animateTo(1f, tween(1400, easing = LinearEasing))
    }
    Box(
        Modifier.fillMaxSize()
            .graphicsLayer { alpha = fade.value; val k = 0.92f + 0.08f * fade.value; scaleX = k; scaleY = k }
            .background(Brush.verticalGradient(listOf(Color(0xF21A0E05), Color(0xF2331405))))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { dismiss() }
            .testTag("streak-celebration"),
        contentAlignment = Alignment.Center,
    ) {
        if (!reduce) Burst(Modifier.size(420.dp))
        if (!reduce) SparkShower(sparks.value, Modifier.size(380.dp))
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.m), modifier = Modifier.padding(Spacing.xl)) {
            AnimatedVisibility(talking, enter = scaleIn(spring(dampingRatio = Spring.DampingRatioHighBouncy)) + fadeIn()) {
                Text(
                    stringResource(R.string.stk_cheer), color = Color(0xFF331405), fontWeight = FontWeight.Black, fontSize = 26.sp,
                    modifier = Modifier.background(Color(0xFFFFF3B0), RoundedCornerShape(20.dp)).padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("streak-cheer"),
                )
            }
            StreakFlame(shown, Modifier.graphicsLayer { scaleX = entrance.value; scaleY = entrance.value }, size = 170.dp)
            Text("${if (reduce || rise.replay) rise.count else countUp(shown, rise.count)}", color = Orange, fontSize = 84.sp, fontWeight = FontWeight.Black, modifier = Modifier.testTag("streak-celebration-count"))
            Text(
                if (rise.friend == null) pluralStringResource(R.plurals.stk_rise_mine, rise.count, rise.count)
                else pluralStringResource(R.plurals.stk_rise_friend, rise.count, rise.count, rise.friend),
                color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
            )
            Text(stringResource(R.string.stk_rise_keep), color = Color(0xFFFFD9B8), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            Text(stringResource(R.string.stk_tap_to_close), color = Color(0x99FFFFFF), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = Spacing.l))
        }
    }
}

/** The number climbs to [target] once the flame has jumped. */
@Composable
private fun countUp(shown: Int, target: Int): Int {
    var value by remember(target) { mutableIntStateOf((target - 1).coerceAtLeast(0)) }
    LaunchedEffect(shown) { if (shown == target) { delay(120); value = target } }
    return value
}

/** Soft rays turning slowly behind the flame. */
@Composable
private fun Burst(modifier: Modifier) {
    val turn by rememberInfiniteTransition(label = "burst").animateFloat(0f, 360f, infiniteRepeatable(tween(16_000, easing = LinearEasing)), label = "turn")
    Canvas(modifier) {
        val c = center
        val r = size.minDimension / 2
        drawCircle(Brush.radialGradient(listOf(Color(0x66FFB347), Color.Transparent), c, r), r, c)
        rotate(turn, c) {
            repeat(12) { i ->
                val a = Math.toRadians(i * 30.0)
                val b = Math.toRadians(i * 30.0 + 11)
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(c.x, c.y)
                    lineTo(c.x + r * cos(a).toFloat(), c.y + r * sin(a).toFloat())
                    lineTo(c.x + r * cos(b).toFloat(), c.y + r * sin(b).toFloat())
                    close()
                }
                drawPath(path, Brush.radialGradient(listOf(Color(0x40FFD23F), Color.Transparent), c, r))
            }
        }
    }
}

/** Sparks thrown out from the flame that fall and fade; [p] goes from 0 to 1 once. */
@Composable
private fun SparkShower(p: Float, modifier: Modifier) {
    val seeds = remember { List(28) { i -> Triple(i * 360f / 28 + (i * 37 % 13), 0.55f + (i * 53 % 45) / 100f, Sparks[i % Sparks.size]) } }
    Canvas(modifier) {
        if (p <= 0f || p >= 1f) return@Canvas
        val c = center
        val reach = size.minDimension / 2
        seeds.forEach { (angle, speed, color) ->
            val a = Math.toRadians(angle.toDouble())
            val d = reach * speed * p
            val fall = reach * 0.5f * p * p
            val at = Offset(c.x + d * cos(a).toFloat(), c.y + d * sin(a).toFloat() + fall)
            drawCircle(color.copy(alpha = 1f - p), (7f * (1f - p * 0.6f)).dp.toPx() / 2, at)
        }
    }
}
