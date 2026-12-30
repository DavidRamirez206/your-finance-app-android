package com.yourfinanceapp.app.ui.accounts

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.planned.PlannedDetailRoute
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.transactions.HistoryRoute
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test

/** How the user says the way a card's debt is paid, when the card is created and later (FR-ACC-038, UI-ACC-009), with the figures of the specification. */
class CardDebtRouteTest : RouteTest() {
    private lateinit var checking: String

    @Before
    fun start() {
        me()
        runBlocking { db.ledger().upsertCategory(CategoryEntity("cat-interest", null, "expense", null, "financial_expenses_loans_interest", "must", "cat_finance_loan_interest")) }
        deviceNow = Instant.parse("2026-12-20T15:00:00Z")
        checking = account("Checking", AccountType.CHECKING, 900_000_000)
    }

    private fun card(owed: Long, advanceRate: String? = "2.5", days: Boolean = true): String = runBlocking {
        ok(accounts.create(AccountInput(name = "Visa", description = "Visa", type = AccountType.CREDIT_CARD, currency = "COP", color = "#2E7D32", initialBalanceMinor = -owed, creditLimitMinor = 5_000_000_000,
            interestRate = BigDecimal("2"), rateType = RateType.MV, cashAdvanceRate = advanceRate?.let(::BigDecimal), cutoffDay = 15.takeIf { days }, paymentDay = 5.takeIf { days })))
    }

