package com.yourfinanceapp.app.ui.debts

import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.DebtEntity
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.transactions.NewTransactionRoute
import com.yourfinanceapp.rules.ledger.AccountType
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** A cash advance from the choice of who lends to what is recorded (FR-DBT-003, FR-TRX-029, DEC-174, DEC-230). */
class CashAdvanceRouteTest : RouteTest() {
    private fun keys(digits: String) = digits.forEach { tap("key-$it") }

    private fun latest(account: String): TransactionEntity = runBlocking { db.ledger().transaction(db.ledger().latestEntry(account)!!.transactionId)!! }

    @Test
    fun `AC-DBT-003-05 a card created from the borrowing goes on with its cash advance`() {
        me()
        account("Checking", AccountType.CHECKING)
        show { BorrowChoiceRoute() }
        tap("borrow-card")
        tap("borrow-new-card")
        assertEquals(listOf<Route>(Route.EditAccount(type = "credit_card")), opened)
        val card = visa()
        waitFor("the cash advance of the new card") { opened.size == 2 }
        assertEquals(Route.NewTransaction(card, type = "transfer"), opened.last())
        // Another account that appears later opens nothing.
        account("Savings", AccountType.SAVINGS)
        compose.waitForIdle()
        assertEquals(2, opened.size)
    }

    @Test
    fun `FR-DBT-003 the account asked for from a cash advance is already a credit card`() {
        me()
        show { com.yourfinanceapp.app.ui.accounts.EditAccountRoute(null, "credit_card") }
        node("acc-limit")
        node("acc-advance-rate")
        type("acc-name", "Visa")
        amount("acc-limit", "2000000")
        type("acc-rate", "24")
        tap("acc-rate-namv")
        tap("acc-save")
        confirm(Action.ACCOUNT_CREATED.done)
        val card = runBlocking { db.ledger().observeAccountsOnce().single() }
        assertEquals(listOf<Any?>("credit_card", 200_000_000L), listOf(card.type, card.creditLimitMinor))
        assertEquals(1, backs)
    }

    @Test
    fun `AC-TRX-029-04 a cash advance keeps its automatic description before the user's own note`() {
        me()
        val checking = account("Checking", AccountType.CHECKING)
        val card = visa()
        show { NewTransactionRoute(card, "transfer") }
        keys("500000")
        tap("installments-more")
        waitFor("the installments") { shown("260.000,00 COP") && shown("15.000,00 COP") }
        type("note", "For the trip")
        tap("save-transaction")
        confirm(Action.TRANSACTION_RECORDED.done)
        assertEquals("I took a cash advance from card Visa for 500.000,00 COP\nFor the trip", latest(card).note)
        assertEquals(listOf(-50_000_000L, 50_000_000L), listOf(balance(card), balance(checking)))
        // Its two installments are planned, as shown.
        val planned = runBlocking { db.plans().pending() }
        assertEquals(listOf(26_000_000L, 25_500_000L), planned.map { it.principalMinor!! + it.interestMinor!! })
        assertEquals(1, backs)
    }

    @Test
    fun `DEC-174 when both notes do not fit, the user keeps theirs or takes the description to edit it`() {
        me()
        account("Checking", AccountType.CHECKING)
        val card = visa()
        val long = "x".repeat(com.yourfinanceapp.rules.text.TextLimits.NOTE)
        show { NewTransactionRoute(card, "transfer") }
        keys("1000")
        type("note", long)
        tap("save-transaction")
        waitFor("the question about the note") { shown("The note is too long") }
        tap("confirm-yes")
        told(R.string.dbt_note_edit_then_save, error = false)
        tap("save-transaction")
        confirm(Action.TRANSACTION_RECORDED.done)
        assertEquals("I took a cash advance from card Visa for 1.000,00 COP", latest(card).note)
    }

    @Test
    fun `DEC-174 a transfer that is not a cash advance gets no description`() {
        me()
        val checking = account("Checking", AccountType.CHECKING, 100_000_00)
        val savings = account("Savings", AccountType.SAVINGS)
        show { NewTransactionRoute(checking, "transfer") }
        keys("1000")
        tap("choose-to-account")
        tap("to-account-$savings")
        tap("save-transaction")
        confirm(Action.TRANSACTION_RECORDED.done)
        assertNull(latest(checking).note)
    }

    @Test
    fun `AC-DBT-003-04 what is owed on a card is in the debts, only while everything borrowed is looked at`() {
        me()
        val card = visa(balance = -30_000_000)
        show { DebtsRoute() }
        waitFor("what the card owes") { exists("card-debt-$card") }
        tap("card-debt-$card")
        assertEquals(Route.AccountDetail(card), opened.last())
        tap("debts-kind-lent")
        waitFor("only what is owed to the user") { !exists("card-debts") }
    }

    @Test
    fun `BR-XCT-010 a repayment that is not confirmed stays in its sheet, and closes it once recorded`() {
        me()
        val wallet = account("Wallet", balance = 50_000_000)
        runBlocking {
            db.counterparties().upsertRow(CounterpartyEntity("cp-luis", "Luis", "G"))
            db.debts().upsert(DebtEntity("d-1", "borrowed", "cp-luis", wallet, "COP", 20_000_000, 20_000_000, "2026-04-30", "active", null, 0))
        }
        show { DebtsRoute() }
        tap("debt-record-d-1")
        amount("record-amount", "50000")
        tap("record-save")
        tap("confirm-no")
        assertTrue(exists("debt-record-sheet"))
        assertTrue(shown("50.000", substring = true))
        tap("record-save")
        confirm(Action.DEBT_RECORD_ADDED.done)
        waitFor("the sheet to close") { !exists("debt-record-sheet") }
        assertFalse(exists("record-amount"))
        assertEquals(15_000_000L, runBlocking { db.debts().debt("d-1")!!.outstandingMinor })
    }

    @Test
    fun `AC-ACC-024-08 a bank loan with installments is paid from them, and one without from the debt`() {
        me()
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        val input = com.yourfinanceapp.app.debts.domain.DebtInput(kind = com.yourfinanceapp.rules.debt.DebtKind.BORROWED, counterpartyId = "bank-1", accountId = checking,
            amountMinor = 120_000_000, dueDate = null, source = com.yourfinanceapp.rules.debt.DebtSource.BANK_LOAN, interestRate = java.math.BigDecimal("24"),
            rateType = com.yourfinanceapp.rules.interest.RateType.NAMV, termMonths = 12)
        val debt = runBlocking {
            db.counterparties().upsertRow(CounterpartyEntity("bank-1", "Banco Uno", "", kind = "bank"))
            later()
            ok(debts.create(input))
        }
        show { DebtsRoute() }
        tap("debt-record-$debt")
        val payment = com.yourfinanceapp.rules.interest.PlanIds.payment(com.yourfinanceapp.rules.interest.PlanIds.forTransaction(input.transactionId))
        waitFor("its planned payment") { opened == listOf<Route>(Route.PlannedDetail(payment)) }
        assertFalse(exists("record-amount"))
    }
}
