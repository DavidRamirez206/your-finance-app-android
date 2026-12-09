package com.yourfinanceapp.app.transactions

import com.yourfinanceapp.app.core.db.OccurrenceEntity
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import com.yourfinanceapp.rules.RuleResult

/** Confirmations and checks refused when what they need is no longer on the device or not in that state (BR-XCT-008). */
class TransactionGuardsTest : DatabaseTest() {
    private fun plan(id: String, account: String, installment: String? = null, split: String? = null) = runBlocking {
        db.plans().upsertPayment(
            PlannedPaymentEntity(id = id, type = "expense", name = id, categoryId = restaurant, accountId = account, amountMinor = 1_000, currency = "COP", paymentMethod = "cash", paymentDate = "2026-03-20", installmentPlanId = installment, split = split),
        )
    }

    private fun occurrence(id: String, plan: String, state: String = "pending", principal: Long? = null) = runBlocking {
        db.plans().upsertOccurrence(OccurrenceEntity(id, plan, "2026-03-20", state = state, principalMinor = principal, interestMinor = principal?.let { 0L }))
    }

    @Test
    fun `FR-PLN-005 a planned payment is confirmed only when it is pending, on its own account, not an installment nor shared`() = runBlocking {
        val wallet = account("Wallet", balance = 100_000)
        occurrence("oc-orphan", "p-gone")
        assertEquals("BR-XCT-008", rule(transactions.confirmPlanned("oc-orphan")))
        plan("p-card", wallet, installment = "plan-1")
        occurrence("oc-card", "p-card", principal = 500)
        assertEquals("BR-ACC-016", rule(transactions.confirmPlanned("oc-card")))
        plan("p-shared", wallet, split = "equal")
        occurrence("oc-shared", "p-shared")
        assertEquals(com.yourfinanceapp.rules.planned.SharedPlans.PAY_RULE, rule(transactions.confirmPlanned("oc-shared")))
        plan("p-done", wallet)
        occurrence("oc-done", "p-done", state = "confirmed")
        assertEquals("FR-PLN-005", rule(transactions.confirmPlanned("oc-done")))
        plan("p-lost", "a-gone")
        occurrence("oc-lost", "p-lost")
        assertEquals("BR-XCT-008", rule(transactions.confirmPlanned("oc-lost")))
    }

    @Test
    fun `FR-PLN-005 an installment is confirmed only when it is pending, from an account the device has`() = runBlocking {
        val wallet = account("Wallet", balance = 100_000)
        occurrence("oc-orphan", "p-gone", principal = 500)
        assertEquals("BR-XCT-008", rule(transactions.confirmInstallment("oc-orphan", wallet)))
        plan("p-card", wallet, installment = "plan-1")
        occurrence("oc-paid", "p-card", state = "confirmed", principal = 500)
        assertEquals("FR-PLN-005", rule(transactions.confirmInstallment("oc-paid", wallet)))
        occurrence("oc-plain", "p-card")
        assertEquals("FR-PLN-005", rule(transactions.confirmInstallment("oc-plain", wallet)))
        plan("p-plain", wallet)
        occurrence("oc-not-installment", "p-plain", principal = 500)
        assertEquals("FR-PLN-005", rule(transactions.confirmInstallment("oc-not-installment", wallet)))
        occurrence("oc-open", "p-card", principal = 500)
        assertEquals("BR-XCT-008", rule(transactions.confirmInstallment("oc-open", "a-gone")))
    }

    @Test
    fun `FR-TRX-024 a transaction the device does not have offers nothing`() = runBlocking {
        val none = transactions.actions("t-gone")
        assertFalse(none.fullEdit || none.delete)
    }

    @Test
    fun `BR-TRX-001 an expense without an account and a transfer to the same account are refused`() = runBlocking {
        val wallet = account("Wallet", balance = 100_000)
        assertIs<RuleResult.Rejected>(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 100, categoryId = restaurant, paymentMethod = PaymentMethod.CASH)))
        assertIs<RuleResult.Rejected>(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 100, sourceAccountId = wallet, destinationAccountId = wallet, paymentMethod = PaymentMethod.BANK_TRANSFER)))
        assertIs<RuleResult.Rejected>(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 100, destinationAccountId = wallet, paymentMethod = PaymentMethod.BANK_TRANSFER)))
        Unit
    }
}
