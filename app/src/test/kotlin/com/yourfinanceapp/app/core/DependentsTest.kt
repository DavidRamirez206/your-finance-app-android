package com.yourfinanceapp.app.core

import com.yourfinanceapp.app.categories.domain.CategoryUseCases
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.upsert
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.sync.UploadOutcome
import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.debts.domain.DebtRecordInput
import com.yourfinanceapp.app.debts.domain.DebtUseCases
import com.yourfinanceapp.app.pockets.domain.PocketInput
import com.yourfinanceapp.app.pockets.domain.PocketUseCases
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.tags.domain.TagUseCases
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.sync.GiveUpQuestion
import com.yourfinanceapp.rules.debt.DebtAction
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** DEC-286: a stopped change is given up with the ones that cannot be made without it, and the rest go on. */
class DependentsTest : SharedThingsTest() {
    private val pockets by lazy { PocketUseCases(db, Outbox(db.outbox()), clock) }
    private val debts by lazy { DebtUseCases(db, Outbox(db.outbox()), clock) }
    private val tags by lazy { TagUseCases(db, Outbox(db.outbox()), clock) }

    private suspend fun move(id: String, type: TransactionType, account: String, minor: Long, change: (TransactionInput) -> TransactionInput = { it }): String {
        later()
        return ok(transactions.record(change(TransactionInput(id = id, type = type, amountMinor = minor, accountId = account, categoryId = if (type == TransactionType.INCOME) salary else groceries, paymentMethod = PaymentMethod.BANK_TRANSFER))))
    }
    private suspend fun spend(id: String, account: String, minor: Long, change: (TransactionInput) -> TransactionInput = { it }) = move(id, TransactionType.EXPENSE, account, minor, change)
    private suspend fun earn(id: String, account: String, minor: Long) = move(id, TransactionType.INCOME, account, minor)

    /** The server has everything recorded so far. */
    private suspend fun uploaded() { assertEquals(UploadOutcome.DONE, uploader.upload()); later() }

    /** The server refuses the oldest change; what would be given up with it. */
    private suspend fun refused(rule: String = "BR-TRX-012"): List<String> {
        api.willAnswer(CommandResult.Rejected(rule, null))
        assertEquals(UploadOutcome.BLOCKED, uploader.upload())
        return uploader.givenUpWith(db.outbox().head()!!.position)!!.map { it.entityId }
    }

    private suspend fun giveUp(): Boolean {
        val head = db.outbox().head()!!
        return uploader.discard(head.position, uploader.givenUpWith(head.position)!!.map { it.position })
    }

    @Test
    fun `AC-XCT-007-01 the expenses that spend a refused income go with it, and the others are uploaded`() = runBlocking<Unit> {
        val wallet = account("Wallet", balance = 100_00); val bank = account("Bank", AccountType.SAVINGS, 500_00)
        uploaded()
        earn("salary", wallet, 1_000_00); spend("coffee", wallet, 20_00); spend("rent", wallet, 900_00); spend("bus", wallet, 5_00); spend("water", bank, 50_00)
        assertEquals(listOf("rent"), refused())
        assertTrue(giveUp())
        // Coffee and bus fit in the 100.00 there were.
        assertEquals(listOf("coffee", "bus", "water"), outbox().map { it.entityId })
        assertEquals(75_00L to 450_00L, balance(wallet) to balance(bank))
        assertEquals(listOf(80_00L, 75_00L), listOf("coffee", "bus").map { db.ledger().entriesOf(it).single().balanceAfterMinor })
        assertEquals(listOf(null, null), listOf("salary", "rent").map { db.ledger().transaction(it) })
        assertEquals(UploadOutcome.DONE, uploader.upload())
    }

    @Test
    fun `AC-XCT-007-04 nothing is given up when what goes with it is not what the user saw`() = runBlocking<Unit> {
        val wallet = account("Wallet", balance = 100_00); uploaded()
        earn("salary", wallet, 1_000_00); spend("rent", wallet, 900_00)
        assertEquals(listOf("rent"), refused())
        val head = outbox().first()
        assertFalse(uploader.discard(head.position))
        val seen = uploader.givenUpWith(head.position)!!.map { it.position }
        spend("shoes", wallet, 150_00)
        assertFalse(uploader.discard(head.position, seen))
        assertEquals(listOf("salary", "rent", "shoes") to 50_00L, outbox().map { it.entityId } to balance(wallet))
        // Only a stopped change is given up.
        assertNull(uploader.givenUpWith(outbox().last().position))
    }

