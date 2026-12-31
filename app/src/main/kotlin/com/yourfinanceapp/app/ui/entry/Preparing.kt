package com.yourfinanceapp.app.ui.entry

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.theme.LocalThemeChoice
import com.yourfinanceapp.app.ui.theme.Palettes
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.theme.hex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withTimeoutOrNull

/** The first download of an account on this phone (DEC-322): how much of it is here, from 0 to 1. */
class Download(
    val fraction: Float = 0f,
    /** No answer for now: the connection or the server is away. */
    val waiting: Boolean = false,
    /** Goes into the app with the part that is here; null while nothing is. */
    val onEnter: (() -> Unit)? = null,
    /** The bar has reached 100 %. */
    val onFull: () -> Unit = {},
)

/**
 * FR-AUT-017: the first download of the account on this phone, with how much of it is here ([arriving]), until the bar has filled
 * or the user goes in with a part of it; null from then on, and always on a phone that has the data already. [idle] tells when
 * nothing is being brought. Meanwhile [prepare] reads what the app opens with, so it comes whole and not in parts.
 */
@Composable
fun firstDownload(arriving: Float?, idle: Flow<Boolean>, prepare: suspend () -> Unit = {}): Download? {
    var over by rememberSaveable { mutableStateOf(false) }
    var begun by remember { mutableStateOf(false) }
    if (over || (arriving == null && !begun)) return null
    SideEffect { begun = true }
    val still by idle.collectAsState(false)
    var waiting by remember { mutableStateOf(false) }
    // Between one try and the next there is always a moment without any.
    LaunchedEffect(still) {
        if (still) delay(WAITING_AFTER_MS)
        waiting = still
    }
    val whole = arriving == null
    var going by remember { mutableStateOf(false) }
    var prepared by remember { mutableStateOf(false) }
    LaunchedEffect(whole || going) {
        if (!whole && !going) return@LaunchedEffect
        withTimeoutOrNull(PREPARE_MS) { prepare() }
        prepared = true
    }
    LaunchedEffect(prepared, going) { if (prepared && going) over = true }
    return Download(arriving ?: 1f, waiting && !whole, onEnter = { going = true }, onFull = { going = true })
}

/**
 * UI-AUT-004, DEC-322: the first time an account is used on this phone, while its data arrives: a coin climbs some bars and
 * another bar goes from 0 to 100 %. Without an answer it says so, and the user may go in with what is here.
 */
@Composable
internal fun Preparing(download: Download, /** Where the bar starts. */ from: Float = download.fraction) {
    val still = LocalThemeChoice.current.reduceMotion
    val bar = remember { Animatable(from) }
    LaunchedEffect(download.fraction) {
        val whole = download.fraction >= 1f
        if (still) bar.snapTo(download.fraction) else bar.animateTo(download.fraction, tween(if (whole) LAST_MS else FILL_MS, easing = LinearOutSlowInEasing))
        if (whole) {
            delay(FULL_MS)
            download.onFull()
        }
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.l)) {
        ClimbingCoin(Modifier.size(220.dp, 190.dp).testTag("preparing"))
        Text(stringResource(R.string.entry_preparing), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Row(Modifier.widthIn(max = 320.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.m), verticalAlignment = Alignment.CenterVertically) {
            LinearProgressIndicator(
                { bar.value }, Modifier.weight(1f).height(10.dp).clip(CircleShape).testTag("preparing-bar"),
                color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceVariant, gapSize = 0.dp, drawStopIndicator = {},
            )
            Percent { bar.value }
        }
        if (download.waiting) {
            Text(
                stringResource(R.string.entry_preparing_waiting), Modifier.testTag("preparing-waiting"),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            )
            download.onEnter?.let { QuietButton(stringResource(R.string.entry_preparing_enter), it, Modifier.testTag("preparing-enter")) }
        }
    }
}

/** On its own, so only the figure is written again while the bar moves. */
@Composable
private fun Percent(fraction: () -> Float) {
    val percent by remember { derivedStateOf { (fraction() * 100).toInt() } }
    // As wide as 100 % from the start: the bar keeps its length.
    Text(
        stringResource(R.string.home_percent, percent.toString()), Modifier.widthIn(min = 52.dp).testTag("preparing-percent"),
        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"), textAlign = TextAlign.End, maxLines = 1,
    )
}

/** About what a page takes to come: the bar keeps moving from one to the next. */
private const val FILL_MS = 900
private const val LAST_MS = 350

private const val WAITING_AFTER_MS = 4_000L

/** The longest the full bar waits for what the app opens with; the rest is seen coming. */
private const val PREPARE_MS = 1_500L

/** What 100 % is seen. */
private const val FULL_MS = 200L

/** A coin that climbs some bars, each a little higher than the one before, and starts over; the bars give in under it. With "remove animations" it rests on the last one. */
@Composable
private fun ClimbingCoin(modifier: Modifier) {
    val choice = LocalThemeChoice.current
    val colors = remember(choice) { Palettes.series(choice.feminine, choice.dark, choice.darkIconColors).take(Climb.BARS).map { hex(it) } }
    val gold = if (choice.feminine) Color(0xFFFBC77C) else Color(0xFFFFC933)
    val ground = MaterialTheme.colorScheme.surfaceVariant
    val moment = if (choice.reduceMotion) null else rememberInfiniteTransition(label = "climb")
        .animateFloat(0f, Climb.LOOP_MS, infiniteRepeatable(tween(Climb.LOOP_MS.toInt(), easing = LinearEasing)), label = "moment")
    Canvas(modifier) {
        val now = moment?.value ?: Climb.REST_MS
        val slot = size.width / Climb.BARS
        val floor = size.height * 0.96f
        val tall = size.height * 0.60f
        drawRoundRect(ground, Offset(0f, floor), Size(size.width, size.height * 0.04f), CornerRadius(size.height * 0.02f))
        colors.forEachIndexed { i, color -> bar(color, slot * i + slot * 0.16f, slot * 0.68f, floor, tall * Climb.height(i, now)) }
        val coin = Climb.coin(now)
        val radius = slot * 0.30f
        val at = Offset(slot * (coin.x + 0.5f), floor - tall * coin.y - radius)
        if (coin.shine > 0f) sparks(gold, at, radius, coin.shine)
        coin(gold, at, radius, coin.turn)
    }
}

