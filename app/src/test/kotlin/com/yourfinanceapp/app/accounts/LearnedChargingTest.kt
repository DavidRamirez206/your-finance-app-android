package com.yourfinanceapp.app.accounts

import com.yourfinanceapp.app.transactions.domain.CardPaymentInput
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.Billed
import com.yourfinanceapp.rules.account.CardCharging
import com.yourfinanceapp.rules.account.CardCost
import com.yourfinanceapp.rules.account.CardPay
import com.yourfinanceapp.rules.account.ChargingWay
import com.yourfinanceapp.rules.account.ShownCharging
import com.yourfinanceapp.rules.interest.PlanMethod
import com.yourfinanceapp.rules.ledger.AccountType
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** How the bank of a credit card charges, seen in what it asks for, without a connection (FR-ACC-044, BR-ACC-048): the figures are those of the specification. */
class LearnedChargingTest : PaidCard() {
    private fun stored() = runBlocking { db.ledger().account(card)!! }
    private fun shown(amount: Long): ShownCharging? = runBlocking { ShownCharging.of(amount, book(), stored().charging, accounts.chargeable(card)) }

    /** The user pays [amount] and accepts what it shows: as the sheet does. */
    private fun accept(amount: Long, from: String = checking): RuleResult<String> = shown(amount)!!.let { way ->
        runBlocking { later(); accounts.learnCharging(card, way.charging) { transactions.payCard(CardPaymentInput(card, from, CardPay(amount, billed = way.billed(amount)), way.askedMinor)) } }
    }
    /** The user says that the statement asks for [amount] and accepts what it shows: as the sheet does. */
    private fun say(amount: Long): RuleResult<String> = shown(amount)!!.let { way ->
        val billed = way.billed(amount)
        runBlocking { later(); accounts.learnCharging(card, way.charging) { if (billed == null) RuleResult.ok(card) else accounts.sayStatement(card, billed, way.askedMinor) } }
    }
    private fun sentSince(waiting: Int) = outbox().drop(waiting).map { it.type }

    @Test
    fun `AC-ACC-044-01 AC-ACC-044-14 the installments go down from then on, and it is told before the payment`() {
        on("2026-12-20")
        val waiting = outbox().size
        assertEquals(ChargingWay.DOWN, shown(53_895_52)!!.way)
        ok(accept(53_895_52))
        assertEquals(listOf("transfer Checking 4491293", "expense Checking 898259"), recorded())
        assertEquals(listOf("SetCardCharging", "PayCard"), sentSince(waiting))
        assertEquals(listOf("5389552", "5389552", null), listOf("amountMinor", "askedMinor", "moreInterestMinor").map { name -> runCatching { told(name) }.getOrNull() })
        assertEquals(Triple(9, 52_997_26L, 45_811_14L), left().let { Triple(it.size, it.first().amount, it.last().amount) })
        assertEquals(PlanMethod.CONSTANT_PRINCIPAL, stored().charging.method)
        assertEquals(listOf(112_000_00L, 110_000_00L), left(bought(600_000_00, 6)).take(2).map { it.amount })
        assertNull(shown(50_000_00), "the statement of January is paid")
    }

    @Test
    fun `AC-ACC-044-02 only this time, nothing else changes`() {
        on("2026-12-20")
        val waiting = outbox().size
        charged(53_895_52)
        assertEquals(listOf("transfer Checking 4101741", "expense Checking 1287811"), recorded())
        assertEquals(50_000_00L to CardCharging(), asked() to stored().charging)
        assertEquals(listOf("PayCard"), sentSince(waiting))
    }

    @Test
    fun `AC-ACC-044-03 the first payment of a purchase has no interest`() {
        on("2026-12-10")
        val phone = bought(600_000_00, 6)
        on("2026-12-20")
        assertEquals(157_115_49, asked())
        assertEquals(ChargingWay.FIRST_FREE, shown(145_115_49)!!.way)
        ok(accept(145_115_49))
        assertEquals(listOf("transfer Checking 13613290", "expense Checking 898259"), recorded())
        assertEquals(listOf(169_115_49L, 157_115_49L), book().payments.take(2).map { it.amountMinor })
        assertEquals(Row("2027-01-05", 95_115_49, 0, "confirmed"), rows(phone).first())
        assertEquals(CardCharging(firstInterestFree = true), stored().charging)
        // What it was shown was already paid once: the first payment of the laptop stays as it was.
        assertEquals(List(9) { 50_000_00L }, left().map { it.amount })
    }

