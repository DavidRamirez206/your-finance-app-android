package com.yourfinanceapp.app.ui.transactions

import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.ui.debts.NewBankLoanRoute
import com.yourfinanceapp.app.ui.debts.NewDebtRoute
import com.yourfinanceapp.app.ui.planned.EditPlannedRoute
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.rules.counterparty.CounterpartyKind
import com.yourfinanceapp.rules.ledger.AccountType
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** UI-XCT-012: a movement, a planned payment and a debt offer the same contacts and accounts, and create them the same way. */
@RunWith(RobolectricTestRunner::class)
class SameChoicesTest : RouteTest() {
    private lateinit var shop: String
    private lateinit var bank: String

    private fun contacts() = runBlocking {
        shop = ok(people.create("Corner shop", null, kind = CounterpartyKind.COMPANY))
        bank = ok(people.create("First bank", null, kind = CounterpartyKind.BANK))
        ok(people.create("Luis", "Prueba"))
    }

    /** The list says what each one is, and a company is created from it and chosen. */
    private fun choosesACompany(open: String, list: String, new: String, banks: Boolean) {
        tap(open)
        node("$list-$shop")
        assertEquals(listOf(true, banks, true), listOf(shown("Company"), exists("$list-$bank"), shown("Person")))
        tap(new)
        assertEquals(banks, exists("person-kind-bank"))
        tap("person-kind-company")
        type("person-first", "Bakery")
        tap("person-sheet-save")
        tap("contact-save")
        // The sheet already shows what was typed in it: the company is stored once it closes.
        closed("person-first")
        waitFor("the company in the form") { shown("Bakery") }
        val made = runBlocking { db.counterparties().all().single { it.firstName == "Bakery" } }
        assertEquals("company" to true, made.kind to made.saved)
    }

    @Test
    fun `AC-CPT-002-03 a movement is paid to a person, a company or a bank`() {
        me(); account("Cash", AccountType.CASH); contacts()
        show { NewTransactionRoute(null) }
        choosesACompany("choose-person", "person", "person-new", banks = true)
    }

    @Test
    fun `AC-CPT-002-03 a planned payment is paid to a person, a company or a bank`() {
        me(); account("Cash", AccountType.CASH); contacts()
        show { EditPlannedRoute(null) }
        choosesACompany("pln-person", "pln-people", "pln-person-new", banks = true)
    }

    @Test
    fun `AC-CPT-002-03 a debt is with a person or a company, and a bank has its own loan`() {
        me(); account("Cash", AccountType.CASH); contacts()
        show { NewDebtRoute("borrowed") }
        choosesACompany("debt-person", "debt-people", "debt-person-new", banks = false)
    }

    /** The missing account is created from the list, and the form goes on with it. */
    private fun createsTheAccount(cash: String, open: String, list: String) {
        waitFor("the accounts") { exists(open) }
        tap(open)
        node("$list-$cash")
        tap("account-new")
        assertEquals(listOf<Route>(Route.EditAccount()), opened.toList())
        account("New one", AccountType.SAVINGS)
        waitFor("the new account in the form") { shown("New one", substring = true) }
    }

    @Test
    fun `UI-XCT-012 a planned payment creates the account it needs`() {
        me(); val cash = account("Cash", AccountType.CASH)
        show { EditPlannedRoute(null) }
        createsTheAccount(cash, "pln-account", "pln-accounts")
    }

    @Test
    fun `UI-XCT-012 a debt creates the account it needs`() {
        me(); val cash = account("Cash", AccountType.CASH)
        show { NewDebtRoute("lent") }
        createsTheAccount(cash, "debt-account", "debt-accounts")
    }

    @Test
    fun `UI-XCT-012 a bank loan creates the account it needs`() {
        me(); val cash = account("Cash", AccountType.CASH)
        show { NewBankLoanRoute() }
        createsTheAccount(cash, "loan-account", "loan-accounts")
    }

