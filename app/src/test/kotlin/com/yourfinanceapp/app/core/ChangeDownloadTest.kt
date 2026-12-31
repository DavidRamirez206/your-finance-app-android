package com.yourfinanceapp.app.core

import com.yourfinanceapp.app.core.db.OutboxState
import com.yourfinanceapp.app.core.db.SyncState
import com.yourfinanceapp.app.core.db.SyncStateEntity
import com.yourfinanceapp.app.core.db.telling
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.core.sync.ChangeDownloader
import com.yourfinanceapp.app.core.sync.ChangeFeedApi
import com.yourfinanceapp.app.core.sync.ChangePage
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.HttpChangeFeedApi
import com.yourfinanceapp.app.core.sync.OutboxUploader
import com.yourfinanceapp.app.core.sync.RemoteChange
import com.yourfinanceapp.app.core.sync.RemoteTombstone
import com.yourfinanceapp.app.core.sync.UploadOutcome
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.support.FakeCommandApi
import com.yourfinanceapp.app.support.RecordingNotifier
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Downloading the server's changes and giving up rejected ones (ADR-0002, BR-XCT-005), without a network. */
class ChangeDownloadTest : DatabaseTest() {
    /** The server as a list of versioned rows; answers pages of [pageSize]. */
    private class FakeFeed(var pageSize: Int = 100) : ChangeFeedApi {
        val rows = mutableListOf<RemoteChange>()
        val gone = mutableListOf<RemoteTombstone>()
        val asked = mutableListOf<Long>()
        var reachable = true
        /** What happens when a page is asked for, before it is answered. */
        var onAsked: suspend (Long) -> Unit = { }

        override suspend fun changes(since: Long): ChangePage? {
            asked += since
            onAsked(since)
            if (!reachable) return null
            val versions = (rows.map { it.version } + gone.map { it.version }).filter { it > since }.sorted()
            val taken = versions.take(pageSize)
            val last = taken.lastOrNull() ?: since
            val left = (versions.size - taken.size).toLong()
            return ChangePage(rows.filter { it.version in taken }, gone.filter { it.version in taken }, last, left > 0, if (since == 0L) left else null)
        }

        fun row(table: String, version: Long, json: String) {
            rows += RemoteChange(table, version, Json.parseToJsonElement(json).jsonObject)
        }
    }

    private val feed = FakeFeed()
    private val api = FakeCommandApi()
    private val uploader by lazy { OutboxUploader(db, api, RecordingNotifier()) }
    private val downloader by lazy { ChangeDownloader(db, feed) }

    private fun accountRow(id: String, name: String, balance: Long, lastSequence: Long, version: Long) = feed.row(
        "account", version,
        """{"id":"$id","name":"$name","description":"$name","type":"cash","currency":"COP","color":"#2E7D32","initial_balance_minor":1000000,
            "balance_minor":$balance,"excluded_from_statistics":false,"min_alert_enabled":false,"min_alert_threshold_minor":null,
            "max_alert_enabled":false,"max_alert_threshold_minor":null,"credit_limit_minor":null,"interest_rate":null,"rate_type":null,
            "term_months":null,"last_sequence":$lastSequence,"version":$version}""",
    )

    private fun expenseRows(id: String, accountId: String, amount: Long, sequence: Long, balanceAfter: Long, version: Long, tags: String = "") {
        feed.row(
            "transaction", version,
            """{"id":"$id","type":"expense","amount_minor":$amount,"currency":"COP","account_id":"$accountId","source_account_id":null,
                "destination_account_id":null,"destination_amount_minor":null,"effective_rate":null,"category_id":"$restaurant","note":"Lunch",
                "counterparty_id":null,"payment_method":"cash","warranty_months":null,"warranty_product":null,"gross_amount_minor":null,
                "installments":1,"origin":"manual","recorded_at":"2026-03-10T15:01:00+00:00","recorded_zone":"America/Bogota",
                "local_rate":"1.0000000000","deleted":false,"version":$version,"tag_ids":[$tags]}""",
        )
        feed.row(
            "account_entry", version + 1,
            """{"account_id":"$accountId","sequence":$sequence,"transaction_id":"$id","delta_minor":${-amount},"balance_after_minor":$balanceAfter,
                "recorded_at":"2026-03-10T15:01:00+00:00","deleted":false,"version":${version + 1}}""",
        )
    }

