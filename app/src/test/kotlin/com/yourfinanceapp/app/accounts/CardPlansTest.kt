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
import com.yourfinanceapp.rules.account.CardCharging
import com.yourfinanceapp.rules.account.CardPart
import com.yourfinanceapp.rules.account.InstallmentsChange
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

/** Other installments for what a credit card has in them, without a connection (FR-ACC-039, BR-ACC-042, DEC-298): the figures are those of the specification and of the server. */
class CardPlansTest : DatabaseTest() {
    private data class Row(val due: String, val principal: Long, val interest: Long, val state: String) { val amount get() = principal + interest }

    private lateinit var debts: CardDebtUseCases
    private lateinit var checking: String

    @Before
    fun start() {
        runBlocking { db.ledger().upsertCategory(CategoryEntity("cat-interest", null, "expense", null, "financial_expenses_loans_interest", "must", "cat_finance_loan_interest")) }
        debts = CardDebtUseCases(db, Outbox(db.outbox()), clock)
        on("2026-09-01")
        checking = account("Checking", AccountType.CHECKING, 900_000_000)
    }

    private fun on(day: String) { deviceNow = Instant.parse("${day}T15:00:00Z") }
    private fun day(text: String) = LocalDate.parse(text)

    private fun card(owed: Long = 0, days: Boolean = true, charging: CardCharging = CardCharging()): String = runBlocking {
        later()
        ok(accounts.create(AccountInput(name = "Visa", description = "Visa", type = AccountType.CREDIT_CARD, currency = "COP", color = "#2E7D32", initialBalanceMinor = -owed, creditLimitMinor = 5_000_000_000,
            interestRate = BigDecimal("2"), rateType = RateType.MV, cashAdvanceRate = BigDecimal("2.5"), cutoffDay = 15.takeIf { days }, paymentDay = 5.takeIf { days }))).also { ok(accounts.setCharging(it, charging)) }
    }