    @Test
    fun `DEC-286 what the user is asked shows each change, and asks again when the list grew`() = runBlocking<Unit> {
        val question = GiveUpQuestion(db, uploader) { it }
        val wallet = account("Wallet", balance = 100_00); val trip = ok(pockets.create(PocketInput(wallet, "Trip", "#2E7D32", "cat_finance_savings"))); uploaded()
        earn("salary", wallet, 1_100_00); spend("rent", wallet, 900_00) { it.copy(note = "Rent of March") }; spend("shoes", wallet, 150_00); later(); ok(pockets.put(trip, 50_00))
        refused()
        assertFalse(question.accept())
        question.ask(outbox().first().position)
        val shown = question.asked.value!!
        assertEquals(listOf("Rent of March" to 900_00L, "food_drinks_groceries" to 150_00L), shown.dependents.map { it.name to it.amount!!.minor })
        spend("tv", wallet, 80_00)
        // Without the salary that expense does not fit either: 50.00 are in the pocket.
        assertFalse(question.accept())
        assertEquals(3, question.asked.value!!.dependents.size)
        assertTrue(question.accept())
        assertNull(question.asked.value)
        assertEquals(listOf("MovePocketMoney") to 100_00L, outbox().map { it.type } to balance(wallet))
        question.ask(999); assertNull(question.asked.value)
    }

    @Test
    fun `DEC-286 everything of a refused account goes with it`() = runBlocking<Unit> {
        val wallet = account("Wallet", balance = 100_00); uploaded()
        val fund = account("Fund", AccountType.SAVINGS, 500_00)
        later(); val trip = ok(pockets.create(PocketInput(fund, "Trip", "#2E7D32", "cat_finance_savings"))); ok(pockets.put(trip, 50_00))
        later(); ok(transactions.record(TransactionInput(id = "sent", type = TransactionType.TRANSFER, amountMinor = 200_00, sourceAccountId = fund, destinationAccountId = wallet, paymentMethod = PaymentMethod.BANK_TRANSFER)))
        spend("shoes", wallet, 250_00); spend("bus", wallet, 5_00)
        // The shoes were paid with what came from it.
        assertEquals(listOf(trip, trip, "sent", "shoes"), refused("BR-ACC-001"))
        assertTrue(giveUp())
        assertEquals(listOf("bus") to 95_00L, outbox().map { it.entityId } to balance(wallet))
        assertNull(db.ledger().account(fund)); assertNull(db.pockets().pocket(trip))
    }

    @Test
    fun `DEC-286 the installments paid of a refused purchase go with it`() = runBlocking<Unit> {
        db.ledger().upsertCategory(CategoryEntity("cat-interest", null, "expense", null, "financial_expenses_loans_interest", "must", "cat_finance_loan_interest"))
        val card = visa(); val bank = account("Bank", AccountType.SAVINGS, 5_000_000_00); uploaded()
        spend("tv", card, 1_200_000_00) { it.copy(paymentMethod = PaymentMethod.CREDIT_CARD, installments = 3) }
        val plan = PlanIds.payment(PlanIds.forTransaction("tv"))
        val first = db.plans().occurrencesOf(plan).first().id
        later(); ok(transactions.confirmInstallment(first, bank)); spend("bus", bank, 5_00)
        assertEquals(listOf(first), refused())
        assertTrue(giveUp())
        assertEquals(listOf("bus"), outbox().map { it.entityId })
        assertEquals(0L to 4_999_995_00L, balance(card) to balance(bank))
        assertNull(db.plans().payment(plan)); assertTrue(db.plans().occurrencesOf(plan).isEmpty())
    }

