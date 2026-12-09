package com.yourfinanceapp.app.core

import com.yourfinanceapp.app.core.db.DataRestart
import com.yourfinanceapp.app.core.db.NotificationPreferenceEntity
import com.yourfinanceapp.app.notifications.domain.LocalPush
import com.yourfinanceapp.app.notifications.domain.UnsyncedNotifier
import com.yourfinanceapp.app.support.DatabaseTest
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the user learns after the local data started again (BR-XCT-021). */
class DataRestartTest : DatabaseTest() {
    private val shown = mutableListOf<String>()
    private var syncs = 0
    private val push = LocalPush { id, _, _ -> shown += id }
    private fun restart(notifications: LocalPush = push, sync: () -> Unit = { syncs++ }) =
        DataRestart(db, notifications, "Data downloaded again", "Changes not uploaded were lost.", sync, now = { 1_000L })

    @Test
    fun `AC-XCT-005-05 the user is told in the inbox and with a notification, and everything is downloaded`() = runBlocking {
        restart().announce()
        val entry = db.notifications().inbox().single()
        assertEquals(DataRestart.ID, entry.id)
        assertEquals(UnsyncedNotifier.TYPE.code, entry.type)
        assertEquals("Data downloaded again", entry.title)
        assertEquals(listOf(DataRestart.ID), shown)
        assertEquals(1, syncs)
        // A second restart replaces the entry; a notice that cannot be shown or a sync that cannot start is no crash.
        restart(notifications = { _, _, _ -> error("no permission") }, sync = { error("no work manager") }).announce()
        assertEquals(1, db.notifications().inbox().size)
    }

    @Test
    fun `BR-NOT-002 with its type turned off only the download happens`() = runBlocking {
        val type = UnsyncedNotifier.TYPE
        db.notifications().savePreferences(listOf(NotificationPreferenceEntity(type.code, enabled = false, position = 0)))
        restart().announce()
        assertTrue(db.notifications().inbox().isEmpty())
        assertTrue(shown.isEmpty())
        assertEquals(1, syncs)
    }
}
