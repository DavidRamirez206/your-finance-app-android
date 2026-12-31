package com.yourfinanceapp.app.planned

import com.yourfinanceapp.rules.interest.PrepayMode
import com.yourfinanceapp.app.core.db.upsertCategory
import java.time.LocalDate
import com.yourfinanceapp.rules.planned.OccurrenceIds
import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.OccurrenceEntity
import com.yourfinanceapp.app.core.db.SyncState
import com.yourfinanceapp.app.currencies.domain.Exchange
import com.yourfinanceapp.app.core.sync.ChangeDownloader
import com.yourfinanceapp.app.core.sync.ChangePage
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.sync.OutboxUploader
import com.yourfinanceapp.app.core.sync.RemoteChange
import com.yourfinanceapp.app.core.sync.RemoteTombstone
import com.yourfinanceapp.app.core.sync.UploadOutcome
import com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.support.FakeCommandApi
import com.yourfinanceapp.app.support.RecordingNotifier
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Before
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Installments on the device, offline: plans, confirmation and deletion (FR-ACC-014, FR-ACC-015, FR-PLN-005). */
class InstallmentsTest : DatabaseTest() {
    private val interestCategory = "cat-interest"
    private val planned by lazy { PlannedPaymentUseCases(db, Outbox(db.outbox()), clock, transactions) }

    @Before
    fun categories() = runBlocking {
        db.ledger().upsertCategory(CategoryEntity(interestCategory, null, "expense", null, "financial_expenses_loans_interest", "must", "cat_finance_loan_interest"))
    }

    /** The purchase of AC-ACC-014-01: 1,200,000.00 in 3 installments that go down, on a card at NAMV 24%. */
    private fun purchase(card: String, note: String? = null, installments: Int = 3): String = runBlocking {
        later()
        ok(
            transactions.record(
                TransactionInput(
                    type = TransactionType.EXPENSE, amountMinor = 120_000_000, accountId = card, categoryId = restaurant,
                    paymentMethod = PaymentMethod.CREDIT_CARD, installments = installments, note = note,
                ),
            ),
        )
    }

    private fun occurrences(accountId: String): List<OccurrenceEntity> = runBlocking {
        db.plans().paymentsOfAccount(accountId).flatMap { db.plans().occurrencesOf(it.id) }
    }

    private fun confirm(occurrenceId: String, paying: String) = runBlocking {
        later()
        transactions.confirmInstallment(occurrenceId, paying)
    }

    private fun installmentTransactions(occurrenceId: String) = runBlocking { db.ledger().installmentTransactions(occurrenceId) }

    @Test
    fun `AC-ACC-014-01 installments that go down`() = runBlocking {
        val card = goesDown(visa())
        val id = purchase(card, note = "Laptop")
        val found = occurrences(card)
        assertEquals(listOf("2026-04-10", "2026-05-10", "2026-06-10"), found.map { it.dueDate })
        assertEquals(listOf(40_000_000L to 2_400_000L, 40_000_000L to 1_600_000L, 40_000_000L to 800_000L), found.map { it.principalMinor to it.interestMinor })
        assertTrue(found.all { it.state == "pending" })
        // The same ids the server derives, so its rows replace these ones.
        val planId = PlanIds.forTransaction(id)
        assertEquals(OccurrenceIds.of(PlanIds.payment(planId), LocalDate.parse(found.first().dueDate)), found.first().id)
        val payment = db.plans().payment(PlanIds.payment(planId))!!
        // AC-ACC-014-08: named after the purchase; amount of the first installment.
        assertEquals("Visa · Laptop", payment.name)
        assertEquals(42_400_000L, payment.amountMinor)
        assertEquals("bank_transfer", payment.paymentMethod)
        assertEquals(interestCategory, payment.categoryId)
        // The name follows the note.
        ok(transactions.reclassify(id, "Work laptop", restaurant, emptyList()))
        assertEquals("Visa · Work laptop", db.plans().payment(payment.id)!!.name)
    }

