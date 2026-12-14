package com.yourfinanceapp.app.core.sync

import com.yourfinanceapp.app.core.db.OutboxEntity
import com.yourfinanceapp.app.core.db.OutboxState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChainedDiscardTest {
    private fun cmd(p: Long, type: String, state: OutboxState = OutboxState.PENDING) = OutboxEntity(p, "c$p", type, "e$p", "{}", 0, "UTC", state = state)

    @Test
    fun `DEC-189 a stopped movement with movements behind it cannot be given up`() {
        val stuck = cmd(1, "RecordTransaction", OutboxState.FAILED)
        assertFalse(OutboxUploader.discardable(stuck, listOf(stuck, cmd(2, "RecordTransaction"))))
        assertFalse(OutboxUploader.discardable(cmd(1, "CreateAccount", OutboxState.FAILED), listOf(cmd(1, "CreateAccount"), cmd(2, "AddDebtRecord"))))
        // The last movement, or a setting with movements behind it, can be given up.
        assertTrue(OutboxUploader.discardable(stuck, listOf(stuck)))
        assertTrue(OutboxUploader.discardable(cmd(1, "UpdatePreferences", OutboxState.FAILED), listOf(cmd(1, "UpdatePreferences"), cmd(2, "RecordTransaction"))))
    }
}
