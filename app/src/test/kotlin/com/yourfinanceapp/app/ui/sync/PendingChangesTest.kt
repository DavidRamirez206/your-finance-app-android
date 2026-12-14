package com.yourfinanceapp.app.ui.sync

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import com.yourfinanceapp.app.core.db.OutboxEntity
import com.yourfinanceapp.app.core.db.OutboxState
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PendingChangesTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `BR-XCT-005 a stopped change says why and is sent again or given up, the others wait`() {
        val calls = mutableListOf<String>()
        val changes = listOf(
            OutboxEntity(position = 1, commandId = "c1", type = "CreateDebt", entityId = "d1", payload = "{}", recordedAt = 0, recordedZone = "UTC", state = OutboxState.FAILED, failureRuleId = "BR-DBT-009"),
            OutboxEntity(position = 2, commandId = "c2", type = "RecordTransaction", entityId = "t1", payload = "{}", recordedAt = 0, recordedZone = "UTC"),
        )
        compose.setContent { Localized("es") { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
            PendingChangesScreen(changes, "UTC", onRetry = { calls += "retry $it" }, onDiscard = { calls += "discard $it" })
        } } }
        compose.onNodeWithText("Deuda").assertExists()
        compose.onNodeWithTag("pending-reason-1").assertExists()
        compose.onNodeWithText("Esperando para subir").assertExists()
        compose.onNodeWithTag("pending-retry-2").assertDoesNotExist()
        compose.onNodeWithTag("pending-retry-1").performSemanticsAction(SemanticsActions.OnClick)
        // DEC-189: a movement waits behind it, so it can only be sent again.
        compose.onNodeWithTag("pending-discard-1").assertDoesNotExist()
        compose.onNodeWithTag("pending-chained-1").assertExists()
        assertEquals(listOf("retry 1"), calls)
    }
}
