package com.yourfinanceapp.app.ui.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

/** ADR-0033: playful springs; with "remove animations" on, every change is instant. */
object Motion {
    fun <T> bouncy(reduce: Boolean) = if (reduce) snap<T>() else spring<T>(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)
    fun <T> smooth(reduce: Boolean) = if (reduce) snap<T>() else spring<T>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)

    /** How much a pressed control shrinks before it bounces back. */
    const val PRESSED_SCALE = 0.94f
}

/** A control that sinks when pressed and bounces back on release (ADR-0033). */
@Composable
fun Modifier.pressBounce(interaction: MutableInteractionSource): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val reduce = LocalThemeChoice.current.reduceMotion
    val scale by animateFloatAsState(if (pressed) Motion.PRESSED_SCALE else 1f, Motion.bouncy(reduce), label = "press")
    return graphicsLayer { scaleX = scale; scaleY = scale }
}