    @Test
    fun `DEC-286 what is taken from a pocket, or spent after taking it, goes with the money that was put or taken`() = runBlocking<Unit> {
        val nequi = account("Nequi", AccountType.SAVINGS, 500_00); val trip = ok(pockets.create(PocketInput(nequi, "Trip", "#2E7D32", "cat_finance_savings"))); uploaded()
        ok(pockets.put(trip, 200_00)); later(); ok(pockets.take(trip, 150_00))
        assertEquals(1, refused("BR-ACC-032").size)
        assertTrue(giveUp())
        assertEquals(0L to 0, db.pockets().pocket(trip)!!.amountMinor to outbox().size)
        ok(pockets.put(trip, 200_00)); uploaded()
        ok(pockets.take(trip, 200_00)); spend("fits", nequi, 100_00); spend("tooMuch", nequi, 350_00)
        assertEquals(listOf("tooMuch"), refused("BR-ACC-032"))
        assertTrue(giveUp())
        assertEquals(listOf("fits") to 200_00L, outbox().map { it.entityId } to db.pockets().pocket(trip)!!.amountMinor)
    }

    @Test
    fun `DEC-286 the part of a refused income that went to a pocket is not there for what was taken from it`() = runBlocking<Unit> {
        val nequi = account("Nequi", AccountType.SAVINGS, 0); val trip = ok(pockets.create(PocketInput(nequi, "Trip", "#2E7D32", "cat_finance_savings", incomePercent = BigDecimal("10")))); uploaded()
        earn("salary", nequi, 1_000_00); ok(pockets.take(trip, 100_00))
        assertEquals(listOf(trip), refused())
        assertTrue(giveUp())
        assertEquals(Triple(0L, 0L, 0), Triple(balance(nequi), db.pockets().pocket(trip)!!.amountMinor, outbox().size))
    }

    @Test
    fun `DEC-286 the repayments of a refused debt, or of its increase, go with it`() = runBlocking<Unit> {
        db.counterparties().upsert(CounterpartyEntity("cp-luis", "Luis", "Gómez"))
        val bank = account("Bank", AccountType.SAVINGS, 1_000_00); uploaded()
        suspend fun lend() = ok(debts.create(DebtInput(kind = DebtKind.LENT, counterpartyId = "cp-luis", accountId = bank, amountMinor = 300_00, dueDate = null)))
        suspend fun record(debt: String, action: DebtAction, minor: Long): String { later(); return ok(debts.addRecord(DebtRecordInput(debtId = debt, action = action, accountId = bank, amountMinor = minor))) }
        val lost = lend(); record(lost, DebtAction.REPAY, 100_00)
        assertEquals(1, refused("BR-DBT-009").size)
        assertTrue(giveUp())
        assertEquals(1_000_00L to 0, balance(bank) to outbox().size); assertNull(db.debts().debt(lost))
        // Of a debt the server has, only what was repaid of the increase.
        later(); val debt = lend(); uploaded()
        record(debt, DebtAction.INCREASE, 50_00); record(debt, DebtAction.REPAY, 200_00); record(debt, DebtAction.REPAY, 120_00)
        val records = outbox().map { it.entityId }
        assertEquals(listOf(records.last()), refused("BR-DBT-009"))
    }

    @Test
    fun `DEC-286 what uses a refused tag or category goes with it, and a refused correction takes nothing with it`() = runBlocking<Unit> {
        val wallet = account("Wallet", balance = 1_000_00); uploaded()
        val trip = ok(tags.create("Trip", "#2E7D32"))
        spend("tagged", wallet, 10_00) { it.copy(tagIds = listOf(trip)) }; spend("plain", wallet, 10_00)
        assertEquals(listOf("tagged"), refused("BR-TAG-001"))
        assertTrue(giveUp())
        val pets = ok(CategoryUseCases(db, Outbox(db.outbox()), clock) { "Name" }.create("Pets", "cat_other_box", type = "expense"))
        spend("vet", wallet, 10_00) { it.copy(categoryId = pets) }
        uploader.upload(); assertEquals(0, outbox().size)
        ok(transactions.edit(TransactionInput(id = "vet", type = TransactionType.EXPENSE, amountMinor = 20_00, accountId = wallet, categoryId = pets, paymentMethod = PaymentMethod.BANK_TRANSFER)))
        spend("food", wallet, 10_00)
        assertEquals(emptyList(), refused())
        assertTrue(giveUp())
        assertNotNull(db.ledger().transaction("vet")); assertEquals(listOf("food"), outbox().map { it.entityId })
    }
}
