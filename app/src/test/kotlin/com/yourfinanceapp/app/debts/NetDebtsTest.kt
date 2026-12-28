package com.yourfinanceapp.app.debts

import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.debts.domain.DebtUseCases
import com.yourfinanceapp.app.debts.domain.LinkedDebtUseCases
import com.yourfinanceapp.app.debts.domain.NetDebtUseCases
import com.yourfinanceapp.app.debts.domain.NetSettled
import com.yourfinanceapp.app.debts.domain.NetSettlement
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.ledger.AccountType
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** What two people owe each other, settled at once on the device (FR-DBT-016). */
class NetDebtsTest : SharedThingsTest() {
    private val debts by lazy { DebtUseCases(db, Outbox(db.outbox()), clock) }
    private val links by lazy { LinkedDebtUseCases(db, online, debts) }
    private val net by lazy { NetDebtUseCases(db, debts, links) }

    private fun why(r: RuleResult<*>) = assertIs<RuleResult.Rejected>(r, r.toString()).violation.let { it.ruleId to it.detail }
    private suspend fun left(debt: String) = db.debts().debt(debt)!!.let { it.outstandingMinor to it.status }

    /** Luis owes [lent] and is owed [borrowed], and "Wallet" ends with [wallet]. */
    private suspend fun both(lent: Long, borrowed: Long, wallet: Long = 0): String {
        me()
        db.counterparties().upsertRow(CounterpartyEntity("cp-luis", "Luis", "G", linkedUsername = "luis.x"))
        // The debts were made from another account, so "Wallet" only sees how they are settled.
        val bank = account("Bank", AccountType.SAVINGS, 100_000_00); val id = account("Wallet", balance = wallet)
        for ((name, kind, amount) in listOf(Triple("d-lent", DebtKind.LENT, lent), Triple("d-borrowed", DebtKind.BORROWED, borrowed))) {
            later()
            ok(debts.create(DebtInput(id = name, kind = kind, counterpartyId = "cp-luis", accountId = bank, amountMinor = amount, dueDate = LocalDate.parse("2026-04-30"))))
        }
        later()
        db.outbox().deleteAll()
        return id
    }

    private fun all(wallet: String, paid: Boolean = true) = NetSettlement("cp-luis", "COP", wallet, paid)

    @Test
    fun `AC-DBT-016-01 AC-DBT-016-02 the net is seen and settled with one payment`() = runBlocking<Unit> {
        val wallet = both(20_000_00, 15_000_00)
        assertEquals(listOf("Luis G" to 5_000_00L), net.observe().first().map { it.name to it.net.netMinor })
        // The check writes nothing.
        ok(net.check(all(wallet)))
        assertEquals(0L to 0, balance(wallet) to outbox().size)
        assertEquals(NetSettled(2, 2), ok(net.settle(all(wallet))))
        assertEquals(listOf(0L to "closed", 0L to "closed"), listOf(left("d-lent"), left("d-borrowed")))
        assertEquals(5_000_00L, balance(wallet))
        assertEquals(listOf("AddDebtRecord", "AddDebtRecord"), outbox().map { it.type })
        assertTrue(net.observe().first().isEmpty())
        assertEquals("BR-DBT-017" to "one_side", why(net.settle(all(wallet))))
    }

    @Test
    fun `AC-DBT-016-03 only what is owed both ways is cancelled and nobody pays`() = runBlocking<Unit> {
        val wallet = both(20_000_00, 15_000_00)
        ok(net.settle(all(wallet, paid = false)))
        assertEquals(listOf(5_000_00L to "active", 0L to "closed"), listOf(left("d-lent"), left("d-borrowed")))
        assertEquals(0L, balance(wallet))
    }

    @Test
    fun `AC-DBT-016-04 without enough for the net nothing is recorded`() = runBlocking<Unit> {
        val wallet = both(15_000_00, 20_000_00, wallet = 4_999_99)
        assertEquals("BR-ACC-004", rule(net.check(all(wallet))))
        assertEquals("BR-ACC-004", rule(net.settle(all(wallet))))
        assertEquals(listOf(15_000_00L to "active", 20_000_00L to "active"), listOf(left("d-lent"), left("d-borrowed")))
        assertEquals(4_999_99L to 0, balance(wallet) to outbox().size)
        // The account has to be in the currency of the debts.
        assertEquals("BR-DBT-017" to "currency", why(net.settle(all(account("Dollars", currency = "USD")))))
        assertEquals("BR-XCT-008", rule(net.settle(all("gone"))))
    }

    private fun linkLent(borrowerDebt: String?) = feed.row("debt_link", """{"id":"l-1","lender_id":"me","borrower_id":"u-luis","lender_debt_id":"d-lent","borrower_debt_id":${borrowerDebt?.let { "\"$it\"" }},
        "currency":"COP","amount_minor":2000000,"due_date":"2026-04-30","state":"${if (borrowerDebt == null) "pending" else "accepted"}"}""")

    @Test
    fun `BR-DBT-017 a linked debt goes to the other person, and a refusal later on is told`() = runBlocking<Unit> {
        val wallet = both(20_000_00, 15_000_00, wallet = 50_000_00)
        // Not accepted yet, it is not counted.
        linkLent(null); download()
        assertTrue(net.observe().first().isEmpty())
        linkLent("d-theirs"); download()
        assertEquals(5_000_00L, net.observe().first().single().net.netMinor)
        // Without a connection nothing is recorded.
        isOnline = false
        assertEquals("BR-XCT-009", rule(net.settle(all(wallet))))
        assertTrue(outbox().isEmpty() && api.sent.isEmpty())
        isOnline = true
        assertEquals(NetSettled(2, 2), ok(net.settle(all(wallet, paid = false))))
        assertEquals(listOf("AddDebtRecord"), api.types())
        assertEquals("d-lent", api.payload().getValue("debtId").toString().trim('"'))
        assertEquals(0L to "closed", left("d-borrowed"))
        assertEquals(35_000_00L, balance(wallet))
    }

    @Test
    fun `BR-DBT-017 what was recorded before a refusal stays, and it is said`() = runBlocking<Unit> {
        // The other side is the linked one: what Luis owes is recorded here and the server refuses the rest.
        val wallet = both(20_000_00, 15_000_00, wallet = 50_000_00)
        feed.row("debt_link", """{"id":"l-2","lender_id":"u-luis","borrower_id":"me","lender_debt_id":"d-theirs","borrower_debt_id":"d-borrowed","currency":"COP","amount_minor":1500000,"due_date":"2026-04-30","state":"accepted"}""")
        download()
        api.willAnswer(CommandResult.Accepted, CommandResult.Rejected("BR-DBT-004", "error.br_dbt_004"))
        assertEquals(NetSettled(1, 2), ok(net.settle(all(wallet))))
        assertEquals(0L to "closed", left("d-lent"))
        assertEquals(15_000_00L to "active", left("d-borrowed"))
    }
}
