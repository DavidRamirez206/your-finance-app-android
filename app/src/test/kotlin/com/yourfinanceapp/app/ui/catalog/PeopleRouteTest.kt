package com.yourfinanceapp.app.ui.catalog

import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.counterparties.data.CounterpartyApi
import com.yourfinanceapp.app.counterparties.domain.CounterpartyUseCases
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.counterparty.CounterpartyKind
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** The contacts screen on the real database: a person with or without a last name, a company, a bank, and deleting them. */
class PeopleRouteTest : RouteTest() {
    private val cases by lazy { CounterpartyUseCases(db, Outbox(db.outbox()), clock, CounterpartyApi { _, _ -> error("offline") }) }
    private val model by lazy { PeopleViewModel(cases) }

    private fun stored(first: String, last: String = "", kind: CounterpartyKind = CounterpartyKind.PERSON) =
        runBlocking { ok(cases.create(first, last, kind = kind)).also { db.outbox().deleteAll() } }

    private fun contact(id: String) = runBlocking { db.counterparties().counterparty(id)!! }

    @Test
    fun `AC-CPT-001-02 a person is saved with the name alone`() {
        me()
        show { PeopleRoute(model) }
        tap("people-new")
        type("person-first", "Ana")
        tap("person-sheet-save")
        tap("confirm-yes")
        closed("person-first")
        waitFor("the contact") { shown("Ana") }
        assertEquals("CreateCounterparty", outbox().single().type)
    }

    @Test
    fun `BR-CPT-001 without a name nothing is asked, and what was typed stays`() {
        me()
        show { PeopleRoute(model) }
        tap("people-new")
        type("person-last", "Gómez")
        tap("person-sheet-save")
        waitFor("the refusal") { notices.singleOrNull()?.second == true }
        assertTrue(!exists("confirm-yes") && shown("Gómez") && outbox().isEmpty())
    }

    @Test
    fun `AC-CPT-003-04 a person is renamed, loses the last name and becomes a company`() {
        me(); val id = stored("Netflix", "Colombia")
        show { PeopleRoute(model) }
        tap("person-$id")
        type("person-last", "")
        tap("person-sheet-save")
        tap("confirm-yes")
        closed("person-first")
        waitFor("the last name to go") { contact(id).lastName.isEmpty() }
        tap("person-$id")
        tap("person-kind-company")
        tap("person-sheet-save")
        tap("confirm-yes")
        closed("person-first")
        waitFor("the company") { contact(id).kind == "company" }
    }

    @Test
    fun `BR-CPT-001 a bank stays a bank`() {
        me(); val id = stored("Banco Prueba", kind = CounterpartyKind.BANK)
        show { PeopleRoute(model) }
        tap("person-$id")
        node("person-first")
        assertTrue(!exists("person-kind-person") && !exists("person-last"))
    }

    @Test
    fun `BR-CPT-004 a contact in use is not deleted and it is said before asking`() {
        me(); val id = stored("Ana")
        val wallet = account("Wallet", balance = 50_00)
        runBlocking { ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 10_00, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH, counterpartyId = id))) }
        show { PeopleRoute(model) }
        tap("person-$id")
        tap("person-sheet-delete")
        waitFor("the refusal") { notices.singleOrNull()?.second == true }
        assertTrue(!exists("confirm-yes") && exists("person-first"))
    }

    @Test
    fun `FR-CPT-002 the search finds by any of the names`() {
        me(); val ana = stored("Ana"); val luis = stored("Luis", "Gómez")
        show { PeopleRoute(model) }
        node("person-$ana")
        type("people-search", "gom")
        waitFor("only Luis") { exists("person-$luis") && !exists("person-$ana") }
    }

    @Test
    fun `BR-SET-001 the contact being written and its question are still there when Android restores the app`() {
        me()
        val restore = showRestorable { PeopleRoute(model) }
        tap("people-new")
        tap("person-kind-company")
        type("person-first", "Netflix")
        restore()
        assertTrue(shown("Netflix") && !exists("person-last"))
        tap("person-sheet-save")
        node("confirm-yes")
        restore()
        tap("confirm-yes")
        closed("person-first")
        waitFor("the company") { runBlocking { db.counterparties().all() }.singleOrNull()?.kind == "company" }
    }
}
