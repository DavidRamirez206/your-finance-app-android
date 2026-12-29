package com.yourfinanceapp.app.core

import com.yourfinanceapp.app.core.db.OutboxEntity
import com.yourfinanceapp.app.core.net.ApiAnswer
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.HttpCommandApi
import com.yourfinanceapp.app.counterparties.data.HttpCounterpartyApi
import com.yourfinanceapp.app.counterparties.data.LinkAnswer
import com.yourfinanceapp.app.currencies.data.HttpCurrencyApi
import com.yourfinanceapp.app.notifications.data.CallOutcome
import com.yourfinanceapp.app.notifications.data.HttpNotificationApi
import com.yourfinanceapp.app.sharing.data.HttpSharingApi
import com.yourfinanceapp.app.social.data.HttpSocialApi
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.support.DatabaseTest
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What each HTTP adapter sends and how it reads every kind of answer (BR-XCT-009, ADR-0002). */
class HttpAdaptersTest : DatabaseTest() {
    private val server = MockWebServer()
    private var token: String? = "token-1"
    private val api by lazy { ApiClient(OkHttpClient(), ApiEndpoint(server.url("/").toString().trimEnd('/')), { token }, clock) }

    @After
    fun stop() = runCatching { server.shutdown() }.let { }

    private fun answer(code: Int, body: String = "") = server.enqueue(MockResponse().setResponseCode(code).setBody(body))

    private fun request() = server.takeRequest().let { "${it.method} ${it.path} ${it.body.readUtf8()}" }

    @Test
    fun `FR-NOT-003 preferences and the device registration`() = runBlocking {
        val http = HttpNotificationApi(api)
        answer(200, """[{"type":"budgets","enabled":true},{"type":"planned_payments","enabled":false,"reminderTime":"09:00:00"},{"type":"debts","enabled":true,"reminderTime":null}]""")
        answer(500)
        answer(200, "not json")
        answer(204); answer(200); answer(500)
        val shown = http.preferences()!!
        assertEquals(listOf("budgets" to null, "planned_payments" to "09:00", "debts" to null), shown.map { it.type to it.reminderTime })
        assertEquals(listOf(0, 1, 2), shown.map { it.position })
        assertNull(http.preferences())
        assertNull(http.preferences())
        assertEquals(CallOutcome.DONE, http.registerDevice("i-1", "t-1", "America/Bogota"))
        assertEquals(CallOutcome.DONE, http.registerDevice("i-1", null, "America/Bogota"))
        assertEquals(CallOutcome.FAILED, http.registerDevice("i-1", "t-1", "America/Bogota"))
        token = null
        assertEquals(CallOutcome.SIGNED_OUT, http.registerDevice("i-1", "t-1", "America/Bogota"))
    }

    @Test
    fun `FR-CUR-002 the currencies of the user with their rates`() = runBlocking {
        val http = HttpCurrencyApi(api)
        answer(200, """{"localCurrency":"COP","userCurrencies":["COP","USD"],"currencies":[{"code":"COP","symbol":"$","nameEn":"Peso","nameEs":"Peso","hasRates":"true"},{"code":"EUR","symbol":"€","nameEn":"Euro","nameEs":"Euro","hasRates":"true"}],"rates":[{"date":"2026-03-10","currency":"COP","unitsPerUsd":"4000","source":"banrep"}]}""")
        answer(500)
        answer(200, "{}")
        val snapshot = http.currencies("2026-03-01")!!
        assertEquals("/v1/currencies?ratesSince=2026-03-01", server.takeRequest().path)
        assertEquals(listOf(true to true, false to false), snapshot.currencies.map { it.owned to it.isLocal })
        assertEquals("4000", snapshot.rates.single().unitsPerUsd)
        assertNull(http.currencies(null))
        assertEquals("/v1/currencies", server.takeRequest().path)
        assertNull(http.currencies(null))
    }

    @Test
    fun `FR-CPT-005 linking a payee to a friend`() = runBlocking {
        val http = HttpCounterpartyApi(api)
        answer(200, """{"username":"luis"}""")
        answer(422, """{"ruleId":"BR-CPT-003","messageKey":"error.br_cpt_003.taken"}""")
        answer(500)
        answer(422, "garbled")
        assertEquals(LinkAnswer.Linked("luis"), http.link("cp-1", "u-1"))
        assertEquals("PUT /v1/counterparties/cp-1/link {\"userId\":\"u-1\"}", request())
        assertEquals(LinkAnswer.Refused("BR-CPT-003", "error.br_cpt_003.taken"), http.link("cp-1", "u-1"))
        assertEquals(LinkAnswer.NoConnection, http.link("cp-1", "u-1"))
        assertEquals(LinkAnswer.NoConnection, http.link("cp-1", "u-1"))
    }

    @Test
    fun `FR-SHR-003 cancelling, removing and every kind of refusal`() = runBlocking {
        val http = HttpSharingApi(api)
        answer(204); answer(204)
        answer(404, ""); answer(422, """{"ruleId":null,"messageKey":null}"""); answer(429, """{"ruleId":"BR-SHR-002","messageKey":"error.br_shr_002.full"}""")
        answer(204); answer(500); answer(422, "garbled")
        assertEquals(SocialAnswer.Done(Unit), http.cancel("i-1"))
        assertEquals("DELETE /v1/invitations/i-1 ", request())
        assertEquals(SocialAnswer.Done(Unit), http.remove("list", "l-1", "u-1"))
        assertEquals("DELETE /v1/memberships/list/l-1/members/u-1 ", request())
        assertEquals(SocialAnswer.Refused("BR-SHR-001", "not_found"), http.cancel("i-1"))
        assertEquals(SocialAnswer.Refused("BR-SHR-001", "not_found"), http.cancel("i-1"))
        assertEquals(SocialAnswer.Refused("BR-SHR-002", "full"), http.cancel("i-1"))
        assertEquals(SocialAnswer.Done(Unit), http.answer("i-1", accept = false))
        assertEquals(SocialAnswer.NoConnection, http.cancel("i-1"))
        assertEquals(SocialAnswer.NoConnection, http.cancel("i-1"))
    }

