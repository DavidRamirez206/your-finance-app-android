package com.yourfinanceapp.app.accounts

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.accounts.domain.CardDebtUseCases
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.OnlineCommands
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.sync.UploadOutcome
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.transactions.domain.CardPaymentInput
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.transactions.domain.TransactionUseCases
import com.yourfinanceapp.app.ui.home.AmountIn
import com.yourfinanceapp.app.ui.sync.GiveUpQuestion
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.Billed
import com.yourfinanceapp.rules.account.CardBilling
import com.yourfinanceapp.rules.account.CardBook
import com.yourfinanceapp.rules.account.CardCost
import com.yourfinanceapp.rules.account.CardPay
import com.yourfinanceapp.rules.account.CardPaymentIds
import com.yourfinanceapp.rules.account.CardPayments
import com.yourfinanceapp.rules.account.InstallmentsChange
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.interest.PrepaidPlan
import com.yourfinanceapp.rules.interest.PrepayMode
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Before
import org.junit.Test

/** A credit card paid whole without a connection (FR-ACC-042, BR-ACC-044, BR-ACC-045): the figures are those of the server. */
class CardPaymentTest : SharedThingsTest() {
    private data class Row(val due: String, val principal: Long, val interest: Long, val state: String) { val amount get() = principal + interest }

    private val cardDebts by lazy { CardDebtUseCases(db, Outbox(db.outbox()), clock) }
    private lateinit var checking: String
    private lateinit var card: String
    private lateinit var laptop: String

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

    private fun on(day: String) { deviceNow = Instant.parse("${day}T15:00:00Z") }

    private fun card(name: String): String = runBlocking {
        ok(accounts.create(AccountInput(name = name, description = name, type = AccountType.CREDIT_CARD, currency = "COP", color = "#2E7D32", creditLimitMinor = 5_000_000_00,
            interestRate = BigDecimal("2"), rateType = RateType.MV, cashAdvanceRate = BigDecimal("2.5"), cutoffDay = 15, paymentDay = 5)))
    }

