package com.yourfinanceapp.app.ui.common

import com.yourfinanceapp.app.ui.components.HIDDEN_AMOUNT
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import com.yourfinanceapp.app.ui.components.AmountText
import com.yourfinanceapp.app.ui.theme.Ink
import com.yourfinanceapp.rules.money.NumberFormat
import java.math.BigDecimal
import java.math.RoundingMode

/** How figures are shown for the signed-in user: number format (BR-SET-003), hidden amounts (BR-SET-002), local currency. */
data class Display(
    val format: NumberFormat = NumberFormat.COMMA_DOT,
    val hideAmounts: Boolean = false,
    val localCurrency: String = "USD",
    val language: String = "en",
) {
    /** "1,234.56 USD": the code after the figure, without cents where nobody uses them (BR-XCT-023). */
    fun money(minor: Long, currency: String): String = format.money(minor, currency)

    /** [money] inside a sentence, masked while amounts are hidden (BR-SET-002). */
    fun shown(minor: Long, currency: String): String = if (hideAmounts) HIDDEN_AMOUNT else money(minor, currency)

    /** BR-XCT-022: the figure alone, whole and then ever shorter, for where there is little room; masked while amounts are hidden. */
    fun shorter(minor: Long): List<String> = if (hideAmounts) listOf(HIDDEN_AMOUNT) else format.shorter(minor, localCurrency)

    /** A decimal rounded half away from zero only to show it (ADR-0003), with the user's decimal separator. */
    fun decimal(value: BigDecimal, places: Int = 1): String =
        value.setScale(places, RoundingMode.HALF_UP).toPlainString().replace('.', format.decimal)
}

val LocalDisplay = staticCompositionLocalOf { Display() }

/** An amount in [currency], masked while amounts are hidden. */
@Composable
fun Money(minor: Long, currency: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.titleMedium, color: Color = MaterialTheme.colorScheme.onSurface) {
    val display = LocalDisplay.current
    AmountText(display.money(minor, currency), display.hideAmounts, modifier, style, color)
}

/** A stored "#rrggbb" color; a malformed value falls back to [fallback] instead of failing. */
fun colorOf(hex: String?, fallback: Color): Color = runCatching { Color(Ink.parse(hex!!) or 0xFF000000.toInt()) }.getOrDefault(fallback)