    @Test
    fun `AC-PLN-002-03 a plan shows the amount of its next installment`() = runBlocking {
        val card = goesDown(visa())
        val checking = account("Checking", AccountType.CHECKING, 200_000_000)
        purchase(card)
        suspend fun listed() = planned.list().single().let { it.nextDue.toString() to it.amountMinor }
        assertEquals("2026-04-10" to 42_400_000L, listed())
        ok(confirm(occurrences(card).first().id, checking))
        assertEquals("2026-05-10" to 41_600_000L, listed())
        // Each date has its own.
        val payment = db.plans().paymentsOfAccount(card).single()
        assertEquals(listOf(42_400_000L, 41_600_000L, 40_800_000L), occurrences(card).map { it.amountMinor(payment) })
        assertEquals(42_400_000L, payment.amountMinor)
    }

    @Test
    fun `AC-ACC-014-03 single installment without interest`() {
        val card = goesDown(visa())
        purchase(card, installments = 1)
        assertTrue(occurrences(card).isEmpty())
    }

    @Test
    fun `BR-PLN-011 the planned payment disappears when its purchase is deleted`() = runBlocking {
        val card = goesDown(visa())
        val id = purchase(card)
        assertEquals(3, occurrences(card).size)
        ok(transactions.delete(id))
        assertTrue(occurrences(card).isEmpty())
        assertTrue(db.plans().paymentsOfAccount(card).isEmpty())
    }

    @Test
    fun `AC-ACC-014-06 confirming an installment`() = runBlocking {
        val card = goesDown(visa())
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        purchase(card)
        val first = occurrences(card).first()
        ok(confirm(first.id, checking))
        assertEquals(57_600_000L, balance(checking))
        assertEquals(-80_000_000L, balance(card))
        // AC-PLN-005-04: a transfer of the principal and an expense of the interest in "Loans, interest".
        val (transfer, interest) = installmentTransactions(first.id)
        assertEquals(listOf("transfer", 40_000_000L, checking, card), listOf(transfer.type, transfer.amountMinor, transfer.sourceAccountId, transfer.destinationAccountId))
        assertEquals(listOf("expense", 2_400_000L, checking, interestCategory), listOf(interest.type, interest.amountMinor, interest.accountId, interest.categoryId))
        assertTrue(listOf(transfer, interest).all { it.origin == "installment" && it.originRef == first.id && it.syncState == SyncState.PENDING })
        assertEquals(interest.id, db.ledger().latestEntry(checking)!!.transactionId)
        val after = occurrences(card)
        assertEquals(listOf("confirmed", "pending", "pending"), after.map { it.state })
        assertEquals(transfer.id, after.first().transactionId)
        // One command carries the occurrence, the paying account and the ids of both transactions.
        val command = outbox().last()
        assertEquals("ConfirmOccurrence", command.type)
        val payload = Json.parseToJsonElement(command.payload).jsonObject
        assertEquals(
            listOf(first.id, checking, transfer.id, interest.id),
            listOf("occurrenceId", "payingAccountId", "transferId", "interestId").map { payload.getValue(it).jsonPrimitive.content },
        )
        // Confirmed once.
        assertEquals("FR-PLN-005", rule(confirm(first.id, checking)))
    }

    @Test
    fun `AC-PLN-005-10 installment paid from an account in another currency`() = runBlocking {
        val card = goesDown(visa())
        val dollars = account("Dollars", AccountType.SAVINGS, 100_000, currency = "USD")
        purchase(card)
        val first = occurrences(card).first()
        assertEquals("BR-PLN-010", rule(confirm(first.id, dollars)))
        later()
        ok(transactions.confirmInstallment(first.id, dollars, paidPrincipalMinor = 10_000, paidInterestMinor = 600))
        assertEquals(89_400L, db.ledger().account(dollars)!!.balanceMinor)
        val (transfer, interest) = installmentTransactions(first.id)
        assertEquals(listOf(10_000L, 40_000_000L, 600L), listOf(transfer.amountMinor, transfer.destinationAmountMinor, interest.amountMinor))
        val payload = Json.parseToJsonElement(outbox().last().payload).jsonObject
        assertEquals(listOf("10000", "600"), listOf("paidPrincipalMinor", "paidInterestMinor").map { payload.getValue(it).jsonPrimitive.content })
    }

