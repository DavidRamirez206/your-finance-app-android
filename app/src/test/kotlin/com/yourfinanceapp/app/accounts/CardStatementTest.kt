package com.yourfinanceapp.app.accounts

import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.core.sync.ChangeDownloader
import com.yourfinanceapp.app.core.sync.ChangePage
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.RemoteChange
import com.yourfinanceapp.app.core.sync.UploadOutcome
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.sync.GiveUpQuestion
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.Billed
import com.yourfinanceapp.rules.account.CardBilling
import com.yourfinanceapp.rules.account.CardCost
import com.yourfinanceapp.rules.account.CardPayments
import com.yourfinanceapp.rules.account.CardStatement
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Test

/** What the user says that the statement of a credit card asks for, without a connection (FR-ACC-043, BR-ACC-047): the figures are those of the server. */
class CardStatementTest : PaidCard() {
    private fun calculated() = CardStatement.calculatedMinor(book())
    private fun say(billed: Billed?, asked: Long = calculated(), id: String = card): RuleResult<String> = runBlocking { later(); accounts.sayStatement(id, billed, asked) }
    /** [amount], which is what the statement asks for: as the sheet takes it. */
    private fun asks(amount: Long) = ok(say(CardBilling.readStatement(book(), amount)!!))
    private fun kept(): CardStatement? = runBlocking { db.ledger().account(card)!!.statement }
    private fun payment() = outbox().last { it.type == "PayCard" }.entityId
    /** What the last payment of the card kept of what was said. */
    private fun said() = runBlocking { db.ledger().installmentTransactions(payment()).firstNotNullOf { it.prepaidPlan } }.lines().singleOrNull { it.endsWith("|said") }

    @Test
    fun `AC-ACC-043-17 AC-ACC-043-01 AC-ACC-043-03 the device has the new figures at once and tells the server what the user said`() = runBlocking<Unit> {
        on("2026-12-20")
        val before = all()
        asks(52_000_00)
        val sent = outbox().last()
        assertEquals("SayCardStatement" to card, sent.type to sent.entityId)
        assertEquals(
            mapOf("id" to card, "askedMinor" to "5000000", "moreInterestMinor" to "200000", "lateInterestMinor" to "0"),
            Json.parseToJsonElement(sent.payload).jsonObject.filterValues { it !is JsonNull }.mapValues { (it.value as JsonPrimitive).content },
        )
        assertEquals(CardStatement(LocalDate.parse("2027-01-05"), Billed(2_000_00)), kept())
        assertEquals(52_000_00L to CardCost(449_129_25, 73_232_94, 20_362_19, 0, 502_000_00), asked() to book().cost)
        assertEquals(before[0] to before[1], rows() to balances())
        ok(pay(30_000_00))
        assertEquals(listOf("transfer Checking 1901741", "expense Checking 1098259"), recorded())
        assertEquals(listOf(null, null, null), listOf("moreInterestMinor", "lateInterestMinor", "interestOnly").map { key -> Json.parseToJsonElement(outbox().last().payload).jsonObject[key] })
        assertEquals("$card|200000|2027-01-05:200000:0|said", said())
        assertEquals(22_000_00L to Row("2027-01-05", 41_017_41, 10_982_59, "confirmed"), asked() to rows()[2])
        assertEquals(CardStatement(LocalDate.parse("2027-01-05"), Billed(2_000_00)), kept())
        ok(pay(22_000_00))
        assertEquals(listOf("transfer Checking 2200000") to 50_000_00L, recorded() to asked())
    }

