package com.yourfinanceapp.app.ui.debts

import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.db.DebtEntity
import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.ledger.AccountType
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** Debts with a person or a bank, from the list to their detail, over the real database (FR-DBT-001 to FR-DBT-009). */
class DebtRouteTest : RouteTest() {
    private fun all(): List<DebtEntity> = runBlocking { db.debts().observeAll().first() }
    private fun luis() = runBlocking { ok(people.create("Luis", "Mora")) }
    private fun debt(kind: DebtKind, person: String, account: String, minor: Long, due: LocalDate? = null): String =
        runBlocking { later(); ok(debts.create(DebtInput(kind = kind, counterpartyId = person, accountId = account, amountMinor = minor, dueDate = due))) }

    @Test
    fun `FR-DBT-001 what is lent is recorded after confirming, what is missing is told, and what was typed outlives a restore`() {
        me()
        val wallet = account("Wallet", balance = 50_000_00)
        val luis = luis()
        val restore = showRestorable { NewDebtRoute("lent") }
        tap("debt-save")
        waitFor("the account asked") { notices.size == 1 }
        tap("debt-account")
        tap("debt-accounts-$wallet")
        amount("debt-amount", "10000")
        tap("debt-save")
        waitFor("the person asked") { notices.size == 2 }
        assertEquals(listOf(true, true), notices.map { it.second })
        tap("debt-person")
        tap("debt-people-$luis")
        restore()
        declined("debt-save", "new-debt")
        assertEquals(0, all().size)
        tap("debt-save")
        confirm(Action.DEBT_CREATED.done)
        assertEquals(listOf("lent" to 10_000_00L), all().map { it.kind to it.outstandingMinor })
        assertEquals(40_000_00L, balance(wallet))
    }

    @Test
    fun `BR-DBT-006 lending more than the account holds is refused and moves nothing`() {
        me()
        val wallet = account("Wallet", balance = 5_000_00)
        val luis = luis()
        show { NewDebtRoute("lent") }
        tap("debt-person")
        tap("debt-people-$luis")
        tap("debt-account")
        tap("debt-accounts-$wallet")
        amount("debt-amount", "10000")
        tap("debt-save")
        waitFor("the refusal") { notices.singleOrNull()?.second == true }
        assertEquals(0, all().size)
        assertEquals(5_000_00L, balance(wallet))
    }

    @Test
    fun `DEC-182 a bank used only this time is named in the loan and in its note`() {
        me()
        val checking = account("Checking", AccountType.CHECKING, 0)
        show { NewBankLoanRoute() }
        tap("loan-bank")
        tap("loan-new-bank")
        type("bank-name", "Banco Uno")
        tap("bank-save")
        tap("contact-once")
        waitFor("its name") { shown("Banco Uno", substring = true) && !exists("bank-sheet") }
        tap("loan-account")
        tap("loan-accounts-$checking")
        amount("loan-amount", "1200000")
        type("loan-rate", "24")
        type("loan-term", "12")
        tap("loan-save")
        confirm(Action.DEBT_CREATED.done)
        val loan = all().single()
        assertEquals(true, runBlocking { db.ledger().transaction(loan.originTransactionId!!)!!.note!! }.startsWith("Banco Uno"))
        assertEquals(1_200_000_00L, balance(checking))
    }

    @Test
    fun `BR-DBT-009 a credit card that was going to pay is not kept to receive more borrowed money`() {
        me()
        val wallet = account("Wallet", balance = 50_000_00)
        val visa = visa()
        val id = debt(DebtKind.BORROWED, luis(), wallet, 20_000_00)
        show { DebtsRoute() }
        tap("debt-record-$id")
        tap("record-account")
        tap("record-accounts-$visa")
        waitFor("the card") { shown("Account: Visa") }
        tap("record-increase")
        waitFor("no account") { !shown("Account: Visa") }
        amount("record-amount", "1000")
        tap("record-save")
        told(R.string.msg_c_account_missing)
        assertEquals(20_000_00L, all().single().outstandingMinor)
    }

    @Test
    fun `FR-DBT-005 the search without results says it, and a debt opens its detail`() {
        me()
        val id = debt(DebtKind.LENT, luis(), account("Wallet", balance = 50_000_00), 20_000_00)
        show { DebtsRoute() }
        node("debt-$id")
        tap("debts-search-toggle")
        type("debts-search", "ana")
        waitFor("nothing found") { !exists("debt-$id") && shown("No results") }
        type("debts-search", "lui")
        tap("debt-$id")
        assertEquals(Route.DebtDetail(id), opened.last())
    }

    @Test
    fun `FR-DBT-007 BR-DBT-005 the date moves to a later one after confirming, also when Android closed the app at the question`() {
        me()
        val due = LocalDate.now().plusMonths(2)
        val id = debt(DebtKind.LENT, luis(), account("Wallet", balance = 50_000_00), 20_000_00, due)
        val restore = showRestorable { DebtDetailRoute(id) }
        tap("debt-extend")
        restore()
        // The calendar opens on the first day it can move to.
        tap("day-save")
        node("confirm-yes")
        restore()
        confirm(Action.DEBT_EXTENDED.done)
        assertEquals(due.plusDays(1).toString(), all().single().dueDate)
    }

    @Test
    fun `FR-DBT-018 what is owed is forgiven after confirming, and owed again`() {
        me()
        val wallet = account("Wallet", balance = 50_000_00)
        val id = debt(DebtKind.LENT, luis(), wallet, 20_000_00)
        val restore = showRestorable { DebtDetailRoute(id) }
        tap("debt-forgive")
        tap("confirm-no")
        assertEquals("active", all().single().status)
        tap("debt-forgive")
        node("confirm-yes")
        restore()
        confirm(Action.DEBT_FORGIVEN.done)
        assertEquals("closed" to 20_000_00L, all().single().let { it.status to it.forgivenMinor })
        tap("debt-unforgive")
        confirm(Action.DEBT_OWED_AGAIN.done)
        assertEquals("active" to 20_000_00L, all().single().let { it.status to it.outstandingMinor })
        assertEquals(30_000_00L, balance(wallet))
        assertNull(all().single().dueDate)
    }
}
