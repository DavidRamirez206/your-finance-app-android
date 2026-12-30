package com.yourfinanceapp.app.e2e

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.budgets.domain.BudgetInput
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.debts.domain.DebtRecordInput
import com.yourfinanceapp.app.goals.domain.GoalInput
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.pockets.domain.PocketInput
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.CardCharging
import com.yourfinanceapp.rules.budget.BudgetPeriod
import com.yourfinanceapp.rules.counterparty.CounterpartyKind
import com.yourfinanceapp.rules.debt.DebtAction
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.interest.PrepayMode
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.planned.RecurrenceSpec
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What is not allowed in each journey: the phone refuses it before asking, and the server refuses it with the same rule
 * when it arrives without going through the app. Neither changes anything.
 */
@RunWith(RobolectricTestRunner::class)
class RefusedFlowTest : MirroredTest() {
    /** [attempt] is what the user tries; [allowed], which is not done, gives the command that is sent with [changed] in it. */
    private suspend fun refused(rule: String, what: String, attempt: suspend () -> RuleResult<*>, allowed: suspend () -> RuleResult<*>, vararg changed: Pair<String, Any?>) {
        val before = ana.holds()
        val phone = (attempt() as? RuleResult.Rejected)?.violation?.ruleId
        if (phone != rule) found += "$what | the phone: $phone, not $rule"
        val server = runCatching { ana.forged(allowed, changed.associate { (key, value) -> key to json(value) }) }.getOrElse { found += "$what | $it"; return }
        if ((server as? CommandResult.Rejected)?.ruleId != rule) found += "$what | the server: $server, not $rule"
        compare("$what (it left something)", before, ana.holds())
        mirrored("$what, refused")
    }

    private fun json(value: Any?): JsonElement = when (value) {
        is Number -> JsonPrimitive(value)
        is String -> JsonPrimitive(value)
        else -> kotlinx.serialization.json.JsonNull
    }

    private suspend fun first(): String = ana.db.plans().pending().filter { it.principalMinor != null }.minBy { it.dueDate }.id

    private suspend fun account(name: String, currency: String = "COP", balance: Long = 0) =
        ana.accounts.create(AccountInput(name = name, description = "", type = AccountType.SAVINGS, currency = currency, color = "#2E7D32", initialBalanceMinor = balance))

    private fun transfer(from: String, to: String, amount: Long) =
        TransactionInput(type = TransactionType.TRANSFER, amountMinor = amount, sourceAccountId = from, destinationAccountId = to, paymentMethod = PaymentMethod.BANK_TRANSFER)

    @Test
    fun `a credit card is not used beyond its limit, nor paid with what there is not`(): Unit = runBlocking {
        val nequi = open("Nequi", 900_000_00); val poor = open("Poor", 1_000_00); val gold = card()
        val old = movement(TransactionType.EXPENSE, gold, 300_000_00, PaymentMethod.CREDIT_CARD) { it.copy(installments = 3) }; ok(ana.transactions.record(old))
        val last = movement(TransactionType.EXPENSE, gold, 50_000_00, PaymentMethod.CREDIT_CARD); ok(ana.transactions.record(last))
        mirrored("a card with purchases")
        suspend fun buy(amount: Long) = ana.transactions.record(movement(TransactionType.EXPENSE, gold, amount, PaymentMethod.CREDIT_CARD))
        refused("BR-ACC-004", "a purchase beyond the limit", { buy(4_650_000_01) }, { buy(1_00) }, "amountMinor" to 4_650_000_01)
        refused("BR-ACC-004", "an installment from an account without money", { ana.planned.payInstallment(first(), poor) }, { ana.planned.payInstallment(first(), nequi) }, "payingAccountId" to poor)
        refused("BR-ACC-004", "the card paid with more than there is", { ana.transactions.record(transfer(poor, gold, 1_000_01)) }, { ana.transactions.record(transfer(poor, gold, 1_00)) }, "amountMinor" to 1_000_01)
        val plan = ana.db.plans().occurrence(first())!!.plannedPaymentId
        refused("BR-ACC-037", "more installments than there can be", { ana.accounts.setCharging(gold, CardCharging(advanceInstallments = 61)) }, { ana.accounts.setCharging(gold, CardCharging(advanceInstallments = 60)) }, "advanceInstallments" to 61)
        refused("BR-ACC-037", "how an account that is no card charges", { ana.accounts.setCharging(nequi, CardCharging(interestInOne = true)) }, { ana.accounts.setCharging(gold, CardCharging(interestInOne = true)) }, "id" to nequi)
        refused("BR-ACC-029", "more ahead than what is left", { ana.planned.prepay(plan, nequi, 300_000_01, PrepayMode.LOWER) }, { ana.planned.prepay(plan, nequi, 1_000_00, PrepayMode.LOWER) }, "amountMinor" to 300_000_01)
        refused("BR-TRX-031", "more refunded than what it cost", { ana.transactions.refund(last.id, 50_000_01) }, { ana.transactions.refund(last.id, 1_00) }, "amountMinor" to 50_000_01)
        refused("BR-TRX-010", "a purchase that is not the last is deleted", { ana.transactions.delete(old.id) }, { ana.transactions.delete(last.id) }, "id" to old.id)
    }

