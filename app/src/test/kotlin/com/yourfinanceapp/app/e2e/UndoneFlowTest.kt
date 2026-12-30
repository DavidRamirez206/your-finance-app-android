package com.yourfinanceapp.app.e2e

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.debts.domain.DebtRecordInput
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.pockets.domain.PocketInput
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.debt.DebtAction
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.debt.DebtSource
import com.yourfinanceapp.rules.interest.PrepayMode
import com.yourfinanceapp.rules.interest.RateType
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

/** What is recorded can be taken back: after each deletion the phone, the server and the other phone are as before it. */
@RunWith(RobolectricTestRunner::class)
open class UndoneFlowTest : MirroredTest() {
    /** Records with [change], deletes it with [undo], and nothing of it is left anywhere: neither money nor installments. */
    private suspend fun undone(step: String, change: suspend () -> String, undo: suspend (String) -> RuleResult<*>) {
        val before = totals()
        val id = change()
        mirrored(step)
        ok(undo(id))
        mirrored("$step, deleted")
        assertEquals(before, totals(), "$step, deleted")
        // Both without connection in between.
        ok(undo(change()))
        mirrored("$step, deleted before the server knew")
        assertEquals(before, totals(), "$step, deleted before the server knew")
    }

    /** Every balance, what each pocket holds, what each debt owes and what is still to pay. */
    private suspend fun totals(): List<String> = ana.db.run {
        ledger().observeAccountsOnce().map { "${it.name} ${it.balanceMinor}" }.sorted() + pockets().all().map { "${it.name} ${it.amountMinor}" } +
            planning().debts().map { "${it.id} ${it.outstandingMinor} ${it.status}" }.sorted() +
            plans().pending().map { "${it.id} ${it.dueDate} ${it.principalMinor} ${it.interestMinor}" }.sorted()
    }

    /** As the detail of a movement does: what belongs to a debt is taken back through it. */
    private suspend fun takenBack(id: String): RuleResult<*> = if (ana.db.ledger().transaction(id)!!.origin == "debt") ana.debts.deleteMovement(id) else ana.transactions.delete(id)

    private suspend fun first(): String = ana.db.plans().pending().filter { it.principalMinor != null }.minBy { it.dueDate }.id

    private fun transfer(from: String, to: String, amount: Long, installments: Int = 1) = TransactionInput(type = TransactionType.TRANSFER, amountMinor = amount, sourceAccountId = from, destinationAccountId = to,
        paymentMethod = PaymentMethod.BANK_TRANSFER, installments = installments)

    @Test
    fun `everything done with a credit card is taken back`(): Unit = runBlocking {
        val nequi = open("Nequi", 900_000_00); val gold = card(owed = 100_000_00)
        val delete: suspend (String) -> RuleResult<*> = { ana.transactions.delete(it) }
        undone("a purchase in installments", { ok(ana.transactions.record(movement(TransactionType.EXPENSE, gold, 300_000_00, PaymentMethod.CREDIT_CARD) { it.copy(installments = 6) })) }, delete)
        undone("a cash advance", { ok(ana.transactions.record(transfer(gold, nequi, 80_000_00, installments = 3))) }, delete)
        undone("a payment of the card", { ok(ana.transactions.record(transfer(nequi, gold, 50_000_00))) }, delete)
        undone("a cashback", { ok(ana.transactions.cardCashback(gold, 5_000_00)) }, delete)
        val buy = movement(TransactionType.EXPENSE, gold, 120_000_00, PaymentMethod.CREDIT_CARD) { it.copy(installments = 4) }
        ok(ana.transactions.record(buy))
        mirrored("a purchase that stays")
        undone("a refund of the purchase", { ok(ana.transactions.refund(buy.id, 20_000_00)) }, delete)
        val plan = ana.db.plans().occurrence(first())!!.plannedPaymentId
        undone("money ahead", { ok(ana.planned.prepay(plan, nequi, 30_000_00, PrepayMode.LOWER)) }, delete)
        undone("money ahead that shortens it", { ok(ana.planned.prepay(plan, nequi, 30_000_00, PrepayMode.FEWER)) }, delete)
        ok(ana.transactions.edit(buy.copy(installments = 12, amountMinor = 240_000_00)))
        mirrored("the purchase is corrected to other installments")
        ok(ana.transactions.edit(buy.copy(accountId = nequi, installments = 1, amountMinor = 240_000_00, paymentMethod = PaymentMethod.MOBILE_PAYMENT)))
        mirrored("it was paid from the account")
        assertEquals(0, ana.db.plans().pending().size)
        ok(ana.transactions.edit(buy.copy(installments = 2, amountMinor = 10_000_00)))
        mirrored("it was the card after all")
        ok(ana.transactions.delete(buy.id))
        mirrored("and it never happened")
        assertEquals(900_000_00L to -100_000_00L, tablet.balance(nequi) to tablet.balance(gold))
    }

