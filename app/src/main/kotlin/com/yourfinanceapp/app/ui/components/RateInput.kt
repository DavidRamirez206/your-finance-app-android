package com.yourfinanceapp.app.ui.components

import com.yourfinanceapp.app.R
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.interest.Rates
import com.yourfinanceapp.rules.money.NumberFormat
import java.math.BigDecimal

/**
 * DEC-173: a rate typed with the user's decimal separator: at most three whole digits and two decimals, and
 * what is wrong said while typing (BR-ACC-010, BR-DBT-015).
 */
object RateInput {
    /** Only digits and one decimal separator, at most 3 whole digits and 2 decimals. */
    fun clean(typed: String, format: NumberFormat): String {
        val out = StringBuilder()
        var separator = false
        var whole = 0
        var decimals = 0
        for (c in typed) {
            when {
                c == format.decimal && !separator -> { separator = true; out.append(c) }
                c.isDigit() && !separator && whole < 3 -> { whole++; out.append(c) }
                c.isDigit() && separator && decimals < 2 -> { decimals++; out.append(c) }
            }
        }
        return out.toString()
    }

    /** The text of what is wrong, or null while the rate is fine or still empty. */
    fun problem(text: String, format: NumberFormat, min: BigDecimal = BigDecimal.ZERO): Int? {
        if (text.isEmpty()) return null
        val value = format.parse(text.trimEnd(format.decimal)) ?: return R.string.rate_malformed
        return when {
            value > BigDecimal(100) -> R.string.rate_too_high
            value < min -> R.string.rate_too_low
            else -> null
        }
    }

    /** BR-ACC-012: the percentage each month of a rate typed as [type]; null until there is a valid one. */
    fun monthly(text: String, type: RateType?, format: NumberFormat): BigDecimal? {
        if (type == null || problem(text, format) != null) return null
        return format.parse(text.trimEnd(format.decimal))?.let { Rates.monthly(it, type).movePointRight(2) }
    }
}