    @Test
    fun `UI-XCT-012 a repayment creates the account it needs, and what is lent never offers a credit card`() {
        me(); val cash = account("Cash", AccountType.CASH, 100_000_00); val gold = visa()
        val luis = runBlocking { ok(people.create("Luis", "Prueba")) }
        val debt = runBlocking { ok(debts.create(com.yourfinanceapp.app.debts.domain.DebtInput(kind = com.yourfinanceapp.rules.debt.DebtKind.LENT, counterpartyId = luis, accountId = cash, amountMinor = 50_000_00, dueDate = null))) }
        show { com.yourfinanceapp.app.ui.debts.DebtsRoute() }
        tap("debt-record-$debt")
        tap("record-account")
        node("record-accounts-$cash")
        assertEquals(false, exists("record-accounts-$gold"))
        tap("record-accounts-$cash")
        tap("record-increase")
        tap("record-account")
        node("record-accounts-$cash")
        assertEquals(false, exists("record-accounts-$gold"))
        tap("account-new")
        assertEquals(listOf<Route>(Route.EditAccount()), opened.toList())
        account("New one", AccountType.SAVINGS)
        waitFor("the new account in the sheet") { shown("New one", substring = true) }
    }

    private fun debit(account: String, name: String): String = runBlocking { ok(cards.createDebit(name, account)) }

    @Test
    fun `AC-TRX-008-07 with several debit cards in the account, the expense asks which one and remembers it`() {
        me()
        val nequi = account("Nequi", AccountType.SAVINGS, 500_000_00)
        val visa = debit(nequi, "Visa"); val master = debit(nequi, "Mastercard")
        show { NewTransactionRoute(nequi, amountMinor = 10_000_00) }
        node("method-card-$visa"); node("method-card-$master")
        tap("choose-category"); tap("pick-$groceries")
        val before = notices.size
        tap("save-transaction")
        told(R.string.msg_trx_which_card, before = before)
        tap("method-card-$master")
        saved()
        assertEquals(master, runBlocking { db.ledger().lastByHand("expense")?.debitCardId })
    }

    @Test
    fun `AC-TRX-008-07 the next expense of the account starts with the debit card used last`() {
        me()
        val nequi = account("Nequi", AccountType.SAVINGS, 500_000_00)
        debit(nequi, "Visa"); val master = debit(nequi, "Mastercard")
        runBlocking { ok(transactions.record(com.yourfinanceapp.app.transactions.domain.TransactionInput(id = "t-1", type = com.yourfinanceapp.rules.ledger.TransactionType.EXPENSE, amountMinor = 100, accountId = nequi, categoryId = groceries,
            paymentMethod = com.yourfinanceapp.rules.ledger.PaymentMethod.DEBIT_CARD, debitCardId = master))) }
        show { NewTransactionRoute(nequi, amountMinor = 10_000_00) }
        node("method-card-$master")
        tap("choose-category"); tap("pick-$groceries")
        saved()
        assertEquals(listOf<String?>(master, master), runBlocking { db.ledger().transactions(db.ledger().entries(nequi).map { it.transactionId }).map { it.debitCardId } })
    }

    @Test
    fun `AC-TRX-008-08 an expense says if it is paid from an account or with a credit card, each in its own list`() {
        me()
        val cash = account("Cash", AccountType.CASH); val nequi = account("Nequi", AccountType.SAVINGS)
        val visa = visa()
        show { NewTransactionRoute(null) }
        tap("choose-account")
        node("account-$cash"); node("account-$nequi")
        assertEquals(false, exists("account-$visa"))
        tap("account-$nequi")
        // The only credit card is chosen at a touch.
        waitFor("the account chosen") { shown("Nequi") && !exists("account-list") }
        tap("pay-with-credit_card")
        waitFor("the card") { shown("Visa") && exists("installments-card") }
        tap("choose-account")
        node("account-$visa")
        assertEquals(false, exists("account-$cash"))
        tap("account-$visa")
        tap("pay-with-account")
        node("account-$cash")
        tap("account-$cash")
        waitFor("the account") { shown("Cash") && !exists("installments-card") }
    }

    @Test
    fun `AC-TRX-008-08 a planned expense says it the same way`() {
        me()
        val cash = account("Cash", AccountType.CASH); val visa = visa()
        show { EditPlannedRoute(null) }
        // Each one in its own list, once they are read.
        tap("pln-account")
        node("pln-accounts-$cash")
        assertEquals(false, exists("pln-accounts-$visa"))
        tap("pln-accounts-$cash")
        tap("pln-pay-with-credit_card")
        waitFor("the card") { shown("Visa") }
        tap("pln-account")
        node("pln-accounts-$visa")
    }
}
