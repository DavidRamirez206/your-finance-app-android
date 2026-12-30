package com.yourfinanceapp.app.planned

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.core.sync.ChangeDownloader
import com.yourfinanceapp.app.core.sync.ChangePage
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.OutboxUploader
import com.yourfinanceapp.app.core.sync.RemoteChange
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.support.FakeCommandApi
import com.yourfinanceapp.app.support.RecordingNotifier
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.CardCharging
import com.yourfinanceapp.rules.account.CardUse
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.interest.PlanMethod
import com.yourfinanceapp.rules.interest.PrepaidPlan
import com.yourfinanceapp.rules.interest.PrepayMode
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Before
import org.junit.Test

/** How a credit card charges what is paid in installments, without a connection (FR-ACC-033, FR-ACC-034, BR-ACC-037): the figures are those of the server. */
class CardChargingTest : DatabaseTest() {
    private data class Row(val due: String, val principal: Long, val interest: Long, val state: String) { val amount get() = principal + interest }

    private val down = CardCharging(PlanMethod.CONSTANT_PRINCIPAL)
    private val same = CardCharging(PlanMethod.FIXED_INSTALLMENT)

    @Before
    fun categories() = runBlocking { db.ledger().upsertCategory(CategoryEntity("cat-interest", null, "expense", null, "financial_expenses_loans_interest", "must", "cat_finance_loan_interest")) }

    private fun input(type: AccountType = AccountType.CREDIT_CARD, id: String? = null) = AccountInput(
        name = "Visa", description = "Visa", type = type, currency = "COP", color = "#2E7D32", creditLimitMinor = 1_000_000_000L.takeIf { type == AccountType.CREDIT_CARD },
        interestRate = BigDecimal("2").takeIf { type == AccountType.CREDIT_CARD }, rateType = RateType.MV.takeIf { type == AccountType.CREDIT_CARD },
        cashAdvanceRate = BigDecimal("2.5").takeIf { type == AccountType.CREDIT_CARD },
    ).let { if (id == null) it else it.copy(id = id) }

    /** At 2 % a month, and 2.5 % for cash advances. */
    private fun card(charging: CardCharging? = null): String = runBlocking { ok(accounts.create(input())).also { id -> charging?.let { ok(accounts.setCharging(id, it)) } } }

    private fun charge(card: String, charging: CardCharging, pendingToo: Boolean = false) = runBlocking { later(); accounts.setCharging(card, charging, pendingToo) }

