package com.yourfinanceapp.app.ui.transactions

import com.yourfinanceapp.rules.RuleResult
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
    fun `FR-TRX-003 BR-TRX-002 a transfer between currencies asks for the amount received`() {
        val form = TransactionForm(NumberFormat.COMMA_DOT, "a1")
        form.choose(TransactionType.TRANSFER)
        form.toAccountId = "a2"
        assertTrue(form.needsReceived(options))
        form.type("4", "0", "0", "0")
        assertEquals("the destination amount is required", (form.input(options) as RuleResult.Rejected).violation.detail)
        form.target = AmountTarget.RECEIVED
        form.type("1")
        val input = (form.input(options) as RuleResult.Ok).value
        assertEquals("a1", input.sourceAccountId)
        assertEquals("a2", input.destinationAccountId)
        assertEquals(100L, input.destinationAmountMinor)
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
    fun `DEC-179 the amount received between currencies is the converted one, not typed`() {
        val form = TransactionForm(NumberFormat.COMMA_DOT, "a1")
        form.choose(TransactionType.TRANSFER)
        form.toAccountId = "a2"
        form.type("4", "1", "0", "0")
        form.setConverted(100)
        assertEquals("1.00", form.received)
        assertEquals(100L, (form.input(options) as RuleResult.Ok).value.destinationAmountMinor)
        // Without a stored rate there is nothing to send, and the rule says the amount is missing.
        form.setConverted(null)
        assertEquals("BR-TRX-002", (form.input(options) as RuleResult.Rejected).violation.ruleId)
    }

    @Test
    fun `DEC-173 a card purchase in another currency is recorded converted, and a cash advance takes installments`() {
        val form = TransactionForm(NumberFormat.COMMA_DOT, "a3")
        form.type("5", "0")
        form.purchaseCurrency = "USD"
        assertTrue(form.foreignPurchase(options))
        // Without a stored rate it cannot be recorded.
        assertEquals("BR-TRX-002", (form.input(options) as RuleResult.Rejected).violation.ruleId)
        form.purchaseConverted = 20_500_000
        assertEquals(20_500_000L, (form.input(options) as RuleResult.Ok).value.amountMinor)
        // In the card's own currency nothing is converted.
        form.purchaseCurrency = null
        assertEquals(5_000L, (form.input(options) as RuleResult.Ok).value.amountMinor)
        // A cash advance (a transfer out of the card) offers installments too.
        form.choose(TransactionType.TRANSFER)
        assertTrue(form.allowsInstallments(options))
    }
}

