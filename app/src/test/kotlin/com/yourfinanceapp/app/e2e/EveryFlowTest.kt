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
import com.yourfinanceapp.rules.budget.BudgetPeriod
import com.yourfinanceapp.rules.card.FeeFrequency
import com.yourfinanceapp.rules.counterparty.CounterpartyKind
import com.yourfinanceapp.rules.debt.DebtAction
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.debt.DebtSource
import com.yourfinanceapp.rules.interest.PrepayMode
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.OperatingCost
import com.yourfinanceapp.rules.ledger.OriginalAmount
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.planned.RecurrenceSpec
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Each flow of one person, from the phone to a real server and to another phone of theirs. The phone works alone
 * and shows its own result at once; [mirrored] checks that the server reached the same one, and that the other
 * phone receives all of it. It runs as [TwoPhonesTest] does, only with `YFA_E2E_URL`.
 */
@RunWith(RobolectricTestRunner::class)
class EveryFlowTest {
    private val url = System.getenv("YFA_E2E_URL").orEmpty()
    private lateinit var ana: Device
    private lateinit var tablet: Device
    private val today = LocalDate.now(java.time.ZoneId.of("America/Bogota"))

    @Before
    fun phones() = runBlocking {
        assumeTrue("YFA_E2E_URL is not set", url.isNotBlank())
        ana = Device(url, "Ana").also { it.register() }
        tablet = ana.anotherPhone()
    }

    @After
    fun close() {
        phones.forEach { it.db.close() }
        assertEquals(emptyList(), found)
    }

    private val phones get() = listOfNotNull(if (::ana.isInitialized) ana else null, if (::tablet.isInitialized) tablet else null)

    private val found = mutableListOf<String>()

    /** What differs between two phones, one line for each value; 10 and 10.00 are the same. */
    private fun compare(step: String, one: Map<String, Map<String, String>>, other: Map<String, Map<String, String>>, except: Set<String> = emptySet()) = (one.keys - except).forEach { table ->
        val a = one.getValue(table); val b = other.getValue(table)
        fun number(value: String?) = value?.toBigDecimalOrNull()?.stripTrailingZeros()
        fun same(x: String?, y: String?) = x == y || (number(x) != null && number(x) == number(y))
        (a.keys + b.keys).filter { it.substringAfterLast('.') !in except && !same(a[it], b[it]) }.forEach { found += "$step | $table ${it.takeLast(45)}: ${a[it]} / ${b[it]}" }
    }

    /** What the phone did alone is what the server answers, and it all reaches the other phone. */
    private suspend fun mirrored(step: String) {
        val alone = ana.holds()
        ana.sync()
        val answered = ana.holds()
        // The server dates what it receives, values it in the local currency and says who owns what can be shared.
        compare("$step (server)", alone, answered, except = setOf("updatedAt", "localRate", "membership"))
        tablet.sync()
        compare("$step (other phone)", answered, tablet.holds())
    }

    private suspend fun open(name: String, balance: Long, type: AccountType = AccountType.SAVINGS): String =
        ok(ana.accounts.create(AccountInput(name = name, description = name, type = type, currency = "COP", color = "#2E7D32", initialBalanceMinor = balance)))

    private suspend fun card(owed: Long = 0): String = ok(ana.accounts.create(AccountInput(
        name = "Gold", description = "Gold", type = AccountType.CREDIT_CARD, currency = "COP", color = "#1A2B3C", initialBalanceMinor = -owed, creditLimitMinor = 5_000_000_00,
        interestRate = BigDecimal("2.1594"), rateType = RateType.MV, cashAdvanceRate = BigDecimal("2.2001"), cutoffDay = 15, paymentDay = 2)))

    private suspend fun movement(type: TransactionType, account: String, amount: Long, method: PaymentMethod = PaymentMethod.CASH, change: (TransactionInput) -> TransactionInput = { it }) =
        TransactionInput(type = type, amountMinor = amount, accountId = account, categoryId = ana.category(type), paymentMethod = method).let(change)

    private suspend fun pending(plan: String) = ana.db.plans().occurrencesOf(plan).filter { it.state == "pending" }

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
        val plan = ana.db.plans().occurrence(ana.db.plans().pending().filter { it.principalMinor == 100_000_00L }.minBy { it.dueDate }.id)!!
        ok(ana.planned.payInstallment(plan.id, nequi))
        mirrored("the first installment")
        ok(ana.planned.prepay(plan.plannedPaymentId, nequi, 50_000_00, PrepayMode.LOWER))
        mirrored("money ahead of its installments")
        ok(ana.transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 60_000_00, sourceAccountId = nequi, destinationAccountId = gold, paymentMethod = PaymentMethod.BANK_TRANSFER)))
        mirrored("the card is paid")
        ok(ana.transactions.cardCashback(gold, 5_000_00))
        mirrored("its cashback")
    }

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
