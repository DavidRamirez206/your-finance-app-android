package com.yourfinanceapp.app.ui.transactions

import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** What a new movement needs, what is refused and what is kept, as the user fills it (FR-TRX-001 to FR-TRX-003, FR-TRX-025, FR-TRX-030). */
class NewTransactionRouteTest : RouteTest() {
    private fun history() = runBlocking { db.ledger().observeHistory().first() }
    private fun digits(text: String) = text.forEach { tap("key-$it") }
    private fun expense(account: String, minor: Long) = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = minor, accountId = account, categoryId = groceries, paymentMethod = PaymentMethod.CASH, note = "Market")))
    }

    @Test
    fun `FR-TRX-002 each thing that is missing is told in turn, and what was filled stays`() {
        me()
        val wallet = account("Wallet", AccountType.CASH, 10_000_00)
        show { NewTransactionRoute(wallet) }
        waitFor("the account") { shown("Wallet") }
        // Without an amount.
        tap("key-save")
        waitFor("the amount asked") { notices.lastOrNull()?.second == true }
        val first = notices.last().first
        tap("amount")
        digits("500")
        tap("choose-category")
        tap("pick-$groceries")
        tap("save-transaction")
        saved()
        assertTrue(first != Action.TRANSACTION_RECORDED.done)
        assertEquals(500_00L, history().single().amountMinor)
    }

    @Test
    fun `BR-ACC-004 what the account cannot pay is refused, nothing is recorded and the form stays`() {
        me()
        val wallet = account("Wallet", AccountType.CASH, 10_000_00)
        show { NewTransactionRoute(wallet) }
        waitFor("the account") { shown("Wallet") }
        digits("10001")
        tap("choose-category")
        tap("pick-$groceries")
        tap("save-transaction")
        waitFor("the refusal") { notices.singleOrNull()?.second == true }
        assertTrue(history().isEmpty())
        assertEquals(0, backs)
        node("new-transaction-screen")
    }

    @Test
    fun `AC-TRX-025-01 the latest movement is corrected after confirming, and declining changes nothing`() {
        me()
        val wallet = account("Wallet", AccountType.CASH, 10_000_00)
        val id = expense(wallet, 1_000_00)
        val restore = showRestorable { NewTransactionRoute(null, editId = id) }
        waitFor("the movement") { shown("Market") }
        tap("amount")
        repeat(8) { tap("key-⌫") }
        digits("10000")
        // Android closes the app in the background: the correction is still there.
        restore()
        tap("key-save")
        tap("confirm-no")
        assertEquals(1_000_00L, history().single().amountMinor)
        tap("save-transaction")
        confirm(Action.TRANSACTION_EDITED.done)
        assertEquals(10_000_00L, history().single().amountMinor)
        assertEquals(0L, balance(wallet))
        assertEquals(1, backs)
    }

    @Test
    fun `AC-TRX-012-01 DEC-190 an income is written by its gross amount and its costs, which can be taken away`() {
        me()
        val wallet = account("Wallet", AccountType.CASH, 0)
        show { NewTransactionRoute(wallet, type = "income") }
        waitFor("the account") { shown("Wallet") }
        tap("choose-category")
        tap("pick-$salary")
        tap("gross")
        digits("1200")
        fun cost(concept: String, minor: String) {
            tap("cost-add")
            type("cost-concept", concept)
            amount("cost-amount", minor)
            tap("cost-save")
            closed("cost-sheet")
        }
        cost("Fuel", "1500")
        // The costs take more than what came in: it is said, and it is not recorded.
        waitFor("what is wrong") { exists("costs-exceed") }
        tap("cost-remove-0")
        cost("Fuel", "150")
        cost("Fees", "50")
        waitFor("what enters") { shown("Total operating costs: 200", substring = true) }
        tap("key-save")
        saved()
        assertEquals(1_000_00L, balance(wallet))
        assertEquals(1_000_00L, history().single().amountMinor)
    }

    @Test
    fun `FR-TRX-030 a movement is repeated as a new one of today, with everything it had`() {
        me()
        val wallet = account("Wallet", AccountType.CASH, 10_000_00)
        val id = expense(wallet, 1_000_00)
        show { NewTransactionRoute(null, repeatId = id) }
        waitFor("the movement") { shown("Market") }
        tap("save-transaction")
        saved()
        assertEquals(listOf(1_000_00L, 1_000_00L), history().map { it.amountMinor })
        assertEquals(8_000_00L, balance(wallet))
        assertEquals(1, history().count { it.id == id })
    }

    @Test
    fun `BR-XCT-010 a second touch on save records nothing more`() {
        me()
        val wallet = account("Wallet", AccountType.CASH, 10_000_00)
        show { NewTransactionRoute(wallet) }
        waitFor("the account") { shown("Wallet") }
        digits("500")
        tap("choose-category")
        tap("pick-$groceries")
        tap("save-transaction")
        tap("save-transaction")
        waitFor("it is recorded") { notices.isNotEmpty() }
        tap("save-transaction")
        assertEquals(1, history().size)
        assertEquals(1, backs)
        assertEquals(9_500_00L, balance(wallet))
    }
}
