package com.yourfinanceapp.app.ui.components

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import com.yourfinanceapp.rules.money.NumberFormat

/**
 * BR-XCT-002: an amount being typed shows the thousands separator of the user's number format as it grows
 * ("1234567" shows "1.234.567" with dot-comma). Only what is shown changes: what is stored never carries
 * the separator. Every number of an expression ("1500+20000") is grouped on its own; decimals are not.
 */
object AmountGrouping {
    /** [raw] as shown; [raw] has no thousands separators. */
    fun group(raw: String, format: NumberFormat): String = shown(raw, format).first

    /** What the user typed, without the thousands separator, so it can be stored and grouped again. */
    fun clean(typed: String, format: NumberFormat): String = typed.replace(format.thousands.toString(), "")

    /** The text shown and, for each position of [raw] (and its end), the position it takes in it. */
    private fun shown(raw: String, format: NumberFormat): Pair<String, IntArray> {
        val out = StringBuilder()
        val map = IntArray(raw.length + 1)
        var i = 0
        while (i < raw.length) {
            if (!raw[i].isDigit()) {
                map[i] = out.length
                out.append(raw[i])
                i++
                continue
            }
            // A run of digits: the integer part is grouped unless it follows the decimal separator.
            var end = i
            while (end < raw.length && raw[end].isDigit()) end++
            val decimals = i > 0 && raw[i - 1] == format.decimal
            val length = end - i
            for (k in i until end) {
                val left = length - (k - i)
                if (!decimals && k > i && left % 3 == 0) out.append(format.thousands)
                map[k] = out.length
                out.append(raw[k])
            }
            i = end
        }
        map[raw.length] = out.length
        return out.toString() to map
    }

    fun transformation(format: NumberFormat): VisualTransformation = VisualTransformation { text ->
        val (shown, map) = shown(text.text, format)
        val back = IntArray(shown.length + 1)
        var source = 0
        for (target in 0..shown.length) {
            while (source < text.text.length && map[source] < target) source++
            back[target] = source
        }
        TransformedText(AnnotatedString(shown), object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int = map[offset.coerceIn(0, text.text.length)]
            override fun transformedToOriginal(offset: Int): Int = back[offset.coerceIn(0, shown.length)]
        })
    }
}
