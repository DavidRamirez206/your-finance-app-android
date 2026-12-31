package com.yourfinanceapp.app.ui.feedback

import androidx.room.withTransaction
import com.yourfinanceapp.app.core.db.DebtEntity
import com.yourfinanceapp.app.core.db.SyncStateEntity
import com.yourfinanceapp.app.support.DatabaseTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals

class MilestonesTest : DatabaseTest() {
    private fun debt(id: String, status: String) = DebtEntity(id, "lent", "p1", "a1", "COP", 100_000_00, 0, "2027-02-01", status, "t-$id", 0)

    @Test
    fun `ADR-0034 a debt that becomes closed sounds once, one already closed never does`() = runBlocking {
        db.debts().upsert(debt("d1", "closed"))
        db.debts().upsert(debt("d2", "active"))
        val heard = java.util.Collections.synchronizedList(mutableListOf<SoundEvent>())
        val scope = CoroutineScope(Dispatchers.IO)
        scope.launch { Milestones(db) { null }.watch().collect { heard += it } }
        Thread.sleep(2_000)
        db.debts().upsert(debt("d2", "closed"))
        val until = System.currentTimeMillis() + 20_000
        while (heard.isEmpty() && System.currentTimeMillis() < until) Thread.sleep(50)
        Thread.sleep(300)
        assertEquals(listOf(SoundEvent.DEBT_CLOSED), heard.toList())
        scope.cancel()
    }

    @Test
    fun `AC-AUT-017-06 what was closed before the data arrived on this phone is not celebrated`() = runBlocking {
        val heard = java.util.Collections.synchronizedList(mutableListOf<SoundEvent>())
        val scope = CoroutineScope(Dispatchers.IO)
        scope.launch { Milestones(db) { null }.watch().collect { heard += it } }
        Thread.sleep(500)
        // A page and what is known of the download are stored together.
        db.withTransaction {
            db.debts().upsert(debt("d1", "closed"))
            db.sync().save(SyncStateEntity(cursor = 5, received = 1, total = 2))
        }
        Thread.sleep(500)
        db.debts().upsert(debt("d2", "closed"))
        db.sync().arrived()
        Thread.sleep(500)
        assertEquals(emptyList(), heard.toList())
        // And from there on, what closes is.
        db.debts().upsert(debt("d3", "closed"))
        val until = System.currentTimeMillis() + 20_000
        while (heard.isEmpty() && System.currentTimeMillis() < until) Thread.sleep(50)
        assertEquals(listOf(SoundEvent.DEBT_CLOSED), heard.toList())
        scope.cancel()
    }
}