    @Test
    fun `AC-ACC-043-02 AC-ACC-043-05 AC-ACC-043-12 paying it, or a part, and back again`() = runBlocking<Unit> {
        on("2026-12-20")
        val calculated = all()
        asks(52_000_00)
        val before = all()
        assertEquals(calculated.take(2), before.take(2))
        val whole = ok(pay(52_000_00))
        assertEquals(listOf("transfer Checking 4101741", "expense Checking 1098259"), recorded())
        assertEquals("2027-02-05" to 50_000_00L, book().payments.first().let { it.date.toString() to it.amountMinor })
        ok(delete(whole))
        assertEquals(before, all())
        ok(pay(5_000_00))
        assertEquals(listOf("transfer Checking 500000") to null, recorded() to said())
        assertEquals(47_000_00, asked())
        ok(pay(20_000_00))
        assertEquals(listOf("transfer Checking 901741", "expense Checking 1098259"), recorded())
        assertEquals(27_000_00, asked())
        // Said again, with what was already paid of it.
        asks(27_500_00)
        assertEquals(Billed(2_500_00), kept()!!.billed)
        assertEquals(27_500_00, asked())
        // Back to what was calculated: the payments keep what they paid.
        ok(say(null))
        assertNull(kept())
        assertEquals(27_000_00, asked())
    }

    @Test
    fun `AC-ACC-043-04 AC-ACC-043-06 AC-ACC-043-09 more than it, only the interest and everything`() = runBlocking<Unit> {
        on("2026-12-20")
        asks(52_000_00)
        val before = all()
        val more = ok(pay(152_000_00))
        assertEquals(List(6) { 50_000_00L } + 32_209_50L, left().map { it.amount })
        ok(delete(more))
        assertEquals(before, all())
        assertEquals(460_111_84, CardPayments.everythingMinor(book()))
        val everything = ok(pay(460_111_84))
        assertEquals(listOf("transfer Checking 44912925", "expense Checking 1098259"), recorded())
        assertEquals(emptyList(), book().payments)
        ok(delete(everything))
        assertEquals(before, all())
        asks(8_982_59)
        assertEquals(Billed(0, planOf(laptop)), kept()!!.billed)
        assertEquals(listOf(8_982_59L, 50_000_00L) to 80_215_53L, book().let { b -> b.payments.take(2).map { it.amountMinor } to b.cost.expectedInterestMinor })
        val interest = ok(pay(8_982_59))
        assertEquals(listOf("expense Checking 898259"), recorded())
        assertEquals(50_000_00L to "2027-11-05", asked() to left().last().due)
        ok(delete(interest))
        assertEquals(8_982_59L to before[0], asked() to rows())
    }

    @Test
    fun `AC-ACC-043-07 AC-ACC-043-08 late interest, and what was said before it was overdue`() = runBlocking<Unit> {
        on("2027-01-20")
        asks(100_410_17)
        assertEquals(Billed(lateInterestMinor = 410_17), kept()!!.billed)
        assertEquals(71_232_94L to 500_410_17L, book().cost.let { it.expectedInterestMinor to it.totalMinor })
        val some = ok(pay(200_00))
        assertEquals(listOf("expense Checking 20000") to "$card|20000|2027-02-05:0:20000|said", recorded() to said())
        assertEquals(100_210_17, asked())
        ok(delete(some))
        assertEquals(100_410_17, asked())
        ok(say(null))
        // The statement of December, said on time and paid after its day.
        db.outbox().deleteAll()
        on("2027-01-21")
        ok(pay(100_000_00))
        on("2027-02-20")
        asks(52_000_00)
        on("2027-03-08")
        assertEquals(52_000_00L to 52_000_00L, book().payments.first().let { it.amountMinor to it.lateMinor })
        charged(52_300_00)
        assertEquals("200000" to "30000", told("moreInterestMinor") to told("lateInterestMinor"))
        assertEquals(setOf("expense Checking 30000"), recorded().filter { it.endsWith(" 30000") }.toSet())
        assertEquals(3, recorded().size)
        assertEquals(50_000_00, asked())
    }

    @Test
    fun `AC-ACC-043-10 AC-ACC-043-11 only until the next statement, and back to what was calculated`() = runBlocking<Unit> {
        on("2026-12-20")
        val calculated = all()
        asks(52_000_00)
        on("2027-01-15")
        assertEquals(52_000_00, asked())
        on("2027-01-16")
        assertEquals(100_000_00L to "2027-02-05", book().payments.first().let { it.amountMinor to it.date.toString() })
        on("2026-12-20")
        asks(50_000_00)
        assertEquals(null to calculated, kept() to all())
        // Nothing to say is nothing to say, also when nothing is asked for.
        ok(pay(50_000_00))
        ok(say(null))
        assertEquals("BR-ACC-047.nothing", reason(say(Billed(1_000_00))))
    }

