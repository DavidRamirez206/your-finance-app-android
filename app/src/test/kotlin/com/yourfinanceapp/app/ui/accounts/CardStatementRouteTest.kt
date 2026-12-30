package com.yourfinanceapp.app.ui.accounts

import androidx.compose.ui.test.assertTextEquals
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.transactions.domain.CardPaymentInput
import com.yourfinanceapp.rules.account.Billed
import com.yourfinanceapp.rules.account.CardPay
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** How the user says what the statement of a credit card asks for before paying it (FR-ACC-043, UI-ACC-014), with the figures of the specification. */
class CardStatementRouteTest : PaidCardRoute() {
    private fun detail(day: String = "2026-12-20", id: String = card) {
        on(day)
        show { AccountDetailRoute(id) }
        node("card-cost")
    }

    private fun change() { tap("card-change"); node("statement") }

    private fun save(tag: String = "statement-save") {
        val before = notices.size
        tap(tag)
        told(Action.CARD_STATEMENT.done, error = false, before)
        closed("statement")
    }

    private fun said(digits: String) { change(); amount("statement-amount", digits); save() }

    private fun asksFor(amount: String, statement: String?) {
        waitFor("what the card asks for") { runCatching { says("card-minimum", amount) }.isSuccess }
        if (statement == null) assertFalse(exists("card-statement")) else node("card-statement").assertTextEquals("On your statement · $statement")
    }

    @Test
    fun `AC-ACC-043-18 AC-ACC-043-01 AC-ACC-043-11 it is said beside the minimum payment, which can return to what was calculated`() {
        detail()
        asksFor("50.000 COP", null)
        change()
        says("statement-amount", "50.000,00")
        node("statement-pay-by").assertTextEquals("Pay it until Jan 5, 2027")
        for (tag in listOf("statement-difference", "statement-calculated", "payment-first")) assertFalse(exists(tag), tag)
        amount("statement-amount", "49500")
        node("statement-difference").assertTextEquals("500 COP less of interest")
        amount("statement-amount", "52000")
        node("statement-difference").assertTextEquals("2.000 COP more of interest")
        node("payment-first").assertTextEquals("Your payment of Jan 5, 2027 goes from 50.000 COP to 52.000 COP")
        node("payment-after").assertTextEquals("The one after it goes back to 50.000 COP")
        save()
        asksFor("52.000 COP", "2.000 COP more of interest")
        node("card-next").assertTextEquals("The next one will be 50.000 COP")
        says("card-interest-expected", "73.232,94 COP")
        says("card-total", "502.000 COP")
        assertEquals(1_000_000_00L to -449_129_25L, balances())
        // It opens with what the statement asks for, and says how much was calculated.
        change()
        says("statement-amount", "52.000,00")
        node("statement-difference").assertTextEquals("2.000 COP more of interest")
        says("statement-calculated", "Use what was calculated: 50.000 COP")
        assertFalse(exists("payment-first"))
        amount("statement-amount", "50000")
        node("statement-difference").assertTextEquals("As it was calculated")
        node("payment-first").assertTextEquals("Your payment of Jan 5, 2027 goes from 52.000 COP to 50.000 COP")
        save("statement-calculated")
        asksFor("50.000 COP", null)
        assertEquals(listOf("SayCardStatement", "SayCardStatement"), outbox().takeLast(2).map { it.type })
    }

    @Test
    fun `AC-ACC-043-18 AC-ACC-043-02 AC-ACC-043-14 it is what paying the card proposes, and what another amount is told from`() {
        detail()
        said("52000")
        asksFor("52.000 COP", "2.000 COP more of interest")
        tap("card-pay")
        says("pay-amount", "52.000,00")
        says("pay-minimum", "Minimum: 52.000 COP")
        node("pay-interest").assertTextEquals("Only 10.982,59 COP of interest is an expense: the rest pays what you owe")
        assertFalse(exists("pay-why"))
        amount("pay-amount", "52500")
        node("pay-bank-body").assertTextEquals("500 COP more of interest")
        amount("pay-amount", "50000")
        node("pay-bank-body").assertTextEquals("2.000 COP less of interest")
        node("pay-part-body").assertTextEquals("You will still owe 2.000 COP of this payment")
        amount("pay-amount", "459000")
        node("pay-bank-body").assertTextEquals("Everything, with 1.111,84 COP less of interest")
        tap("pay-minimum")
        val before = notices.size
        tap("pay-confirm")
        told(Action.CARD_PAID.done, error = false, before)
        closed("pay-card")
        assertEquals(948_000_00L to -408_111_84L, balances())
        asksFor("50.000 COP", null)
        // The next statement did not close yet.
        assertFalse(exists("card-change"))
        assertEquals(R.string.msg_done_trx_undone to false, runBlocking { undo!!() })
        asksFor("52.000 COP", "2.000 COP more of interest")
    }

    @Test
    fun `AC-ACC-043-16 what cannot be interest waits until something else is recorded`() {
        detail()
        val waiting = outbox().size
        change()
        for ((digits, text) in listOf("150000" to R.string.msg_c_card_pay_not_interest, "0" to R.string.msg_c_amount_malformed)) {
            amount("statement-amount", digits)
            assertEquals(digits != "0", shown("Something is not recorded yet: a purchase, a cash advance or a charge"))
            assertFalse(exists("payment-first") || exists("statement-difference"))
            val before = notices.size
            tap("statement-save")
            told(text, before = before)
        }
        assertEquals(waiting, outbox().size)
        node("statement")
    }

