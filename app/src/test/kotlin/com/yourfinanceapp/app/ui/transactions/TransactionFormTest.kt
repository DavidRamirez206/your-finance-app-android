package com.yourfinanceapp.app.ui.transactions

import com.yourfinanceapp.app.support.PlayedRates
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.CardCharging
import com.yourfinanceapp.rules.interest.PlanMethod
import com.yourfinanceapp.rules.ledger.OriginalAmount
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.money.NumberFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransactionFormTest {
    private val cop = AccountOption("a1", "Wallet", AccountType.CASH, "COP", "#2e7d32", 0)
    private val usd = AccountOption("a2", "Dollars", AccountType.SAVINGS, "USD", "#1565c0", 0)
    private val card = AccountOption("a3", "Visa", AccountType.CREDIT_CARD, "COP", "#000000", 0)
    private val options = TransactionOptions(accounts = listOf(cop, usd, card))
    private val rates = PlayedRates("COP" to "4000")

    private fun TransactionForm.type(vararg keys: String) = keys.forEach(::key)

    @Test
    fun `BR-XCT-001 the keypad types an expression, "=" evaluates it, delete and clear undo`() {
        val form = TransactionForm(NumberFormat.DOT_COMMA)
        form.type("1", "2", "+", "3", ",", "5")
        assertEquals("12+3,5", form.amount)
        assertEquals(1550L, form.preview())
        form.key(TransactionForm.EQUALS)
        assertEquals("15,50", form.amount)
        form.key(TransactionForm.DELETE)
        assertEquals("15,5", form.amount)
        form.key(TransactionForm.CLEAR)
        assertEquals("", form.amount)
        assertNull(form.preview())
    }

    @Test
    fun `BR-XCT-001 an expression stops growing at its limit`() {
        val form = TransactionForm(NumberFormat.COMMA_DOT)
        repeat(30) { form.key("1"); form.key("+") }
        assertEquals(TransactionForm.MAX_LENGTH, form.amount.length)
    }

    @Test
    fun `BR-TRX-001 an empty amount and a wrong expression are refused before anything is saved`() {
        val form = TransactionForm(NumberFormat.COMMA_DOT, "a1")
        assertEquals("BR-TRX-001", (form.input(options) as RuleResult.Rejected).violation.ruleId)
        form.type("5", "÷", "0")
        assertEquals("division by zero", (form.input(options) as RuleResult.Rejected).violation.detail)
    }

    @Test
    fun `FR-TRX-001 an expense carries its account, category and details`() {
        val form = TransactionForm(NumberFormat.COMMA_DOT, "a1")
        form.type("2", "5", "0", "0")
        form.categoryId = "c1"
        form.note = "  lunch  "
        form.method = PaymentMethod.CASH
        form.warrantyMonths = "12"
        form.warrantyProduct = "Phone"
        val input = (form.input(options) as RuleResult.Ok).value
        assertEquals(TransactionType.EXPENSE, input.type)
        assertEquals(250_000L, input.amountMinor)
        assertEquals("a1", input.accountId)
        assertEquals("c1", input.categoryId)
        assertEquals("lunch", input.note)
        assertEquals(12, input.warrantyMonths)
        assertEquals("Phone", input.warrantyProduct)
    }

    @Test
    fun `FR-TRX-003 a transfer between currencies arrives converted, never typed`() {
        val form = TransactionForm(NumberFormat.COMMA_DOT, "a1")
        form.choose(TransactionType.TRANSFER)
        form.toAccountId = "a2"
        assertEquals("COP" to "USD", form.conversion(options))
        form.type("4", "0", "0", "0")
        // Without a stored rate there is nothing to send, and the user is told why.
        assertEquals("no_rate", (form.input(options) as RuleResult.Rejected).violation.detail)
        val input = (form.input(options, rates.exchange("COP", "USD")) as RuleResult.Ok).value
        assertEquals("a1", input.sourceAccountId)
        assertEquals("a2", input.destinationAccountId)
        assertEquals(400_000L, input.amountMinor)
        assertEquals(100L, input.destinationAmountMinor)
        assertNull(input.original)
        assertNull(input.accountId)
        assertNull(input.categoryId)
    }

    @Test
    fun `FR-TRX-002 changing the type drops what no longer applies`() {
        val form = TransactionForm(NumberFormat.COMMA_DOT, "a1")
        form.categoryId = "c1"
        form.method = PaymentMethod.DEBIT_CARD
        form.warrantyMonths = "6"
        form.choose(TransactionType.INCOME)
        assertNull(form.categoryId)
        // AC-CAT-008-03: one that serves for both stays.
        val both = options.copy(categories = listOf(CategoryOption("c9", "Side job", TransactionType.INCOME, "cat_other_other", both = true)))
        form.categoryId = "c9"
        form.choose(TransactionType.EXPENSE, both)
        form.choose(TransactionType.INCOME, both)
        assertEquals("c9", form.categoryId)
        form.categoryId = null
        assertNull(form.method)
        assertEquals("", form.warrantyMonths)
        form.target = AmountTarget.GROSS
        form.type("9")
        form.choose(TransactionType.EXPENSE)
        assertEquals("", form.gross)
        assertEquals(AmountTarget.AMOUNT, form.target)
    }

    @Test
    fun `BR-TRX-022 installments only on a credit card expense`() {
        val form = TransactionForm(NumberFormat.COMMA_DOT, "a3")
        form.type("1", "0")
        form.installments = 6
        assertTrue(form.allowsInstallments(options))
        assertEquals(6, (form.input(options) as RuleResult.Ok).value.installments)
        form.accountId = "a1"
        assertFalse(form.allowsInstallments(options))
        assertEquals(1, (form.input(options) as RuleResult.Ok).value.installments)
    }

    @Test
    fun `FR-TRX-025 the latest transaction fills the form to be edited in every field`() {
        val form = TransactionForm(NumberFormat.DOT_COMMA)
        form.fill(
            com.yourfinanceapp.app.core.db.TransactionEntity(
                id = "t1", type = "expense", amountMinor = 1_250_050, currency = "COP", accountId = "a1", categoryId = "c1", note = "Lunch",
                counterpartyId = "p1", paymentMethod = "cash", warrantyMonths = 12, warrantyProduct = "Phone", recordedAt = 0, recordedZone = "UTC",
            ),
            listOf("t-a"),
        )
        assertEquals(com.yourfinanceapp.rules.ledger.TransactionType.EXPENSE, form.type)
        assertEquals("12500,50", form.amount)
        assertEquals("a1", form.accountId)
        assertEquals("c1", form.categoryId)
        assertEquals("Lunch", form.note)
        assertEquals(listOf("t-a"), form.tagIds.toList())
        assertEquals("p1", form.personId)
        assertEquals("12", form.warrantyMonths)
    }

    @Test
    fun `DEC-190 a gross amount computes the net amount from its operating costs and carries them`() {
        val form = TransactionForm(NumberFormat.COMMA_DOT, "a1")
        form.choose(TransactionType.INCOME)
        form.type("9", "9")
        form.target = AmountTarget.GROSS
        form.type("1", "0", "0", "0")
        form.costs.add(com.yourfinanceapp.rules.ledger.OperatingCost("Fuel", 15_000))
        form.costs.add(com.yourfinanceapp.rules.ledger.OperatingCost("Fees", 5_000))
        assertTrue(form.grossMode)
        assertEquals("800.00", form.shownAmount)
        val input = (form.input(options) as RuleResult.Ok).value
        assertEquals(80_000L, input.amountMinor)
        assertEquals(100_000L, input.grossAmountMinor)
        assertEquals(listOf("Fuel", "Fees"), input.operatingCosts.map { it.concept })
        // Costs that reach the gross amount leave no net amount.
        form.costs.add(com.yourfinanceapp.rules.ledger.OperatingCost("Rent", 80_000))
        assertEquals("BR-TRX-023", (form.input(options) as RuleResult.Rejected).violation.ruleId)
        // Without a gross amount the typed amount is used and no costs travel.
        form.key(TransactionForm.CLEAR)
        assertFalse(form.grossMode)
        val typed = (form.input(options) as RuleResult.Ok).value
        assertEquals(9_900L, typed.amountMinor)
        assertTrue(typed.operatingCosts.isEmpty())
        // Another type drops the costs.
        form.choose(TransactionType.EXPENSE)
        assertTrue(form.costs.isEmpty())
    }

    @Test
    fun `BR-TRX-027 an amount typed in another currency is recorded in the account's and keeps what was typed`() {
        val form = TransactionForm(NumberFormat.COMMA_DOT, "a3")
        form.type("5", "0")
        // The account's currency until another one is chosen; choosing the account's again is no choice.
        assertEquals("COP", form.amountCurrency(options))
        assertNull(form.conversion(options))
        form.typeIn("USD", options)
        assertEquals("USD" to "COP", form.conversion(options))
        assertEquals("no_rate", (form.input(options) as RuleResult.Rejected).violation.detail)
        // An exchange of other currencies, still there while the new one loads, is not used.
        assertEquals("no_rate", (form.input(options, rates.exchange("COP", "USD")) as RuleResult.Rejected).violation.detail)
        val input = (form.input(options, rates.exchange("USD", "COP")) as RuleResult.Ok).value
        assertEquals(20_000_000L, input.amountMinor)
        assertEquals(OriginalAmount(5_000, "USD"), input.original)
        form.typeIn("COP", options)
        assertNull(form.typedIn)
        val same = (form.input(options) as RuleResult.Ok).value
        assertEquals(5_000L, same.amountMinor)
        assertNull(same.original)
    }

    @Test
    fun `BR-TRX-027 a transfer and an income with a gross amount are in their account's currency`() {
        val form = TransactionForm(NumberFormat.COMMA_DOT, "a1")
        form.typeIn("USD", options)
        assertTrue(form.choosesCurrency)
        form.choose(TransactionType.TRANSFER)
        assertFalse(form.choosesCurrency)
        assertEquals("COP", form.amountCurrency(options))
        form.choose(TransactionType.INCOME)
        form.typeIn("USD", options)
        form.target = AmountTarget.GROSS
        form.type("9")
        assertFalse(form.choosesCurrency)
        assertEquals("COP", form.amountCurrency(options))
    }

    @Test
    fun `BR-TRX-022 a cash advance takes installments`() {
        val form = TransactionForm(NumberFormat.COMMA_DOT, "a3")
        form.choose(TransactionType.TRANSFER)
        assertTrue(form.allowsInstallments(options))
    }

    @Test
    fun `BR-TRX-027 an edited transaction keeps its rate while its amount and accounts stay`() {
        val stored = com.yourfinanceapp.app.core.db.TransactionEntity(
            id = "t1", type = "expense", amountMinor = 317, currency = "USD", accountId = "a2", categoryId = "c1", paymentMethod = "cash",
            recordedAt = 0, recordedZone = "UTC", originalAmountMinor = 1_300_000, originalCurrency = "COP",
        )
        val form = TransactionForm(NumberFormat.COMMA_DOT)
        form.fill(stored, emptyList())
        assertEquals("13000.00", form.amount)
        assertEquals("COP", form.amountCurrency(options))
        // Today's rate is another one (13,000 COP would be 3.25 USD), and what was recorded does not move.
        val current = rates.exchange("COP", "USD")
        assertEquals(317L, (form.input(options, current) as RuleResult.Ok).value.amountMinor)
        // With another amount it is converted again.
        form.key(TransactionForm.CLEAR)
        form.type("8", "0", "0", "0")
        assertEquals(200L, (form.input(options, current) as RuleResult.Ok).value.amountMinor)
    }

    @Test
    fun `BR-ACC-013 the installments shown before recording follow the amount in the card's currency and the day of the purchase`() {
        val card = AccountOption("v", "Visa", AccountType.CREDIT_CARD, "COP", "#000000", 0, creditLimitMinor = 2_000_000_00, purchaseRate = java.math.BigDecimal("0.02"))
        val some = TransactionOptions(accounts = listOf(card))
        val today = java.time.LocalDate.of(2026, 12, 10)
        val form = TransactionForm(NumberFormat.COMMA_DOT, "v")
        assertNull(form.installmentPlan(some, 500_000_00, null, today))
        form.installments = 2
        assertNull(form.installmentPlan(some, null, null, today))
        assertNull(form.installmentPlan(some, 0, null, today))
        assertEquals(listOf(257_524_75L to today.plusMonths(1), 257_524_76L to today.plusMonths(2)), form.installmentPlan(some, 500_000_00, null, today)!!.map { it.amountMinor to it.dueDate })
        // Typed in dollars: 125.00 at 4,000 is the same purchase.
        val dollars = com.yourfinanceapp.app.currencies.domain.Exchange("USD", "COP", com.yourfinanceapp.app.currencies.domain.DatedRate(java.math.BigDecimal("4000"), today))
        form.typedIn = "USD"
        assertEquals(listOf(257_524_75L, 257_524_76L), form.installmentPlan(some, 125_00, dollars, today)!!.map { it.amountMinor })
        // AC-ACC-014-01, AC-ACC-014-12: as the card says it charges.
        fun charged(charging: CardCharging) = TransactionOptions(accounts = listOf(card.copy(charging = charging)))
        assertEquals(listOf(260_000_00L, 255_000_00L), form.installmentPlan(charged(CardCharging(PlanMethod.CONSTANT_PRINCIPAL)), 125_00, dollars, today)!!.map { it.amountMinor })
        assertEquals(listOf(0L, 10_000_00L + 5_049_51L), form.installmentPlan(charged(CardCharging(firstInterestFree = true)), 125_00, dollars, today)!!.map { it.interestMinor })
        assertNull(form.installmentPlan(TransactionOptions(accounts = listOf(card.copy(purchaseRate = null))), 125_00, dollars, today))
        form.accountId = null
        assertNull(form.installmentPlan(some, 125_00, dollars, today))
    }

    private fun remembering(charging: CardCharging) =
        TransactionOptions(accounts = listOf(cop, usd, card.copy(purchaseRate = java.math.BigDecimal("0.02"), advanceRate = java.math.BigDecimal("0.025"), charging = charging)))
    private val remembers = CardCharging(advanceInstallments = 36, abroadInstallments = 24)

    @Test
    fun `AC-ACC-033-01 a card proposes the installments it remembers for what it is used for, and each one can be changed`() {
        val some = remembering(remembers)
        val form = TransactionForm(NumberFormat.COMMA_DOT, "a3")
        fun proposed() = form.apply { followAccounts(some) }.installments
        assertEquals(1, proposed())
        form.typedIn = "USD"
        assertEquals(24, proposed())
        form.choose(TransactionType.TRANSFER)
        form.toAccountId = "a1"
        assertEquals(36, proposed())
        form.installments = 12
        assertEquals(12, proposed())
        // That was for the cash advance: a purchase starts again with its own.
        form.choose(TransactionType.EXPENSE)
        assertEquals(1, proposed())
        form.typedIn = "USD"
        assertEquals(24, proposed())
        form.accountId = "a1"
        assertEquals(1, proposed())
    }

    @Test
    fun `AC-ACC-033-02 what the user says while recording can be kept for the card, when it is not what it remembers`() {
        val form = TransactionForm(NumberFormat.COMMA_DOT, "a3")
        fun kept(charging: CardCharging = CardCharging()) = remembering(charging).let { form.followAccounts(it); form.kept(it) }
        // The number of a purchase in the currency of the card is another each time; what is kept is its interest in one installment.
        form.installments = 6
        assertNull(kept())
        form.installments = 1
        assertNull(kept())
        form.interest = true
        assertEquals(CardCharging(interestInOne = true), kept())
        assertNull(kept(CardCharging(interestInOne = true)))
        form.interest = false
        assertEquals(CardCharging(), kept(CardCharging(interestInOne = true)))
        form.typedIn = "USD"
        form.installments = 24
        assertEquals(CardCharging(abroadInstallments = 24), kept())
        assertNull(kept(remembers))
        form.choose(TransactionType.TRANSFER)
        form.toAccountId = "a1"
        assertNull(kept())
        form.installments = 36
        assertEquals(CardCharging(advanceInstallments = 36), kept())
        form.installments = 12
        assertEquals(remembers.copy(advanceInstallments = 12), kept(remembers))
        form.accountId = "a2"
        assertNull(kept(remembers))
    }

    @Test
    fun `AC-ACC-033-04 a purchase in one installment starts with interest on a card that charges it`() {
        val some = remembering(CardCharging(interestInOne = true))
        val today = java.time.LocalDate.of(2026, 12, 10)
        val form = TransactionForm(NumberFormat.COMMA_DOT, "a3")
        fun input() = (form.input(some) as RuleResult.Ok).value
        "300000".forEach { form.key("$it") }
        form.followAccounts(some)
        assertTrue(form.interest)
        assertEquals(listOf(306_000_00L), form.installmentPlan(some, 300_000_00, null, today)!!.map { it.amountMinor })
        assertTrue(input().interestInOne)
        form.interest = false
        assertNull(form.installmentPlan(some, 300_000_00, null, today))
        assertFalse(input().interestInOne)
        // What was said of one installment is not said of several, nor the other way round.
        form.installments = 3
        assertTrue(form.interest)
        assertFalse(input().interestFree)
        form.interest = false
        assertTrue(input().interestFree)
        form.installments = 1
        assertFalse(form.interest)
        form.interest = true
        form.installments = 3
        assertFalse(form.interest)
    }

    @Test
    fun `BR-ACC-037 what is corrected or repeated keeps its installments and its interest, whatever the card remembers`() {
        val some = remembering(remembers.copy(interestInOne = true))
        fun stored(installments: Int, free: Boolean = false, one: Boolean = false) = com.yourfinanceapp.app.core.db.TransactionEntity(
            id = "t1", type = "expense", amountMinor = 317, currency = "COP", accountId = "a3", categoryId = "c1", paymentMethod = "credit_card",
            recordedAt = 0, recordedZone = "UTC", installments = installments, interestFree = free, interestInOne = one,
        )
        for (repeated in listOf(false, true)) for ((t, interest) in listOf(stored(1) to false, stored(1, one = true) to true, stored(6) to true, stored(6, free = true) to false)) {
            val form = TransactionForm(NumberFormat.COMMA_DOT)
            form.fill(t, emptyList())
            if (repeated) form.repeat()
            form.followAccounts(some)
            val input = (form.input(some) as RuleResult.Ok).value
            assertEquals(listOf(t.installments, interest, t.interestFree, t.interestInOne), listOf(form.installments, form.interest, input.interestFree, input.interestInOne))
            // Only a new movement says something of the next ones.
            if (!repeated) assertNull(form.kept(some))
        }
    }

    @Test
    fun `AC-ACC-037-05 how the next payments change is only said of a new movement with a credit card`() {
        val today = java.time.LocalDate.of(2026, 12, 20)
        val book = com.yourfinanceapp.rules.account.CardBook(-50_000_00, today = today)
        val some = options.copy(accounts = options.accounts.map { if (it.id == "a3") it.copy(book = book) else it })
        fun changes(form: TransactionForm, typed: Long? = 100_000_00) = form.paymentChanges(some, typed, null, today).map { it.beforeMinor to it.afterMinor }
        val form = TransactionForm(NumberFormat.COMMA_DOT, "a3")
        assertEquals(listOf(50_000_00L to 150_000_00L, 0L to 0L), changes(form))
        assertEquals(emptyList<Pair<Long, Long>>(), changes(form, typed = null) + changes(form, typed = 0))
        assertEquals(emptyList<Pair<Long, Long>>(), changes(TransactionForm(NumberFormat.COMMA_DOT, "a1")))
        val stored = com.yourfinanceapp.app.core.db.TransactionEntity(id = "t1", type = "expense", amountMinor = 317, currency = "COP", accountId = "a3", categoryId = "c1", paymentMethod = "credit_card", recordedAt = 0, recordedZone = "UTC")
        form.fill(stored, emptyList())
        assertEquals(emptyList<Pair<Long, Long>>(), changes(form))
        form.repeat()
        assertEquals(listOf(50_000_00L to 150_000_00L, 0L to 0L), changes(form))
    }

    private val bank = AccountOption("b", "Bank", AccountType.SAVINGS, "COP", "#1565c0", 0, debitCards = listOf(DebitCardOption("visa-debit", "Visa debit")))
    private val withCards = TransactionOptions(accounts = listOf(bank, AccountOption("p", "Payroll", AccountType.CHECKING, "COP", "#1565c0", 0, debitCards = listOf(DebitCardOption("payroll-debit", "Payroll debit"))),
        AccountOption("s", "Savings", AccountType.SAVINGS, "COP", "#1565c0", 0), AccountOption("w", "Wallet", AccountType.CASH, "COP", "#1565c0", 0)))

    @Test
    fun `AC-TRX-008-05 the method follows the account until the user picks another one it offers`() {
        val form = TransactionForm(NumberFormat.COMMA_DOT, "b")
        fun follow(account: String) = form.apply { accountId = account; followAccounts(withCards) }.method
        assertEquals(PaymentMethod.DEBIT_CARD, follow("b"))
        // What an account set or suggested is not carried to one that does not.
        assertNull(follow("s"))
        assertEquals(PaymentMethod.CASH, follow("w"))
        assertNull(follow("s"))
        assertEquals(PaymentMethod.DEBIT_CARD, follow("p"))
        // What the user picks stays wherever it is offered.
        form.method = PaymentMethod.BANK_TRANSFER
        assertEquals(PaymentMethod.BANK_TRANSFER, follow("b"))
        assertEquals(PaymentMethod.BANK_TRANSFER, follow("s"))
        assertEquals(PaymentMethod.CASH, follow("w"))
        // The card pays: an income has nothing suggested.
        form.choose(TransactionType.INCOME)
        assertNull(follow("b"))
    }

    @Test
    fun `AC-TRX-008-06 a movement being edited goes on with its method while it stays in its account`() {
        fun edit(method: String) = TransactionForm(NumberFormat.COMMA_DOT).apply {
            fill(com.yourfinanceapp.app.core.db.TransactionEntity("t", "expense", 1_000, "COP", accountId = "s", sourceAccountId = null, destinationAccountId = null, destinationAmountMinor = null, effectiveRate = null,
                categoryId = "c1", note = null, counterpartyId = null, paymentMethod = method, warrantyMonths = null, warrantyProduct = null, grossAmountMinor = null, installments = 1, origin = "manual",
                originRef = null, recordedAt = 0, recordedZone = "UTC"), emptyList())
            followAccounts(withCards)
        }
        // The card it was paid with is no longer registered, or the method is one that is not offered any more (DEC-178).
        for (method in listOf(PaymentMethod.DEBIT_CARD, PaymentMethod.WEB_PAYMENT)) {
            val form = edit(method.code)
            assertEquals(method, form.method)
            assertEquals(listOf(PaymentMethod.CASH, PaymentMethod.BANK_TRANSFER, method), form.methods(withCards))
            form.accountId = "w"
            form.followAccounts(withCards)
            assertEquals(PaymentMethod.CASH, form.method)
        }
        val income = edit("web_payment").apply { choose(TransactionType.INCOME); followAccounts(withCards) }
        assertEquals(listOf(PaymentMethod.CASH, PaymentMethod.BANK_TRANSFER), income.methods(withCards))
        assertNull(income.method)
    }

    @Test
    fun `BR-ACC-027 a savings, checking or general account without a card of the user offers to register one, also a joint one`() {
        assertEquals(listOf("s"), withCards.accounts.filter { it.takesDebitCard }.map { it.id })
        // DEC-247: each person of a joint account has their own card.
        assertEquals(true, withCards.accounts.first { it.id == "s" }.copy(mine = false).takesDebitCard)
    }

    @Test
    fun `BR-TRX-030 the form keeps the day it happened and gives it back when editing`() {
        val zone = "America/Bogota"
        fun at(text: String) = java.time.Instant.parse(text).toEpochMilli()
        val row = com.yourfinanceapp.app.core.db.TransactionEntity(id = "t", type = "expense", amountMinor = 1_000, currency = "COP", accountId = "a1", categoryId = "c1", paymentMethod = "cash",
            recordedAt = at("2026-12-10T15:00:00Z"), recordedZone = zone, occurredOn = "2026-12-04", happenedAt = at("2026-12-04T15:00:00Z"))
        val form = TransactionForm(NumberFormat.COMMA_DOT)
        form.fill(row, emptyList(), emptyList())
        val today = java.time.LocalDate.of(2026, 12, 20)
        assertEquals(java.time.LocalDate.of(2026, 12, 4), form.day(today))
        assertEquals(java.time.LocalDate.of(2026, 12, 10), form.recordedOn(today))
        assertEquals(java.time.LocalDate.of(2026, 12, 4), (form.input(options) as RuleResult.Ok).value.occurredOn)
        form.happenedOn(java.time.LocalDate.of(2026, 12, 10), today)
        assertNull((form.input(options) as RuleResult.Ok).value.occurredOn)
    }

    @Test
    fun `AC-TRX-030-01 a repeated movement is a new one of today with the same data`() {
        val at = java.time.Instant.parse("2026-12-10T15:00:00Z").toEpochMilli()
        val row = com.yourfinanceapp.app.core.db.TransactionEntity(id = "t", type = "expense", amountMinor = 1_000, currency = "COP", accountId = "a1", categoryId = "c1", paymentMethod = "cash", note = "Bus",
            recordedAt = at, recordedZone = "UTC", occurredOn = "2026-12-04")
        val form = TransactionForm(NumberFormat.COMMA_DOT).apply { fill(row, listOf("g1"), emptyList()); repeat() }
        val input = (form.input(options) as RuleResult.Ok).value
        assertNull(input.occurredOn)
        assertNull(form.stored)
        assertEquals(listOf<Any?>(1_000L, "a1", "c1", "Bus", listOf("g1")), listOf(input.amountMinor, input.accountId, input.categoryId, input.note, input.tagIds))
        // What is no longer offered is chosen again.
        form.keepOffered(TransactionOptions(accounts = listOf(usd)))
        assertNull(form.accountId)
        assertNull(form.categoryId)
    }
}
