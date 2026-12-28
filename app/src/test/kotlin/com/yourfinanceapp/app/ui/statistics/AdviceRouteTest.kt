package com.yourfinanceapp.app.ui.statistics

import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.debts.BorrowChoiceRoute
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.shell.StatisticsSection
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** The advice on the data of the device: where the user reads it, hides it and is warned (FR-STA-027). */
class AdviceRouteTest : RouteTest() {
    /** Five weeks in which more was spent than earned. */
    private fun overspent() {
        me()
        val wallet = account("Wallet", balance = 100_000_000)
        runBlocking {
            ok(transactions.record(TransactionInput(type = TransactionType.INCOME, amountMinor = 50_000_000, accountId = wallet, categoryId = salary, paymentMethod = PaymentMethod.CASH)))
            later()
            ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 80_000_000, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH)))
        }
        deviceNow = Instant.parse("2026-04-15T15:00:00Z")
    }

    @Test
    fun `AC-STA-027-09 the user hides a piece of advice, brings it back and follows it`() {
        overspent()
        show { StatisticsRoute(StatisticsSection.ADVICE) }
        tap("advice-hide-overspending")
        told(R.string.adv_hidden, error = false)
        waitFor("it leaves") { !exists("advice-overspending") }
        reach("sta-content", "advice-show-hidden")
        tap("advice-show-hidden")
        waitFor("it comes back") { exists("advice-overspending") }
        tap("advice-go-overspending")
        waitFor("the spending section") { exists("sta-card-spending_by_category") }
    }

    @Test
    fun `AC-STA-027-01 who spends more than they earn is warned before borrowing, and can go on`() {
        overspent()
        show { BorrowChoiceRoute() }
        waitFor("the warning") { shown("You spend more than you earn") }
        assertFalse(exists("advice-hide-overspending"))
        tap("borrow-person")
        assertEquals(listOf<Route>(Route.NewDebt("borrowed")), opened)
    }
}
