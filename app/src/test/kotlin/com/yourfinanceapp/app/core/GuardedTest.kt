package com.yourfinanceapp.app.core

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Background work never closes the app on an unexpected exception, and stopped work still stops. */
@RunWith(RobolectricTestRunner::class)
class GuardedTest {
    @Test
    fun `an unexpected exception gives the fallback`() {
        assertEquals("retry", guarded("sync", "retry") { error("unreadable row") })
        assertEquals("retry", guarded("sync", "retry") { throw NullPointerException() })
        assertEquals("done", guarded("sync", "retry") { "done" })
    }

    @Test
    fun `cancellation is passed on`() {
        assertFailsWith<CancellationException> { guarded("sync", "retry") { throw CancellationException("stopped") } }
    }
}