    private fun bought(card: String, amount: Long, note: String): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD, note = note)))
    }

    /** The parts of its debt that are in installments, by when they were said. */
    private fun plans(): List<PlannedPaymentEntity> = runBlocking { db.plans().payments().filter { it.installmentPlanId != null } }
    private fun due(plan: PlannedPaymentEntity) = runBlocking { db.plans().occurrencesOf(plan.id).map { it.principalMinor!! + it.interestMinor!! } }
    private fun says(tag: String, amount: String) { node(tag).assert(hasAnyDescendant(hasText(amount))) }

    /** The day of the month on the calendar that is open. */
    private fun touch(day: Int) {
        val shown = DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH).format(LocalDate.now().withDayOfMonth(day))
        node("day-dialog")
        compose.onNode(hasText(shown, substring = true) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        tap("day-save")
    }

    private fun newCard(owed: String) {
        type("acc-name", "Visa")
        amount("acc-initial", owed)
        amount("acc-limit", "5000000")
        tap("acc-rate-mv")
        type("acc-rate", "2")
        tap("acc-cutoff-day")
        touch(15)
        touch(5)
    }

    @Test
    fun `AC-ACC-038-01 AC-ACC-038-05 a new card asks for the last payment, says what is left and saves it`() {
        show { EditAccountRoute(null, "credit_card") }
        assertFalse(exists("acc-already-owed"), "nothing is asked of a card that owes nothing")
        newCard("449129,25")
        amount("acc-last-paid", "50000")
        node("acc-installments-left").assertTextEquals("You have 10 installments left")
        says("installments-first", "Every month from Jan 5, 2027")
        says("installments-first", "50.000 COP")
        says("installments-last", "Last, Oct 5, 2027")
        says("installments-interest", "50.870,75 COP")
        assertTrue(shown("I already paid the one of Jan 5, 2027"))
        tap("acc-month-paid")
        says("installments-first", "Every month from Feb 5, 2027")
        tap("acc-save")
        confirm(Action.ACCOUNT_CREATED.done)
        assertEquals(1, backs)
        assertTrue(opened.isEmpty())
        val plan = plans().single()
        assertEquals(List(10) { 50_000_00L }, due(plan))
        assertEquals(-449_129_25, balance(plan.accountId))
        assertEquals(listOf("CreateAccount", "PutInInstallments"), outbox().map { it.type }.takeLast(2))
        assertEquals("2027-02-05", runBlocking { db.plans().occurrencesOf(plan.id).first().dueDate })
    }

    @Test
    fun `AC-ACC-038-06 AC-ACC-038-07 a last payment that is not enough stops the card, and one that pays it all does not`() {
        show { EditAccountRoute(null, "credit_card") }
        newCard("1000000")
        amount("acc-last-paid", "20000")
        assertTrue(shown("That only pays the interest of the month"))
        tap("acc-save")
        told(R.string.msg_c_defer_only_interest)
        amount("acc-last-paid", "24000")
        assertTrue(shown("That would take more than 60 installments"))
        amount("acc-last-paid", "3000000")
        assertTrue(shown("With that you pay all of it, without installments"))
        assertFalse(exists("acc-installments-left") || exists("acc-month-paid"))
        tap("acc-save")
        confirm(Action.ACCOUNT_CREATED.done)
        assertTrue(plans().isEmpty())
    }

    @Test
    fun `AC-ACC-038-08 several debts are said one by one after saving the card`() {
        show { EditAccountRoute(null, "credit_card") }
        newCard("649129,25")
        amount("acc-last-paid", "50000")
        tap("acc-several")
        assertFalse(exists("acc-last-paid"))
        tap("acc-save")
        confirm(Action.ACCOUNT_CREATED.done)
        assertTrue(plans().isEmpty())
        assertEquals(1, backs)
        assertEquals(listOf<Route>(Route.CardPurchases(runBlocking { db.ledger().observeAccountsOnce().first { it.type == "credit_card" }.id })), opened)
    }

    @Test
    fun `AC-ACC-038-02 AC-ACC-038-12 said another day from the detail of the card, and taken back with the notice`() {
        val card = card(449_129_25)
        show { AccountDetailRoute(card) }
        says("card-minimum", "449.129,25 COP")
        node("card-unsaid")
        tap("card-defer")
        tap("defer-confirm")
        told(R.string.def_either)
        amount("defer-paid", "50000")
        node("defer-left").assert(hasText("10"))
        says("installments-interest", "50.870,75 COP")
        node("payment-first").assertTextEquals("Your payment of Jan 5, 2027 goes from 449.129,25 COP to 50.000 COP")
        node("payment-after").assertTextEquals("The one after it will be 50.000 COP")
        // The other way: the installments say what is paid each month.
        type("defer-left", "3")
        says("defer-paid", "155.737,67")
        amount("defer-paid", "50000")
        tap("defer-confirm")
        told(Action.CARD_DEFERRED.done, error = false, before = 1)
        closed("defer")
        waitFor("its new payment") { runCatching { says("card-minimum", "50.000 COP") }.isSuccess }
        assertFalse(exists("card-defer"), "it was said")
        assertEquals(R.string.def_back_done to false, runBlocking { undo!!() })
        waitFor("the question again") { exists("card-defer") }
        assertTrue(plans().isEmpty())
    }

    @Test
    fun `AC-ACC-038-08 AC-ACC-038-09 AC-ACC-038-14 each part has its amount, its rate and its name`() {
        val card = card(649_129_25)
        show { CardPurchasesRoute(card) }
        tap("card-defer")
        says("defer-amount", "649.129,25")
        assertFalse(exists("defer-all"), "it starts with all of it")
        amount("defer-amount", "700000")
        type("defer-left", "36")
        node("defer-problem").assertTextEquals("It is more than what you owe without installments")
        tap("defer-confirm")
        told(R.string.msg_c_defer_above_owed)
        tap("defer-all")
        says("defer-amount", "649.129,25")
        amount("defer-amount", "100000")
        tap("defer-advance")
        assertTrue(shown("2,5 % a month, that of your card"))
        says("defer-paid", "4.245,16")
        tap("defer-more")
        type("defer-name", "Trip")
        tap("defer-confirm")
        told(Action.CARD_DEFERRED.done, error = false, before = 1)
        val trip = plans().single()
        assertEquals("Trip" to List(35) { 4_245_16L }, trip.name to due(trip).dropLast(1))
        reach("card-purchases-list", "purchase-${trip.id}")
        node("purchase-${trip.id}-name").assertTextEquals("Trip")

        // Without a name it is what was already owed; free of interest, or at the rate the bank gave it.
        reach("card-purchases-list", "card-defer")
        tap("card-defer")
        tap("defer-interest")
        type("defer-left", "2")
        says("defer-paid", "274.564,63")
        tap("defer-interest")
        tap("defer-more")
        type("defer-rate", "120")
        tap("defer-confirm")
        told(R.string.rate_too_high, before = 2)
        type("defer-rate", "1,2")
        type("defer-left", "24")
        tap("defer-confirm")
        told(Action.CARD_DEFERRED.done, error = false, before = 3)
        val old = plans().first { it.id != trip.id }
        assertEquals(0, BigDecimal("0.012").compareTo(old.terms!!.monthlyRate))
        reach("card-purchases-list", "purchase-${old.id}")
        node("purchase-${old.id}-name").assertTextEquals("What you already owed")
        waitFor("nothing left without installments") { !exists("card-without-installments") }
    }

    @Test
    fun `AC-ACC-038-11 a purchase in one installment is put in several from its detail`() {
        val card = card(449_129_25, advanceRate = null)
        val table = bought(card, 100_000_00, "Table")
        show { HistoryRoute() }
        tap("history-$table")
        tap("transaction-defer")
        node("defer-owed").assertTextEquals("You owe 100.000 COP of it")
        assertFalse(exists("defer-amount") || exists("defer-name") || exists("defer-advance"))
        type("defer-left", "4")
        says("defer-paid", "26.262,38")
        tap("defer-confirm")
        told(Action.CARD_DEFERRED.done, error = false)
        assertEquals(4, runBlocking { db.ledger().transaction(table)!!.installments })
        // In installments, its detail no longer offers it.
        tap("history-$table")
        node("transaction-close")
        assertFalse(exists("transaction-defer"))
    }

    @Test
    fun `AC-ACC-038-12 AC-ACC-038-15 taken out of installments from their detail, until one is paid`() {
        val card = card(200_000_00, days = false)
        val kept = runBlocking { ok(cardDebts.put(com.yourfinanceapp.app.accounts.domain.CardPartInput(card, com.yourfinanceapp.rules.account.CardPart(100_000_00, installments = 2)))) }
        val plan = PlanIds.payment(kept)
        show { PlannedDetailRoute(plan) }
        tap("planned-installments")
        tap("change-take-back")
        tap("confirm-no")
        assertEquals(1, plans().size)
        tap("change-take-back")
        confirm(Action.CARD_DEFER_TAKEN_BACK.done)
        waitFor("it leaves its detail") { backs == 1 }
        assertTrue(plans().isEmpty())
    }

    @Test
    fun `AC-ACC-038-12 installments with one paid stay`() {
        val card = card(200_000_00, days = false)
        val kept = runBlocking { ok(cardDebts.put(com.yourfinanceapp.app.accounts.domain.CardPartInput(card, com.yourfinanceapp.rules.account.CardPart(100_000_00, installments = 2)))) }
        runBlocking { later(); ok(transactions.confirmInstallment(db.plans().occurrencesOf(PlanIds.payment(kept)).first().id, checking)) }
        show { PlannedDetailRoute(PlanIds.payment(kept)) }
        tap("planned-installments")
        node("change-confirm")
        assertFalse(exists("change-take-back"))
    }
}
