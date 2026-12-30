package com.yourfinanceapp.app.currencies.domain

import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.RuleViolation
import com.yourfinanceapp.rules.currency.Conversion
import com.yourfinanceapp.rules.currency.RateQuote
import com.yourfinanceapp.rules.money.Money

/**
 * What an amount of [from] is in [to], the currency it is recorded in (FR-CUR-005, BR-TRX-027): the only conversion
 * of every form, with a stored rate and never typed (DEC-179). [loading] until the device answers; from then on,
 * without a [rate], nothing can be recorded.
 */
data class Exchange(val from: String, val to: String, val rate: DatedRate?, val loading: Boolean = false) {
    /** BR-CUR-007: the rate as people read it. */
    val quote: RateQuote? get() = rate?.let { Conversion.quote(from, to, it.rate) }

    /** [minor] of [from] in [to]; null without a rate. */
    fun convert(minor: Long): Long? = rate?.let { Conversion.convert(minor, it.rate) }

    /** Why nothing can be recorded, whatever the amount. */
    val missing: RuleResult.Rejected? get() = if (rate == null) RuleResult.Rejected(RuleViolation(RULE, NO_RATE)) else null

    /** What [minor] is recorded as, or why it cannot be: no rate, less than a cent, or more than an amount can be (BR-TRX-001). */
    fun record(minor: Long): RuleResult<Long> {
        val converted = convert(minor) ?: return RuleResult.rejected(RULE, NO_RATE)
        return if (converted == 0L && minor > 0) RuleResult.rejected(RULE, LESS_THAN_A_CENT) else Money.checkAmount(converted)
    }

    companion object {
        const val RULE = "BR-TRX-027"
        const val NO_RATE = "no_rate"
        const val LESS_THAN_A_CENT = "less_than_a_cent"
    }
}

/** BR-PLN-010: what a payment takes for a debt and for its interest, each part converted on its own; the same without an exchange. */
fun Exchange?.recordParts(debtMinor: Long, interestMinor: Long): RuleResult<Pair<Long, Long>> {
    fun part(minor: Long) = if (this == null || minor == 0L) RuleResult.ok(minor) else record(minor)
    val debt = when (val r = part(debtMinor)) { is RuleResult.Rejected -> return r; is RuleResult.Ok -> r.value }
    val interest = when (val r = part(interestMinor)) { is RuleResult.Rejected -> return r; is RuleResult.Ok -> r.value }
    return RuleResult.ok(debt to interest)
}

/** The exchange a form needs right now: it has to be the one between [from] and [to], or there is none yet. */
fun Exchange?.between(from: String, to: String): Exchange = this?.takeIf { it.from == from && it.to == to } ?: Exchange(from, to, null)
