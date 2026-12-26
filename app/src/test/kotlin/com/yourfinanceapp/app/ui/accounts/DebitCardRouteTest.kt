package com.yourfinanceapp.app.ui.accounts

import androidx.compose.ui.test.assertIsSelected
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.ui.transactions.NewTransactionRoute
import com.yourfinanceapp.rules.ledger.AccountType
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

/** The debit card of a savings or checking account, from where it is registered to what is paid with it (DEC-235). */
class DebitCardRouteTest : RouteTest() {
    private fun card(account: String): String? = runBlocking { db.ledger().account(account)!!.debitCard }
    private fun setCard(account: String, name: String) = runBlocking { ok(accounts.setDebitCard(account, name)) }
    private fun latest(account: String): TransactionEntity = runBlocking { db.ledger().transaction(db.ledger().latestEntry(account)!!.transactionId)!! }

    @Test
    fun `AC-ACC-022-01 a debit card is added from a new account, tied to the account it takes the money from`() {
        me()
        val savings = account("Bank", AccountType.SAVINGS)
        val other = account("Payroll", AccountType.CHECKING)
        val wallet = account("Wallet")
        show { EditAccountRoute(null) }
        tap("acc-type-debit_card")
        waitFor("what a debit card is") { shown("comes out of a savings or checking account", substring = true) }
        // Only the accounts a debit card can take its money from.
        node("debit-account-$other")
        assertFalse(exists("debit-account-$wallet"))
        tap("debit-card-save")
        told(R.string.acc_debit_choose)
        tap("debit-account-$savings")
        tap("debit-card-save")
        told(R.string.msg_c_debit_card_missing, before = 1)
        type("debit-card-name", "Visa debit")
        tap("debit-card-save")
        waitFor("the question") { shown("What you buy with it will come out of Bank") }
        confirm(R.string.acc_debit_added)
        assertEquals("Visa debit", card(savings))
        assertNull(card(other))
        assertEquals(1, backs)
        val sent = outbox().last()
        assertEquals("UpdateAccount" to savings, sent.type to sent.entityId)
        assertEquals("Visa debit", Json.parseToJsonElement(sent.payload).jsonObject.getValue("debitCard").jsonPrimitive.content)
    }

    @Test
    fun `AC-ACC-022-04 without the account of the card, it is created with its card at once`() {
        me()
        show { EditAccountRoute(null) }
        tap("acc-type-debit_card")
        type("debit-card-name", "Visa debit")
        tap("debit-new-savings")
        node("acc-type-savings").assertIsSelected()
        type("acc-name", "Bank")
        amount("acc-initial", "100000")
        tap("acc-save")
        confirm(Action.ACCOUNT_CREATED.done)
        val account = runBlocking { db.ledger().observeAccountsOnce().single() }
        assertEquals(listOf("savings", "Visa debit"), listOf(account.type, account.debitCard))
    }

    @Test
    fun `AC-ACC-022-01 the card is renamed and removed from its account`() {
        me()
        val savings = account("Bank", AccountType.SAVINGS, balance = 50_000_00)
        setCard(savings, "Visa debit")
        show { EditAccountRoute(savings) }
        type("acc-debit-name", "Mastercard debit")
        tap("acc-save")
        confirm(Action.ACCOUNT_UPDATED.done)
        assertEquals("Mastercard debit", card(savings))
        tap("acc-debit")
        tap("acc-save")
        confirm(Action.ACCOUNT_UPDATED.done)
        assertNull(card(savings))
        assertFalse(exists("acc-type-debit_card"))
    }

    @Test
    fun `AC-TRX-008-05 an expense registers the missing card without leaving the form and is paid with it`() {
        me()
        val savings = account("Bank", AccountType.SAVINGS, balance = 100_000_00)
        show { NewTransactionRoute(savings) }
        "20000".forEach { tap("key-$it") }
        tap("method-new-debit-card")
        type("debit-card-name", "Visa debit")
        tap("debit-card-save")
        confirm(R.string.acc_debit_added)
        waitFor("the card among the methods") { exists("method-debit_card") }
        node("method-debit_card").assertIsSelected()
        assertFalse(exists("method-new-debit-card"))
        tap("choose-category")
        tap("pick-$restaurant")
        tap("save-transaction")
        confirm(Action.TRANSACTION_RECORDED.done)
        assertEquals("debit_card", latest(savings).paymentMethod)
        assertEquals(80_000_00L, balance(savings))
    }

    @Test
    fun `AC-TRX-008-05 the card is suggested for an expense, not for an income`() {
        me()
        val checking = account("Payroll", AccountType.CHECKING, balance = 100_000_00)
        setCard(checking, "Visa debit")
        show { NewTransactionRoute(checking) }
        waitFor("the suggested card") { exists("method-debit_card") }
        node("method-debit_card").assertIsSelected()
        tap("method-bank_transfer")
        node("method-bank_transfer").assertIsSelected()
        tap("type-income")
        waitFor("only the method of the account") { exists("method-by-account") }
        assertFalse(exists("method-debit_card"))
    }
}
