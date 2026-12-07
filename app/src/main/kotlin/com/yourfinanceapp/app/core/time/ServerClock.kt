package com.yourfinanceapp.app.core.time

import com.yourfinanceapp.app.core.db.SyncDao
import com.yourfinanceapp.app.core.db.SyncStateEntity
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** Offset between the server clock and the device clock (ADR-0004): the median of the last 5 measurements. */
object ClockOffsets {
    const val KEPT = 5

    /** Adds a measurement `server − device`, keeping the latest [KEPT]. */
    fun add(samples: List<Long>, serverTime: Instant, deviceTime: Instant): List<Long> =
        (samples + Duration.between(deviceTime, serverTime).toMillis()).takeLast(KEPT)

    /** 0 before the first contact with the server. For an even count, the lower middle value. */
    fun offsetMillis(samples: List<Long>): Long = if (samples.isEmpty()) 0 else samples.sorted()[(samples.size - 1) / 2]

    fun parse(text: String): List<Long> = text.split(',').filter { it.isNotBlank() }.map { it.trim().toLong() }

    fun format(samples: List<Long>): String = samples.joinToString(",")
}

/** The moment and zone a change is recorded with: never chosen by the user (BR-TRX-007, BR-XCT-007). */
data class RecordedTime(val instant: Instant, val zone: String)

/**
 * The device clock corrected by the offset to the server clock measured at the last contacts, so a
 * change recorded offline keeps the real time it was made at.
 */
class ServerClock(
    private val sync: SyncDao,
    private val deviceNow: () -> Instant = Instant::now,
    private val deviceZone: () -> ZoneId = ZoneId::systemDefault,
) {
    /** Every answer of the server carries its time (`Server-Time`). */
    suspend fun measured(serverTime: Instant, deviceTime: Instant = deviceNow()) {
        val state = sync.get() ?: SyncStateEntity()
        val samples = ClockOffsets.add(ClockOffsets.parse(state.offsetSamples), serverTime, deviceTime)
        sync.save(state.copy(offsetSamples = ClockOffsets.format(samples)))
    }

    suspend fun now(): RecordedTime {
        val samples = ClockOffsets.parse(sync.get()?.offsetSamples.orEmpty())
        return RecordedTime(deviceNow().plusMillis(ClockOffsets.offsetMillis(samples)), deviceZone().id)
    }
}