    private fun expense(accountId: String, amount: Long): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = accountId, categoryId = restaurant, paymentMethod = PaymentMethod.CASH)))
    }

    /** So many counterparties, each a change of its own, after the first [from]. */
    private fun people(count: Int, from: Int = 0) = (from until from + count).forEach {
        feed.row("counterparty", it + 1L, """{"id":"cp-$it","first_name":"P$it","last_name":"X","linked_username":null,"version":${it + 1}}""")
    }

    private suspend fun arriving() = db.sync().get()?.arriving()

    @Test
    fun `AC-AUT-017-01 AC-AUT-017-02 the first download tells how much is here, and ends when it is here whole`() = runBlocking {
        people(10)
        feed.pageSize = 2
        val told = mutableListOf<Float?>()
        feed.onAsked = { told += arriving() }
        assertTrue(downloader.isFirst())
        assertTrue(downloader.download())
        // Each page is asked for while the one before is written: what is told follows what is stored.
        assertEquals(5, told.size)
        assertNull(told.first())
        assertEquals(told.drop(2).map { it!! }, told.drop(2).map { it!! }.sorted())
        assertEquals(10L to 10L, db.sync().get()!!.let { it.received to it.total })
        assertEquals(0.99f, arriving(), "the rates are still to come")
        assertTrue(downloader.isFirst())
        downloader.arrived()
        assertNull(arriving())
        assertFalse(downloader.isFirst())
    }

    @Test
    fun `AC-AUT-017-01 an account that is here before anything is known of its download is told as nothing, never as whole`() {
        assertEquals(0f, null.telling())
        assertEquals(0f, SyncStateEntity().telling())
        assertEquals(0.5f, SyncStateEntity(cursor = 5, total = 10, received = 5).telling())
        assertNull(SyncStateEntity(cursor = 5, total = 10, received = 10, complete = true).telling())
    }

    @Test
    fun `AC-AUT-017-03 later downloads tell nothing, however long they are`() = runBlocking {
        people(4)
        assertTrue(downloader.download())
        downloader.arrived()
        people(6, from = 4)
        feed.pageSize = 2
        feed.onAsked = { assertNull(arriving()) }
        assertTrue(downloader.download())
        assertNotNull(db.counterparties().counterparty("cp-9"))
        assertNull(arriving())
    }

    @Test
    fun `AC-AUT-017-04 AC-AUT-017-05 a download that stops goes on from where it was`() = runBlocking {
        people(10)
        feed.pageSize = 2
        feed.onAsked = { if (it == 4L) feed.reachable = false }
        assertFalse(downloader.download())
        assertEquals(0.4f, arriving())
        assertNotNull(db.counterparties().counterparty("cp-3"))
        // The app was closed: another downloader, on what the phone kept.
        feed.asked.clear()
        feed.reachable = true
        feed.onAsked = { }
        assertEquals(0.4f, arriving())
        assertTrue(ChangeDownloader(db, feed).download())
        assertEquals(listOf(4L, 6L, 8L), feed.asked)
        assertEquals(0.99f, arriving())
    }

    @Test
    fun `AC-AUT-017-02 more data recorded meanwhile is never told as more than all of it`() = runBlocking {
        people(4)
        feed.pageSize = 2
        feed.onAsked = { if (it == 2L) people(5, from = 4) }
        assertTrue(downloader.download())
        assertTrue(db.sync().get()!!.let { it.received > it.total })
        assertEquals(0.99f, arriving())
    }

    @Test
    fun `NFR-PERF-006 one download at a time, and the second one asks only for what is new`() = runBlocking {
        people(6)
        feed.pageSize = 2
        assertEquals(listOf(true, true), List(2) { async(Dispatchers.IO) { downloader.download() } }.awaitAll())
        assertEquals(listOf(0L, 2L, 4L, 6L), feed.asked)
    }

    @Test
    fun `AC-CPT-005-02 a counterparty arrives with its linked username only`() = runBlocking {
        feed.row("counterparty", 20, """{"id":"cp-ana","first_name":"Ana","last_name":"Pérez","linked_username":"ana.p","version":20}""")
        feed.row("counterparty", 21, """{"id":"cp-luis","first_name":"Luis","last_name":"Gómez","linked_username":null,"version":21}""")
        assertTrue(downloader.download())
        val ana = db.counterparties().counterparty("cp-ana")!!
        assertEquals(listOf("Ana", "Pérez", "ana.p"), listOf(ana.firstName, ana.lastName, ana.linkedUsername))
        assertNull(db.counterparties().counterparty("cp-luis")!!.linkedUsername)
        feed.gone += RemoteTombstone("counterparty", "cp-luis", 22)
        assertTrue(downloader.download())
        assertNull(db.counterparties().counterparty("cp-luis"))
    }

    @Test
    fun `FR-DBT-005 debts with persons arrive with their records and due-date history`() = runBlocking {
        feed.row("counterparty", 30, """{"id":"cp-luis","first_name":"Luis","last_name":"Gómez","linked_username":null,"version":30}""")
        feed.row(
            "debt", 31,
            """{"id":"debt-1","kind":"lent","source":"person","counterparty_id":"cp-luis","debt_account_id":null,"account_id":"acc-1","currency":"COP ",
              "principal_minor":10000000,"outstanding_minor":6000000,"due_date":"2026-04-30","status":"active","origin_transaction_id":"trx-1",
              "created_at":"2026-03-10T15:00:00Z","version":31}""",
        )
        feed.row(
            "debt_record", 32,
            """{"id":"rec-1","debt_id":"debt-1","action":"repay","account_id":"acc-1","amount_minor":4000000,"account_amount_minor":null,
              "transaction_id":"trx-2","created_at":"2026-03-11T15:00:00Z","version":32}""",
        )
        feed.row("debt_due_date_change", 33, """{"id":"due-1","debt_id":"debt-1","previous_due_date":"2026-03-31","new_due_date":"2026-04-30","version":33}""")
        // BR-DBT-011: a debt of bank borrowing, from older data, is not held on the device.
        feed.row(
            "debt", 34,
            """{"id":"debt-bank","kind":"borrowed","source":"bank_loan","counterparty_id":null,"debt_account_id":"acc-loan","account_id":"acc-1","currency":"COP",
              "principal_minor":1,"outstanding_minor":1,"due_date":"2026-04-30","status":"active","origin_transaction_id":null,"created_at":"2026-03-10T15:00:00Z","version":34}""",
        )
        assertTrue(downloader.download())
        val debt = db.debts().debt("debt-1")!!
        assertEquals(listOf<Any>("COP", 6_000_000L, "active"), listOf(debt.currency, debt.outstandingMinor, debt.status))
        assertEquals(listOf("rec-1"), db.debts().records("debt-1").map { it.id })
        assertEquals(listOf("2026-03-31"), db.debts().dueDateChanges("debt-1").map { it.previousDueDate })
        assertNull(db.debts().debt("debt-bank"))
        feed.gone += RemoteTombstone("debt", "debt-1", 35)
        assertTrue(downloader.download())
        assertNull(db.debts().debt("debt-1"))
        assertEquals(emptyList(), db.debts().records("debt-1"))
    }

    @Test
    fun `ADR-0002 a row the app cannot read is skipped and the download goes on`() = runBlocking {
        // A tag without a name, and a count that is not a number: as a newer server could send.
        feed.row("tag", 10, """{"id":"tag-broken","version":10}""")
        feed.row("account", 11, """{"id":"acc-broken","initial_balance_minor":"many","version":11}""")
        feed.row("category", 12, """{"id":"cat-rent","parent_id":null,"type":"expense","name":"Rent","default_key":null,"nature":"must","icon":"cat_home","visible":true,"version":12}""")
        assertTrue(downloader.download())
        assertEquals("Rent", db.ledger().category("cat-rent")!!.name)
        assertNull(db.ledger().account("acc-broken"))
        // The cursor moved past them: they are not asked for again.
        assertEquals(12L, db.sync().get()!!.cursor)
    }

    @Test
    fun `ADR-0002 a new device downloads what the user has, page by page`() = runBlocking {
        feed.pageSize = 2
        feed.row("category", 10, """{"id":"cat-rent","parent_id":null,"type":"expense","name":"Rent","default_key":null,"nature":"must","icon":"cat_home","visible":true,"version":10}""")
        feed.row("tag", 11, """{"id":"tag-trip","name":"Trip","color":"#2E7D32","version":11}""")
        accountRow("acc-1", "Wallet", 600_000, 1, 12)
        expenseRows("trx-1", "acc-1", 400_000, 1, 600_000, 13, tags = "\"tag-trip\"")
        feed.row("budget", 20, """{"id":"b-1","version":20}""")

        assertTrue(downloader.download())
        assertEquals("Rent", db.ledger().category("cat-rent")!!.name)
        val account = db.ledger().account("acc-1")!!
        assertEquals(600_000L, account.balanceMinor)
        assertEquals(SyncState.SYNCED, account.syncState)
        assertEquals(12L, account.version)
        val transaction = db.ledger().transaction("trx-1")!!
        assertEquals(400_000L, transaction.amountMinor)
        assertEquals("Lunch", transaction.note)
        assertEquals(listOf("tag-trip"), db.ledger().tagIds("trx-1"))
        assertEquals("trx-1", db.ledger().latestEntry("acc-1")!!.transactionId)
        // The cursor is kept, so the next time only what is new is asked for.
        assertEquals(20L, db.sync().get()!!.cursor)
        assertEquals(listOf(0L, 11L, 13L), feed.asked)
        feed.asked.clear()
        assertTrue(downloader.download())
        assertEquals(listOf(20L), feed.asked)
    }

    @Test
    fun `ADR-0024 a planned payment arrives with its recurrence, tags and occurrences`() = runBlocking {
        accountRow("acc-1", "Wallet", 600_000, 0, 1)
        feed.row(
            "planned_payment", 2,
            """{"id":"pp-1","type":"expense","name":"Rent","description":"Flat","category_id":"$restaurant","account_id":"acc-1",
                "amount_minor":10000,"currency":"USD","payment_method":"cash","counterparty_id":null,"frequency":"recurring",
                "payment_date":"2026-03-20","reminder":"one_day","rec_unit":"week","rec_every":2,"rec_weekdays":34,"rec_monthly_mode":null,
                "rec_month_day":null,"rec_ordinal":null,"rec_weekday":null,"rec_end":"after_count","rec_until":null,"rec_count":5,
                "installment_plan_id":null,"name_auto":false,"version":2,"tag_ids":["tag-trip"]}""",
        )
        feed.row(
            "occurrence", 3,
            """{"id":"oc-1","planned_payment_id":"pp-1","due_date":"2026-03-20","state":"confirmed","transaction_id":null,
                "principal_minor":null,"interest_minor":null,"effective_rate":"0.000250000000","reminder_sent":false,"version":3}""",
        )
        assertTrue(downloader.download())
        val payment = db.plans().payment("pp-1")!!
        assertEquals(listOf("Flat", "one_day", "week", "after_count"), listOf(payment.description, payment.reminder, payment.recUnit, payment.recEnd))
        assertEquals(listOf(2, 34, 5), listOf(payment.recEvery, payment.recWeekdays, payment.recCount))
        assertEquals(listOf("tag-trip"), db.plans().tagsOf("pp-1"))
        assertEquals("0.000250000000", db.plans().occurrence("oc-1")!!.effectiveRate)
    }

    @Test
    fun `ADR-0002 an unreachable server leaves the device as it was`() = runBlocking {
        val wallet = account("Wallet", balance = 1_000_000)
        feed.reachable = false
        assertFalse(downloader.download())
        assertEquals(1_000_000L, balance(wallet))
        assertEquals(0L, db.sync().get()?.cursor ?: 0L)
    }

    @Test
    fun `ADR-0002 a row with a change still waiting is not overwritten by a download`() = runBlocking {
        val wallet = account("Wallet", balance = 1_000_000)
        assertEquals(UploadOutcome.DONE, uploader.upload())
        val pending = expense(wallet, 100_000)
        // The server knows the account as it was before the expense, and a transaction from another device.
        accountRow(wallet, "Wallet", 1_000_000, 0, 30)
        accountRow("acc-2", "Savings", 500_000, 0, 31)
        assertTrue(downloader.download())
        // The balance keeps the expense the server has not seen yet.
        assertEquals(900_000L, balance(wallet))
        assertEquals(500_000L, balance("acc-2"))
        // The local expense is still there and numbered after what came.
        assertNotNull(db.ledger().transaction(pending))
        assertEquals(pending, db.ledger().latestEntry(wallet)!!.transactionId)
        assertTrue(db.ledger().account(wallet)!!.lastSequence >= 1)

        // While the account itself has a change waiting, the download leaves it alone.
        val other = account("Trip fund", balance = 2_000_000)
        accountRow(other, "Renamed elsewhere", 9, 0, 32)
        assertTrue(downloader.download())
        assertEquals("Trip fund", db.ledger().account(other)!!.name)
        assertEquals(2_000_000L, balance(other))
    }

    @Test
    fun `ADR-0002 an entry of another device takes its number and the waiting one moves after it`() = runBlocking {
        val wallet = account("Wallet", balance = 1_000_000)
        assertEquals(UploadOutcome.DONE, uploader.upload())
        val mine = expense(wallet, 100_000)
        expenseRows("trx-other", wallet, 400_000, 1, 600_000, 40)
        assertTrue(downloader.download())
        val entries = db.ledger().entriesOf("trx-other") + db.ledger().entriesOf(mine)
        assertEquals(listOf(1L, 2L), entries.map { it.sequence })
        assertEquals(mine, db.ledger().latestEntry(wallet)!!.transactionId)
    }

    @Test
    fun `ADR-0002 a row deleted on the server is removed from the device`() = runBlocking {
        accountRow("acc-1", "Wallet", 1_000_000, 0, 12)
        feed.row("tag", 13, """{"id":"tag-trip","name":"Trip","color":"#2E7D32","version":13}""")
        assertTrue(downloader.download())
        feed.gone += RemoteTombstone("account", "acc-1", 14)
        feed.gone += RemoteTombstone("tag", "tag-trip", 15)
        feed.gone += RemoteTombstone("budget", "b-1", 16)
        assertTrue(downloader.download())
        assertNull(db.ledger().account("acc-1"))
        assertEquals(0, db.ledger().tagsFound(listOf("tag-trip")))
        assertEquals(16L, db.sync().get()!!.cursor)
    }

    @Test
    fun `BR-XCT-005 discarding a rejected transaction undoes it and lets the queue continue`() = runBlocking {
        val wallet = account("Wallet", balance = 1_000_000)
        val rejected = expense(wallet, 300_000)
        val next = expense(wallet, 50_000)
        api.willAnswer(CommandResult.Accepted, CommandResult.Rejected("BR-TRX-005", "error.br_trx_005"))
        assertEquals(UploadOutcome.BLOCKED, uploader.upload())
        val stopped = outbox().first()
        assertEquals(OutboxState.FAILED, stopped.state)

        // DEC-286: the following one does not need it, so it stays and is uploaded.
        assertTrue(uploader.discard(stopped.position))
        assertEquals(listOf(next), outbox().map { it.entityId })
        assertEquals(UploadOutcome.DONE, uploader.upload())
        assertEquals(950_000L, balance(wallet))
        assertNull(db.ledger().transaction(rejected))
        assertTrue(db.ledger().entriesOf(rejected).isEmpty())
        assertTrue(db.sync().get()!!.resyncNeeded)
        assertTrue(outbox().isEmpty())
    }

    @Test
    fun `BR-XCT-005 only a stopped change can be discarded`() = runBlocking {
        val wallet = account("Wallet", balance = 1_000_000)
        val waiting = expense(wallet, 300_000)
        uploader.discard(outbox().last().position)
        assertNotNull(db.ledger().transaction(waiting))
        assertEquals(2, outbox().size)
        assertFalse(db.sync().get()?.resyncNeeded ?: false)
    }

    @Test
    fun `BR-XCT-005 after a discard the device returns to what the server has`() = runBlocking {
        // The account never reached the server: its creation was rejected and the user gives it up.
        val ghost = account("Ghost", balance = 1_000_000)
        api.willAnswer(CommandResult.Rejected("BR-ACC-001", "error.br_acc_001.duplicate"))
        assertEquals(UploadOutcome.BLOCKED, uploader.upload())
        // A download while something still waits does not reload.
        accountRow("acc-1", "Wallet", 600_000, 1, 12)
        expenseRows("trx-1", "acc-1", 400_000, 1, 600_000, 13)
        assertTrue(downloader.download())
        // With nothing behind it, the rejected creation is given up, and the device must reload.
        assertTrue(uploader.discard(outbox().first().position))
        assertNull(db.ledger().account(ghost))
        assertTrue(db.sync().get()!!.resyncNeeded)

        // Nothing waits now: everything is asked again from the start and only the server's rows remain.
        feed.asked.clear()
        assertTrue(downloader.download())
        assertEquals(0L, feed.asked.first())
        assertFalse(db.sync().get()!!.resyncNeeded)
        assertEquals(600_000L, balance("acc-1"))
        assertEquals("trx-1", db.ledger().latestEntry("acc-1")!!.transactionId)
        assertEquals(1, db.ledger().entryCount("acc-1"))
        assertEquals(13L + 1, db.sync().get()!!.cursor)
    }

    @Test
    fun `ADR-0002 the change feed is read as the server sends it`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """{"changes":[{"table":"tag","version":11,"row":{"id":"tag-trip","name":"Trip","color":"#2E7D32","version":11}}],
                    "tombstones":[{"table":"account","id":"acc-9","version":12}],"cursor":12,"more":true}""",
            ),
        )
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setBody("""{"changes":[],"tombstones":[{"table":"account","id":"acc-9","version":12}],"cursor":12,"more":true,"remaining":2400}"""))
        server.start()
        val http = HttpChangeFeedApi(ApiClient(OkHttpClient(), ApiEndpoint(server.url("/").toString().trimEnd('/')), { "token-1" }, clock))
        val page = http.changes(7)!!
        val request = server.takeRequest()
        assertEquals("/v1/changes?since=7&limit=1000", request.path)
        assertEquals("Bearer token-1", request.getHeader("Authorization"))
        assertEquals("tag", page.changes.single().table)
        assertEquals(RemoteTombstone("account", "acc-9", 12), page.tombstones.single())
        assertEquals(12L, page.cursor)
        assertTrue(page.more)
        assertNull(page.remaining)
        assertNull(http.changes(12))
        server.takeRequest()
        // From the start it also asks how many there are, to tell how much of them has come (AC-AUT-017-01).
        val first = http.changes(0)!!
        assertEquals("/v1/changes?since=0&limit=1000&count=true", server.takeRequest().path)
        assertEquals(1 to 2_400L, first.items to first.remaining)
        server.shutdown()
    }
}
