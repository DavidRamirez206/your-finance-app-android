package com.yourfinanceapp.app.accounts

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.accounts.domain.CardPartInput
import com.yourfinanceapp.app.core.sync.ChangeDownloader
import com.yourfinanceapp.app.core.sync.ChangePage
import com.yourfinanceapp.app.core.sync.RemoteChange
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.account.CardBook
import com.yourfinanceapp.rules.account.CardPart
import com.yourfinanceapp.rules.account.CardPayment
import com.yourfinanceapp.rules.account.InstallmentsChange
import com.yourfinanceapp.rules.account.TermChange
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Test

/** What a credit card asks for on each of its dates, from what the device has around its last cuts (BR-ACC-034, BR-ACC-038, DEC-305). */
class CardDatesTest : PaidCard() {
    private fun day(text: String) = LocalDate.parse(text)
    private fun asks(date: String, amount: Long, late: Long = 0) = CardPayment(day(date), amount, lateMinor = late)
    /** The next [count] payments. */
    private fun next(count: Int = 2, book: CardBook = book()) = book.payments.take(count)
    private fun refund(expense: String, amount: Long): String = runBlocking { later(); ok(transactions.refund(expense, amount)) }
    private fun input(owed: Long, cutoffDay: Int? = 15, paymentDay: Int? = 5, id: String? = null, name: String = "Other") = AccountInput(
        name = name, description = name, type = AccountType.CREDIT_CARD, currency = "COP", color = "#2E7D32", initialBalanceMinor = -owed, creditLimitMinor = 5_000_000_00,
        interestRate = BigDecimal("2"), rateType = RateType.MV, cashAdvanceRate = BigDecimal("2.5"), cutoffDay = cutoffDay, paymentDay = paymentDay,
    ).let { if (id == null) it else it.copy(id = id) }
    private fun put(part: CardPart, purchase: String? = null): String = runBlocking { later(); ok(cardDebts.put(CardPartInput(card, part, purchase))) }
    private fun since(id: String = card) = runBlocking { db.ledger().account(id)!!.cycleSince }

    @Test
    fun `AC-ACC-035-12 in favor, and something bought after the cut`() {
        moved(checking, card, 100_000_00)
        on("2026-12-20")
        assertEquals(listOf(asks("2027-03-05", 50_000_00)), next(1))
        bought(80_000_00)
        assertEquals(listOf(asks("2027-02-05", 80_000_00), asks("2027-03-05", 50_000_00)), next())
    }

    @Test
    fun `AC-ACC-035-13 paid with a transfer`() {
        on("2026-12-28")
        moved(checking, card, 50_000_00)
        on("2027-01-20")
        assertEquals(listOf(asks("2027-02-05", 50_000_00), asks("2027-03-05", 50_000_00)), next())
        bought(80_000_00)
        assertEquals(listOf(asks("2027-02-05", 50_000_00), asks("2027-03-05", 130_000_00)), next())
    }

    @Test
    fun `AC-ACC-035-14 overdue without installments`() {
        bought(100_000_00)
        on("2027-01-10")
        bought(30_000_00)
        on("2027-01-20")
        assertEquals(listOf(asks("2027-02-05", 230_000_00, late = 150_000_00)), next(1))
        moved(checking, card, 160_000_00)
        assertEquals(listOf(asks("2027-02-05", 70_000_00)), next(1))
    }

    @Test
    fun `AC-ACC-035-15 a new card that already owed something`() {
        on("2026-12-20")
        card = runBlocking { ok(accounts.create(input(300_000_00, 25, 10))) }
        assertEquals("2026-12-20", since())
        assertEquals(listOf(asks("2027-01-10", 300_000_00)), next())
        on("2027-01-12")
        assertEquals(300_000_00, next().single().lateMinor)
        // What it owed at first is what it owes today when it is said again; its name says nothing of its days.
        runBlocking { later(); ok(accounts.update(input(300_000_00, 25, 10, id = card, name = "Renamed"))) }
        assertEquals("2026-12-20", since())
        runBlocking { later(); ok(accounts.update(input(200_000_00, 25, 10, id = card))) }
        assertEquals("2027-01-12" to listOf(asks("2027-02-10", 200_000_00)), since() to next())
        // Without its days it has no such day, nor has any other account.
        runBlocking { later(); ok(accounts.update(input(200_000_00, null, null, id = card))) }
        assertEquals(null to null, since() to since(checking))
    }

    @Test
    fun `AC-ACC-035-16 what came back`() {
        val table = bought(100_000_00)
        on("2026-12-18")
        val chair = bought(60_000_00)
        on("2026-12-20")
        refund(table, 40_000_00)
        refund(chair, 10_000_00)
        assertEquals(listOf(asks("2027-01-05", 110_000_00), asks("2027-02-05", 100_000_00)), next())
    }

