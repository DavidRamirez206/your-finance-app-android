package com.yourfinanceapp.app.ui.components

import com.yourfinanceapp.app.R
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.interest.Rates
import com.yourfinanceapp.rules.money.NumberFormat
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * DEC-173, DEC-275: a rate as it is typed: at most three whole digits and four decimals, and what is wrong said
 * while typing (BR-ACC-010, BR-DBT-015). A rate has no thousands, so a dot and a comma both start its decimals,
 * whatever the user's number format: banks write 2.1594 % where amounts are written 1.000,00.
 */
object RateInput {
    /** Only digits and one decimal separator, at most 3 whole digits and [most] decimals. */
    fun clean(typed: String, format: NumberFormat, most: Int = Rates.DECIMALS): String {
        val out = StringBuilder()
        var separator = false
        var whole = 0
        var decimals = 0
        for (c in typed) {
            when {
                (c == '.' || c == ',') && !separator -> { separator = true; out.append(format.decimal) }
                c.isDigit() && !separator && whole < 3 -> { whole++; out.append(c) }
                c.isDigit() && separator && decimals < most -> { decimals++; out.append(c) }
            }
        }
        return out.toString()
    }

    /** The number typed, or null when there is none; a decimal separator with nothing after it yet does not count. */
    fun value(text: String, format: NumberFormat): BigDecimal? = format.parse(text.trimEnd(format.decimal))

    /** A stored rate as it is typed: without the zeros at its end. */
    fun text(rate: BigDecimal, format: NumberFormat): String =
        (if (rate.signum() == 0) BigDecimal.ZERO else rate.stripTrailingZeros()).toPlainString().replace('.', format.decimal)

    /** The rate of each month, a fraction, as a percentage. */
    fun monthly(rate: BigDecimal, format: NumberFormat): String = text(rate.movePointRight(2).setScale(Rates.DECIMALS, RoundingMode.HALF_UP), format)

    /** The text of what is wrong, or null while the rate is fine or still empty. */
    fun problem(text: String, format: NumberFormat, min: BigDecimal = BigDecimal.ZERO): Int? {
        if (text.isEmpty()) return null
        val value = value(text, format) ?: return R.string.rate_malformed
        return when {
            value > BigDecimal(100) -> R.string.rate_too_high
            value < min -> R.string.rate_too_low
            else -> null
        }
    }

    /**
     * BR-ACC-012: the same rate in the other way banks give it, to check it: a monthly one as effective annual,
     * and the others each month; null until there is a valid one.
     */
    fun equivalent(text: String, type: RateType?, format: NumberFormat): String? {
        if (type == null || problem(text, format) != null) return null
        val monthly = Rates.monthly(value(text, format) ?: return null, type)
        val other = if (type == RateType.MV) Rates.effectiveAnnual(monthly) else monthly.movePointRight(2).setScale(Rates.DECIMALS, RoundingMode.HALF_UP)
        return text(other, format)
    }
}
