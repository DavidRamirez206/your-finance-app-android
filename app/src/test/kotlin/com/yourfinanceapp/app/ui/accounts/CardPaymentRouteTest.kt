package com.yourfinanceapp.app.ui.accounts

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.pockets.domain.PocketInput
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.CardPaymentInput
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.rules.account.Billed
import com.yourfinanceapp.rules.account.CardPay
import com.yourfinanceapp.rules.account.CardPaymentIds
import com.yourfinanceapp.rules.account.CardPayments
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test

/** How the user pays a credit card whole (FR-ACC-042, UI-ACC-013), with the figures of the specification. */
class CardPaymentRouteTest : RouteTest() {
    private lateinit var checking: String
    private lateinit var card: String
    private lateinit var laptop: String

    /** The card of the criteria, on 2026-12-14: a laptop in 12 installments of 50,000.00, of which 2 are paid. */
    @Before
    fun start() {
        me()
        runBlocking { db.ledger().upsertCategory(CategoryEntity("cat-interest", null, "expense", null, "financial_expenses_loans_interest", "must", "cat_finance_loan_interest")) }
        on("2026-10-10")
        checking = account("Checking", AccountType.CHECKING, 1_100_000_00)
        card = runBlocking {
            ok(accounts.create(AccountInput(name = "Visa", description = "Visa", type = AccountType.CREDIT_CARD, currency = "COP", color = "#2E7D32", creditLimitMinor = 5_000_000_00,
                interestRate = BigDecimal("2"), rateType = RateType.MV, cashAdvanceRate = BigDecimal("2.5"), cutoffDay = 15, paymentDay = 5)))
        }
        laptop = bought(528_767_06, 12, "Laptop")
        on("2026-12-05")
        repeat(2) { runBlocking { later(); ok(transactions.confirmInstallment(db.plans().occurrencesOf(planOf(laptop)).first { it.state == "pending" }.id, checking)) } }
        on("2026-12-14")
    }

    private fun on(day: String) { deviceNow = Instant.parse("${day}T15:00:00Z") }

