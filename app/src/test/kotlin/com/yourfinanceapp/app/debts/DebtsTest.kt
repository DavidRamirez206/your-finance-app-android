package com.yourfinanceapp.app.debts

import com.yourfinanceapp.app.core.db.upsert
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.CurrencyEntity
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.counterparties.data.CounterpartyApi
import com.yourfinanceapp.app.counterparties.data.LinkAnswer
import com.yourfinanceapp.app.counterparties.domain.CounterpartyUseCases
import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.debts.domain.DebtRecordInput
import com.yourfinanceapp.app.debts.domain.DebtUseCases
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.debt.DebtAction
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.debt.DebtStatus
import com.yourfinanceapp.rules.ledger.AccountType
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Debts with persons on the device (FR-DBT-001 to FR-DBT-009). */
class DebtsTest : DatabaseTest() {
    private val debts by lazy { DebtUseCases(db, Outbox(db.outbox()), clock) }
    private val due = LocalDate.parse("2026-04-30")

    private fun person(first: String, last: String): String = "cp-$first".also { id ->
        runBlocking { db.counterparties().upsert(CounterpartyEntity(id, first, last)) }
    }

    private fun lend(account: String, amount: Long, counterparty: String, currency: String? = null, accountAmount: Long? = null): String = runBlocking {
        later()
        ok(debts.create(DebtInput(kind = DebtKind.LENT, counterpartyId = counterparty, accountId = account, amountMinor = amount, currency = currency, accountAmountMinor = accountAmount, dueDate = due)))
    }

    private fun borrow(account: String, amount: Long, counterparty: String): String = runBlocking {
        later()
        ok(debts.create(DebtInput(kind = DebtKind.BORROWED, counterpartyId = counterparty, accountId = account, amountMinor = amount, dueDate = due)))
    }

    private fun record(debt: String, action: DebtAction, account: String, amount: Long): Pair<String, RuleResult<String>> = runBlocking {
        later()
        val input = DebtRecordInput(debtId = debt, action = action, accountId = account, amountMinor = amount)
        input.transactionId to debts.addRecord(input)
    }

    private fun outstanding(debt: String): Long = runBlocking { db.debts().debt(debt)!!.outstandingMinor }

    private fun listed(status: DebtStatus, query: String = "", recentOnly: Boolean = false): List<String> =
        runBlocking { debts.observe(status, query = query, recentOnly = recentOnly).first().map { it.counterpartyName } }

    @Test
    fun `AC-DBT-001-01 lend`() = runBlocking {
        val wallet = account("Wallet", balance = 30_000_000)
        val debt = lend(wallet, 10_000_000, person("Luis", "Gómez"))
        assertEquals(20_000_000L, balance(wallet))
        val stored = db.debts().debt(debt)!!
        assertEquals(listOf<Any>(10_000_000L, "active"), listOf(stored.outstandingMinor, stored.status))
        val movement = db.ledger().transaction(stored.originTransactionId!!)!!
        // AC-DBT-001-08: no category or payment method.
        assertEquals(listOf<Any?>("debt", "expense", null, null), listOf(movement.origin, movement.type, movement.categoryId, movement.paymentMethod))
        assertEquals("CreateDebt", outbox().last().type)
    }

    @Test
    fun `AC-DBT-004-08 nothing is lent from a credit card nor received in one, and it can pay what is borrowed`() = runBlocking {
        val wallet = account("Wallet", balance = 30_000_000); val card = visa(balance = -5_000_000)
        val luis = person("Luis", "Gómez"); val debt = lend(wallet, 10_000_000, luis)
        fun refusal(answer: RuleResult<String>) = (answer as RuleResult.Rejected).violation.let { it.ruleId to it.detail }
        assertEquals("BR-DBT-009" to "credit_card", refusal(record(debt, DebtAction.INCREASE, card, 1_000_000).second))
        assertEquals("BR-DBT-009" to "into_credit_card", refusal(record(debt, DebtAction.REPAY, card, 1_000_000).second))
        assertEquals("BR-DBT-009" to "into_credit_card", refusal(debts.create(DebtInput(kind = DebtKind.BORROWED, counterpartyId = luis, accountId = card, amountMinor = 100, dueDate = due))))
        assertEquals(10_000_000L to -5_000_000L, outstanding(debt) to balance(card))
        val owed = borrow(wallet, 2_000_000, luis)
        ok(record(owed, DebtAction.REPAY, card, 500_000).second)
        assertEquals(1_500_000L to -5_500_000L, outstanding(owed) to balance(card))
    }

