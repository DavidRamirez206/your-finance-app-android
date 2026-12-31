package com.yourfinanceapp.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.streaks.domain.StreakRise
import com.yourfinanceapp.app.ui.theme.LocalThemeChoice
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.streak.Streaks
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val Warm = listOf(Color(0xFFFFD23F), Color(0xFFFF9F1C), Color(0xFFFF5A1F), Color(0xFFFF6F91))

/** The number over the theme's background: a deeper orange on the light one, so it reads (3:1 for large text). */
@Composable
private fun flameInk(): Color = if (MaterialTheme.colorScheme.background.luminance() > 0.5f) Color(0xFFD9480F) else Color(0xFFFF8A3D)

/** UI-STK-001: the streak in the bar of the home, next to the bell. A touch opens it big. */
@Composable
fun StreakInBar(stage: StreakStage, count: Int, onOpen: () -> Unit) {
    val says = streakTitle(count)
    Row(
        Modifier.testTag("home-streak").clip(CircleShape).clickable(role = Role.Button, onClick = onOpen).semantics { contentDescription = says }
            .heightIn(min = 48.dp).padding(horizontal = Spacing.s),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        // The big flame is this same one in the air: while it is away, its place stays empty.
        StreakFlame(count, Modifier.onGloballyPositioned { stage.bar = it.inRoot() }.graphicsLayer { alpha = if (stage.big == null) 1f else 0f }, size = 26.dp)
        TurningNumber(count, MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), MaterialTheme.colorScheme.onBackground)
    }
}

/** What the streak does over the home: the sparks and the bubble of each day, and the streak in the middle of the screen. */
@Composable
fun StreakOverlay(stage: StreakStage, onOpen: () -> Unit) {
    val moves = !LocalThemeChoice.current.reduceMotion
    var width by remember { mutableStateOf(0) }
    Box(Modifier.fillMaxSize().onGloballyPositioned { width = it.size.width }) {
        if (stage.big == null && stage.sparks.isRunning) {
            Canvas(Modifier.offset { IntOffset((stage.bar.center.x - 72.dp.toPx()).roundToInt(), (stage.bar.center.y - 72.dp.toPx()).roundToInt()) }.size(144.dp).testTag("streak-sparks")) {
                val p = stage.sparks.value
                drawCircle(Warm[1].copy(alpha = 0.5f * (1f - p)), size.minDimension / 2 * p, style = Stroke((4f * (1f - p) + 0.5f).dp.toPx()))
                embers(p, Embers.few, 5f)
            }
        }
        // It grows out of the flame, and goes back into it.
        val origin = TransformOrigin(0.72f, 0f)
        AnimatedContent(
            stage.told, Modifier.align(Alignment.TopEnd).offset { IntOffset(0, (stage.bar.bottom + 8.dp.toPx() - Spacing.m.toPx()).roundToInt()) },
            transitionSpec = {
                if (!moves) EnterTransition.None togetherWith ExitTransition.None
                else (scaleIn(spring(dampingRatio = 0.55f, stiffness = 380f), 0.2f, origin) + fadeIn(tween(120))) togetherWith
                    (scaleOut(tween(220), 0.3f, origin) + fadeOut(tween(200))) using SizeTransform(clip = false)
            },
            contentAlignment = Alignment.TopEnd, label = "streak told",
        ) { rise -> if (rise != null) Told(rise, moves, pointer = { width - Spacing.m.toPx() - stage.bar.center.x }, onOpen) }
        if (stage.big != null) Big(stage, moves)
    }
}