    @Test
    fun `BR-PLN-010 an installment paid offline from an account in another currency is converted part by part`() = runBlocking {
        val card = goesDown(visa())
        val dollars = account("Dollars", AccountType.SAVINGS, 100_000, currency = "USD")
        purchase(card)
        val first = occurrences(card).first()
        val rates = com.yourfinanceapp.app.currencies.domain.DeviceRates(db)
        suspend fun exchange() = Exchange("COP", "USD", rates.rate("COP", "USD", LocalDate.parse("2026-03-10")))
        // Without a stored rate nothing can be recorded.
        assertEquals("BR-TRX-027", rule(exchange().record(first.principalMinor!!)))
        db.currencies().upsertRates(listOf(com.yourfinanceapp.app.core.db.ExchangeRateEntity("2026-03-09", "COP", "4000", "frankfurter")))
        val (principal, interest) = listOf(first.principalMinor!!, first.interestMinor!!).map { ok(exchange().record(it)) }
        assertEquals(listOf(10_000L, 600L), listOf(principal, interest))
        later()
        ok(transactions.confirmInstallment(first.id, dollars, principal, interest))
        assertEquals(89_400L, db.ledger().account(dollars)!!.balanceMinor)
        // BR-TRX-027: the interest keeps what it was in the card's currency.
        assertEquals(2_400_000L to "COP", installmentTransactions(first.id).last().let { it.originalAmountMinor to it.originalCurrency })
    }

    @Test
    fun `AC-PLN-005-03 insufficient balance`() = runBlocking {
        val card = goesDown(visa())
        // Enough for the principal and not for the interest: nothing is written.
        val checking = account("Checking", AccountType.CHECKING, 41_000_000)
        purchase(card)
        val first = occurrences(card).first()
        val commands = outbox().size
        assertEquals("BR-ACC-004", rule(confirm(first.id, checking)))
        assertEquals(41_000_000L, balance(checking))
        assertEquals(-120_000_000L, balance(card))
        assertEquals("pending", occurrences(card).first().state)
        assertTrue(installmentTransactions(first.id).isEmpty())
        assertEquals(commands, outbox().size)
    }

    @Test
    fun `BR-XCT-007 an installment confirmed with the clock set back goes after the latest transaction of both accounts`() = runBlocking {
        val card = goesDown(visa())
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        val id = purchase(card)
        val purchaseTime = db.ledger().transaction(id)!!.recordedAt
        deviceNow = Instant.parse("2026-03-01T08:00:00Z")
        val first = occurrences(card).first()
        ok(transactions.confirmInstallment(first.id, checking))
        assertTrue(installmentTransactions(first.id).all { it.recordedAt == purchaseTime })
        assertEquals(purchaseTime, outbox().last().recordedAt)
    }

    @Test
    fun `AC-PLN-005-06 deleting a confirmed installment deletes both transactions`() = runBlocking {
        for (pick in listOf(0, 1)) {
            val card = goesDown(visa())
            val checking = account("Checking", AccountType.CHECKING, 100_000_000)
            purchase(card)
            val first = occurrences(card).first()
            ok(confirm(first.id, checking))
            val pair = installmentTransactions(first.id)
            ok(transactions.delete(pair[pick].id))
            assertTrue(pair.all { db.ledger().transaction(it.id)!!.deleted })
            assertEquals(100_000_000L, balance(checking))
            assertEquals(-120_000_000L, balance(card))
            val again = occurrences(card).first()
            assertEquals("pending", again.state)
            assertNull(again.transactionId)
            assertEquals("DeleteTransaction", outbox().last().type)
            assertEquals(pair[pick].id, outbox().last().entityId)
            // It can be confirmed again.
            ok(confirm(first.id, checking))
            assertEquals(57_600_000L, balance(checking))
            // A fresh database for the second case.
            close()
            open()
            categories()
        }
    }

