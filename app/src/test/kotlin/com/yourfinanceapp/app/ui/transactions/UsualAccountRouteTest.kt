package com.yourfinanceapp.app.ui.transactions

import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** A new record starts where the last one of its type was made (BR-TRX-029). */
class UsualAccountRouteTest : RouteTest() {
    private fun spent(account: String, method: PaymentMethod) = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 1_000_00, accountId = account, categoryId = groceries, paymentMethod = method)))
    }

    private fun earned(account: String) = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.INCOME, amountMinor = 1_000_00, accountId = account, categoryId = salary, paymentMethod = PaymentMethod.BANK_TRANSFER)))
    }

    @Test
    fun `AC-TRX-002-13 the next expense only needs its amount and category`() {
        me()
        val wallet = account("Wallet", AccountType.CASH, 10_000_00)
        val savings = account("Savings", AccountType.SAVINGS, 50_000_00)
        spent(wallet, PaymentMethod.CASH)
        spent(savings, PaymentMethod.BANK_TRANSFER)
        show { NewTransactionRoute(null) }
        waitFor("the account of the last expense") { shown("Savings") }
        "20".forEach { tap("key-$it") }
        tap("choose-category")
        tap("pick-$groceries")
        saved()
        assertEquals(48_980_00L, balance(savings))
        assertEquals(9_000_00L, balance(wallet))
        assertEquals(PaymentMethod.BANK_TRANSFER.code, runBlocking { db.ledger().transaction(db.ledger().latestEntry(savings)!!.transactionId)!!.paymentMethod })
    }

    @Test
    fun `BR-TRX-029 changing the type proposes the account last used for it, and never replaces the one chosen`() {
        me()
        val savings = account("Savings", AccountType.SAVINGS, 50_000_00)
        account("Payroll", AccountType.CHECKING, 50_000_00).also { earned(it) }
        account("Wallet", AccountType.CASH, 10_000_00).also { spent(it, PaymentMethod.CASH) }
        show { NewTransactionRoute(null) }
        waitFor("the account of the last expense") { shown("Wallet") }
        tap("type-income")
        waitFor("the account of the last income") { shown("Payroll") }
        assertEquals(false, shown("Wallet"))
        tap("type-transfer")
        tap("type-expense")
        waitFor("the account of the last expense again") { shown("Wallet") }
        tap("choose-account")
        tap("account-$savings")
        waitFor("the chosen one") { shown("Savings") }
        tap("type-income")
        assertEquals(true, shown("Savings"))
    }

    @Test
    fun `AC-XCT-002-05 a new expense is recorded without a question and can be taken back`() {
        me()
        val wallet = account("Wallet", AccountType.CASH, 10_000_00)
        spent(wallet, PaymentMethod.CASH)
        show { NewTransactionRoute(null) }
        waitFor("the account of the last expense") { shown("Wallet") }
        "20".forEach { tap("key-$it") }
        tap("choose-category")
        tap("pick-$groceries")
        saved()
        assertEquals(1, backs)
        assertEquals(8_980_00L, balance(wallet))
        assertEquals(R.string.msg_done_trx_undone to false, runBlocking { undo!!() })
        assertEquals(9_000_00L, balance(wallet))
        // Taken back already: it says so and changes nothing.
        assertEquals(true, runBlocking { undo!!() }.second)
        assertEquals(9_000_00L, balance(wallet))
    }

    @Test
    fun `AC-XCT-002-06 what was recorded after it stops the undo`() {
        me()
        val wallet = account("Wallet", AccountType.CASH, 10_000_00)
        spent(wallet, PaymentMethod.CASH)
        val first = runBlocking { db.ledger().latestEntry(wallet)!!.transactionId }
        spent(wallet, PaymentMethod.CASH)
        assertEquals(true, runBlocking { transactions.undone(first) }.second)
        assertEquals(8_000_00L, balance(wallet))
    }

    @Test
    fun `AC-TRX-002-13 an account chosen on the way in, or closed since, is not replaced`() = runBlocking {
        me()
        val wallet = account("Wallet", AccountType.CASH, 10_000_00)
        val savings = account("Savings", AccountType.SAVINGS, 50_000_00)
        spent(savings, PaymentMethod.CASH)
        val options = loadTransactionOptions(db, names, categories)
        assertEquals(savings, options.usualAccount(TransactionType.EXPENSE))
        // Nothing was earned yet, so an income asks for its account.
        assertEquals(null, options.usualAccount(TransactionType.INCOME))
        assertEquals(null, options.copy(accounts = options.accounts.filter { it.id == wallet }).usualAccount(TransactionType.EXPENSE))
        show { NewTransactionRoute(wallet) }
        waitFor("the chosen account") { shown("Wallet") }
        assertEquals(false, shown("Savings"))
    }

    @Test
    fun `AC-SHP-010-03 the purchase of a list marks its items, and taking it back leaves them to record`() {
        me()
        val wallet = account("Wallet", AccountType.CASH, 10_000_00)
        val list = runBlocking { ok(shopping.create("Market", null, "COP", listOf(com.yourfinanceapp.app.shopping.domain.ItemInput("Eggs", 1_000_00, bought = true)))) }
        val eggs = runBlocking { db.shopping().items(list).single().id }
        show { NewTransactionRoute(wallet, type = "expense", amountMinor = 1_000_00, currency = "COP", note = "Market", list = RecordedList(list, listOf(eggs))) }
        tap("choose-category")
        tap("pick-$groceries")
        saved()
        assertEquals(9_000_00L, balance(wallet))
        assertEquals(true, runBlocking { db.shopping().item(eggs)!!.recorded })
        assertEquals(false, runBlocking { undo!!() }.second)
        assertEquals(false, runBlocking { db.shopping().item(eggs)!!.recorded })
    }

    @Test
    fun `AC-SHP-010-04 the expense stays when the list can no longer be marked`() {
        me()
        val wallet = account("Wallet", AccountType.CASH, 10_000_00)
        show { NewTransactionRoute(wallet, type = "expense", amountMinor = 1_000_00, currency = "COP", note = "Market", list = RecordedList("l-none", listOf("i-1"))) }
        tap("choose-category")
        tap("pick-$groceries")
        saved(R.string.shp_record_unmarked)
        assertEquals(9_000_00L, balance(wallet))
    }

    @Test
    fun `AC-TRX-033-01 a transfer with its cost is recorded in one go, and taken back in one go`() {
        me()
        val savings = account("Savings", AccountType.SAVINGS, 50_000_00)
        val wallet = account("Wallet", AccountType.CASH)
        show { NewTransactionRoute(savings, "transfer", amountMinor = 10_000_00) }
        tap("choose-to-account")
        tap("to-account-$wallet")
        amount("transfer-cost", "200")
        tap("method-bank_transfer")
        saved()
        assertEquals(39_800_00L to 10_000_00L, balance(savings) to balance(wallet))
        val recorded = runBlocking { db.ledger().observeHistory().first() }
        assertEquals(listOf("transfer", "expense"), recorded.map { it.type })
        // BR-TRX-009: the transfer is the latest of both accounts, so it can still be corrected.
        assertEquals(recorded[0].id to recorded[0].id, runBlocking { db.ledger().latestEntry(savings)!!.transactionId to db.ledger().latestEntry(wallet)!!.transactionId })
        assertEquals(R.string.msg_done_trx_undone to false, runBlocking { undo!!() })
        assertEquals(50_000_00L to 0L, balance(savings) to balance(wallet))
    }

    @Test
    fun `BR-TRX-029 the cost of a transfer does not change the usual account of the expenses`() = runBlocking {
        me()
        val wallet = account("Wallet", AccountType.CASH, 50_000_00)
        val savings = account("Savings", AccountType.SAVINGS, 50_000_00)
        db.ledger().upsertCategory(com.yourfinanceapp.app.core.db.CategoryEntity("cat-fees", null, "expense", null, "financial_expenses_fees", "must", "cat_finance_fees"))
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 1_000_00, accountId = wallet, categoryId = restaurant, paymentMethod = PaymentMethod.CASH)))
        later()
        ok(transactions.recordTransfer(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 10_000_00, sourceAccountId = savings, destinationAccountId = wallet, paymentMethod = PaymentMethod.BANK_TRANSFER), 200_00))
        assertEquals(wallet, db.ledger().lastByHand("expense")!!.accountId)
        assertEquals("cat-fees", db.ledger().observeHistory().first().single { it.accountId == savings }.categoryId)
    }

    @Test
    fun `AC-TRX-033-02 when the account does not cover both, nothing is recorded`() {
        me()
        val savings = account("Savings", AccountType.SAVINGS, 10_000_00)
        val wallet = account("Wallet", AccountType.CASH)
        val waiting = runBlocking { db.outbox().all().size }
        show { NewTransactionRoute(savings, "transfer", amountMinor = 10_000_00) }
        tap("choose-to-account")
        tap("to-account-$wallet")
        amount("transfer-cost", "200")
        tap("method-bank_transfer")
        tap("save-transaction")
        told(R.string.msg_c_insufficient_balance)
        assertEquals(10_000_00L to 0L, balance(savings) to balance(wallet))
        assertEquals(waiting, runBlocking { db.outbox().all().size })
        assertEquals(0, backs)
    }

    @Test
    fun `AC-TRX-033-03 the cost of a cash advance is charged to the card, and an expense asks for none`() = runBlocking {
        me()
        val card = visa()
        val wallet = account("Wallet", AccountType.CASH)
        later()
        ok(transactions.recordTransfer(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 20_000_00, sourceAccountId = card, destinationAccountId = wallet, paymentMethod = PaymentMethod.CASH), 500_00))
        assertEquals(-20_500_00L, balance(card))
        assertEquals("credit_card", db.ledger().observeHistory().first().single { it.type == "expense" }.paymentMethod)
        show { NewTransactionRoute(wallet, "expense") }
        assertEquals(false, exists("transfer-cost"))
    }
}
