package com.yourfinanceapp.app.e2e

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.cards.domain.FeeInput
import com.yourfinanceapp.app.transactions.domain.CardPaymentInput
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.account.CardBilling
import com.yourfinanceapp.rules.account.CardBook
import com.yourfinanceapp.rules.account.CardCost
import com.yourfinanceapp.rules.account.CardPay
import com.yourfinanceapp.rules.account.CardPayments
import com.yourfinanceapp.rules.account.InstallmentsChange
import com.yourfinanceapp.rules.card.FeeFrequency
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.interest.PrepayMode
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Whole months of a credit card, lived in the past: each payment is what the card asks for that month, and the phone, the
 * server and the other phone always agree (FR-ACC-042). It cuts on day 15 and is paid on day 5, at 2 % a month for purchases
 * and 2.5 % for cash advances.
 */
@RunWith(RobolectricTestRunner::class)
open class CardStoriesTest : MirroredTest() {
    /** The month in which each story begins: all of them end before today. */
    private val first = YearMonth.from(today).minusMonths(9)
    private lateinit var bank: String
    private lateinit var card: String

    private fun day(month: Int, day: Int): LocalDate = first.plusMonths(month.toLong()).atDay(day)

    /** It is the [day] of the [month] of the story, which begins in 0. */
    private fun on(month: Int, day: Int) {
        ana.behind = Duration.between(day(month, day).atTime(12, 0).atZone(ZoneId.of("America/Bogota")).toInstant(), Instant.now())
    }

    private suspend fun begins() {
        on(0, 8)
        bank = open("Bank", 9_000_000_00)
        card = ok(ana.accounts.create(AccountInput(name = "Visa", description = "", type = AccountType.CREDIT_CARD, currency = "COP", color = "#1A2B3C", creditLimitMinor = 5_000_000_00,
            interestRate = BigDecimal("2"), rateType = RateType.MV, cashAdvanceRate = BigDecimal("2.5"), cutoffDay = 15, paymentDay = 5)))
        on(0, 10)
    }

    private suspend fun buys(amount: Long, installments: Int = 1, free: Boolean = false): String =
        ok(ana.transactions.record(movement(TransactionType.EXPENSE, card, amount, PaymentMethod.CREDIT_CARD) { it.copy(installments = installments, interestFree = free) }))