    @Test
    fun `AC-ACC-038-16 AC-ACC-038-11 what is seen before putting something in installments, or taking it back, is what stays`() {
        val table = bought(100_000_00)
        on("2026-12-18")
        val chair = bought(80_000_00)
        on("2026-12-20")
        refund(table, 40_000_00)
        val start = next(12)
        assertEquals(listOf(asks("2027-01-05", 110_000_00), asks("2027-02-05", 130_000_00)), start.take(2))
        fun after(part: CardPart, purchase: String?) = runBlocking { assertNotNull(cardDebts.deferrable(card, purchase)).let { it.after(ok(it.plan(part))).payments.take(12) } }
        fun check(part: CardPart, purchase: String?, vararg first: Long) {
            on("2026-12-20")
            val seen = after(part, purchase)
            assertEquals(first.toList(), seen.take(first.size).map { it.amountMinor })
            val plan = put(part, purchase)
            assertEquals(seen, next(12))
            // Another day of the same statement, without installments again.
            on("2026-12-22")
            val back = runBlocking { assertNotNull(cardDebts.changeable(PlanIds.payment(plan))).let { seen -> ok(seen.change(InstallmentsChange(1, interest = false))).let { it.none to seen.after(it).payments.take(12) } } }
            runBlocking { later(); ok(cardDebts.takeBack(PlanIds.payment(plan))) }
            assertEquals(start, next(12))
            // In one without interest it ends without installments too, unless the closed statement already has one of them.
            assertEquals(purchase == chair, back.first)
            if (back.first) assertEquals(start, back.second)
        }
        val free = BigDecimal.ZERO
        check(CardPart(60_000_00, installments = 3, ratePercent = free), table, 70_000_00, 150_000_00, 70_000_00)
        check(CardPart(80_000_00, installments = 4, ratePercent = free), chair, 110_000_00, 70_000_00)
        // Any other part of it is taken from the oldest that was charged, the table, and what came back covers the first payment.
        check(CardPart(100_000_00, installments = 4, ratePercent = free), null, 35_000_00, 155_000_00)
        // And all of it in a new term.
        on("2026-12-23")
        val term = TermChange(5, ratePercent = free)
        val whole = runBlocking { assertNotNull(cardDebts.whole(card)).let { it.after(ok(it.term(term))).payments.take(12) } }
        runBlocking { later(); ok(cardDebts.putInNewTerm(card, term, "00000000-0000-4000-8000-000000000001")) }
        assertEquals(whole, next(12))
    }

    @Test
    fun `AC-ACC-038-17 a new card, used the same month`() {
        on("2026-12-20")
        card = runBlocking { ok(accounts.create(input(500_000_00))) }
        put(CardPart(500_000_00, installments = 10, ratePercent = BigDecimal.ZERO))
        on("2026-12-21")
        bought(80_000_00)
        assertEquals(listOf(asks("2027-01-05", 50_000_00), asks("2027-02-05", 130_000_00)), next())
        on("2026-12-28")
        moved(checking, card, 50_000_00)
        assertEquals(listOf(asks("2027-02-05", 130_000_00), asks("2027-03-05", 50_000_00)), next())
    }

