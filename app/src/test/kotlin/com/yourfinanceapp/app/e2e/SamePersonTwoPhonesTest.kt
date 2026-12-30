package com.yourfinanceapp.app.e2e

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.budgets.domain.BudgetInput
import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.debts.domain.DebtRecordInput
import com.yourfinanceapp.app.goals.domain.GoalInput
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.pockets.domain.PocketInput
import com.yourfinanceapp.app.shopping.domain.ItemInput
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.CardCharging
import com.yourfinanceapp.rules.budget.BudgetPeriod
import com.yourfinanceapp.rules.debt.DebtAction
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.interest.PlanMethod
import com.yourfinanceapp.rules.interest.PrepayMode
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.planned.RecurrenceSpec
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A person changes the same things on two phones without connection. The first one to connect wins; the other gives up
 * what the server refuses, and both end with the same.
 */
@RunWith(RobolectricTestRunner::class)
class SamePersonTwoPhonesTest : MirroredTest() {
    /** [one] and [other] happen without connection; the phones connect one after the other. What the second one gives up. */
    private suspend fun both(step: String, one: suspend (Device) -> RuleResult<*>, other: suspend (Device) -> RuleResult<*>): List<String> {
        ok(one(ana)); ok(other(tablet))
        ana.sync()
        val refused = tablet.settle()
        ana.sync()
        tablet.settle()
        compare(step, ana.holds(), tablet.holds())
        return refused
    }

    private suspend fun ready() { ana.sync(); tablet.sync() }

    @Test
    fun `the same thing is created on both`(): Unit = runBlocking {
        val nequi = open("Nequi", 900_000_00); ready()
        suspend fun twice(step: String, create: suspend (Device) -> RuleResult<*>) = both(step, create, create)
        assertEquals(1, twice("a tag") { it.tags.create("Trip", "#112233") }.size)
        twice("a category") { it.categories.create("Pets", "cat_other_box", type = "expense") }
        twice("a contact") { it.people.create("Luis", "Prueba") }
        twice("a debit card") { it.cards.createDebit("Visa", nequi) }
        twice("a pocket") { it.pockets.create(PocketInput(nequi, "Trip", "#2E7D32", "cat_finance_savings", incomePercent = BigDecimal("60"))) }
        twice("a budget") { it.budgets.create(BudgetInput("Food", null, BudgetPeriod.MONTHLY, amountMinor = 100_000_00, currency = "COP")) }
        twice("a goal") { it.goals.create(GoalInput("Japan", null, 1_000_000_00, "COP", 0, today.plusDays(90), "#2E7D32", "cat_finance_savings", accountIds = listOf(nequi))) }
        twice("a list") { it.shopping.create("Market", null, "COP", listOf(ItemInput("Milk"))) }
        twice("a plan") { p -> p.planned.create(PlannedPaymentInput(type = TransactionType.EXPENSE, name = "Rent", categoryId = p.category(TransactionType.EXPENSE), accountId = nequi, amountMinor = 60_000_00, currency = "COP",
            paymentMethod = PaymentMethod.CASH, paymentDate = today, recurrence = RecurrenceSpec("month", end = "never"))) }
        twice("an account") { it.accounts.create(AccountInput(name = "Savings", description = "", type = AccountType.SAVINGS, currency = "COP", color = "#2E7D32", initialBalanceMinor = 10_00)) }
    }

