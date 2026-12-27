package com.yourfinanceapp.app.ui.transactions

import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** A new record starts where the last one of its type was made (BR-TRX-029). */
class UsualAccountRouteTest : RouteTest() {
    private fun spent(account: String, method: PaymentMethod) = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 1_000_00, accountId = account, categoryId = groceries, paymentMethod = method)))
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
}
