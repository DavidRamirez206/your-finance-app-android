package com.yourfinanceapp.app.planned

import com.yourfinanceapp.app.core.db.OccurrenceEntity
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.planned.PlanSplit
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** Planned payments refused when what they need is gone, fixed by a plan or shared (BR-XCT-008, BR-PLN-011, FR-PLN-009). */
class PlannedGuardsTest : DatabaseTest() {
    private val planned by lazy { PlannedPaymentUseCases(db, Outbox(db.outbox()), clock, transactions) }

    private fun input(account: String, category: String = restaurant, id: String = java.util.UUID.randomUUID().toString(), tags: List<String> = emptyList(), split: PlanSplit? = null, type: TransactionType = TransactionType.EXPENSE, currency: String = "COP") =
        PlannedPaymentInput(id = id, type = type, name = "Rent", categoryId = category, accountId = account, amountMinor = 1_000, currency = currency, paymentMethod = PaymentMethod.CASH, paymentDate = LocalDate.parse("2026-03-20"), tagIds = tags, split = split)

    private fun stored(id: String, account: String, plan: String? = null, owner: String? = null, split: String? = null) = runBlocking {
        db.plans().upsertPayment(PlannedPaymentEntity(id = id, type = "expense", name = id, categoryId = restaurant, accountId = account, amountMinor = 1_000, currency = "COP", paymentMethod = "cash", paymentDate = "2026-03-20", installmentPlanId = plan, ownerId = owner, split = split))
    }

    @Test
    fun `BR-XCT-008 an account, category or tag the device no longer has`() = runBlocking {
        val wallet = account("Wallet")
        assertEquals("BR-XCT-008", rule(planned.create(input("a-gone"))))
        assertEquals("BR-XCT-008", rule(planned.create(input(wallet, category = "c-gone"))))
        assertEquals("BR-XCT-008", rule(planned.create(input(wallet, tags = listOf("t-gone")))))
        assertEquals("BR-XCT-008", rule(planned.update(input(wallet, id = "p-gone"))))
        assertEquals("BR-XCT-008", rule(planned.delete("p-gone")))
        assertEquals("BR-XCT-008", rule(planned.skip("o-gone")))
        db.plans().upsertOccurrence(OccurrenceEntity("o-orphan", "p-gone", "2026-03-20"))
        assertEquals("BR-XCT-008", rule(planned.skip("o-orphan")))
        val id = ok(planned.create(input(wallet)))
        assertEquals("BR-XCT-008", rule(planned.update(input(wallet, category = "c-gone", id = id))))
    }

    @Test
    fun `BR-PLN-011 an installment's planned payment lives with its plan, and only pending occurrences are skipped`() = runBlocking {
        val wallet = account("Wallet")
        stored("p-card", wallet, plan = "plan-1")
        assertEquals("BR-PLN-011", rule(planned.update(input(wallet, id = "p-card").copy(amountMinor = 2_000))))
        assertEquals("BR-PLN-011", rule(planned.delete("p-card")))
        stored("p-rent", wallet)
        db.plans().upsertOccurrence(OccurrenceEntity("o-done", "p-rent", "2026-03-20", state = "confirmed"))
        assertEquals("FR-PLN-008", rule(planned.skip("o-done")))
    }

    @Test
    fun `FR-PLN-009 a shared fixed expense changes online, by its owner, as an expense in the account's currency`() = runBlocking {
        val wallet = account("Wallet")
        stored("p-theirs", wallet, owner = "u-luis", split = "equal")
        assertIs<RuleResult.Rejected>(planned.update(input(wallet, id = "p-theirs", split = PlanSplit.EQUAL)))
        assertIs<RuleResult.Rejected>(planned.delete("p-theirs"))
        db.plans().upsertOccurrence(OccurrenceEntity("o-theirs", "p-theirs", "2026-03-20"))
        assertIs<RuleResult.Rejected>(planned.skip("o-theirs"))
        stored("p-mine", wallet, split = "equal")
        assertIs<RuleResult.Rejected>(planned.delete("p-mine"))
        assertIs<RuleResult.Rejected>(planned.update(input(wallet, id = "p-mine")))
        assertIs<RuleResult.Rejected>(planned.update(input(account("Other"), id = "p-mine", split = PlanSplit.EQUAL)))
        assertIs<RuleResult.Rejected>(planned.create(input(wallet, split = PlanSplit.EQUAL, type = TransactionType.INCOME)))
        assertIs<RuleResult.Rejected>(planned.create(input("a-gone", split = PlanSplit.EQUAL)))
        assertIs<RuleResult.Rejected>(planned.create(input(wallet, split = PlanSplit.EQUAL, currency = "USD")))
        assertIs<RuleResult.Rejected>(planned.create(input(wallet, split = PlanSplit.EQUAL)))
        Unit
    }
}