    @Test
    fun `DEC-175 a debt's movement is the latest of its account, and can be deleted like any latest movement`() = runBlocking {
        val wallet = account("Wallet", balance = 50_000_000)
        val id = lend(wallet, 10_000_000, person("Luis", "Mora"))
        val movement = db.debts().debt(id)!!.originTransactionId!!
        assertEquals(movement, db.ledger().latestEntry(wallet)!!.transactionId)
        val actions = transactions.actions(movement)
        assertEquals(true, actions.delete)
        assertEquals(false, actions.fullEdit)
        ok(debts.deleteMovement(movement))
        assertEquals(null, db.debts().debt(id))
        assertEquals(50_000_000L, balance(wallet))
    }

    @Test
    fun `AC-DBT-001-03 insufficient balance`() = runBlocking {
        val wallet = account("Wallet", balance = 5_000_000)
        val result = debts.create(DebtInput(kind = DebtKind.LENT, counterpartyId = person("Luis", "Gómez"), accountId = wallet, amountMinor = 6_000_000, dueDate = due))
        assertEquals("BR-ACC-004", rule(result))
        assertEquals(5_000_000L, balance(wallet))
        assertTrue(listed(DebtStatus.ACTIVE).isEmpty())
        assertTrue(outbox().none { it.type == "CreateDebt" })
    }

    @Test
    fun `AC-DBT-001-04 debt in another currency`() = runBlocking {
        db.currencies().upsertCurrencies(listOf(CurrencyEntity("USD", "$", "US dollar", "Dólar estadounidense", hasRates = true, owned = true, isLocal = false)))
        val wallet = account("Wallet", balance = 30_000_000)
        val debt = lend(wallet, 5_000, person("Luis", "Gómez"), currency = "USD", accountAmount = 20_000_000)
        assertEquals(10_000_000L, balance(wallet))
        assertEquals(listOf<Any>(5_000L, "USD"), db.debts().debt(debt)!!.let { listOf(it.outstandingMinor, it.currency) })
    }

    @Test
    fun `AC-DBT-001-09 its transaction keeps the amount of the debt`() = runBlocking {
        db.currencies().upsertCurrencies(listOf(CurrencyEntity("USD", "$", "US dollar", "Dólar estadounidense", hasRates = true, owned = true, isLocal = false)))
        val wallet = account("Wallet", balance = 30_000_000)
        fun movement(debt: String) = runBlocking { db.ledger().transaction(db.debts().debt(debt)!!.originTransactionId!!)!!.let { listOf(it.amountMinor, it.currency, it.originalAmountMinor, it.originalCurrency) } }
        val dollars = lend(wallet, 5_000, person("Luis", "Gómez"), currency = "USD", accountAmount = 20_000_000)
        assertEquals(listOf<Any?>(20_000_000L, "COP", 5_000L, "USD"), movement(dollars))
        // In the account's own currency there is nothing more to keep.
        assertEquals(listOf<Any?>(1_000_000L, "COP", null, null), movement(lend(wallet, 1_000_000, person("Ana", "Ruiz"))))
    }

