package com.yourfinanceapp.app.core

import com.yourfinanceapp.app.core.db.OutboxState
import com.yourfinanceapp.app.core.db.SyncState
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.HttpCommandApi
import com.yourfinanceapp.app.core.sync.OutboxUploader
import com.yourfinanceapp.app.core.sync.UploadOutcome
import com.yourfinanceapp.app.core.time.ClockOffsets
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.support.FakeCommandApi
import com.yourfinanceapp.app.support.RecordingNotifier
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Outbox, uploads and the corrected clock (ADR-0002, ADR-0004), without a network. */
class SyncTest : DatabaseTest() {
    private val api = FakeCommandApi()
    private val notifier = RecordingNotifier()
    private val uploader by lazy { OutboxUploader(db, api, notifier) }

    private fun expense(accountId: String, amount: Long): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = accountId, categoryId = restaurant, paymentMethod = PaymentMethod.CASH)))
    }

    private fun syncState(transactionId: String) = runBlocking { db.ledger().transaction(transactionId)!!.syncState }

    @Test
    fun `BR-XCT-005 changes are uploaded one by one in the order they were made`() = runBlocking {
        val wallet = account("Wallet", balance = 10_000_000)
        val first = expense(wallet, 1_000)
        val second = expense(wallet, 2_000)
        assertEquals(UploadOutcome.DONE, uploader.upload())
        assertEquals(listOf("CreateAccount", "RecordTransaction", "RecordTransaction"), api.sent.map { it.type })
        assertEquals(listOf(wallet, first, second), api.sent.map { it.entityId })
        assertTrue(outbox().isEmpty())
        assertEquals(SyncState.SYNCED, syncState(second))
        assertEquals(SyncState.SYNCED, db.ledger().account(wallet)!!.syncState)
    }

    @Test
    fun `BR-XCT-005 a rejected change stops the queue and the following ones wait`() = runBlocking {
        val wallet = account("Wallet", balance = 10_000_000)
        val first = expense(wallet, 1_000)
        val second = expense(wallet, 2_000)
        api.willAnswer(CommandResult.Accepted, CommandResult.Rejected("BR-ACC-004", "error.br_acc_004"))
        assertEquals(UploadOutcome.BLOCKED, uploader.upload())
        // The rejected one is not retried and the next one was never sent.
        assertEquals(2, api.sent.size)
        assertEquals(listOf(first, second), outbox().map { it.entityId })
        assertEquals(OutboxState.FAILED, outbox().first().state)
        assertEquals("BR-ACC-004", outbox().first().failureRuleId)
        assertEquals(SyncState.FAILED, syncState(first))
        assertEquals(SyncState.PENDING, syncState(second))
        assertEquals(listOf("RecordTransaction" to "BR-ACC-004"), notifier.rejected)
        // Another pass does not send anything while the failed one is there.
        assertEquals(UploadOutcome.BLOCKED, uploader.upload())
        assertEquals(2, api.sent.size)
    }

    @Test
    fun `BR-XCT-006 a technical failure is retried up to 5 times and then the user is notified`() = runBlocking {
        val wallet = account("Wallet", balance = 10_000_000)
        api.willAnswer(*Array(5) { CommandResult.TechnicalFailure("network") })
        repeat(4) { attempt ->
            assertEquals(UploadOutcome.RETRY, uploader.upload())
            assertEquals(attempt + 1, outbox().first().attempts)
            assertTrue(notifier.failed.isEmpty())
        }
        assertEquals(UploadOutcome.BLOCKED, uploader.upload())
        assertEquals(5, api.sent.size)
        assertEquals(OutboxState.FAILED, outbox().first().state)
        assertEquals(listOf("CreateAccount"), notifier.failed)
        assertEquals(SyncState.FAILED, db.ledger().account(wallet)!!.syncState)
    }

    @Test
    fun `BR-XCT-005 retrying a stopped change lets the queue continue`() = runBlocking {
        val wallet = account("Wallet", balance = 10_000_000)
        val first = expense(wallet, 1_000)
        api.willAnswer(CommandResult.Accepted, CommandResult.Rejected("BR-XCT-007", null))
        uploader.upload()
        uploader.retry(outbox().first().position)
        assertEquals(OutboxState.PENDING, outbox().first().state)
        assertNull(outbox().first().failureRuleId)
        assertEquals(UploadOutcome.DONE, uploader.upload())
        assertEquals(SyncState.SYNCED, syncState(first))
        // The retry is the same command: the server answers it only once.
        assertEquals(api.sent[1].commandId, api.sent[2].commandId)
    }

    @Test
    fun `ADR-0002 a row stays pending while a later change of it is waiting`() = runBlocking {
        val wallet = account("Wallet", balance = 10_000_000)
        val id = expense(wallet, 1_000)
        ok(transactions.reclassify(id, "lunch", groceries, emptyList()))
        api.willAnswer(CommandResult.Accepted, CommandResult.Accepted, CommandResult.TechnicalFailure("network"))
        assertEquals(UploadOutcome.RETRY, uploader.upload())
        assertEquals(SyncState.PENDING, syncState(id))
        assertEquals(UploadOutcome.DONE, uploader.upload())
        assertEquals(SyncState.SYNCED, syncState(id))
    }

    @Test
    fun `AC-TRX-010-02 offline time corrected`() = runBlocking {
        // At the last contact the device clock was 2 minutes ahead of the server.
        clock.measured(serverTime = Instant.parse("2026-03-10T14:00:00Z"), deviceTime = Instant.parse("2026-03-10T14:02:00Z"))
        deviceNow = Instant.parse("2026-03-10T15:02:00Z")
        val wallet = account("Wallet", balance = 10_000_000)
        val id = ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 1_000, accountId = wallet, categoryId = restaurant, paymentMethod = PaymentMethod.CASH)))
        val stored = db.ledger().transaction(id)!!
        assertEquals(Instant.parse("2026-03-10T15:00:00Z").toEpochMilli(), stored.recordedAt)
        assertEquals("America/Bogota", stored.recordedZone)
        assertEquals(stored.recordedAt, outbox().last().recordedAt)
    }

    @Test
    fun `ADR-0004 the offset is the median of the last 5 measurements`() {
        var samples = emptyList<Long>()
        assertEquals(0L, ClockOffsets.offsetMillis(samples))
        val device = Instant.parse("2026-03-10T14:00:00Z")
        for (offset in listOf(100L, 90_000L, 110L, 120L, 90L, 105L)) samples = ClockOffsets.add(samples, device.plusMillis(offset), device)
        // The first measurement was dropped and the outlier does not move the result.
        assertEquals(listOf(90_000L, 110L, 120L, 90L, 105L), samples)
        assertEquals(110L, ClockOffsets.offsetMillis(samples))
        assertEquals(samples, ClockOffsets.parse(ClockOffsets.format(samples)))
    }

    @Test
    fun `ADR-0002 a command travels as the contract describes and its answer is understood`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"outcome":"accepted","result":{"version":7}}""").setHeader("Server-Time", "2026-03-10T15:00:30Z"))
        server.enqueue(MockResponse().setResponseCode(422).setBody("""{"outcome":"rejected","ruleId":"BR-ACC-001","messageKey":"error.br_acc_001.duplicate"}"""))
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":"malformed_command"}"""))
        server.start()
        val http = HttpCommandApi(ApiClient(OkHttpClient(), ApiEndpoint(server.url("/").toString().trimEnd('/')), { "token-1" }, clock))
        account("Wallet", balance = 10_000_000)
        val command = outbox().single()

        assertEquals(CommandResult.Accepted, http.send(command))
        val request = server.takeRequest()
        assertEquals("/v1/commands", request.path)
        assertEquals("Bearer token-1", request.getHeader("Authorization"))
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals(command.commandId, body.getValue("commandId").jsonPrimitive.content)
        assertEquals("CreateAccount", body.getValue("type").jsonPrimitive.content)
        assertEquals("2026-03-10T15:00:00Z", body.getValue("recordedAt").jsonPrimitive.content)
        assertEquals("America/Bogota", body.getValue("recordedZone").jsonPrimitive.content)
        assertEquals("Wallet", body.getValue("payload").jsonObject.getValue("name").jsonPrimitive.content)
        assertEquals(10_000_000L, body.getValue("payload").jsonObject.getValue("initialBalanceMinor").jsonPrimitive.content.toLong())
        // The answer measured the server clock.
        assertEquals(1, ClockOffsets.parse(db.sync().get()!!.offsetSamples).size)

        assertEquals(CommandResult.Rejected("BR-ACC-001", "error.br_acc_001.duplicate"), http.send(command))
        assertEquals(CommandResult.TechnicalFailure("http_503"), http.send(command))
        assertEquals(CommandResult.Rejected("malformed_command", null), http.send(command))
        // Without a session nothing is sent.
        assertEquals(CommandResult.TechnicalFailure("signed_out"), HttpCommandApi(ApiClient(OkHttpClient(), ApiEndpoint("https://unused.test"), { null }, clock)).send(command))
        server.shutdown()
    }
}
