package com.yourfinanceapp.app.accounts

import com.yourfinanceapp.app.accounts.data.HttpJointAccountApi
import com.yourfinanceapp.app.accounts.data.JointAccountApi
import com.yourfinanceapp.app.accounts.data.MemberAlerts
import com.yourfinanceapp.app.accounts.domain.JointAccountUseCases
import com.yourfinanceapp.app.core.db.OutboxState
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.HttpCommandApi
import com.yourfinanceapp.app.core.sync.OnlineCommands
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Joint accounts on the device (FR-ACC-016 to FR-ACC-021, ADR-0027): never written here first. */
class JointAccountsTest : SharedThingsTest() {
    private val alertCalls = mutableListOf<Pair<String, MemberAlerts>>()
    private var alertAnswer: SocialAnswer<Unit> = SocialAnswer.Done(Unit)
    private val alertsApi = JointAccountApi { accountId, alerts ->
        alertCalls += accountId to alerts
        alertAnswer
    }
    private val joint by lazy {
        JointAccountUseCases(db, online, alertsApi, { isOnline }) {
            refreshes++
            downloader.download()
        }
    }

    private fun refused(answer: SocialAnswer<*>): String = assertIs<SocialAnswer.Refused>(answer, answer.toString()).let { "${it.ruleId} ${it.reason}" }

    private fun rule(answer: SocialAnswer<*>): String = assertIs<SocialAnswer.Refused>(answer, answer.toString()).ruleId

    /** My account "House", joint with Luis, and my own "Wallet". */
    private fun house(balance: Long = 0): Pair<String, String> {
        me()
        val house = account("House", balance = balance)
        val wallet = account("Wallet", balance = 30_000_000)
        runBlocking { db.outbox().deleteAll() }
        member("account", house, "me", "owner")
        member("account", house, "u-luis")
        return house to wallet
    }

    private fun transfer(from: String, to: String, amount: Long, id: String = "t-1") =
        TransactionInput(id = id, type = TransactionType.TRANSFER, amountMinor = amount, sourceAccountId = from, destinationAccountId = to, paymentMethod = PaymentMethod.BANK_TRANSFER)

    private fun expense(account: String, amount: Long, id: String = "t-2") =
        TransactionInput(id = id, type = TransactionType.EXPENSE, amountMinor = amount, accountId = account, categoryId = groceries, paymentMethod = PaymentMethod.CASH)

    /** A transaction of the joint account as the feed brings it. */
    private fun fed(id: String, house: String, recorder: String, author: String?, type: String = "expense", amount: Long = 1_000, access: Boolean = true, note: String = "Gas") = feed.row(
        "transaction",
        """{"id":"$id","user_id":"$recorder","author_id":${author?.let { "\"$it\"" }},"type":"$type","amount_minor":$amount,"currency":"COP",
           "account_id":${if (type == "transfer") "null" else "\"$house\""},"source_account_id":null,"destination_account_id":${if (type == "transfer") "\"$house\"" else "null"},
           "destination_amount_minor":null,"category_id":null,"note":"$note","payment_method":"cash","group_id":null,"origin":"manual",
           "recorded_at":"2026-03-09T10:00:00Z","recorded_zone":"America/Bogota","deleted":false${if (access) ""","access":"joint"""" else ""}}""",
    )

    @Test
    fun `AC-ACC-017-01 a transfer into a joint account is sent to the server and stored only when it comes back`() = runBlocking {
        val (house, wallet) = house()
        assertTrue(joint.isJoint(house))
        assertEquals(SocialAnswer.Done("t-1"), joint.write(house) { transactions.record(transfer(wallet, house, 10_000_000)) })
        assertEquals(listOf("/v1/joint-accounts/$house/transactions" to "RecordTransaction"), api.sent.map { it.first to it.second.type })
        // Nothing was written or queued on the device: the download brings it.
        assertEquals(0, balance(house))
        assertEquals(30_000_000, balance(wallet))
        assertNull(db.ledger().transaction("t-1"))
        assertTrue(outbox().isEmpty())
        assertEquals(1, refreshes)
    }

    @Test
    fun `AC-ACC-017-02 offline nothing is recorded or queued and the balance stays`() = runBlocking {
        val (house, wallet) = house(5_000)
        isOnline = false
        assertEquals(SocialAnswer.Offline, joint.write(house) { transactions.record(transfer(wallet, house, 10_000_000)) })
        assertTrue(api.sent.isEmpty())
        assertTrue(outbox().isEmpty())
        assertEquals(5_000, balance(house))
        assertEquals(0, refreshes)
    }

