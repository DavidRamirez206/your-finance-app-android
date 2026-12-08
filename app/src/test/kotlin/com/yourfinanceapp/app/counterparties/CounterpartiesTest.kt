package com.yourfinanceapp.app.counterparties

import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.counterparties.data.CounterpartyApi
import com.yourfinanceapp.app.counterparties.data.LinkAnswer
import com.yourfinanceapp.app.counterparties.domain.CounterpartyUseCases
import com.yourfinanceapp.app.counterparties.domain.LinkResult
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Counterparties on the device (FR-CPT-001 to FR-CPT-005). */
class CounterpartiesTest : DatabaseTest() {
    /** The server: [users] are the usernames that exist. */
    private class FakeLinks(val users: Set<String> = emptySet(), var reachable: Boolean = true) : CounterpartyApi {
        val asked = mutableListOf<String>()

        override suspend fun link(counterpartyId: String, username: String): LinkAnswer {
            asked += username
            return when {
                !reachable -> LinkAnswer.NoConnection
                username in users -> LinkAnswer.Linked(username)
                else -> LinkAnswer.Refused("BR-CPT-003", "error.br_cpt_003.no_match")
            }
        }
    }

    private val links = FakeLinks(setOf("ana.p", "ana.perez"))
    private val counterparties by lazy { CounterpartyUseCases(db, Outbox(db.outbox()), clock, links) }

    private fun create(first: String, last: String): String = runBlocking { ok(counterparties.create(first, last)) }

    /** As if the outbox had been uploaded and accepted. */
    private fun uploaded() = runBlocking { db.outbox().all().forEach { db.outbox().delete(it.position) } }

    private fun names(): List<String> = runBlocking { counterparties.observe().first().map { "${it.firstName} ${it.lastName}" } }