    @Test
    fun `AC-DBT-001-05 due date in the past`() = runBlocking {
        val wallet = account("Wallet", balance = 30_000_000)
        val result = debts.create(DebtInput(kind = DebtKind.LENT, counterpartyId = person("Luis", "Gómez"), accountId = wallet, amountMinor = 1_000, dueDate = LocalDate.parse("2026-03-09")))
        assertEquals("BR-DBT-005", rule(result))
    }

    @Test
    fun `AC-DBT-001-07 confirmation`() = runBlocking {
        val wallet = account("Wallet", balance = 30_000_000)
        val input = DebtInput(kind = DebtKind.LENT, counterpartyId = person("Luis", "Gómez"), accountId = wallet, amountMinor = 10_000_000, dueDate = due)
        // Checked before asking to confirm; declining stops there.
        assertIs<RuleResult.Ok<*>>(debts.checkCreate(input))
        assertEquals(30_000_000L, balance(wallet))
        assertNull(db.debts().debt(input.id))
        assertNull(db.ledger().transaction(input.transactionId))
        assertTrue(outbox().none { it.type == "CreateDebt" })
        // A change that would be refused is refused before asking.
        assertEquals("BR-ACC-004", rule(debts.checkCreate(input.copy(amountMinor = 40_000_000))))
    }

    @Test
    fun `AC-DBT-002-01 borrow`() = runBlocking {
        val checking = account("Checking", type = AccountType.CHECKING)
        val debt = borrow(checking, 50_000_000, person("Ana", "Pérez"))
        assertEquals(50_000_000L, balance(checking))
        assertEquals(50_000_000L, outstanding(debt))
        assertEquals("income", db.ledger().transaction(db.debts().debt(debt)!!.originTransactionId!!)!!.type)
    }

    @Test
    fun `AC-DBT-002-05 counterparty required`() = runBlocking {
        val checking = account("Checking", type = AccountType.CHECKING)
        assertEquals("BR-DBT-007", rule(debts.create(DebtInput(kind = DebtKind.BORROWED, counterpartyId = null, accountId = checking, amountMinor = 1_000, dueDate = due))))
    }

    @Test
    fun `AC-DBT-002-06 confirmation`() = runBlocking {
        val checking = account("Checking", type = AccountType.CHECKING)
        val input = DebtInput(kind = DebtKind.BORROWED, counterpartyId = person("Ana", "Pérez"), accountId = checking, amountMinor = 50_000_000, dueDate = due)
        assertIs<RuleResult.Ok<*>>(debts.checkCreate(input))
        assertEquals(0L, balance(checking))
        assertTrue(listed(DebtStatus.ACTIVE).isEmpty())
        assertTrue(outbox().none { it.type == "CreateDebt" })
    }

    @Test
    fun `AC-DBT-004-01 partial repayment`() = runBlocking {
        val wallet = account("Wallet", balance = 30_000_000)
        val debt = lend(wallet, 10_000_000, person("Luis", "Gómez"))
        val (movement, result) = record(debt, DebtAction.REPAY, wallet, 4_000_000)
        ok(result)
        assertEquals(6_000_000L, outstanding(debt))
        assertEquals(24_000_000L, balance(wallet))
        assertEquals(movement, db.ledger().latestEntry(wallet)!!.transactionId)
        assertEquals("AddDebtRecord", outbox().last().type)
    }

    @Test
    fun `AC-DBT-004-02 repayment above outstanding`() = runBlocking {
        val wallet = account("Wallet", balance = 30_000_000)
        val debt = lend(wallet, 6_000_000, person("Luis", "Gómez"))
        val result = record(debt, DebtAction.REPAY, wallet, 6_000_001).second
        assertEquals("BR-DBT-004", rule(result))
        assertEquals("above_outstanding", assertIs<RuleResult.Rejected>(result).violation.detail)
        assertEquals(6_000_000L, outstanding(debt))
    }

