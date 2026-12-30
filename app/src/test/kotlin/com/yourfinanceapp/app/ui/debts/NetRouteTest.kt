package com.yourfinanceapp.app.ui.debts

import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.rules.debt.DebtKind
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** UI-DBT-002: what two people owe each other, from the debts. */
class NetRouteTest : RouteTest() {
    private fun owe(account: String, lent: Long, borrowed: Long) = runBlocking {
        db.counterparties().upsertRow(CounterpartyEntity("cp-luis", "Luis", ""))
        ok(debts.create(DebtInput(id = "d-lent", kind = DebtKind.LENT, counterpartyId = "cp-luis", accountId = account, amountMinor = lent, dueDate = LocalDate.parse("2030-04-30")))); later()
        ok(debts.create(DebtInput(id = "d-borrowed", kind = DebtKind.BORROWED, counterpartyId = "cp-luis", accountId = account, amountMinor = borrowed, dueDate = LocalDate.parse("2030-04-30")))); later()
    }
    private fun left(debt: String) = runBlocking { db.debts().debt(debt)!!.outstandingMinor }

    @Test
    fun `AC-DBT-016-02 AC-DBT-016-03 both sides are seen, cancelled out and then settled, each change asked and told`() {
        me()
        val bank = account("Bank", balance = 100_000_00); val wallet = account("Wallet")
        owe(bank, 20_000_00, 15_000_00)
        show { DebtsRoute() }
        node("net-amount-cp-luis-COP")
        waitFor("who owes in the end") { shown("In the end, Luis owes you") }
        tap("net-settle-cp-luis-COP")
        waitFor("what happens") { shown("Luis pays you", substring = true) }
        var before = notices.size
        tap("net-save")
        told(R.string.msg_c_account_missing, before = before)
        tap("net-account-$wallet")
        tap("net-cross")
        waitFor("what cancels out") { shown("Nobody pays", substring = true) }
        tap("net-all")
        waitFor("the payment again") { shown("Luis pays you", substring = true) }
        tap("net-cross")
        tap("net-save")
        confirm(R.string.net_done)
        assertEquals(5_000_00L to 0L, left("d-lent") to left("d-borrowed"))
        assertEquals(0L, balance(wallet))
        // With one side only there is no net any more.
        waitFor("no net") { !exists("net-cp-luis-COP") && !exists("net-sheet") }
    }

    @Test
    fun `AC-DBT-016-04 what the account cannot pay is told before asking`() {
        me()
        val bank = account("Bank", balance = 20_000_00)
        owe(bank, 20_000_00, 25_000_00)
        runBlocking { ok(debts.create(DebtInput(id = "d-other", kind = DebtKind.LENT, counterpartyId = "cp-luis", accountId = bank, amountMinor = 1_000_00, dueDate = LocalDate.parse("2030-04-30")))) }
        val wallet = account("Wallet", balance = 1_00)
        show { DebtsRoute() }
        waitFor("who owes in the end") { shown("In the end, you owe Luis") }
        tap("net-settle-cp-luis-COP")
        tap("net-account-$wallet")
        waitFor("what happens") { shown("You pay Luis", substring = true) }
        val before = notices.size
        tap("net-save")
        told(R.string.msg_c_insufficient_balance, before = before)
        assertEquals(25_000_00L, left("d-borrowed"))
        assertFalse(exists("confirm-yes"))
    }
}
