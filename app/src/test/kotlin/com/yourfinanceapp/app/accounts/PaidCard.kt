package com.yourfinanceapp.app.accounts

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.accounts.domain.CardDebtUseCases
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.transactions.domain.CardPaymentInput
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.transactions.domain.TransactionUseCases
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.Billed
import com.yourfinanceapp.rules.account.CardBilling
import com.yourfinanceapp.rules.account.CardBook
import com.yourfinanceapp.rules.account.CardPay
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.interest.PrepayMode
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.assertIs
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Before

/** The credit card of the criteria of FR-ACC-042 on the device, for the tests of what is paid of it and of what its statement asks for. */
abstract class PaidCard : SharedThingsTest() {
    protected data class Row(val due: String, val principal: Long, val interest: Long, val state: String) { val amount get() = principal + interest }

    protected val cardDebts by lazy { CardDebtUseCases(db, Outbox(db.outbox()), clock) }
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
        card = card("Visa")
        laptop = bought(528_767_06, 12)
        for (day in listOf("2026-11-05", "2026-12-05")) { on(day); installment(laptop) }
        on("2026-12-14")
    }

    protected fun on(day: String) { deviceNow = Instant.parse("${day}T15:00:00Z") }

    protected fun card(name: String): String = runBlocking {
        ok(accounts.create(AccountInput(name = name, description = name, type = AccountType.CREDIT_CARD, currency = "COP", color = "#2E7D32", creditLimitMinor = 5_000_000_00,
            interestRate = BigDecimal("2"), rateType = RateType.MV, cashAdvanceRate = BigDecimal("2.5"), cutoffDay = 15, paymentDay = 5)))
    }

    protected fun bought(amount: Long, installments: Int = 1, free: Boolean = false): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD, installments = installments, interestFree = free)))
    }

    protected fun moved(from: String, to: String, amount: Long, installments: Int = 1): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = amount, sourceAccountId = from, destinationAccountId = to, paymentMethod = PaymentMethod.BANK_TRANSFER, installments = installments)))
    }

    protected fun advance(): String = moved(card, account("Savings", AccountType.SAVINGS), 100_000_00, 36)

    protected fun planOf(purchase: String) = PlanIds.payment(PlanIds.forTransaction(purchase))
    protected fun rows(purchase: String = laptop): List<Row> = runBlocking { db.plans().occurrencesOf(planOf(purchase)).map { Row(it.dueDate, it.principalMinor!!, it.interestMinor!!, it.state) } }
    protected fun left(purchase: String = laptop) = rows(purchase).filter { it.state == "pending" }
    protected fun installment(purchase: String) = runBlocking { later(); ok(transactions.confirmInstallment(db.plans().occurrencesOf(planOf(purchase)).first { it.state == "pending" }.id, checking)) }

    protected fun book(): CardBook = runBlocking { accounts.cardBook(card)!! }
    protected fun asked() = book().payments.first().amountMinor
    protected fun balances() = balance(checking) to balance(card)
    /** All that a payment changes, or gives back when it is gone. */
    protected fun all() = listOf(rows(), balances(), book().cost, book().payments)

    protected fun pay(amount: Long, mode: PrepayMode = PrepayMode.FEWER, first: String? = null, from: String = checking, asked: Long = asked(), transfer: Long? = null, interest: Long? = null, cases: TransactionUseCases = transactions, billed: Billed? = null): RuleResult<String> =
        runBlocking { later(); cases.payCard(CardPaymentInput(card, from, CardPay(amount, mode, first, billed), asked, transfer, interest)) }
    /** [amount], which is what the bank asked for: as the sheet takes it. */
    protected fun charged(amount: Long, from: String = checking, transfer: Long? = null, interest: Long? = null): String =
        ok(pay(amount, from = from, transfer = transfer, interest = interest, billed = CardBilling.read(book(), amount)!!.billed))
    protected fun told(name: String) = Json.parseToJsonElement(outbox().last { it.type == "PayCard" }.payload).jsonObject.getValue(name).let { if (it is JsonNull) null else (it as JsonPrimitive).content }
    protected fun delete(id: String) = runBlocking { later(); transactions.delete(id) }
    protected fun reason(result: RuleResult<*>) = assertIs<RuleResult.Rejected>(result, result.toString()).violation.let { "${it.ruleId}.${it.detail}" }
    /** What the last payment recorded, in order: its kind, the account it leaves or is charged to, and its amount. */
    protected fun recorded(payment: String = outbox().last { it.type == "PayCard" }.entityId): List<String> = runBlocking {
        db.ledger().installmentTransactions(payment).map { "${it.type} ${db.ledger().account((it.accountId ?: it.sourceAccountId)!!)!!.name} ${it.amountMinor}" }
    }
}