    @Test
    fun `AC-ACC-043-15 AC-ACC-043-16 what cannot be said changes nothing`() = runBlocking<Unit> {
        on("2026-12-20")
        asks(52_000_00)
        val before = all() to outbox().size
        assertNull(CardBilling.readStatement(book(), 150_000_00))
        assertEquals("BR-ACC-046.not_interest", reason(say(Billed(100_000_00))))
        assertEquals("BR-ACC-046.not_interest", reason(say(Billed(lateInterestMinor = 1_00))))
        assertEquals("BR-ACC-047.changed", reason(say(Billed(2_000_00), asked = 60_000_00)))
        assertEquals("BR-ACC-047.credit_card_only", reason(say(Billed(2_000_00), 0, checking)))
        assertEquals("BR-XCT-008", rule(say(Billed(2_000_00), 0, "gone")))
        val other = ok(accounts.create(AccountInput(name = "Other", description = "", type = AccountType.CREDIT_CARD, currency = "COP", color = "#2E7D32", initialBalanceMinor = -100_000_00, creditLimitMinor = 5_000_000_00, interestRate = BigDecimal("2"), rateType = RateType.MV)))
        assertEquals("BR-ACC-047.days", reason(say(Billed(2_000_00), 100_000_00, other)))
        assertEquals(before.first to before.second + 1, all() to outbox().size)
        for (reason in listOf("days", "nothing", "changed")) assertTrue(UserMessages.hasOwnText("BR-ACC-047", reason), reason)
    }

