package com.yourfinanceapp.app.e2e

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.budgets.domain.BudgetInput
import com.yourfinanceapp.app.cards.domain.FeeInput
import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.debts.domain.DebtRecordInput
import com.yourfinanceapp.app.goals.domain.GoalInput
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.pockets.domain.PocketInput
import com.yourfinanceapp.app.shopping.domain.ItemInput
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.account.CardCharging
import com.yourfinanceapp.rules.budget.BudgetPeriod
import com.yourfinanceapp.rules.card.FeeFrequency
import com.yourfinanceapp.rules.counterparty.CounterpartyKind
import com.yourfinanceapp.rules.debt.DebtAction
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.debt.DebtSource
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.interest.PlanMethod
import com.yourfinanceapp.rules.interest.PrepayMode
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.OperatingCost
import com.yourfinanceapp.rules.ledger.OriginalAmount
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
 * Each flow of one person, from the phone to a real server and to another phone of theirs.
 */
@RunWith(RobolectricTestRunner::class)
open class EveryFlowTest : MirroredTest() {
    @Test
    fun `accounts, their cards and the handling fee`(): Unit = runBlocking {
        val nequi = open("Nequi", 500_000_00); val payroll = open("Payroll", 300_000_00, AccountType.CHECKING)
        open("Wallet", 0, AccountType.CASH)
        mirrored("three accounts")
        val gold = card(owed = 1_250_000_00)
        mirrored("a card that already owes")
        assertEquals(-1_250_000_00, tablet.balance(gold))
        assertEquals("2.1594", tablet.db.ledger().account(gold)!!.interestRate)
        val visa = ok(ana.cards.createDebit("Visa", nequi, FeeInput("Fee", 15_000_00, today.plusMonths(1).withDayOfMonth(5), FeeFrequency.MONTHLY)))
        val master = ok(ana.cards.createDebit("Mastercard", nequi))
        mirrored("two debit cards, one with a fee")
        ok(ana.transactions.record(movement(TransactionType.EXPENSE, nequi, 10_000_00, PaymentMethod.DEBIT_CARD) { it.copy(debitCardId = master) }))
        mirrored("paid with one of them")
        ok(ana.cards.update(master, "Payroll card", payroll))
        ok(ana.cards.setFee(visa, null))
        mirrored("moved to another account and without fee")
        ok(ana.cards.delete(master))
        mirrored("the card is removed")
        ok(ana.transactions.recordTransfer(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 50_000_00, sourceAccountId = nequi, destinationAccountId = payroll, paymentMethod = PaymentMethod.BANK_TRANSFER), 1_000_00))
        mirrored("a transfer with its cost")
        assertEquals(439_000_00L to 350_000_00L, tablet.balance(nequi) to tablet.balance(payroll))
    }

    @Test
    fun `movements with everything they can carry, corrected and deleted`(): Unit = runBlocking {
        val nequi = open("Nequi", 500_000_00); val cash = open("Cash", 100_000_00, AccountType.CASH)
        val shop = ok(ana.people.create("Corner shop", null, kind = CounterpartyKind.COMPANY)); val bank = ok(ana.people.create("First bank", null, kind = CounterpartyKind.BANK))
        val tag = ok(ana.tags.create("Trip", "#112233"))
        mirrored("contacts and tag")
        val tv = movement(TransactionType.EXPENSE, nequi, 200_000_00, PaymentMethod.MOBILE_PAYMENT) { it.copy(note = "Screen", tagIds = listOf(tag), counterpartyId = shop, warrantyMonths = 12, warrantyProduct = "TV", occurredOn = today.minusDays(2)) }
        ok(ana.transactions.record(tv))
        mirrored("an expense with everything")
        ok(ana.transactions.edit(tv.copy(accountId = cash, amountMinor = 90_000_00, paymentMethod = PaymentMethod.CASH, counterpartyId = bank)))
        mirrored("corrected to another account and payee")
        assertEquals(500_000_00L to 10_000_00L, tablet.balance(nequi) to tablet.balance(cash))
        ok(ana.transactions.refund(tv.id, 30_000_00))
        mirrored("part of it is refunded")
        val sale = movement(TransactionType.INCOME, nequi, 80_000_00, PaymentMethod.BANK_TRANSFER) { it.copy(counterpartyId = shop, grossAmountMinor = 100_000_00, operatingCosts = listOf(OperatingCost("Taxi", 20_000_00))) }
        ok(ana.transactions.record(sale))
        mirrored("a sale with its costs")
        ok(ana.transactions.reclassify(tv.id, "Kitchen", tv.categoryId, emptyList()))
        mirrored("an older one is classified again")
        ok(ana.transactions.delete(sale.id))
        mirrored("the last one is deleted")
        assertEquals(500_000_00, tablet.balance(nequi))
    }

    @Test
    fun `a credit card buys in installments, advances cash and is paid`(): Unit = runBlocking {
        val nequi = open("Nequi", 900_000_00); val gold = card(owed = 100_000_00)
        val buys = movement(TransactionType.EXPENSE, gold, 300_000_00, PaymentMethod.CREDIT_CARD) { it.copy(installments = 3) }
        ok(ana.transactions.record(buys))
        mirrored("a purchase in three installments")
        ok(ana.transactions.record(movement(TransactionType.EXPENSE, gold, 120_000_00, PaymentMethod.CREDIT_CARD) { it.copy(installments = 6, interestFree = true) }))
        mirrored("another without interest")
        ok(ana.transactions.record(movement(TransactionType.EXPENSE, gold, 50_000_00, PaymentMethod.CREDIT_CARD)))
        mirrored("another in one")
        ok(ana.transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 200_000_00, sourceAccountId = gold, destinationAccountId = nequi, paymentMethod = PaymentMethod.CASH, installments = 2)))
        mirrored("a cash advance")
        assertEquals(1_100_000_00L to -770_000_00L, tablet.balance(nequi) to tablet.balance(gold))
        val plan = pending(planOf(buys.id)).minBy { it.dueDate }
        ok(ana.planned.payInstallment(plan.id, nequi))
        mirrored("the first installment")
        ok(ana.planned.prepay(plan.plannedPaymentId, nequi, 50_000_00, PrepayMode.LOWER))
        mirrored("money ahead of its installments")
        ok(ana.transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 60_000_00, sourceAccountId = nequi, destinationAccountId = gold, paymentMethod = PaymentMethod.BANK_TRANSFER)))
        mirrored("the card is paid")
        ok(ana.transactions.cardCashback(gold, 5_000_00))
        mirrored("its cashback")
    }

    /** BR-ACC-037: what is pending is calculated on the phone alone as the server does, also what a payment ahead and a refund keep. */
    @Test
    fun `a card charges as its bank does`(): Unit = runBlocking {
        val nequi = open("Nequi", 3_000_000_00); val gold = card()
        val down = CardCharging(PlanMethod.CONSTANT_PRINCIPAL); val bank = CardCharging(PlanMethod.FIXED_INSTALLMENT, firstInterestFree = true, 36, 24, 2, interestInOne = true)
        suspend fun buys(amount: Long, installments: Int, change: (TransactionInput) -> TransactionInput = { it }) =
            movement(TransactionType.EXPENSE, gold, amount, PaymentMethod.CREDIT_CARD) { change(it.copy(installments = installments)) }.also { ok(ana.transactions.record(it)) }.id
        suspend fun next(origin: String) = pending(planOf(origin)).minBy { it.dueDate }
        ok(ana.accounts.setCharging(gold, down))
        mirrored("it goes down")
        val laptop = buys(1_200_000_00, 12); buys(90_000_00, 3) { it.copy(interestFree = true) }
        ok(ana.planned.payInstallment(next(laptop).id, nequi))
        val ahead = ok(ana.planned.prepay(planOf(laptop), nequi, 100_000_00, PrepayMode.LOWER))
        ok(ana.transactions.refund(laptop, 70_000_00))
        mirrored("a purchase paid, paid ahead and refunded")
        ok(ana.accounts.setCharging(gold, bank, pendingToo = true))
        mirrored("as the bank does, also what is pending")
        assertEquals(1, pending(planOf(laptop)).dropLast(1).map { it.installmentMinor }.distinct().size)
        ok(ana.transactions.delete(ana.db.home().latest(1).single().id)); ok(ana.transactions.delete(ahead))
        mirrored("the refund and the payment ahead are deleted, and what returns is charged in the new way")
        val tv = buys(600_000_00, 6); buys(50_000_00, 1) { it.copy(interestInOne = true) }
        mirrored("a purchase whose first payment has no interest, and one in one installment that has it")
        ok(ana.transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 400_000_00, sourceAccountId = gold, destinationAccountId = nequi, paymentMethod = PaymentMethod.CASH, installments = 36)))
        mirrored("a cash advance")
        assertEquals(0L, next(tv).interestMinor)
        ok(ana.planned.payInstallment(next(tv).id, nequi))
        ok(ana.planned.prepay(planOf(tv), nequi, pending(planOf(tv)).sumOf { it.principalMinor!! }, PrepayMode.FEWER))
        mirrored("everything ahead but the interest that was waiting")
        val waiting = next(tv)
        assertEquals(0L to 12_956_40L, waiting.principalMinor to waiting.interestMinor)
        ok(ana.planned.payInstallment(waiting.id, nequi))
        mirrored("that interest alone")
        ok(ana.transactions.delete(ana.db.ledger().installmentTransactions(waiting.id).single { !it.deleted }.id))
        mirrored("and it is deleted")
        ok(ana.accounts.setCharging(gold, down, pendingToo = true))
        mirrored("it goes down again")
        ok(ana.accounts.update(AccountInput(id = gold, name = "Gold two", description = "", type = AccountType.CREDIT_CARD, currency = "COP", color = "#1A2B3C", creditLimitMinor = 6_000_000_00, interestRate = BigDecimal("1.9999"), rateType = RateType.MV)))
        mirrored("changing the card keeps how it charges")
        assertEquals(down, tablet.db.ledger().account(gold)!!.charging)
    }

    private fun planOf(movement: String) = PlanIds.payment(PlanIds.forTransaction(movement))

    @Test
    fun `money lent, borrowed, forgiven and a bank loan`(): Unit = runBlocking {
        val nequi = open("Nequi", 900_000_00)
        val luis = ok(ana.people.create("Luis", "Prueba")); val shop = ok(ana.people.create("Corner shop", null, kind = CounterpartyKind.COMPANY)); val bank = ok(ana.people.createBank("First bank"))
        mirrored("contacts")
        val lent = ok(ana.debts.create(DebtInput(kind = DebtKind.LENT, counterpartyId = luis, accountId = nequi, amountMinor = 100_000_00, currency = "COP", dueDate = today.plusDays(20), monthlyRate = BigDecimal("1.2345"))))
        mirrored("lent with interest")
        ok(ana.debts.addRecord(DebtRecordInput(debtId = lent, action = DebtAction.REPAY, accountId = nequi, amountMinor = 40_000_00)))
        mirrored("part comes back")
        ok(ana.debts.extend(lent, today.plusDays(50)))
        mirrored("more time")
        ok(ana.debts.forgive(lent))
        mirrored("the rest is forgiven")
        val owed = ok(ana.debts.create(DebtInput(kind = DebtKind.BORROWED, counterpartyId = shop, accountId = nequi, amountMinor = 70_000_00, currency = "COP", dueDate = null)))
        mirrored("borrowed from a company")
        ok(ana.debts.addRecord(DebtRecordInput(debtId = owed, action = DebtAction.INCREASE, accountId = nequi, amountMinor = 30_000_00)))
        ok(ana.debts.addRecord(DebtRecordInput(debtId = owed, action = DebtAction.REPAY, accountId = nequi, amountMinor = 100_000_00)))
        mirrored("more, and all of it is paid")
        val old = ok(ana.debts.create(DebtInput(kind = DebtKind.BORROWED, counterpartyId = luis, accountId = nequi, amountMinor = 55_000_00, currency = "COP", dueDate = null, existed = true)))
        mirrored("one from before the app")
        ok(ana.debts.deleteDebt(old))
        mirrored("deleted")
        val loan = ok(ana.debts.create(DebtInput(kind = DebtKind.BORROWED, counterpartyId = bank, accountId = nequi, amountMinor = 1_200_000_00, currency = "COP", dueDate = null, source = DebtSource.BANK_LOAN,
            interestRate = BigDecimal("29.2230"), rateType = RateType.EA, termMonths = 12, insuranceMinor = 2_000_00)))
        mirrored("a bank loan")
        val first = ana.db.plans().pending().filter { it.principalMinor != null }.minBy { it.dueDate }
        ok(ana.planned.payInstallment(first.id, nequi))
        mirrored("its first installment, of $loan")
    }

    @Test
    fun `planned payments are confirmed, changed, skipped and deleted`(): Unit = runBlocking {
        val nequi = open("Nequi", 900_000_00); val payroll = open("Payroll", 100_000_00, AccountType.CHECKING); val gold = card()
        val company = ok(ana.people.create("Power company", null, kind = CounterpartyKind.COMPANY))
        val tag = ok(ana.tags.create("House", "#112233"))
        val visa = ok(ana.cards.createDebit("Visa", nequi)); val master = ok(ana.cards.createDebit("Mastercard", nequi))
        val bill = PlannedPaymentInput(type = TransactionType.EXPENSE, name = "Power", categoryId = ana.category(TransactionType.EXPENSE), accountId = nequi, amountMinor = 60_000_00, currency = "COP",
            paymentMethod = PaymentMethod.DEBIT_CARD, counterpartyId = company, tagIds = listOf(tag), paymentDate = today.plusDays(1), recurrence = RecurrenceSpec("month", end = "never"), debitCardId = visa)
        val id = ok(ana.planned.create(bill))
        mirrored("a bill to a company with a debit card")
        ok(ana.planned.confirm(pending(id)[0].id))
        mirrored("paid as planned")
        ok(ana.planned.confirm(pending(id)[0].id, amountMinor = 65_000_00, debitCardId = master))
        mirrored("paid with another card and amount")
        ok(ana.planned.confirm(pending(id)[0].id, from = gold, method = PaymentMethod.CREDIT_CARD))
        mirrored("paid with the credit card")
        ok(ana.planned.skip(pending(id)[0].id))
        mirrored("skipped")
        ok(ana.planned.update(bill.copy(id = id, amountMinor = 70_000_00, name = "Energy", debitCardId = master)))
        mirrored("changed")
        val salary = ok(ana.planned.create(PlannedPaymentInput(type = TransactionType.INCOME, name = "Salary", categoryId = ana.category(TransactionType.INCOME), accountId = payroll, amountMinor = 2_000_000_00, currency = "COP",
            paymentMethod = PaymentMethod.BANK_TRANSFER, counterpartyId = company, paymentDate = today)))
        ok(ana.planned.confirm(pending(salary)[0].id))
        mirrored("a salary, once")
        val save = ok(ana.planned.create(PlannedPaymentInput(type = TransactionType.TRANSFER, name = "Savings", accountId = payroll, destinationAccountId = nequi, amountMinor = 100_000_00, currency = "COP",
            paymentMethod = PaymentMethod.BANK_TRANSFER, paymentDate = today, recurrence = RecurrenceSpec("week", end = "never"))))
        ok(ana.planned.confirm(pending(save)[0].id))
        mirrored("a transfer every week")
        val rent = ok(ana.planned.create(bill.copy(id = java.util.UUID.randomUUID().toString(), name = "Rent")))
        ok(ana.planned.delete(rent))
        mirrored("one that never happened is deleted")
    }

    @Test
    fun `part of each income goes to the pockets, that save for a goal`(): Unit = runBlocking {
        val nequi = open("Nequi", 0); val cash = open("Cash", 0, AccountType.CASH)
        val trip = ok(ana.pockets.create(PocketInput(nequi, "Trip", "#2E7D32", "cat_finance_savings", incomePercent = BigDecimal("10"))))
        val house = ok(ana.pockets.create(PocketInput(nequi, "House", "#2E7D32", "cat_finance_savings", incomePercent = BigDecimal("33.33"))))
        ok(ana.goals.create(GoalInput("Japan", null, 1_000_000_00, "COP", 0, today.plusDays(90), "#2E7D32", "cat_finance_savings", pocketIds = listOf(trip))))
        mirrored("two pockets that take part, and a goal")
        val salary = movement(TransactionType.INCOME, nequi, 100_000_01, PaymentMethod.BANK_TRANSFER)
        ok(ana.transactions.record(salary))
        mirrored("an income")
        assertEquals(10_000_00L to 33_330_00L, tablet.db.pockets().pocket(trip)!!.amountMinor to tablet.db.pockets().pocket(house)!!.amountMinor)
        ok(ana.transactions.edit(salary.copy(amountMinor = 50_000_00)))
        mirrored("corrected before the other phone knew")
        ok(ana.pockets.take(trip, 4_000_00))
        ok(ana.transactions.edit(salary.copy(accountId = cash, amountMinor = 50_000_00)))
        mirrored("it arrived somewhere else")
        assertEquals(0L to 0L, tablet.db.pockets().pocket(trip)!!.amountMinor to tablet.db.pockets().pocket(house)!!.amountMinor)
        val other = movement(TransactionType.INCOME, nequi, 20_000_00)
        ok(ana.transactions.record(other)); ok(ana.transactions.delete(other.id))
        mirrored("recorded and deleted without connection")
        ok(ana.pockets.update(PocketInput(nequi, "House", "#2E7D32", "cat_finance_savings", id = house)))
        ok(ana.transactions.record(movement(TransactionType.INCOME, nequi, 10_000_00)))
        mirrored("one stops taking part")
        assertEquals("BR-ACC-032 goal", refusal(ana.pockets.delete(trip)))
        ok(ana.pockets.put(house, 1_00))
        assertEquals("BR-ACC-032 not_empty", refusal(ana.pockets.delete(house)))
        ok(ana.pockets.take(house, 1_00))
        ok(ana.pockets.delete(house))
        mirrored("the empty one is deleted")
    }

    @Test
    fun `budgets, categories, tags and shopping lists`(): Unit = runBlocking {
        val nequi = open("Nequi", 900_000_00)
        val pets = ok(ana.categories.create("Pets", "cat_other_box", type = "expense")); val food = ok(ana.categories.create("Pet food", "cat_other_box", parentId = pets))
        val tag = ok(ana.tags.create("Dog", "#112233"))
        mirrored("own categories and tag")
        val budget = BudgetInput("Dog", null, BudgetPeriod.MONTHLY, amountMinor = 100_000_00, currency = "COP", categoryIds = listOf(food), accountIds = listOf(nequi), tagIds = listOf(tag), exceededAlert = true)
        val id = ok(ana.budgets.create(budget))
        mirrored("a budget with its scope")
        ok(ana.budgets.update(id, budget.copy(amountMinor = 150_000_00, tagIds = emptyList(), tendencyAlert = true)))
        ok(ana.categories.setVisibility(pets, false))
        ok(ana.tags.update(tag, "Doggo", "#445566"))
        mirrored("all of it changes")
        val list = ok(ana.shopping.create("Market", "Weekly", "COP", listOf(ItemInput("Milk", 5_000_00, quantity = 2), ItemInput("Bread"))))
        mirrored("a shopping list")
        val milk = ana.db.shopping().items(list).first { it.name == "Milk" }
        ok(ana.shopping.check(milk.id, true)); ok(ana.shopping.addItem(list, ItemInput("Eggs", 9_000_00))); ok(ana.shopping.updateItem(milk.id, "Milk 1 L", 6_000_00, 3))
        ok(ana.shopping.markRecorded(list, listOf(milk.id)))
        mirrored("bought and recorded")
        ok(ana.shopping.delete(list)); ok(ana.budgets.delete(id)); ok(ana.tags.delete(tag)); ok(ana.categories.delete(food))
        mirrored("all of it is deleted")
    }

    @Test
    fun `two days without connection arrive with the day each thing was made`(): Unit = runBlocking {
        ana.behind = java.time.Duration.ofDays(2)
        val nequi = open("Nequi", 500_000_00); val gold = card(owed = 10_000_00)
        val visa = ok(ana.cards.createDebit("Visa", nequi)); val luis = ok(ana.people.create("Luis", "Prueba"))
        val trip = ok(ana.pockets.create(PocketInput(nequi, "Trip", "#2E7D32", "cat_finance_savings", incomePercent = BigDecimal("25"))))
        val lent = ok(ana.debts.create(DebtInput(kind = DebtKind.LENT, counterpartyId = luis, accountId = nequi, amountMinor = 100_000_00, currency = "COP", dueDate = null)))
        ana.behind = java.time.Duration.ofDays(1)
        ok(ana.debts.addRecord(DebtRecordInput(debtId = lent, action = DebtAction.REPAY, accountId = nequi, amountMinor = 25_000_00)))
        ok(ana.transactions.record(movement(TransactionType.INCOME, nequi, 40_000_00)))
        ok(ana.transactions.record(movement(TransactionType.EXPENSE, nequi, 5_000_00, PaymentMethod.DEBIT_CARD) { it.copy(debitCardId = visa) }))
        ok(ana.transactions.record(movement(TransactionType.EXPENSE, gold, 90_000_00, PaymentMethod.CREDIT_CARD) { it.copy(installments = 3) }))
        ok(ana.shopping.create("Market", null, "COP", (1..9).map { ItemInput("Item $it") }))
        ana.behind = java.time.Duration.ZERO
        mirrored("all of it at once")
        assertEquals(10_000_00, tablet.db.pockets().pocket(trip)!!.amountMinor)
    }

    @Test
    fun `the handling fees nobody paid add up and are paid as far as the money goes`(): Unit = runBlocking {
        // The card was registered three months and a half ago.
        ana.behind = java.time.Duration.ofDays(105)
        val nequi = open("Nequi", 32_000_00); val gold = card()
        val visa = ok(ana.cards.createDebit("Visa", nequi, FeeInput("Fee", 15_000_00, today.minusDays(105), FeeFrequency.MONTHLY)))
        ok(ana.cards.setFee(gold, FeeInput("Gold fee", 20_000_00, today.minusDays(35), FeeFrequency.MONTHLY)))
        mirrored("two cards with their fees")
        ana.behind = java.time.Duration.ZERO
        val paid = ok(ana.cards.payOwed(visa))
        mirrored("paid until the money ends")
        assertEquals(2_000_00L, tablet.balance(nequi), "$paid")
        ok(ana.transactions.record(movement(TransactionType.INCOME, nequi, 50_000_00)))
        ok(ana.cards.payOwed(visa))
        mirrored("and the rest")
        assertEquals(52_000_00L - 2 * 15_000_00L, tablet.balance(nequi))
        ok(ana.cards.payOwed(gold))
        mirrored("the credit card pays its own")
        assertEquals(-40_000_00L, tablet.balance(gold))
        ok(ana.cards.setFee(visa, FeeInput("Fee", 9_000_00, today.plusDays(3), FeeFrequency.YEARLY)))
        mirrored("the next ones cost something else")
        assertEquals(52_000_00L - 2 * 15_000_00L, tablet.balance(nequi))
    }

    @Test
    fun `a bank loan is paid to the end and its debt closes`(): Unit = runBlocking {
        val nequi = open("Nequi", 900_000_00); val bank = ok(ana.people.createBank("First bank"))
        val loan = ok(ana.debts.create(DebtInput(kind = DebtKind.BORROWED, counterpartyId = bank, accountId = nequi, amountMinor = 600_000_00, currency = "COP", dueDate = null, source = DebtSource.BANK_LOAN,
            interestRate = BigDecimal("1.5"), rateType = RateType.MV, termMonths = 3, insuranceMinor = 2_000_00)))
        mirrored("a loan of three installments")
        suspend fun left() = ana.db.plans().pending().filter { it.principalMinor != null }.sortedBy { it.dueDate }
        ok(ana.planned.payInstallment(left().first().id, nequi))
        mirrored("the first")
        ok(ana.planned.prepay(left().first().plannedPaymentId, nequi, 100_000_00, PrepayMode.LOWER))
        mirrored("money ahead")
        left().forEach { ok(ana.planned.payInstallment(it.id, nequi)); mirrored("another") }
        assertEquals(emptyList(), left())
        assertEquals(0L to "closed", tablet.db.debts().debt(loan)!!.let { it.outstandingMinor to it.status })
    }

    @Test
    fun `money in another currency`(): Unit = runBlocking {
        val nequi = open("Nequi", 900_000_00)
        assertEquals("Done", ana.currencies.add("USD")::class.simpleName)
        mirrored("another currency")
        val dollars = ok(ana.accounts.create(AccountInput(name = "Dollars", description = "", type = AccountType.SAVINGS, currency = "USD", color = "#2E7D32", initialBalanceMinor = 500_00)))
        mirrored("an account in it")
        ok(ana.transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 400_000_00, sourceAccountId = nequi, destinationAccountId = dollars, destinationAmountMinor = 100_00, paymentMethod = PaymentMethod.BANK_TRANSFER)))
        mirrored("a transfer between both")
        ok(ana.transactions.record(movement(TransactionType.EXPENSE, nequi, 40_000_00) { it.copy(original = OriginalAmount(10_00, "USD")) }))
        mirrored("an expense typed in dollars")
        val luis = ok(ana.people.create("Luis", "Prueba"))
        val lent = ok(ana.debts.create(DebtInput(kind = DebtKind.LENT, counterpartyId = luis, accountId = nequi, amountMinor = 20_00, currency = "USD", accountAmountMinor = 80_000_00, dueDate = null)))
        ok(ana.debts.addRecord(DebtRecordInput(debtId = lent, action = DebtAction.REPAY, accountId = dollars, amountMinor = 5_00)))
        mirrored("lent in dollars from pesos")
        val plan = ok(ana.planned.create(PlannedPaymentInput(type = TransactionType.EXPENSE, name = "Movies", categoryId = ana.category(TransactionType.EXPENSE), accountId = nequi, amountMinor = 12_00, currency = "USD",
            paymentMethod = PaymentMethod.CASH, paymentDate = today, recurrence = RecurrenceSpec("month", end = "never"))))
        ok(ana.planned.confirm(pending(plan)[0].id, amountMinor = 48_000_00, plannedMinor = 12_00))
        mirrored("planned in dollars and paid in pesos")
        assertEquals(332_000_00L to 605_00L, tablet.balance(nequi) to tablet.balance(dollars))
    }

    @Test
    fun `accounts are changed, closed and deleted with what they have`(): Unit = runBlocking {
        val nequi = open("Nequi", 900_000_00)
        val car = AccountInput(name = "Car", description = "", type = AccountType.LOAN, currency = "COP", color = "#2E7D32", initialBalanceMinor = -1_200_000_00, interestRate = BigDecimal("1.5432"), rateType = RateType.MV, termMonths = 12)
        ok(ana.accounts.create(car))
        mirrored("a loan with its installments")
        ok(ana.accounts.update(car.copy(name = "New car", interestRate = BigDecimal("20.5"), rateType = RateType.EA, termMonths = 24)))
        mirrored("its terms change")
        ok(ana.planned.payInstallment(ana.db.plans().pending().filter { it.principalMinor != null }.minBy { it.dueDate }.id, nequi))
        mirrored("its first installment")
        val gold = card()
        val input = AccountInput(id = gold, name = "Platinum", description = "", type = AccountType.CREDIT_CARD, currency = "COP", color = "#1A2B3C", creditLimitMinor = 7_000_000_00,
            interestRate = BigDecimal("28.1"), rateType = RateType.NAMV, minAlertEnabled = false, excludedFromStatistics = true)
        ok(ana.accounts.update(input))
        mirrored("a card changes its limit, rate and days")
        ok(ana.accounts.disable(gold)); mirrored("closed"); ok(ana.accounts.enable(gold)); mirrored("open again")
        val old = open("Old", 50_000_00)
        ok(ana.cards.createDebit("Visa", old)); val pocket = ok(ana.pockets.create(PocketInput(old, "Trip", "#2E7D32", "cat_finance_savings", incomePercent = BigDecimal("5")))); ok(ana.pockets.put(pocket, 10_000_00))
        mirrored("an account with card and pocket")
        ok(ana.accounts.delete(old)); ok(ana.accounts.delete(gold))
        mirrored("both are deleted with what they had")
        assertEquals(listOf("Nequi", "New car"), tablet.db.ledger().observeAccountsOnce().map { it.name }.sorted())
    }
}
