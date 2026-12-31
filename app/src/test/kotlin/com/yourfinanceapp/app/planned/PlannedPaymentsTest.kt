package com.yourfinanceapp.app.planned

import com.yourfinanceapp.app.core.db.upsert
import kotlin.test.assertNull
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases
import com.yourfinanceapp.app.planned.domain.PlannedSchedules
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.planned.RecurrenceSpec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Planned payments on the device, offline (PLN, ADR-0024). The device clock starts on 2026-03-10 in Bogotá. */
class PlannedPaymentsTest : DatabaseTest() {
    private val planned by lazy { PlannedPaymentUseCases(db, Outbox(db.outbox()), clock, transactions) }
    private val rent = "cat-rent"
    private val monthly = RecurrenceSpec("month")

    private fun d(text: String) = LocalDate.parse(text)

    private fun input(account: String, date: String, name: String = "Rent", amount: Long = 150_000_000, recurrence: RecurrenceSpec? = null, currency: String = "COP", id: String? = null) =
        PlannedPaymentInput(
            id = id ?: java.util.UUID.randomUUID().toString(), type = TransactionType.EXPENSE, name = name, categoryId = rent, accountId = account,
            amountMinor = amount, currency = currency, paymentMethod = PaymentMethod.BANK_TRANSFER, paymentDate = d(date), recurrence = recurrence,
        )

    private fun occurrences(id: String) = runBlocking { db.plans().occurrencesOf(id) }

    private fun setUpRent() = runBlocking { db.ledger().upsertCategory(CategoryEntity(rent, null, "expense", null, "housing_rent", "must", "cat_home_rent")) }

    @Test
    fun `AC-PLN-001-01 one-time expense`() = runBlocking {
        setUpRent()
        val checking = account("Checking", AccountType.CHECKING, 500_000_000)
        val id = ok(planned.create(input(checking, "2026-03-20", "Insurance", 30_000_000)))
        assertEquals(listOf("2026-03-20" to "pending"), occurrences(id).map { it.dueDate to it.state })
        assertEquals("CreatePlannedPayment", outbox().last().type)
        // AC-PLN-001-02 and AC-PLN-001-07.
        assertEquals("BR-PLN-002", rule(planned.create(input(checking, "2026-03-09"))))
        assertEquals("BR-PLN-001", rule(planned.create(input(checking, "2026-03-20", "A".repeat(31)))))
    }

    @Test
    fun `DEC-206 up to three reminders are stored earliest first and sent, the earliest also as the single one`() = runBlocking {
        setUpRent()
        val checking = account("Checking", AccountType.CHECKING)
        val id = ok(planned.create(input(checking, "2026-03-20").copy(reminders = listOf("same_day", "one_week"))))
        val stored = db.plans().payment(id)!!
        assertEquals("one_week,same_day" to "one_week", stored.reminders to stored.reminder)
        val payload = Json.parseToJsonElement(outbox().last().payload).jsonObject
        assertEquals(listOf("one_week", "same_day"), payload.getValue("reminders").jsonArray.map { it.jsonPrimitive.content })
        assertEquals("BR-PLN-006", rule(planned.create(input(checking, "2026-03-20").copy(reminders = listOf("same_day", "one_day", "three_days", "one_week")))))
    }

    @Test
    fun `AC-PLN-006-07 DEC-311 a time of its own is stored to the minute and sent, and without it the general one`() = runBlocking {
        setUpRent()
        val checking = account("Checking", AccountType.CHECKING)
        fun sent() = Json.parseToJsonElement(outbox().last().payload).jsonObject.getValue("remindAt").jsonPrimitive.content
        val own = ok(planned.create(input(checking, "2026-03-20").copy(reminders = listOf("same_day"), remindAt = LocalTime.of(7, 5))))
        assertEquals("07:05" to "07:05", db.plans().payment(own)!!.remindAt to sent())
        assertEquals("BR-NOT-005", rule(planned.create(input(checking, "2026-03-20").copy(remindAt = LocalTime.of(7, 5, 30)))))
        // Back to the general one: an empty time, which an older app never sends.
        ok(planned.update(input(checking, "2026-03-20", id = own).copy(reminders = listOf("same_day"))))
        assertEquals(null to "", db.plans().payment(own)!!.remindAt to sent())
    }