    @Test
    fun `AC-ACC-017-05 a joint account is never written through the outbox`() = runBlocking {
        val (house, wallet) = house(5_000)
        assertEquals("BR-ACC-020", rule(transactions.record(transfer(wallet, house, 100))))
        assertEquals("BR-ACC-020", rule(transactions.record(expense(house, 100))))
        fed("t-mine", house, "me", "me", access = false)
        download()
        assertEquals("BR-ACC-020", rule(transactions.reclassify("t-mine", "Rent", null, emptyList())))
        assertEquals("BR-ACC-020", rule(transactions.delete("t-mine")))
        assertTrue(outbox().isEmpty())
        assertEquals(5_000, balance(house))
        // The same change, online: its note travels to the joint endpoint.
        assertEquals(SocialAnswer.Done("t-mine"), joint.write(house) { transactions.reclassify("t-mine", "Rent", groceries, emptyList()) })
        assertEquals("ReclassifyTransaction", api.types().single())
        assertEquals("Gas", db.ledger().transaction("t-mine")!!.note)
    }

    @Test
    fun `AC-ACC-017-07 what the device's rules refuse is not sent`() = runBlocking {
        val (house, _) = house(1_000)
        assertEquals("BR-ACC-004", rule(joint.write(house) { transactions.record(expense(house, 5_000)) }))
        assertTrue(api.sent.isEmpty())
        assertEquals(0, refreshes)
    }

    @Test
    fun `AC-ACC-018-01 only the author changes a transaction of a joint account`() = runBlocking {
        val (house, _) = house(10_000)
        fed("t-luis", house, "u-luis", "u-luis")
        fed("t-gone", house, "me", null, access = false)
        download()
        val stored = db.ledger().transaction("t-luis")!!
        assertEquals("u-luis" to true, stored.recordedBy to stored.authorKnown)
        assertEquals(false, db.ledger().transaction("t-gone")!!.authorKnown)
        assertEquals("BR-ACC-021", rule(joint.write(house) { transactions.delete("t-luis") }))
        assertEquals("BR-ACC-021", rule(joint.write(house) { transactions.reclassify("t-luis", "mine", null, emptyList()) }))
        // BR-ACC-024: nobody changes a deleted member's transaction.
        assertEquals("BR-ACC-021", rule(joint.write(house) { transactions.delete("t-gone") }))
        assertTrue(api.sent.isEmpty())
    }

    @Test
    fun `AC-ACC-019-01 a joint account of someone else is among the user's accounts`() = runBlocking {
        me()
        feed.row(
            "account",
            """{"id":"a-house","user_id":"u-luis","name":"House","description":null,"type":"savings","currency":"COP","color":"#2E7D32","initial_balance_minor":0,"balance_minor":40000000,
               "excluded_from_statistics":false,"min_alert_enabled":false,"max_alert_enabled":false,"last_sequence":3,"access":"joint"}""",
        )
        fed("t-luis", "a-house", "u-luis", "u-luis", type = "transfer", amount = 2_000)
        feed.row("conversation", """{"id":"cv-1","kind":"membership","thing_kind":"account","thing_id":"a-house"}""")
        feed.row("chat_message", """{"id":"cm-1","conversation_id":"cv-1","author_id":"u-luis","author_name":"Luis G","kind":"event","body":null,"event":"spent","amount_minor":1200,"currency":"COP ","received_at":"2026-03-09T10:00:00Z"}""")
        feed.row("chat_message", """{"id":"cm-2","conversation_id":"cv-1","author_id":null,"author_name":null,"kind":"event","body":null,"event":"left","amount_minor":null,"currency":null,"received_at":"2026-03-09T11:00:00Z"}""")
        // What the withdrawn chats left on the server is not kept (DEC-217).
        feed.row("conversation", """{"id":"cv-2","kind":"direct","thing_kind":null,"thing_id":null}""")
        feed.row("chat_message", """{"id":"cm-3","conversation_id":"cv-2","author_id":"u-luis","author_name":"Luis G","kind":"text","body":"Hi","event":null,"amount_minor":null,"currency":null,"received_at":"2026-03-09T11:00:00Z"}""")
        feed.row("account_member_setting", """{"account_id":"a-house","user_id":"me","min_alert_enabled":true,"min_alert_threshold_minor":100000,"max_alert_enabled":false,"max_alert_threshold_minor":null}""")
        download()
        member("account", "a-house", "u-luis", "owner")
        member("account", "a-house", "me")
        val house = db.ledger().account("a-house")!!
        assertEquals("u-luis" to 40_000_000L, house.ownerId to house.balanceMinor)
        // AC-SHR-007-01: the newest first.
        assertEquals(listOf("left" to null, "spent" to "COP"), joint.observeActivity("account", "a-house").first().map { it.event to it.currency })
        assertEquals(100_000, joint.observeAlerts("a-house").first()!!.minAlertThresholdMinor)
        assertEquals("cv-1", db.activity().conversationOf("account", "a-house")!!.id)
        // The user leaves: the account, what the others recorded, its activity and its members go.
        feed.gone("account", "a-house")
        download()
        assertNull(db.ledger().account("a-house"))
        assertNull(db.ledger().transaction("t-luis"))
        assertTrue(joint.observeActivity("account", "a-house").first().isEmpty())
        assertNull(joint.observeAlerts("a-house").first())
        assertTrue(db.sharing().members("account", "a-house").isEmpty())
    }