    @Test
    fun `the installments paid are taken back, in the order they were paid`(): Unit = runBlocking {
        val nequi = open("Nequi", 2_000_000_00); val gold = card()
        ok(ana.transactions.record(movement(TransactionType.EXPENSE, gold, 300_000_00, PaymentMethod.CREDIT_CARD) { it.copy(installments = 3) }))
        val bank = ok(ana.people.createBank("First bank"))
        ok(ana.debts.create(DebtInput(kind = DebtKind.BORROWED, counterpartyId = bank, accountId = nequi, amountMinor = 1_200_000_00, currency = "COP", dueDate = null, source = DebtSource.BANK_LOAN,
            interestRate = BigDecimal("1.5"), rateType = RateType.MV, termMonths = 6, insuranceMinor = 2_000_00)))
        ok(ana.accounts.create(AccountInput(name = "House", description = "", type = AccountType.MORTGAGE, currency = "COP", color = "#2E7D32", initialBalanceMinor = -6_000_000_00, interestRate = BigDecimal("12.5"), rateType = RateType.EA, termMonths = 60)))
        mirrored("a purchase, a bank loan and a mortgage")
        val before = totals()
        val plans = ana.db.plans().pending().map { it.plannedPaymentId }.distinct()
        assertEquals(3, plans.size)
        plans.forEach { plan ->
            val occurrence = pending(plan).minBy { it.dueDate }.id
            repeat(2) { round ->
                ok(ana.planned.payInstallment(occurrence, nequi))
                if (round == 0) mirrored("an installment")
                val paid = ana.db.ledger().installmentTransactions(occurrence).filter { !it.deleted }
                ok(takenBack(paid.last().id))
                mirrored("an installment, deleted $round")
                assertEquals(before, totals())
            }
            ok(ana.planned.prepay(plan, nequi, 100_000_00, PrepayMode.FEWER).also { mirrored("money ahead") }.let { prepaid -> takenBack(ok(prepaid)) })
            mirrored("money ahead, deleted")
            assertEquals(before, totals())
        }
    }

    @Test
    fun `debts and their movements are taken back`(): Unit = runBlocking {
        val nequi = open("Nequi", 900_000_00); val luis = ok(ana.people.create("Luis", "Prueba")); val bank = ok(ana.people.createBank("First bank"))
        suspend fun debt(kind: DebtKind, amount: Long) = ok(ana.debts.create(DebtInput(kind = kind, counterpartyId = luis, accountId = nequi, amountMinor = amount, currency = "COP", dueDate = today.plusDays(9))))
        suspend fun origin(id: String) = ana.db.debts().debt(id)!!.originTransactionId!!
        undone("lent", { origin(debt(DebtKind.LENT, 100_000_00)) }) { ana.debts.deleteMovement(it) }
        undone("borrowed", { origin(debt(DebtKind.BORROWED, 100_000_00)) }) { ana.debts.deleteMovement(it) }
        undone("a bank loan", { origin(ok(ana.debts.create(DebtInput(kind = DebtKind.BORROWED, counterpartyId = bank, accountId = nequi, amountMinor = 1_200_000_00, currency = "COP", dueDate = null, source = DebtSource.BANK_LOAN,
            interestRate = BigDecimal("29.2230"), rateType = RateType.EA, termMonths = 12)))) }) { ana.debts.deleteMovement(it) }
        val lent = debt(DebtKind.LENT, 100_000_00)
        mirrored("lent, and it stays")
        suspend fun record(action: DebtAction, amount: Long) = DebtRecordInput(debtId = lent, action = action, accountId = nequi, amountMinor = amount).also { ok(ana.debts.addRecord(it)) }.transactionId
        undone("part comes back", { record(DebtAction.REPAY, 40_000_00) }) { ana.debts.deleteMovement(it) }
        undone("all comes back", { record(DebtAction.REPAY, 100_000_00) }) { ana.debts.deleteMovement(it) }
        undone("more is lent", { record(DebtAction.INCREASE, 10_000_00) }) { ana.debts.deleteMovement(it) }
        undone("the rest is forgiven", { ok(ana.debts.forgive(lent)) }) { ana.debts.forgive(lent, undo = true) }
    }

