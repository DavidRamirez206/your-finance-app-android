package com.yourfinanceapp.app.ui.accounts

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.math.BigDecimal
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Before

/** The credit card of the criteria of FR-ACC-042 on the screen, for the tests of how it is paid and of what its statement asks for. */
abstract class PaidCardRoute : RouteTest() {
    protected lateinit var checking: String
    protected lateinit var card: String
    protected lateinit var laptop: String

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

    protected fun on(day: String) { deviceNow = Instant.parse("${day}T15:00:00Z") }

    protected fun bought(amount: Long, installments: Int = 1, note: String? = null): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD, installments = installments, note = note)))
    }

    protected fun moved(from: String, to: String, amount: Long, installments: Int = 1): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = amount, sourceAccountId = from, destinationAccountId = to, paymentMethod = PaymentMethod.BANK_TRANSFER, installments = installments)))
    }

    protected fun planOf(movement: String) = PlanIds.payment(PlanIds.forTransaction(movement))
    /** The installments left of a purchase or a cash advance. */
    protected fun left(movement: String = laptop) = runBlocking { db.plans().occurrencesOf(planOf(movement)).filter { it.state == "pending" }.map { it.principalMinor!! + it.interestMinor!! } }
    protected fun balances() = balance(checking) to balance(card)
    protected fun says(tag: String, text: String) { node(tag).assert(hasAnyDescendant(hasText(text))) }
}