    @Test
    fun `AC-SHR-005-01 each member's contribution is transfers in minus the outflows they recorded`() = runBlocking {
        val (house, _) = house()
        fed("t-1", house, "me", "me", type = "transfer", amount = 80_000, access = false)
        fed("t-2", house, "u-luis", "u-luis", type = "transfer", amount = 50_000)
        fed("t-3", house, "u-luis", "u-luis", amount = 20_000)
        fed("t-4", house, "me", null, amount = 5_000, access = false)
        // Money that came in before the account was shared, as an income, adds nothing to anyone's contribution.
        fed("t-6", house, "me", "me", type = "income", amount = 9_000, access = false)
        feed.row(
            "transaction",
            """{"id":"t-5","user_id":"u-luis","author_id":"u-luis","type":"transfer","amount_minor":10,"currency":"USD","account_id":null,"source_account_id":null,
               "destination_account_id":"$house","destination_amount_minor":40000,"category_id":null,"note":null,"payment_method":"bank_transfer","group_id":null,"origin":"manual",
               "recorded_at":"2026-03-09T12:00:00Z","recorded_zone":"UTC","deleted":false,"access":"joint"}""",
        )
        download()
        val all = joint.contributions(house, 0, Long.MAX_VALUE)
        assertEquals(mapOf("me" to 80_000L, "u-luis" to 70_000L, null to -5_000L), all)
        assertEquals(emptyMap(), joint.contributions(house, 0, 1))
    }

    @Test
    fun `BR-XCT-005 changes still waiting go first, and a stopped one holds the online write`() = runBlocking {
        val (house, wallet) = house()
        val other = account("Other")
        later()
        ok(transactions.record(transfer(wallet, other, 100, "t-own")))
        // The queue is uploaded first, in its order; then the joint write.
        assertEquals(SocialAnswer.Done("t-1"), joint.write(house) { transactions.record(transfer(wallet, house, 1_000)) })
        assertEquals(listOf(OnlineCommands.COMMANDS, OnlineCommands.COMMANDS, OnlineCommands.jointAccount(house)), api.sent.map { it.first })
        // A command the server refused stops the queue: nothing online until the user settles it.
        later()
        ok(transactions.record(transfer(wallet, other, 100, "t-bad")))
        api.willAnswer(CommandResult.Rejected("BR-ACC-004", null))
        assertEquals("BR-XCT-005 pending", refused(joint.write(house) { transactions.record(transfer(wallet, house, 1_000)) }))
        assertEquals(OutboxState.FAILED, outbox().single().state)
    }