    private fun expense(wallet: String, counterparty: String): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 1_000_000, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH, counterpartyId = counterparty)))
    }

    @Test
    fun `AC-CPT-001-01 register`() = runBlocking {
        val wallet = account("Wallet", balance = 50_000_000)
        val ana = create(" Ana ", "Pérez")
        val expense = expense(wallet, ana)
        val payee = db.counterparties().counterparty(db.ledger().transaction(expense)!!.counterpartyId!!)!!
        assertEquals("Ana Pérez", "${payee.firstName} ${payee.lastName}")
        assertEquals("CreateCounterparty", outbox().first { it.entityId == ana }.type)
    }

    @Test
    fun `AC-CPT-001-02 last name required`() = runBlocking {
        val before = outbox().size
        assertEquals("BR-CPT-001", rule(counterparties.create("Ana", "")))
        assertEquals(emptyList(), names())
        assertEquals(before, outbox().size)
    }

    @Test
    fun `AC-CPT-001-03 unknown username`() = runBlocking {
        val ana = create("Ana", "Pérez")
        uploaded()
        assertEquals(LinkResult.Refused("BR-CPT-003", "no_match"), counterparties.link(ana, "ana.q"))
        // A text that cannot be a username gets the same answer without asking the server.
        assertEquals(LinkResult.Refused("BR-CPT-003", "no_match"), counterparties.link(ana, "Ana Q!"))
        assertEquals(listOf("ana.q"), links.asked)
        assertNull(db.counterparties().counterparty(ana)!!.linkedUsername)
    }

    @Test
    fun `AC-CPT-001-04 confirmation`() = runBlocking {
        // The names are checked before asking to confirm; declining stops there.
        assertIs<RuleResult.Ok<*>>(counterparties.check("Ana", "Pérez"))
        assertEquals(emptyList(), names())
        assertTrue(outbox().none { it.type == "CreateCounterparty" })
    }

    @Test
    fun `AC-CPT-002-01 same registry for both roles`() = runBlocking {
        val wallet = account("Wallet", balance = 50_000_000)
        val ana = create("Ana", "Pérez")
        expense(wallet, ana)
        // The payer of an income is chosen from the same registry.
        assertEquals(listOf("Ana Pérez"), names())
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.INCOME, amountMinor = 1_000, accountId = wallet, categoryId = salary, paymentMethod = PaymentMethod.CASH, counterpartyId = ana)))
        Unit
    }

    @Test
    fun `AC-CPT-002-02 search by name`() = runBlocking {
        create("Ana", "Pérez")
        create("Luis", "Ana")
        // By last name: "Luis Ana" before "Ana Pérez".
        assertEquals(listOf("Luis", "Ana"), counterparties.observe("ana").first().map { it.firstName })
        assertEquals(listOf("Luis"), counterparties.observe("luis ana").first().map { it.firstName })
    }

    @Test
    fun `AC-CPT-003-01 rename`() = runBlocking {
        val wallet = account("Wallet", balance = 50_000_000)
        val ana = create("Ana", "Pérez")
        val expenses = List(3) { expense(wallet, ana) }
        ok(counterparties.rename(ana, "Ana María", "Pérez"))
        for (id in expenses) {
            val payee = db.counterparties().counterparty(db.ledger().transaction(id)!!.counterpartyId!!)!!
            assertEquals("Ana María Pérez", "${payee.firstName} ${payee.lastName}")
        }
        assertEquals("UpdateCounterparty", outbox().last().type)
        assertEquals("BR-CPT-001", rule(counterparties.rename(ana, " ", "Pérez")))
    }

    @Test
    fun `AC-CPT-003-02 remove link`() = runBlocking {
        val ana = create("Ana", "Pérez")
        uploaded()
        assertEquals(LinkResult.Linked("ana.p"), counterparties.link(ana, "Ana.P"))
        ok(counterparties.unlink(ana))
        assertNull(db.counterparties().counterparty(ana)!!.linkedUsername)
        assertEquals("UnlinkCounterparty", outbox().last().type)
    }

    @Test
    fun `AC-CPT-003-03 cancel`() = runBlocking {
        val ana = create("Ana", "Pérez")
        val before = outbox().size
        assertIs<RuleResult.Ok<*>>(counterparties.check("Ana María", "Pérez"))
        assertEquals(listOf("Ana Pérez"), names())
        assertEquals(before, outbox().size)
        Unit
    }

    @Test
    fun `AC-CPT-004-01 delete unused`() = runBlocking {
        val luis = create("Luis", "Gómez")
        ok(counterparties.delete(luis))
        assertNull(db.counterparties().counterparty(luis))
        assertEquals("DeleteCounterparty", outbox().last().type)
    }

    @Test
    fun `BR-CPT-004 a counterparty of a transaction cannot be deleted`() = runBlocking {
        val wallet = account("Wallet", balance = 50_000_000)
        val ana = create("Ana", "Pérez")
        val expense = expense(wallet, ana)
        later()
        ok(transactions.delete(expense))
        // A deleted transaction still names her.
        assertEquals("BR-CPT-004", rule(counterparties.delete(ana)))
        assertEquals(listOf("Ana Pérez"), names())
    }

    @Test
    fun `AC-CPT-004-03 confirmation`() = runBlocking {
        val luis = create("Luis", "Gómez")
        // Declining the confirmation means delete is never called.
        assertEquals(listOf("Luis Gómez"), names())
        assertTrue(outbox().none { it.type == "DeleteCounterparty" && it.entityId == luis })
    }

    @Test
    fun `AC-CPT-005-01 no suggestions`() = runBlocking {
        val ana = create("Ana", "Pérez")
        uploaded()
        // Only the exact text goes to the server; "ana" does not match "ana.p" or "ana.perez".
        assertEquals(LinkResult.Refused("BR-CPT-003", "no_match"), counterparties.link(ana, "ana"))
        assertEquals(listOf("ana"), links.asked)
    }

    @Test
    fun `AC-CPT-005-02 nothing revealed`() = runBlocking {
        val ana = create("Ana", "Pérez")
        uploaded()
        counterparties.link(ana, "ana.p")
        val saved = db.counterparties().counterparty(ana)!!
        assertEquals(listOf("Ana", "Pérez", "ana.p"), listOf(saved.firstName, saved.lastName, saved.linkedUsername))
    }

    @Test
    fun `BR-XCT-009 linking waits for the upload and for a connection`() = runBlocking {
        val ana = create("Ana", "Pérez")
        assertEquals(LinkResult.WaitingUpload, counterparties.link(ana, "ana.p"))
        uploaded()
        links.reachable = false
        assertEquals(LinkResult.NoConnection, counterparties.link(ana, "ana.p"))
        assertTrue(links.asked.size == 1)
    }
}
