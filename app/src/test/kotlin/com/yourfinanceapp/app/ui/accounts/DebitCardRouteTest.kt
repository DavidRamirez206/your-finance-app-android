package com.yourfinanceapp.app.ui.accounts

import androidx.compose.ui.test.assertIsSelected
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.ui.shell.Route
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

/** The debit card of a savings or checking account, from where it is registered to what is paid with it (DEC-247). */
class DebitCardRouteTest : RouteTest() {
    private fun card(account: String): String? = runBlocking { db.cards().of(account).firstOrNull()?.name }
    private fun setCard(account: String, name: String): String = runBlocking { ok(cards.createDebit(name, account)) }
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
        assertEquals("CreateCard", sent.type)
        assertEquals(listOf("Visa debit", savings), Json.parseToJsonElement(sent.payload).jsonObject.let { p -> listOf("name", "accountId").map { p.getValue(it).jsonPrimitive.content } })
    }

    @Test
    fun `AC-ACC-022-04 without the account of the card, it is created with its card at once`() {
        me()
        show { EditAccountRoute(null) }
        tap("acc-type-debit_card")
        type("debit-card-name", "Visa debit")
        // BR-ACC-027: there is nothing to save without an account.
        node("debit-needs-account")
        assertFalse(exists("debit-card-save"))
        tap("debit-new-savings")
        node("acc-type-savings").assertIsSelected()
        type("acc-name", "Bank")
        amount("acc-initial", "100000")
        tap("acc-save")
        confirm(Action.ACCOUNT_CREATED.done)
        val account = runBlocking { db.ledger().observeAccountsOnce().single() }
        assertEquals(listOf("savings", "Visa debit"), listOf(account.type, card(account.id)))
        assertEquals(listOf("CreateAccount", "CreateCard"), outbox().map { it.type })
    }

    @Test
    fun `AC-ACC-022-01 the card is renamed, moved to another account and removed`() {
        me()
        val savings = account("Bank", AccountType.SAVINGS, balance = 50_000_00)
        val checking = account("Payroll", AccountType.CHECKING)
        val visa = setCard(savings, "Visa debit")
        show { CardRoute(visa) }
        tap("card-edit")
        type("debit-card-name", "Mastercard debit")
        tap("debit-account-$checking")
        tap("debit-card-save")
        confirm(R.string.card_updated)
        assertNull(card(savings))
        assertEquals("Mastercard debit", card(checking))
        tap("card-delete")
        confirm(R.string.card_deleted)
        assertNull(card(checking))
        waitFor("the way back") { backs == 1 }
    }

    @Test
    fun `AC-ACC-022-04 from the list of accounts, without a savings or checking one it is created first`() {
        me()
        account("Wallet")
        show { AccountsRoute(androidx.lifecycle.viewmodel.compose.viewModel { AccountsViewModel(db, androidx.test.core.app.ApplicationProvider.getApplicationContext()) }) }
        reach("accounts-list", "cards-new-debit")
        tap("cards-new-debit")
        node("debit-needs-account")
        tap("debit-new-checking")
        assertEquals(listOf<Route>(Route.EditAccount(type = "checking")), opened)
        val checking = account("Payroll", AccountType.CHECKING)
        node("debit-account-$checking")
        type("debit-card-name", "Visa debit")
        tap("debit-card-save")
        confirm(R.string.acc_debit_added)
        assertEquals("Visa debit", card(checking))
    }

    @Test
    fun `AC-ACC-025-03 a new debit card with its handling fee, that is paid when the user says so`() {
        me()
        val savings = account("Bank", AccountType.SAVINGS, balance = 50_000_00)
        show { EditAccountRoute(null) }
        tap("acc-type-debit_card")
        type("debit-card-name", "Visa debit")
        tap("fee-has")
        tap("debit-card-save")
        told(R.string.msg_c_amount_positive)
        amount("fee-amount", "15000")
        tap("fee-quarterly")
        tap("debit-card-save")
        confirm(R.string.acc_debit_added)
        val fee = runBlocking { db.cards().fee(db.cards().of(savings).single().id)!! }
        assertEquals(listOf<Any?>("Handling fee Visa debit", 15_000_00L, 3, savings), listOf(fee.name, fee.amountMinor, fee.recEvery, fee.accountId))
        assertEquals(50_000_00L, balance(savings))
    }

    @Test
    fun `AC-ACC-025-04 a credit card is created with the account it is paid from and its fee, which is then changed and removed`() {
        me()
        val savings = account("Bank", AccountType.SAVINGS)
        show { EditAccountRoute(null, "credit_card") }
        type("acc-name", "Gold")
        amount("acc-limit", "1000000")
        type("acc-rate", "2")
        tap("acc-rate-namv")
        tap("acc-paid-$savings")
        tap("fee-has")
        amount("fee-amount", "20000")
        tap("acc-save")
        confirm(Action.ACCOUNT_CREATED.done)
        val credit = runBlocking { db.cards().all().single { it.kind == "credit" } }
        assertEquals(savings, credit.accountId)
        assertEquals(credit.id to "credit_card", runBlocking { db.cards().fee(credit.id)!!.let { it.accountId to it.paymentMethod } })
    }

    @Test
    fun `AC-ACC-026-03 the unpaid fees add up in the card, are paid as far as the money goes, and the fee is changed and removed`() {
        me()
        val savings = account("Bank", AccountType.SAVINGS, balance = 32_000_00)
        val today = deviceNow.atZone(java.time.ZoneId.of("America/Bogota")).toLocalDate()
        val first = today.plusMonths(1).withDayOfMonth(5)
        val visa = runBlocking { ok(cards.createDebit("Visa debit", savings, com.yourfinanceapp.app.cards.domain.FeeInput("Fee", 15_000_00, first, com.yourfinanceapp.rules.card.FeeFrequency.MONTHLY))) }
        deviceNow = first.plusMonths(2).atStartOfDay(java.time.ZoneId.of("America/Bogota")).plusHours(10).toInstant()
        show { CardRoute(visa) }
        node("fee-owed")
        waitFor("three fees") { shown("3 fees to pay") }
        assertEquals(true, shown("The money covers 2 of 3", substring = true))
        tap("fee-pay")
        confirm(R.string.card_fee_paid_part)
        assertEquals(2_000_00L, balance(savings))
        waitFor("one left") { shown("1 fee to pay") }
        assertEquals("planned_payment", latest(savings).origin)
        tap("fee-edit")
        amount("fee-amount", "2000")
        tap("fee-save")
        confirm(R.string.card_fee_saved)
        waitFor("a fee that fits") { !exists("fee-reaches") }
        tap("fee-pay")
        confirm(R.string.card_fee_paid)
        assertEquals(0L, balance(savings))
        tap("fee-remove")
        confirm(R.string.card_fee_removed)
        assertNull(runBlocking { db.cards().fee(visa) })
        node("fee-add")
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
