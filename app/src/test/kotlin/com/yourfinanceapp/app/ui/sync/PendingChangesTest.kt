package com.yourfinanceapp.app.ui.sync

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.db.OutboxEntity
import com.yourfinanceapp.app.core.db.OutboxState
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.home.AmountIn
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
        compose.onNodeWithTag("pending-discard-2").assertDoesNotExist()
        compose.onNodeWithTag("pending-discard-1").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf("retry 1", "discard 1"), calls)
    }

    @Test
    fun `AC-XCT-007-01 giving a change up says which ones go with it, with their amounts hidden when the user hides them`() {
        val calls = mutableListOf<String>()
        val question = mutableStateOf(GiveUp(1))
        val hidden = mutableStateOf(false)
        compose.setContent { Localized("es") { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
            CompositionLocalProvider(LocalDisplay provides Display(hideAmounts = hidden.value)) {
                GiveUpDialog(question.value, "UTC", onConfirm = { calls += "yes" }, onDismiss = { calls += "no" })
            }
        } } }
        compose.onNodeWithText("¿Descartar este cambio?").assertExists()
        question.value = GiveUp(1, listOf(
            WaitingChange(2, "RecordTransaction", 0, "Arriendo", AmountIn(900_000_00, "COP")), WaitingChange(3, "MovePocketMoney", 0, "Viaje"), WaitingChange(4, "RefundExpense", 0)))
        compose.waitForIdle()
        compose.onNodeWithText("¿Descartar este cambio y 3 más?").assertExists()
        compose.onNodeWithText("Arriendo · 900", substring = true).assertExists()
        compose.onNodeWithText("Bolsillo · ", substring = true).assertExists()
        compose.onNodeWithText("Movimiento").assertExists()
        hidden.value = true
        compose.waitForIdle()
        compose.onNodeWithText("900", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Descartar todos").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("confirm-no").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf("yes", "no"), calls)
    }

    @Test
    fun `BR-XCT-005 every kind of change is named for what it is`() {
        val kinds = mapOf(
            "RefundExpense" to R.string.pending_kind_transaction, "RecordCardCashback" to R.string.pending_kind_transaction, "ShareWithPerson" to R.string.pending_kind_debt,
            "GiveUpPart" to R.string.pending_kind_debt, "MovePocketMoney" to R.string.pending_kind_pocket, "CheckShoppingItem" to R.string.shp_detail_title,
            "CreateCard" to R.string.sample_card, "SetCardPeriod" to R.string.pending_kind_setting, "SetHomeAccounts" to R.string.pending_kind_setting, "CreateAccount" to R.string.pending_kind_account,
        )
        assertEquals(kinds, kinds.mapValues { changeLabel(it.key) })
    }
}
