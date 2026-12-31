package com.yourfinanceapp.app.core

import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.core.sync.ChangeDownloader
import com.yourfinanceapp.app.core.sync.ChangeFeedApi
import com.yourfinanceapp.app.core.sync.ChangePage
import com.yourfinanceapp.app.core.sync.Download
import com.yourfinanceapp.app.core.sync.HttpChangeFeedApi
import com.yourfinanceapp.app.core.sync.RemoteChange
import com.yourfinanceapp.app.core.sync.RemoteTombstone
import com.yourfinanceapp.app.support.DatabaseTest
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

/** The change feed with every kind of deletion, rows without their public parts and answers that cannot be read (ADR-0002). */
class ChangeDownloadEdgesTest : DatabaseTest() {
    private class OnePageFeed : ChangeFeedApi {
        val rows = mutableListOf<RemoteChange>()
        val gone = mutableListOf<RemoteTombstone>()
        override suspend fun changes(since: Long): ChangePage {
            val all = (rows.map { it.version } + gone.map { it.version }).filter { it > since }
            return ChangePage(rows.filter { it.version > since }, gone.filter { it.version > since }, all.maxOrNull() ?: since, false)
        }
        fun row(table: String, version: Long, json: String) {
            rows += RemoteChange(table, version, Json.parseToJsonElement(json).jsonObject)
        }
    }

    private val feed = OnePageFeed()
    private val downloader by lazy { ChangeDownloader(db, feed) }

    private fun person(id: String) = """{"id":"$id","username":"$id.u","first_name":"F$id","last_name":"L$id","profile_icon":"avatar_fox","profile_photo_version":2}"""

    @Test
    fun `ADR-0030 social and sharing rows arrive with public parts, are skipped without them, and leave when deleted`() = runBlocking {
        feed.row("friendship", 1, """{"id":"fr-1","created_at":"2026-03-10T15:00:00Z","other":${person("u2")}}""")
        feed.row("friendship", 2, """{"id":"fr-2","created_at":"2026-03-10T15:00:00Z","other":null}""")
        feed.row("friend_request", 3, """{"id":"rq-1","sender_id":"u3","state":"pending","created_at":"2026-03-10T15:00:00Z","other":${person("u3")}}""")
        feed.row("friend_request", 4, """{"id":"rq-2","sender_id":"me","state":"pending","created_at":"2026-03-10T15:00:00Z","other":${person("u4")}}""")
        feed.row("friend_request", 5, """{"id":"rq-3","sender_id":"me","state":"pending","created_at":"2026-03-10T15:00:00Z"}""")
        feed.row("user_block", 6, """{"id":"bl-1","other":${person("u5")}}""")
        feed.row("user_block", 7, """{"id":"bl-2"}""")
        feed.row("membership", 8, """{"id":"m-1","kind":"list","thing_id":"l-1","user_id":"u2","role":"member","joined_at":"2026-03-10T15:00:00Z","member":${person("u2")}}""")
        feed.row("membership", 9, """{"id":"m-2","kind":"group","thing_id":"g-1","user_id":"u2","role":"member","joined_at":"2026-03-10T15:00:00Z","member":${person("u2")}}""")
        feed.row("membership", 10, """{"id":"m-3","kind":"list","thing_id":"l-1","user_id":"u9","role":"member","joined_at":"2026-03-10T15:00:00Z","member":null}""")
        feed.row(
            "invitation", 11,
            """{"id":"in-1","kind":"list","thing_id":"l-1","thing_name":"Market","inviter_id":"me","invitee_id":"u3","state":"pending",
               "created_at":"2026-03-10T15:00:00Z","other":${person("u3")}}""",
        )
        feed.row(
            "invitation", 12,
            """{"id":"in-2","kind":"group","thing_id":"g-1","thing_name":null,"inviter_id":"u4","invitee_id":"me","state":"pending",
               "created_at":"2026-03-10T15:00:00Z","other":${person("u4")}}""",
        )
        feed.row("invitation", 13, """{"id":"in-3","kind":"list","thing_id":"l-1","inviter_id":"me","invitee_id":"u7","state":"pending","created_at":"2026-03-10T15:00:00Z"}""")
        assertTrue(downloader.download())

        assertEquals(listOf("u2"), db.social().friends().map { it.userId })
        assertTrue(db.social().request("rq-1")!!.incoming)
        assertFalse(db.social().request("rq-2")!!.incoming)
        assertNull(db.social().request("rq-3"))
        assertEquals(listOf("u5"), db.social().blocked().map { it.userId })
        assertEquals(listOf("m-1"), db.sharing().members("list", "l-1").map { it.id })
        assertEquals(2, db.sharing().members("list", "l-1").single().photoVersion)
        assertFalse(db.sharing().invitation("in-1")!!.incoming)
        assertTrue(db.sharing().invitation("in-2")!!.incoming)
        assertNull(db.sharing().invitation("in-3"))

        feed.gone += RemoteTombstone("friendship", "fr-1", 20)
        feed.gone += RemoteTombstone("friend_request", "rq-1", 21)
        feed.gone += RemoteTombstone("user_block", "bl-1", 22)
        feed.gone += RemoteTombstone("invitation", "in-2", 23)
        feed.gone += RemoteTombstone("membership", "m-2", 24)
        // Leaving a list takes its members and the invitations the user sent; a group the same.
        feed.gone += RemoteTombstone("shopping_list", "l-1", 25)
        feed.gone += RemoteTombstone("grp", "g-1", 26)
        assertTrue(downloader.download())
        assertTrue(db.social().friends().isEmpty())
        assertNull(db.social().request("rq-1"))
        assertNotNull(db.social().request("rq-2"))
        assertTrue(db.social().blocked().isEmpty())
        assertTrue(db.sharing().members("list", "l-1").isEmpty())
        assertTrue(db.sharing().members("group", "g-1").isEmpty())
        assertNull(db.sharing().invitation("in-1"))
        assertNull(db.sharing().invitation("in-2"))
    }

