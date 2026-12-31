package com.yourfinanceapp.app.statistics

import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.budgets.domain.BudgetInput
import com.yourfinanceapp.app.budgets.domain.BudgetUseCases
import com.yourfinanceapp.app.core.db.OccurrenceEntity
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.statistics.domain.AdviceUseCases
import com.yourfinanceapp.app.statistics.domain.HiddenAdvice
import com.yourfinanceapp.app.statistics.domain.StatisticsSource
import com.yourfinanceapp.app.statistics.domain.StatisticsUseCases
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.budget.BudgetPeriod
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.statistics.Advice
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The advice computed from what is on the device (FR-STA-027). */
class AdviceTest : SharedThingsTest() {
    private val source by lazy { StatisticsSource(db, DeviceRates(db), clock) }
    private val budgets by lazy { BudgetUseCases(db, Outbox(db.outbox()), clock, DeviceRates(db), source) }
    private val advisor by lazy { AdviceUseCases(source, StatisticsUseCases(source), budgets, HiddenAdvice(ApplicationProvider.getApplicationContext())) }

    private fun at(day: String) { deviceNow = Instant.parse("${day}T15:00:00Z") }
    private suspend fun record(type: TransactionType, amount: Long, account: String, category: String, method: PaymentMethod = PaymentMethod.CASH) =
        ok(transactions.record(TransactionInput(type = type, amountMinor = amount, accountId = account, categoryId = category, paymentMethod = method)))
    private suspend fun keys() = advisor.view().advice.map { it.key }

    @Test
    fun `AC-STA-027-01 a cash advance to cover what the income does not`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 100_000_000)
        val card = visa()
        record(TransactionType.INCOME, 50_000_000, wallet, salary)
        later()
        record(TransactionType.EXPENSE, 80_000_000, wallet, groceries)
        // The first days say nothing.
        assertEquals(false to emptyList(), advisor.view().let { it.enoughDays to it.advice })
        assertNull(advisor.beforeBorrowing())
        at("2026-04-15")
        assertEquals(30_000_000L, assertIs<Advice.Overspending>(advisor.beforeBorrowing()).excessMinor)
        ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 20_000_000, sourceAccountId = card, destinationAccountId = wallet, paymentMethod = PaymentMethod.BANK_TRANSFER)))
        val borrowing = assertIs<Advice.Borrowing>(advisor.view().advice.first())
        assertEquals(listOf(37L, 80_000_000L, 50_000_000L, 20_000_000L), listOf(borrowing.days.toLong(), borrowing.expensesMinor, borrowing.incomeMinor, borrowing.borrowedMinor))
    }

    @Test
    fun `AC-STA-027-02 a payment already due counts among the ones to come`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 10_000_000)
        db.plans().upsertPayment(PlannedPaymentEntity(id = "rent", type = "expense", name = "Rent", categoryId = groceries, accountId = wallet, amountMinor = 6_000_000, currency = "COP", paymentMethod = "cash", paymentDate = "2026-03-01"))
        db.plans().upsertOccurrence(OccurrenceEntity("o-1", "rent", "2026-03-01"))
        assertEquals(emptyList(), keys())
        db.plans().upsertOccurrence(OccurrenceEntity("o-2", "rent", "2026-04-01"))
        assertEquals(listOf<Advice>(Advice.PaymentsShort(12_000_000, 10_000_000)), advisor.view().advice)
    }

    @Test
    fun `AC-STA-027-11 what the cards ask for counts once, on the day they ask for it`() = runBlocking {
        me()
        at("2026-01-10")
        val savings = account("Savings", AccountType.SAVINGS, 50_000_000)
        val card = visa().also { id -> db.ledger().updateAccount(db.ledger().account(id)!!.copy(cutoffDay = 25, paymentDay = 10)) }
        suspend fun short() = advisor.view().advice.filterIsInstance<Advice.PaymentsShort>().singleOrNull()?.let { Triple(it.paymentsMinor, it.reachMinor, it.cardsMinor) }
        suspend fun buy(amount: Long, installments: Int) =
            ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD, installments = installments)))
        suspend fun plan(id: String, account: String, amount: Long, due: String, type: String = "expense", to: String? = null) {
            db.plans().upsertPayment(PlannedPaymentEntity(id = id, type = type, name = id, categoryId = null, accountId = account, amountMinor = amount, currency = "COP", paymentMethod = "cash", paymentDate = due, destinationAccountId = to))
            db.plans().upsertOccurrence(OccurrenceEntity("o-$id", id, due))
        }
        buy(60_000_000, installments = 1)
        at("2026-01-15")
        // The statement of January 25 is paid on February 10, within the next 30 days.
        assertEquals(Triple(60_000_000L, 50_000_000L, 60_000_000L), short())
        // What is planned to pay the card is not one more payment.
        plan("card", savings, 60_000_000, "2026-02-05", type = "transfer", to = card)
        assertEquals(Triple(60_000_000L, 50_000_000L, 60_000_000L), short())
        // A purchase in installments: its first one is already among the planned payments.
        buy(30_000_000, installments = 3)
        val first = db.plans().installmentsOf(card).first()
        assertEquals("2026-02-10", first.dueDate)
        assertEquals(Triple(60_000_000L + first.installmentMinor!!, 50_000_000L, 60_000_000L), short())
        // What is planned to be charged to the card counts when it is paid: the first one on February 10, the other one in March.
        plan("music", card, 2_000_000, "2026-01-20")
        plan("cloud", card, 3_000_000, "2026-02-05")
        assertEquals(Triple(62_000_000L + first.installmentMinor!!, 50_000_000L, 60_000_000L), short())
        // Left out of the statistics, nothing of the card counts.
        db.ledger().updateAccount(db.ledger().account(card)!!.copy(excludedFromStatistics = true))
        assertNull(short())
    }

    @Test
    fun `AC-STA-027-04 a budget exceeded in its period`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 100_000_000)
        val food = ok(budgets.create(BudgetInput(name = "Food", period = BudgetPeriod.MONTHLY, amountMinor = 1_000_000, currency = "COP", categoryIds = listOf(groceries))))
        later()
        record(TransactionType.EXPENSE, 1_500_000, wallet, groceries)
        assertTrue(Advice.BudgetOver(food, "Food", 500_000, "COP") in advisor.view().advice)
        // A new month starts with nothing spent.
        at("2026-04-02")
        assertFalse("budget_over:$food" in keys())
    }

    @Test
    fun `AC-STA-027-09 hidden advice comes back after 30 days or when the user asks, and still warns before borrowing`() = runBlocking {
        me()
        val wallet = account("Wallet", AccountType.CASH, 100_000_000)
        record(TransactionType.INCOME, 50_000_000, wallet, salary)
        later()
        record(TransactionType.EXPENSE, 80_000_000, wallet, groceries)
        at("2026-04-15")
        val spending = advisor.view().advice.first { it is Advice.Overspending }
        advisor.hide(spending)
        assertFalse("overspending" in keys())
        assertEquals(1, advisor.view().hidden)
        assertEquals("overspending", advisor.beforeBorrowing()?.key)
        at("2026-05-14")
        assertFalse("overspending" in keys())
        at("2026-05-15")
        assertTrue("overspending" in keys())
        advisor.hide(spending)
        advisor.showAll()
        assertEquals(0, advisor.view().hidden)
        assertTrue("overspending" in keys())
    }
}