    @Test
    fun `an account does not spend what it does not have, nor with the card of another`(): Unit = runBlocking {
        val nequi = open("Nequi", 100_000_00); val payroll = open("Payroll", 50_000_00, AccountType.CHECKING); val cash = open("Cash", 0, AccountType.CASH)
        val visa = ok(ana.cards.createDebit("Visa", nequi)); val other = ok(ana.cards.createDebit("Mastercard", payroll))
        mirrored("the accounts with their cards")
        suspend fun pay(amount: Long, card: String) = ana.transactions.record(movement(TransactionType.EXPENSE, nequi, amount, PaymentMethod.DEBIT_CARD) { it.copy(debitCardId = card) })
        refused("BR-ACC-004", "more than there is", { pay(100_000_01, visa) }, { pay(1_00, visa) }, "amountMinor" to 100_000_01)
// BR-TRX-028: a card that no longer spends from the account does not stop what was paid; it is only not kept.
        ok(pay(1_00, other)); mirrored("the card of another account")
        assertEquals(null, tablet.db.home().latest(1).single().debitCardId)
        ok(ana.transactions.delete(ana.db.home().latest(1).single().id)); mirrored("deleted")
        refused("BR-TRX-001", "nothing at all", { pay(0, visa) }, { pay(1_00, visa) }, "amountMinor" to 0)
        refused("BR-TRX-001", "more than the app takes", { pay(1_000_000_000_00, visa) }, { pay(1_00, visa) }, "amountMinor" to 1_000_000_000_00)
        refused("BR-ACC-027", "a debit card that spends from cash", { ana.cards.createDebit("Gold", cash) }, { ana.cards.createDebit("Gold", payroll) }, "accountId" to cash)
        refused("BR-ACC-001", "another account with its name", { account("nequi") }, { account("New", "COP") }, "name" to "nequi")
    }

    @Test
    fun `a debt is not repaid beyond what is owed`(): Unit = runBlocking {
        val nequi = open("Nequi", 100_000_00); val luis = ok(ana.people.create("Luis", "Prueba"))
        suspend fun lend(amount: Long) = ana.debts.create(DebtInput(kind = DebtKind.LENT, counterpartyId = luis, accountId = nequi, amountMinor = amount, currency = "COP", dueDate = today.plusDays(9)))
        val lent = ok(lend(60_000_00)); val origin = ana.db.debts().debt(lent)!!.originTransactionId!!
        mirrored("lent")
        suspend fun repay(amount: Long) = ana.debts.addRecord(DebtRecordInput(debtId = lent, action = DebtAction.REPAY, accountId = nequi, amountMinor = amount))
        refused("BR-ACC-004", "more lent than there is", { lend(40_000_01) }, { lend(1_00) }, "amountMinor" to 40_000_01)
        refused("BR-DBT-004", "more repaid than owed", { repay(60_000_01) }, { repay(1_00) }, "amountMinor" to 60_000_01)
        refused("BR-DBT-005", "an earlier due date", { ana.debts.extend(lent, today.plusDays(8)) }, { ana.debts.extend(lent, today.plusDays(10)) }, "dueDate" to today.plusDays(8).toString())
        refused("BR-CPT-004", "the contact is deleted", { ana.people.delete(luis) }, { val new = ok(ana.people.create("Marta", null)); ana.people.delete(new) }, "id" to luis)
        ok(repay(10_000_00)); mirrored("part comes back")
        refused("BR-TRX-010", "the loan is deleted before its repayment", { ana.debts.deleteMovement(origin) }, { ana.debts.deleteMovement(ana.db.home().latest(1).single().id) }, "transactionId" to origin)
    }

