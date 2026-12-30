package com.yourfinanceapp.app.accounts

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.cards.domain.CardUseCases
import com.yourfinanceapp.app.cards.domain.FeeInput
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.account.CardBook
import com.yourfinanceapp.rules.account.CardCost
import com.yourfinanceapp.rules.account.CardPayment
import com.yourfinanceapp.rules.card.FeeFrequency
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.interest.PrepayMode
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test

/** What a credit card asks for and what its debt costs, from what is recorded on the device (FR-ACC-035, FR-ACC-036). The figures are those of the specification. */
class CardBooksTest : DatabaseTest() {
    private lateinit var checking: String

    @Before
    fun start() {
        runBlocking {
            db.ledger().upsertCategory(CategoryEntity("cat-interest", null, "expense", null, "financial_expenses_loans_interest", "must", "cat_finance_loan_interest"))
            db.ledger().upsertCategory(CategoryEntity("cat-fees", null, "expense", null, "financial_expenses_fees", "must", "cat_finance_fees"))
        }
        on("2026-10-10")
        checking = account("Checking", AccountType.CHECKING, 900_000_000)
    }

    private fun on(day: String) { deviceNow = Instant.parse("${day}T15:00:00Z") }

    private fun card(cutoffDay: Int? = 15, paymentDay: Int? = 5): String = runBlocking {
        ok(accounts.create(AccountInput(name = "Visa", description = "Visa", type = AccountType.CREDIT_CARD, currency = "COP", color = "#2E7D32", creditLimitMinor = 5_000_000_000,
            interestRate = BigDecimal("2"), rateType = RateType.MV, cashAdvanceRate = BigDecimal("2.5"), cutoffDay = cutoffDay, paymentDay = paymentDay)))
    }