    @Test
    fun `AC-PLN-006-06 DEC-311 the reminders count as set when their time, their days or the dates change, and not with anything else`() = runBlocking {
        setUpRent()
        val checking = account("Checking", AccountType.CHECKING)
        fun reminded(id: String) = runBlocking { db.plans().payment(id)!!.remindSetAt!! }
        val first = input(checking, "2026-03-20", recurrence = monthly).copy(reminders = listOf("same_day"))
        val id = ok(planned.create(first))
        assertEquals(deviceNow.toEpochMilli(), reminded(id))
        var kept = reminded(id)
        fun change(what: PlannedPaymentInput, counts: Boolean) {
            later()
            ok(runBlocking { planned.update(what) })
            assertEquals(if (counts) deviceNow.toEpochMilli() else kept, reminded(id), what.toString())
            kept = reminded(id)
        }
        val named = first.copy(id = id, name = "Rent of March", amountMinor = 160_000_000)
        change(named, counts = false)
        val timed = named.copy(remindAt = LocalTime.of(8, 15))
        change(timed, counts = true)
        change(timed.copy(description = "Flat"), counts = false)
        val sooner = timed.copy(reminders = listOf("one_day", "same_day"))
        change(sooner, counts = true)
        change(sooner.copy(paymentDate = d("2026-03-21")), counts = true)
        change(sooner.copy(paymentDate = d("2026-03-21"), recurrence = RecurrenceSpec("week")), counts = true)
    }

    @Test
    fun `ADR-0024 device and server derive the same occurrence ids`() = runBlocking {
        setUpRent()
        val checking = account("Checking", AccountType.CHECKING)
        val id = ok(planned.create(input(checking, "2026-03-20", recurrence = monthly, id = "7f5d1c9e-2c4b-4c1e-9d2a-3b6f0a8e1d42")))
        val found = occurrences(id)
        // The values the server test expects for the same planned payment.
        assertEquals("e52296e8-42a7-3dae-8570-6002f9bf15ad", found[0].id)
        assertEquals("bb8ac384-8746-30ac-b310-545101aff586", found[1].id)
        assertEquals(12, found.size)
        // The command carries the completed recurrence the server stores.
        val recurrence = Json.parseToJsonElement(outbox().last().payload).jsonObject.getValue("recurrence").jsonObject
        assertEquals("20", recurrence.getValue("monthDay").jsonPrimitive.content)
    }

    @Test
    fun `ADR-0024 completing the horizon twice adds nothing twice`() = runBlocking {
        setUpRent()
        val checking = account("Checking", AccountType.CHECKING)
        val id = ok(planned.create(input(checking, "2026-03-20", recurrence = RecurrenceSpec("week"))))
        val schedules = PlannedSchedules(db)
        assertTrue(schedules.extendAll(d("2026-06-25")) > 0)
        assertEquals(0, schedules.extendAll(d("2026-06-25")))
        val dates = occurrences(id).map { it.dueDate }
        assertEquals(dates.distinct(), dates)
        // When the app opens later, the horizon moves, once.
        deviceNow = deviceNow.plusSeconds(200L * 24 * 3600)
        val opened = planned.completeHorizon()
        assertTrue(opened > 0)
        assertEquals(0, planned.completeHorizon())
        assertEquals(dates.size + opened, occurrences(id).size)
    }

    @Test
    fun `AC-PLN-003-01 future only`() = runBlocking {
        setUpRent()
        val checking = account("Checking", AccountType.CHECKING, 1_000_000_000)
        val id = ok(planned.create(input(checking, "2026-03-15", recurrence = monthly)))
        later()
        ok(planned.confirm(occurrences(id)[0].id))
        val march = db.ledger().transaction(occurrences(id)[0].transactionId!!)!!
        later()
        ok(planned.update(input(checking, "2026-03-15", amount = 160_000_000, recurrence = monthly, id = id)))
        later()
        ok(planned.confirm(occurrences(id)[1].id))
        assertEquals(listOf(150_000_000L, 160_000_000L), listOf(march.amountMinor, db.ledger().transaction(occurrences(id)[1].transactionId!!)!!.amountMinor))
        assertEquals("BR-PLN-001", rule(planned.update(input(checking, "2026-03-15", "", recurrence = monthly, id = id))))
    }

    @Test
    fun `BR-PLN-009 a new schedule replaces only the future pending occurrences`() = runBlocking {
        setUpRent()
        val checking = account("Checking", AccountType.CHECKING, 1_000_000_000)
        val id = ok(planned.create(input(checking, "2026-03-10", recurrence = monthly)))
        later()
        ok(planned.confirm(occurrences(id)[0].id))
        later()
        ok(planned.update(input(checking, "2026-03-10", recurrence = RecurrenceSpec("month", monthDay = 15), id = id)))
        val found = occurrences(id)
        assertEquals("2026-03-10" to "confirmed", found[0].dueDate to found[0].state)
        assertEquals(listOf("2026-03-15", "2026-04-15"), found.drop(1).take(2).map { it.dueDate })
    }