    @Test
    fun `FR-SOC-003 friend requests, friends, blocks and reports travel to their addresses`() = runBlocking {
        val http = HttpSocialApi(api)
        answer(201, """{"id":"r-1"}"""); repeat(6) { answer(204) }
        answer(422, """{"ruleId":"BR-SOC-003","messageKey":"error.br_soc_003.unavailable"}"""); answer(404, ""); answer(500); answer(201, "garbled")
        assertEquals(SocialAnswer.Done("r-1"), http.sendRequest("u-1"))
        assertEquals(SocialAnswer.Done(Unit), http.answer("r-1", accept = true))
        assertEquals(SocialAnswer.Done(Unit), http.cancel("r-1"))
        assertEquals(SocialAnswer.Done(Unit), http.unfriend("u-1"))
        assertEquals(SocialAnswer.Done(Unit), http.block("u-1"))
        assertEquals(SocialAnswer.Done(Unit), http.unblock("u-1"))
        assertEquals(SocialAnswer.Done(Unit), http.report("u-1", "spam", "text"))
        val paths = List(7) { request().substringBefore(" {") }
        assertEquals(
            listOf("POST /v1/friend-requests", "POST /v1/friend-requests/r-1/answer", "DELETE /v1/friend-requests/r-1 ", "DELETE /v1/friends/u-1 ", "PUT /v1/blocks/u-1", "DELETE /v1/blocks/u-1 ", "POST /v1/reports"),
            paths,
        )
        assertEquals(SocialAnswer.Refused("BR-SOC-003", "unavailable"), http.sendRequest("u-1"))
        assertEquals(SocialAnswer.Refused("BR-SOC-002", "unavailable"), http.sendRequest("u-1"))
        assertEquals(SocialAnswer.NoConnection, http.sendRequest("u-1"))
        assertEquals(SocialAnswer.NoConnection, http.sendRequest("u-1"))
    }

    @Test
    fun `ADR-0002 a command's answers become results, also without a network or a session`() = runBlocking {
        val http = HttpCommandApi(api)
        val command = OutboxEntity(commandId = "c-1", type = "CreateTag", entityId = "t-1", payload = "{}", recordedAt = 0, recordedZone = "UTC")
        answer(200, "{}")
        answer(422, """{"ruleId":"BR-TAG-001","messageKey":"error.br_tag_001","details":{"name":"x"}}""")
        answer(422, """{"ruleId":"BR-TAG-002","details":{"transactions":2,"budgets":["Food","Trips"]}}""")
        answer(422, """{"ruleId":"BR-TAG-001"}""")
        answer(422, "{not json")
        answer(422, """{"messageKey":"x"}""")
        answer(400, "")
        answer(503, "")
        assertEquals(CommandResult.Accepted, http.send(command))
        assertEquals(CommandResult.Rejected("BR-TAG-001", "error.br_tag_001", mapOf("name" to "x")), http.send(command))
        assertEquals(CommandResult.Rejected("BR-TAG-002", null, mapOf("transactions" to "2", "budgets" to "Food, Trips")), http.send(command))
        assertEquals(CommandResult.Rejected("BR-TAG-001", null), http.send(command))
        assertEquals(CommandResult.TechnicalFailure("unreadable_answer"), http.send(command))
        assertEquals(CommandResult.TechnicalFailure("unreadable_answer"), http.send(command))
        assertEquals(CommandResult.Rejected(HttpCommandApi.MALFORMED, null), http.send(command))
        assertEquals(CommandResult.TechnicalFailure("http_503"), http.send(command))
        token = null
        assertEquals(CommandResult.TechnicalFailure("signed_out"), http.send(command))
        token = "token-1"
        server.shutdown()
        assertEquals(CommandResult.TechnicalFailure("network"), http.send(command))
        // An address that is not one is a failed call, never an exception.
        val broken = ApiClient(OkHttpClient(), ApiEndpoint("http://"), { "t" }, clock)
        assertEquals(ApiAnswer.NETWORK, broken.get("/v1/x").code)
    }

    @Test
    fun `DEC-200 asking for the latest rates says whether they came`() = runBlocking {
        val http = HttpCurrencyApi(api)
        answer(200, """{"refreshed":true}"""); answer(200, """{"refreshed":false}"""); answer(200, "<html>"); answer(503)
        assertEquals(listOf(true, false, false, false), List(4) { http.refreshRates() })
        assertEquals("POST /v1/currencies/rates/refresh {}", request())
    }

    @Test
    fun `FR-SET-009 deleting asks the server for exactly what was chosen`() = runBlocking {
        val http = com.yourfinanceapp.app.settings.domain.HttpDeletionApi(api)
        for (scope in com.yourfinanceapp.app.settings.domain.DeletionScope.entries) {
            answer(403)
            assertEquals(403, http.delete(scope))
            assertEquals("""POST /v1/account-deletion {"scope":"${scope.code}"}""", request())
        }
    }
}
