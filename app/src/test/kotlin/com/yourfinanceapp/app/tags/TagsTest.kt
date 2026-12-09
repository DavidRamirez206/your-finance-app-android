package com.yourfinanceapp.app.tags

import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.tags.domain.TagUseCases
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.text.TextCases
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Tags on the device (FR-TAG-001 to FR-TAG-005), without a network. */
class TagsTest : DatabaseTest() {
    private val tags by lazy { TagUseCases(db, Outbox(db.outbox()), clock) }

    private fun names(query: String = "") = runBlocking { tags.observe(query).first().map { it.name } }

    private fun create(name: String, color: String = "#1565C0"): String = runBlocking { ok(tags.create(name, color)) }

    private fun expense(wallet: String, tagIds: List<String>): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 1_000, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH, tagIds = tagIds)))
    }

    @Test
    fun `AC-XCT-010-03 the device accepts the same emoji and symbols as the server, and stores accents in NFC`() = runBlocking {
        for ((i, text) in TextCases.acceptedNames.withIndex()) {
            assertIs<RuleResult.Ok<*>>(tags.create("$i $text", "#2E7D32"), text)
        }
        val id = assertIs<RuleResult.Ok<String>>(tags.create(TextCases.CAFE_NFD, "#2E7D32")).value
        assertEquals(TextCases.CAFE_NFC, db.ledger().tag(id)!!.name)
        assertEquals("BR-TAG-001", assertIs<RuleResult.Rejected>(tags.create(TextCases.CAFE_NFC, "#2E7D32")).violation.ruleId)
    }

    @Test
    fun `AC-XCT-010-05 AC-XCT-010-06 AC-XCT-010-07 AC-XCT-010-08 the device refuses code, line breaks and invisible characters in names, and blank names`() = runBlocking {
        for (text in TextCases.code) assertEquals("BR-XCT-018", assertIs<RuleResult.Rejected>(tags.create(text, "#2E7D32")).violation.ruleId, text)
        assertEquals("BR-XCT-020", assertIs<RuleResult.Rejected>(tags.create(TextCases.TWO_LINES, "#2E7D32")).violation.ruleId)
        for (text in TextCases.invisibleInName) assertEquals("BR-XCT-020", assertIs<RuleResult.Rejected>(tags.create(text, "#2E7D32")).violation.ruleId, text)
        for (text in TextCases.blankNames) assertEquals("BR-TAG-001", assertIs<RuleResult.Rejected>(tags.create(text, "#2E7D32")).violation.ruleId, text)
        assertEquals(0, db.outbox().count())
    }

    @Test
    fun `NFR-REL-002 a closed database answers as not saved, never a crash`() = runBlocking {
        db.close()
        val result = assertIs<RuleResult.Rejected>(tags.create("Trip", "#2E7D32"))
        assertEquals("BR-XCT-008", result.violation.ruleId)
    }

    @Test
    fun `AC-TAG-001-01 create`() = runBlocking {
        val trip = create(" Trip ", "#1565c0")
        val stored = db.ledger().tag(trip)!!
        assertEquals("Trip" to "#1565C0", stored.name to stored.color)
        assertEquals("CreateTag", outbox().last().type)
    }

    @Test
    fun `AC-TAG-001-02 duplicate`() = runBlocking {
        create("Trip")
        assertEquals("BR-TAG-001", rule(tags.create("trip", "#1565C0")))
        assertEquals("BR-TAG-001", rule(tags.create("TRÍP", "#1565C0")))
        assertEquals(listOf("Trip"), names())
    }

    @Test
    fun `AC-TAG-001-03 color required`() = runBlocking {
        assertEquals("BR-TAG-001", rule(tags.create("Work", null)))
        assertEquals(emptyList(), names())
    }

    @Test
    fun `AC-TAG-001-04 confirmation`() = runBlocking {
        assertIs<RuleResult.Ok<*>>(tags.checkCreate("Work", "#1565C0"))
        // Declining: nothing was written by the check.
        assertEquals(emptyList(), names())
        assertTrue(outbox().none { it.type == "CreateTag" })
    }

    @Test
    fun `AC-TAG-002-01 search`() {
        listOf("Trip", "Family", "Work").forEach { create(it) }
        assertEquals(listOf("Family"), names("fam"))
        assertEquals(listOf("Family"), names("FA  ly"))
    }

    @Test
    fun `AC-TAG-002-02 alphabetical`() {
        listOf("Work", "Family", "Trip").forEach { create(it) }
        assertEquals(listOf("Family", "Trip", "Work"), names())
    }

    @Test
    fun `AC-TAG-003-01 rename`() = runBlocking {
        val trip = create("Trip")
        val wallet = account("Wallet", balance = 50_000_000)
        val expenses = (1..4).map { expense(wallet, listOf(trip)) }
        ok(tags.update(trip, "Travel", "#2E7D32"))
        assertEquals(List(4) { "Travel" }, expenses.map { id -> db.ledger().tagIds(id).map { db.ledger().tag(it)!!.name }.single() })
        assertEquals("UpdateTag", outbox().last().type)
        create("Work")
        assertEquals("BR-TAG-001", rule(tags.update(trip, "work", "#2E7D32")))
    }

    @Test
    fun `AC-TAG-003-02 cancel`() = runBlocking {
        val trip = create("Trip")
        assertIs<RuleResult.Ok<*>>(tags.checkUpdate(trip, "Travel", "#2E7D32"))
        assertEquals("Trip" to "#1565C0", db.ledger().tag(trip)!!.let { it.name to it.color })
    }

    @Test
    fun `AC-TAG-004-01 delete unused`() = runBlocking {
        val work = create("Work")
        ok(tags.delete(work))
        assertNull(db.ledger().tag(work))
        assertEquals("DeleteTag", outbox().last().type)
    }

    @Test
    fun `AC-TAG-004-03 confirmation`() = runBlocking {
        val work = create("Work")
        assertIs<RuleResult.Ok<*>>(tags.checkDelete(work))
        assertTrue(db.ledger().tag(work) != null)
    }

    @Test
    fun `BR-TAG-002 a transaction that is not deleted keeps the tag in use`() = runBlocking {
        val trip = create("Trip")
        val wallet = account("Wallet", balance = 50_000_000)
        expense(wallet, listOf(trip))
        assertEquals("BR-TAG-002", rule(tags.delete(trip)))
    }

    @Test
    fun `AC-TAG-004-04 only deleted transactions`() = runBlocking {
        val trip = create("Trip")
        val wallet = account("Wallet", balance = 50_000_000)
        val expense = expense(wallet, listOf(trip))
        later()
        ok(transactions.delete(expense))
        ok(tags.delete(trip))
        assertNull(db.ledger().tag(trip))
        assertEquals(emptyList(), db.ledger().tagIds(expense))
    }

    @Test
    fun `AC-TAG-005-01 planned payment tags`() = runBlocking {
        db.ledger().upsertCategory(CategoryEntity("cat-rent", null, "expense", null, "housing_rent", "must", "cat_home_rent"))
        val checking = account("Checking", balance = 500_000_000)
        val planned = PlannedPaymentUseCases(db, Outbox(db.outbox()), clock, transactions)
        val four = listOf("A", "B", "C", "D").map { create(it) }
        fun input(tagIds: List<String>) = PlannedPaymentInput(
            type = TransactionType.EXPENSE, name = "Rent", categoryId = "cat-rent", accountId = checking, amountMinor = 150_000_000, currency = "COP",
            paymentMethod = PaymentMethod.BANK_TRANSFER, paymentDate = LocalDate.parse("2026-03-20"), tagIds = tagIds,
        )
        assertEquals("BR-TRX-006", rule(planned.create(input(four))))
        val id = ok(planned.create(input(four.take(3))))
        assertEquals(3, db.plans().tagsOf(id).size)
        // A planned payment that carries a tag keeps it in use.
        assertEquals("BR-TAG-002", rule(tags.delete(four[0])))
    }

    @Test
    fun `AC-TAG-005-02 detach confirmed`() = runBlocking {
        val trip = create("Trip")
        val wallet = account("Wallet", balance = 50_000_000)
        val expense = expense(wallet, listOf(trip))
        assertIs<RuleResult.Ok<*>>(transactions.checkReclassify(expense, null, groceries, emptyList()))
        assertEquals(listOf(trip), db.ledger().tagIds(expense))
        later()
        ok(transactions.reclassify(expense, null, groceries, emptyList()))
        assertEquals(emptyList(), db.ledger().tagIds(expense))
    }

    @Test
    fun `AC-XCT-010-02 a name with spaces around it is stored without them`() = runBlocking {
        val id = create(" Trip ")
        assertEquals("Trip", db.ledger().tag(id)!!.name)
        assertEquals(4, db.ledger().tag(id)!!.name.length)
    }

    @Test
    fun `BR-XCT-008 a tag the device no longer has`() = runBlocking {
        assertEquals("BR-XCT-008", rule(tags.update("t-gone", "x", "#000000")))
        assertEquals("BR-XCT-008", rule(tags.delete("t-gone")))
    }
}
