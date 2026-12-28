package com.yourfinanceapp.app.core

import com.yourfinanceapp.app.shopping.domain.ShoppingUseCases
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.db.OutboxEntity
import com.yourfinanceapp.app.core.sync.CommandApi
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.OnlineCommands
import com.yourfinanceapp.app.core.sync.OnlineState
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.sync.OutboxUploader
import com.yourfinanceapp.app.core.sync.RetryPolicy
import com.yourfinanceapp.app.shopping.domain.ItemInput
import com.yourfinanceapp.app.core.sync.NOT_SAVED_REASON
import com.yourfinanceapp.app.core.sync.ONLINE_CHANGE_RULE
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Online writes (BR-XCT-009, DEC-140): one idempotency key per command, tried again by itself for a short
 * time when the connection drops, and never queued when no answer comes.
 */
class OnlineCommandsTest : SharedThingsTest() {
    /** A server behind a connection the test cuts: it applies each key once, and its answer may be lost on the way back. */
    private class FlakyServer : CommandApi {
        val applied = mutableListOf<String>()
        val received = mutableListOf<String>()
        val states = mutableListOf<OnlineState>()
        var watch: (() -> OnlineState)? = null

        /** For each attempt: "ok", "lost" (applied, answer lost) or "down" (never arrives). Past the script, "ok". */
        val script = ArrayDeque<String>()

        override suspend fun send(command: OutboxEntity): CommandResult = send(command, OnlineCommands.COMMANDS)

        override suspend fun send(command: OutboxEntity, path: String): CommandResult {
            watch?.let { states += it() }
            val step = script.removeFirstOrNull() ?: "ok"
            if (step == "down") return CommandResult.TechnicalFailure("network")
            received += command.commandId
            // The server keeps the answer by key: a second arrival applies nothing.
            if (command.commandId !in applied) applied += command.commandId
            return if (step == "lost") CommandResult.TechnicalFailure("network") else CommandResult.Accepted
        }
    }

    private val server = FlakyServer()
    private val commands by lazy {
        OnlineCommands(
            db, server, OutboxUploader(db, server, notifier), clock, { isOnline },
            elapsedMillis = { elapsed },
            pause = {
                pauses += it
                elapsed += it
            },
            refresh = { refreshes++ },
        ).also { online -> server.watch = { online.state.value } }
    }

    private fun group() = buildJsonObject { put("id", "g-1"); put("name", "Home"); put("color", "#000000") }

    @Test
    fun `AC-XCT-005-07 an answer lost after the server saved is asked again with the same key and nothing is applied twice`() = runBlocking {
        me()
        server.script += listOf("lost")
        assertEquals(SocialAnswer.Done(Unit), commands.send("CreateGroup", "g-1", group()))
        assertEquals(2, server.received.size)
        assertEquals(1, server.received.toSet().size)
        assertEquals(1, server.applied.size)
        assertEquals(listOf(1_000L), pauses)
        // "Sending…" all the while, and nothing left afterwards.
        assertEquals(listOf<OnlineState>(OnlineState.Sending, OnlineState.Sending), server.states)
        assertEquals(OnlineState.Idle, commands.state.value)
        assertEquals(1, refreshes)
        assertTrue(outbox().isEmpty())
    }

    @Test
    fun `AC-XCT-005-08 a connection that drops before reaching the server is tried again by itself`() = runBlocking {
        me()
        server.script += listOf("down", "down", "down")
        assertEquals(SocialAnswer.Done(Unit), commands.send("CreateGroup", "g-1", group()))
        assertEquals(1, server.applied.size)
        assertEquals(listOf(1_000L, 2_000L, 4_000L), pauses)
        assertEquals(OnlineState.Idle, commands.state.value)
    }