    @Test
    fun `one deletes what the other changes or uses`(): Unit = runBlocking {
        val nequi = open("Nequi", 900_000_00); val old = open("Old", 0); val older = open("Older", 0)
        val tag = ok(ana.tags.create("Trip", "#112233")); val tag2 = ok(ana.tags.create("Work", "#112233"))
        val pets = ok(ana.categories.create("Pets", "cat_other_box", type = "expense")); val cars = ok(ana.categories.create("Cars", "cat_other_box", type = "expense"))
        val luis = ok(ana.people.create("Luis", "Prueba")); val marta = ok(ana.people.create("Marta", "Prueba"))
        val visa = ok(ana.cards.createDebit("Visa", nequi)); val master = ok(ana.cards.createDebit("Mastercard", nequi))
        val trip = ok(ana.pockets.create(PocketInput(nequi, "Trip", "#2E7D32", "cat_finance_savings")))
        val food = BudgetInput("Food", null, BudgetPeriod.MONTHLY, amountMinor = 100_000_00, currency = "COP"); val budget = ok(ana.budgets.create(food))
        val japan = GoalInput("Japan", null, 1_000_000_00, "COP", 0, today.plusDays(90), "#2E7D32", "cat_finance_savings"); val goal = ok(ana.goals.create(japan))
        val list = ok(ana.shopping.create("Market", null, "COP", listOf(ItemInput("Milk")))); val milk = ana.db.shopping().items(list).single().id
        val rent = PlannedPaymentInput(type = TransactionType.EXPENSE, name = "Rent", categoryId = ana.category(TransactionType.EXPENSE), accountId = nequi, amountMinor = 60_000_00, currency = "COP", paymentMethod = PaymentMethod.CASH, paymentDate = today,
            recurrence = RecurrenceSpec("month", end = "never")); val plan = ok(ana.planned.create(rent)); val other = ok(ana.planned.create(rent.copy(id = java.util.UUID.randomUUID().toString(), name = "Power")))
        ready()
        both("a tag, renamed", { it.tags.delete(tag) }) { it.tags.update(tag, "Travel", "#112233") }
        both("a tag, used", { it.tags.delete(tag2) }) { it.transactions.record(movement(TransactionType.EXPENSE, nequi, 1_000_00) { m -> m.copy(tagIds = listOf(tag2)) }) }
        both("a category, renamed", { it.categories.delete(pets) }) { it.categories.update(pets, "Dogs", "none", "cat_other_box", type = "expense") }
        both("a category, used", { it.categories.delete(cars) }) { it.transactions.record(movement(TransactionType.EXPENSE, nequi, 1_000_00) { m -> m.copy(categoryId = cars) }) }
        both("a contact, renamed", { it.people.delete(luis) }) { it.people.rename(luis, "Lucho", "Prueba") }
        both("a contact, lent to", { it.people.delete(marta) }) { it.debts.create(DebtInput(kind = DebtKind.LENT, counterpartyId = marta, accountId = nequi, amountMinor = 5_000_00, currency = "COP", dueDate = null)) }
        both("a card, renamed", { it.cards.delete(visa) }) { it.cards.update(visa, "Gold", nequi) }
        both("a card, paid with", { it.cards.delete(master) }) { it.transactions.record(movement(TransactionType.EXPENSE, nequi, 1_000_00, PaymentMethod.DEBIT_CARD) { m -> m.copy(debitCardId = master) }) }
        both("a pocket, filled", { it.pockets.delete(trip) }) { it.pockets.put(trip, 5_000_00) }
        both("a budget, changed", { it.budgets.delete(budget) }) { it.budgets.update(budget, food.copy(amountMinor = 5_00)) }
        both("a goal, changed", { it.goals.delete(goal) }) { it.goals.update(goal, japan.copy(manualSavedMinor = 5_00)) }
        both("an item, bought", { it.shopping.removeItem(milk) }) { it.shopping.check(milk, true) }
        both("a list, grown", { it.shopping.delete(list) }) { it.shopping.addItem(list, ItemInput("Bread")) }
        both("a plan, changed", { it.planned.delete(plan) }) { it.planned.update(rent.copy(id = plan, name = "Flat")) }
        both("a plan, paid", { it.planned.delete(other) }) { it.planned.confirm(it.db.plans().occurrencesOf(other).minBy { o -> o.dueDate }.id) }
        both("an account, renamed", { it.accounts.delete(old) }) { it.accounts.update(AccountInput(id = old, name = "Ancient", description = "", type = AccountType.SAVINGS, currency = "COP", color = "#2E7D32")) }
        both("an account, used", { it.accounts.delete(older) }) { it.transactions.record(movement(TransactionType.INCOME, older, 1_000_00)) }
    }

