package com.yourfinanceapp.app.core

import com.yourfinanceapp.app.core.db.OutboxEntity
import com.yourfinanceapp.app.core.db.OutboxState
import com.yourfinanceapp.app.core.db.SyncDao
import com.yourfinanceapp.app.core.db.SyncState
import com.yourfinanceapp.app.core.db.SyncStateEntity
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.HttpCommandApi
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.sync.OutboxUploader
import com.yourfinanceapp.app.core.sync.UploadOutcome
import com.yourfinanceapp.app.core.time.ClockOffsets
import com.yourfinanceapp.app.core.time.ServerClock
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
import org.junit.Assert.assertNotNull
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
    fun `BR-XCT-006 a stopped change says whether the connection, the server or the session failed`() = runBlocking {
        var online = false
        val told = OutboxUploader(db, api, notifier) { online }
        account("Wallet", balance = 10_000_000)
        suspend fun stopWith(reason: String): String? {
            db.outbox().update(outbox().first().copy(state = OutboxState.PENDING, attempts = 0, failureMessageKey = null))
            api.willAnswer(*Array(5) { CommandResult.TechnicalFailure(reason) })
            repeat(5) { told.upload() }
            return outbox().first().failureMessageKey
        }
        assertEquals(OutboxUploader.NO_CONNECTION, stopWith("network"))
        online = true
        assertEquals(OutboxUploader.SERVER_UNREACHABLE, stopWith("network"))
        assertEquals(OutboxUploader.SERVER_ERROR, stopWith("http_503"))
        assertEquals(OutboxUploader.SIGNED_OUT, stopWith("signed_out"))
        assertEquals(OutboxUploader.UNEXPECTED_ANSWER, stopWith("unreadable_answer"))
        assertEquals(com.yourfinanceapp.app.R.string.upload_server_error, UserMessages.uploadReason(null, OutboxUploader.SERVER_ERROR, failed = true))
        assertEquals(com.yourfinanceapp.app.R.string.upload_no_connection, UserMessages.uploadReason(null, OutboxUploader.NO_CONNECTION, failed = true))
    }

    @Test
    fun `DEC-187 a change stopped by technical failures goes again on a fresh start, a rejected one waits for the user`() = runBlocking {
        val wallet = account("Wallet", balance = 10_000_000)
        api.willAnswer(*Array(5) { CommandResult.TechnicalFailure("network") })
        repeat(5) { uploader.upload() }
        assertEquals(OutboxState.FAILED, outbox().first().state)
        uploader.resumeTechnical()
        assertEquals(OutboxState.PENDING, outbox().first().state)
        assertEquals(0, outbox().first().attempts)
        assertEquals(UploadOutcome.DONE, uploader.upload())
        assertEquals(SyncState.SYNCED, db.ledger().account(wallet)!!.syncState)
        // The same id the whole time: the server may have applied it already.
        assertEquals(1, api.sent.map { it.commandId }.distinct().size)

        expense(wallet, 1_000)
        api.willAnswer(CommandResult.Rejected("BR-ACC-004", null))
        uploader.upload()
        uploader.resumeTechnical()
        assertEquals(OutboxState.FAILED, outbox().first().state)
    }

    @Test
    fun `DEC-187 several changes in a row while the server does not answer are not the five attempts of one of them`() = runBlocking {
        val wallet = account("Wallet", balance = 10_000_000)
        api.willAnswer(*Array(8) { CommandResult.TechnicalFailure("http_503") })
        repeat(8) {
            // Each change saved starts a sync of its own, with no wait between them.
            uploader.resumeTechnical()
            assertEquals(UploadOutcome.RETRY, uploader.upload())
            expense(wallet, 1_000)
        }
        assertEquals(emptyList(), notifier.failed)
        assertEquals(1, outbox().first().attempts)
        // The server is back: everything goes up, once.
        uploader.resumeTechnical()
        assertEquals(UploadOutcome.DONE, uploader.upload())
        assertEquals(emptyList(), outbox())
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
        // The server keeps answering a rejected id with its rejection: the retry goes as a new command.
        assertTrue(api.sent[1].commandId != api.sent[2].commandId)
    }

    @Test
    fun `BR-XCT-005 after a technical failure the retry keeps the command's id`() = runBlocking {
        account("Wallet", balance = 10_000_000)
        api.willAnswer(*Array(5) { CommandResult.TechnicalFailure("network") })
        repeat(5) { uploader.upload() }
        uploader.retry(outbox().first().position)
        assertEquals(UploadOutcome.DONE, uploader.upload())
        assertEquals(1, api.sent.map { it.commandId }.distinct().size)
    }

    @Test
    fun `AC-XCT-007-02 a rejected expense corrected and retried is accepted and the queue continues`() = runBlocking {
        // 30,000.00 left on the server; A asked for 40,000.00 and was rejected; B, in another account, waits behind it.
        val wallet = account("Wallet", balance = 10_000_000)
        val cash = account("Cash", balance = 1_000_000)
        val a = expense(wallet, 4_000_000)
        val b = expense(cash, 100_000)
        api.willAnswer(CommandResult.Accepted, CommandResult.Accepted, CommandResult.Rejected("BR-ACC-004", "error.br_acc_004"))
        assertEquals(UploadOutcome.BLOCKED, uploader.upload())
        // The user changes A to 30,000.00 and retries it.
        ok(transactions.edit(TransactionInput(id = a, type = TransactionType.EXPENSE, amountMinor = 3_000_000, accountId = wallet, categoryId = restaurant, paymentMethod = PaymentMethod.CASH)))
        assertEquals(listOf("RecordTransaction", "RecordTransaction"), outbox().map { it.type })
        uploader.retry(outbox().first().position)
        assertEquals(UploadOutcome.DONE, uploader.upload())
        val resent = api.sent[3]
        assertEquals(a, resent.entityId)
        assertEquals("3000000", Json.parseToJsonElement(resent.payload).jsonObject.getValue("amountMinor").jsonPrimitive.content)
        assertEquals(b, api.sent[4].entityId)
        assertTrue(outbox().isEmpty())
        assertEquals(SyncState.SYNCED, syncState(a))
    }

    @Test
    fun `BR-XCT-005 a correction replaces the edits that waited behind the rejected recording`() = runBlocking {
        val wallet = account("Wallet", balance = 10_000_000)
        val a = expense(wallet, 4_000_000)
        ok(transactions.edit(TransactionInput(id = a, type = TransactionType.EXPENSE, amountMinor = 4_500_000, accountId = wallet, categoryId = restaurant, paymentMethod = PaymentMethod.CASH)))
        api.willAnswer(CommandResult.Accepted, CommandResult.Rejected("BR-ACC-004", "error.br_acc_004"))
        uploader.upload()
        assertEquals(listOf("RecordTransaction", "EditTransaction"), outbox().map { it.type })
        ok(transactions.edit(TransactionInput(id = a, type = TransactionType.EXPENSE, amountMinor = 3_000_000, accountId = wallet, categoryId = restaurant, paymentMethod = PaymentMethod.CASH)))
        assertEquals(listOf("RecordTransaction"), outbox().map { it.type })
        // An edit of a transaction that is not waiting rejected is a command of its own.
        uploader.retry(outbox().first().position)
        uploader.upload()
        ok(transactions.edit(TransactionInput(id = a, type = TransactionType.EXPENSE, amountMinor = 2_000_000, accountId = wallet, categoryId = restaurant, paymentMethod = PaymentMethod.CASH)))
        assertEquals(listOf("EditTransaction"), outbox().map { it.type })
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

    @Test
    fun `AC-XCT-005-01 an expense recorded offline shows at once and is marked pending`() = runBlocking {
        val wallet = account("Wallet", balance = 5_000_000)
        val expense = expense(wallet, 1_000_000)
        assertEquals(4_000_000L, balance(wallet))
        assertEquals(SyncState.PENDING, syncState(expense))
    }

    @Test
    fun `AC-XCT-005-03 offline the time is the device clock corrected by the last offset`() = runBlocking {
        // −120 s: at the last contact the device was 2 minutes ahead.
        clock.measured(serverTime = Instant.parse("2026-03-10T09:00:00Z"), deviceTime = Instant.parse("2026-03-10T09:02:00Z"))
        deviceNow = Instant.parse("2026-03-10T10:02:00Z")
        val wallet = account("Wallet", balance = 5_000_000)
        val id = ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 1_000, accountId = wallet, categoryId = restaurant, paymentMethod = PaymentMethod.CASH)))
        assertEquals(Instant.parse("2026-03-10T10:00:00Z").toEpochMilli(), db.ledger().transaction(id)!!.recordedAt)
    }

    @Test
    fun `AC-XCT-006-01 A is uploaded and accepted before B is sent`() = runBlocking {
        val wallet = account("Wallet", balance = 5_000_000)
        val a = expense(wallet, 1_000)
        val b = expense(wallet, 2_000)
        assertEquals(UploadOutcome.DONE, uploader.upload())
        assertEquals(listOf(a, b), api.sent.drop(1).map { it.entityId })
        assertEquals(listOf(SyncState.SYNCED, SyncState.SYNCED), listOf(syncState(a), syncState(b)))
    }

    @Test
    fun `AC-XCT-006-02 when A is rejected B is not uploaded and stays pending`() = runBlocking {
        val wallet = account("Wallet", balance = 5_000_000)
        val a = expense(wallet, 1_000)
        val b = expense(wallet, 2_000)
        api.willAnswer(CommandResult.Accepted, CommandResult.Rejected("BR-ACC-004", "error.br_acc_004"))
        assertEquals(UploadOutcome.BLOCKED, uploader.upload())
        assertTrue(api.sent.none { it.entityId == b })
        assertEquals(SyncState.FAILED, syncState(a))
        assertEquals(SyncState.PENDING, syncState(b))
    }

    @Test
    fun `AC-XCT-006-03 after 5 failed uploads A becomes failed and the user is notified`() = runBlocking {
        account("Wallet", balance = 5_000_000)
        api.willAnswer(*Array(5) { CommandResult.TechnicalFailure("unreachable") })
        repeat(5) { uploader.upload() }
        assertEquals(OutboxState.FAILED, outbox().first().state)
        assertEquals(1, notifier.failed.size)
    }

    @Test
    fun `AC-XCT-006-04 an expense the server refuses because another device spent first becomes failed`() = runBlocking {
        val wallet = account("Wallet", balance = 5_000_000)
        val mine = expense(wallet, 4_000_000)
        // Meanwhile the other phone left 30,000.00 on the server: "Wallet" would end at −10,000.00.
        api.willAnswer(CommandResult.Accepted, CommandResult.Rejected("BR-ACC-004", "error.br_acc_004"))
        assertEquals(UploadOutcome.BLOCKED, uploader.upload())
        assertEquals(SyncState.FAILED, syncState(mine))
        assertEquals(listOf("RecordTransaction" to "BR-ACC-004"), notifier.rejected)
    }

    @Test
    fun `AC-XCT-011-02 with the server unreachable an expense is saved at once and the balance shows it`() = runBlocking {
        val wallet = account("Wallet", balance = 10_000_000)
        api.willAnswer(*Array(5) { CommandResult.TechnicalFailure("unreachable") })
        uploader.upload()
        val id = expense(wallet, 5_000_000)
        assertTrue(id.isNotEmpty())
        assertEquals(5_000_000L, balance(wallet))
    }

    @Test
    fun `BR-XCT-005 only a rule rejection of the same command is corrected in place`() = runBlocking {
        fun queued(type: String, state: OutboxState, rule: String?) = runBlocking {
            db.outbox().insert(OutboxEntity(commandId = java.util.UUID.randomUUID().toString(), type = type, entityId = "t-x", payload = "{}", recordedAt = 0, recordedZone = "UTC", state = state, failureRuleId = rule))
        }
        queued("EditTransaction", OutboxState.FAILED, "BR-ACC-004")
        queued("RecordTransaction", OutboxState.FAILED, null)
        queued("RecordTransaction", OutboxState.PENDING, null)
        val queue = Outbox(db.outbox())
        assertEquals(false, queue.amendRejected("RecordTransaction", "t-x", kotlinx.serialization.json.buildJsonObject {}))
        assertEquals(3, db.outbox().count())
    }

    @Test
    fun `ADR-0002 the time of an answer that comes in the middle of a download takes nothing back from it`() = runBlocking {
        db.sync().save(SyncStateEntity(cursor = 40, offsetSamples = "1000"))
        // A page is stored between the moment the measurements are read and the moment they are written.
        val meanwhile = object : SyncDao by db.sync() {
            override suspend fun get(): SyncStateEntity? = db.sync().get().also { db.sync().save(it!!.copy(cursor = 90, resyncNeeded = true)) }
        }
        ServerClock(meanwhile).measured(serverTime = Instant.parse("2026-03-10T14:00:03Z"), deviceTime = Instant.parse("2026-03-10T14:00:00Z"))
        val kept = db.sync().get()!!
        assertEquals(90L to true, kept.cursor to kept.resyncNeeded)
        assertEquals("1000,3000", kept.offsetSamples)
    }
}
