package com.yourfinanceapp.app.core

import com.yourfinanceapp.app.core.Reading.Key.once
import com.yourfinanceapp.app.core.Reading.Key.reading
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ReadingTest {
    private val reads = AtomicInteger()

    private suspend fun accounts(): Int = once("accounts") {
        delay(20)
        reads.incrementAndGet()
    }

    @Test
    fun `NFR-PERF-001 what several figures ask for at the same time is read once`() = runBlocking {
        assertEquals(listOf(1, 1, 1, 1), reading { List(4) { async { accounts() } }.awaitAll() })
        assertEquals(1, reads.get())
    }

    @Test
    fun `NFR-PERF-001 each calculation reads again, and so does a figure on its own`() = runBlocking {
        assertEquals(listOf(1, 2), List(2) { reading { accounts() } })
        assertEquals(listOf(3, 4), listOf(accounts(), accounts()))
    }

    @Test
    fun `NFR-PERF-001 a calculation inside another shares what it read`() = runBlocking {
        assertEquals(listOf(1, 1, 1), reading { listOf(accounts(), reading { accounts() }, accounts()) })
    }

    @Test
    fun `NFR-PERF-001 each thing is read on its own`() = runBlocking {
        assertEquals(listOf("debts", "goals"), reading { listOf(once("debts") { "debts" }, once("goals") { "goals" }) })
    }

    @Test
    fun `NFR-PERF-001 what could not be read fails for all who asked, and is read again the next time`() = runBlocking {
        suspend fun broken(): Int = once("rates") { reads.incrementAndGet(); delay(20); error("rates") }
        reading {
            val asked = List(3) { async { runCatching { broken() } } }.awaitAll()
            assertEquals(listOf("rates", "rates", "rates"), asked.map { it.exceptionOrNull()?.message })
        }
        assertEquals(1, reads.get())
        assertFailsWith<IllegalStateException> { reading { broken() } }
        assertEquals(2, reads.get())
    }
}