private fun DrawScope.bar(color: Color, x: Float, width: Float, floor: Float, height: Float) {
    val round = CornerRadius(width * 0.34f)
    val shape = Path().apply { addRoundRect(RoundRect(Rect(x, floor - height, x + width, floor), topLeft = round, topRight = round, bottomRight = CornerRadius.Zero, bottomLeft = CornerRadius.Zero)) }
    drawPath(shape, Brush.verticalGradient(listOf(lerp(color, Color.White, 0.22f), color), floor - height, floor))
}

/** Seen from its side while it turns, as a coin tossed in the air. */
private fun DrawScope.coin(gold: Color, at: Offset, radius: Float, turn: Float) {
    val dark = lerp(gold, Color(0xFF8A4B00), 0.45f)
    withTransform({ scale(maxOf(0.12f, abs(cos(turn * PI).toFloat())), 1f, at) }) {
        drawCircle(dark, radius, at)
        drawCircle(gold, radius * 0.9f, at)
        drawCircle(lerp(gold, Color.White, 0.35f), radius * 0.68f, at, style = Stroke(radius * 0.1f))
        // A sparkle and not the sign of a currency: each user has theirs.
        drawPath(sparkle(at, radius * 0.42f), dark)
    }
}

private fun sparkle(at: Offset, r: Float) = Path().apply {
    moveTo(at.x, at.y - r)
    quadraticTo(at.x, at.y, at.x + r, at.y)
    quadraticTo(at.x, at.y, at.x, at.y + r)
    quadraticTo(at.x, at.y, at.x - r, at.y)
    quadraticTo(at.x, at.y, at.x, at.y - r)
    close()
}

private fun DrawScope.sparks(gold: Color, at: Offset, radius: Float, shine: Float) {
    repeat(8) { i ->
        val angle = i * PI / 4 + PI / 8
        val away = radius * (1.2f + 1.1f * shine)
        drawCircle(gold.copy(alpha = 1f - shine), radius * 0.14f * (1.2f - shine), at + Offset(away * cos(angle).toFloat(), away * sin(angle).toFloat()))
    }
}

/** Where the coin and the bars are at each moment of a climb, in bars across and in heights of the tallest one. */
internal object Climb {
    const val BARS = 5

    /** One hop to the next bar, the leap back to the first, and what it stays on the last one. */
    private const val HOP_MS = 430f
    private const val TOP_MS = 620f
    private const val BACK_MS = 720f
    private const val UP_MS = HOP_MS * (BARS - 1)
    const val LOOP_MS = UP_MS + TOP_MS + BACK_MS

    /** At rest on the last bar. */
    const val REST_MS = UP_MS + TOP_MS - 1f

    private val heights = floatArrayOf(0.30f, 0.44f, 0.58f, 0.76f, 1f)

    class Coin(val x: Float, val y: Float, /** Half turns. */ val turn: Float, /** From 0 to 1 while it shines on the last bar. */ val shine: Float)

    /** When the coin lands on each bar, in the loop that starts on the first one. */
    private fun landing(bar: Int): Float = if (bar == 0) 0f else HOP_MS * bar

    /** The height of a bar: it gives in when the coin lands and comes back, a little past its height, before it stops. */
    fun height(bar: Int, now: Float): Float {
        val since = now - landing(bar)
        if (since < 0f) return heights[bar]
        val give = 0.16f * exp(-since / 130f) * cos(since / 62f)
        return heights[bar] * (1f - give * minOf(1f, since / 40f))
    }

    fun coin(now: Float): Coin {
        if (now < UP_MS) {
            val from = (now / HOP_MS).toInt()
            return hop(from, from + 1, (now - from * HOP_MS) / HOP_MS, over = 0.26f, turns = 1f)
        }
        val top = now - UP_MS
        if (top < TOP_MS) return Coin(BARS - 1f, height(BARS - 1, now), 0f, shine = (top / TOP_MS).coerceIn(0f, 1f))
        return hop(BARS - 1, 0, (top - TOP_MS) / BACK_MS, over = 0.34f, turns = 2f)
    }

    /** From one bar to another in an arc that passes [over] the higher of both; it stays a moment on the one it leaves. */
    private fun hop(from: Int, to: Int, part: Float, over: Float, turns: Float): Coin {
        val fly = ((part - STAY) / (1f - STAY)).coerceIn(0f, 1f)
        val a = heights[from]
        val b = heights[to]
        val peak = maxOf(a, b) + over
        // The parabola through both bars whose highest point is the peak.
        val rise = sqrt(peak - a)
        val fall = sqrt(peak - b)
        val way = fly * (rise + fall) - rise
        val y = if (fly == 0f) height(from, if (from == BARS - 1) UP_MS + TOP_MS else landing(from) + part * HOP_MS) else peak - way * way
        return Coin(from + (to - from) * fly, y, turns * fly, shine = 0f)
    }

    private const val STAY = 0.18f
}