    @Test
    fun `AC-DBT-004-04 increase`() = runBlocking {
        val checking = account("Checking", type = AccountType.CHECKING)
        val debt = borrow(checking, 50_000_000, person("Ana", "Pérez"))
        ok(record(debt, DebtAction.INCREASE, checking, 20_000_000).second)
        assertEquals(70_000_000L, outstanding(debt))
        assertEquals(70_000_000L, balance(checking))
    }

    @Test
    fun `AC-DBT-004-06 confirmation`() = runBlocking {
        val wallet = account("Wallet", balance = 30_000_000)
        val debt = lend(wallet, 10_000_000, person("Luis", "Gómez"))
        val queued = outbox().size
        later()
        assertIs<RuleResult.Ok<*>>(debts.checkRecord(DebtRecordInput(debtId = debt, action = DebtAction.REPAY, accountId = wallet, amountMinor = 4_000_000)))
        assertEquals(10_000_000L, outstanding(debt))
        assertEquals(20_000_000L, balance(wallet))
        assertEquals(emptyList(), db.debts().records(debt))
        assertEquals(queued, outbox().size)
    }

    @Test
    fun `AC-DBT-005-01 ten most recent`() = runBlocking {
        val wallet = account("Wallet", balance = 30_000_000)
        val people = (1..12).map { person("P$it", "Last") }
        for (counterparty in people) {
            later(86_400)
            lend(wallet, 1_000, counterparty)
        }
        val recent = listed(DebtStatus.ACTIVE, recentOnly = true)
        assertEquals((12 downTo 3).map { "P$it Last" }, recent)
        assertEquals(12, listed(DebtStatus.ACTIVE).size)
    }

    @Test
    fun `AC-DBT-005-02 search`() = runBlocking {
        val wallet = account("Wallet", balance = 30_000_000)
        lend(wallet, 1_000, person("Ana", "Pérez"))
        lend(wallet, 1_000, person("Luis", "Gómez"))
        assertEquals(listOf("Luis Gómez"), listed(DebtStatus.ACTIVE, query = "luis"))
        assertEquals(listOf("Ana Pérez"), listed(DebtStatus.ACTIVE, query = "ana pere"))
    }

    @Test
    fun `AC-DBT-006-02 not in active`() = runBlocking {
        val wallet = account("Wallet", balance = 30_000_000)
        val debt = lend(wallet, 6_000_000, person("Luis", "Gómez"))
        ok(record(debt, DebtAction.REPAY, wallet, 6_000_000).second)
        assertEquals("closed", db.debts().debt(debt)!!.status)
        assertEquals(emptyList(), listed(DebtStatus.ACTIVE))
        assertEquals(listOf("Luis Gómez"), listed(DebtStatus.CLOSED))
    }

    @Test
    fun `AC-DBT-001-10 AC-DBT-007-03 AC-DBT-017-01 a debt with interest and without a due date, which it takes later`() = runBlocking {
        val wallet = account("Wallet", balance = 30_000_000)
        val luis = person("Luis", "Gómez")
        fun input(rate: String?) = DebtInput(kind = DebtKind.LENT, counterpartyId = luis, accountId = wallet, amountMinor = 1_000_000, dueDate = null, monthlyRate = rate?.toBigDecimal())
        val debt = ok(debts.create(input("2.5")))
        assertEquals(listOf(null, "2.5"), db.debts().debt(debt)!!.let { listOf(it.dueDate, it.monthlyRate) })
        assertTrue(outbox().last().payload.contains("\"monthlyRate\":\"2.5\""))
        later()
        assertEquals("BR-DBT-018", rule(debts.create(input("0"))))
        ok(debts.extend(debt, LocalDate.parse("2026-05-31")))
        assertEquals("2026-05-31", db.debts().debt(debt)!!.dueDate)
        assertTrue(db.debts().dueDateChanges(debt).isEmpty())
    }

