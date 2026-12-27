package com.yourfinanceapp.app.ui.shell

import android.content.Intent
import android.os.Bundle
import com.yourfinanceapp.app.notifications.push.SystemNotifications
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the app was opened for from outside is followed once (FR-HOM-015, FR-NOT-004). */
@RunWith(RobolectricTestRunner::class)
class OpeningsTest {
    private fun record(type: String) = Intent().putExtra(Openings.EXTRA_RECORD, type)

    @Test
    fun `AC-HOM-015-04 it is followed once, also after turning the phone`() {
        val first = Openings().apply { start(record("income"), null) }
        // Turned before it was followed, on the lock screen: it still waits.
        val waiting = Bundle().also(first::save)
        val second = Openings().apply { start(record("income"), waiting) }
        assertEquals(TransactionType.INCOME, second.takeRecord())
        assertNull(second.takeRecord())
        // Turned after: Android hands over the same intent, and nothing opens again.
        val followed = Bundle().also(second::save)
        assertNull(Openings().apply { start(record("income"), followed) }.record)
    }

    @Test
    fun `AC-HOM-015-04 coming back from the recent apps does not repeat it, and an unknown type opens nothing`() {
        assertNull(Openings().apply { start(record("expense").addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY), null) }.record)
        val open = Openings().apply { start(null, null) }
        open.take(record("salary"))
        assertNull(open.record)
        open.take(record("transfer"))
        assertEquals(TransactionType.TRANSFER, open.record)
    }

    @Test
    fun `AC-HOM-015-10 the screen of a widget waits and is followed once`() {
        val waiting = Bundle().also(Openings().apply { start(Intent().putExtra(Openings.EXTRA_SCREEN, "budgets"), null) }::save)
        val open = Openings().apply { start(null, waiting) }
        assertEquals("budgets", open.takeScreen())
        assertNull(open.takeScreen())
    }

    @Test
    fun `AC-HOM-015-04 a touched notification is followed once too`() {
        val open = Openings().apply { start(Intent().putExtra(SystemNotifications.EXTRA_NOTIFICATION, "n-1"), null) }
        assertEquals("n-1", open.takeNotification())
        assertNull(open.takeNotification())
        assertNull(open.record)
    }
}
