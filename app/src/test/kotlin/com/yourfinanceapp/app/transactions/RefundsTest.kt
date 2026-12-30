package com.yourfinanceapp.app.transactions

import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.upsert
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.OutboxUploader
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.debts.domain.DebtUseCases
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.statistics.domain.StatisticsSource
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.support.FakeCommandApi
import com.yourfinanceapp.app.support.RecordingNotifier
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.statistics.CashLine
import com.yourfinanceapp.rules.statistics.CashStatements
import com.yourfinanceapp.rules.time.Period
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

/** Refunds, cashback (FR-TRX-031) and installments without interest (FR-TRX-032) on the device, offline. */
class RefundsTest : DatabaseTest() {
    private val source by lazy { StatisticsSource(db, DeviceRates(db), clock) }

    private fun spend(account: String, amount: Long, installments: Int = 1, free: Boolean = false, note: String? = null): String = runBlocking {
        later()
        val card = db.ledger().account(account)!!.type == AccountType.CREDIT_CARD.code
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = account, categoryId = groceries, note = note, installments = installments, interestFree = free,
            paymentMethod = if (card) PaymentMethod.CREDIT_CARD else PaymentMethod.CASH)))
    }

    private fun refund(expense: String, amount: Long, cashback: Boolean = false) = runBlocking { later(); transactions.refund(expense, amount, cashback) }
    private fun detail(result: RuleResult<*>) = assertIs<RuleResult.Rejected>(result, result.toString()).violation.let { "${it.ruleId}.${it.detail}" }
    private fun row(id: String) = runBlocking { db.ledger().transaction(id)!! }
    private fun installments(card: String) = runBlocking { db.plans().paymentsOfAccount(card).flatMap { db.plans().occurrencesOf(it.id) }.map { it.principalMinor to it.interestMinor } }

    @Test
    fun `AC-TRX-031-01 part of an expense returns to its account and the expense keeps how much`() {
        val wallet = account("Wallet", balance = 500_000_00)
        val shoes = spend(wallet, 100_000_00, note = "Shoes")
        val back = ok(refund(shoes, 40_000_00))
        assertEquals(440_000_00L, balance(wallet))
        assertEquals(40_000_00L, row(shoes).refundedMinor)
        assertEquals(listOf("income", "refund", shoes, "cash", "Shoes", groceries), row(back).let { listOf(it.type, it.origin, it.originRef, it.paymentMethod, it.note, it.categoryId) })
        val sent = Json.parseToJsonElement(outbox().last().payload).jsonObject
        assertEquals("RefundExpense", outbox().last().type)
        assertEquals(listOf(shoes, "4000000", "false"), listOf("expenseId", "amountMinor", "cashback").map { sent.getValue(it).jsonPrimitive.content })
        assertEquals("BR-TRX-031.above", detail(refund(shoes, 60_000_01)))
        ok(refund(shoes, 60_000_00))
        assertEquals("BR-TRX-031.all_back", detail(refund(shoes, 1)))
    }

    @Test
    fun `AC-TRX-031-02 the refund is now the latest of the account and the expense is not`() = runBlocking {
        val wallet = account("Wallet", balance = 500_000_00)
        val shoes = spend(wallet, 100_000_00)
        assertTrue(transactions.actions(shoes).delete)
        val back = ok(refund(shoes, 40_000_00))
        assertEquals("BR-TRX-010", rule(transactions.delete(shoes)))
        assertEquals("BR-TRX-010", rule(transactions.edit(TransactionInput(shoes, TransactionType.EXPENSE, 1, wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH))))
        // It is only deleted; its note and category are the expense's.
        assertEquals(listOf(false, false, true), transactions.actions(back).let { listOf(it.fullEdit, it.reclassify, it.delete) })
        assertEquals("BR-TRX-031.follows", detail(transactions.reclassify(back, "x", groceries, emptyList())))
        ok(transactions.reclassify(shoes, "Dinner", restaurant, emptyList()))
        assertEquals("Dinner" to restaurant, row(back).let { it.note to it.categoryId })
        assertEquals(listOf("expense"), db.ledger().typesUsingCategory(restaurant).distinct())
        ok(transactions.delete(back))
        assertEquals(0L to 400_000_00L, row(shoes).refundedMinor to balance(wallet))
        ok(transactions.delete(shoes))
        assertEquals(500_000_00L, balance(wallet))
    }

    @Test
    fun `AC-TRX-031-04 a shared expense is not refunded and a refunded one is not an income`() = runBlocking {
        val wallet = account("Wallet", balance = 500_000_00)
        later()
        val salaryId = ok(transactions.record(TransactionInput(type = TransactionType.INCOME, amountMinor = 100, accountId = wallet, categoryId = salary, paymentMethod = PaymentMethod.CASH)))
        assertEquals("BR-TRX-031.not_expense", detail(refund(salaryId, 1)))
        assertEquals("BR-XCT-008", rule(refund("nothing", 1)))
        assertNull(transactions.refundable("nothing"))
        val dinner = spend(wallet, 100_00)
        db.counterparties().upsert(CounterpartyEntity("cp-ana", "Ana", "Ruiz"))
        val debts = DebtUseCases(db, Outbox(db.outbox()), clock)
        val debt = ok(debts.create(DebtInput(kind = DebtKind.LENT, counterpartyId = "cp-ana", accountId = wallet, amountMinor = 50_00, dueDate = LocalDate.parse("2026-05-01"))))
        db.debts().upsert(db.debts().debt(debt)!!.copy(sharedTransactionId = dinner, sharedMinor = 50_00))
        assertEquals("BR-TRX-031.shared", detail(refund(dinner, 1)))
    }

    @Test
    fun `AC-TRX-031-05 a card purchase in installments is refunded with its pending installments, and back`() = runBlocking {
        val card = visa()
        val tv = spend(card, 120_000_000, installments = 3)
        val before = installments(card)
        val half = ok(refund(tv, 60_000_000))
        assertEquals(-60_000_000L, balance(card))
        assertEquals(listOf<Pair<Long?, Long?>>(196_052_80L to 12_000_00L, 199_973_86L to 8_078_94L, 203_973_34L to 4_079_47L), installments(card))
        assertEquals(listOf(208_052_80L, 208_052_80L, 208_052_81L), installments(card).map { (principal, interest) -> principal!! + interest!! })
        val rest = ok(refund(tv, 60_000_000, cashback = true))
        assertEquals("cashback", row(rest).origin)
        assertEquals(0L to 0, balance(card) to installments(card).size)
        ok(transactions.delete(rest))
        ok(transactions.delete(half))
        assertEquals(before to -120_000_000L, installments(card) to balance(card))
        assertEquals(0L, row(tv).refundedMinor)
    }

    @Test
    fun `AC-TRX-031-09 on a card whose installments go down, those of what is left go down too`() = runBlocking {
        val card = goesDown(visa())
        ok(refund(spend(card, 120_000_000, installments = 3), 60_000_000))
        assertEquals(listOf<Pair<Long?, Long?>>(200_000_00L to 12_000_00L, 200_000_00L to 8_000_00L, 200_000_00L to 4_000_00L), installments(card))
    }

    @Test
    fun `AC-TRX-031-07 what came back was not spent and is no income`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 500_000_00)
        val shoes = spend(wallet, 100_000_00)
        ok(refund(shoes, 40_000_00))
        assertEquals(listOf(TransactionType.EXPENSE to 60_000_00L), source.ownTransactions().map { it.type to it.amountMinor })
        val month = Period(LocalDate.parse("2026-03-01"), LocalDate.parse("2026-03-31"))
        val money = source.everydayMoney(month)
        val statement = CashStatements.of(month, money.openingMinor, money.addedMinor, money.closingMinor, money.moves, 0)
        assertEquals(listOf(CashLine.EXPENSE to -60_000_00L), statement.lines.map { it.line to it.amountMinor })
        assertEquals(0L, statement.exchangeMinor)
        ok(refund(shoes, 60_000_00))
        assertTrue(source.ownTransactions().isEmpty())
    }

    private suspend fun me() = db.currencies().upsertCurrencies(listOf(com.yourfinanceapp.app.core.db.CurrencyEntity("COP", "$", "Colombian peso", "Peso colombiano", hasRates = true, owned = true, isLocal = true)))

    @Test
    fun `BR-XCT-005 discarding a refused refund leaves the expense whole`() = runBlocking {
        val card = visa()
        val tv = spend(card, 120_000_000, installments = 3)
        val before = installments(card)
        val back = ok(refund(tv, 60_000_000))
        val api = FakeCommandApi().apply { willAnswer(CommandResult.Accepted, CommandResult.Accepted, CommandResult.Rejected("BR-TRX-031", "error.br_trx_031.above")) }
        val uploader = OutboxUploader(db, api, RecordingNotifier())
        uploader.upload()
        assertTrue(uploader.discard(outbox().single().position))
        assertNull(db.ledger().transaction(back))
        assertEquals(0L to -120_000_000L, row(tv).refundedMinor to balance(card))
        assertEquals(before, installments(card))
    }

    @Test
    fun `AC-TRX-032-01 installments without interest`() = runBlocking {
        val card = visa()
        val phone = spend(card, 120_000_000, installments = 3, free = true)
        assertEquals(List<Pair<Long?, Long?>>(3) { 40_000_000L to 0L }, installments(card))
        assertEquals("true", Json.parseToJsonElement(outbox().last().payload).jsonObject.getValue("interestFree").jsonPrimitive.content)
        later()
        ok(transactions.edit(TransactionInput(phone, TransactionType.EXPENSE, 120_000_000, card, categoryId = groceries, paymentMethod = PaymentMethod.CREDIT_CARD, installments = 3)))
        assertEquals(2_400_000L, installments(card).first().second)
        // One installment has no interest unless it is asked for: nothing to say about it.
        assertEquals(false, row(spend(card, 100, free = true)).interestFree)
    }
}