    /** What was bought, and the plan of its installments. */
    private fun bought(card: String, amount: Long, installments: Int, free: Boolean = false): Pair<String, String> = runBlocking {
        later()
        val id = ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD, installments = installments, interestFree = free, note = "Laptop")))
        id to PlanIds.forTransaction(id)
    }

    /** The laptop of the specification: 528,767.06 in 12 of 50,000.00, with the first ones paid on their days. */
    private fun laptop(card: String, day: String = "2026-10-10", paid: List<String> = listOf("2026-11-05", "2026-12-05")): Pair<String, String> {
        on(day)
        return bought(card, 528_767_06, 12).also { (_, plan) -> paid.forEach { on(it); pay(plan) } }
    }

    private fun rows(plan: String): List<Row> = runBlocking { db.plans().occurrencesOf(PlanIds.payment(plan)).map { Row(it.dueDate, it.principalMinor!!, it.interestMinor!!, it.state) } }
    private fun left(plan: String) = rows(plan).filter { it.state == "pending" }
    private fun payment(plan: String) = runBlocking { db.plans().payment(PlanIds.payment(plan)) }
    private fun pay(plan: String) = runBlocking { later(); ok(transactions.confirmInstallment(db.plans().occurrencesOf(PlanIds.payment(plan)).first { it.state == "pending" }.id, checking)) }
    private fun says(purchase: String) = runBlocking { db.ledger().transaction(purchase)!!.let { listOf(it.installments, it.interestFree, it.interestInOne) } }
    private fun open(plan: String) = runBlocking { debts.changeable(PlanIds.payment(plan)) }
    private fun said(installments: Int, rate: String?) = InstallmentsChange(installments, interest = rate != "0", ratePercent = rate?.takeIf { it != "0" }?.let(::BigDecimal))
    /** With interest unless [rate] is 0: that of the plan, or of the card when it has none, or [rate]. */
    private fun change(plan: String, installments: Int, rate: String? = null): RuleResult<String> = runBlocking { later(); debts.change(PlanIds.payment(plan), said(installments, rate)) }
    private fun reason(result: RuleResult<*>) = assertIs<RuleResult.Rejected>(result).violation.let { "${it.ruleId}.${it.detail}" }
    private fun last() = outbox().last().let { it to Json.parseToJsonElement(it.payload).jsonObject }

    @Test
    fun `AC-ACC-039-01 AC-ACC-039-02 AC-ACC-039-16 what the sheet says is what stays, on the device at once and as the server has it`() {
        val card = card()
        val (purchase, plan) = laptop(card)
        on("2026-12-14")
        val seen = assertNotNull(open(plan))
        assertEquals(listOf(0, 10, false), listOf(seen.stays.size, seen.left.size, seen.returnable))
        val more = ok(seen.change(said(20, null)))
        assertEquals(49_345_42, seen.extraInterest(more))
        assertEquals(PaymentChange(day("2027-01-05"), 50_000_00, 27_467_27), seen.book.changes(seen.after(more)).first())
        assertEquals(-23_567_29, seen.extraInterest(ok(seen.change(said(5, null)))))
        assertEquals(listOf(458_111_84L), seen.leftOf(ok(seen.change(said(1, null))).plan).map { it.amountMinor })

        assertEquals(plan, ok(change(plan, 20)))
        assertEquals(List(19) { 27_467_27L } + 27_467_29, left(plan).map { it.amount })
        assertEquals("2027-01-05" to "2028-08-05", left(plan).let { it.first().due to it.last().due })
        assertEquals(100_216_17, left(plan).sumOf { it.interest })
        assertEquals(27_467_27, payment(plan)!!.amountMinor)
        assertEquals(-449_129_25, balance(card))
        assertEquals(listOf(12, false, false), says(purchase), "with two paid it keeps what it was recorded in")
        val (command, payload) = last()
        assertEquals("ChangeInstallments" to purchase, command.type to command.entityId)
        assertEquals(listOf(plan, "20", "true", "null"), listOf("id", "installments", "interest", "ratePercent").map { payload.getValue(it).jsonPrimitive.content })
        // One by one, they are paid as before.
        pay(plan)
        assertEquals(19, left(plan).size)
        assertTrue(balance(card) > -449_129_25)
    }

    @Test
    fun `AC-ACC-039-03 AC-ACC-039-10 what was charged or is overdue stays`() {
        val (_, plan) = laptop(card())
        on("2026-12-20")
        assertEquals(listOf("2027-01-05") to 9, open(plan)!!.let { seen -> seen.stays.map { it.dueDate.toString() } to seen.left.size })
        ok(change(plan, 20))
        assertEquals(listOf(50_000_00L) + List(19) { 24_958_78L } + 24_958_80, left(plan).map { it.amount })

        val (_, late) = laptop(card = runBlocking { ok(accounts.create(AccountInput(name = "Late", description = "Late", type = AccountType.CREDIT_CARD, currency = "COP", color = "#2E7D32", creditLimitMinor = 5_000_000_000,
            interestRate = BigDecimal("2"), rateType = RateType.MV, cutoffDay = 15, paymentDay = 5))) }, paid = listOf("2026-12-14"))
        ok(change(late, 20))
        assertEquals(listOf("2026-12-05" to 50_000_00L, "2027-01-05" to 27_467_27L), left(late).take(2).map { it.due to it.amount })
        assertEquals(21, left(late).size)
    }

    @Test
    fun `AC-ACC-039-04 AC-ACC-039-05 AC-ACC-039-13 a purchase free of interest gets it, and ends without installments`() {
        val card = card()
        on("2026-12-14")
        val (purchase, plan) = bought(card, 400_000_00, 4, free = true)
        assertEquals(0, BigDecimal("0.02").compareTo(open(plan)!!.rate), "that of the card for a purchase, while it has none")
        ok(change(plan, 4))
        assertEquals(List(4) { 105_049_50L } to listOf(4, false, false), left(plan).map { it.amount } to says(purchase))
        ok(change(plan, 12))
        assertEquals(53_886_06L to listOf(12, false, false), left(plan).sumOf { it.interest } to says(purchase))
        ok(change(plan, 1))
        assertEquals(listOf(408_000_00L) to listOf(1, false, true), left(plan).map { it.amount } to says(purchase))
        ok(change(plan, 6, "0"))
        assertEquals(listOf(6, true, false), says(purchase))
        assertEquals("false" to "null", last().second.let { it.getValue("interest").jsonPrimitive.content to it.getValue("ratePercent").jsonPrimitive.content })

        val seen = assertNotNull(open(plan))
        val none = ok(seen.change(said(1, "0")))
        assertTrue(none.none)
        val after = seen.after(none)
        assertEquals(400_000_00L to 0, after.withoutInstallmentsMinor to after.charges.size)
        ok(change(plan, 1, "0"))
        assertEquals(listOf(1, false, false) to emptyList(), says(purchase) to rows(plan))
        assertNull(payment(plan))
        // What the sheet said of the card is what it is: bought before its cut, it is all in the payment of January.
        assertEquals(after, runBlocking { accounts.cardBook(card) })
        assertEquals(listOf(day("2027-01-05") to 400_000_00L), after.payments.map { it.date to it.amountMinor })
        assertEquals(-400_000_00, balance(card))
        assertNull(open(plan))
    }

    @Test
    fun `AC-ACC-039-13 bought after the last cut, it goes to the statement that is open`() {
        val card = card()
        on("2026-12-14")
        bought(card, 50_000_00, 1)
        on("2026-12-20")
        val (_, plan) = bought(card, 400_000_00, 4)
        val seen = assertNotNull(open(plan))
        val after = seen.after(ok(seen.change(said(1, "0"))))
        ok(change(plan, 1, "0"))
        assertEquals(listOf(day("2027-01-05") to 50_000_00L, day("2027-02-05") to 400_000_00L), after.payments.map { it.date to it.amountMinor })
        assertEquals(after, runBlocking { accounts.cardBook(card) })
    }

    @Test
    fun `AC-ACC-039-06 AC-ACC-039-15 another rate or none, a cash advance and what the card already owed`() {
        on("2026-12-14")
        val card = card(449_129_25)
        val part = runBlocking { later(); ok(debts.put(CardPartInput(card, CardPart(449_129_25, paidMinor = 50_000_00)))) }
        ok(change(part, 10, "1.2"))
        assertEquals(List(9) { 47_930_20L } + 47_930_24, left(part).map { it.amount })
        assertEquals(part to "1.2", last().let { (command, payload) -> command.entityId to payload.getValue("ratePercent").jsonPrimitive.content })
        ok(change(part, 10, "0"))
        assertEquals(List(9) { 44_912_93L } + 44_912_88, left(part).map { it.amount })
        // It is of no purchase, so nothing says that it was free of interest: the rate is that of the card again.
        ok(change(part, 20))
        assertEquals(List(19) { 27_467_27L } + 27_467_29, left(part).map { it.amount })

        val advance = runBlocking { later(); ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 100_000_00, sourceAccountId = card, destinationAccountId = checking, paymentMethod = PaymentMethod.BANK_TRANSFER, installments = 36))) }
        val plan = PlanIds.forTransaction(advance)
        assertEquals(0, BigDecimal("0.025").compareTo(open(plan)!!.rate))
        ok(change(plan, 12))
        assertEquals(List(11) { 9_748_71L } + 9_748_73, left(plan).map { it.amount })
        assertEquals(listOf(12, false, false), says(advance))
        assertEquals("2", runBlocking { db.ledger().account(card)!!.interestRate })
    }

    @Test
    fun `AC-ACC-039-07 AC-ACC-039-08 interest that was waiting, and installments that go down`() {
        val card = card(charging = CardCharging(firstInterestFree = true))
        on("2026-11-20")
        val (_, whole) = bought(card, 600_000_00, 6)
        on("2026-12-14")
        ok(change(whole, 12))
        assertEquals(listOf(44_735_76L, 68_735_76, 56_735_76), left(whole).take(3).map { it.amount })

        runBlocking { ok(accounts.setCharging(card, CardCharging(PlanMethod.CONSTANT_PRINCIPAL))) }
        val (_, down) = bought(card, 600_000_00, 6)
        ok(change(down, 10))
        assertEquals(listOf(72_000_00L, 70_800_00), left(down).take(2).map { it.amount })
        assertEquals(66_000_00, left(down).sumOf { it.interest })
    }

    @Test
    fun `AC-ACC-039-09 deleting a payment ahead gives back the plan with the change`() = runBlocking {
        val card = card()
        val (_, plan) = laptop(card, "2026-09-10", listOf("2026-10-05", "2026-11-05", "2026-12-05"))
        on("2026-12-14")
        val ahead = ok(transactions.prepayInstallments(PlanIds.payment(plan), checking, 100_000_00, PrepayMode.LOWER))
        assertEquals(37_748_46, left(plan).first().amount)
        ok(change(plan, 20))
        assertEquals(List(20) { 18_843_11L } to 68_750_36L, left(plan).let { rows -> rows.map { it.amount } to rows.sumOf { it.interest } })
        later()
        ok(transactions.delete(ahead))
        assertEquals(List(19) { 24_958_78L } + 24_958_80, left(plan).map { it.amount })
        assertEquals(24_958_78, payment(plan)!!.amountMinor)
        assertEquals(-408_111_84, balance(card))
    }

    @Test
    fun `AC-ACC-039-14 a card without its days adds the months after the last one`() {
        val card = card(days = false)
        on("2026-11-30")
        val (_, plan) = bought(card, 300_000_00, 3, free = true)
        on("2026-12-14")
        ok(change(plan, 5, "0"))
        assertEquals(listOf("2026-12-30", "2027-01-30", "2027-02-28", "2027-03-30", "2027-04-30").map { it to 60_000_00L }, left(plan).map { it.due to it.amount })
    }

    @Test
    fun `AC-ACC-039-11 AC-ACC-039-12 what cannot be changed leaves everything as it was`() = runBlocking {
        val card = card()
        val (_, plan) = laptop(card, paid = emptyList())
        on("2026-10-20")
        val (_, two) = bought(card, 100_000_00, 2)
        on("2026-12-05")
        repeat(2) { pay(plan) }
        on("2026-12-20")
        pay(two)
        val before = rows(plan)
        val commands = outbox().size
        assertEquals("BR-ACC-042.nothing_left", reason(change(two, 6)))
        assertEquals(0 to false, open(two)!!.let { it.left.size to it.returnable })
        for (count in listOf(0, 61)) assertEquals("BR-ACC-042.installments", reason(change(plan, count)))
        assertEquals("BR-ACC-042.rate", reason(change(plan, 9, "100.5")))
        assertEquals("BR-XCT-008", rule(change("gone", 6)))
        val loan = ok(accounts.create(AccountInput(name = "Loan", description = "Loan", type = AccountType.LOAN, currency = "COP", color = "#2E7D32", initialBalanceMinor = -1_000_000_00, creditLimitMinor = 1_000_000_00, interestRate = BigDecimal("1"), rateType = RateType.MV, termMonths = 12)))
        assertEquals("BR-ACC-042.credit_card_only", reason(change(PlanIds.forAccount(loan), 6)))
        assertNull(open(PlanIds.forAccount(loan)))
        assertEquals(before to commands + 1, rows(plan) to outbox().size)
        // With the same number and the same rate it is as it was, and a disabled card is not touched.
        ok(change(plan, 9))
        assertEquals(before, rows(plan))
        pay(two)
        assertNull(open(two))
    }

    @Test
    fun `BR-XCT-005 giving up a change gives up what was paid after it, and the plan returns with the data of the server`() = runBlocking {
        val card = card()
        val (purchase, plan) = laptop(card)
        on("2026-12-14")
        val api = FakeCommandApi()
        val uploader = OutboxUploader(db, api, RecordingNotifier())
        api.willAnswer(*Array(outbox().size) { CommandResult.Accepted })
        uploader.upload()
        assertTrue(outbox().isEmpty())
        ok(change(plan, 20))
        val food = bought(card, 10_000_00, 1).first
        pay(plan)
        api.willAnswer(CommandResult.Rejected("BR-ACC-042", "error.br_acc_042.nothing_left"))
        uploader.upload()
        val stopped = outbox().first()
        assertEquals("ChangeInstallments" to purchase, stopped.type to stopped.entityId)
        val behind = uploader.givenUpWith(stopped.position)!!
        assertEquals(listOf("ConfirmOccurrence"), behind.map { it.type })
        assertTrue(uploader.discard(stopped.position, behind.map { it.position }))
        assertEquals(listOf(food), outbox().map { it.entityId })
        assertEquals(true, db.sync().get()!!.resyncNeeded)
        assertEquals(-459_129_25, balance(card))
    }
}