    @Test
    fun `AC-PLN-004-01 confirmed remain`() = runBlocking {
        setUpRent()
        val checking = account("Checking", AccountType.CHECKING, 1_000_000_000)
        val id = ok(planned.create(input(checking, "2026-03-10", "Gym", 10_000_000, monthly)))
        later()
        ok(planned.confirm(occurrences(id)[0].id))
        val transaction = occurrences(id)[0].transactionId!!
        later()
        ok(planned.delete(id))
        assertEquals(emptyList(), occurrences(id))
        assertEquals(false, db.ledger().transaction(transaction)!!.deleted)
        assertEquals("DeletePlannedPayment", outbox().last().type)
    }

    @Test
    fun `AC-PLN-005-01 confirm with adjusted amount`() = runBlocking {
        setUpRent()
        val checking = account("Checking", AccountType.CHECKING, 50_000_000)
        val id = ok(planned.create(input(checking, "2026-03-20", "Electricity", 12_000_000)))
        later()
        ok(planned.confirm(occurrences(id).single().id, 13_450_000))
        assertEquals(36_550_000L, db.ledger().account(checking)!!.balanceMinor)
        val occurrence = occurrences(id).single()
        val transaction = db.ledger().transaction(occurrence.transactionId!!)!!
        assertEquals(listOf("planned_payment", occurrence.id, "Electricity"), listOf(transaction.origin, transaction.originRef, transaction.note))
        val payload = Json.parseToJsonElement(outbox().last().payload).jsonObject
        assertEquals(listOf(occurrence.id, transaction.id, "13450000"), listOf("occurrenceId", "transactionId", "amountMinor").map { payload.getValue(it).jsonPrimitive.content })
        assertEquals("FR-PLN-005", rule(planned.confirm(occurrence.id)))
        // AC-PLN-005-05: while it is the latest it can be deleted, and the occurrence is pending again.
        later()
        ok(transactions.delete(transaction.id))
        assertEquals("pending", occurrences(id).single().state)
    }

    @Test
    fun `AC-PLN-005-03 insufficient balance`() = runBlocking {
        setUpRent()
        val checking = account("Checking", AccountType.CHECKING, 10_000_000)
        val id = ok(planned.create(input(checking, "2026-03-20")))
        later()
        assertEquals("BR-ACC-004", rule(planned.confirm(occurrences(id).single().id)))
        assertEquals("pending", occurrences(id).single().state)
    }