/** The bubble of a day that counted: how many in a row, and how far the next special day is. */
@Composable
private fun Told(rise: StreakRise, moves: Boolean, pointer: androidx.compose.ui.unit.Density.() -> Float, onOpen: () -> Unit) {
    // On the dark background a shadow does not tell it from the cards behind it: a lighter surface does.
    val paper = MaterialTheme.colorScheme.run { if (background.luminance() > 0.5f) surface else surfaceVariant }
    Surface(
        onOpen,
        // The room around it is for its shadow: what grows and fades is cut at its edges.
        Modifier.padding(Spacing.m).testTag("streak-told").semantics { liveRegion = LiveRegionMode.Polite }.drawBehind {
            val x = (size.width - pointer()).coerceIn(24.dp.toPx(), size.width - 24.dp.toPx())
            val half = 9.dp.toPx()
            drawPath(Path().apply { moveTo(x - half, 1f); lineTo(x, -half); lineTo(x + half, 1f); close() }, paper)
        },
        shape = RoundedCornerShape(20.dp), color = paper, contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 6.dp,
    ) {
        Column(Modifier.widthIn(max = 280.dp).width(IntrinsicSize.Max).padding(horizontal = Spacing.l, vertical = Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(if (rise.count == 1) stringResource(R.string.stk_first) else streakTitle(rise.count), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            NextSpecial(rise.count, moves)
        }
    }
}

/**
 * The streak in the middle of the screen: the flame flies there from the bar and, when it is closed or leaves by itself,
 * goes back to it. It celebrates a special day (BR-STK-004) or shows how the streak stands when the user asks for it.
 */
@Composable
private fun Big(stage: StreakStage, moves: Boolean) {
    val big = stage.big ?: return
    BackHandler { stage.close() }
    val count = stage.number ?: big.standing.count
    val title = streakTitle(count)
    val ground = MaterialTheme.colorScheme.background
    // Everything but the flame comes in when it is about to arrive.
    val rest = Modifier.graphicsLayer { val p = ((stage.flight.value - 0.45f) / 0.55f).coerceIn(0f, 1f); alpha = p; translationY = (1f - p) * 28.dp.toPx() }
    BoxWithConstraints(
        Modifier.fillMaxSize().testTag("streak-big").semantics { paneTitle = title }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = stringResource(R.string.action_close)) { stage.close() },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.matchParentSize().graphicsLayer { alpha = (stage.flight.value * 1.6f).coerceIn(0f, 1f) }.background(ground))
        val tall = maxHeight
        // The words take what they need and the flame what they leave, so a small screen cuts neither.
        Column(
            Modifier.safeDrawingPadding().padding(horizontal = Spacing.xl, vertical = Spacing.l),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            if (big.rise != null) Text(
                stringResource(R.string.stk_cheer), Modifier.zIndex(1f).then(rest).background(Color(0xFFFFF3B0), RoundedCornerShape(20.dp)).padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("streak-cheer"),
                color = Color(0xFF331405), fontWeight = FontWeight.Black, fontSize = 24.sp,
            )
            var place by remember { mutableStateOf(Offset.Unspecified) }
            BoxWithConstraints(Modifier.weight(1f, fill = false), contentAlignment = Alignment.Center) {
                val flame = minOf(tall * 0.24f, maxHeight / 1.4f).coerceIn(40.dp, 170.dp)
                // Room for its light, which it has only while it is lit.
                Spacer(Modifier.height(minOf(maxHeight, flame * if (count > 0) 2.2f else 1.5f)))
                if (moves) Rays(count > 0, Modifier.requiredSize(flame * 2.2f).graphicsLayer { alpha = stage.flight.value.coerceIn(0f, 1f) })
                if (stage.sparks.isRunning) Canvas(Modifier.requiredSize(flame * 2.2f)) { embers(stage.sparks.value, Embers.many, 9f) }
                StreakFlame(
                    count,
                    Modifier.onGloballyPositioned { place = it.inRoot().center }.graphicsLayer {
                        val p = stage.flight.value
                        val small = if (size.width > 0f) stage.bar.width / size.width else 1f
                        val scale = small + (1f - small) * p
                        scaleX = scale; scaleY = scale
                        if (place.isSpecified) {
                            val from = stage.bar.center - place
                            // Down first and then to the middle: it goes through the air, not along a line.
                            translationX = from.x * (1f - p * p)
                            translationY = from.y * (1f - p)
                        } else alpha = 0f
                    },
                    size = flame, lively = true,
                )
            }
            // As big as the screen lets it, whatever the size of the letters is.
            val figure = with(LocalDensity.current) { (tall * 0.085f).coerceIn(44.dp, 72.dp).toSp() }
            TurningNumber(count, TextStyle(fontSize = figure, fontWeight = FontWeight.Black), if (count > 0) flameInk() else MaterialTheme.colorScheme.onSurfaceVariant, rest.testTag("streak-number"))
            Column(
                rest.heightIn(max = tall * 0.5f).verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                if (count > 0) Column(Modifier.widthIn(max = 280.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.s)) { NextSpecial(count, moves) }
                Text(
                    stringResource(
                        when {
                            count == 0 -> R.string.stk_light
                            big.rise != null -> R.string.stk_rise_keep
                            !big.standing.counted -> R.string.stk_not_yet
                            else -> R.string.stk_how
                        },
                    ),
                    Modifier.testTag("streak-how"), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
                )
                if (big.rise == null) Text(
                    pluralStringResource(R.plurals.stk_best, big.standing.best, big.standing.best), Modifier.testTag("streak-longest"),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                )
                Text(
                    stringResource(R.string.stk_tap_to_close), Modifier.padding(top = Spacing.m), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun streakTitle(count: Int): String = if (count > 0) pluralStringResource(R.plurals.stk_days, count, count) else stringResource(R.string.stk_out)

/**
 * BR-STK-004: how much of the way between two special days a streak of [count] days had the day before, and has now. It is
 * all of it on a special day, which is when it gets there; the way to the next one begins the day after.
 */
internal fun wayToSpecial(count: Int): Pair<Float, Float> {
    val from = Streaks.lastSpecial(count - 1)
    val whole = (Streaks.nextSpecial(count - 1) - from).toFloat()
    return (count - 1 - from) / whole to (count - from) / whole
}

/** BR-STK-004: the way to the next special day. */
@Composable
private fun NextSpecial(count: Int, moves: Boolean) {
    val (before, now) = wayToSpecial(count)
    val filled = remember(count) { Animatable(if (moves) before else now) }
    LaunchedEffect(count) { if (moves) filled.animateTo(now, tween(700, delayMillis = 300, easing = FastOutSlowInEasing)) }
    Box(
        Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
            .drawBehind { drawRoundRect(Brush.horizontalGradient(Warm.take(3)), size = size.copy(width = size.width * filled.value), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2)) },
    )
    val next = Streaks.nextSpecial(count)
    Text(pluralStringResource(R.plurals.stk_next, next - count, next - count, next), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A number that turns to the next one as a counter does: the old one leaves upwards and the new one comes from below. */
@Composable
fun TurningNumber(value: Int, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    if (LocalThemeChoice.current.reduceMotion) return Text("$value", modifier, style = style, color = color, maxLines = 1)
    AnimatedContent(
        value, modifier,
        transitionSpec = {
            (slideInVertically(spring(dampingRatio = 0.6f, stiffness = 260f)) { it / 2 } + fadeIn(tween(160))) togetherWith
                (slideOutVertically(tween(240)) { -it / 2 } + fadeOut(tween(160))) using SizeTransform(clip = false)
        },
        label = "number",
    ) { Text("$it", style = style, color = color, maxLines = 1) }
}

/** Soft rays that turn slowly behind the flame; without a streak there is no light. */
@Composable
private fun Rays(lit: Boolean, modifier: Modifier) {
    if (!lit) return
    val turn by rememberInfiniteTransition(label = "rays").animateFloat(0f, 360f, infiniteRepeatable(tween(18_000, easing = LinearEasing)), label = "turn")
    Canvas(modifier) {
        val r = size.minDimension / 2
        drawCircle(Brush.radialGradient(listOf(Color(0x59FFB347), Color.Transparent), center, r), r, center)
        rotate(turn, center) {
            repeat(12) { i ->
                val a = Math.toRadians(i * 30.0)
                val b = Math.toRadians(i * 30.0 + 11)
                val ray = Path().apply { moveTo(center.x, center.y); lineTo(center.x + r * cos(a).toFloat(), center.y + r * sin(a).toFloat()); lineTo(center.x + r * cos(b).toFloat(), center.y + r * sin(b).toFloat()); close() }
                drawPath(ray, Brush.radialGradient(listOf(Color(0x4DFFD23F), Color.Transparent), center, r))
            }
        }
    }
}

/** Where each spark goes: its angle, how far and its color. */
private class Embers(count: Int) {
    val all = List(count) { i -> Triple(Math.toRadians(i * 360.0 / count + i * 37 % 13), 0.55f + (i * 53 % 45) / 100f, Warm[i % Warm.size]) }

    companion object {
        val few = Embers(14)
        val many = Embers(30)
    }
}

/** Sparks thrown out from the flame that fall and fade as [p] goes from 0 to 1. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.embers(p: Float, embers: Embers, thick: Float) {
    if (p >= 1f) return
    val reach = size.minDimension / 2
    embers.all.forEach { (angle, speed, color) ->
        val far = reach * speed * p
        val at = Offset(center.x + far * cos(angle).toFloat(), center.y + far * sin(angle).toFloat() + reach * 0.45f * p * p)
        drawCircle(color.copy(alpha = 1f - p), (thick * (1f - p * 0.6f)).dp.toPx() / 2, at)
    }
}

/** Where it is in the root, also when a parent cuts it. */
private fun LayoutCoordinates.inRoot() = Rect(positionInRoot(), size.toSize())
