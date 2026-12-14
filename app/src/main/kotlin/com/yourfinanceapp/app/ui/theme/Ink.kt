package com.yourfinanceapp.app.ui.theme

import kotlin.math.pow

/** The text color on a colored surface, with or without the soft shadow (DEC-160). */
data class InkChoice(val white: Boolean, val shadow: Boolean)

/**
 * DEC-160: which text goes on a color. A neutral palette color uses its own choice; any other color (the
 * feminine palette, the color picker) gets black above relative luminance 0.30 and white otherwise. With the
 * feminine theme's "White text" option the threshold is 0.60 and white text gets a soft shadow. The 4.5:1
 * contrast is reported, never used to change the choice.
 */
object Ink {
    const val THRESHOLD = 0.30
    const val WHITE_TEXT_THRESHOLD = 0.60
    const val MIN_CONTRAST = 4.5

    fun luminance(hex: String): Double {
        val c = parse(hex)
        fun channel(v: Int): Double = (v / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * channel(c shr 16 and 0xFF) + 0.7152 * channel(c shr 8 and 0xFF) + 0.0722 * channel(c and 0xFF)
    }

    fun contrast(a: String, b: String): Double {
        val (high, low) = listOf(luminance(a), luminance(b)).sortedDescending()
        return (high + 0.05) / (low + 0.05)
    }

    fun choose(hex: String, feminine: Boolean, whiteTextOption: Boolean): InkChoice {
        Palettes.NEUTRAL.firstOrNull { it.hex.equals(hex, ignoreCase = true) }?.takeIf { !feminine }?.let { return InkChoice(it.whiteText!!, false) }
        val boost = feminine && whiteTextOption
        val white = luminance(hex) <= if (boost) WHITE_TEXT_THRESHOLD else THRESHOLD
        return InkChoice(white, white && boost)
    }

    /** The contrast of the chosen text on the color, for the report of the components page. */
    fun report(hex: String, feminine: Boolean, whiteTextOption: Boolean): Double =
        contrast(hex, if (choose(hex, feminine, whiteTextOption).white) "#ffffff" else "#000000")

    fun parse(hex: String): Int {
        val digits = hex.removePrefix("#")
        require(digits.length == 6 && digits.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) { "not a #rrggbb color: $hex" }
        return digits.toInt(16)
    }
}
