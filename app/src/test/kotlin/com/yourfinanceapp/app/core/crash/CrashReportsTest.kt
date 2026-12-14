package com.yourfinanceapp.app.core.crash

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** ADR-0019, NFR-OBS-001: a crash report never carries an id, an email, an amount or the user's text. */
class CrashReportsTest {
    private val email = Regex("""[\w.+-]+@[\w-]+\.[\w.]+""")
    private val amount = Regex("""\d[\d.,]*\d""")

    /** Everything a report would show: each type, message and frame of the chain. */
    private fun everything(error: Throwable): String = generateSequence(error) { it.cause }.joinToString("\n") { e ->
        "${e.javaClass.name}: ${e.message}\n" + e.stackTrace.joinToString("\n")
    }

    @Test
    fun `ADR-0019 the scrubbing test - no email, amount or text survives, the stack trace does`() {
        val cause = IllegalArgumentException("ana.perez@example.com paid 1.234.567,89 to Luis for 'Rent' u-9f2c")
        val error = IllegalStateException("could not save 45000 for ana.perez@example.com", cause)
        val scrubbed = CrashReports.scrub(error)
        val shown = everything(scrubbed)
        assertFalse(email.containsMatchIn(shown), shown)
        assertFalse(shown.contains("Rent") || shown.contains("Luis") || shown.contains("u-9f2c"), shown)
        // Only line numbers of frames may hold digits: nothing like an amount in any message.
        assertTrue(generateSequence<Throwable>(scrubbed) { it.cause }.none { amount.containsMatchIn(it.message.orEmpty().replace(Regex("""\.\w+"""), "")) })
        assertEquals("java.lang.IllegalStateException", scrubbed.originalType)
        assertEquals("java.lang.IllegalArgumentException", (scrubbed.cause as CrashReports.Scrubbed).originalType)
        assertEquals(error.stackTrace.toList(), scrubbed.stackTrace.toList())
    }

    @Test
    fun `ADR-0019 a cycle of causes ends`() {
        val a = RuntimeException("a")
        val b = RuntimeException("b", a)
        a.initCause(b)
        val scrubbed = CrashReports.scrub(a)
        assertNull((scrubbed.cause as CrashReports.Scrubbed).cause)
    }

    @Test
    fun `ADR-0019 installed, it reports nothing in debug, sets only version keys, and passes crashes on scrubbed`() {
        val keys = mutableMapOf<String, String>()
        var enabled: Boolean? = null
        val sink = object : CrashSink {
            override fun enabled(on: Boolean) { enabled = on }
            override fun key(name: String, value: String) { keys[name] = value }
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        var received: Throwable? = null
        Thread.setDefaultUncaughtExceptionHandler { _, e -> received = e }
        try {
            CrashReporting(sink).install("0.1.0", 1, debug = true)
            assertEquals(false, enabled)
            CrashReporting(sink).install("0.1.0", 1, debug = false)
            assertEquals(true, enabled)
            assertEquals(mapOf("version" to "0.1.0 (1)", "build" to "release"), keys)
            val thread = Thread.currentThread()
            Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(thread, IllegalStateException("ana@example.com 50000"))
            assertEquals("java.lang.IllegalStateException", (received as CrashReports.Scrubbed).originalType)
            assertFalse(email.containsMatchIn(everything(received!!)))
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous)
        }
        assertSame(previous, Thread.getDefaultUncaughtExceptionHandler())
    }
}