    @Test
    fun `AC-ACC-043-13 interest of what has no installments`() = runBlocking<Unit> {
        on("2026-12-20")
        val other = card("Other")
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 100_000_00, accountId = other, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD, occurredOn = LocalDate.parse("2026-12-14"))))
        card = other
        asks(102_000_00)
        assertEquals(CardCost(100_000_00, 0, 0, 0, 102_000_00), book().cost)
        ok(pay(1_000_00))
        assertEquals(listOf("expense Checking 100000") to 101_000_00L, recorded() to asked())
        assertEquals(-100_000_00, balance(other))
        ok(pay(101_000_00))
        assertEquals(listOf("transfer Checking 10000000", "expense Checking 100000") to emptyList(), recorded() to book().payments)
    }

    @Test
    fun `BR-ACC-047 it stays when the card is edited, and an account that is no longer a card has none`() = runBlocking<Unit> {
        on("2026-12-20")
        asks(52_000_00)
        val visa = AccountInput(id = card, name = "Visa gold", description = "", type = AccountType.CREDIT_CARD, currency = "COP", color = "#2E7D32", creditLimitMinor = 5_000_000_00,
            interestRate = BigDecimal("2"), rateType = RateType.MV, cashAdvanceRate = BigDecimal("2.5"), cutoffDay = 15, paymentDay = 5)
        // How it follows a new rate is told from what the statement asks for.
        assertEquals(52_000_00L to 52_000_00L, accounts.following(visa.copy(interestRate = BigDecimal("1.5")))!!.changes.first().let { it.beforeMinor to it.afterMinor })
        later(); ok(accounts.update(visa))
        assertEquals(52_000_00, asked())
        // With another payment day it is another statement.
        later(); ok(accounts.update(visa.copy(paymentDay = 8)))
        assertEquals(50_000_00, asked())
        val other = AccountInput(name = "Other", description = "", type = AccountType.CREDIT_CARD, currency = "COP", color = "#2E7D32", initialBalanceMinor = -100_000_00, creditLimitMinor = 5_000_000_00, interestRate = BigDecimal("2"), rateType = RateType.MV, cutoffDay = 15, paymentDay = 5)
        later(); ok(accounts.create(other))
        ok(say(Billed(2_000_00), 100_000_00, other.id))
        assertEquals(102_000_00, accounts.cardBook(other.id)!!.payments.first().amountMinor)
        later(); ok(accounts.update(AccountInput(id = other.id, name = "Other", description = "", type = AccountType.CASH, currency = "COP", color = "#2E7D32")))
        assertNull(db.ledger().account(other.id)!!.statement)
    }

    @Test
    fun `BR-ACC-047 what was said on another device is downloaded, and without it nothing is said`() = runBlocking<Unit> {
        fun page(version: Long, more: String) = ChangePage(listOf(RemoteChange("account", version, Json.parseToJsonElement(
            """{"id":"a-1","name":"Other","description":"","type":"credit_card","currency":"COP","color":"#2E7D32","initial_balance_minor":0,"balance_minor":0,"last_sequence":0,
            "excluded_from_statistics":false,"min_alert_enabled":false,"max_alert_enabled":false,"credit_limit_minor":100,"interest_rate":"2","rate_type":"mv"$more}""",
        ).jsonObject)), emptyList(), version, false)
        var page = page(3, ""","statement_on":"2027-01-05","statement_more_minor":-50000,"statement_late_minor":0,"statement_only":"all" """)
        val downloader = ChangeDownloader(db) { since -> page.takeIf { since < it.cursor } ?: ChangePage(emptyList(), emptyList(), since, false) }
        assertTrue(downloader.download())
        assertEquals(CardStatement(LocalDate.parse("2027-01-05"), Billed(-500_00, "all")), db.ledger().account("a-1")!!.statement)
        page = page(6, ""","statement_on":null,"statement_more_minor":null,"statement_late_minor":null,"statement_only":null""")
        assertTrue(downloader.download())
        assertNull(db.ledger().account("a-1")!!.statement)
    }

    @Test
    fun `DEC-286 the payments of what was said go with it when the server refuses it`() = runBlocking<Unit> {
        on("2026-12-20")
        assertEquals(UploadOutcome.DONE, uploader.upload())
        asks(52_000_00)
        ok(pay(5_000_00))
        val lunch = bought(10_000_00)
        api.willAnswer(CommandResult.Rejected("BR-ACC-047", "error.br_acc_047.changed"))
        assertEquals(UploadOutcome.BLOCKED, uploader.upload())
        val refused = outbox().first()
        assertEquals(R.string.msg_c_card_pay_changed, UserMessages.uploadReason(refused.failureRuleId, refused.failureMessageKey, failed = true))
        val question = GiveUpQuestion(db, uploader) { it }
        assertEquals("Visa", question.describe(refused).name)
        question.ask(refused.position)
        assertEquals(listOf("PayCard"), question.asked.value!!.dependents.map { it.type })
        assertTrue(question.accept())
        assertEquals(lunch, outbox().single().entityId)
        assertTrue(db.sync().get()!!.resyncNeeded)
        assertEquals(1_000_000_00L to -459_129_25L, balances())
        // What was paid after saying it again does not need the first one.
        db.outbox().deleteAll()
        asks(51_000_00)
        asks(52_000_00)
        ok(pay(5_000_00))
        api.willAnswer(CommandResult.Rejected("BR-ACC-047", "error.br_acc_047.changed"))
        assertEquals(UploadOutcome.BLOCKED, uploader.upload())
        assertEquals(emptyList(), uploader.givenUpWith(outbox().first().position))
        assertEquals(listOf("SayCardStatement", "SayCardStatement", "PayCard"), outbox().map { it.type })
    }

    @Test
    fun `AC-ACC-043-14 the bank asked for another amount in the end`() = runBlocking<Unit> {
        on("2026-12-20")
        asks(52_000_00)
        val before = all()
        for ((amount, more, interest) in listOf(Triple(52_500_00L, "250000", 11_482_59L), Triple(50_000_00L, "0", 8_982_59L))) {
            val payment = charged(amount)
            assertEquals(more to listOf("transfer Checking 4101741", "expense Checking $interest"), told("moreInterestMinor") to recorded())
            assertEquals(50_000_00L to "$card|200000|2027-01-05:200000:0|said", asked() to said())
            ok(delete(payment))
            assertEquals(before, all())
        }
    }
}
