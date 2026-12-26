package com.yourfinanceapp.app.ui.statistics

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.upsert
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.shell.StatisticsSection
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** The statistics area on the data of the device: what is chosen on a card stays chosen. */
class StatisticsRouteTest : RouteTest() {
    private lateinit var wallet: String

    private fun money() {
        me()
        wallet = account("Wallet", balance = 10_000_000)
        runBlocking {
            db.counterparties().upsert(CounterpartyEntity("cp-acme", "Acme", ""))
            later()
            ok(transactions.record(TransactionInput(type = TransactionType.INCOME, amountMinor = 50_000_000, accountId = wallet, categoryId = salary, paymentMethod = PaymentMethod.CASH, counterpartyId = "cp-acme")))
            later()
            ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 8_000_000, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH)))
        }
    }

    @Test
    fun `AC-STA-025-04 the detailed cash flow is activated on its card and stays active the next time`() {
        money()
        show { StatisticsRoute(StatisticsSection.CASH_FLOW) }
        waitFor("the simple cash flow") { exists("sta-net") }
        assertFalse(exists("sta-statement"))
        tap("sta-flow-detailed")
        waitFor("the detailed cash flow") { exists("sta-statement") }
        node("sta-statement-closing").assert(hasAnyDescendant(hasText("520.000,00 COP")))
        node("sta-statement-operating").assert(hasAnyDescendant(hasText("420.000,00 COP")))
        // The next time the area is opened, it is still the detailed one.
        assertTrue(choice().on)
        tap("sta-flow-simple")
        waitFor("the simple cash flow again") { exists("sta-net") }
        assertFalse(choice().on)
    }

    @Test
    fun `AC-STA-023-02 the period chosen on a card is kept, the same on the home`() {
        money()
        show { StatisticsRoute(StatisticsSection.CASH_FLOW) }
        tap("sta-period-cash_flow")
        tap("sta-periods-last_month")
        waitFor("the period saved") { runBlocking { db.home().get()?.periods == "cash_flow=last_month" } }
        assertEquals("SetCardPeriod", outbox().last().type)
        waitFor("the card with its period") { shown("Last month") }
    }

    @Test
    fun `AC-STA-024-03 the income card is grouped by category, by payer or by tag`() {
        money()
        show { StatisticsRoute(StatisticsSection.CASH_FLOW) }
        reach("sta-content", "sta-income-total")
        node("sta-income-total").assert(hasAnyDescendant(hasText("500.000,00 COP")))
        tap("sta-income-payer")
        waitFor("the payer") { shown("Acme") }
        tap("sta-income-tag")
        waitFor("income without a tag") { shown("Untagged") }
    }
}
