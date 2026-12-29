package com.yourfinanceapp.app.ui.statistics

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasText
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.upsert
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.shell.StatisticsSection
import com.yourfinanceapp.app.ui.transactions.LocalOpenTransaction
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
        node("sta-statement-closing").assert(hasAnyDescendant(hasText("520.000 COP")))
        node("sta-statement-operating").assert(hasAnyDescendant(hasText("420.000 COP")))
        // The next time the area is opened, it is still the detailed one.
        assertTrue(choice().on)
        tap("sta-flow-detailed")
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
    fun `AC-STA-026-04 the user chooses up to how much an expense is small and goes back to the suggested limit`() {
        money()
        runBlocking {
            later()
            ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 350_000, accountId = wallet, categoryId = restaurant, paymentMethod = PaymentMethod.CASH)))
        }
        show { StatisticsRoute(StatisticsSection.SPENDING) }
        reach("sta-content", "sta-small-limit")
        // Half of the two expenses are of 3,500.00 or less: 5,000.00.
        waitFor("the suggested limit") { shown("Small is up to 5.000 COP") }
        node("sta-small-total").assert(hasAnyDescendant(hasText("3.500 COP")))
        tap("sta-small-limit")
        assertFalse(exists("small-limit-suggested"))
        amount("small-limit-amount", "0")
        tap("small-limit-save")
        node("amount-error").assert(hasText("Type an amount from 0.01 to 999,999,999.99"))
        assertTrue(notices.isEmpty())
        amount("small-limit-amount", "80000")
        assertFalse(exists("amount-error"))
        declined("small-limit-save", "small-limit")
        assertTrue(notices.isEmpty())
        tap("small-limit-save")
        confirm(R.string.sta_small_limit_saved)
        waitFor("the chosen limit") { shown("Small is up to 80.000 COP") }
        node("sta-small-total").assert(hasAnyDescendant(hasText("83.500 COP")))
        assertEquals("UpdatePreferences", outbox().last().type)
        tap("sta-small-limit")
        assertTrue(shown("Use the suggested one: 5.000 COP"))
        tap("small-limit-suggested")
        confirm(R.string.sta_small_limit_saved)
        waitFor("the suggested limit again") { shown("Small is up to 5.000 COP") }
        assertEquals(listOf(R.string.sta_small_limit_saved to false, R.string.sta_small_limit_saved to false), notices)
    }

    @Test
    fun `AC-STA-024-03 the income card is grouped by category, by payer or by tag`() {
        money()
        show { StatisticsRoute(StatisticsSection.CASH_FLOW) }
        reach("sta-content", "sta-income-total")
        node("sta-income-total").assert(hasAnyDescendant(hasText("500.000 COP")))
        tap("sta-income-payer")
        waitFor("the payer") { shown("Acme") }
        tap("sta-income-tag")
        waitFor("income without a tag") { shown("Untagged") }
    }

    @Test
    fun `FR-STA-001 the section being looked at and the view of its cards are still there when Android recreates the screen`() {
        money()
        val restore = showRestorable { StatisticsRoute(StatisticsSection.BALANCE) }
        node("sta-card-balance_trend")
        tap("sta-section-cash_flow")
        waitFor("only the cards of the section") { exists("sta-card-cash_flow") && !exists("sta-card-balance_trend") }
        reach("sta-content", "sta-income-total")
        tap("sta-income-payer")
        waitFor("the payer") { shown("Acme") }
        restore()
        node("sta-section-cash_flow").assertIsSelected()
        waitFor("the same section and view") { !exists("sta-card-balance_trend") && shown("Acme") }
    }

    @Test
    fun `FR-STA-001 every section opens with its cards computed`() {
        money()
        show { StatisticsRoute(StatisticsSection.BALANCE) }
        StatisticsSection.entries.forEach { section ->
            tap("sta-section-${section.name.lowercase()}")
            SECTION_CARDS.getValue(section).forEach { kind ->
                reach("sta-content", "sta-card-${kind.code}")
                // A card without its content is a bar that goes on and on.
                waitFor("'${kind.code}' computed") { compose.onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate), useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
            }
        }
        assertTrue(notices.isEmpty())
    }

    @Test
    fun `AC-STA-013-03 BR-STA-013 the spending card shows its trend and the five largest expenses, and each opens its movement`() {
        money()
        val dinner = runBlocking {
            var largest = ""
            listOf(1L, 2, 3, 4, 90).forEach { thousands ->
                later()
                largest = ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = thousands * 1_000_00, accountId = wallet, categoryId = restaurant,
                    paymentMethod = PaymentMethod.CASH, note = "Dinner $thousands")))
            }
            largest
        }
        val seen = mutableListOf<String>()
        show { CompositionLocalProvider(LocalOpenTransaction provides { seen += it }) { StatisticsRoute(StatisticsSection.SPENDING) } }
        reach("sta-content", "sta-largest-0")
        node("sta-largest-0").assert(hasAnyDescendant(hasText("90.000 COP"))).assert(hasAnyDescendant(hasText("Dinner 90", substring = true)))
        node("sta-largest-1").assert(hasAnyDescendant(hasText("80.000 COP")))
        // Six expenses: the smallest is not one of the five.
        node("sta-largest-4").assert(hasAnyDescendant(hasText("2.000 COP")))
        assertFalse(exists("sta-largest-5"))
        assertTrue(exists("sta-spending-trend"))
        tap("sta-largest-0")
        assertEquals(listOf(dinner), seen)
    }

    @Test
    fun `FR-STA-014 the nature of the spending is chosen, and its trend and main categories are only of that one`() {
        money()
        runBlocking {
            later()
            ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 3_000_000, accountId = wallet, categoryId = restaurant, paymentMethod = PaymentMethod.CASH)))
        }
        show { StatisticsRoute(StatisticsSection.SPENDING) }
        fun of(amount: String) = hasAnyDescendant(hasText(amount))
        fun categories(vararg amounts: String) = listOf("80.000 COP", "30.000 COP").forEach { one ->
            waitFor("${amounts.toList()}") { exists("sta-nature-categories") && of(one).matches(node("sta-nature-categories").fetchSemanticsNode()) == (one in amounts) }
        }
        reach("sta-content", "sta-nature-want")
        node("sta-nature-all").assertIsSelected()
        categories("80.000 COP", "30.000 COP")
        // Groceries are needed and eating out is wanted.
        tap("sta-nature-want")
        categories("30.000 COP")
        assertTrue(exists("sta-spending-trend"))
        tap("sta-nature-need")
        categories("80.000 COP")
        tap("sta-nature-must")
        waitFor("nothing that must be paid") { !exists("sta-nature-categories") && exists("sta-empty") }
        // The totals of the three stay to compare them.
        assertTrue(exists("sta-nature-all"))
        tap("sta-nature-all")
        categories("80.000 COP", "30.000 COP")
    }
}
