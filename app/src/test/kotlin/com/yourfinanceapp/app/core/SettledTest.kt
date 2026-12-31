package com.yourfinanceapp.app.core

import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettledTest {
    @Test
    fun `NFR-PERF-005 what is there already comes at once, and the changes in a row that follow count as one`() = runTest {
        val seen = mutableListOf<Pair<Int, Long>>()
        flow {
            emit(1)
            delay(500)
            emit(2); delay(50); emit(3); delay(50); emit(4)
            delay(500)
        }.settled(waitMs = 120).collect { seen += it to currentTime }
        assertEquals(listOf(1 to 0L, 4 to 720L), seen)
    }

    @Test
    fun `NFR-PERF-005 what the user chooses never waits, and the data that changes under it does`() = runTest {
        val seen = mutableListOf<Pair<String, Long>>()
        flow {
            emit("balance"); delay(300)
            emit("spending"); delay(300)
            emit("spending"); delay(300)
        }.settled(waitMs = 120, key = { it }).collect { seen += it to currentTime }
        assertEquals(listOf("balance" to 0L, "spending" to 300L, "spending" to 720L), seen)
    }
}