    @Test
    fun `AC-ACC-044-04 AC-ACC-044-05 in what the statement asks for, and what is seen before is what stays`() {
        on("2026-12-20")
        val before = balances()
        val waiting = outbox().size
        val seen = shown(53_895_52)!!
        ok(say(53_895_52))
        assertEquals(seen.book, book())
        assertEquals(CardCost(449_129_25, 69_766_41, 20_362_19, 0, 498_533_47), book().cost)
        assertEquals(listOf(53_895_52L, 52_997_26L), book().payments.take(2).map { it.amountMinor })
        assertEquals(Triple(before, null, listOf("SetCardCharging")), Triple(balances(), stored().statement, sentSince(waiting)))
        // Back to the same every month, with 4.48 more that the bank asked for only this time.
        ok(say(50_004_48))
        assertEquals(listOf("SetCardCharging", "SetCardCharging", "SayCardStatement"), sentSince(waiting))
        assertEquals(Billed(4_48) to listOf(50_004_48L, 50_000_00L), stored().statement!!.billed to book().payments.take(2).map { it.amountMinor })
        ok(pay(50_004_48))
        assertEquals(listOf("transfer Checking 4101741", "expense Checking 898707"), recorded())
    }

    @Test
    fun `AC-ACC-044-05 what it still differs in is interest of that payment`() {
        on("2026-12-20")
        ok(accept(53_900_00))
        assertEquals(listOf("transfer Checking 4491293", "expense Checking 898707"), recorded())
        assertEquals(52_997_26, asked())
    }

    @Test
    fun `AC-ACC-044-08 several debts`() {
        val advance = advance()
        on("2026-12-20")
        ok(accept(59_173_30))
        assertEquals(listOf("transfer Checking 4769071", "expense Checking 1148259"), recorded())
        assertEquals(58_205_60L to 5_208_34L, asked() to left(advance).first().amount)
    }

    @Test
    fun `AC-ACC-044-10 a card that nobody said how it charges is no longer asked for it`() {
        val card = card("Old")
        val first = this.card
        this.card = card
        // As in a version of the app from before anybody could say it.
        runBlocking { ok(accounts.setCharging(card, CardCharging(PlanMethod.CONSTANT_PRINCIPAL))) }
        on("2026-12-14")
        val phone = bought(600_000_00, 6)
        runBlocking { db.ledger().updateAccount(stored().copy(installmentMethod = null)) }
        on("2026-12-20")
        assertEquals(112_000_00L to CardCharging(), asked() to stored().charging)
        ok(accept(107_115_49))
        assertEquals(List(4) { 107_115_49L } + 107_115_46L, left(phone).map { it.amount })
        assertEquals(PlanMethod.FIXED_INSTALLMENT, stored().charging.method)
        this.card = first
        assertEquals(CardCharging() to 50_000_00L, stored().charging to asked())
    }

    @Test
    fun `AC-ACC-044-11 nothing is left of what was said of the statement`() {
        on("2026-12-20")
        runBlocking { later(); ok(accounts.sayStatement(card, Billed(2_000_00), 50_000_00)) }
        assertEquals(52_000_00, asked())
        val waiting = outbox().size
        ok(accept(53_895_52))
        assertEquals(listOf("SetCardCharging", "SayCardStatement", "PayCard"), sentSince(waiting))
        assertEquals(listOf("transfer Checking 4491293", "expense Checking 898259"), recorded())
        assertEquals(null to 52_997_26L, stored().statement to asked())
    }

    @Test
    fun `AC-ACC-044-12 without the payment the card still charges so`() {
        on("2026-12-20")
        val seen = shown(53_895_52)!!
        val payment = ok(accept(53_895_52))
        ok(delete(payment))
        assertEquals(seen.book, book())
        assertEquals(1_000_000_00L to -449_129_25L, balances())
    }

    @Test
    fun `AC-ACC-044-13 when the payment is refused nothing changes`() {
        val poor = account("Poor", AccountType.SAVINGS, 10_000_00)
        on("2026-12-20")
        val before = all()
        val waiting = outbox().size
        assertEquals("BR-ACC-004", rule(accept(53_895_52, from = poor)))
        assertEquals(before to CardCharging(), all() to stored().charging)
        assertEquals(waiting, outbox().size)
        // Neither when the card can no longer say it.
        runBlocking { db.ledger().updateAccount(stored().copy(disabled = true)) }
        assertEquals("BR-ACC-026.disabled", reason(runBlocking { accounts.learnCharging(card, CardCharging(PlanMethod.CONSTANT_PRINCIPAL)) { error("not reached") } }))
    }
}