    @Test
    fun `a bank loan is paid in its order, with money and never beyond what is left`(): Unit = runBlocking {
        val nequi = open("Nequi", 100_000_00); val poor = open("Poor", 1_000_00); val bank = ok(ana.people.createBank("First bank"))
        fun loan(amount: Long) = DebtInput(kind = DebtKind.BORROWED, counterpartyId = bank, accountId = nequi, amountMinor = amount, currency = "COP", dueDate = null, source = com.yourfinanceapp.rules.debt.DebtSource.BANK_LOAN,
            interestRate = BigDecimal("1.5"), rateType = com.yourfinanceapp.rules.interest.RateType.MV, termMonths = 6)
        val id = ok(ana.debts.create(loan(600_000_00))); val origin = ana.db.debts().debt(id)!!.originTransactionId!!
        mirrored("a loan")
        val plan = ana.db.plans().occurrence(first())!!.plannedPaymentId
        refused("BR-ACC-004", "an installment from an account without money", { ana.planned.payInstallment(first(), poor) }, { ana.planned.payInstallment(first(), nequi) }, "payingAccountId" to poor)
        refused("BR-ACC-029", "more ahead than what is owed", { ana.planned.prepay(plan, nequi, 600_000_01, PrepayMode.FEWER) }, { ana.planned.prepay(plan, nequi, 1_000_00, PrepayMode.FEWER) }, "amountMinor" to 600_000_01)
        refused("BR-DBT-015", "a loan without term", { ana.debts.create(loan(1_00).copy(termMonths = null)) }, { ana.debts.create(loan(1_000_00)) }, "termMonths" to null)
        ok(ana.planned.payInstallment(first(), nequi)); mirrored("the first installment")
        refused("BR-TRX-010", "the loan is deleted before its installment", { ana.debts.deleteMovement(origin) }, { val new = ok(ana.debts.create(loan(1_000_00))); ana.debts.deleteMovement(ana.db.debts().debt(new)!!.originTransactionId!!) }, "transactionId" to origin)
    }

    @Test
    fun `the pockets do not hold more than the account, nor share more than the income`(): Unit = runBlocking {
        val nequi = open("Nequi", 100_000_00)
        fun pocket(name: String, percent: String?) = PocketInput(nequi, name, "#2E7D32", "cat_finance_savings", incomePercent = percent?.let(::BigDecimal))
        val trip = ok(ana.pockets.create(pocket("Trip", "60"))); ok(ana.pockets.put(trip, 70_000_00))
        mirrored("a pocket with money")
        refused("BR-ACC-032", "more than what is free", { ana.pockets.put(trip, 30_000_01) }, { ana.pockets.put(trip, 1_00) }, "deltaMinor" to 30_000_01)
        refused("BR-ACC-032", "what is in the pocket is spent", { ana.expense(nequi, 30_000_01) }, { ana.expense(nequi, 1_00) }, "amountMinor" to 30_000_01)
        refused("BR-ACC-035", "more than all of an income", { ana.pockets.create(pocket("House", "40.01")) }, { ana.pockets.create(pocket("House", "40")) }, "incomePercent" to "40.01")
        refused("BR-ACC-032", "deleted with money", { ana.pockets.delete(trip) }, { val new = ok(ana.pockets.create(pocket("New", null))); ana.pockets.delete(new) }, "id" to trip)
    }