    private fun bought(amount: Long, installments: Int = 1, note: String? = null): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD, installments = installments, note = note)))
    }

    private fun moved(from: String, to: String, amount: Long, installments: Int = 1): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = amount, sourceAccountId = from, destinationAccountId = to, paymentMethod = PaymentMethod.BANK_TRANSFER, installments = installments)))
    }

    private fun planOf(movement: String) = PlanIds.payment(PlanIds.forTransaction(movement))
    /** The installments left of a purchase or a cash advance. */
    private fun left(movement: String = laptop) = runBlocking { db.plans().occurrencesOf(planOf(movement)).filter { it.state == "pending" }.map { it.principalMinor!! + it.interestMinor!! } }
    private fun balances() = balance(checking) to balance(card)
    private fun says(tag: String, text: String) { node(tag).assert(hasAnyDescendant(hasText(text))) }

    private fun openSheet(day: String = "2026-12-20") {
        on(day)
        show { AccountDetailRoute(card) }
        tap("card-pay")
        node("pay-card")
    }

    /** Which of the cards of the sheet are there, in their order, and which one is chosen. */
    private fun asked(): Pair<List<String>, String?> {
        val cards = listOf("pay-bank", "pay-part", "pay-fewer", "pay-lower", "pay-early").filter(::exists).sortedBy { node(it).fetchSemanticsNode().positionInRoot.y }
        return cards to cards.singleOrNull { node(it).fetchSemanticsNode().config[SemanticsProperties.Selected] }
    }

    private fun pay() {
        val before = notices.size
        tap("pay-confirm")
        told(Action.CARD_PAID.done, error = false, before)
        closed("pay-card")
    }

    @Test
    fun `AC-ACC-042-20 AC-ACC-042-01 the minimum payment and its account are proposed, and with it nothing else is asked`() {
        bought(100_000_00)
        openSheet()
        says("pay-amount", "150.000,00")
        says("pay-minimum", "Minimum: 150.000 COP")
        says("pay-everything", "Everything today: 558.111,84 COP")
        node("pay-by").assertTextEquals("Pay it until Jan 5, 2027")
        says("pay-account", "Account that pays: Checking")
        node("pay-balance").assertTextEquals("Balance now: 1.000.000 COP")
        node("pay-interest").assertTextEquals("Only 8.982,59 COP of interest is an expense: the rest pays what you owe")
        node("payment-first").assertTextEquals("Your payment of Feb 5, 2027 stays at 50.000 COP")
        for (asked in listOf("pay-ahead", "pay-fewer", "pay-lower", "pay-first", "pay-saved", "pay-short", "pay-converted")) assertFalse(exists(asked), asked)
        pay()
        assertEquals(850_000_00L to -408_111_84L, balances())
        waitFor("the next payment") { shown("Pay it until Feb 5, 2027") }
        // BR-XCT-010: it is taken back whole.
        assertEquals(R.string.msg_done_trx_undone to false, runBlocking { undo!!() })
        assertEquals(1_000_000_00L to -549_129_25L, balances())
        assertEquals(10, left().size)
        waitFor("the payment again") { shown("Pay it until Jan 5, 2027") }
    }

    @Test
    fun `AC-ACC-042-27 below the minimum it says what is missing, which is still asked for`() {
        openSheet()
        assertFalse(exists("pay-missing"))
        amount("pay-amount", "30000")
        node("pay-missing").assertTextEquals("You will still owe 20.000 COP of this payment")
        node("pay-interest").assertTextEquals("Only 8.982,59 COP of interest is an expense: the rest pays what you owe")
        node("payment-first").assertTextEquals("Your payment of Jan 5, 2027 goes from 50.000 COP to 20.000 COP")
        node("payment-after").assertTextEquals("The one after it goes back to 50.000 COP")
        for (asked in listOf("pay-ahead", "pay-fewer", "pay-lower", "pay-first", "pay-saved")) assertFalse(exists(asked), asked)
        pay()
        assertEquals(970_000_00L to -428_111_84L, balances())
        waitFor("what is missing") { shown("20.000 COP") && shown("Pay it until Jan 5, 2027") }
        tap("card-pay")
        says("pay-minimum", "Minimum: 20.000 COP")
        node("pay-interest").assertTextEquals("This pays what you owe: it is not a new expense")
    }

    @Test
    fun `AC-ACC-042-20 AC-ACC-042-04 AC-ACC-042-05 above the minimum it says what is paid ahead and what each choice saves`() {
        openSheet()
        amount("pay-amount", "150000")
        node("pay-ahead").assertTextEquals("100.000 COP is paid ahead and lowers your debt from today")
        node("pay-fewer-body").assertTextEquals("You save 17.790,50 COP of interest")
        node("pay-lower-body").assertTextEquals("You save 10.263,88 COP of interest")
        node("payment-first").assertTextEquals("Your payment of Feb 5, 2027 stays at 50.000 COP")
        tap("pay-lower")
        node("payment-first").assertTextEquals("Your payment of Feb 5, 2027 goes from 50.000 COP to 37.748,46 COP")
        node("payment-after").assertTextEquals("The one after it will be 37.748,46 COP")
        assertFalse(exists("pay-first"), "a single debt can go down")
        pay()
        assertEquals(850_000_00L to -308_111_84L, balances())
        assertEquals(9 to 37_748_46L, left().let { it.size to it.first() })
    }

    @Test
    fun `BR-ACC-044 paying less each month can cost more than it saves, and it says so`() {
        // Its last installment is a smaller one, and then all of them would be the same.
        on("2026-12-20")
        runBlocking { later(); ok(transactions.payCard(CardPaymentInput(card, checking, CardPay(150_000_00), 50_000_00))) }
        openSheet()
        amount("pay-amount", "10000")
        node("pay-fewer-body").assertTextEquals("You save 1.486,87 COP of interest")
        node("pay-lower-body").assertTextEquals("223,40 COP more of interest")
    }

    @Test
    fun `AC-ACC-042-20 AC-ACC-042-06 AC-ACC-042-07 with several debts it says which one goes down first, and it can be another`() {
        val advance = moved(card, account("Savings", AccountType.SAVINGS), 100_000_00, 36)
        openSheet()
        amount("pay-amount", "204245,16")
        node("pay-ahead").assertTextEquals("150.000 COP is paid ahead and lowers your debt from today")
        says("pay-first", "Goes down first: Cash advance")
        node("pay-fewer-body").assertTextEquals("You save 60.188,53 COP of interest")
        tap("pay-first")
        says("pay-debts-${planOf(advance)}", "You owe 100.000 COP · 2,5 % a month")
        says("pay-debts-${planOf(laptop)}", "You owe 449.129,25 COP · 2 % a month")
        tap("pay-debts-${planOf(laptop)}")
        closed("pay-debts-list")
        says("pay-first", "Goes down first: Laptop")
        node("pay-fewer-body").assertTextEquals("You save 24.730,19 COP of interest")
        pay()
        assertEquals(6 to 25_269_81L, left().let { it.size to it.last() })
        assertEquals(35, left(advance).size)
    }

    @Test
    fun `AC-ACC-042-20 AC-ACC-042-09 what has no installments can go down first, and then there is nothing to choose`() {
        on("2026-12-16")
        bought(100_000_00)
        openSheet()
        amount("pay-amount", "150000")
        says("pay-first", "Goes down first: Laptop")
        node("payment-first").assertTextEquals("Your payment of Feb 5, 2027 stays at 150.000 COP")
        tap("pay-first")
        says("pay-debts-${CardPayments.REST}", "You owe 100.000 COP · Without interest")
        tap("pay-debts-${CardPayments.REST}")
        says("pay-first", "Goes down first: Without installments")
        node("payment-first").assertTextEquals("Your payment of Feb 5, 2027 goes from 150.000 COP to 50.000 COP")
        assertFalse(exists("pay-fewer") || exists("pay-saved"))
        pay()
        assertEquals(850_000_00L to -408_111_84L, balances())
        assertEquals(List(9) { 50_000_00L }.dropLast(1), left().dropLast(1))
    }

    @Test
    fun `AC-ACC-042-03 AC-ACC-042-16 everything today says what it saves, and more than that stays in favor`() {
        on("2026-12-16")
        bought(30_000_00)
        openSheet()
        amount("pay-amount", "500000")
        node("pay-nothing-left").assertTextEquals("11.888,16 COP will be in your favor")
        tap("pay-everything")
        says("pay-amount", "488.111,84")
        node("pay-saved").assertTextEquals("You save 41.888,16 COP of interest")
        node("pay-nothing-left").assertTextEquals("You will owe nothing")
        for (asked in listOf("pay-fewer", "pay-lower", "pay-first", "payment-first")) assertFalse(exists(asked), asked)
        tap("pay-minimum")
        says("pay-amount", "50.000,00")
        assertFalse(exists("pay-saved"))
        tap("pay-everything")
        pay()
        assertEquals(511_888_16L to 0L, balances())
        assertEquals(emptyList(), left())
        waitFor("nothing to pay") { !exists("card-pay") }
        assertEquals(R.string.msg_done_trx_undone to false, runBlocking { undo!!() })
        assertEquals(10, left().size)
        waitFor("the payment again") { exists("card-pay") }
    }

    @Test
    fun `AC-ACC-042-40 another amount asks why, and says what the bank would have charged with it`() {
        openSheet()
        assertFalse(exists("pay-why"))
        fun typed(digits: String, cards: List<String>, chosen: String?, bank: String?) {
            amount("pay-amount", digits)
            assertEquals(cards to chosen, asked(), digits)
            assertEquals(cards.isNotEmpty(), exists("pay-why"), digits)
            bank?.let { node("pay-bank-body").assertTextEquals(it) }
        }
        val above = listOf("pay-fewer", "pay-lower")
        typed("50200", listOf("pay-bank") + above, "pay-bank", "200 COP more of interest")
        node("pay-interest").assertTextEquals("Only 9.182,59 COP of interest is an expense: the rest pays what you owe")
        assertFalse(exists("pay-ahead"))
        typed("52000", above + "pay-bank", "pay-fewer", "2.000 COP more of interest")
        node("pay-ahead").assertTextEquals("2.000 COP is paid ahead and lowers your debt from today")
        typed("49900", listOf("pay-bank", "pay-part"), "pay-bank", "100 COP less of interest")
        node("pay-part-body").assertTextEquals("You will still owe 100 COP of this payment")
        typed("30000", emptyList(), null, null)
        node("pay-missing").assertTextEquals("You will still owe 20.000 COP of this payment")
        typed("8982,59", listOf("pay-part", "pay-bank"), "pay-part", "Only the interest: you finish a month later")
        typed("10000", listOf("pay-part", "pay-bank"), "pay-part", "Only the interest: you finish a month later · 1.017,41 COP more of interest")
        typed("150000", above + "pay-bank", "pay-fewer", "Something is not recorded yet: a purchase, a cash advance or a charge")
        typed("459000", listOf("pay-bank", "pay-early"), "pay-bank", "Everything, with 888,16 COP more of interest")
        node("pay-nothing-left").assertTextEquals("You will owe nothing")
        tap("pay-early")
        says("pay-early", "Leave it in my favor")
        node("pay-nothing-left").assertTextEquals("888,16 COP will be in your favor")
        // What the user says stays with another amount.
        typed("457500", listOf("pay-bank") + above, "pay-fewer", "Everything, with 611,84 COP less of interest")
    }

    @Test
    fun `AC-ACC-042-29 AC-ACC-042-38 what the bank charged is interest of this payment, and the next ones do not change`() {
        openSheet()
        amount("pay-amount", "52000")
        tap("pay-bank")
        node("pay-interest").assertTextEquals("Only 10.982,59 COP of interest is an expense: the rest pays what you owe")
        node("payment-first").assertTextEquals("Your payment of Feb 5, 2027 stays at 50.000 COP")
        assertFalse(exists("pay-ahead") || exists("pay-first"))
        pay()
        assertEquals(948_000_00L to -408_111_84L, balances())
        assertEquals(9, left().size)
        assertEquals(R.string.msg_done_trx_undone to false, runBlocking { undo!!() })
        assertEquals(1_000_000_00L to -449_129_25L, balances())
    }

    @Test
    fun `AC-ACC-042-31 AC-ACC-042-34 only the interest of a debt, by its name when there are several`() {
        val advance = moved(card, account("Savings", AccountType.SAVINGS), 100_000_00, 36)
        openSheet()
        amount("pay-amount", "52500")
        node("pay-bank-body").assertTextEquals("Only the interest of Cash advance, which ends a month later")
        tap("pay-bank")
        node("payment-first").assertTextEquals("Your payment of Feb 5, 2027 stays at 54.245,16 COP")
        amount("pay-amount", "11482,59")
        node("pay-bank-body").assertTextEquals("Only the interest: you finish a month later")
        node("pay-interest").assertTextEquals("It is only interest that you already owed, and it is recorded as an expense")
        amount("pay-amount", "52500")
        pay()
        assertEquals(947_500_00L to -508_111_84L, balances())
        assertEquals(9 to 36, left().size to left(advance).size)
    }

    @Test
    fun `AC-ACC-042-32 with something overdue it asks for the amount of the statement, and what is above is late interest`() {
        openSheet("2027-01-20")
        node("pay-late").assertTextEquals("50.000 COP is overdue, and your bank can charge about 410,17 COP of late interest. Type the amount of your statement")
        amount("pay-amount", "101500")
        assertEquals(listOf("pay-bank", "pay-fewer", "pay-lower") to "pay-bank", asked())
        node("pay-bank-body").assertTextEquals("1.500 COP of late interest")
        amount("pay-amount", "100410,17")
        node("pay-interest").assertTextEquals("Only 17.555 COP of interest is an expense: the rest pays what you owe")
        pay()
        assertEquals(899_589_83L to -366_274_08L, balances())
    }

    @Test
    fun `AC-ACC-042-32 the late interest has its name in the lists while it keeps its category`() {
        on("2027-01-20")
        val main = runBlocking { later(); ok(transactions.payCard(CardPaymentInput(card, checking, CardPay(100_410_17, billed = Billed(410_17)), 100_000_00))) }
        val late = CardPaymentIds.lateInterest(outbox().last { it.type == "PayCard" }.entityId)
        show { AccountDetailRoute(checking) }
        says("trx-$late", "Late interest")
        says("trx-$main", "Transfer")
        runBlocking { later(); ok(transactions.reclassify(late, null, restaurant, emptyList())) }
        waitFor("its new category") { !shown("Late interest") }
        says("trx-$late", "food_drinks_restaurant")
    }

    @Test
    fun `AC-ACC-042-37 what cannot be interest waits until something else is recorded`() {
        val waiting = outbox().size
        openSheet()
        amount("pay-amount", "150000")
        tap("pay-bank")
        val before = notices.size
        tap("pay-confirm")
        told(R.string.msg_c_card_pay_not_interest, before = before)
        assertEquals(waiting to 10, outbox().size to left().size)
        assertFalse(exists("payment-first"))
        tap("pay-lower")
        pay()
        assertEquals(850_000_00L to -308_111_84L, balances())
        // Nothing was charged by a statement yet: there is nothing that the bank can have asked for instead.
        waitFor("the next payment") { shown("Pay it until Feb 5, 2027") }
        tap("card-pay")
        amount("pay-amount", "60000")
        assertEquals(listOf("pay-fewer", "pay-lower") to "pay-fewer", asked())
        assertFalse(exists("pay-why"))
    }

    @Test
    fun `AC-ACC-042-13 with money in favor only interest can be left to pay`() {
        moved(checking, card, 45_000_00)
        openSheet()
        says("pay-minimum", "Minimum: 5.000 COP")
        node("pay-interest").assertTextEquals("It is only interest that you already owed, and it is recorded as an expense")
        pay()
        assertEquals(950_000_00L to -408_111_84L, balances())
    }

    @Test
    fun `AC-ACC-042-18 what cannot be paid says why, and nothing is recorded`() {
        val waiting = outbox().size
        openSheet()
        fun refused(digits: String, text: Int) {
            amount("pay-amount", digits)
            val before = notices.size
            tap("pay-confirm")
            told(text, before = before)
        }
        refused("0", R.string.msg_c_amount_malformed)
        refused("1000000,01", R.string.msg_c_insufficient_balance)
        node("pay-short").assertTextEquals("More than the account holds: 1.000.000 COP")
        assertEquals(waiting, outbox().size)
        // BR-ACC-032: what is in a pocket does not pay a card.
        runBlocking { ok(pockets.put(ok(pockets.create(PocketInput(checking, "Trip", "#2E7D32", "cat_finance_savings"))), 900_000_00)) }
        waitFor("what can be spent") { shown("Available: 100.000 COP", substring = true) }
        refused("150000", R.string.msg_pck_in_pockets)
        assertEquals(1_000_000_00L to -449_129_25L, balances())
        assertEquals(10, left().size)
    }

    @Test
    fun `AC-ACC-042-15 from an account in another currency it says what leaves it`() {
        currencies("USD" to "1", "COP" to "4000")
        val dollars = account("Dollars", AccountType.SAVINGS, 1_000_00, currency = "USD")
        openSheet()
        tap("pay-account")
        tap("pay-accounts-$dollars")
        node("pay-converted-amount").assertTextEquals("12,50 USD leave the account")
        pay()
        assertEquals(listOf(1_000_000_00L, 987_50L, -408_111_84L), listOf(balance(checking), balance(dollars), balance(card)))
    }

    @Test
    fun `FR-ACC-023 the account that is missing is created from the sheet, which goes on with it and with what was typed`() {
        on("2026-12-20")
        val back = showRestorable { PayCardRoute(card, onDone = {}) }
        amount("pay-amount", "150000")
        tap("pay-lower")
        tap("pay-account")
        tap("account-new")
        assertEquals(Route.EditAccount(), opened.last())
        account("Payroll", AccountType.SAVINGS, 900_000_00)
        back()
        waitFor("the new account") { shown("Account that pays: Payroll") }
        says("pay-amount", "150.000")
        node("payment-first").assertTextEquals("Your payment of Feb 5, 2027 goes from 50.000 COP to 37.748,46 COP")
    }
}