    @Test
    fun `both move the same money`(): Unit = runBlocking {
        val nequi = open("Nequi", 100_000_00); val rich = open("Rich", 5_000_000_00); val gold = card()
        val luis = ok(ana.people.create("Luis", "Prueba"))
        val lent = ok(ana.debts.create(DebtInput(kind = DebtKind.LENT, counterpartyId = luis, accountId = rich, amountMinor = 50_000_00, currency = "COP", dueDate = null)))
        val trip = ok(ana.pockets.create(PocketInput(rich, "Trip", "#2E7D32", "cat_finance_savings", incomePercent = BigDecimal("10")))); ok(ana.pockets.put(trip, 1_000_00))
        ok(ana.transactions.record(movement(TransactionType.EXPENSE, gold, 300_000_00, PaymentMethod.CREDIT_CARD) { it.copy(installments = 3) }))
        ready()
        both("both spend all of it", { it.expense(nequi, 100_000_00) }) { it.expense(nequi, 100_000_00) }
        both("both spend some", { it.expense(rich, 1_000_00) }) { it.expense(rich, 2_000_00) }
        both("both are repaid", { it.debts.addRecord(DebtRecordInput(debtId = lent, action = DebtAction.REPAY, accountId = rich, amountMinor = 50_000_00)) }) {
            it.debts.addRecord(DebtRecordInput(debtId = lent, action = DebtAction.REPAY, accountId = rich, amountMinor = 50_000_00)) }
        both("both empty the pocket", { it.pockets.take(trip, 1_000_00) }) { it.pockets.take(trip, 1_000_00) }
        both("both are paid", { it.transactions.record(movement(TransactionType.INCOME, rich, 10_000_00)) }) { it.transactions.record(movement(TransactionType.INCOME, rich, 20_000_00)) }
        val installment = ana.db.plans().pending().filter { it.principalMinor != null }.minBy { it.dueDate }.id
        both("both pay the installment", { it.planned.payInstallment(installment, rich) }) { it.planned.payInstallment(installment, rich) }
        val down = CardCharging(PlanMethod.CONSTANT_PRINCIPAL); val same = CardCharging(PlanMethod.FIXED_INSTALLMENT, advanceInstallments = 36)
        assertEquals(emptyList(), both("both say how the card charges", { it.accounts.setCharging(gold, down, pendingToo = true) }) { it.accounts.setCharging(gold, same, pendingToo = true) })
        val next = ana.db.plans().pending().filter { it.principalMinor != null }.minBy { it.dueDate }
        assertEquals(emptyList(), both("one says how the card charges and the other pays what it had", { it.accounts.setCharging(gold, down, pendingToo = true) }) { it.planned.payInstallment(next.id, rich) })
        assertEquals(emptyList(), both("one pays ahead and the other says how the card charges", { it.planned.prepay(next.plannedPaymentId, rich, 20_000_00, PrepayMode.LOWER) }) { it.accounts.setCharging(gold, same, pendingToo = true) })
        val buy = movement(TransactionType.EXPENSE, rich, 9_000_00); ok(ana.transactions.record(buy)); ready()
        both("one corrects what the other deletes", { it.transactions.delete(buy.id) }) { it.transactions.edit(buy.copy(amountMinor = 8_000_00)) }
        val tv = movement(TransactionType.EXPENSE, rich, 9_000_00); ok(ana.transactions.record(tv)); ready()
        both("one refunds what the other deletes", { it.transactions.delete(tv.id) }) { it.transactions.refund(tv.id, 4_000_00) }
        val sofa = movement(TransactionType.EXPENSE, rich, 9_000_00); ok(ana.transactions.record(sofa)); ready()
        both("one corrects what is no longer the last", { it.expense(rich, 3_00) }) { it.transactions.edit(sofa.copy(amountMinor = 8_000_00)) }
        val owed = ok(ana.debts.create(DebtInput(kind = DebtKind.BORROWED, counterpartyId = luis, accountId = rich, amountMinor = 50_000_00, currency = "COP", dueDate = today.plusDays(3)))); ready()
        both("one moves the date of the debt the other deletes", { it.debts.deleteMovement(it.db.debts().debt(owed)!!.originTransactionId!!) }) { it.debts.extend(owed, today.plusDays(30)) }
    }