    @Test
    fun `what a planned payment became is taken back`(): Unit = runBlocking {
        val nequi = open("Nequi", 900_000_00); val payroll = open("Payroll", 100_000_00, AccountType.CHECKING); val gold = card()
        val trip = ok(ana.pockets.create(PocketInput(nequi, "Trip", "#2E7D32", "cat_finance_savings", incomePercent = BigDecimal("12.5"))))
        fun plan(type: TransactionType, name: String, category: String?) = PlannedPaymentInput(type = type, name = name, categoryId = category, accountId = nequi, amountMinor = 60_000_00, currency = "COP",
            paymentMethod = PaymentMethod.CASH, paymentDate = today, recurrence = RecurrenceSpec("month", end = "never"))
        val bill = ok(ana.planned.create(plan(TransactionType.EXPENSE, "Power", ana.category(TransactionType.EXPENSE))))
        val salary = ok(ana.planned.create(plan(TransactionType.INCOME, "Salary", ana.category(TransactionType.INCOME))))
        val save = ok(ana.planned.create(plan(TransactionType.TRANSFER, "Savings", null).copy(paymentMethod = PaymentMethod.BANK_TRANSFER, destinationAccountId = payroll)))
        mirrored("three plans")
        suspend fun transaction(occurrence: String) = ana.db.plans().occurrence(occurrence)!!.transactionId!!
        listOf(bill to nequi, bill to gold, salary to nequi, save to nequi).forEach { (id, from) ->
            val next = pending(id).minBy { it.dueDate }.id
            undone("confirmed from ${if (from == gold) "the card" else "the account"}", {
                ok(ana.planned.confirm(next, from = from.takeIf { it != nequi }, method = PaymentMethod.CREDIT_CARD.takeIf { from == gold })); transaction(next)
            }) { ana.transactions.delete(it) }
        }
        assertEquals(0L, tablet.db.pockets().pocket(trip)!!.amountMinor)
    }

    @Test
    fun `an expense, its refund and a transfer with its cost are taken back`(): Unit = runBlocking {
        val nequi = open("Nequi", 900_000_00); val cash = open("Cash", 100_000_00, AccountType.CASH)
        val delete: suspend (String) -> RuleResult<*> = { ana.transactions.delete(it) }
        undone("an income", { ok(ana.transactions.record(movement(TransactionType.INCOME, nequi, 70_000_00))) }, delete)
        val tv = ok(ana.transactions.record(movement(TransactionType.EXPENSE, nequi, 200_000_00)))
        mirrored("an expense")
        undone("part of it refunded", { ok(ana.transactions.refund(tv, 30_000_00)) }, delete)
        undone("a cashback of it", { ok(ana.transactions.refund(tv, 2_000_00, cashback = true)) }, delete)
        undone("all of it refunded", { ok(ana.transactions.refund(tv, 200_000_00)) }, delete)
        ok(ana.transactions.recordTransfer(transfer(nequi, cash, 50_000_00), 1_000_00)).forEach { ok(ana.transactions.delete(it)) }
        mirrored("a transfer and its cost, deleted before the server knew")
        val both = ok(ana.transactions.recordTransfer(transfer(nequi, cash, 50_000_00), 1_000_00))
        mirrored("a transfer and its cost")
        both.forEach { ok(ana.transactions.delete(it)) }
        mirrored("both deleted")
        assertEquals(700_000_00L to 100_000_00L, tablet.balance(nequi) to tablet.balance(cash))
    }
}