    @Test
    fun `a planned payment is answered once, and stays once it was paid`(): Unit = runBlocking {
        val nequi = open("Nequi", 100_000_00); val poor = open("Poor", 1_000_00)
        val company = ok(ana.people.create("Power company", null, kind = CounterpartyKind.COMPANY))
        fun bill(name: String) = PlannedPaymentInput(type = TransactionType.EXPENSE, name = name, categoryId = food, accountId = nequi, amountMinor = 60_000_00, currency = "COP", paymentMethod = PaymentMethod.CASH,
            counterpartyId = company, paymentDate = today, recurrence = RecurrenceSpec("month", end = "never"))
        food = ana.category(TransactionType.EXPENSE)
        val power = ok(ana.planned.create(bill("Power"))); val rent = ok(ana.planned.create(bill("Rent")))
        val paid = pending(power)[0].id; ok(ana.planned.confirm(paid))
        mirrored("one of two is paid")
        val next = pending(rent)[0].id
        refused("BR-ACC-004", "paid with what there is not", { ana.planned.confirm(next) }, { ana.planned.confirm(next, amountMinor = 1_00) }, "amountMinor" to 60_000_00)
        refused("BR-ACC-004", "paid from another without money", { ana.planned.confirm(next, amountMinor = 1_000_01, from = poor) }, { ana.planned.confirm(next, amountMinor = 1_00, from = poor) }, "amountMinor" to 1_000_01)
        refused("FR-PLN-005", "paid twice", { ana.planned.confirm(paid, amountMinor = 1_00) }, { ana.planned.confirm(next, amountMinor = 1_00) }, "occurrenceId" to paid)
        refused("FR-PLN-008", "skipped after paying it", { ana.planned.skip(paid) }, { ana.planned.skip(next) }, "occurrenceId" to paid)
// BR-PLN-008: what was paid stays; only what was still to pay goes.
        ok(ana.planned.delete(power)); mirrored("deleted after paying it")
        assertEquals(60_000_00L to 40_000_00L, tablet.db.home().latest(1).single().amountMinor to tablet.balance(nequi))
        refused("BR-PLN-002", "planned for yesterday", { ana.planned.create(bill("Water").copy(paymentDate = today.minusDays(1))) }, { ana.planned.create(bill("Water")) }, "paymentDate" to today.minusDays(1).toString())
    }

    private var food = ""

    @Test
    fun `budgets, goals and lists keep their bounds, and what they use is not deleted`(): Unit = runBlocking {
        val nequi = open("Nequi", 100_000_00); val tag = ok(ana.tags.create("Dog", "#112233")); val pets = ok(ana.categories.create("Pets", "cat_other_box", type = "expense"))
        val budget = BudgetInput("Dog", null, BudgetPeriod.MONTHLY, amountMinor = 100_000_00, currency = "COP", categoryIds = listOf(pets), tagIds = listOf(tag))
        ok(ana.budgets.create(budget)); val expense = movement(TransactionType.EXPENSE, nequi, 1_000_00) { it.copy(categoryId = pets, tagIds = listOf(tag)) }; ok(ana.transactions.record(expense))
        fun goal(name: String) = GoalInput(name, null, 1_000_000_00, "COP", 0, today.plusDays(90), "#2E7D32", "cat_finance_savings", accountIds = listOf(nequi))
        ok(ana.goals.create(goal("Japan")))
        mirrored("a budget and a goal")
        refused("BR-BUD-001", "a budget of nothing", { ana.budgets.create(budget.copy(name = "New", amountMinor = 0)) }, { ana.budgets.create(budget.copy(name = "New")) }, "amountMinor" to 0)
        refused("BR-GOL-004", "a goal for today", { ana.goals.create(goal("Car").copy(desiredDate = today, accountIds = emptyList())) }, { ana.goals.create(goal("Car").copy(accountIds = emptyList())) }, "desiredDate" to today.toString())
        refused("BR-TAG-002", "the tag is deleted", { ana.tags.delete(tag) }, { val new = ok(ana.tags.create("New", "#112233")); ana.tags.delete(new) }, "id" to tag)
        refused("BR-CAT-004", "the category is deleted", { ana.categories.delete(pets) }, { val new = ok(ana.categories.create("New", "cat_other_box", type = "expense")); ana.categories.delete(new) }, "id" to pets)
        refused("BR-ACC-009", "the account of a goal is deleted", { ana.accounts.delete(nequi) }, { val new = ok(account("New", "COP")); ana.accounts.delete(new) }, "id" to nequi)
    }

    @Test
    fun `money in another currency needs what arrives`(): Unit = runBlocking {
        val nequi = open("Nequi", 900_000_00)
        assertEquals("Done", ana.currencies.add("USD")::class.simpleName)
        val dollars = ok(account("Dollars", "USD", 10_00))
        mirrored("two currencies")
        val send = transfer(nequi, dollars, 400_000_00).copy(destinationAmountMinor = 100_00)
        refused("BR-TRX-002", "without what arrives", { ana.transactions.record(send.copy(destinationAmountMinor = null)) }, { ana.transactions.record(send) }, "destinationAmountMinor" to null)
        refused("BR-ACC-004", "more dollars than there are", { ana.expense(dollars, 10_01) }, { ana.expense(dollars, 1_00) }, "amountMinor" to 10_01)
// The app offers only the currencies of the user.
        assertEquals("FR-CUR-002", (ana.forged({ account("Yens", "USD") }, mapOf("currency" to json("JPY"))) as? CommandResult.Rejected)?.ruleId)
        mirrored("nothing else")
    }
}