    private fun bought(amount: Long, installments: Int = 1, free: Boolean = false): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD, installments = installments, interestFree = free)))
    }

    private fun moved(from: String, to: String, amount: Long, installments: Int = 1): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = amount, sourceAccountId = from, destinationAccountId = to, paymentMethod = PaymentMethod.BANK_TRANSFER, installments = installments)))
    }

    private fun advance(): String = moved(card, account("Savings", AccountType.SAVINGS), 100_000_00, 36)

    private fun planOf(purchase: String) = PlanIds.payment(PlanIds.forTransaction(purchase))
    private fun rows(purchase: String = laptop): List<Row> = runBlocking { db.plans().occurrencesOf(planOf(purchase)).map { Row(it.dueDate, it.principalMinor!!, it.interestMinor!!, it.state) } }
    private fun left(purchase: String = laptop) = rows(purchase).filter { it.state == "pending" }
    private fun installment(purchase: String) = runBlocking { later(); ok(transactions.confirmInstallment(db.plans().occurrencesOf(planOf(purchase)).first { it.state == "pending" }.id, checking)) }

    private fun book(): CardBook = runBlocking { accounts.cardBook(card)!! }
    private fun asked() = book().payments.first().amountMinor
    private fun balances() = balance(checking) to balance(card)
    /** All that a payment changes, or gives back when it is gone. */
    private fun all() = listOf(rows(), balances(), book().cost, book().payments)

    private fun pay(amount: Long, mode: PrepayMode = PrepayMode.FEWER, first: String? = null, from: String = checking, asked: Long = asked(), transfer: Long? = null, interest: Long? = null, cases: TransactionUseCases = transactions, billed: Billed? = null): RuleResult<String> =
        runBlocking { later(); cases.payCard(CardPaymentInput(card, from, CardPay(amount, mode, first, billed), asked, transfer, interest)) }
    /** [amount], which is what the bank asked for: as the sheet takes it. */
    private fun charged(amount: Long, from: String = checking, transfer: Long? = null, interest: Long? = null): String =
        ok(pay(amount, from = from, transfer = transfer, interest = interest, billed = CardBilling.read(book(), amount)!!.billed))
    private fun told(name: String) = Json.parseToJsonElement(outbox().last { it.type == "PayCard" }.payload).jsonObject.getValue(name).let { if (it is JsonNull) null else (it as JsonPrimitive).content }
    private fun delete(id: String) = runBlocking { later(); transactions.delete(id) }
    private fun reason(result: RuleResult<*>) = assertIs<RuleResult.Rejected>(result, result.toString()).violation.let { "${it.ruleId}.${it.detail}" }
    /** What the last payment recorded, in order: its kind, the account it leaves or is charged to, and its amount. */
    private fun recorded(payment: String = outbox().last { it.type == "PayCard" }.entityId): List<String> = runBlocking {
        db.ledger().installmentTransactions(payment).map { "${it.type} ${db.ledger().account((it.accountId ?: it.sourceAccountId)!!)!!.name} ${it.amountMinor}" }
    }

    @Test
    fun `AC-ACC-042-19 AC-ACC-042-02 the device has the new figures at once and tells the server what the user saw`() = runBlocking<Unit> {
        val advance = advance()
        bought(100_000_00)
        on("2026-12-20")
        assertEquals(154_245_16, asked())
        val transfer = ok(pay(154_245_16))
        val sent = outbox().last()
        assertEquals("PayCard" to CardPaymentIds.transfer(sent.entityId), sent.type to transfer)
        val told = Json.parseToJsonElement(sent.payload).jsonObject
        assertEquals(
            mapOf("id" to sent.entityId, "accountId" to card, "payingAccountId" to checking, "amountMinor" to "15424516", "askedMinor" to "15424516", "mode" to "fewer"),
            told.filterValues { it !is JsonNull }.mapValues { (it.value as JsonPrimitive).content },
        )
        assertEquals(listOf("transfer Checking 14276257", "expense Checking 1148259"), recorded())
        assertEquals(1_000_000_00L - 154_245_16 to -408_111_84L - 98_254_84, balances())
        for (purchase in listOf(laptop, advance)) {
            val paid = db.plans().occurrencesOf(planOf(purchase)).single { it.dueDate == "2027-01-05" }
            assertEquals("confirmed" to transfer, paid.state to paid.transactionId)
        }
        val interest = db.ledger().transaction(CardPaymentIds.interest(sent.entityId))!!
        assertEquals(listOf("cat-interest", "installment", sent.entityId, null), listOf(interest.categoryId, interest.origin, interest.originRef, interest.prepaidPlan))
        assertEquals(20_362_19 + 11_482_59, book().cost.paidInterestMinor)
        assertEquals(54_245_16, asked())
        // What is bought next is in the statement after it.
        bought(100_000_00)
        assertEquals(154_245_16, asked())
        assertEquals(listOf("PayCard", "RecordTransaction"), outbox().takeLast(2).map { it.type })
    }

    @Test
    fun `AC-ACC-042-03 AC-ACC-042-17 everything today, and back again from any of its movements`() = runBlocking<Unit> {
        on("2026-12-16"); bought(30_000_00)
        on("2026-12-20")
        val before = all()
        assertEquals(488_111_84, CardPayments.everythingMinor(book()))
        val transfer = ok(pay(488_111_84))
        assertEquals(1_000_000_00L - 488_111_84 to 0L, balances())
        assertEquals(CardCost(0, 0, 0, 0, 0) to emptyList(), book().let { it.cost to it.payments })
        assertEquals(List(3) { "confirmed" }, rows().map { it.state })
        assertEquals("BR-ACC-044.changed", reason(pay(1, asked = 1)), "there is nothing to pay")
        val interest = recorded().size.let { db.ledger().installmentTransactions(outbox().last().entityId).last().id }
        // It is offered on each of them, and any of them takes the whole payment.
        for (id in listOf(transfer, interest)) assertEquals(true to false, transactions.actions(id).let { it.delete to it.fullEdit })
        ok(delete(interest))
        assertEquals(before, all())
        assertEquals(emptyList(), recorded())
        assertEquals("BR-XCT-008", rule(delete(transfer)))
        // Something later in one of its accounts keeps it.
        val again = ok(pay(488_111_84))
        moved(checking, account("Wallet"), 1_00)
        assertEquals(false, transactions.actions(again).delete)
        assertEquals("BR-PLN-013", rule(delete(again)))
        assertEquals(0L, balance(card))
    }

    @Test
    fun `AC-ACC-042-21 AC-ACC-042-22 AC-ACC-042-26 less than what it asks for, back again and what is missing with the next one`() = runBlocking<Unit> {
        on("2026-12-20")
        val before = all()
        val part = ok(pay(30_000_00))
        assertEquals(listOf("transfer Checking 2101741", "expense Checking 898259"), recorded())
        assertEquals(1_000_000_00L - 30_000_00 to -428_111_84L, balances())
        assertEquals("confirmed", rows()[2].state)
        assertEquals(listOf(20_000_00L, 50_000_00L), book().payments.take(2).map { it.amountMinor })
        assertEquals(CardCost(428_111_84, 71_232_94, 29_344_78, 0, 470_000_00), book().cost)
        ok(delete(part))
        assertEquals(before, all())
        ok(pay(30_000_00))
        on("2027-01-20")
        assertEquals(70_000_00, asked())
        ok(pay(70_000_00))
        assertEquals(listOf("transfer Checking 6183776", "expense Checking 816224"), recorded())
        assertEquals(-366_274_08L to 50_000_00L, balance(card) to asked())
    }

    @Test
    fun `AC-ACC-042-23 not even the interest`() = runBlocking<Unit> {
        on("2026-12-20")
        val before = rows()
        ok(pay(5_000_00))
        assertEquals(listOf("transfer Checking 500000") to before, recorded() to rows())
        ok(pay(10_000_00))
        assertEquals(listOf("transfer Checking 101741", "expense Checking 898259"), recorded())
        assertEquals("confirmed" to 35_000_00L, rows()[2].state to asked())
    }

    @Test
    fun `AC-ACC-042-28 something bought after the cut keeps its own payment`() = runBlocking<Unit> {
        fun next() = book().payments.take(2).map { it.amountMinor to it.date.toString() }
        on("2026-12-16"); bought(100_000_00)
        on("2026-12-20")
        val before = all()
        val little = ok(pay(5_000_00))
        assertEquals(listOf(45_000_00L to "2027-01-05", 150_000_00L to "2027-02-05"), next())
        assertEquals("$card|500000|", db.ledger().transaction(little)!!.prepaidPlan)
        ok(delete(little))
        assertEquals(before, all())
        ok(pay(50_000_00))
        assertNull(db.ledger().transaction(CardPaymentIds.transfer(outbox().last().entityId))!!.prepaidPlan)
        assertEquals(150_000_00L to "2027-02-05", next().first())
        // What was paid of it is not asked for again, and comes back with its payment.
        val early = ok(pay(100_000_00, first = CardPayments.REST))
        assertEquals(50_000_00L to "2027-02-05", next().first())
        ok(delete(early))
        assertEquals(150_000_00L to "2027-02-05", next().first())
        // Once the next statement closes, it is part of it.
        ok(pay(100_000_00, first = CardPayments.REST))
        on("2027-01-16")
        assertEquals(50_000_00L to "2027-02-05", next().first())
    }

    @Test
    fun `AC-ACC-042-04 AC-ACC-042-05 more than what it asks for`() = runBlocking<Unit> {
        on("2026-12-20")
        val before = all()
        val sooner = ok(pay(150_000_00))
        assertEquals(List(6) { 50_000_00L } + 32_209_50L, left().map { it.amount })
        assertEquals(CardCost(308_111_84, 71_232_94, 29_344_78, 17_790_50, 332_209_50), book().cost)
        ok(delete(sooner))
        assertEquals(before, all())
        ok(pay(150_000_00, PrepayMode.LOWER))
        assertEquals(List(8) { 37_748_46L } + 37_748_44L, left().map { it.amount })
        assertEquals(37_748_46L, db.plans().payment(planOf(laptop))!!.amountMinor)
        assertEquals("lower", Json.parseToJsonElement(outbox().last().payload).jsonObject.getValue("mode").let { (it as JsonPrimitive).content })
        installment(laptop)
        assertEquals("BR-PLN-013", rule(delete(CardPaymentIds.transfer(outbox().last { it.type == "PayCard" }.entityId))))
    }

    @Test
    fun `AC-ACC-042-06 AC-ACC-042-07 AC-ACC-042-17 two debts that go down return together, with what changed since`() = runBlocking<Unit> {
        val advance = advance()
        on("2026-12-20")
        val before = all() + listOf(rows(advance))
        val payment = ok(pay(204_245_16))
        assertEquals(emptyList(), left(advance))
        assertEquals(List(7) { 50_000_00L } + 38_391_90L, left().map { it.amount })
        assertEquals(listOf(planOf(laptop), planOf(advance)).sorted(), PrepaidPlan.decode(db.ledger().transaction(payment)!!.prepaidPlan).map { it.paymentId }.sorted())
        later()
        ok(cardDebts.change(planOf(laptop), InstallmentsChange(8, interest = true, ratePercent = BigDecimal("1.9"))))
        ok(delete(payment))
        assertEquals(listOf(before[1], before[4]), listOf(balances(), rows(advance)))
        assertEquals(449_129_25, left().sumOf { it.principal })
        assertEquals(41_017_41L to 8_982_59L, left().first().let { it.principal to it.interest })
        // The one the user says.
        assertEquals("BR-ACC-044.debt", reason(pay(204_245_16, first = "gone")))
        ok(pay(204_245_16, first = planOf(laptop)))
        assertEquals(planOf(laptop), Json.parseToJsonElement(outbox().last().payload).jsonObject.getValue("first").let { (it as JsonPrimitive).content })
        assertEquals(35, left(advance).size)
        assertEquals(258_111_84, left().sumOf { it.principal })
    }

    @Test
    fun `AC-ACC-042-17 what is taken out of installments no longer returns, and the rest does`() = runBlocking<Unit> {
        val phone = bought(90_000_00, 3, free = true)
        on("2026-12-16"); val desk = bought(120_000_00, 12)
        on("2026-12-20")
        val payment = ok(pay(80_000_00 + 408_111_84 + 20_000_00, first = planOf(laptop)))
        assertEquals(100_000_00 to 60_000_00L, left(desk).sumOf { it.principal }.toInt() to left(phone).sumOf { it.principal })
        later()
        ok(cardDebts.takeBack(planOf(desk)))
        assertEquals(listOf(planOf(laptop)), PrepaidPlan.decode(db.ledger().transaction(payment)!!.prepaidPlan).map { it.paymentId })
        ok(delete(payment))
        assertEquals(449_129_25L to 90_000_00L, left().sumOf { it.principal } to left(phone).sumOf { it.principal })
        assertEquals(-449_129_25L - 90_000_00 - 120_000_00, balance(card))
        assertEquals(emptyList(), rows(desk))
        assertEquals(120_000_00, book().withoutInstallmentsMinor)
    }

    @Test
    fun `AC-ACC-042-13 what is in favor of the user pays first, and its interest is not something bought after the cut`() = runBlocking<Unit> {
        on("2026-12-20")
        moved(checking, card, 45_000_00)
        val before = all()
        val first = ok(pay(5_000_00))
        assertEquals(listOf("expense Checking 500000", "expense Visa 398259"), recorded())
        assertEquals(CardPaymentIds.interest(outbox().last().entityId), first)
        assertEquals(-408_111_84, balance(card))
        val old = ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 100_000_00, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD, occurredOn = java.time.LocalDate.parse("2026-12-14"))))
        assertEquals(100_000_00, asked())
        ok(delete(old))
        ok(delete(CardPaymentIds.cardInterest(outbox().last { it.type == "PayCard" }.entityId)))
        assertEquals(before, all())
    }

    @Test
    fun `AC-ACC-042-15 from another currency`() = runBlocking<Unit> {
        val dollars = account("Dollars", AccountType.SAVINGS, 100_00, currency = "USD")
        on("2026-12-20")
        assertEquals("BR-PLN-010", rule(pay(50_000_00, from = dollars)))
        val payment = ok(pay(50_000_00, from = dollars, transfer = 10_25, interest = 2_25))
        assertEquals(listOf("transfer Dollars 1025", "expense Dollars 225"), recorded())
        assertEquals(87_50L to -408_111_84L, balance(dollars) to balance(card))
        assertEquals(listOf("1025", "225"), Json.parseToJsonElement(outbox().last().payload).jsonObject.let { p -> listOf("paidTransferMinor", "paidInterestMinor").map { (p.getValue(it) as JsonPrimitive).content } })
        assertEquals(41_017_41L, db.ledger().transaction(payment)!!.destinationAmountMinor)
        assertEquals(8_982_59L to "COP", db.ledger().installmentTransactions(outbox().last().entityId).last().let { it.originalAmountMinor to it.originalCurrency })
        assertEquals("confirmed", db.plans().occurrencesOf(planOf(laptop))[2].also { assertTrue(it.effectiveRate != null) }.state)
    }

    @Test
    fun `AC-ACC-042-29 AC-ACC-042-30 AC-ACC-042-38 the bank charged another interest, and back again`() = runBlocking<Unit> {
        on("2026-12-20")
        val before = all()
        for ((amount, interest, expected) in listOf(Triple(52_000_00L, 10_982_59L, 73_232_94L), Triple(49_500_00L, 8_482_59L, 70_732_94L))) {
            charged(amount)
            assertEquals(listOf("transfer Checking 4101741", "expense Checking $interest"), recorded())
            assertEquals("${amount - 50_000_00}" to null, told("moreInterestMinor") to told("interestOnly"))
            assertEquals(Row("2027-01-05", 41_017_41, interest, "confirmed"), rows()[2])
            assertEquals(CardCost(408_111_84, expected, 20_362_19 + interest, 0, 450_000_00), book().cost)
            assertEquals(50_000_00L to "2027-02-05", book().payments.first().let { it.amountMinor to it.date.toString() })
            ok(delete(CardPaymentIds.interest(outbox().last { it.type == "PayCard" }.entityId)))
            assertEquals(before to emptyList(), all() to recorded())
        }
    }

    @Test
    fun `AC-ACC-042-31 AC-ACC-042-34 AC-ACC-042-38 the bank charged only the interest, and back again`() = runBlocking<Unit> {
        on("2026-12-20")
        val before = all()
        charged(8_982_59)
        assertEquals(listOf("expense Checking 898259"), recorded())
        assertEquals("0" to planOf(laptop), told("moreInterestMinor") to told("interestOnly"))
        assertEquals(CardCost(449_129_25, 80_215_53, 29_344_78, 0, 500_000_00), book().cost)
        assertEquals(listOf("2027-02-05", "2027-11-05", 10), left().let { listOf(it.first().due, it.last().due, it.size) })
        assertEquals(Row("2027-01-05", 0, 8_982_59, "confirmed"), rows()[2])
        ok(delete(CardPaymentIds.interest(outbox().last { it.type == "PayCard" }.entityId)))
        assertEquals(before, all())
        // With another debt, only the interest of that one.
        on("2026-12-21")
        val travel = ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 100_000_00, sourceAccountId = card, destinationAccountId = account("Savings", AccountType.SAVINGS), paymentMethod = PaymentMethod.BANK_TRANSFER, installments = 36, occurredOn = java.time.LocalDate.parse("2026-12-14"))))
        val both = listOf(all(), rows(travel))
        assertEquals(54_245_16, asked())
        val payment = charged(52_500_00)
        assertEquals(listOf("transfer Checking 4101741", "expense Checking 1148259"), recorded())
        assertEquals("0" to planOf(travel), told("moreInterestMinor") to told("interestOnly"))
        assertEquals(listOf(100_000_00L, 36, "2030-01-05", 9), left(travel).let { rows -> listOf(rows.sumOf { it.principal }, rows.size, rows.last().due, left().size) })
        ok(delete(payment))
        assertEquals(both, listOf(all(), rows(travel)))
    }

    @Test
    fun `AC-ACC-042-32 AC-ACC-042-38 AC-ACC-042-39 late interest is an expense of its own`() = runBlocking<Unit> {
        val dollars = account("Dollars", AccountType.SAVINGS, 100_00, currency = "USD")
        on("2027-01-20")
        val before = all()
        assertEquals(100_000_00, asked())
        charged(100_410_17)
        assertEquals(listOf("transfer Checking 8285517", "expense Checking 1714483", "expense Checking 41017"), recorded().sortedByDescending { it.split(' ').last().toLong() })
        val late = db.ledger().transaction(CardPaymentIds.lateInterest(outbox().last { it.type == "PayCard" }.entityId))!!
        assertEquals(listOf("cat-interest", "installment", checking, 410_17L), listOf(late.categoryId, late.origin, late.accountId, late.amountMinor))
        assertEquals(CardCost(366_274_08, 71_232_94, 37_507_02, 0, 400_000_00), book().cost)
        assertEquals(50_000_00, asked())
        ok(delete(late.id))
        assertEquals(before to emptyList(), all() to recorded())
        charged(100_410_17, from = dollars, transfer = 20_71, interest = 4_39)
        assertEquals(listOf("transfer Dollars 2071", "expense Dollars 429", "expense Dollars 10"), recorded().sortedByDescending { it.split(' ').last().toLong() })
        assertEquals(100_00L - 20_71 - 4_39 to -366_274_08L, balance(dollars) to balance(card))
    }

    @Test
    fun `AC-ACC-042-35 AC-ACC-042-36 AC-ACC-042-37 everything, what has no installments and what cannot be interest`() = runBlocking<Unit> {
        on("2026-12-20")
        val before = all()
        assertEquals("BR-ACC-046.not_interest", reason(pay(150_000_00, billed = Billed(100_000_00))))
        assertEquals("BR-ACC-046.interest_only", reason(pay(8_982_59, billed = Billed(0, "other"))))
        for (reason in listOf("not_interest", "interest_only")) assertTrue(UserMessages.hasOwnText("BR-ACC-046", reason), reason)
        assertEquals(before to 0, all() to outbox().count { it.type == "PayCard" })
        for ((amount, interest) in listOf(459_000_00L to 9_870_75L, 457_500_00L to 8_370_75L)) {
            val payment = charged(amount)
            assertEquals(listOf("transfer Checking 44912925", "expense Checking $interest"), recorded())
            assertEquals(CardCost(0, 0, 0, 0, 0) to emptyList(), book().let { it.cost to it.payments })
            ok(delete(payment))
            assertEquals(before, all())
        }
        on("2026-12-21")
        val other = card("Other")
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 100_000_00, accountId = other, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD, occurredOn = java.time.LocalDate.parse("2026-12-14"))))
        later()
        ok(transactions.payCard(CardPaymentInput(other, checking, CardPay(102_000_00, billed = Billed(2_000_00)), 100_000_00)))
        assertEquals(listOf("transfer Checking 10000000", "expense Checking 200000"), recorded())
        assertEquals(CardCost(0, 0, 0, 0, 0), accounts.cardBook(other)!!.cost)
    }

    @Test
    fun `AC-ACC-042-18 BR-ACC-045 what is not recorded changes nothing`() = runBlocking<Unit> {
        moved(checking, account("Wallet"), 960_000_00)
        on("2026-12-20")
        val before = all() to outbox().size
        // The transfer fits, and the interest does not.
        assertEquals("BR-ACC-004", rule(pay(50_000_00)))
        assertEquals("BR-ACC-044.changed", reason(pay(50_000_00, asked = 60_000_00)))
        assertEquals("BR-TRX-001", rule(pay(0)))
        assertEquals("BR-ACC-045.paying_account", reason(pay(50_000_00, from = card)))
        assertEquals("BR-ACC-045.paying_account", reason(pay(50_000_00, from = card("Other"))))
        for ((on, from) in listOf("gone" to checking, card to "gone")) assertEquals("BR-XCT-008", rule(transactions.payCard(CardPaymentInput(on, from, CardPay(50_000_00), 50_000_00))))
        assertEquals("BR-ACC-044.credit_card_only", reason(transactions.payCard(CardPaymentInput(checking, account("Cash"), CardPay(1), 1))))
        assertEquals(before.first, all())
        assertEquals(0, outbox().count { it.type == "PayCard" })
        for (reason in listOf("nothing", "debt", "terms", "changed")) assertTrue(UserMessages.hasOwnText("BR-ACC-044", reason), reason)
    }

    @Test
    fun `BR-ACC-022 BR-ACC-045 from a joint account it needs a connection, and so does deleting any of its movements`() = runBlocking<Unit> {
        val routed = TransactionUseCases(db, Outbox(db.outbox()), clock, DefaultCategoryNames { null }, online)
        on("2026-12-20")
        moved(checking, card, 45_000_00)
        ok(pay(5_000_00))
        val onCard = CardPaymentIds.cardInterest(outbox().last().entityId)
        db.outbox().deleteAll()
        member("account", checking, "me", "owner"); member("account", checking, "u-luis")
        val before = all()
        // Its interest on the card does not touch the joint account, but what goes with it does.
        later()
        ok(routed.delete(onCard))
        assertEquals(listOf(OnlineCommands.jointAccount(checking) to "DeleteTransaction"), api.sent.map { it.first to it.second.type })
        ok(routed.reclassify(onCard, "Bank", "cat-interest", emptyList()))
        assertEquals("ReclassifyTransaction", outbox().single().type)
        ok(pay(50_000_00, cases = routed))
        assertEquals(OnlineCommands.jointAccount(checking) to "PayCard", api.sent.last().let { it.first to it.second.type })
        isOnline = false
        assertEquals("BR-XCT-009", rule(pay(50_000_00, cases = routed)))
        assertEquals(before, all())
    }

    @Test
    fun `DEC-286 BR-ACC-045 a refused payment is given up whole, with what was done to it`() = runBlocking<Unit> {
        on("2026-12-20")
        assertEquals(UploadOutcome.DONE, uploader.upload())
        val before = all()
        ok(pay(150_000_00))
        val payment = outbox().single()
        later(); ok(transactions.reclassify(CardPaymentIds.interest(payment.entityId), "Bank", "cat-interest", emptyList()))
        moved(checking, account("Wallet"), 1_00)
        api.willAnswer(CommandResult.Rejected("BR-ACC-044", "error.br_acc_044.changed"))
        assertEquals(UploadOutcome.BLOCKED, uploader.upload())
        assertEquals(com.yourfinanceapp.app.R.string.msg_c_card_pay_changed, outbox().first().let { UserMessages.uploadReason(it.failureRuleId, it.failureMessageKey, failed = true) })
        assertTrue(db.ledger().installmentTransactions(payment.entityId).all { it.syncState == com.yourfinanceapp.app.core.db.SyncState.FAILED })
        val question = GiveUpQuestion(db, uploader) { it }
        assertEquals("Visa" to AmountIn(150_000_00, "COP"), question.describe(outbox().first()).let { it.name to it.amount })
        question.ask(payment.position)
        assertEquals(listOf("ReclassifyTransaction"), question.asked.value!!.dependents.map { it.type })
        assertTrue(question.accept())
        assertEquals(emptyList(), recorded(payment.entityId))
        assertNull(db.ledger().transaction(CardPaymentIds.transfer(payment.entityId)))
        assertEquals(listOf(before[0], before[2], before[3]), all().let { listOf(it[0], it[2], it[3]) })
        assertEquals(1_000_000_00L - 1_00 to -449_129_25L, balances())
    }

    @Test
    fun `DEC-286 the payment of a card goes with a refused purchase that it paid, or that it lowered`() = runBlocking<Unit> {
        on("2026-12-20")
        assertEquals(UploadOutcome.DONE, uploader.upload())
        val before = all()
        suspend fun refused(purchase: String) {
            api.willAnswer(CommandResult.Rejected("BR-ACC-004", null))
            assertEquals(UploadOutcome.BLOCKED, uploader.upload())
            val dependents = uploader.givenUpWith(outbox().first().position)!!
            assertEquals(purchase to listOf("PayCard"), outbox().first().entityId to dependents.map { it.type })
            assertTrue(uploader.discard(outbox().first().position, dependents.map { it.position }))
            assertEquals(before, all())
            assertEquals(0, outbox().size)
        }
        // Nothing of it was asked for yet: the payment only lowers it.
        val desk = bought(120_000_00, 3)
        ok(pay(60_000_00, first = planOf(desk)))
        refused(desk)
        val shelf = runBlocking {
            later()
            ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 120_000_00, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD, installments = 3, occurredOn = java.time.LocalDate.parse("2026-12-14"))))
        }
        ok(pay(asked()))
        refused(shelf)
    }
}