    @Test
    fun `FR-DBT-005 records and due-date changes deleted on the server leave the device`() = runBlocking {
        feed.row("counterparty", 1, """{"id":"cp-1","first_name":"Ana","last_name":"Pérez","linked_username":null,"version":1}""")
        feed.row(
            "debt", 2,
            """{"id":"d-1","kind":"lent","source":"person","counterparty_id":"cp-1","account_id":"acc-1","currency":"COP","principal_minor":1000,
              "outstanding_minor":600,"due_date":"2026-04-30","status":"active","origin_transaction_id":null,"created_at":"2026-03-10T15:00:00Z"}""",
        )
        feed.row(
            "debt_record", 3,
            """{"id":"r-1","debt_id":"d-1","action":"repay","account_id":"acc-1","amount_minor":400,"account_amount_minor":400,
              "transaction_id":"t-2","created_at":"2026-03-11T15:00:00Z"}""",
        )
        feed.row("debt_due_date_change", 4, """{"id":"c-1","debt_id":"d-1","previous_due_date":"2026-03-31","new_due_date":"2026-04-30"}""")
        assertTrue(downloader.download())
        assertEquals(1, db.debts().records("d-1").size)
        assertEquals(1, db.debts().dueDateChanges("d-1").size)
        feed.gone += RemoteTombstone("debt_record", "r-1", 5)
        feed.gone += RemoteTombstone("debt_due_date_change", "c-1", 6)
        assertTrue(downloader.download())
        assertTrue(db.debts().records("d-1").isEmpty())
        assertTrue(db.debts().dueDateChanges("d-1").isEmpty())
        assertNotNull(db.debts().debt("d-1"))
        feed.gone += RemoteTombstone("debt", "d-1", 7)
        assertTrue(downloader.download())
        assertNull(db.debts().debt("d-1"))
    }