    @Test
    fun `AC-ACC-044-04 the amount of another way of charging proposes it, and it can be only this time`() {
        detail()
        val waiting = outbox().size
        change()
        amount("statement-amount", "53895,52")
        says("statement-always", "My bank always charges like this")
        node("statement-always-body").assertTextEquals("A little less each month. What is pending is calculated again")
        node("statement-now-body").assertTextEquals("3.895,52 COP more of interest")
        assertFalse(exists("statement-difference"))
        assertFalse(shown("Type the one in your bank's statement or app. Only this payment changes"))
        node("payment-first").assertTextEquals("Your payment of Jan 5, 2027 goes from 50.000 COP to 53.895,52 COP")
        node("payment-after").assertTextEquals("The one after it goes from 50.000 COP to 52.997,26 COP")
        tap("statement-now")
        node("payment-after").assertTextEquals("The one after it goes back to 50.000 COP")
        assertTrue(shown("Type the one in your bank's statement or app. Only this payment changes"))
        save()
        asksFor("53.895,52 COP", "3.895,52 COP more of interest")
        assertEquals(listOf("SayCardStatement"), outbox().drop(waiting).map { it.type })
        // Said again, that it is always so: nothing is left of what was said.
        change()
        amount("statement-amount", "53900")
        node("statement-now-body").assertTextEquals("3.900 COP more of interest")
        save()
        asksFor("53.900 COP", "4,48 COP more of interest")
        node("card-next").assertTextEquals("The next one will be 52.997,26 COP")
        assertEquals(1_000_000_00L to -449_129_25L, balances())
        change()
        save("statement-calculated")
        asksFor("53.895,52 COP", null)
    }

    @Test
    fun `AC-ACC-043-06 only the interest of a debt, by its name when there are several`() {
        moved(card, account("Savings", AccountType.SAVINGS), 100_000_00, 36)
        detail()
        change()
        amount("statement-amount", "52500")
        node("statement-difference").assertTextEquals("Only the interest of Cash advance, which ends a month later")
        save()
        asksFor("52.500 COP", "Only the interest of Cash advance, which ends a month later")
        said("11482,59")
        asksFor("11.482,59 COP", "Only the interest: you finish a month later")
        tap("card-pay")
        amount("pay-amount", "54245,16")
        node("pay-bank-body").assertTextEquals("As it was calculated")
    }

    @Test
    fun `AC-ACC-043-07 late interest is told apart, and all of it`() {
        detail("2027-01-20")
        change()
        node("statement-pay-by").assertTextEquals("Pay it until Feb 5, 2027")
        amount("statement-amount", "100410,17")
        node("statement-difference").assertTextEquals("410,17 COP of late interest")
        save()
        asksFor("100.410,17 COP", "410,17 COP of late interest")
        says("card-interest-expected", "71.232,94 COP")
        tap("card-pay")
        amount("pay-amount", "100500")
        node("pay-bank-body").assertTextEquals("500 COP of late interest")
    }

    @Test
    fun `AC-ACC-043-08 what was said before the payment was overdue is still interest`() {
        on("2026-12-20")
        runBlocking { later(); ok(accounts.sayStatement(card, Billed(2_000_00), 50_000_00)) }
        detail("2027-01-08")
        asksFor("52.000 COP", "2.000 COP more of interest")
        tap("card-pay")
        amount("pay-amount", "52300")
        node("pay-bank-body").assertTextEquals("300 COP of late interest")
    }

    @Test
    fun `BR-ACC-047 each purchase says what the statement has, and it adds up with the card`() {
        val advance = moved(card, account("Savings", AccountType.SAVINGS), 100_000_00, 36)
        on("2026-12-20")
        runBlocking { later(); ok(accounts.sayStatement(card, Billed(2_000_00), 54_245_16)) }
        show { CardPurchasesRoute(card) }
        node("purchase-${planOf(laptop)}-next").assertTextEquals("Next: 51.564,56 COP on Jan 5, 2027")
        node("purchase-${planOf(advance)}-next").assertTextEquals("Next: 4.680,60 COP on Jan 5, 2027")
    }

    @Test
    fun `FR-ACC-043 it is only there while a statement with its days asks for something`() {
        val other = runBlocking {
            later()
            ok(accounts.create(AccountInput(name = "Other", description = "", type = AccountType.CREDIT_CARD, currency = "COP", color = "#2E7D32", initialBalanceMinor = -100_000_00, creditLimitMinor = 5_000_000_00, interestRate = BigDecimal("2"), rateType = RateType.MV)))
        }
        detail(id = other)
        asksFor("100.000 COP", null)
        assertFalse(exists("card-change"))
        node("card-no-days")
    }

    @Test
    fun `BR-ACC-047 paid on another device while it is said, there is nothing to say`() {
        on("2026-12-20")
        var done = 0
        show { StatementRoute(card, onDone = { done++ }) }
        node("statement")
        runBlocking { later(); ok(transactions.payCard(CardPaymentInput(card, checking, CardPay(50_000_00), 50_000_00))) }
        waitFor("the end of it") { done == 1 }
    }

    @Test
    fun `BR-SET-001 what was typed stays when the screen is made again`() {
        on("2026-12-20")
        val back = showRestorable { StatementRoute(card, onDone = {}) }
        amount("statement-amount", "52000")
        back()
        says("statement-amount", "52.000")
        node("statement-difference").assertTextEquals("2.000 COP more of interest")
    }
}
