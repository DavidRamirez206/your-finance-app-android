package com.yourfinanceapp.app.ui.debts

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.DebtEntity
import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.ledger.AccountType
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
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
        told(R.string.msg_c_account_missing)
        tap("debt-account")
        tap("debt-accounts-$wallet")
        amount("debt-amount", "10000")
        tap("debt-save")
        told(R.string.msg_c_person_missing, before = 1)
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

    /** Whether the open calendar lets [day] be chosen. */
    private fun offered(day: LocalDate): Boolean {
        node("day-dialog")
        if (day.month != LocalDate.now().month) compose.onNodeWithContentDescription("Change to previous month").performClick()
        val name = day.format(DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy", Locale.ENGLISH))
        return SemanticsProperties.Disabled !in compose.onNode(hasText(name, substring = true) and hasClickAction()).fetchSemanticsNode().config
    }

    @Test
    fun `BR-DBT-005 BR-DBT-020 a day that already passed is offered only for a debt that already existed`() {
        me()
        val yesterday = LocalDate.now().minusDays(1)
        show { NewDebtRoute("lent") }
        tap("debt-due")
        assertEquals(false, offered(yesterday))
        tap("day-cancel")
        tap("debt-existed")
        tap("debt-due")
        assertEquals(true, offered(yesterday))
    }

    @Test
    fun `BR-DBT-004 paying back more than what is owed is refused and records nothing`() {
        me()
        val wallet = account("Wallet", balance = 50_000_00)
        val id = debt(DebtKind.BORROWED, luis(), wallet, 20_000_00)
        show { DebtsRoute() }
        tap("debt-record-$id")
        amount("record-amount", "20001")
        assertEquals(true, shown("More than what is owed", substring = true))
        tap("record-save")
        told(R.string.msg_rule_dbt_004)
        assertEquals(20_000_00L, all().single().outstandingMinor)
        assertEquals(70_000_00L, balance(wallet))
    }

    @Test
    fun `BR-DBT-007 BR-DBT-015 a bank loan says each thing it lacks and keeps what is already there`() {
        me()
        val checking = account("Checking", AccountType.CHECKING, 0)
        runBlocking { db.counterparties().upsertRow(CounterpartyEntity("bank-1", "Banco Uno", "", kind = "bank")) }
        show { NewBankLoanRoute() }
        fun lacks(text: Int) { val before = notices.size; tap("loan-save"); told(text, before = before) }
        lacks(R.string.msg_c_account_missing)
        tap("loan-account")
        tap("loan-accounts-$checking")
        lacks(R.string.msg_c_loan_bank_missing)
        tap("loan-bank")
        tap("loan-banks-bank-1")
        lacks(R.string.msg_c_amount_malformed)
        amount("loan-amount", "1200000")
        lacks(R.string.msg_c_rate_missing)
        type("loan-rate", "24")
        lacks(R.string.msg_c_term_missing)
        type("loan-term", "12")
        declined("loan-save", "new-bank-loan")
        assertEquals(0, all().size)
        tap("loan-save")
        confirm(Action.DEBT_CREATED.done)
        assertEquals(1_200_000_00L, all().single().outstandingMinor)
    }

    @Test
    fun `BR-DBT-020 BR-DBT-021 a bank loan being paid already keeps its account as it is and plans what is left with its insurance`() {
        me()
        val checking = account("Checking", AccountType.CHECKING, 5_000_00)
        runBlocking { db.counterparties().upsertRow(CounterpartyEntity("bank-1", "Banco Uno", "", kind = "bank")) }
        show { NewBankLoanRoute() }
        tap("loan-existed")
        assertEquals(false, exists("loan-note"))
        tap("loan-bank")
        tap("loan-banks-bank-1")
        tap("loan-account")
        tap("loan-accounts-$checking")
        amount("loan-amount", "1200000")
        type("loan-rate", "24")
        type("loan-term", "12")
        amount("loan-insurance", "15000")
        tap("loan-save")
        confirm(Action.DEBT_CREATED.done)
        val loan = all().single()
        assertEquals(listOf<Any?>(true, 1_200_000_00L), listOf(loan.existed, loan.outstandingMinor))
        assertEquals(5_000_00L, balance(checking))
        val plan = runBlocking { db.plans().paymentsOfAccount(checking) }.single()
        assertEquals(List(12) { 15_000_00L }, runBlocking { db.plans().occurrencesOf(plan.id) }.map { it.insuranceMinor })
    }

    @Test
    fun `BR-DBT-018 the interest of a month opens an income of whoever lent, with its amount and what it is for`() {
        me()
        val wallet = account("Wallet", balance = 50_000_00)
        val luis = luis()
        val id = runBlocking { later(); ok(debts.create(DebtInput(kind = DebtKind.LENT, counterpartyId = luis, accountId = wallet, amountMinor = 20_000_00, dueDate = null, monthlyRate = java.math.BigDecimal("2.5")))) }
        show { DebtDetailRoute(id) }
        tap("debt-interest-record")
        val movement = opened.last() as Route.NewTransaction
        assertEquals(listOf<Any?>(wallet, "income", 500_00L, "COP"), listOf(movement.accountId, movement.type, movement.amountMinor, movement.currency))
        assertEquals(true, movement.note!!.contains("Luis"))
        assertEquals(20_000_00L, all().single().outstandingMinor)
    }
}