    @Test
    fun `BR-NOT-004 a notification read on the device stays read when the server still says unread`() = runBlocking {
        val unread = """{"id":"n-1","type":"budget_exceeded","title":"T","body":"B","target_type":null,"target_id":null,"read":false,"created_at":"2026-03-10T15:00:00Z"}"""
        feed.row("notification", 1, unread)
        assertTrue(downloader.download())
        assertFalse(db.notifications().notification("n-1")!!.read)
        db.notifications().markRead("n-1")
        feed.row("notification", 2, unread)
        assertTrue(downloader.download())
        assertTrue(db.notifications().notification("n-1")!!.read)
        feed.gone += RemoteTombstone("notification", "n-1", 3)
        assertTrue(downloader.download())
        assertNull(db.notifications().notification("n-1"))
    }

    @Test
    fun `ADR-0002 a row with a date or a number the app cannot read is skipped`() = runBlocking {
        feed.row("counterparty", 1, """{"id":"cp-1","first_name":"Ana","last_name":"Pérez","linked_username":null}""")
        feed.row(
            "debt", 2,
            """{"id":"d-bad","kind":"lent","counterparty_id":"cp-1","account_id":"acc-1","currency":"COP","principal_minor":1000,
              "outstanding_minor":600,"due_date":"2026-04-30","status":"active","created_at":"yesterday"}""",
        )
        feed.row("tag", 3, """{"id":"t-1","name":"Trip","color":"#2E7D32"}""")
        assertTrue(downloader.download())
        assertNull(db.debts().debt("d-bad"))
        assertEquals(1, db.ledger().tagsFound(listOf("t-1")))
    }