    @Test
    fun `AC-ACC-041-14 bought in one installment before the change`() {
        on("2026-12-20")
        runBlocking {
            later()
            ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 100_000_00, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD, occurredOn = day("2026-11-20"))))
        }
        assertEquals("2026-10-10", since())
        val changed = input(0, 25, 10, id = card, name = "Visa")
        // The sheet that says what follows the change says nothing late either.
        assertEquals(listOf(0L, 0L), runBlocking { later(); assertNotNull(accounts.following(changed)).changes.map { it.beforeMinor - it.afterMinor } })
        runBlocking { ok(accounts.update(changed)) }
        assertEquals("2026-12-20", since())
        assertEquals(150_000_00L to 0L, next(1).single().let { it.amountMinor to it.lateMinor })
        assertEquals("2027-01-05", left().first().due)
    }

    @Test
    fun `AC-ACC-042-41 less than what is overdue without installments`() {
        bought(100_000_00)
        on("2027-01-20")
        assertEquals(listOf(asks("2027-02-05", 200_000_00, late = 150_000_00)), next(1))
        ok(pay(120_000_00))
        assertEquals("confirmed" to "2027-02-05", rows()[2].state to left().first().due)
        assertEquals(listOf(asks("2027-02-05", 80_000_00, late = 30_000_00)), next(1))
    }

    @Test
    fun `AC-ACC-042-42 what is missing of something overdue`() {
        on("2027-01-20")
        val before = all()
        val first = ok(pay(30_000_00))
        fun kept(id: String) = runBlocking { db.ledger().transaction(id)!!.prepaidPlan }
        assertEquals("$card|2000000|2027-01-05:2000000:0|unpaid", kept(first))
        assertEquals("confirmed", rows()[2].state)
        assertEquals(listOf(asks("2027-02-05", 70_000_00, late = 20_000_00)), next(1))
        val transfer = moved(checking, card, 5_000_00)
        assertEquals(listOf(asks("2027-02-05", 65_000_00, late = 15_000_00)), next(1))
        // Once another statement closes, what is missing keeps its date.
        on("2027-02-20")
        assertEquals(listOf(asks("2027-03-05", 115_000_00, late = 65_000_00)), next(1))
        on("2027-01-21")
        ok(delete(transfer))
        ok(delete(first))
        on("2027-01-20")
        assertEquals(before, all())
    }

    @Test
    fun `BR-ACC-034 BR-ACC-038 the day is that of the user, and the money that of the card`() {
        // Bogota is 5 hours behind: before midnight of the day of the cut, and after it.
        deviceNow = Instant.parse("2026-12-16T04:50:00Z"); bought(10_000_00)
        deviceNow = Instant.parse("2026-12-16T05:00:00Z"); bought(1_000_00)
        on("2026-12-20")
        assertEquals(listOf(60_000_00L, 51_000_00), next().map { it.amountMinor })
        val dollars = account("Dollars", AccountType.SAVINGS, 100_00, currency = "USD")
        runBlocking {
            later()
            ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 10_00, sourceAccountId = dollars, destinationAccountId = card, destinationAmountMinor = 40_000_00, paymentMethod = PaymentMethod.BANK_TRANSFER)))
        }
        assertEquals(listOf(20_000_00L, 51_000_00), next().map { it.amountMinor })
    }

    @Test
    fun `BR-TRX-031 what came back beyond the installments is money of the card`() {
        on("2026-12-20")
        refund(laptop, 528_767_06)
        assertEquals(emptyList<Row>() to 79_637_81L, left() to balance(card))
        bought(100_000_00)
        assertEquals(listOf(asks("2027-02-05", 20_362_19)), next())
    }

    @Test
    fun `BR-ACC-038 what the server has of the days and of each plan is downloaded`() = runBlocking {
        val account = """{"id":"acc-1","name":"Visa 2","type":"credit_card","currency":"COP","color":"#2E7D32","initial_balance_minor":0,"balance_minor":-9000000,"interest_rate":"2","rate_type":"mv","cutoff_day":15,"payment_day":5,"cycle_since":"2026-10-10"}"""
        val plan = """{"id":"pp-1","type":"expense","name":"Visa 2","account_id":"acc-1","amount_minor":3000000,"currency":"COP","payment_method":"bank_transfer","payment_date":"2027-01-05","installment_plan_id":"plan-1",
            "plan_rate":"0","plan_method":"fixed_installment","plan_start_on":"2026-12-20","plan_principal_minor":9000000}"""
        fun page(version: Long, vararg rows: Pair<String, String>) = ChangePage(rows.map { (table, row) -> RemoteChange(table, version, Json.parseToJsonElement(row).jsonObject) }, emptyList(), version, false)
        ChangeDownloader(db) { since -> if (since < 900) page(900, "account" to account, "planned_payment" to plan) else ChangePage(emptyList(), emptyList(), since, false) }.download()
        assertEquals("2026-10-10", since("acc-1"))
        assertEquals("2026-12-20" to 9_000_000L, db.plans().payment("pp-1")!!.let { it.planStartOn to it.planPrincipalMinor })
        // What was put in installments the same day on this device says the same.
        bought(100_00)
        val part = put(CardPart(100_00, installments = 3, ratePercent = BigDecimal.ZERO))
        assertEquals("2026-12-14" to 100_00L, db.plans().payment(PlanIds.payment(part))!!.let { it.planStartOn to it.planPrincipalMinor })
        assertEquals("2026-10-10" to 528_767_06L, db.plans().payment(planOf(laptop))!!.let { it.planStartOn to it.planPrincipalMinor })
        // Before they are downloaded, a purchase in installments has all of it in them and another part of the debt is not told apart.
        db.plans().upsertPayment(db.plans().payment(planOf(laptop))!!.copy(planStartOn = null, planPrincipalMinor = null))
        assertEquals(50_000_00L + 33_33, next(1).single().amountMinor)
        assertNull(since(checking))
    }
}