    @Test
    fun `AC-XCT-005-09 when the retries run out nothing is queued and the user can try the same change again`() = runBlocking {
        me()
        server.script += List(5) { "down" }
        assertEquals(SocialAnswer.NoConnection, commands.send("CreateGroup", "g-1", group()))
        // Four waits inside 20 seconds, five attempts, and nothing kept for later.
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L), pauses)
        assertEquals(OnlineState.NotSaved, commands.state.value)
        assertTrue(outbox().isEmpty())
        assertTrue(server.applied.isEmpty())
        // Offline, trying again waits for a connection; with one, the same change goes.
        isOnline = false
        assertEquals(SocialAnswer.Offline, commands.retry())
        isOnline = true
        assertEquals(SocialAnswer.Done(Unit), commands.retry())
        assertEquals(1, server.applied.size)
        assertEquals(OnlineState.Idle, commands.state.value)
        // Nothing waits any more: asking again does nothing.
        assertEquals(SocialAnswer.Done(Unit), commands.retry())
        assertEquals(1, server.received.size)
    }

    @Test
    fun `DEC-140 the change the server did save is not applied twice when the user tries again later`() = runBlocking {
        me()
        server.script += List(5) { "lost" }
        assertEquals(SocialAnswer.NoConnection, commands.send("CreateGroup", "g-1", group()))
        assertEquals(1, server.applied.size)
        assertEquals(SocialAnswer.Done(Unit), commands.retry())
        assertEquals(1, server.applied.size)
        assertEquals(1, server.received.toSet().size)
    }

    @Test
    fun `DEC-140 retries never go past the window, and giving up leaves nothing`() = runBlocking {
        me()
        val slow = OnlineCommands(
            db, server, OutboxUploader(db, server, notifier), clock, { true }, RetryPolicy(windowMillis = 2_500),
            elapsedMillis = { elapsed },
            pause = {
                pauses += it
                // Each attempt also took a second on the network.
                elapsed += it + 1_000
            },
            refresh = { },
        )
        server.script += List(5) { "down" }
        assertEquals(SocialAnswer.NoConnection, slow.send("CreateGroup", "g-1", group()))
        assertEquals(listOf(1_000L), pauses)
        assertEquals(OnlineState.NotSaved, slow.state.value)
        slow.giveUp()
        assertEquals(OnlineState.Idle, slow.state.value)
        assertEquals(SocialAnswer.Done(Unit), slow.retry())
        assertTrue(server.received.isEmpty())
    }

    @Test
    fun `DEC-140 a joint account write of several commands goes on from the one that got no answer`() = runBlocking {
        me()
        val house = account("House")
        val wallet = account("Wallet", balance = 1_000_000)
        db.outbox().deleteAll()
        member("account", house, "me", "owner")
        member("account", house, "u-luis")
        // Two changes in one online write: the first is saved, the second finds the connection down.
        server.script += listOf("ok") + List(5) { "down" }
        val answer = commands.sendChange(OnlineCommands.jointAccount(house)) {
            transactions.record(TransactionInput(id = "t-1", type = TransactionType.TRANSFER, amountMinor = 100, sourceAccountId = wallet, destinationAccountId = house, paymentMethod = PaymentMethod.BANK_TRANSFER))
            later()
            transactions.record(TransactionInput(id = "t-2", type = TransactionType.TRANSFER, amountMinor = 200, sourceAccountId = wallet, destinationAccountId = house, paymentMethod = PaymentMethod.BANK_TRANSFER))
        }
        assertEquals(SocialAnswer.NoConnection, answer)
        assertEquals(1, server.applied.size)
        assertEquals(SocialAnswer.Done(Unit), commands.retry())
        assertEquals(2, server.applied.size)
        assertTrue(outbox().isEmpty())
    }

    @Test
    fun `DEC-140 a shared list's change that gets no answer is not saved and not queued`() = runBlocking {
        me()
        val shopping = ShoppingUseCases(db, Outbox(db.outbox()), clock, commands) { isOnline }
        val id = ok(shopping.create("Party", null, "COP", listOf(ItemInput("Bread"))))
        db.outbox().deleteAll()
        member("list", id, "me", "owner")
        member("list", id, "u-luis")
        server.script += List(5) { "down" }
        val refused = shopping.addItem(id, ItemInput("Milk"))
        assertEquals("BR-XCT-009", rule(refused))
        assertEquals(R.string.msg_not_saved, UserMessages.refusal(ONLINE_CHANGE_RULE, NOT_SAVED_REASON))
        assertEquals(R.string.msg_sending, UserMessages.sending)
        assertEquals(listOf("Bread"), shopping.observeItems(id).first().map { it.name })
        assertTrue(outbox().isEmpty())
        assertEquals(OnlineState.NotSaved, commands.state.value)
        assertEquals(SocialAnswer.Done(Unit), commands.retry())
        assertEquals(1, server.applied.size)
        isOnline = false
        assertEquals("BR-XCT-009", rule(shopping.addItem(id, ItemInput("Eggs"))))
    }
}