    @Test
    fun `AC-PLN-005-07 not the latest in an affected account`() = runBlocking {
        val card = goesDown(visa())
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        purchase(card)
        val first = occurrences(card).first()
        ok(confirm(first.id, checking))
        // Another transaction hits the card after the installment.
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 100_000, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD)))
        val pair = installmentTransactions(first.id)
        for (transaction in pair) assertEquals("BR-PLN-013", rule(transactions.delete(transaction.id)))
        assertTrue(pair.none { db.ledger().transaction(it.id)!!.deleted })
        assertEquals(57_600_000L, balance(checking))
        assertEquals("confirmed", occurrences(card).first().state)
        // AC-PLN-005-08: note, category and tags stay editable.
        ok(transactions.reclassify(pair[1].id, "January interest", interestCategory, emptyList()))
        assertEquals("January interest", db.ledger().transaction(pair[1].id)!!.note)
        assertEquals("BR-XCT-008", rule(transactions.edit(TransactionInput(id = pair[1].id, type = TransactionType.EXPENSE, amountMinor = 1, accountId = checking, categoryId = interestCategory, paymentMethod = PaymentMethod.CASH))))
    }

    private fun loanInput(id: String? = null, debt: Long = 1_000_000_000, rate: String = "1.00", term: Int = 12) = AccountInput(
        name = "Car loan", description = "Car loan", type = AccountType.LOAN, currency = "COP", color = "#2E7D32",
        initialBalanceMinor = -debt, interestRate = BigDecimal(rate), rateType = RateType.MV, termMonths = term,
    ).let { if (id == null) it else it.copy(id = id) }

    @Test
    fun `AC-ACC-015-01 fixed installment`() = runBlocking {
        val loan = ok(accounts.create(loanInput()))
        val found = occurrences(loan)
        assertEquals(12, found.size)
        assertEquals("2026-04-10", found.first().dueDate)
        assertEquals(10_000_000L to 78_848_789L, found.first().interestMinor to found.first().principalMinor)
        assertEquals(88_848_785L, found.last().principalMinor!! + found.last().interestMinor!!)
        // AC-ACC-015-05: named after the account.
        assertEquals("Car loan", db.plans().paymentsOfAccount(loan).single().name)
        // The plan follows the debt until the account has transactions, keeping its start, and goes with the account.
        later(86_400 * 40)
        ok(accounts.update(loanInput(loan, debt = 600_000_000, rate = "0.00", term = 6)))
        val changed = occurrences(loan)
        assertEquals(6, changed.size)
        assertEquals("2026-04-10", changed.first().dueDate)
        assertTrue(changed.all { it.principalMinor == 100_000_000L && it.interestMinor == 0L })
        ok(accounts.delete(loan))
        assertTrue(occurrences(loan).isEmpty())
    }

    @Test
    fun `AC-DBT-003-01 money borrowed from a loan account has its installments at once, without a connection, and they go with it`() = runBlocking {
        val loan = ok(accounts.create(loanInput(debt = 0)))
        val checking = account("Checking", AccountType.CHECKING)
        assertTrue(occurrences(loan).isEmpty())
        later()
        val borrowed = ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 1_000_000_000, sourceAccountId = loan, destinationAccountId = checking, paymentMethod = PaymentMethod.BANK_TRANSFER)))
        assertEquals(-1_000_000_000L to 1_000_000_000L, balance(loan) to balance(checking))
        assertEquals(List(11) { 88_848_789L } + 88_848_785L, occurrences(loan).map { it.principalMinor!! + it.interestMinor!! })
        ok(transactions.delete(borrowed))
        assertTrue(occurrences(loan).isEmpty())
    }

    @Test
    fun `AC-ACC-015-04 recording an installment`() = runBlocking {
        val loan = ok(accounts.create(loanInput()))
        val checking = account("Checking", AccountType.CHECKING, 200_000_000)
        ok(confirm(occurrences(loan).first().id, checking))
        assertEquals(200_000_000L - 78_848_789L - 10_000_000L, balance(checking))
        assertEquals(-1_000_000_000L + 78_848_789L, balance(loan))
    }

    @Test
    fun `BR-XCT-005 discarding a rejected confirmation undoes both transactions`() = runBlocking {
        val card = goesDown(visa())
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        purchase(card)
        val first = occurrences(card).first()
        ok(confirm(first.id, checking))
        val api = FakeCommandApi()
        val uploader = OutboxUploader(db, api, RecordingNotifier())
        api.willAnswer(CommandResult.Accepted, CommandResult.Accepted, CommandResult.Accepted, CommandResult.Rejected("BR-ACC-004", "error.br_acc_004"))
        assertEquals(UploadOutcome.BLOCKED, uploader.upload())
        assertTrue(installmentTransactions(first.id).all { it.syncState == SyncState.FAILED })
        uploader.discard(outbox().single().position)
        assertTrue(installmentTransactions(first.id).isEmpty())
        assertEquals(100_000_000L, balance(checking))
        assertEquals(-120_000_000L, balance(card))
        assertEquals("pending", occurrences(card).first().state)
    }

    @Test
    fun `ADR-0002 an accepted confirmation leaves both transactions in step with the server`() = runBlocking {
        val card = goesDown(visa())
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        purchase(card)
        val first = occurrences(card).first()
        ok(confirm(first.id, checking))
        assertEquals(UploadOutcome.DONE, OutboxUploader(db, FakeCommandApi(), RecordingNotifier()).upload())
        assertTrue(installmentTransactions(first.id).all { it.syncState == SyncState.SYNCED })
    }

    @Test
    fun `ADR-0002 planned payments and occurrences are downloaded, also when a plan is replaced`() = runBlocking {
        fun change(table: String, version: Long, json: String) = RemoteChange(table, version, Json.parseToJsonElement(json).jsonObject)
        val payment = """{"id":"pp-1","type":"expense","name":"Visa · Laptop","category_id":"$interestCategory","account_id":"acc-1","amount_minor":42400000,
            "currency":"COP","payment_method":"bank_transfer","frequency":"one_time","payment_date":"2026-02-15","installment_plan_id":"plan-1"}"""
        fun occurrence(id: String, due: String, state: String = "pending", transaction: String? = null) =
            """{"id":"$id","planned_payment_id":"pp-1","due_date":"$due","state":"$state","transaction_id":${transaction?.let { "\"$it\"" }},"principal_minor":40000000,"interest_minor":2400000}"""
        // The purchase was edited on another device: its plan was deleted and created again with the same ids.
        val page = ChangePage(
            changes = listOf(change("planned_payment", 20, payment), change("occurrence", 21, occurrence("occ-1", "2026-02-15")), change("occurrence", 22, occurrence("occ-2", "2026-03-15"))),
            tombstones = listOf(RemoteTombstone("planned_payment", "pp-1", 10), RemoteTombstone("occurrence", "occ-1", 11)),
            cursor = 22, more = false,
        )
        var served = page
        val downloader = ChangeDownloader(db) { since -> served.takeIf { since < it.cursor } ?: ChangePage(emptyList(), emptyList(), since, false) }
        assertTrue(downloader.download())
        assertEquals("Visa · Laptop", db.plans().payment("pp-1")!!.name)
        assertEquals(listOf("occ-1", "occ-2"), db.plans().occurrencesOf("pp-1").map { it.id })
        assertEquals(20L, db.plans().payment("pp-1")!!.version)

        // A confirmation from another device, then the deletion of the whole plan.
        served = ChangePage(listOf(change("occurrence", 30, occurrence("occ-1", "2026-02-15", "confirmed", "trx-9"))), emptyList(), 30, false)
        assertTrue(downloader.download())
        assertEquals("confirmed", db.plans().occurrence("occ-1")!!.state)
        assertEquals("trx-9", db.plans().occurrence("occ-1")!!.transactionId)
        served = ChangePage(emptyList(), listOf(RemoteTombstone("planned_payment", "pp-1", 40)), 40, false)
        assertTrue(downloader.download())
        assertNull(db.plans().payment("pp-1"))
        assertTrue(db.plans().occurrencesOf("pp-1").isEmpty())
        assertEquals(40L, db.sync().get()!!.cursor)
    }

    @Test
    fun `AC-ACC-009-04 a new rate spares the plans that already exist`() = runBlocking {
        val card = goesDown(visa())
        purchase(card)
        val before = occurrences(card).map { it.interestMinor }
        val account = db.ledger().account(card)!!
        ok(
            accounts.update(
                AccountInput(
                    id = card, name = account.name, description = account.description, type = AccountType.CREDIT_CARD, currency = "COP", color = account.color,
                    creditLimitMinor = account.creditLimitMinor, interestRate = BigDecimal("30.00"), rateType = RateType.NAMV,
                ),
            ),
        )
        // The 3-installment plan keeps 2 % a month: 24,000.00, 16,000.00 and 8,000.00 of interest.
        assertEquals(before, occurrences(card).map { it.interestMinor })
        assertEquals(listOf(2_400_000L, 1_600_000L, 800_000L), before)
        later()
        ok(
            transactions.record(
                TransactionInput(type = TransactionType.EXPENSE, amountMinor = 60_000_000, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD, installments = 2),
            ),
        )
        // The new 2-installment plan of 600,000.00 uses 2.5 % a month: 15,000.00 and 7,500.00.
        val newPlan = occurrences(card).filter { it.principalMinor == 30_000_000L }
        assertEquals(listOf(1_500_000L, 750_000L), newPlan.map { it.interestMinor })
        assertEquals(listOf(2_400_000L, 1_600_000L, 800_000L), occurrences(card).filter { it.principalMinor == 40_000_000L }.map { it.interestMinor })
    }

    // ---- paying ahead (FR-ACC-024) ----

    private fun planOf(accountId: String) = runBlocking { db.plans().paymentsOfAccount(accountId).single() }

    private fun pending(accountId: String) = occurrences(accountId).filter { it.state == "pending" }

    private fun prepay(debt: String, paying: String, amount: Long, mode: PrepayMode = PrepayMode.FEWER, paid: Long? = null) = runBlocking {
        later()
        transactions.prepayInstallments(planOf(debt).id, paying, amount, mode, paid)
    }

    @Test
    fun `AC-ACC-024-01 a card purchase paid ahead offline has fewer installments, and the server is told`() = runBlocking {
        val card = goesDown(visa())
        val checking = account("Checking", AccountType.CHECKING, 200_000_000)
        purchase(card)
        val id = ok(prepay(card, checking, 40_000_000))
        assertEquals(160_000_000L to -80_000_000L, balance(checking) to balance(card))
        assertEquals(listOf("2026-04-10" to (40_000_000L to 1_600_000L), "2026-05-10" to (40_000_000L to 800_000L)).map { it.second }, pending(card).map { it.principalMinor!! to it.interestMinor!! })
        assertEquals(41_600_000L, planOf(card).amountMinor)
        val stored = db.ledger().transaction(id)!!
        assertEquals(listOf("transfer", "installment", null), listOf(stored.type, stored.origin, stored.originRef))
        val command = outbox().last()
        val sent = Json.parseToJsonElement(command.payload).jsonObject
        assertEquals(listOf("PrepayOccurrences", id), listOf(command.type, command.entityId))
        assertEquals(listOf(planOf(card).id, id, checking, "40000000", "fewer"), listOf("plannedPaymentId", "transactionId", "payingAccountId", "amountMinor", "mode").map { sent[it]!!.jsonPrimitive.content })
        assertNull(sent["paidMinor"])
    }

    @Test
    fun `AC-ACC-024-06 deleting a payment ahead leaves the installments as they were`() = runBlocking {
        val checking = account("Checking", AccountType.CHECKING, 2_000_000_000)
        val loan = ok(accounts.create(loanInput()))
        later()
        ok(confirm(occurrences(loan).first().id, checking))
        fun state() = occurrences(loan).map { it.copy(version = 0) } to planOf(loan)
        val before = state()
        val owed = balance(loan)
        val lower = ok(prepay(loan, checking, 300_000_000, PrepayMode.LOWER))
        assertEquals(11, pending(loan).size)
        assertEquals(-balance(loan), pending(loan).sumOf { it.principalMinor!! })
        val all = ok(prepay(loan, checking, -balance(loan)))
        assertEquals(0L to 0, balance(loan) to pending(loan).size)
        assertEquals("BR-ACC-029", rule(prepay(loan, checking, 100)))
        later()
        // Only the latest is deleted; then the one before.
        assertTrue(transactions.delete(lower) is com.yourfinanceapp.rules.RuleResult.Rejected)
        ok(transactions.delete(all))
        ok(transactions.delete(lower))
        assertEquals(before, state())
        assertEquals(owed, balance(loan))
    }

    @Test
    fun `AC-ACC-024-05 what cannot be paid ahead changes nothing`() = runBlocking {
        val card = goesDown(visa())
        val checking = account("Checking", AccountType.CHECKING, 50_000_000)
        purchase(card)
        val before = occurrences(card)
        assertEquals("BR-ACC-029", rule(prepay(card, checking, 120_000_001)))
        assertEquals("BR-ACC-004", rule(prepay(card, checking, 60_000_000)))
        assertEquals("BR-XCT-008", rule(prepay(card, "gone", 100)))
        assertEquals("BR-XCT-008", rule(transactions.prepayInstallments("gone", checking, 100, PrepayMode.FEWER)))
        // The rate of a plan made before this version comes with the next download.
        val plan = planOf(card)
        db.plans().upsertPayment(plan.copy(planRate = null, planMethod = null))
        assertEquals("BR-ACC-029", rule(prepay(card, checking, 100)))
        db.plans().upsertPayment(plan)
        // An overdue installment goes first.
        later(40L * 86_400)
        assertEquals("BR-ACC-029", rule(prepay(card, checking, 100)))
        assertEquals(before, occurrences(card))
        assertEquals(50_000_000L, balance(checking))
    }

    @Test
    fun `AC-ACC-024-07 paid ahead from an account in another currency, only what leaves it is another`() = runBlocking {
        val card = goesDown(visa())
        val dollars = account("Dollars", AccountType.SAVINGS, 500_00, "USD")
        purchase(card)
        assertEquals("BR-PLN-010", rule(prepay(card, dollars, 40_000_000)))
        ok(prepay(card, dollars, 40_000_000, paid = 100_00))
        assertEquals(400_00L to -80_000_000L, balance(dollars) to balance(card))
        assertEquals("10000", Json.parseToJsonElement(outbox().last().payload).jsonObject["paidMinor"]!!.jsonPrimitive.content)
    }

    @Test
    fun `BR-XCT-005 giving up a payment ahead the server refused returns the money and the installments`() = runBlocking {
        val card = goesDown(visa())
        val checking = account("Checking", AccountType.CHECKING, 200_000_000)
        purchase(card)
        val before = occurrences(card).map { it.copy(version = 0) }
        val id = ok(prepay(card, checking, 40_000_000))
        val api = FakeCommandApi()
        val uploader = OutboxUploader(db, api, RecordingNotifier())
        api.willAnswer(CommandResult.Accepted, CommandResult.Accepted, CommandResult.Accepted, CommandResult.Rejected("BR-ACC-029", "error.br_acc_029"))
        assertEquals(UploadOutcome.BLOCKED, uploader.upload())
        uploader.discard(outbox().single().position)
        assertNull(db.ledger().transaction(id))
        assertEquals(200_000_000L to -120_000_000L, balance(checking) to balance(card))
        assertEquals(before, occurrences(card).map { it.copy(version = 0) })
    }

    @Test
    fun `BR-ACC-029 the rate and the method of a plan are downloaded with it`() = runBlocking {
        val row = Json.parseToJsonElement("""{"id":"pp-1","type":"expense","name":"Visa","category_id":"$interestCategory","account_id":"acc-1","amount_minor":42400000,"currency":"COP",
            "payment_method":"bank_transfer","payment_date":"2026-02-15","installment_plan_id":"plan-1","plan_rate":"0.020000000000","plan_method":"constant_principal"}""").jsonObject
        val page = ChangePage(listOf(RemoteChange("planned_payment", 5, row)), emptyList(), 5, false)
        ChangeDownloader(db) { since -> page.takeIf { since < 5 } ?: ChangePage(emptyList(), emptyList(), since, false) }.download()
        assertEquals("0.020000000000" to "constant_principal", db.plans().payment("pp-1")!!.let { it.planRate to it.planMethod })
    }

    @Test
    fun `AC-ACC-030-01 with the days of the card, the installments are due with its statements`() = runBlocking {
        val card = goesDown(visa())
        db.ledger().updateAccount(db.ledger().account(card)!!.copy(cutoffDay = 31, paymentDay = 10))
        purchase(card)
        val day = clock.now().let { it.instant.atZone(java.time.ZoneId.of(it.zone)).toLocalDate() }
        val cycle = com.yourfinanceapp.rules.account.CardCycle(31, 10)
        val dues = db.plans().occurrencesOf(db.plans().paymentsOfAccount(card).single().id).map { it.dueDate }
        assertEquals((1..3).map { "${cycle.dueDate(day, it)}" }, dues)
    }

    /** What the shops with allied banks offer: a phone in 24 installments at 0 %, and the same card with interest for the rest. */
    @Test
    fun `AC-TRX-032-01 a Samsung phone in 24 installments without interest, beside a purchase of the same card with them`() = runBlocking {
        val card = goesDown(visa(limit = 2_000_000_000))
        val phone = ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 479_990_000, accountId = card, categoryId = restaurant, note = "Samsung Galaxy, Bancolombia 0 %",
            paymentMethod = PaymentMethod.CREDIT_CARD, installments = 24, interestFree = true)))
        val plan = occurrences(card)
        assertEquals(24, plan.size)
        assertEquals(479_990_000L to 0L, plan.sumOf { it.principalMinor!! } to plan.sumOf { it.interestMinor!! })
        later()
        purchase(card)
        assertEquals(479_990_000L + 120_000_000L to 4_800_000L, occurrences(card).let { all -> all.sumOf { it.principalMinor!! } to all.sumOf { it.interestMinor!! } })
        assertEquals(true, db.ledger().transaction(phone)!!.interestFree)
    }

    @Test
    fun `AC-TRX-032-03 AC-TRX-029-05 one installment with interest is paid from its plan`() = runBlocking {
        val card = goesDown(visa())
        val wallet = account("Wallet", balance = 0)
        fun row(id: String) = runBlocking { db.ledger().transaction(id)!! }
        val meal = ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 10_000_000, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD, interestInOne = true)))
        assertEquals(listOf<Pair<Long?, Long?>>(10_000_000L to 200_000L), occurrences(card).map { it.principalMinor to it.interestMinor })
        assertEquals("true", Json.parseToJsonElement(outbox().last().payload).jsonObject.getValue("interestInOne").jsonPrimitive.content)
        later()
        val advance = ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 30_000_000, sourceAccountId = card, destinationAccountId = wallet, paymentMethod = PaymentMethod.BANK_TRANSFER)))
        assertEquals(listOf(true, true), listOf(row(meal).interestInOne, row(advance).interestInOne))
        // Everything the card is owed is in installments: none of it is counted again in its statement.
        assertEquals(40_000_000L, db.plans().pendingPrincipal(card))
        assertEquals(0L, db.ledger().cardSpentSince(card, 0))
        later()
        purchase(card, installments = 1)
        assertEquals(120_000_000L, db.ledger().cardSpentSince(card, 0))
        // Its installment goes with the advance.
        ok(transactions.delete(ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 100, sourceAccountId = card, destinationAccountId = wallet, paymentMethod = PaymentMethod.BANK_TRANSFER)))))
        assertEquals(2, occurrences(card).size)
    }
}