    @Test
    fun `an account created on both with money already moved in it is renamed on the second, and nothing is lost`(): Unit = runBlocking {
        val nequi = open("Nequi", 900_000_00); ready()
        suspend fun savings(phone: Device, name: String, id: String = java.util.UUID.randomUUID().toString()) = AccountInput(id = id, name = name, description = "", type = AccountType.SAVINGS, currency = "COP", color = "#2E7D32", initialBalanceMinor = 10_00)
        ok(ana.accounts.create(savings(ana, "Savings"))); ana.sync()
        val second = savings(tablet, "Savings"); ok(tablet.accounts.create(second))
        ok(tablet.transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 5_000_00, sourceAccountId = nequi, destinationAccountId = second.id, paymentMethod = PaymentMethod.BANK_TRANSFER)))
        val trip = ok(tablet.pockets.create(PocketInput(second.id, "Trip", "#2E7D32", "cat_finance_savings"))); ok(tablet.pockets.put(trip, 1_000_00))
        // DEC-286: giving it up would take everything with it; renaming it loses nothing.
        assertEquals("CreateAccount BR-ACC-001 with [RecordTransaction, CreatePocket, MovePocketMoney]", tablet.refused())
        // Its initial balance no longer changes, because it has a movement; its name does.
        ok(tablet.accounts.update(second.copy(name = "Savings 2")))
        assertEquals(emptyList(), tablet.settle())
        ana.sync()
        compare("renamed", ana.holds(), tablet.holds())
        assertEquals(5_010_00L to 895_000_00L, ana.balance(second.id) to ana.balance(nequi))
    }

    @Test
    fun `an account created on both is given up with everything that touched it, and the rest arrives`(): Unit = runBlocking {
        val nequi = open("Nequi", 900_000_00); val cash = open("Cash", 10_000_00); ready()
        suspend fun savings(phone: Device) = ok(phone.accounts.create(AccountInput(name = "Savings", description = "", type = AccountType.SAVINGS, currency = "COP", color = "#2E7D32", initialBalanceMinor = 500_000_00)))
        savings(ana); ana.sync()
        val second = savings(tablet)
        ok(tablet.transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 300_000_00, sourceAccountId = second, destinationAccountId = cash, paymentMethod = PaymentMethod.BANK_TRANSFER)))
        ok(tablet.expense(cash, 4_000_00)); ok(tablet.expense(cash, 250_000_00)); ok(tablet.expense(cash, 5_000_00)); ok(tablet.expense(nequi, 1_000_00))
        // Only the expense that needed the transfer goes with it: the small ones fit in what there was.
        assertEquals(listOf("CreateAccount BR-ACC-001 with [RecordTransaction, RecordTransaction]"), tablet.settle())
        ana.sync()
        compare("given up", ana.holds(), tablet.holds())
        assertEquals(1_000_00L to 899_000_00L, ana.balance(cash) to ana.balance(nequi))
    }

    @Test
    fun `money sent from an account closed on the other phone is given up with what was paid with it`(): Unit = runBlocking {
        val old = open("Old", 500_000_00); val cash = open("Cash", 10_000_00); val bank = open("Bank", 0); val gold = card(); ready()
        // An account closes once it is empty.
        ok(ana.transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 500_000_00, sourceAccountId = old, destinationAccountId = bank, paymentMethod = PaymentMethod.BANK_TRANSFER)))
        ok(ana.accounts.disable(old)); ana.sync()
        ok(tablet.transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 400_000_00, sourceAccountId = old, destinationAccountId = cash, paymentMethod = PaymentMethod.BANK_TRANSFER)))
        val trip = ok(tablet.pockets.create(PocketInput(cash, "Trip", "#2E7D32", "cat_finance_savings"))); ok(tablet.pockets.put(trip, 300_000_00))
        ok(tablet.transactions.record(movement(TransactionType.EXPENSE, gold, 90_000_00, PaymentMethod.CREDIT_CARD) { it.copy(installments = 3) }))
        val installment = tablet.db.plans().pending().filter { it.principalMinor != null }.minBy { it.dueDate }.id
        ok(tablet.planned.payInstallment(installment, cash))
        ok(tablet.expense(cash, 2_000_00))
        val refused = tablet.settle()
        assertEquals(1, refused.size); assertEquals("with [MovePocketMoney, ConfirmOccurrence]", refused.single().substringAfter(' ').substringAfter(' '))
        ana.sync()
        compare("given up", ana.holds(), tablet.holds())
        assertEquals(listOf(8_000_00L, 0L, 500_000_00L, -90_000_00L), listOf(cash, old, bank, gold).map { ana.balance(it) })
        assertEquals(0L, ana.db.pockets().pocket(trip)!!.amountMinor)
    }
}