    @Test
    fun `AC-DBT-018-01 AC-DBT-018-02 what is owed is forgiven without moving money, and owed again`() = runBlocking {
        val wallet = account("Wallet", balance = 30_000_000)
        val debt = lend(wallet, 10_000_000, person("Luis", "Gómez"))
        ok(record(debt, DebtAction.REPAY, wallet, 4_000_000).second)
        val before = balance(wallet)
        ok(debts.checkForgive(debt))
        assertEquals("active", db.debts().debt(debt)!!.status)
        ok(debts.forgive(debt))
        assertEquals(listOf<Any>(0L, "closed", 6_000_000L), db.debts().debt(debt)!!.let { listOf(it.outstandingMinor, it.status, it.forgivenMinor) })
        assertEquals(before, balance(wallet))
        assertEquals("BR-DBT-019", rule(debts.forgive(debt)))
        ok(debts.forgive(debt, undo = true))
        assertEquals(listOf<Any>(6_000_000L, "active", 0L), db.debts().debt(debt)!!.let { listOf(it.outstandingMinor, it.status, it.forgivenMinor) })
        assertEquals(listOf("ForgiveDebt", "ForgiveDebt"), outbox().takeLast(2).map { it.type })
    }

    @Test
    fun `AC-DBT-007-01 extend twice`() = runBlocking {
        val wallet = account("Wallet", balance = 30_000_000)
        val debt = lend(wallet, 10_000_000, person("Luis", "Gómez"))
        ok(debts.extend(debt, LocalDate.parse("2026-05-31")))
        ok(debts.extend(debt, LocalDate.parse("2026-06-30")))
        assertEquals("2026-06-30", db.debts().debt(debt)!!.dueDate)
        assertEquals(listOf("2026-04-30", "2026-05-31"), db.debts().dueDateChanges(debt).map { it.previousDueDate })
        assertEquals("BR-DBT-005", rule(debts.extend(debt, LocalDate.parse("2026-06-30"))))
    }

    @Test
    fun `AC-DBT-009-02 reopen on deletion`() = runBlocking {
        val wallet = account("Wallet", balance = 30_000_000)
        val debt = lend(wallet, 6_000_000, person("Luis", "Gómez"))
        val (closing, result) = record(debt, DebtAction.REPAY, wallet, 6_000_000)
        ok(result)
        later()
        ok(debts.deleteMovement(closing))
        assertEquals(listOf<Any>(6_000_000L, "active"), db.debts().debt(debt)!!.let { listOf(it.outstandingMinor, it.status) })
        assertEquals(24_000_000L, balance(wallet))
        assertTrue(db.ledger().transaction(closing)!!.deleted)
    }

    @Test
    fun `BR-DBT-001 the creation goes only without records and only while latest`() = runBlocking {
        val wallet = account("Wallet", balance = 30_000_000)
        val debt = lend(wallet, 6_000_000, person("Luis", "Gómez"))
        val creation = db.debts().debt(debt)!!.originTransactionId!!
        val (first, _) = record(debt, DebtAction.REPAY, wallet, 1_000_000)
        record(debt, DebtAction.REPAY, wallet, 1_000_000)
        assertEquals("BR-TRX-010", rule(debts.deleteMovement(first)))
        assertEquals("BR-TRX-010", rule(debts.deleteMovement(creation)))
        // A debt whose records are on another account: the creation is the latest of its account, but has records.
        val savings = account("Savings", type = AccountType.SAVINGS)
        val other = lend(wallet, 1_000_000, person("Ana", "Pérez"))
        later()
        ok(debts.addRecord(DebtRecordInput(debtId = other, action = DebtAction.REPAY, accountId = savings, amountMinor = 500_000)))
        assertEquals("BR-DBT-001", rule(debts.deleteMovement(db.debts().debt(other)!!.originTransactionId!!)))
    }

