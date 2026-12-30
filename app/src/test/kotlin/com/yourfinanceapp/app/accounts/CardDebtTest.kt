package com.yourfinanceapp.app.accounts

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.accounts.domain.CardDebtUseCases
import com.yourfinanceapp.app.accounts.domain.CardPartInput
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.sync.OutboxUploader
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.support.FakeCommandApi
import com.yourfinanceapp.app.support.RecordingNotifier
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.CardBook
import com.yourfinanceapp.rules.account.CardCharging
import com.yourfinanceapp.rules.account.CardCost
import com.yourfinanceapp.rules.account.CardPart
import com.yourfinanceapp.rules.account.PaymentChange
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.interest.PlanMethod
import com.yourfinanceapp.rules.interest.PrepayMode
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Before
import org.junit.Test

/** What a credit card already owed, put in installments without a connection (FR-ACC-038, BR-ACC-040, BR-ACC-041, DEC-297): the figures are those of the specification and of the server. */
class CardDebtTest : DatabaseTest() {
    private data class Row(val due: String, val principal: Long, val interest: Long, val state: String) { val amount get() = principal + interest }

    private lateinit var debts: CardDebtUseCases
    private lateinit var checking: String

    @Before
    fun start() {
        runBlocking { db.ledger().upsertCategory(CategoryEntity("cat-interest", null, "expense", null, "financial_expenses_loans_interest", "must", "cat_finance_loan_interest")) }
        debts = CardDebtUseCases(db, Outbox(db.outbox()), clock)
        on("2026-12-20")
        checking = account("Checking", AccountType.CHECKING, 900_000_000)
    }

    private fun on(day: String) { deviceNow = Instant.parse("${day}T15:00:00Z") }
    private fun day(text: String) = LocalDate.parse(text)

    private fun input(owed: Long, id: String? = null, days: Boolean = true, name: String = "Visa") = AccountInput(
        name = name, description = name, type = AccountType.CREDIT_CARD, currency = "COP", color = "#2E7D32", initialBalanceMinor = -owed, creditLimitMinor = 5_000_000_000,
        interestRate = BigDecimal("2"), rateType = RateType.MV, cashAdvanceRate = BigDecimal("2.5"), cutoffDay = 15.takeIf { days }, paymentDay = 5.takeIf { days },
    ).let { if (id == null) it else it.copy(id = id) }

    private fun card(owed: Long, days: Boolean = true, name: String = "Visa"): String = runBlocking { ok(accounts.create(input(owed, days = days, name = name))) }

    private fun put(card: String, part: CardPart, transaction: String? = null, name: String? = null, id: String? = null): RuleResult<String> = runBlocking {
        later()
        debts.put(CardPartInput(card, part, transaction, name).let { if (id == null) it else it.copy(id = id) })
    }

    private fun bought(card: String, amount: Long, installments: Int = 1, note: String? = null): String = runBlocking {
        later()
        ok(transactions.record(purchase(card, amount, installments, note)))
    }