    private fun bought(card: String, amount: Long, installments: Int = 1, interestFree: Boolean = false, interestInOne: Boolean = false): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD,
            installments = installments, interestFree = interestFree, interestInOne = interestInOne)))
    }

    private fun moved(from: String, to: String, amount: Long, installments: Int = 1): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = amount, sourceAccountId = from, destinationAccountId = to, paymentMethod = PaymentMethod.BANK_TRANSFER, installments = installments)))
    }

    private fun planOf(origin: String) = PlanIds.payment(PlanIds.forTransaction(origin))

    private fun pay(origin: String) = runBlocking { later(); ok(transactions.confirmInstallment(db.plans().occurrencesOf(planOf(origin)).first { it.state == "pending" }.id, checking)) }

    private fun book(card: String): CardBook = runBlocking { accounts.cardBook(card)!! }

    private fun due(card: String) = book(card).payments.map { it.amountMinor }

    /** The card of the criteria on 2026-12-20: a laptop in 12 installments of 50,000.00, of which 2 are paid. */
    private fun visa(): Pair<String, String> {
        val card = card()
        val laptop = bought(card, 528_767_06, 12)
        on("2026-11-05"); pay(laptop)
        on("2026-12-05"); pay(laptop)
        return card to laptop
    }

    @Test
    fun `AC-ACC-035-01 a card that owes nothing, new or paid whole, is all 0`() {
        val card = card()
        assertEquals(emptyList<CardPayment>() to CardCost(0, 0, 0, 0, 0), book(card).let { it.payments to it.cost })
        val tv = bought(card, 100_000_00, 2)
        repeat(2) { pay(tv) }
        assertEquals(emptyList<CardPayment>() to CardCost(0, 0, 0, 0, 0), book(card).let { it.payments to it.cost })
        assertNull(runBlocking { accounts.cardBook(checking) })
        assertNull(runBlocking { accounts.cardBook("gone") })
    }

    @Test
    fun `AC-ACC-035-02 AC-ACC-036-01 installments, a purchase in one and what each one costs`() {
        val (card, laptop) = visa()
        on("2026-12-14"); bought(card, 100_000_00)
        on("2026-12-20")
        val book = book(card)
        assertEquals(listOf(CardPayment(LocalDate.parse("2027-01-05"), 150_000_00), CardPayment(LocalDate.parse("2027-02-05"), 50_000_00)), book.payments.take(2))
        assertEquals(CardCost(549_129_25, 71_232_94, 20_362_19, 0, 600_000_00), book.cost)
        val charge = book.charges.single()
        assertEquals(listOf(planOf(laptop), 12, 2, 10), listOf(charge.id, charge.installments, charge.paid.size, charge.pending.size))
        assertEquals(CardCost(449_129_25, 71_232_94, 20_362_19, 0, 500_000_00) to 100_000_00L, charge.cost to book.withoutInstallmentsMinor)
    }

    @Test
    fun `AC-ACC-035-03 what is bought after the cut is in the next payment`() {
        val (card, _) = visa()
        on("2026-12-16"); bought(card, 100_000_00)
        on("2026-12-20")
        assertEquals(listOf(50_000_00L, 150_000_00, 50_000_00), due(card).take(3))
        // Paid as it goes, it is asked for again in its month.
        on("2027-01-05"); pay(runBlocking { db.ledger().inInstallmentsOf(card).single().id })
        assertEquals(CardPayment(LocalDate.parse("2027-02-05"), 150_000_00), book(card).payments.first())
    }

    @Test
    fun `AC-ACC-035-04 only what is in 2 or more installments with interest raises the interest expected`() {
        val (card, _) = visa()
        on("2026-12-14")
        bought(card, 100_000_00, interestInOne = true)
        bought(card, 100_000_00, 4, interestFree = true)
        assertEquals(CardCost(649_129_25, 71_232_94, 20_362_19, 0, 702_000_00), book(card).cost)
        moved(card, checking, 100_000_00, 36)
        assertEquals(124_058_53, book(card).cost.expectedInterestMinor)
    }

    @Test
    fun `AC-ACC-035-05 AC-ACC-036-03 what is paid ahead saves interest, and a refund only lowers it`() {
        val (card, laptop) = visa()
        on("2027-01-05"); pay(laptop)
        val before = book(card).cost
        assertEquals(CardCost(408_111_84, 71_232_94, 29_344_78, 0, 450_000_00), before)
        runBlocking { later(); ok(transactions.prepayInstallments(planOf(laptop), checking, 100_000_00, PrepayMode.FEWER)) }
        assertEquals(CardCost(308_111_84, 71_232_94, 29_344_78, 17_790_50, 332_209_50), book(card).cost)
        assertEquals(50_000_00, due(card).first())
        later()
        val back = runBlocking { ok(transactions.refund(laptop, 50_000_00)) }
        assertEquals(17_790_50, book(card).cost.savedInterestMinor)
        assertEquals(258_111_84, book(card).cost.owedMinor)
        // Taken back, the refund and the payment ahead leave the card as it was.
        runBlocking {
            later(); ok(transactions.delete(back))
            val ahead = db.ledger().replacedInstallmentsOf(card).single().id
            later(); ok(transactions.delete(ahead))
        }
        assertEquals(before, book(card).cost)
    }

    @Test
    fun `AC-ACC-035-06 what was not paid in time is late, and joins the next statement`() {
        val (card, _) = visa()
        val cost = book(card).cost
        on("2027-01-08")
        assertEquals(CardPayment(LocalDate.parse("2027-01-05"), 50_000_00, lateMinor = 50_000_00), book(card).payments.first())
        on("2027-01-20")
        assertEquals(CardPayment(LocalDate.parse("2027-02-05"), 100_000_00, lateMinor = 50_000_00), book(card).payments.first())
        assertEquals(cost, book(card).cost)
    }

    @Test
    fun `AC-ACC-035-07 a charge of the handling fee is part of the payment of its statement until it is recorded`() {
        val planned = PlannedPaymentUseCases(db, Outbox(db.outbox()), clock, transactions)
        val cards = CardUseCases(db, Outbox(db.outbox()), clock, planned)
        val (card, _) = visa()
        on("2026-12-11")
        runBlocking { ok(cards.setFee(card, FeeInput("Fee", 20_000_00, LocalDate.parse("2026-12-12"), FeeFrequency.YEARLY))) }
        on("2026-12-20")
        assertEquals(CardPayment(LocalDate.parse("2027-01-05"), 70_000_00, feesMinor = 20_000_00), book(card).payments.first())
        assertEquals(449_129_25L to 50_000_00L, book(card).cost.owedMinor to due(card)[1])
        // Recorded on its day it is part of what is owed, and the payment is the same.
        runBlocking { later(); ok(cards.payOwed(card)) }
        assertEquals(listOf(449_129_25L + 20_000_00, 0L), listOf(book(card).cost.owedMinor, book(card).payments.first().feesMinor))
    }

    @Test
    fun `AC-ACC-035-08 a card without its days counts months from its first installment`() {
        val card = card(cutoffDay = null, paymentDay = null)
        bought(card, 600_00, 6, interestFree = true)
        on("2026-10-28"); bought(card, 600_00, 6, interestFree = true)
        bought(card, 30_000_00)
        on("2026-11-05")
        assertEquals(listOf(CardPayment(LocalDate.parse("2026-11-10"), 30_200_00), CardPayment(LocalDate.parse("2026-12-10"), 200_00)), book(card).payments.take(2))
    }

    @Test
    fun `AC-ACC-035-09 a transfer beyond what has no installments covers the first payments`() {
        val (card, _) = visa()
        moved(checking, card, 30_000_00)
        on("2026-12-20")
        assertEquals(listOf(20_000_00L, 50_000_00), due(card).take(2))
        assertEquals(CardCost(419_129_25, 71_232_94, 20_362_19, 0, 470_000_00), book(card).cost)
    }
}
