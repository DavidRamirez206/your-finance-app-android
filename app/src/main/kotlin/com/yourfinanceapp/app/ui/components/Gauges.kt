package com.yourfinanceapp.app.ui.components

import androidx.compose.foundation.layout.height
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.common.Labels
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.theme.LocalThemeChoice
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.theme.pressBounce
import com.yourfinanceapp.rules.statistics.Band
import com.yourfinanceapp.rules.statistics.Gauge
import com.yourfinanceapp.rules.statistics.GaugeKind

/**
 * Status colors of the three bands: low, medium and good always read warm to fresh, in the tones of each
 * theme (the feminine one in its rose, peach and mint).
 */
fun bandColors(feminine: Boolean): Map<Band, Color> =
    if (feminine) mapOf(Band.LOW to Color(0xFFE8577E), Band.MEDIUM to Color(0xFFF7B267), Band.GOOD to Color(0xFF56C596))
    else mapOf(Band.LOW to Color(0xFFF08C2E), Band.MEDIUM to Color(0xFFF2C230), Band.GOOD to Color(0xFF3BB273))

@Composable
fun GaugeDial(gauge: Gauge, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val reduce = LocalThemeChoice.current.reduceMotion
    val bands = bandColors(LocalThemeChoice.current.feminine)
    val target = when (gauge.band) { Band.LOW -> 1f / 6; Band.MEDIUM -> 0.5f; Band.GOOD -> 5f / 6; null -> 0f }
    // DEC-322: when the app opens the needle goes from zero to its place.
    val arrival = arriving()
    var aim by remember { androidx.compose.runtime.mutableFloatStateOf(if (arrival == null) target else 0f) }
    androidx.compose.runtime.LaunchedEffect(target) { if (aim != target) arrival?.takeIf { !it.over }?.turn(); aim = target }
    val position by animateFloatAsState(aim, if (reduce) spring(stiffness = Spring.StiffnessHigh) else spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessLow), label = "needle")
    val track = MaterialTheme.colorScheme.surfaceVariant
    val needle = MaterialTheme.colorScheme.onSurface
    val name = stringResource(Labels.gauge(gauge.kind))
    val value = gaugeValue(gauge)
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Column(
        modifier.clip(MaterialTheme.shapes.medium).pressBounce(interaction)
            .clickable(interaction, indication = androidx.compose.material3.ripple(), onClick = onClick)
            .padding(Spacing.s).semantics { contentDescription = "$name, $value" }.testTag("gauge-${gauge.kind.name.lowercase()}"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // The needle's hub sits on the arc's baseline; room below it keeps it clear of the value.
        Canvas(Modifier.width(88.dp).height(56.dp)) {
            val stroke = size.width * 0.11f
            val arc = Size(size.width - stroke, size.width - stroke)
            val topLeft = Offset(stroke / 2, stroke / 2)
            if (gauge.available) {
                listOf(Band.LOW, Band.MEDIUM, Band.GOOD).forEachIndexed { i, band ->
                    drawArc(bands.getValue(band), 180f + i * 60f + 1.5f, 57f, false, topLeft, arc, style = Stroke(stroke, cap = StrokeCap.Butt))
                }
                val angle = Math.toRadians(180.0 + 180.0 * position)
                val center = Offset(size.width / 2, size.width / 2)
                val length = size.width / 2 - stroke * 1.4f
                drawLine(needle, center, Offset(center.x + (length * kotlin.math.cos(angle)).toFloat(), center.y + (length * kotlin.math.sin(angle)).toFloat()), strokeWidth = stroke * 0.35f, cap = StrokeCap.Round)
                drawCircle(needle, stroke * 0.45f, center)
            } else {
                drawArc(track, 180f, 180f, false, topLeft, arc, style = Stroke(stroke, cap = StrokeCap.Round))
            }
        }
        androidx.compose.foundation.layout.Spacer(Modifier.height(Spacing.xs))
        Text(value, Modifier.rising(), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        // Every name sits right under its own dial, centered, on up to two lines, so the rows line up.
        Text(name, Modifier.fillMaxWidth().heightIn(min = 32.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** Months for balance, a ratio for outlook, a percentage for the rest (BR-STA-014). */
@Composable
fun gaugeValue(gauge: Gauge): String {
    val display = LocalDisplay.current
    val value = gauge.value ?: return stringResource(when (gauge.kind) {
        // DEC-169: the cushion needs a complete month of expenses to know the usual month.
        GaugeKind.BALANCE -> R.string.gauge_cushion_waiting
        // DEC-180: nothing lent or no debt payments is nothing pending, not missing data.
        GaugeKind.RECEIVABLES, GaugeKind.PAYABLES -> R.string.gauge_nothing_pending
        else -> R.string.home_no_data
    })
    return when (gauge.kind) {
        GaugeKind.BALANCE -> stringResource(R.string.home_months, display.decimal(value))
        GaugeKind.OUTLOOK -> stringResource(R.string.home_times, display.decimal(value))
        else -> stringResource(R.string.home_percent, display.decimal(value, 0))
    }
}


/** The gauges in three equal columns; a short last row stays centered under the others. */
@Composable
fun GaugeGrid(gauges: List<Gauge>, onGauge: (Gauge) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Spacing.xs)) {
        gauges.chunked(3).forEach { row ->
            androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                val empty = 3 - row.size
                if (empty > 0) androidx.compose.foundation.layout.Spacer(Modifier.weight(empty / 2f))
                row.forEach { gauge -> GaugeDial(gauge, Modifier.weight(1f)) { onGauge(gauge) } }
                if (empty > 0) androidx.compose.foundation.layout.Spacer(Modifier.weight(empty / 2f))
            }
        }
    }
}
