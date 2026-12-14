package com.yourfinanceapp.app.currencies.domain

import com.yourfinanceapp.app.core.guardedSuspend
import androidx.room.withTransaction
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.currencies.data.CurrencyApi
import com.yourfinanceapp.rules.currency.Conversion
import com.yourfinanceapp.rules.currency.RateTable
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Keeps the user's currencies and their rates on the device (FR-CUR-004). Each refresh asks again for
 * the days from the latest stored one, so a rate the provider corrected for that day is replaced.
 */
class CurrencyRefresher(private val db: AppDatabase, private val api: CurrencyApi) {
    /** False when the server could not be reached; the stored rates keep being used (BR-CUR-005). */
    suspend fun refresh(): Boolean = guardedSuspend("rates.refresh", false) {
        // The latest stored day again, so its rates come back with the time they were fetched.
        val since = db.currencies().latestRateDate()
        val snapshot = api.currencies(since) ?: return@guardedSuspend false
        db.withTransaction {
            db.currencies().upsertCurrencies(snapshot.currencies)
            db.currencies().keepOnly(snapshot.currencies.map { it.code })
            db.currencies().upsertRates(snapshot.rates)
        }
        return@guardedSuspend true
    }

    /**
     * DEC-200: the rates fetched again from the provider when they are old, then downloaded. [Fresh] when the
     * server has current rates, [Stale] when it answered but the provider did not, [Offline] without an answer.
     */
    suspend fun refreshFromProvider(): RatesRefresh = guardedSuspend("rates.refreshFromProvider", RatesRefresh.OFFLINE) {
        val fresh = api.refreshRates()
        if (!refresh()) return@guardedSuspend RatesRefresh.OFFLINE
        if (fresh) RatesRefresh.FRESH else RatesRefresh.STALE
    }
}

/** What asking for the latest rates gave (DEC-200). */
enum class RatesRefresh { FRESH, STALE, OFFLINE }

/** A rate and the day it comes from, which may be earlier than the day asked for (FR-CUR-004 A1). */
data class DatedRate(val rate: BigDecimal, val rateDate: LocalDate?)

/** Conversions with the rates stored on the device, with or without a connection (BR-CUR-002, BR-CUR-005). */
class DeviceRates(private val db: AppDatabase) {
    /** Units of [to] per unit of [from] in force on [date]; null while a currency has no stored rate. */
    suspend fun rate(from: String, to: String, date: LocalDate): DatedRate? = guardedSuspend("rates.rate", null) {
        if (from == to) return@guardedSuspend DatedRate(BigDecimal.ONE, null)
        val day = date.toString()
        val rows = listOf(from, to).filter { it != RateTable.BASE }.map { db.currencies().rateOn(it, day) ?: return@guardedSuspend null }
        val table = RateTable(rows.associate { it.currency to BigDecimal(it.unitsPerUsd) })
        val rate = table.rate(from, to) ?: return@guardedSuspend null
        return@guardedSuspend DatedRate(rate, rows.maxOfOrNull { LocalDate.parse(it.rateDate) })
    }

    /** FR-CUR-005, BR-CUR-001: [amountMinor] of [from] in [to] at the rate of [date], rounded to cents. */
    suspend fun propose(amountMinor: Long, from: String, to: String, date: LocalDate): Long? =
        rate(from, to, date)?.let { Conversion.convert(amountMinor, it.rate) }

    /**
     * BR-CUR-002, BR-CUR-005: the local value of a flow of [date]. The rate the server stored with the
     * transaction wins; until it arrives, the stored rate of that date (or the latest earlier one) is used.
     */
    suspend fun toLocal(amountMinor: Long, currency: String, date: LocalDate, storedLocalRate: String?): Long? = guardedSuspend("rates.toLocal", null) {
        storedLocalRate?.let { return@guardedSuspend Conversion.convert(amountMinor, BigDecimal(it)) }
        val local = db.currencies().local()?.code ?: return@guardedSuspend null
        return@guardedSuspend propose(amountMinor, currency, local, date)
    }
}
