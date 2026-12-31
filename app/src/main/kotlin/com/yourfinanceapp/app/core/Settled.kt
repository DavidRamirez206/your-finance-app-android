package com.yourfinanceapp.app.core

import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/**
 * Several changes in a row, such as the writes of one change or the pages of a download, count as one, [waitMs] after the last.
 * What is there when somebody starts looking waits for nothing (NFR-PERF-005), nor does another [key]: what the user chooses.
 */
@OptIn(FlowPreview::class)
fun <T> Flow<T>.settled(waitMs: Long = 120, key: (T) -> Any? = { null }): Flow<T> = flow {
    // A list, so a key that is null is still one that was seen.
    var seen: List<Any?> = emptyList()
    emitAll(debounce { value -> listOf(key(value)).let { if (it == seen) waitMs else { seen = it; 0L } } })
}
