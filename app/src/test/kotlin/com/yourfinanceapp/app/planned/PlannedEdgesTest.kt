package com.yourfinanceapp.app.planned

import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases
import com.yourfinanceapp.app.planned.domain.recurrenceSpec
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.planned.RecurrenceSpec
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Planned payments that refer to what the device no longer has, and the planned payment of an installment plan (BR-PLN-011). */
class PlannedEdgesTest : DatabaseTest() {
    private val planned by lazy { PlannedPaymentUseCases(db, Outbox(db.outbox()), clock, transactions) }
    private val rent = "cat-rent"

    @Before
    fun categories() = runBlocking {
        db.ledger().upsertCategory(CategoryEntity(rent, null, "expense", null, "housing_rent", "must", "cat_home_rent"))
        db.ledger().upsertCategory(CategoryEntity("cat-interest", null, "expense", null, "financial_expenses_loans_interest", "must", "cat_finance_loan_interest"))
    }

    private fun input(account: String, date: String = "2026-03-20", recurrence: RecurrenceSpec? = null) = PlannedPaymentInput(
        type = TransactionType.EXPENSE, name = "Rent", categoryId = rent, accountId = account, amountMinor = 100_000, currency = "COP",
        paymentMethod = PaymentMethod.BANK_TRANSFER, paymentDate = LocalDate.parse(date), recurrence = recurrence,
    )

    private fun PlannedPaymentEntity.asInput() = PlannedPaymentInput(
        id = id, type = TransactionType.fromCode(type), name = name, description = description, categoryId = categoryId!!, accountId = accountId,
        amountMinor = amountMinor, currency = currency, paymentMethod = PaymentMethod.fromCode(paymentMethod), counterpartyId = counterpartyId,
        paymentDate = LocalDate.parse(paymentDate), reminder = reminder, recurrence = recurrenceSpec(),
    )

    @Test
    fun `BR-XCT-008 a missing account, category, tag, planned payment or occurrence is refused`() = runBlocking {
        val checking = account("Checking", AccountType.CHECKING, 500_000)
        assertEquals("BR-XCT-008", rule(planned.create(input("acc-gone"))))
        assertEquals("BR-XCT-008", rule(planned.create(input(checking).copy(categoryId = "cat-gone"))))
        assertEquals("BR-XCT-008", rule(planned.create(input(checking).copy(tagIds = listOf("tag-gone")))))
        assertEquals("BR-XCT-008", rule(planned.update(input(checking))))
        assertEquals("BR-XCT-008", rule(planned.delete("pp-gone")))
        assertEquals("BR-XCT-008", rule(planned.skip("oc-gone")))
        assertTrue(outbox().none { it.type.contains("Planned") })
    }

    @Test
    fun `FR-PLN-008 only a pending occurrence can be skipped`() = runBlocking {
        val checking = account("Checking", AccountType.CHECKING, 500_000)
        val id = ok(planned.create(input(checking, recurrence = RecurrenceSpec("month", end = "until_date", untilDate = LocalDate.parse("2026-12-31")))))
        val first = db.plans().occurrencesOf(id).first()
        ok(planned.skip(first.id))
        assertEquals("skipped", db.plans().occurrence(first.id)!!.state)
        assertEquals("FR-PLN-008", rule(planned.skip(first.id)))
    }

    @Test
    fun `BR-PLN-011 an installment keeps amount, account and schedule, but takes a new name, note and reminder`() = runBlocking {
        val card = visa()
        later()
        ok(
            transactions.record(
                TransactionInput(type = TransactionType.EXPENSE, amountMinor = 120_000, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD, installments = 3),
            ),
        )
        val payment = db.plans().paymentsOfAccount(card).single()
        val current = payment.asInput()
        assertEquals("BR-PLN-011", rule(planned.update(current.copy(amountMinor = 1))))
        assertEquals("BR-PLN-011", rule(planned.update(current.copy(accountId = account("Other")))))
        assertEquals("BR-PLN-011", rule(planned.update(current.copy(currency = "USD"))))
        assertEquals("BR-PLN-011", rule(planned.update(current.copy(type = TransactionType.INCOME))))
        assertEquals("BR-PLN-011", rule(planned.update(current.copy(paymentDate = current.paymentDate.plusDays(1)))))
        assertEquals("BR-PLN-011", rule(planned.delete(payment.id)))
        assertEquals("BR-XCT-008", rule(planned.update(current.copy(categoryId = "cat-gone"))))

        ok(planned.update(current.copy(name = "Laptop", description = "Store", reminder = "one_day")))
        val renamed = db.plans().payment(payment.id)!!
        assertEquals(listOf("Laptop", "Store", "one_day"), listOf(renamed.name, renamed.description, renamed.reminder))
        assertFalse(renamed.nameAuto)
        assertEquals(payment.amountMinor, renamed.amountMinor)
        assertEquals("UpdatePlannedPayment", outbox().last().type)
    }
}
