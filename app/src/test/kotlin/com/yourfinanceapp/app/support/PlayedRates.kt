package com.yourfinanceapp.app.support

import com.yourfinanceapp.app.currencies.domain.DatedRate
import com.yourfinanceapp.app.currencies.domain.Exchange
import com.yourfinanceapp.app.ui.currencies.RateSource
import com.yourfinanceapp.rules.currency.RateTable
import java.math.BigDecimal
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** Stored rates played by a test, in units of each currency per USD as the app stores them, all of [day] unless a day is asked for. */
class PlayedRates(vararg unitsPerUsd: Pair<String, String>, private val day: LocalDate = LocalDate.of(2026, 12, 12)) : RateSource {
    private val table = RateTable(unitsPerUsd.associate { it.first to BigDecimal(it.second) })

    private fun rate(from: String, to: String, on: LocalDate? = null): DatedRate? = table.rate(from, to)?.let { DatedRate(it, on ?: day) }

    override fun observe(from: String, to: String, on: LocalDate?): Flow<DatedRate?> = flowOf(rate(from, to, on))

    /** The exchange a form gets from the screen. */
    fun exchange(from: String, to: String): Exchange = Exchange(from, to, rate(from, to))
}
