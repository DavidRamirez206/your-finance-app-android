package com.yourfinanceapp.app.counterparties

import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.counterparties.data.CounterpartyApi
import com.yourfinanceapp.app.core.db.FriendEntity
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
    /** The server's friends of the user: user id to username. */
    private class FakeLinks(val friends: Map<String, String> = emptyMap(), var reachable: Boolean = true) : CounterpartyApi {
        val asked = mutableListOf<String>()

        override suspend fun link(counterpartyId: String, friendUserId: String): LinkAnswer {
            asked += friendUserId
            return when {
                !reachable -> LinkAnswer.NoConnection
                friendUserId in friends -> LinkAnswer.Linked(friends.getValue(friendUserId))
                else -> LinkAnswer.Refused("BR-CPT-003", "error.br_cpt_003.not_friend")
            }
        }
    }

    private val links = FakeLinks(mapOf("u-ana" to "ana.p"))

    /** A friend as the change feed leaves it on the device. */
    private fun friend(userId: String, username: String) = runBlocking {
        db.social().upsertFriend(FriendEntity("f-$userId", userId, username, "Ana", "Pérez", "avatar_fox", null, 0))
    }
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
    fun `AC-CPT-001-05 AC-CPT-003-04 a company has only a name and pays and is paid like a person`() = runBlocking {
        val company = com.yourfinanceapp.rules.counterparty.CounterpartyKind.COMPANY
        val store = ok(counterparties.create("Éxito", "ignored", kind = company))
        assertEquals(listOf("Éxito" to ""), counterparties.observe().first().map { it.firstName to it.lastName })
        assertTrue(db.outbox().all().last().payload.contains("\"kind\":\"company\""))
        val wallet = account("Wallet", balance = 30_000_000)
        assertEquals(store, db.ledger().transaction(expense(wallet, store))!!.counterpartyId)
        val ana = create("Ana", "Pérez")
        ok(counterparties.rename(ana, "Ana SAS", null, company))
        assertEquals(listOf("company", ""), db.counterparties().counterparty(ana)!!.let { listOf(it.kind, it.lastName) })
        // Whoever is linked to a friend is a person.
        val luis = create("Luis", "Gómez")
        db.counterparties().setLinkedUsername(luis, "luis.g")
        assertEquals("BR-CPT-001", (counterparties.rename(luis, "Luis", null, company) as RuleResult.Rejected).violation.ruleId)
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
    fun `AC-CPT-001-02 a person without a last name`() = runBlocking {
        val before = outbox().size
        assertEquals("BR-CPT-001", rule(counterparties.create(" ", "Pérez")))
        assertEquals(before, outbox().size)
        val ana = ok(counterparties.create("Ana", ""))
        create("Zoe", "Álvarez"); create("Luis", "Gómez")
        assertEquals("person" to "", db.counterparties().counterparty(ana)!!.let { it.kind to it.lastName })
        // Listed by the name it has, among the last names of the others.
        assertEquals(listOf("Zoe", "Ana", "Luis"), counterparties.observe().first().map { it.firstName })
        assertEquals(listOf("Ana"), counterparties.observe("an").first().map { it.firstName })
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
        friend("u-ana", "ana.p")
        assertEquals(LinkResult.Linked("ana.p"), counterparties.link(ana, "u-ana"))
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
    fun `BR-CPT-004 a counterparty of a transaction that is not deleted cannot be deleted`() = runBlocking {
        val wallet = account("Wallet", balance = 50_000_000)
        val ana = create("Ana", "Pérez")
        expense(wallet, ana)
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
    fun `AC-CPT-005-03 only friends`() = runBlocking {
        val ana = create("Ana", "Pérez")
        uploaded()
        // Someone who is not a friend on this device is refused without asking the server.
        assertEquals(LinkResult.Refused("BR-CPT-003", "not_friend"), counterparties.link(ana, "u-marta"))
        assertEquals(emptyList(), links.asked)
        friend("u-ana", "ana.p")
        assertEquals(LinkResult.Linked("ana.p"), counterparties.link(ana, "u-ana"))
        assertEquals(listOf("u-ana"), links.asked)
    }

    @Test
    fun `AC-CPT-005-02 nothing revealed`() = runBlocking {
        val ana = create("Ana", "Pérez")
        uploaded()
        friend("u-ana", "ana.p")
        counterparties.link(ana, "u-ana")
        val saved = db.counterparties().counterparty(ana)!!
        assertEquals(listOf("Ana", "Pérez", "ana.p"), listOf(saved.firstName, saved.lastName, saved.linkedUsername))
    }

    @Test
    fun `BR-XCT-009 linking waits for the upload and for a connection`() = runBlocking {
        val ana = create("Ana", "Pérez")
        friend("u-ana", "ana.p")
        assertEquals(LinkResult.WaitingUpload, counterparties.link(ana, "u-ana"))
        uploaded()
        links.reachable = false
        assertEquals(LinkResult.NoConnection, counterparties.link(ana, "u-ana"))
        assertTrue(links.asked.size == 1)
    }

    @Test
    fun `AC-XCT-011-04 without a connection linking says the server cannot be reached, and it can be tried again`() = runBlocking {
        val ana = create("Ana", "Pérez")
        friend("u-ana", "ana.p")
        uploaded()
        links.reachable = false
        val result = counterparties.link(ana, "u-ana")
        assertEquals(LinkResult.NoConnection, result)
        assertEquals(com.yourfinanceapp.app.R.string.msg_no_answer, com.yourfinanceapp.app.core.ActionMessages.of(result))
        links.reachable = true
        assertEquals(LinkResult.Linked("ana.p"), counterparties.link(ana, "u-ana"))
    }
}