    private fun purchase(card: String, amount: Long, installments: Int, note: String?) =
        TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD, installments = installments, note = note)

    private fun moved(from: String, to: String, amount: Long): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = amount, sourceAccountId = from, destinationAccountId = to, paymentMethod = PaymentMethod.BANK_TRANSFER)))
    }

    private fun rows(plan: String): List<Row> = runBlocking { db.plans().occurrencesOf(PlanIds.payment(plan)).map { Row(it.dueDate, it.principalMinor!!, it.interestMinor!!, it.state) } }
    private fun payment(plan: String) = runBlocking { db.plans().payment(PlanIds.payment(plan)) }
    private fun pay(plan: String) = runBlocking { later(); ok(transactions.confirmInstallment(db.plans().occurrencesOf(PlanIds.payment(plan)).first { it.state == "pending" }.id, checking)) }
    private fun book(card: String): CardBook = runBlocking { accounts.cardBook(card)!! }
    private fun due(card: String) = book(card).payments.map { it.amountMinor }
    private fun reason(result: RuleResult<*>) = assertIs<RuleResult.Rejected>(result).violation.let { "${it.ruleId}.${it.detail}" }
    private fun sent(type: String) = Json.parseToJsonElement(outbox().last { it.type == type }.payload).jsonObject

    @Test
    fun `AC-ACC-038-01 AC-ACC-038-02 from the last payment, the same said when the card is created or later`() = runBlocking {
        val card = card(449_129_25)
        assertEquals(listOf(449_129_25L), due(card))
        val seen = assertNotNull(debts.deferrable(card))
        val part = CardPart(449_129_25, paidMinor = 50_000_00)
        val told = seen.book.changes(seen.after(ok(seen.plan(part))))
        assertEquals(listOf(PaymentChange(day("2027-01-05"), 449_129_25, 50_000_00), PaymentChange(day("2027-02-05"), 0, 50_000_00)), told)

        val plan = ok(put(card, part))
        assertEquals(List(10) { 50_000_00L }, rows(plan).map { it.amount })
        assertEquals("2027-01-05" to "2027-10-05", rows(plan).let { it.first().due to it.last().due })
        assertEquals(CardCost(449_129_25, 50_870_75, 0, 0, 500_000_00), book(card).cost)
        assertEquals(List(10) { 50_000_00L }, due(card))
        assertEquals(-449_129_25, balance(card))
        assertEquals("Visa" to true, payment(plan)!!.let { it.name to it.nameAuto })
        val payload = sent("PutInInstallments")
        assertEquals(listOf(plan, card, "44912925", "null", "null", "5000000", "null", "false", "null", "false"),
            listOf("id", "accountId", "amountMinor", "transactionId", "name", "paidMinor", "installments", "advance", "ratePercent", "monthPaid").map { payload.getValue(it).jsonPrimitive.content })

        // Paid and paid ahead as any other: the interest expected stays, and what was paid ahead is saved.
        pay(plan)
        assertEquals(-449_129_25L + 41_017_41, balance(card))
        later()
        ok(transactions.prepayInstallments(PlanIds.payment(plan), checking, 100_000_00, PrepayMode.FEWER))
        assertEquals(7, rows(plan).count { it.state == "pending" })
        assertEquals(CardCost(308_111_84, 50_870_75, 8_982_59, 17_790_50, 308_111_84 + 24_097_66), book(card).cost)
    }

    @Test
    fun `AC-ACC-038-07 paid whole in the next payment nothing is put in installments`() {
        val card = card(100_000_00)
        assertEquals("BR-ACC-040.one_payment", reason(put(card, CardPart(100_000_00, paidMinor = 300_000_00))))
        assertEquals(listOf(100_000_00L), due(card))
        assertTrue(outbox().none { it.type == "PutInInstallments" })
    }

    @Test
    fun `AC-ACC-038-08 AC-ACC-038-09 AC-ACC-038-12 several debts, no more than what has no installments, and one taken back`() = runBlocking {
        val card = card(649_129_25)
        val old = ok(put(card, CardPart(449_129_25, paidMinor = 50_000_00), name = "  Laptop "))
        val advance = ok(put(card, CardPart(100_000_00, installments = 36, advance = true)))
        assertEquals("Laptop" to false, payment(old)!!.let { it.name to it.nameAuto })
        assertEquals(listOf(154_245_16L, 54_245_16), due(card).take(2))
        assertEquals(100_000_00L to 103_696_34L, book(card).let { it.withoutInstallmentsMinor to it.cost.expectedInterestMinor })
        val commands = outbox().size
        for ((refused, part) in listOf(
            "BR-ACC-041.above_owed" to CardPart(100_000_01, installments = 4), "BR-ACC-041.installments" to CardPart(100_000_00, installments = 0),
            "BR-ACC-041.installments" to CardPart(100_000_00, installments = 61), "BR-ACC-041.installments" to CardPart(100_000_00),
            "BR-ACC-041.rate" to CardPart(100_000_00, installments = 4, ratePercent = BigDecimal("100.1")), "BR-ACC-040.only_interest" to CardPart(100_000_00, paidMinor = 2_000_00),
        )) assertEquals(refused, reason(put(card, part)))
        assertEquals("BR-ACC-041.already", reason(put(card, CardPart(100_000_00, installments = 4), id = old)))
        assertEquals("BR-ACC-041", rule(put(card, CardPart(100_000_00, installments = 4), name = " ")))
        assertEquals(commands, outbox().size)

        later()
        ok(debts.takeBack(PlanIds.payment(advance)))
        assertEquals(advance to advance, outbox().last().let { it.entityId to sent("TakeBackInstallments").getValue("id").jsonPrimitive.content })
        assertNull(payment(advance))
        assertEquals(200_000_00, book(card).withoutInstallmentsMinor)
        pay(old)
        assertEquals("BR-ACC-041.paid", reason(debts.takeBack(PlanIds.payment(old))))
        assertEquals("BR-XCT-008", rule(debts.takeBack(PlanIds.payment(advance))))
    }

    @Test
    fun `FR-ACC-038 a purchase that came back whole has nothing in installments to take back`() = runBlocking {
        val card = card(0)
        val table = bought(card, 100_000_00, note = "Table")
        val plan = ok(put(card, CardPart(100_000_00, installments = 4), table))
        later()
        ok(transactions.refund(table, 100_000_00))
        val commands = outbox().size
        assertEquals("BR-XCT-008.not_found", reason(debts.takeBack(PlanIds.payment(plan))))
        assertEquals(commands to 4, outbox().size to db.ledger().transaction(table)!!.installments)
    }

    @Test
    fun `AC-ACC-038-11 a purchase recorded in one installment, and back to one`() = runBlocking {
        on("2026-12-14")
        val card = card(449_129_25)
        ok(put(card, CardPart(449_129_25, paidMinor = 50_000_00)))
        val table = bought(card, 100_000_00, note = "Table")
        on("2026-12-20")
        assertEquals(listOf(150_000_00L, 50_000_00), due(card).take(2))
        val seen = assertNotNull(debts.deferrable(card, table))
        assertEquals(100_000_00, seen.owedMinor)
        val told = seen.book.changes(seen.after(ok(seen.plan(CardPart(100_000_00, installments = 4)))))
        assertEquals(listOf(150_000_00L to 76_262_38L, 50_000_00L to 76_262_38L), told.map { it.beforeMinor to it.afterMinor })

        val plan = ok(put(card, CardPart(100_000_00, installments = 4), table, name = "not of a purchase"))
        assertEquals(PlanIds.forTransaction(table), plan)
        assertEquals(listOf(76_262_38L, 76_262_38), due(card).take(2))
        assertEquals("Visa · Table" to true, payment(plan)!!.let { it.name to it.nameAuto })
        assertEquals(listOf(4, false, false, 100_000_00L), db.ledger().transaction(table)!!.let { listOf(it.installments, it.interestFree, it.interestInOne, it.amountMinor) })
        assertEquals(table, outbox().last().entityId)
        assertNull(debts.deferrable(card, table))
        assertEquals("BR-ACC-041.already", reason(put(card, CardPart(1_00, installments = 4), table)))

        later()
        ok(debts.takeBack(PlanIds.payment(plan)))
        assertEquals(1, db.ledger().transaction(table)!!.installments)
        assertEquals(listOf(150_000_00L, 50_000_00), due(card).take(2))
        // Free of interest, and in one with interest, it says so.
        ok(put(card, CardPart(100_000_00, installments = 2, ratePercent = BigDecimal.ZERO), table))
        assertEquals(listOf(2, true, false), db.ledger().transaction(table)!!.let { listOf(it.installments, it.interestFree, it.interestInOne) })
        ok(debts.takeBack(PlanIds.payment(plan)))
        ok(put(card, CardPart(100_000_00, installments = 1), table))
        assertEquals(listOf(1, false, true), db.ledger().transaction(table)!!.let { listOf(it.installments, it.interestFree, it.interestInOne) })
        assertEquals(listOf(102_000_00L), rows(plan).map { it.amount })
    }

    @Test
    fun `BR-ACC-041 what was bought later is the last to be paid, and only what is owed can be put in installments`() = runBlocking {
        val card = card(0)
        val first = bought(card, 100_000_00)
        val second = bought(card, 60_000_00)
        moved(checking, card, 130_000_00)
        assertNull(debts.deferrable(card, first))
        assertEquals(30_000_00L, debts.deferrable(card, second)!!.owedMinor)
        assertEquals("BR-ACC-041.above_owed", reason(put(card, CardPart(60_000_00, installments = 2), second)))
        // The whole card owes no more than that either.
        assertEquals(30_000_00L, debts.deferrable(card)!!.owedMinor)
        later()
        ok(transactions.refund(second, 10_000_00))
        assertEquals(20_000_00L, debts.deferrable(card, second)!!.owedMinor)
        for (nothing in listOf(debts.deferrable(checking), debts.deferrable("gone"), debts.deferrable(card, "gone"), debts.deferrable(card, moved(checking, card, 20_000_00)), debts.deferrable(card))) assertNull(nothing)
        assertEquals("BR-ACC-041.credit_card_only", reason(put(checking, CardPart(1_00, installments = 2))))
        ok(accounts.disable(card))
        assertEquals("BR-ACC-026.disabled", reason(put(card, CardPart(1_00, installments = 2))))
    }

    @Test
    fun `AC-ACC-038-13 a card without transactions keeps its installments until its debt changes, and they go with it`() = runBlocking {
        val card = card(449_129_25)
        val plan = ok(put(card, CardPart(449_129_25, paidMinor = 50_000_00)))
        later()
        ok(accounts.update(input(449_129_25, card, name = "Gold")))
        assertEquals(10, rows(plan).size)
        ok(accounts.update(input(300_000_00, card)))
        assertEquals(emptyList<Row>() to null, rows(plan) to payment(plan))
        val again = ok(put(card, CardPart(300_000_00, installments = 3)))
        ok(accounts.delete(card))
        assertEquals(emptyList<Row>() to null, rows(again) to payment(again))
    }

    @Test
    fun `AC-ACC-038-14 another rate`() {
        val plan = ok(put(card(800_000_00), CardPart(800_000_00, installments = 24, ratePercent = BigDecimal("1.2"))))
        assertEquals(List(23) { 38_561_65L } + 38_561_70, rows(plan).map { it.amount })
        assertEquals("1.2", sent("PutInInstallments").getValue("ratePercent").jsonPrimitive.content)
        assertEquals(0, BigDecimal("0.012").compareTo(payment(plan)!!.terms!!.monthlyRate))
    }

    @Test
    fun `AC-ACC-038-15 editing a purchase keeps its installments unless what they are made of changes`() = runBlocking {
        on("2026-10-16")
        val card = card(0)
        val table = bought(card, 100_000_00, note = "Table")
        on("2026-12-20")
        val plan = ok(put(card, CardPart(100_000_00, installments = 4, ratePercent = BigDecimal("1.2")), table))
        val put = rows(plan)
        assertEquals("2027-01-05", put.first().due)
        later()
        ok(transactions.edit(purchase(card, 100_000_00, 4, "Desk").copy(id = table)))
        assertEquals(put to "Visa · Desk", rows(plan) to payment(plan)!!.name)
        ok(transactions.edit(purchase(card, 200_000_00, 4, "Desk").copy(id = table)))
        assertEquals(200_000_00L to "2026-12-05", rows(plan).let { r -> r.sumOf { it.principal } to r.first().due })
    }

    @Test
    fun `AC-ACC-033-06 what a card already owed is charged again too`() = runBlocking {
        val card = card(900_000_00)
        ok(accounts.setCharging(card, CardCharging(PlanMethod.CONSTANT_PRINCIPAL)))
        val plan = ok(put(card, CardPart(900_000_00, paidMinor = 120_000_00)))
        assertEquals(listOf(118_000_00L, 116_000_00), rows(plan).take(2).map { it.amount })
        assertEquals(1, accounts.chargeable(card).size)
        ok(accounts.setCharging(card, CardCharging(PlanMethod.FIXED_INSTALLMENT), pendingToo = true))
        assertEquals(List(8) { 110_263_89L } + 110_263_92, rows(plan).map { it.amount })
    }

    @Test
    fun `UI-ACC-009 what a card was created owing is asked while nobody said how it is paid`() = runBlocking {
        val card = card(500_000_00)
        assertEquals(500_000_00, debts.unsaidDebt(card))
        bought(card, 80_000_00)
        assertEquals(500_000_00, debts.unsaidDebt(card))
        moved(checking, card, 120_000_00)
        assertEquals(380_000_00, debts.unsaidDebt(card))
        ok(put(card, CardPart(300_000_00, installments = 3)))
        assertEquals(0, debts.unsaidDebt(card))
        for (other in listOf(card(0, name = "Other"), checking, "gone")) assertEquals(0, debts.unsaidDebt(other))
        val paid = card(100_000_00, name = "Paid")
        bought(paid, 30_000_00)
        moved(checking, paid, 100_000_00)
        assertEquals(0, debts.unsaidDebt(paid))
    }

    @Test
    fun `BR-XCT-005 giving up the card gives up its installments, and giving up only them leaves it as it was`() = runBlocking {
        val card = card(449_129_25)
        val plan = ok(put(card, CardPart(449_129_25, paidMinor = 50_000_00)))
        pay(plan)
        val api = FakeCommandApi()
        val uploader = OutboxUploader(db, api, RecordingNotifier())
        // The checking account goes, the card is refused.
        api.willAnswer(CommandResult.Accepted, CommandResult.Rejected("BR-ACC-001", null))
        uploader.upload()
        val stopped = outbox().first()
        assertEquals(listOf("CreateAccount", "PutInInstallments", "ConfirmOccurrence"), outbox().map { it.type })
        val behind = uploader.givenUpWith(stopped.position)!!
        assertEquals(listOf("PutInInstallments", "ConfirmOccurrence"), behind.map { it.type })
        assertTrue(uploader.discard(stopped.position, behind.map { it.position }))
        assertEquals(listOf(null, null, 900_000_000L), listOf(db.ledger().account(card), payment(plan), balance(checking)))

        val other = card(0, name = "Other")
        val table = bought(other, 100_000_00)
        ok(put(other, CardPart(100_000_00, installments = 4), table))
        api.willAnswer(CommandResult.Accepted, CommandResult.Accepted, CommandResult.Rejected("BR-ACC-041", "error.br_acc_041.above_owed"))
        uploader.upload()
        assertTrue(uploader.discard(outbox().single().position))
        assertEquals(1 to null, db.ledger().transaction(table)!!.installments to payment(PlanIds.forTransaction(table)))
        assertEquals(-100_000_00, balance(other))
    }
}
