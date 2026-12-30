package com.yourfinanceapp.app.ui.sync

import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.db.OutboxState
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** The changes still to upload, from the real queue: which one stopped, sending it again and giving it up. */
class PendingChangesRouteTest : RouteTest() {
    private val model by lazy { PendingChangesViewModel(db, uploader, GiveUpQuestion(db, uploader, names)) }

    /** An income of 100, refused, and an expense of [spent] behind it, in "Wallet" with 50. */
    private fun stopped(spent: Long): Pair<Long, Long> {
        WorkManagerTestInitHelper.initializeTestWorkManager(ApplicationProvider.getApplicationContext())
        me()
        val wallet = ready(account("Wallet", balance = 50_00))
        runBlocking {
            for ((type, amount, note) in listOf(Triple(TransactionType.INCOME, 100_00L, "Salary"), Triple(TransactionType.EXPENSE, spent, "Shoes"))) {
                later()
                ok(transactions.record(TransactionInput(type = type, amountMinor = amount, accountId = wallet, categoryId = if (type == TransactionType.INCOME) salary else groceries, note = note, paymentMethod = PaymentMethod.CASH)))
            }
            db.outbox().update(outbox().first().copy(state = OutboxState.FAILED, failureRuleId = "BR-TRX-006"))
        }
        show { PendingChangesRoute(model) }
        return outbox().let { it[0].position to it[1].position }
    }

    @Test
    fun `BR-XCT-017 each change says its name and amount, so the stopped one is recognized`() {
        val (income, expense) = stopped(10_00)
        waitFor("the names") { shown("Salary", substring = true) && shown("Shoes", substring = true) }
        assertTrue(exists("pending-reason-$income") && !exists("pending-reason-$expense"))
    }

    @Test
    fun `BR-XCT-005 sent again it waits like the others`() {
        val (income, _) = stopped(10_00)
        tap("pending-retry-$income")
        waitFor("it to wait") { !exists("pending-reason-$income") }
        assertEquals(List(2) { OutboxState.PENDING }, outbox().map { it.state })
    }

    @Test
    fun `AC-XCT-007-01 given up alone, the others stay and the user is told`() {
        val (income, expense) = stopped(10_00)
        tap("pending-discard-$income")
        tap("confirm-no")
        assertEquals(2, outbox().size)
        tap("pending-discard-$income")
        confirm(R.string.pending_discarded)
        waitFor("it to go") { !exists("pending-$income") }
        assertTrue(exists("pending-$expense"))
    }

    @Test
    fun `AC-XCT-007-01 what depends on it is shown and goes with it, and nothing is left to upload`() {
        val (income, expense) = stopped(120_00)
        tap("pending-discard-$income")
        waitFor("what goes with it") { exists("give-up-$expense") }
        confirm(R.string.pending_discarded_all)
        waitFor("the empty list") { shown("Everything is uploaded") }
        assertTrue(outbox().isEmpty())
    }
}