    @Test
    fun `BR-CPT-004 a counterparty with a debt cannot be deleted`() = runBlocking {
        val wallet = account("Wallet", balance = 30_000_000)
        val luis = person("Luis", "Gómez")
        val debt = lend(wallet, 1_000, luis)
        val counterparties = CounterpartyUseCases(
            db, Outbox(db.outbox()), clock,
            object : CounterpartyApi {
                override suspend fun link(counterpartyId: String, username: String): LinkAnswer = LinkAnswer.NoConnection
            },
        )
        assertEquals("BR-CPT-004", rule(counterparties.delete(luis)))
        // Once the debt is deleted, only its deleted movement refers to the person (DEC-093).
        later()
        val movement = db.debts().debt(debt)!!.originTransactionId!!
        ok(debts.deleteMovement(movement))
        assertNull(db.debts().debt(debt))
        ok(counterparties.delete(luis))
        assertNull(db.ledger().transaction(movement)!!.counterpartyId)
    }

    @Test
    fun `AC-DBT-019-01 a debt that existed moves nothing, and its repayments do`() = runBlocking {
        val wallet = account("Wallet", balance = 5_000_000)
        later()
        val spent = ok(transactions.record(com.yourfinanceapp.app.transactions.domain.TransactionInput(type = com.yourfinanceapp.rules.ledger.TransactionType.EXPENSE, amountMinor = 1_000_000, accountId = wallet,
            categoryId = restaurant, paymentMethod = com.yourfinanceapp.rules.ledger.PaymentMethod.CASH)))
        val debt = ok(debts.create(DebtInput(kind = DebtKind.LENT, counterpartyId = person("Luis", "Gómez"), accountId = wallet, amountMinor = 10_000_000, dueDate = LocalDate.parse("2026-02-28"), existed = true)))
        assertEquals(4_000_000L, balance(wallet))
        // The user's last expense can still be corrected.
        assertEquals(true, transactions.actions(spent).fullEdit)
        val stored = db.debts().debt(debt)!!
        assertEquals(listOf<Any?>(10_000_000L, null, true), listOf(stored.outstandingMinor, stored.originTransactionId, stored.existed))
        assertEquals("CreateDebt" to debt, outbox().last().let { it.type to it.entityId })
        later()
        ok(debts.addRecord(DebtRecordInput(debtId = debt, action = DebtAction.REPAY, accountId = wallet, amountMinor = 3_000_000)))
        assertEquals(7_000_000L, balance(wallet))
        assertEquals("BR-DBT-001", rule(debts.deleteDebt(debt)))
    }

    @Test
    fun `AC-DBT-019-02 a bank loan that existed keeps its installments, and is deleted with them`() = runBlocking {
        val checking = account("Checking", balance = 0)
        db.counterparties().upsert(com.yourfinanceapp.app.core.db.CounterpartyEntity("bank", "Bank", "", null, kind = "bank"))
        val loan = ok(debts.create(DebtInput(kind = DebtKind.BORROWED, counterpartyId = "bank", accountId = checking, amountMinor = 1_200_000_00, dueDate = null,
            source = com.yourfinanceapp.rules.debt.DebtSource.BANK_LOAN, interestRate = java.math.BigDecimal("1.00"), rateType = com.yourfinanceapp.rules.interest.RateType.MV, termMonths = 12, existed = true)))
        assertEquals(0L, balance(checking))
        val plan = db.plans().paymentsOfAccount(checking).single()
        assertEquals(12, db.plans().occurrencesOf(plan.id).size)
        assertEquals(loan, com.yourfinanceapp.app.planned.domain.PendingInstallments(db).loanOf(plan)?.id)
        ok(debts.checkDeleteDebt(loan))
        ok(debts.deleteDebt(loan))
        assertNull(db.debts().debt(loan))
        assertTrue(db.plans().paymentsOfAccount(checking).isEmpty())
        assertEquals("DeleteDebt", outbox().last().type)
        val ordinary = lend(account("Wallet", balance = 5_000), 1_000, person("Ana", "Ruiz"))
        assertEquals("BR-DBT-020", rule(debts.deleteDebt(ordinary)))
    }
}
