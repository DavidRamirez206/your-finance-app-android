package com.yourfinanceapp.app.accounts

import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.OutboxUploader
import com.yourfinanceapp.app.support.FakeCommandApi
import com.yourfinanceapp.app.support.RecordingNotifier
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** What comes back to a credit card of one of its purchases, on the device and offline (FR-TRX-031, BR-TRX-031, DEC-307). */
class CardRefundsTest : PaidCard() {
    private lateinit var phone: String
    private var advance: String? = null

    /** A card with a purchase of 600,000.00 in 6, of which 407,866.71 are left, and with a cash advance of 400,000.00 in 36 when it is asked for, 2 of each one paid. */
    private fun another(withAdvance: Boolean) {
        on("2026-10-10")
        checking = account("Payroll", AccountType.CHECKING, 1_000_000_00)
        card = card("Master")
        phone = bought(600_000_00, 6)
        if (withAdvance) advance = moved(card, account("Savings", AccountType.SAVINGS), 400_000_00, 36)
        for (day in listOf("2026-11-05", "2026-12-05")) { on(day); listOfNotNull(phone, advance).forEach(::installment) }
        on("2026-12-14")
    }

    private fun refund(purchase: String, amount: Long): String = runBlocking { later(); ok(transactions.refund(purchase, amount)) }
    /** The next two payments before and after [amount] of [purchase] comes back, as they are shown. */
    private fun shown(purchase: String, amount: Long) = runBlocking {
        transactions.refunding(purchase)!!.let { it.book.changes(ok(it.back(amount)).after) }.map { it.beforeMinor to it.afterMinor }
    }
    private fun kept(id: String) = runBlocking { db.ledger().transaction(id)!!.prepaidPlan }

    @Test
    fun `AC-TRX-031-10 what is left over lowers the others, and it is all given back`() {
        another(withAdvance = true)
        on("2026-12-20")
        val before = listOf(rows(phone), rows(advance!!), book().payments)
        val told = shown(phone, 600_000_00)
        assertEquals(List(2) { 124_096_12L to 8_525_47L }, told)
        val back = refund(phone, 600_000_00)
        assertEquals(emptyList(), left(phone))
        assertEquals(List(33) { 8_525_47L } + 8_525_41L, left(advance!!).map { it.amount })
        assertEquals(-193_730_93L, balance(card))
        assertEquals(told.map { it.second }, book().payments.take(2).map { it.amountMinor })
        ok(delete(back))
        assertEquals(before, listOf(rows(phone), rows(advance!!), book().payments))
    }

    @Test
    fun `AC-TRX-031-11 of a purchase already paid`() {
        val shoes = bought(100_000_00)
        moved(checking, card, 100_000_00)
        val before = all()
        val first = refund(shoes, 60_000_00)
        val second = refund(shoes, 40_000_00)
        assertEquals(List(9) { 38_867_35L } + 38_867_33L, left().map { it.amount })
        for (id in listOf(second, first)) ok(delete(id))
        assertEquals(before, all())
    }

    @Test
    fun `AC-TRX-031-12 with nothing else owed it stays in favor of the user`() {
        another(withAdvance = false)
        val back = refund(phone, 600_000_00)
        assertEquals(Triple(emptyList<Row>(), 192_133_29L, 192_133_29L), Triple(left(phone), balance(card), book().inFavorMinor))
        // What the apps from before read of it.
        assertEquals(1, kept(back)!!.lines().size)
        ok(delete(back))
        assertEquals(4, left(phone).size)
    }

    @Test
    fun `AC-TRX-031-13 what has no installments goes before what is free of interest`() {
        another(withAdvance = false)
        val table = bought(400_000_00, 4, free = true)
        val lamp = bought(100_000_00)
        on("2026-12-20")
        assertEquals(listOf(307_115_49L to 76_966_68L, 207_115_49L to 76_966_68L), shown(phone, 600_000_00))
        val back = refund(phone, 600_000_00)
        assertEquals(List(3) { 76_966_68L } + 76_966_67L, left(table).map { it.amount })
        assertEquals("$card|10000000|", kept(back)!!.lines().last())
        assertEquals(76_966_68L, asked())
        // The lamp was already paid with it, so what comes back of the lamp lowers the table.
        refund(lamp, 100_000_00)
        assertEquals(List(3) { 51_966_68L } + 51_966_67L, left(table).map { it.amount })
    }

    @Test
    fun `AC-ACC-037-06 the next payments with a refund, which only a credit card has`() {
        assertEquals(List(2) { 50_000_00L to 38_867_35L }, shown(laptop, 100_000_00))
        val lunch = runBlocking { later(); ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 10_000_00, accountId = checking, categoryId = restaurant, paymentMethod = PaymentMethod.CASH))) }
        assertNull(runBlocking { transactions.refunding(lunch) })
        assertNull(runBlocking { transactions.refunding("nothing") })
    }

    @Test
    fun `BR-TRX-031 a debt that is not downloaded yet is not lowered, and nothing is recorded`() {
        another(withAdvance = true)
        // The server has not said yet how the cash advance is charged.
        runBlocking { db.plans().upsertPayment(db.plans().payment(planOf(advance!!))!!.copy(planRate = null, planMethod = null)) }
        val before = listOf(rows(phone), rows(advance!!), balances(), outbox().size)
        assertEquals("BR-ACC-029.not_downloaded", reason(runBlocking { later(); transactions.refund(phone, 600_000_00) }))
        assertEquals("BR-ACC-029.not_downloaded", reason(runBlocking { transactions.refunding(phone)!!.back(600_000_00) }))
        assertEquals(before, listOf(rows(phone), rows(advance!!), balances(), outbox().size))
        refund(phone, 400_000_00)
        assertEquals(1, runBlocking { transactions.refunding(phone)!!.back(1) as RuleResult.Ok }.value.charges.size)
    }

    @Test
    fun `BR-XCT-005 giving up a refused refund gives back every debt it lowered`() = runBlocking {
        another(withAdvance = true)
        val before = listOf(rows(phone), rows(advance!!), balances())
        val back = refund(phone, 600_000_00)
        val api = FakeCommandApi().apply { willAnswer(*Array(outbox().size - 1) { CommandResult.Accepted }, CommandResult.Rejected("BR-TRX-031", "error.br_trx_031.above")) }
        val uploader = OutboxUploader(db, api, RecordingNotifier())
        uploader.upload()
        assertTrue(uploader.discard(outbox().single().position))
        assertNull(db.ledger().transaction(back))
        assertEquals(before, listOf(rows(phone), rows(advance!!), balances()))
    }
}