    @Test
    fun `BR-ACC-020 the server's refusal or silence is passed on and the device downloads again`() = runBlocking {
        val (house, wallet) = house()
        api.willAnswer(CommandResult.Rejected("BR-XCT-007", "error.br_xct_007"))
        assertEquals("BR-XCT-007 ", refused(joint.write(house) { transactions.record(transfer(wallet, house, 1_000)) }))
        api.willAnswer(CommandResult.Rejected("BR-ACC-019", "error.br_acc_019.income"))
        assertEquals("BR-ACC-019 income", refused(joint.write(house) { transactions.record(transfer(wallet, house, 1_000)) }))
        api.willAnswer(CommandResult.TechnicalFailure("signed_out"))
        assertEquals(SocialAnswer.NoConnection, joint.write(house) { transactions.record(transfer(wallet, house, 1_000)) })
        assertEquals(3, refreshes)
        // The download failing afterwards changes nothing of the answer.
        feed.reachable = false
        assertEquals(SocialAnswer.Done("t-1"), joint.write(house) { transactions.record(transfer(wallet, house, 1_000)) })
        // A broken device database is a missing answer, never a crash.
        db.close()
        assertEquals(SocialAnswer.NoConnection, joint.write(house) { RuleResult.ok("x") })
        assertEquals(SocialAnswer.NoConnection, online.send("CreateGroup", "g", buildJsonObject { put("id", "g") }))
    }

    @Test
    fun `AC-ACC-020-01 each member sets their own alerts, online`() = runBlocking {
        val (house, _) = house()
        val alerts = MemberAlerts(minEnabled = true, minThresholdMinor = 10_000_000, maxEnabled = false, maxThresholdMinor = null)
        assertEquals(SocialAnswer.Done(Unit), joint.setAlerts(house, alerts))
        assertEquals(listOf(house to alerts), alertCalls)
        assertEquals(1, refreshes)
        assertEquals("BR-ACC-006 threshold", refused(joint.setAlerts(house, alerts.copy(minThresholdMinor = -1))))
        assertEquals("BR-ACC-007 threshold", refused(joint.setAlerts(house, alerts.copy(maxEnabled = true))))
        isOnline = false
        assertEquals(SocialAnswer.Offline, joint.setAlerts(house, alerts))
        isOnline = true
        alertAnswer = SocialAnswer.Refused("BR-SHR-001", "owner")
        assertEquals("BR-SHR-001 owner", refused(joint.setAlerts(house, alerts.copy(minEnabled = false, maxEnabled = true, maxThresholdMinor = 5))))
        assertEquals(2, alertCalls.size)
        assertEquals(1, refreshes)
    }

    @Test
    fun `FR-ACC-020 the alerts and the joint writes travel to their own addresses`() = runBlocking {
        val server = MockWebServer()
        val client = ApiClient(OkHttpClient(), ApiEndpoint(server.url("/").toString().trimEnd('/')), { "token-1" }, clock)
        val http = HttpJointAccountApi(client)
        val alerts = MemberAlerts(true, 100, false, null)
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(MockResponse().setResponseCode(422).setBody("""{"ruleId":"BR-ACC-006","messageKey":"error.br_acc_006.threshold"}"""))
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(MockResponse().setResponseCode(422).setBody("not json"))
        server.enqueue(MockResponse().setResponseCode(422).setBody("""{"ruleId":null}"""))
        assertEquals(SocialAnswer.Done(Unit), http.setAlerts("a-1", alerts))
        val sent = server.takeRequest()
        assertEquals("PUT /v1/joint-accounts/a-1/alerts", "${sent.method} ${sent.path}")
        assertEquals("""{"minAlertEnabled":true,"minAlertThresholdMinor":100,"maxAlertEnabled":false,"maxAlertThresholdMinor":null}""", sent.body.readUtf8())
        assertEquals(SocialAnswer.Refused("BR-ACC-006", "threshold"), http.setAlerts("a-1", alerts))
        assertEquals(SocialAnswer.Refused("BR-XCT-008", "not_found"), http.setAlerts("a-1", alerts))
        assertEquals(SocialAnswer.NoConnection, http.setAlerts("a-1", alerts))
        assertEquals(SocialAnswer.NoConnection, http.setAlerts("a-1", alerts))
        assertEquals(SocialAnswer.Refused("BR-XCT-008", "not_found"), http.setAlerts("a-1", alerts))
        // A joint write is the same command at the account's address.
        repeat(5) { server.takeRequest() }
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"outcome":"accepted"}"""))
        val (house, wallet) = house()
        val commands = OnlineCommands(db, HttpCommandApi(client), uploader, clock, { true }) { }
        assertEquals(SocialAnswer.Done("t-1"), commands.sendChange(OnlineCommands.jointAccount(house)) { transactions.record(transfer(wallet, house, 1_000)) })
        assertEquals("/v1/joint-accounts/$house/transactions", server.takeRequest().path)
        server.shutdown()
    }
}