    @Test
    fun `ADR-0002 a feed answer that is not a page, or a refusal, counts as an unreachable server`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"changes":[]}"""))
        server.enqueue(MockResponse().setBody("not json"))
        server.enqueue(MockResponse().setResponseCode(503))
        server.start()
        val http = HttpChangeFeedApi(ApiClient(OkHttpClient(), ApiEndpoint(server.url("/").toString().trimEnd('/')), { "token-1" }, clock))
        assertNull(http.changes(0))
        assertNull(http.changes(0))
        assertNull(http.changes(0))
        server.shutdown()
    }

    @Test
    fun `BR-AUT-006 without a session, a verified email or a finished profile there is nobody to bring data for`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"email_not_verified"}"""))
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"profile_required"}"""))
        server.enqueue(MockResponse().setResponseCode(403).setBody("<html>Sign in to this Wi-Fi</html>"))
        server.start()
        val endpoint = ApiEndpoint(server.url("/").toString().trimEnd('/'))
        val waiting = ChangeDownloader(db, HttpChangeFeedApi(ApiClient(OkHttpClient(), endpoint, { "token-1" }, clock)))
        assertEquals(Download.NOBODY, waiting.bring())
        assertEquals(Download.NOBODY, waiting.bring())
        // A refusal of something in between passes: it is tried again.
        assertEquals(Download.LATER, waiting.bring())
        // Without a session nothing is asked.
        assertEquals(Download.NOBODY, ChangeDownloader(db, HttpChangeFeedApi(ApiClient(OkHttpClient(), endpoint, { null }, clock))).bring())
        assertEquals(3, server.requestCount)
        assertTrue(waiting.isFirst())
        server.shutdown()
    }

    private fun account(id: String, version: Long) = feed.row(
        "account", version,
        """{"id":"$id","user_id":"u-luis","name":"$id","description":null,"type":"savings","currency":"COP","color":"#2E7D32","initial_balance_minor":0,"balance_minor":0,"last_sequence":1}""",
    )

    private fun movement(id: String, version: Long, json: String) = feed.row(
        "transaction", version,
        """{"id":"$id","amount_minor":1000,"currency":"COP","payment_method":"bank_transfer","origin":"manual","recorded_at":"2026-03-10T15:01:00+00:00",
            "recorded_zone":"America/Bogota","deleted":false,"tag_ids":[],$json}""",
    )

    private fun entry(transaction: String, account: String, delta: Long, version: Long) = feed.row(
        "account_entry", version,
        """{"account_id":"$account","sequence":1,"transaction_id":"$transaction","delta_minor":$delta,"balance_after_minor":0,"recorded_at":"2026-03-10T15:01:00+00:00","deleted":false}""",
    )

    @Test
    fun `DEC-190 the operating costs of an income arrive in order, are replaced when it is corrected and leave with it`() = runBlocking {
        fun income(version: Long, costs: String) = movement("t-1", version, """"type":"income","account_id":"acc-1","category_id":"cat-1","gross_amount_minor":1500,"operating_costs":$costs""")
        suspend fun costs() = db.ledger().operatingCosts("t-1").map { Triple(it.position, it.concept, it.amountMinor) }
        income(1, """[{"concept":"Fuel","amount_minor":300},{"concept":"Tolls","amount_minor":200}]""")
        assertTrue(downloader.download())
        assertEquals(listOf(Triple(1, "Fuel", 300L), Triple(2, "Tolls", 200L)), costs())
        feed.rows.clear()
        // One the app cannot read is left out, and the rest arrives.
        income(2, """["Parking",{"concept":"Food"},{"amount_minor":5},{"concept":"Tolls","amount_minor":500}]""")
        assertTrue(downloader.download())
        assertEquals(listOf("Tolls" to 500L), costs().map { it.second to it.third })
        feed.gone += RemoteTombstone("transaction", "t-1", 3)
        assertTrue(downloader.download())
        assertNull(db.ledger().transaction("t-1"))
        assertEquals(emptyList(), costs())
    }

    @Test
    fun `BR-ACC-025 leaving a joint account takes what the others recorded in it, but not what also touches another they still share`() = runBlocking {
        account("house", 1); account("trip", 2)
        movement("t-both", 3, """"type":"transfer","source_account_id":"house","destination_account_id":"trip","destination_amount_minor":1000,"user_id":"u-luis","access":"joint","author_name":"Luis"""")
        movement("t-house", 4, """"type":"income","account_id":"house","category_id":"cat-1","user_id":"u-luis","access":"joint","author_name":"Luis","operating_costs":[{"concept":"Fuel","amount_minor":300}]""")
        entry("t-both", "house", -1000, 5); entry("t-both", "trip", 1000, 6); entry("t-house", "house", 1000, 7)
        assertTrue(downloader.download())
        assertNotNull(db.ledger().transaction("t-house"))
        feed.gone += RemoteTombstone("account", "house", 8)
        assertTrue(downloader.download())
        assertNull(db.ledger().transaction("t-house"))
        assertEquals(emptyList(), db.ledger().operatingCosts("t-house"))
        assertNotNull(db.ledger().transaction("t-both"))
        feed.gone += RemoteTombstone("account", "trip", 9)
        assertTrue(downloader.download())
        assertNull(db.ledger().transaction("t-both"))
    }

    @Test
    fun `ADR-0002 a card and a category deleted on another device leave this one`() = runBlocking {
        feed.row("category", 1, """{"id":"cat-pets","type":"expense","name":"Pets","icon":"cat_other_box","visible":true}""")
        feed.row("card", 2, """{"id":"card-1","kind":"debit","name":"Visa","account_id":"acc-1","created_at":"2026-03-10T15:00:00Z"}""")
        assertTrue(downloader.download())
        assertNotNull(db.ledger().category("cat-pets")); assertNotNull(db.cards().card("card-1"))
        feed.gone += RemoteTombstone("category", "cat-pets", 3)
        feed.gone += RemoteTombstone("card", "card-1", 4)
        assertTrue(downloader.download())
        assertNull(db.ledger().category("cat-pets")); assertNull(db.cards().card("card-1"))
    }
}