    @Test
    fun `AC-PLN-005-05 same rules as any transaction`() = runBlocking {
        setUpRent()
        val checking = account("Checking", AccountType.CHECKING, 1_000_000_000)
        val id = ok(planned.create(input(checking, "2026-03-20")))
        later()
        ok(planned.confirm(occurrences(id).single().id))
        val confirmed = occurrences(id).single().transactionId!!
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 100_000, accountId = checking, categoryId = rent, paymentMethod = PaymentMethod.CASH)))
        later()
        assertEquals("BR-TRX-010", rule(transactions.delete(confirmed)))
        assertEquals(confirmed, ok(transactions.reclassify(confirmed, "March rent", rent, emptyList())))
    }

    @Test
    fun `AC-PLN-005-11 planned amount in another currency`() = runBlocking {
        setUpRent()
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        val id = ok(planned.create(input(checking, "2026-03-20", "Hosting", 10_000, currency = "USD")))
        later()
        assertEquals("BR-PLN-010", rule(planned.confirm(occurrences(id).single().id)))
        ok(planned.confirm(occurrences(id).single().id, 40_000_000))
        assertEquals(60_000_000L, db.ledger().account(checking)!!.balanceMinor)
        assertEquals(0, java.math.BigDecimal("0.00025").compareTo(java.math.BigDecimal(occurrences(id).single().effectiveRate)))
    }

    @Test
    fun `AC-PLN-008-01 skip`() = runBlocking {
        setUpRent()
        val checking = account("Checking", AccountType.CHECKING, 1_000_000_000)
        val id = ok(planned.create(input(checking, "2026-03-10", "Water bill", 8_000_000, RecurrenceSpec("month", end = "after_count", count = 3))))
        later()
        ok(planned.confirm(occurrences(id)[0].id))
        later()
        ok(planned.skip(occurrences(id)[1].id))
        assertEquals("FR-PLN-008", rule(planned.skip(occurrences(id)[1].id)))
        // AC-PLN-008-02: one more remains.
        assertEquals(listOf("confirmed", "skipped", "pending"), occurrences(id).map { it.state })
        assertEquals("SkipOccurrence", outbox().last().type)
        val tags = Json.parseToJsonElement(outbox().first { it.type == "CreatePlannedPayment" }.payload).jsonObject.getValue("tagIds").jsonArray
        assertEquals(0, tags.size)
    }

    @Test
    fun `AC-PLN-002-01 the list goes by next pending date`() = runBlocking {
        setUpRent()
        val checking = account("Checking", AccountType.CHECKING, 500_000_000)
        val savings = account("Savings", AccountType.SAVINGS)
        ok(planned.create(input(checking, "2026-03-15", "Rent", recurrence = monthly)))
        ok(planned.create(input(checking, "2026-03-12", "Gym")))
        db.counterparties().upsert(CounterpartyEntity("cp-pedro", "Pedro", "Gómez"))
        val tuition = ok(planned.create(input(savings, "2026-04-01", "Tuition").copy(description = "Semester fee", counterpartyId = "cp-pedro")))
        assertEquals(listOf("Gym", "Rent", "Tuition"), planned.list().map { it.payment.name })
        assertEquals(d("2026-03-12"), planned.list().first().nextDue)
        // A payment with nothing left to pay goes last.
        db.plans().occurrencesOf(tuition).forEach { db.plans().upsertOccurrence(it.copy(state = "skipped")) }
        assertEquals(listOf("Gym", "Rent", "Tuition"), planned.list().map { it.payment.name })
        assertNull(planned.list().last().nextDue)
    }

    @Test
    fun `AC-PLN-002-02 searching matches name, description, category, account or counterparty`() = runBlocking {
        setUpRent()
        val checking = account("Checking", AccountType.CHECKING, 500_000_000)
        val savings = account("Savings", AccountType.SAVINGS)
        ok(planned.create(input(checking, "2026-03-15", "Rent", recurrence = monthly)))
        db.counterparties().upsert(CounterpartyEntity("cp-pedro", "Pedro", "Gómez"))
        ok(planned.create(input(savings, "2026-04-01", "Tuition").copy(description = "Semester fee", counterpartyId = "cp-pedro")))
        assertEquals(listOf("Rent"), planned.list("ren").map { it.payment.name })
        assertEquals(listOf("Tuition"), planned.list("semester").map { it.payment.name })
        assertEquals(listOf("Tuition"), planned.list("savings").map { it.payment.name })
        assertEquals(listOf("Tuition"), planned.list("gomez pedro").map { it.payment.name })
        // A default category is searched by the name shown in the user's language.
        db.ledger().upsertCategoryRow(db.ledger().category(rent)!!.copy(nameKey = "vivienda"))
        assertEquals(listOf("Rent", "Tuition"), planned.list("vivienda").map { it.payment.name })
        assertEquals(emptyList(), planned.list("zzz"))
    }

    @Test
    fun `FR-PLN-002 a custom category is searched by its name, and a payment without category or counterparty still lists`() = runBlocking {
        setUpRent()
        db.ledger().upsertCategory(CategoryEntity("cat-gym", null, "expense", "Gimnasio", null, "want", "cat_sport", nameKey = "gimnasio"))
        val checking = account("Checking", AccountType.CHECKING, 500_000_000)
        ok(planned.create(input(checking, "2026-03-15", "Gym").copy(categoryId = "cat-gym")))
        db.plans().upsertPayment(db.plans().payments().single().copy(id = "p-bare", name = "Bare", categoryId = null))
        assertEquals(listOf("Gym"), planned.list("gimnasio").map { it.payment.name })
        assertEquals(listOf("Bare"), planned.list("bare").map { it.payment.name })
    }

    @Test
    fun `AC-PLN-012-01 a planned payment is charged to the account chosen when it is confirmed`() = runBlocking {
        setUpRent()
        val checking = account("Checking", AccountType.CHECKING, 1_000_000)
        val savings = account("Savings", AccountType.SAVINGS, 90_000_000)
        val wallet = account("Wallet", AccountType.CASH, 90_000_000)
        val id = ok(planned.create(input(checking, "2026-03-20", "Electricity", 40_000_000, monthly)))
        later()
        ok(planned.confirm(occurrences(id)[0].id, from = savings, method = PaymentMethod.CASH))
        assertEquals(listOf(1_000_000L, 50_000_000L), listOf(checking, savings).map { db.ledger().account(it)!!.balanceMinor })
        val payload = Json.parseToJsonElement(outbox().last().payload).jsonObject
        assertEquals(listOf(savings, "cash"), listOf("payingAccountId", "paymentMethod").map { payload.getValue(it).jsonPrimitive.content })
        assertEquals(checking, db.plans().payment(id)!!.accountId)
        // It is the latest of the account that paid it, by order of recording: one recorded after it there closes it.
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 100_000, accountId = savings, categoryId = rent, paymentMethod = PaymentMethod.CASH, occurredOn = d("2026-03-01"))))
        later()
        assertEquals("BR-TRX-010", rule(transactions.delete(occurrences(id)[0].transactionId!!)))
        // Without a method said, the account sets it.
        ok(planned.confirm(occurrences(id)[1].id, from = wallet))
        assertEquals("cash", db.ledger().transaction(occurrences(id)[1].transactionId!!)!!.paymentMethod)
    }

    private fun saving(from: String, to: String?, id: String = java.util.UUID.randomUUID().toString(), currency: String = "COP") = PlannedPaymentInput(
        id = id, type = TransactionType.TRANSFER, name = "Savings", accountId = from, destinationAccountId = to, amountMinor = 20_000_000, currency = currency, paymentDate = d("2026-03-20"), recurrence = monthly)

    @Test
    fun `AC-PLN-013-01 AC-PLN-013-03 a planned transfer moves the money between two accounts when it is confirmed`() = runBlocking {
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        val savings = account("Savings", AccountType.SAVINGS, 0)
        val dollars = account("Dollars", AccountType.SAVINGS, 0, currency = "USD")
        val id = ok(planned.create(saving(checking, savings)))
        assertEquals(savings, Json.parseToJsonElement(outbox().last().payload).jsonObject.getValue("destinationAccountId").jsonPrimitive.content)
        assertEquals(listOf(id), planned.list("savings").map { it.payment.id })
        later()
        ok(planned.confirm(occurrences(id)[0].id))
        assertEquals(listOf(80_000_000L, 20_000_000L), listOf(checking, savings).map { db.ledger().account(it)!!.balanceMinor })
        val moved = db.ledger().transaction(occurrences(id)[0].transactionId!!)!!
        assertEquals(listOf("transfer", "planned_payment", "bank_transfer", null, null), listOf(moved.type, moved.origin, moved.paymentMethod, moved.categoryId, moved.originalCurrency))
        // Deleting it gives both accounts back what they had, and it is pending again.
        later()
        ok(transactions.delete(moved.id))
        assertEquals(listOf(100_000_000L, 0L), listOf(checking, savings).map { db.ledger().account(it)!!.balanceMinor })
        assertEquals("pending", occurrences(id)[0].state)
        // To an account in another currency, what arrives is needed.
        ok(planned.update(saving(checking, dollars, id)))
        later()
        assertEquals("BR-TRX-002", rule(planned.confirm(occurrences(id)[0].id)))
        ok(planned.confirm(occurrences(id)[0].id, arrivesMinor = 5_000))
        assertEquals(5_000L, db.ledger().account(dollars)!!.balanceMinor)
        assertEquals("5000", Json.parseToJsonElement(outbox().last().payload).jsonObject.getValue("destinationAmountMinor").jsonPrimitive.content)
        // BR-ACC-009: the account it goes to counts as used.
        assertEquals(1, db.ledger().accountUses(dollars))
    }

    @Test
    fun `AC-PLN-013-02 what a planned transfer cannot be`() = runBlocking {
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        val card = visa()
        assertEquals("BR-PLN-019", rule(planned.create(saving(card, checking))))
        assertEquals("BR-PLN-019", rule(planned.create(saving(checking, card, currency = "USD"))))
        assertEquals("BR-TRX-002", rule(planned.create(saving(checking, null))))
        assertEquals("BR-TRX-004", rule(planned.create(saving(checking, checking))))
        assertEquals("BR-XCT-008", rule(planned.create(saving(checking, "gone"))))
        val id = ok(planned.create(saving(checking, card)))
        later()
        assertEquals("BR-PLN-019", rule(planned.confirm(occurrences(id)[0].id, from = card)))
    }
}