    private fun purchase(card: String, amount: Long, installments: Int, interestFree: Boolean = false, interestInOne: Boolean = false): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD,
            installments = installments, interestFree = interestFree, interestInOne = interestInOne)))
    }

    private fun payment(origin: String): PlannedPaymentEntity = runBlocking { db.plans().payment(PlanIds.payment(PlanIds.forTransaction(origin)))!! }

    private fun rows(origin: String): List<Row> = runBlocking { db.plans().occurrencesOf(PlanIds.payment(PlanIds.forTransaction(origin))).map { Row(it.dueDate, it.principalMinor!!, it.interestMinor!!, it.state) } }

    private fun pending(origin: String) = rows(origin).filter { it.state == "pending" }

    private fun next(origin: String) = runBlocking { db.plans().occurrencesOf(payment(origin).id).first { it.state == "pending" }.id }

    private fun pay(origin: String, from: String, interest: Long? = null) = runBlocking { later(); transactions.confirmInstallment(next(origin), from, null, interest) }

    private fun prepay(origin: String, from: String, amount: Long, mode: PrepayMode = PrepayMode.FEWER) = runBlocking { later(); transactions.prepayInstallments(payment(origin).id, from, amount, mode) }

    private fun delete(id: String) = runBlocking { later(); ok(transactions.delete(id)) }

    private fun reason(result: RuleResult<*>) = assertIs<RuleResult.Rejected>(result).violation.let { "${it.ruleId}.${it.detail}" }

    @Test
    fun `AC-ACC-014-11 AC-ACC-034-04 a card that never said it charges the same every month, and what was there still goes down`() {
        val card = card(down)
        val before = purchase(card, 1_200_000_00, 3)
        ok(charge(card, CardCharging()))
        val tv = purchase(card, 600_000_00, 6)
        assertEquals(List(5) { 107_115_49L } + 107_115_46L, rows(tv).map { it.amount })
        assertEquals(95_115_49L to 12_000_00L, rows(tv).first().let { it.principal to it.interest })
        assertEquals(42_692_91L, rows(tv).sumOf { it.interest })
        assertEquals(107_115_49L, payment(tv).amountMinor)
        assertEquals(listOf(424_000_00L, 416_000_00L, 408_000_00L), rows(before).map { it.amount })
    }

    @Test
    fun `AC-ACC-014-12 AC-ACC-014-13 the first payment of a purchase has no interest, and that of a cash advance does`() = runBlocking {
        val card = card(same.copy(firstInterestFree = true))
        val wallet = account("Wallet")
        val tv = purchase(card, 600_000_00, 6)
        assertEquals(listOf(95_115_49L to 0L, 119_115_49L to 22_097_69L, 107_115_49L to 8_157_33L), rows(tv).take(3).map { it.amount to it.interest })
        assertEquals(42_692_91L to true, rows(tv).sumOf { it.interest } to payment(tv).planFirstInterestFree)
        later()
        val advance = ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 400_000_00, sourceAccountId = card, destinationAccountId = wallet, paymentMethod = PaymentMethod.BANK_TRANSFER, installments = 36)))
        assertEquals(16_980_63L to 10_000_00L, rows(advance).first().let { it.amount to it.interest })
        assertEquals(false, payment(advance).planFirstInterestFree)
        // AC-ACC-033-04: one in a single installment with interest, and one free of interest, are as in any card.
        assertEquals(listOf(306_000_00L), rows(purchase(card, 300_000_00, 1, interestInOne = true)).map { it.amount })
        assertEquals(List(3) { 100_000_00L to 0L }, rows(purchase(card, 300_000_00, 3, interestFree = true)).map { it.amount to it.interest })
    }

    @Test
    fun `AC-ACC-033-03 only an enabled credit card, from 1 to 60 installments, and nothing is kept of what is refused`() = runBlocking {
        val card = card()
        val savings = account("Savings", AccountType.SAVINGS)
        val commands = outbox().size
        for (use in CardUse.entries) for (n in listOf(0, 61)) assertEquals("BR-ACC-037.installments", reason(charge(card, CardCharging().remember(use, n))))
        assertEquals("BR-ACC-037.credit_card_only", reason(charge(savings, CardCharging(interestInOne = true))))
        assertEquals("BR-XCT-008", rule(charge("gone", same)))
        assertEquals(CardCharging() to commands, db.ledger().account(card)!!.charging to outbox().size)
        for (use in CardUse.entries) for (n in listOf(1, 60)) ok(charge(card, CardCharging().remember(use, n)))
        ok(charge(card, CardCharging(advanceInstallments = 36, interestInOne = true)))
        ok(accounts.disable(card))
        assertEquals("BR-ACC-026.disabled", reason(charge(card, same)))
        ok(accounts.enable(card))
        // Changing the card keeps it; what is no longer a credit card has none.
        ok(accounts.update(input(id = card).copy(name = "Visa Gold")))
        assertEquals(CardCharging(advanceInstallments = 36, interestInOne = true), db.ledger().account(card)!!.charging)
        ok(accounts.update(input(AccountType.SAVINGS, card)))
        assertEquals(CardCharging(), db.ledger().account(card)!!.charging)
    }

    @Test
    fun `AC-ACC-033-05 AC-ACC-033-06 what comes next, or also what is pending, and the server is told`() = runBlocking {
        val card = card(down)
        val checking = account("Checking", AccountType.CHECKING, 900_000_000)
        val laptop = purchase(card, 1_200_000_00, 12)
        val free = purchase(card, 400_000_00, 4, interestFree = true)
        repeat(3) { ok(pay(laptop, checking)) }
        val before = rows(laptop)
        ok(charge(card, same))
        assertEquals(before, rows(laptop))
        assertEquals(1, accounts.chargeable(card).size)
        val sent = Json.parseToJsonElement(outbox().last().also { assertEquals("SetCardCharging" to card, it.type to it.entityId) }.payload).jsonObject
        assertEquals(listOf(card, "fixed_installment", "false", "null", "null", "null", "false", "false"),
            listOf("id", "method", "firstInterestFree", "advanceInstallments", "abroadInstallments", "purchaseInstallments", "interestInOne", "pendingToo").map { sent.getValue(it).jsonPrimitive.content })
        assertEquals(PlanMethod.CONSTANT_PRINCIPAL.code, payment(laptop).planMethod)
        assertEquals(118_000_00L + 100_000_00L, db.plans().nextInstallmentsMinor(card))

        val owed = balance(card)
        ok(charge(card, same, pendingToo = true))
        assertEquals("true", Json.parseToJsonElement(outbox().last().payload).jsonObject.getValue("pendingToo").jsonPrimitive.content)
        val after = rows(laptop)
        assertEquals(before.take(3), after.take(3))
        assertEquals(before.map { it.due }, after.map { it.due })
        assertEquals(List(8) { 110_263_89L } + 110_263_92L, after.drop(3).map { it.amount })
        assertEquals(900_000_00L, after.drop(3).sumOf { it.principal })
        assertEquals(PlanMethod.FIXED_INSTALLMENT.code to 110_263_89L, payment(laptop).let { it.planMethod to it.amountMinor })
        assertEquals(List(4) { 100_000_00L to 0L }, rows(free).map { it.amount to it.interest })
        assertEquals(110_263_89L + 100_000_00L, db.plans().nextInstallmentsMinor(card))
        assertEquals(owed, balance(card))
        ok(pay(laptop, checking))
        assertEquals(owed + 110_263_89L - 18_000_00L, balance(card))
    }

    @Test
    fun `AC-ACC-033-07 what a payment ahead and a refund replaced returns charged in the new way`() = runBlocking {
        val card = card(down)
        val checking = account("Checking", AccountType.CHECKING, 900_000_000)
        val laptop = purchase(card, 1_200_000_00, 12)
        repeat(3) { ok(pay(laptop, checking)) }
        val ahead = ok(prepay(laptop, checking, 200_000_00))
        later()
        val back = ok(transactions.refund(laptop, 70_000_00))
        assertEquals(List(7) { 90_000_00L }, pending(laptop).map { it.principal })

        ok(charge(card, same, pendingToo = true))
        assertEquals(7 to 630_000_00L, pending(laptop).let { left -> left.size to left.sumOf { it.principal } })
        assertEquals(1, pending(laptop).dropLast(1).map { it.amount }.distinct().size)
        val kept = PrepaidPlan.decode(db.ledger().transaction(ahead)!!.prepaidPlan).single()
        assertEquals(110_263_89L to List(8) { 110_263_89L } + 110_263_92L, kept.amountMinor to kept.installments.map { it.amountMinor })

        delete(back)
        assertEquals(7 to 700_000_00L, pending(laptop).let { left -> left.size to left.sumOf { it.principal } })
        delete(ahead)
        assertEquals(List(8) { 110_263_89L } + 110_263_92L, rows(laptop).drop(3).map { it.amount })
        // Everything paid ahead leaves nothing pending, and what returns has the new way too.
        val all = ok(prepay(laptop, checking, 900_000_00))
        assertTrue(accounts.chargeable(card).isEmpty())
        ok(charge(card, down, pendingToo = true))
        delete(all)
        assertEquals(listOf(118_000_00L, 116_000_00L), rows(laptop).drop(3).take(2).map { it.amount })
    }

    @Test
    fun `AC-ACC-024-10 a purchase with equal installments is paid ahead in the two ways`() = runBlocking {
        val card = card()
        val checking = account("Checking", AccountType.CHECKING, 900_000_000)
        val tv = purchase(card, 600_000_00, 6)
        ok(pay(tv, checking))
        val interest = pending(tv).sumOf { it.interest }
        val fewer = ok(prepay(tv, checking, 200_000_00))
        assertEquals(listOf(107_115_49L, 107_115_49L, 102_845_12L), pending(tv).map { it.amount })
        assertEquals(18_501_32L, interest - pending(tv).sumOf { it.interest })
        delete(fewer)
        ok(prepay(tv, checking, 200_000_00, PrepayMode.LOWER))
        assertEquals(5 to List(4) { 64_683_81L }, pending(tv).let { left -> left.size to left.dropLast(1).map { it.amount } })
        assertEquals(12_158_38L, interest - pending(tv).sumOf { it.interest })
    }

    @Test
    fun `AC-ACC-024-11 the interest of the first month that was waiting is paid alone, and returns when it is deleted`() = runBlocking {
        val card = card(CardCharging(firstInterestFree = true))
        val checking = account("Checking", AccountType.CHECKING, 900_000_000)
        val dollars = account("Dollars", AccountType.SAVINGS, 500_00, "USD")
        val tv = purchase(card, 600_000_00, 6)
        ok(pay(tv, checking))
        val some = ok(prepay(tv, checking, 200_000_00, PrepayMode.LOWER))
        assertEquals(6_097_69L + 12_000_00L, rows(tv)[1].interest)
        delete(some)
        val all = ok(prepay(tv, checking, 504_884_51))
        assertEquals(listOf(0L to 12_000_00L), pending(tv).map { it.principal to it.interest })
        assertEquals(0L, balance(card))
        assertEquals("BR-ACC-029.nothing_pending", reason(prepay(tv, checking, 1)))

        // From an account in another currency only the interest is converted, and there is no transfer.
        assertEquals("BR-PLN-010", rule(pay(tv, dollars)))
        val occurrence = next(tv)
        ok(pay(tv, dollars, interest = 3_00))
        val paid = db.ledger().installmentTransactions(occurrence).single()
        assertEquals(listOf("expense", 3_00L, "cat-interest", paid.id), listOf(paid.type, paid.amountMinor, paid.categoryId, db.plans().occurrence(occurrence)!!.transactionId))
        assertEquals(497_00L to 0, balance(dollars) to pending(tv).size)
        delete(paid.id)
        assertEquals(listOf(0L to 12_000_00L), pending(tv).map { it.principal to it.interest })
        assertEquals(500_00L, balance(dollars))
        delete(all)
        assertEquals(22_097_69L, rows(tv)[1].interest)
    }

    @Test
    fun `BR-XCT-005 giving up the payment of only interest that the server refused returns the money`() = runBlocking {
        val card = card(CardCharging(firstInterestFree = true))
        val checking = account("Checking", AccountType.CHECKING, 900_000_000)
        val tv = purchase(card, 600_000_00, 6)
        ok(pay(tv, checking))
        ok(prepay(tv, checking, 504_884_51))
        val money = balance(checking)
        ok(pay(tv, checking))
        assertEquals(money - 12_000_00L, balance(checking))
        val api = FakeCommandApi()
        val uploader = OutboxUploader(db, api, RecordingNotifier())
        api.willAnswer(*Array(outbox().size - 1) { CommandResult.Accepted }, CommandResult.Rejected("BR-ACC-004", "error.br_acc_004"))
        uploader.upload()
        uploader.discard(outbox().single().position)
        assertEquals(money, balance(checking))
        assertEquals(listOf(0L to 12_000_00L), pending(tv).map { it.principal to it.interest })
    }

    @Test
    fun `BR-ACC-037 how the card and each plan charge is downloaded, and without it nothing is said`() = runBlocking {
        fun change(table: String, version: Long, json: String) = RemoteChange(table, version, Json.parseToJsonElement(json).jsonObject)
        fun card(more: String) = """{"id":"a-1","name":"Visa","description":"Visa","type":"credit_card","currency":"COP","color":"#2E7D32","initial_balance_minor":0,"balance_minor":0,"last_sequence":0,
            "excluded_from_statistics":false,"min_alert_enabled":false,"max_alert_enabled":false,"credit_limit_minor":100,"interest_rate":"2","rate_type":"mv"$more}"""
        fun plan(more: String) = """{"id":"p-1","type":"expense","name":"Visa","category_id":"cat-interest","account_id":"a-1","amount_minor":100,"currency":"COP","payment_method":"bank_transfer",
            "payment_date":"2026-04-10","installment_plan_id":"i-1","plan_rate":"0.02","plan_method":"fixed_installment"$more}"""
        var page = ChangePage(listOf(change("account", 3, card("""
            ,"installment_method":"constant_principal","first_interest_free":true,"advance_installments":36,"abroad_installments":24,"purchase_installments":2,"interest_in_one":true""")),
            change("planned_payment", 4, plan(""","plan_first_interest_free":true"""))), emptyList(), 4, false)
        val downloader = ChangeDownloader(db) { since -> page.takeIf { since < it.cursor } ?: ChangePage(emptyList(), emptyList(), since, false) }
        assertTrue(downloader.download())
        assertEquals(CardCharging(PlanMethod.CONSTANT_PRINCIPAL, true, 36, 24, 2, true), db.ledger().account("a-1")!!.charging)
        assertEquals(true, db.plans().payment("p-1")!!.terms!!.firstInterestFree)
        // A server from before says nothing about it.
        page = ChangePage(listOf(change("account", 6, card("")), change("planned_payment", 7, plan(""))), emptyList(), 7, false)
        assertTrue(downloader.download())
        assertEquals(CardCharging(), db.ledger().account("a-1")!!.charging)
        assertEquals(false, db.plans().payment("p-1")!!.terms!!.firstInterestFree)
        assertNull(db.plans().payment("p-1")!!.copy(planRate = null).terms)
    }
}
