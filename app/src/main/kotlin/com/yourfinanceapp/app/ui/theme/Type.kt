package com.yourfinanceapp.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.yourfinanceapp.app.R

/** DEC-131: Plus Jakarta Sans, one variable file per style, falling back to the system's sans-serif. */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
val PlusJakartaSans: FontFamily = FontFamily(
    listOf(300, 400, 500, 600, 700, 800).flatMap { weight ->
        listOf(
            Font(R.font.plus_jakarta_sans, FontWeight(weight), FontStyle.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(weight))),
            Font(R.font.plus_jakarta_sans_italic, FontWeight(weight), FontStyle.Italic, variationSettings = FontVariation.Settings(FontVariation.weight(weight))),
        )
    },
)

private fun style(size: Int, line: Int, weight: Int, tracking: Double = 0.0) =
    TextStyle(fontFamily = PlusJakartaSans, fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight(weight), letterSpacing = tracking.sp)

/** One type scale for the whole app; amounts use tabular figures so they do not jump while animating. */
val AppTypography = Typography(
    displayLarge = style(48, 56, 800, -0.5), displayMedium = style(40, 48, 800, -0.25), displaySmall = style(32, 40, 700),
    headlineLarge = style(28, 36, 700), headlineMedium = style(24, 32, 700), headlineSmall = style(20, 28, 700),
    titleLarge = style(18, 26, 700), titleMedium = style(16, 24, 600), titleSmall = style(14, 20, 600),
    bodyLarge = style(16, 24, 400), bodyMedium = style(14, 20, 400), bodySmall = style(12, 16, 400),
    labelLarge = style(14, 20, 700, 0.1), labelMedium = style(12, 16, 600, 0.3), labelSmall = style(11, 16, 600, 0.4),
)

/** Amounts: bold with tabular figures. */
val AmountStyle: TextStyle = style(28, 34, 800).copy(fontFeatureSettings = "tnum")
