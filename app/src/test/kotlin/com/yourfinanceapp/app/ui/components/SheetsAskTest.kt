package com.yourfinanceapp.app.ui.components

import androidx.compose.runtime.Composable
import com.yourfinanceapp.app.core.db.PendingShareRow
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.ui.accounts.AdjustBalanceSheet
import com.yourfinanceapp.app.ui.debts.AcceptShareSheet
import com.yourfinanceapp.app.ui.debts.AdjustSheet
import com.yourfinanceapp.app.ui.debts.MoneyInSheet
import com.yourfinanceapp.app.ui.planned.PayInstallmentSheet
import com.yourfinanceapp.app.ui.transactions.AccountOption
import com.yourfinanceapp.app.ui.transactions.RefundSheet
import com.yourfinanceapp.app.ui.transactions.RefundTarget
import com.yourfinanceapp.app.ui.transactions.TransactionOptions
import com.yourfinanceapp.rules.ledger.AccountType
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import org.junit.Test
import org.robolectric.shadows.ShadowDialog

/** DEC-192: each sheet with something to choose or type asks before it is lost; [FormSheetTest] proves the rest of the piece. */
class SheetsAskTest : RouteTest() {
    private var closed = 0
    private val mine = listOf("a1" to "Wallet", "a2" to "Savings").map { (id, name) -> AccountOption(id, name, AccountType.SAVINGS, "COP", "#2e7d32", 900_000_00) }

    private fun back() { compose.runOnUiThread { @Suppress("DEPRECATION") ShadowDialog.getShownDialogs().last { it.isShowing }.onBackPressed() }; compose.waitForIdle() }

    /** After [change], the phone's back asks; saying no keeps the sheet, saying yes closes it. */
    private fun asks(sheet: @Composable () -> Unit, change: () -> Unit) {
        show { sheet() }
        change()
        back()
        assertEquals(0, closed)
        tap("confirm-no")
        assertFalse(exists("confirm-yes"))
        assertEquals(0, closed)
        back()
        tap("confirm-yes")
        waitFor("it closes") { closed == 1 }
    }

    @Test
    fun `DEC-192 paying an installment asks after another account is chosen`() =
        asks({ PayInstallmentSheet("o1", 60_000_00, 30_000_00, "COP", mine, onConfirm = {}, onDismiss = { closed++ }) }) { tap("installment-account"); tap("installment-accounts-a2") }

    @Test
    fun `DEC-192 accepting a part asks after another account is chosen`() =
        asks({ AcceptShareSheet(PendingShareRow("sh-1", 50_000_00, "COP", "u-luis", "Luis"), mine, TransactionOptions(mine), onAccept = { _, _, _ -> }, onDismiss = { closed++ }) }) {
            tap("share-account"); tap("share-accounts-a2")
        }

    @Test
    fun `DEC-192 receiving money asks after another account is chosen`() =
        asks({ MoneyInSheet("Accept the debt", 200_000_00, "COP", mine, onSave = { _, _ -> }, onDismiss = { closed++ }) }) { tap("money-in-account"); tap("money-in-accounts-a2") }

    @Test
    fun `DEC-192 proposing another amount of a debt asks after choosing less`() =
        asks({ AdjustSheet("COP", onSave = {}, onDismiss = { closed++ }) }) { tap("adjust-less") }

    @Test
    fun `DEC-192 money that comes back asks after saying that it is cashback`() =
        asks({ RefundSheet(RefundTarget("t1", 100_000_00, "COP", "Visa", onCard = true, pendingInstallments = false), onConfirm = { _, _ -> }, onDismiss = { closed++ }) }) { tap("refund-kind-cashback") }

    @Test
    fun `DEC-192 adjusting a balance asks after typing the new one`() =
        asks({ AdjustBalanceSheet(AccountType.CASH, 100_000_00, "COP", onAdjust = {}, onDismiss = { closed++ }) }) { amount("adjust-amount", "5") }
}