    private suspend fun advance(amount: Long, installments: Int): String =
        ok(ana.transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = amount, sourceAccountId = card, destinationAccountId = bank, paymentMethod = PaymentMethod.CASH, installments = installments)))

    private fun planOf(movement: String) = PlanIds.payment(PlanIds.forTransaction(movement))
    private suspend fun book(): CardBook = ana.accounts.cardBook(card)!!

    /** What the card asks for, in whole pesos. */
    private suspend fun asks(): Long = book().payments.first().amountMinor.pesos
    private val Long.pesos get() = Math.round(this / 100.0)
    private suspend fun expected(): Long = book().cost.expectedInterestMinor.pesos

    private suspend fun pays(said: CardPay): Long = said.amountMinor.also { ok(ana.transactions.payCard(CardPaymentInput(card, bank, said, book().payments.first().amountMinor))) }

    /** The minimum payment, on its day. */
    private suspend fun paysMinimum(month: Int): Long {
        on(month, 5)
        assertEquals(day(month, 5), book().payments.first().date)
        return pays(CardPay(book().payments.first().amountMinor)).also { mirrored("the payment of month $month") }
    }

    /** What the bank asked for: what was calculated and [more], which is interest. */
    private suspend fun paysStatement(more: Long): Long {
        val book = book(); val amount = book.payments.first().amountMinor + more
        return pays(CardPay(amount, billed = CardBilling.read(book, amount)!!.billed))
    }

    @Test
    fun `some months as any other`(): Unit = runBlocking {
        begins()
        buys(1_200_000_00, 12); buys(450_000_00, 3, free = true)
        mirrored("two purchases")
        assertEquals(263_472L to 161_658L, asks() to expected())
        val paid = mutableListOf(paysMinimum(1))
        on(1, 10); buys(180_000_00)
        paid += paysMinimum(2)
        // Its handling fee, charged to the card itself.
        on(2, 9); ok(ana.cards.setFee(card, FeeInput("Fee", 25_000_00, day(2, 10), FeeFrequency.YEARLY)))
        on(2, 10); ok(ana.cards.payOwed(card))
        mirrored("the handling fee")
        paid += paysMinimum(3)
        on(3, 10); advance(500_000_00, 24)
        mirrored("a cash advance")
        assertEquals(332_612L, expected())
        paid += paysMinimum(4)
        paid += paysMinimum(5)
        on(5, 10); buys(300_000_00, 2, free = true)
        for (month in 6..8) paid += paysMinimum(month)
        assertEquals(listOf(263_472L, 443_472L, 288_472L, 141_428L, 141_428L, 291_428L, 291_428L, 141_428L), paid.map { it.pesos })
        assertEquals(9_500_000_00L - paid.sum(), tablet.balance(bank))
    }

    @Test
    fun `a stumble, and back to normal`(): Unit = runBlocking {
        begins()
        buys(900_000_00, 6); advance(400_000_00, 36)
        mirrored("a purchase and a cash advance")
        assertEquals(275_342L, expected())
        val paid = mutableListOf(paysMinimum(1))
        // Month 2 goes by without paying it: in the third one, it is late, and the bank adds its interest.
        on(3, 5)
        assertEquals(355_308L to 177_654L, asks() to book().payments.first().lateMinor.pesos)
        paid += paysStatement(3_256_00)
        mirrored("two payments and the late interest")
        paid += paysMinimum(4)
        on(5, 5)
        paid += pays(CardPay(100_000_00))
        mirrored("only a part")
        on(6, 5)
        assertEquals(255_308L to 77_654L, asks() to book().payments.first().lateMinor.pesos)
        val whileOwed = expected()
        paid += paysStatement(1_656_00)
        mirrored("what was missing, with its late interest")
        paid += paysMinimum(7)
        assertEquals(listOf(177_654L, 358_564L, 177_654L, 100_000L, 256_964L, 16_981L), paid.map { it.pesos })
        // Paying late never changed what the installments cost; the purchase, already paid whole, no longer counts (BR-ACC-039).
        assertEquals(275_342L to 211_303L, whileOwed to expected())
    }

    @Test
    fun `out of the debt before its time`(): Unit = runBlocking {
        begins()
        val sofa = buys(1_500_000_00, 18); val cash = advance(600_000_00, 36); val table = buys(400_000_00, 4, free = true)
        mirrored("two purchases and a cash advance")
        assertEquals(617_911L, expected())
        val paid = mutableListOf(paysMinimum(1))
        on(2, 5)
        paid += pays(CardPay(book().payments.first().amountMinor + 400_000_00, PrepayMode.FEWER, planOf(cash)))
        mirrored("the payment and more, to the cash advance")
        on(2, 10); ok(ana.transactions.refund(table, 100_000_00))
        mirrored("part of a purchase comes back")
        paid += paysMinimum(3)
        on(3, 10); ok(ana.cardDebts.change(planOf(sofa), InstallmentsChange(8, interest = true)))
        mirrored("another purchase in other installments")
        paid += paysMinimum(4)
        on(5, 5)
        paid += pays(CardPay(CardPayments.everythingMinor(book())))
        mirrored("all of it")
        assertEquals(listOf(225_524L, 625_524L, 175_524L, 250_969L, 1_298_216L), paid.map { it.pesos })
        assertEquals(0L to emptyList(), tablet.balance(card) to ana.db.plans().pending().filter { it.principalMinor != null })
        assertEquals(CardCost(0, 0, 0, 0, 0), book().cost)
        assertEquals(175_757L, ana.db.home().latest(500).filter { it.accountId == bank && it.origin == "installment" && it.type == "expense" }.sumOf { it.amountMinor }.pesos)
    }
}

/** The same months without connection: the server accepts them all at once, in order, and reaches the same. */
@RunWith(RobolectricTestRunner::class)
class OfflineCardStoriesTest : CardStoriesTest() {
    override val offline = true
}
