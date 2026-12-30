package com.yourfinanceapp.app.ui.accounts

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.ui.planned.PlannedDetailRoute
import com.yourfinanceapp.app.ui.transactions.NewTransactionRoute
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.robolectric.shadows.ShadowDialog

/** A credit card paid whole from a transfer to it, and from one of its installments (FR-ACC-042, DEC-308). */
class PayCardFromRouteTest : PaidCardRoute() {
    private fun to(account: String) { tap("choose-to-account"); tap("to-account-$account") }

    /** The phone's back, on the sheet. */
    private fun dismissed() {
        compose.runOnUiThread { @Suppress("DEPRECATION") ShadowDialog.getShownDialogs().last { it.isShowing }.onBackPressed() }
        closed("pay-card")
    }

    @Test
    fun `AC-ACC-042-43 a transfer to a card with installments leads to paying it, with what was given`() {
        on("2026-12-20")
        show { NewTransactionRoute(checking, "transfer", amountMinor = 80_000_00) }
        assertTrue(!exists("transfer-pay-card"))
        to(card)
        tap("transfer-pay-card")
        says("pay-amount", "80.000,00")
        says("pay-account", "Account that pays: Checking")
        // Nothing is lost by closing it.
        dismissed()
        assertEquals(0, backs)
        tap("transfer-pay-card")
        tap("pay-confirm")
        told(Action.CARD_PAID.done, error = false)
        assertEquals(1, backs)
        // The installment of January is paid, and what is beyond it lowers the debt; no transfer is recorded apart.
        assertEquals("PayCard" to "2027-02-05", outbox().last().type to runBlocking { db.plans().occurrencesOf(planOf(laptop)).first { it.state == "pending" }.dueDate })
        assertEquals(false, runBlocking { undo!!() }.second)
        assertEquals(10, left().size)
    }

    @Test
    fun `AC-ACC-042-43 an account in another currency gives no amount, and a card without installments is paid with the transfer`() {
        currencies("USD" to "4000")
        val dollars = account("Dollars", AccountType.SAVINGS, 900_00, "USD")
        show { NewTransactionRoute(dollars, "transfer", amountMinor = 80_00) }
        to(card)
        tap("transfer-pay-card")
        says("pay-amount", "50.000,00")
        dismissed()
        val other = runBlocking {
            ok(accounts.create(AccountInput(name = "Other card", description = "Other", type = AccountType.CREDIT_CARD, currency = "COP", color = "#2E7D32", creditLimitMinor = 1_000_000_00, initialBalanceMinor = -10_000_00,
                interestRate = BigDecimal("2"), rateType = RateType.MV)))
        }
        to(other)
        node("pays-debt")
        assertTrue(!exists("transfer-pay-card"))
    }

    @Test
    fun `AC-ACC-042-44 from one of its installments, the whole card`() {
        bought(100_000_00)
        show { PlannedDetailRoute(planOf(laptop)) }
        tap("confirm-${runBlocking { db.plans().occurrencesOf(planOf(laptop)).first { it.state == "pending" }.id }}")
        says("installment-total", "50.000 COP")
        tap("installment-whole-card")
        says("pay-amount", "150.000,00")
        assertTrue(!exists("pay-installment"))
        tap("pay-confirm")
        told(Action.CARD_PAID.done, error = false)
        assertEquals(9, left().size)
        assertEquals(0, backs)
    }
}
