package com.yourfinanceapp.app.accounts

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.accounts.domain.CardDebtUseCases
import com.yourfinanceapp.app.accounts.domain.CardPartInput
import com.yourfinanceapp.app.accounts.domain.WholeDebt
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
import com.yourfinanceapp.rules.account.NewTerm
import com.yourfinanceapp.rules.account.PaymentChange
import com.yourfinanceapp.rules.account.TermChange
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
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Before
import org.junit.Test

/**
 * Other installments for what a credit card has in them (FR-ACC-039, BR-ACC-042, DEC-298), all it owes in a new term
 * (FR-ACC-040, BR-ACC-043, DEC-299) and what follows another rate or other days of it (FR-ACC-041, DEC-300), without a
 * connection: the figures are those of the specification and of the server.
 */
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

    private fun input(name: String = "Visa", owed: Long = 0, days: Pair<Int, Int>? = 15 to 5, rate: String = "2", advances: String = "2.5") = AccountInput(
        name = name, description = name, type = AccountType.CREDIT_CARD, currency = "COP", color = "#2E7D32", initialBalanceMinor = -owed, creditLimitMinor = 5_000_000_000,
        interestRate = BigDecimal(rate), rateType = RateType.MV, cashAdvanceRate = BigDecimal(advances), cutoffDay = days?.first, paymentDay = days?.second,
    )
    private fun card(owed: Long = 0, days: Boolean = true, charging: CardCharging = CardCharging(), name: String = "Visa"): String = runBlocking {
        later()
        ok(accounts.create(input(name, owed, (15 to 5).takeIf { days }))).also { ok(accounts.setCharging(it, charging)) }
    }

    /** What was bought, and the plan of its installments. */
    private fun bought(card: String, amount: Long, installments: Int, free: Boolean = false): Pair<String, String> = runBlocking {
        later()
        val id = ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD, installments = installments, interestFree = free, note = "Laptop")))
        id to PlanIds.forTransaction(id)
    }

    private fun advance(card: String, amount: Long): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = amount, sourceAccountId = card, destinationAccountId = checking, paymentMethod = PaymentMethod.BANK_TRANSFER, installments = 36)))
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
    private fun whole(card: String): WholeDebt? = runBlocking { debts.whole(card) }
    private fun WholeDebt.term(installments: Int, rate: String? = null): NewTerm = assertIs<RuleResult.Ok<NewTerm>>(term(TermChange(installments, rate?.let(::BigDecimal)))).value
    /** All that [card] owes in [installments], and the id of what had none. */
    private fun renew(card: String, installments: Int, rate: String? = null, part: String = UUID.randomUUID().toString()): RuleResult<String> =
        runBlocking { later(); debts.putInNewTerm(card, TermChange(installments, rate?.let(::BigDecimal)), part) }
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

        val advance = advance(card, 100_000_00)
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

    @Test
    fun `AC-ACC-040-01 AC-ACC-040-12 what is said of all the debt is what stays, at once and as the server has it`() {
        val card = card()
        on("2026-12-14")
        val purchases = listOf(bought(card, 600_000_00, 6), bought(card, 600_000_00, 6, free = true))
        val advance = advance(card, 400_000_00)
        val plans = purchases.map { it.second } + PlanIds.forTransaction(advance)
        val debt = assertNotNull(whole(card))
        val term = debt.term(36)
        assertEquals("0.013750000000", term.terms.monthlyRate.toPlainString())
        val months = debt.months(term)
        assertEquals(List(35) { 56_647_01L }, months.dropLast(1).map { it.amountMinor })
        assertEquals((0L..35L).map { day("2027-01-05").plusMonths(it) }, months.map { it.dueDate })
        assertEquals(439_292_41L to 185_296_76L, months.sumOf { it.interestMinor } to debt.extraInterest(term))
        assertTrue(debt.startsInterest(term))
        assertEquals(PaymentChange(day("2027-01-05"), 224_096_12, 56_647_01), debt.book.changes(debt.after(term)).first())

        val part = ok(renew(card, 36))
        val said = debt.plans.keys.zip(term.plans).toMap()
        for (plan in plans) assertEquals(said.getValue(PlanIds.payment(plan)).pending.map { it.dueDate.toString() to it.amountMinor }, left(plan).map { it.due to it.amount })
        assertEquals(listOf(21_242_63L, 21_242_63, 14_161_75), plans.map { payment(it)!!.amountMinor })
        assertEquals(List(3) { listOf(36, false, false) }, (purchases.map { it.first } + advance).map(::says))
        assertNull(payment(part), "nothing was owed without installments")
        assertEquals(-1_600_000_00, balance(card))
        assertEquals(debt.after(term).payments, runBlocking { accounts.cardBook(card)!!.payments })
        val (command, payload) = last()
        assertEquals("DeferCardDebt" to card, command.type to command.entityId)
        assertEquals(listOf(card, part, "36", null), listOf("accountId", "id", "installments", "ratePercent").map { payload.getValue(it).jsonPrimitive.contentOrNull })
    }

    @Test
    fun `AC-ACC-040-02 AC-ACC-040-12 what had no installments is one more part, and is paid like the rest`() {
        val card = card()
        val (laptop, plan) = laptop(card)
        on("2026-12-14")
        val advance = PlanIds.forTransaction(advance(card, 100_000_00))
        val shoes = bought(card, 100_000_00, 1).first
        val debt = assertNotNull(whole(card))
        val term = debt.term(36)
        assertEquals("0.020770262625", term.terms.monthlyRate.toPlainString())
        assertEquals(PaymentChange(day("2027-01-05"), 154_245_16, 25_783_29), debt.book.changes(debt.after(term)).first())
        assertEquals(175_372_81, debt.extraInterest(term))
        val part = ok(renew(card, 36))
        assertEquals(listOf(17_839_33L, 3_971_98, 3_971_98), listOf(plan, advance, part).map { left(it).first().amount })
        assertEquals(279_069_15, listOf(plan, advance, part).sumOf { p -> left(p).sumOf { it.interest } })
        assertEquals(listOf(listOf(12, false, false), listOf(1, false, false)), listOf(laptop, shoes).map(::says))
        assertEquals("Visa" to true, payment(part)!!.let { it.name to it.nameAuto })
        assertEquals(debt.after(term).payments to 0L, runBlocking { accounts.cardBook(card)!!.let { it.payments to it.withoutInstallmentsMinor } })
        pay(part)
        assertEquals(35, left(part).size)
        // Everything can be put in another term again, now at the rate of the bank; what was paid stays.
        ok(renew(card, 12, "1.2"))
        assertEquals(listOf(12, 12, 12) to listOf("paid", "pending"), listOf(plan, advance, part).map { left(it).size } to rows(part).map { if (it.state == "pending") it.state else "paid" }.distinct())
        assertEquals("1.2", last().second.getValue("ratePercent").jsonPrimitive.content)
    }

    @Test
    fun `AC-ACC-040-04 AC-ACC-040-07 what is overdue enters, and what was bought after the last cut starts a month later`() {
        val late = card()
        val (_, plan) = laptop(late, paid = listOf("2026-11-05"))
        val card = card(name = "Other")
        val made = laptop(card, "2026-11-06", emptyList()).second
        on("2026-12-05")
        pay(made)
        on("2026-12-18")
        bought(card, 120_000_00, 1)
        on("2026-12-20")
        val debt = assertNotNull(whole(late))
        val months = debt.months(debt.term(24))
        assertEquals(listOf("2027-01-05" to 35_658_92L, "2027-02-05" to 25_872_07L), months.take(2).map { it.dueDate.toString() to it.amountMinor })
        assertEquals(24 to 141_374_14L, months.size to months.sumOf { it.interestMinor })
        ok(renew(late, 24))
        assertEquals(listOf("2026-11-05") to 24, rows(plan).filter { it.state != "pending" }.map { it.due } to left(plan).size)
        assertEquals(0, runBlocking { accounts.cardBook(late)!!.payments.first().lateMinor }, "nothing is overdue")

        val part = ok(renew(card, 12))
        assertEquals(listOf("2027-01-05", "2027-02-05"), listOf(made, part).map { left(it).first().due })
    }

    @Test
    fun `AC-ACC-040-07 the payments of the card with something bought after the last cut`() {
        val card = card()
        laptop(card)
        on("2026-12-18")
        bought(card, 120_000_00, 1)
        on("2026-12-20")
        val debt = assertNotNull(whole(card))
        val term = debt.term(12)
        // Of December, the last one of the laptop, 2 cents higher.
        assertEquals(listOf(42_469_48L) + List(10) { 53_816_63L } + listOf(53_816_65L, 11_347_18L), debt.months(term).map { it.amountMinor })
        assertEquals(listOf(PaymentChange(day("2027-01-05"), 50_000_00, 42_469_48), PaymentChange(day("2027-02-05"), 170_000_00, 53_816_63)), debt.book.changes(debt.after(term)))
    }

    @Test
    fun `AC-ACC-040-05 AC-ACC-040-06 another rate, or none`() {
        on("2026-12-14")
        val card = card()
        val (purchase, plan) = bought(card, 600_000_00, 6, free = true)
        val debt = assertNotNull(whole(card))
        assertFalse(debt.startsInterest(debt.term(12)))
        assertEquals(0, debt.extraInterest(debt.term(12)))
        assertTrue(debt.startsInterest(debt.term(12, "1.2")))
        ok(renew(card, 12))
        assertEquals(List(12) { 50_000_00L } to listOf(12, true, false), left(plan).map { it.amount } to says(purchase))
        ok(renew(card, 24, "1.2"))
        assertEquals(listOf(24, false, false), says(purchase))
        assertEquals(0, BigDecimal("0.012").compareTo(payment(plan)!!.terms!!.monthlyRate))
        ok(renew(card, 6, "0"))
        assertEquals(List(6) { 100_000_00L } to listOf(6, true, false), left(plan).map { it.amount } to says(purchase))
    }

    @Test
    fun `AC-ACC-040-08 deleting a payment ahead gives back the plan in the new term`() = runBlocking {
        val card = card()
        val (_, plan) = laptop(card, "2026-09-10", listOf("2026-10-05", "2026-11-05", "2026-12-05"))
        on("2026-12-14")
        val ahead = ok(transactions.prepayInstallments(PlanIds.payment(plan), checking, 100_000_00, PrepayMode.LOWER))
        ok(renew(card, 24))
        assertEquals(List(23) { 16_290_21L } + 16_290_25, left(plan).map { it.amount })
        later()
        ok(transactions.delete(ahead))
        assertEquals(List(23) { 21_577_32L } + 21_577_36, left(plan).map { it.amount })
        assertEquals(-408_111_84, balance(card))
    }

    @Test
    fun `AC-ACC-040-09 interest that was waiting, and installments that go down`() {
        on("2026-10-20")
        val waits = card(charging = CardCharging(firstInterestFree = true))
        val down = card(charging = CardCharging(PlanMethod.CONSTANT_PRINCIPAL), name = "Other")
        val plans = listOf(waits, down).map { bought(it, 600_000_00, 6).second }
        on("2026-12-05")
        plans.forEach(::pay)
        on("2026-12-14")
        ok(renew(waits, 12))
        ok(renew(down, 10))
        assertEquals(listOf(59_741_68L, 47_741_68, 47_741_68), left(plans[0]).take(3).map { it.amount })
        assertEquals((0L..9L).map { 60_000_00 - it * 1_000_00 }, left(plans[1]).map { it.amount })
    }

    @Test
    fun `AC-ACC-040-10 a card without its days`() {
        val card = card(days = false)
        on("2026-11-30")
        val (_, plan) = bought(card, 300_000_00, 3, free = true)
        on("2026-12-10")
        bought(card, 60_000_00, 1)
        on("2026-12-14")
        val debt = assertNotNull(whole(card))
        assertEquals(listOf("2026-12-30" to 50_000_00L, "2027-01-14" to 60_000_00L, "2027-02-14" to 60_000_00L), debt.months(debt.term(6, "0")).take(3).map { it.dueDate.toString() to it.amountMinor })
        val part = ok(renew(card, 6, "0"))
        assertEquals(listOf("2026-12-30", "2027-01-30", "2027-02-28", "2027-03-30", "2027-04-30", "2027-05-30").map { it to 50_000_00L }, left(plan).map { it.due to it.amount })
        assertEquals("2027-01-14" to 10_000_00L, left(part).first().let { it.due to it.amount })
    }

    @Test
    fun `AC-ACC-040-11 what cannot be put in a new term leaves everything as it was`() = runBlocking {
        val card = card()
        assertNull(whole(card))
        assertEquals("BR-ACC-043.nothing", reason(renew(card, 12)))
        val (_, plan) = laptop(card)
        on("2026-12-14")
        val before = rows(plan)
        val commands = outbox().size
        for (count in listOf(0, 1, 61)) assertEquals("BR-ACC-043.installments", reason(renew(card, count)))
        assertEquals("BR-ACC-043.rate", reason(renew(card, 12, "100.5")))
        assertEquals("BR-ACC-043.already", reason(renew(card, 12, part = plan)))
        assertEquals("BR-ACC-043.credit_card_only", reason(renew(checking, 12)))
        assertEquals("BR-XCT-008", rule(renew("gone", 12)))
        assertNull(whole(checking))
        // The device does not know yet how this plan is charged, so the average would not be that of the server.
        val stored = payment(plan)!!
        db.plans().upsertPayment(stored.copy(planRate = null))
        assertNull(whole(card))
        assertEquals("BR-ACC-043.rate", reason(renew(card, 12)))
        db.plans().upsertPayment(stored)
        assertEquals(before to commands, rows(plan) to outbox().size)
        assertNotNull(whole(card))
        Unit
    }

    @Test
    fun `BR-XCT-005 giving up a new term gives up what was paid of what the card had, not of what was bought later`() = runBlocking {
        val card = card()
        val (_, plan) = laptop(card)
        on("2026-12-14")
        bought(card, 100_000_00, 1)
        val api = FakeCommandApi()
        val uploader = OutboxUploader(db, api, RecordingNotifier())
        api.willAnswer(*Array(outbox().size) { CommandResult.Accepted })
        uploader.upload()
        assertTrue(outbox().isEmpty())
        val part = ok(renew(card, 24))
        pay(plan)
        val table = bought(card, 90_000_00, 3).second
        pay(table)
        val shoes = bought(card, 50_000_00, 1)
        later()
        ok(debts.put(CardPartInput(card, CardPart(50_000_00, installments = 2), shoes.first)))
        pay(shoes.second)
        pay(part)
        api.willAnswer(CommandResult.Rejected("BR-ACC-043", "error.br_acc_043.nothing"))
        uploader.upload()
        val stopped = outbox().first()
        assertEquals("DeferCardDebt" to card, stopped.type to stopped.entityId)
        val behind = uploader.givenUpWith(stopped.position)!!
        assertEquals(setOf(plan, part).map(PlanIds::payment).toSet(), behind.map { db.plans().occurrence(it.entityId)!!.plannedPaymentId }.toSet())
        assertEquals(List(2) { "ConfirmOccurrence" }, behind.map { it.type })
        assertTrue(uploader.discard(stopped.position, behind.map { it.position }))
        assertNull(payment(part), "the server never had it")
        assertEquals(listOf("RecordTransaction", "ConfirmOccurrence", "RecordTransaction", "PutInInstallments", "ConfirmOccurrence"), outbox().map { it.type })
        assertEquals(true, db.sync().get()!!.resyncNeeded)
    }

    /** What follows [now], another rate or other days of [card], before it is saved. */
    private fun following(card: String, now: AccountInput) = runBlocking { later(); accounts.following(now.copy(id = card)) }
    private fun save(card: String, now: AccountInput, pendingToo: Boolean = false) = runBlocking { later(); ok(accounts.update(now.copy(id = card), pendingToo)) }
    private fun monthly(from: String, count: Int) = (0L until count).map { "${day(from).plusMonths(it)}" }
    private val other = 25 to 10

    @Test
    fun `AC-ACC-041-01 AC-ACC-041-02 AC-ACC-041-12 the new rate also for what is owed, or only for what is new`() {
        val card = card()
        val (_, plan) = laptop(card)
        val before = rows(plan)
        on("2026-12-14")
        val seen = assertNotNull(following(card, input(rate = "2.3")))
        assertEquals(listOf(true, null, false), listOf(seen.asksRate, seen.movesFrom, seen.someKeepRate))
        assertEquals(7_880_33, seen.extraInterest)
        assertEquals(PaymentChange(day("2027-01-05"), 50_000_00, 50_788_03), seen.changes.first())
        assertEquals(before, rows(plan), "nothing changes until it is saved")

        save(card, input(rate = "2.3"), pendingToo = true)
        val after = rows(plan)
        assertEquals(List(9) { 50_788_03L } + 50_788_06, left(plan).map { it.amount })
        assertEquals(before.take(2) to before.map { it.due }, after.take(2) to after.map { it.due })
        assertEquals("0.023000000000" to 50_788_03L, payment(plan)!!.let { it.planRate to it.amountMinor })
        assertEquals(-449_129_25, balance(card))
        assertEquals(50_788_03, runBlocking { accounts.cardBook(card)!!.payments.first().amountMinor })
        val (command, payload) = last()
        assertEquals("UpdateAccount" to card, command.type to command.entityId)
        assertEquals("true" to "2.3", payload.getValue("pendingToo").jsonPrimitive.content to payload.getValue("interestRate").jsonPrimitive.content)

        // What is new has the rate of the card either way, and the next change leaves what is owed alone.
        val (_, phone) = bought(card, 100_000_00, 4)
        assertEquals(List(3) { 26_453_84L } + 26_453_85, left(phone).map { it.amount })
        save(card, input(rate = "3"))
        assertEquals(after, rows(plan))
        assertEquals("false", last().second.getValue("pendingToo").jsonPrimitive.content)
    }

    @Test
    fun `AC-ACC-041-03 AC-ACC-041-06 AC-ACC-041-11 AC-ACC-035-11 what was charged stays, and the rest has the new days and the new rate`() {
        val card = card()
        val (_, plan) = laptop(card)
        on("2026-12-20")
        val seen = assertNotNull(following(card, input(days = other, rate = "2.3")))
        assertEquals(listOf(true, day("2027-02-10"), 10, true), listOf(seen.asksRate, seen.movesFrom, seen.paymentDay, seen.someCharged))
        assertEquals(6_466_67, seen.extraInterest)
        assertEquals(listOf(PaymentChange(day("2027-01-05"), 50_000_00, 50_000_00), PaymentChange(day("2027-02-10"), 50_000_00, 50_718_52)), seen.changes)
        val days = assertNotNull(following(card, input(days = other)))
        assertEquals(listOf(false, day("2027-02-10"), 0L), listOf(days.asksRate, days.movesFrom, days.extraInterest))

        save(card, input(days = other, rate = "2.3"), pendingToo = true)
        assertEquals(listOf(50_000_00L) + List(8) { 50_718_52L } + 50_718_51, left(plan).map { it.amount })
        assertEquals(listOf("2027-01-05") + monthly("2027-02-10", 9), left(plan).map { it.due })
        assertEquals(listOf(day("2027-01-05") to 50_000_00L, day("2027-02-10") to 50_718_52L), runBlocking { accounts.cardBook(card)!!.payments }.take(2).map { it.date to it.amountMinor })
        // They are paid on their new dates, one by one.
        on("2026-12-21")
        repeat(2) { pay(plan) }
        assertEquals(listOf("2026-11-05", "2026-12-05", "2027-01-05", "2027-02-10"), rows(plan).filter { it.state != "pending" }.map { it.due })
        assertEquals(monthly("2027-03-10", 8), left(plan).map { it.due })
    }

    @Test
    fun `AC-ACC-041-04 each one by its rate`() {
        on("2026-12-14")
        val card = card()
        val plain = bought(card, 100_000_00, 6).second
        val special = bought(card, 100_000_00, 6).second.also { ok(change(it, 6, "1.2")) }
        val free = bought(card, 100_000_00, 6, free = true).second
        val advance = PlanIds.forTransaction(advance(card, 100_000_00))
        fun all() = listOf(plain, special, free, advance).map(::left)
        val before = all()
        assertEquals(listOf(true, true), assertNotNull(following(card, input(rate = "2.3"))).let { listOf(it.asksRate, it.someKeepRate) })
        save(card, input(rate = "2.3"), pendingToo = true)
        val then = all()
        assertEquals(listOf(true, false, false, false), before.zip(then) { a, b -> a != b })
        save(card, input(rate = "2.3", advances = "2.8"), pendingToo = true)
        assertEquals(listOf(false, false, false, true), then.zip(all()) { a, b -> a != b })
        assertEquals(4_245_16L to 4_444_72L, before[3].first().amount to left(advance).first().amount)
    }

    @Test
    fun `AC-ACC-041-05 deleting a payment ahead gives back the plan with the new rate and the new days`() = runBlocking {
        val card = card()
        val (_, plan) = laptop(card)
        on("2026-12-14")
        val ahead = ok(transactions.prepayInstallments(PlanIds.payment(plan), checking, 100_000_00, PrepayMode.FEWER))
        save(card, input(days = other, rate = "2.3"), pendingToo = true)
        assertEquals(List(7) { 48_277_78L } + 48_277_75, left(plan).map { it.amount })
        assertEquals(monthly("2027-01-10", 8), left(plan).map { it.due })
        later()
        ok(transactions.delete(ahead))
        assertEquals((List(9) { 50_788_03L } + 50_788_06) to monthly("2027-01-10", 10), left(plan).let { rows -> rows.map { it.amount } to rows.map { it.due } })
        assertEquals(-449_129_25, balance(card))
    }

    @Test
    fun `AC-ACC-041-07 AC-ACC-041-10 a purchase not charged yet, a card that had no days and one that loses them`() {
        on("2026-12-18")
        val card = card()
        val phone = bought(card, 600_000_00, 6).second
        assertEquals("2027-02-05", left(phone).first().due)
        on("2026-12-20")
        assertEquals(listOf(day("2027-01-10"), false), assertNotNull(following(card, input(days = other))).let { listOf(it.movesFrom, it.someCharged) })
        save(card, input(days = other))
        assertEquals(monthly("2027-01-10", 6), left(phone).map { it.due })
        assertNull(following(card, input(days = null)))
        save(card, input(days = null))
        assertEquals(monthly("2027-01-10", 6), left(phone).map { it.due })
    }

    @Test
    fun `AC-ACC-041-09 a card that had no days is as if it had always had them`() {
        on("2026-10-01")
        val card = card(days = false)
        val older = laptop(card, "2026-10-10", listOf("2026-11-10")).second
        assertEquals("2026-12-10", left(older).first().due)
        on("2026-12-20")
        assertEquals(listOf(day("2027-01-05"), true), assertNotNull(following(card, input())).let { listOf(it.movesFrom, it.someCharged) })
        save(card, input())
        assertEquals(listOf("2026-12-10") + monthly("2027-01-05", 10), left(older).map { it.due })
        val book = runBlocking { accounts.cardBook(card)!! }
        assertEquals(listOf(100_000_00L to 50_000_00L, 50_000_00L to 0L), book.payments.take(2).map { it.amountMinor to it.lateMinor })
    }

    @Test
    fun `AC-ACC-041-13 nothing in installments follows the change, so nothing more is asked`() = runBlocking {
        on("2026-12-14")
        val card = card()
        assertNull(following(card, input(days = other, rate = "2.3")), "nothing in installments")
        bought(card, 100_000_00, 6, free = true)
        assertNull(following(card, input(rate = "2.3")), "it has no interest")
        assertNotNull(following(card, input(days = other)))
        assertNull(following(card, input(name = "Gold")))
        // Another kind of account has nothing in installments of its own, and one that is gone has nothing.
        assertNull(following(checking, input(name = "Checking").copy(type = AccountType.CHECKING)))
        assertNull(following("gone", input()))
        // With another debt, that debt is no longer in installments.
        val owing = card(449_129_25, name = "Other")
        ok(debts.put(CardPartInput(owing, CardPart(449_129_25, paidMinor = 50_000_00))))
        assertNotNull(following(owing, input("Other", 449_129_25, rate = "2.3")))
        assertNull(following(owing, input("Other", 300_000_00, rate = "2.3")))
        Unit
    }

    @Test
    fun `BR-XCT-005 giving up other days gives up what was paid on them, and giving up another change of the card does not`() = runBlocking {
        val card = card()
        val (_, plan) = laptop(card)
        on("2026-12-14")
        val api = FakeCommandApi()
        val uploader = OutboxUploader(db, api, RecordingNotifier())
        suspend fun uploaded() {
            api.willAnswer(*Array(outbox().size) { CommandResult.Accepted })
            uploader.upload()
            // The device has them as the server does.
            db.plans().occurrencesOf(PlanIds.payment(plan)).forEach { db.plans().upsertOccurrence(it.copy(version = 7)) }
        }
        suspend fun behindTheStopped(): List<String> {
            api.willAnswer(CommandResult.Rejected("BR-ACC-001", "error.br_acc_001"))
            uploader.upload()
            return uploader.givenUpWith(outbox().first().position)!!.map { it.type }
        }
        uploaded()
        save(card, input(name = "Gold"))
        pay(plan)
        assertEquals(emptyList(), behindTheStopped())
        uploader.retry(outbox().first().position)
        uploaded()

        save(card, input(days = other))
        val phone = bought(card, 90_000_00, 3).second
        pay(phone)
        pay(plan)
        assertEquals(listOf("ConfirmOccurrence"), behindTheStopped())
        assertEquals(left(plan).size, 8)
        val stopped = outbox().first()
        assertTrue(uploader.discard(stopped.position, uploader.givenUpWith(stopped.position)!!.map { it.position }))
        assertEquals(listOf("RecordTransaction", "ConfirmOccurrence"), outbox().map { it.type })
    }
}
