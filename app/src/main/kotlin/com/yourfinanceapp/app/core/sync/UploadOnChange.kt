package com.yourfinanceapp.app.core.sync

import kotlinx.coroutines.flow.Flow

/**
 * FR-XCT-012: a change saved on this phone goes up at once when there is a connection. Each time the queue
 * grows (read after the commit, so the upload always finds the command) the upload starts; the queue
 * shrinking while it uploads starts nothing.
 */
object UploadOnChange {
    suspend fun watch(queueSize: Flow<Int>, start: () -> Unit) {
        var before = Int.MAX_VALUE
        queueSize.collect { now ->
            if (now > before) start()
            before = now
        }
    }
}
