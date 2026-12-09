package com.yourfinanceapp.app.chat

import com.yourfinanceapp.app.chat.data.HttpChatApi
import com.yourfinanceapp.app.chat.data.SendAnswer
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.support.DatabaseTest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Test
import kotlin.test.assertEquals

/** What the chat calls send and how their answers are read (ADR-0028, DEC-155). */
class ChatApiTest : DatabaseTest() {
    private val server = MockWebServer()
    private val http by lazy { HttpChatApi(ApiClient(OkHttpClient(), ApiEndpoint(server.url("/").toString().trimEnd('/')), { "token-1" }, clock)) }

    @After
    fun stop() = server.shutdown()

    private fun answer(code: Int, body: String = "") = server.enqueue(MockResponse().setResponseCode(code).setBody(body))

    private fun body() = server.takeRequest().let { it.method + " " + it.path + " " + it.body.readUtf8() }

    @Test
    fun `FR-CHT-007 a message goes with its own id, and each answer is read`() = runBlocking {
        answer(200, """{"id":"m-1","conversationId":"c-1","position":7,"receivedAt":"2026-03-10T15:00:00Z","edited":false,"deleted":false}""")
        answer(429, """{"ruleId":"BR-CHT-002","messageKey":"error.br_cht_002.too_many","details":{"retryAfterSeconds":12}}""")
        answer(429, """{"ruleId":"BR-CHT-002","messageKey":"error.br_cht_002.too_many"}""")
        answer(422, """{"ruleId":"BR-CHT-004","messageKey":"error.br_cht_004.not_friends"}""")
        answer(404, "")
        answer(500, "")
        answer(200, "not json")
        assertEquals(SendAnswer.Stored(7, "2026-03-10T15:00:00Z"), http.send("m-1", "c-1", "Hi"))
        val sent = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertEquals(listOf("m-1", "c-1", "Hi"), listOf("id", "conversationId", "text").map { sent.getValue(it).jsonPrimitive.content })
        assertEquals(SendAnswer.Wait(12), http.send("m-2", "c-1", "x"))
        assertEquals(SendAnswer.Wait(60), http.send("m-3", "c-1", "x"))
        assertEquals(SendAnswer.Refused("BR-CHT-004", "not_friends"), http.send("m-4", "c-1", "x"))
        assertEquals(SendAnswer.Refused("BR-CHT-004", "unavailable"), http.send("m-5", "c-1", "x"))
        assertEquals(SendAnswer.NoConnection, http.send("m-6", "c-1", "x"))
        assertEquals(SendAnswer.NoConnection, http.send("m-7", "c-1", "x"))
    }

    @Test
    fun `FR-CHT-002 chats, groups and changes travel to their addresses`() = runBlocking {
        answer(200, """{"conversationId":"c-luis"}""")
        answer(201, """{"conversationId":"g-1"}""")
        repeat(3) { answer(204) }
        answer(200, "{}")
        answer(200, "{}")
        answer(204)
        answer(422, """{"ruleId":"BR-CHT-005","messageKey":"error.br_cht_005.full"}""")
        answer(422, "{}")
        answer(429, """{"messageKey":"error.br_cht_002.too_many"}""")
        answer(503, "")
        answer(200, "garbled")
        assertEquals(SocialAnswer.Done("c-luis"), http.openDirect("u-luis"))
        assertEquals("POST /v1/chat/direct {\"userId\":\"u-luis\"}", body())
        assertEquals(SocialAnswer.Done("g-1"), http.createGroup("g-1", "Trip", listOf("u-luis", "u-marta")))
        val group = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertEquals(listOf("u-luis", "u-marta"), group.getValue("people").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(SocialAnswer.Done(Unit), http.rename("g-1", "Beach"))
        assertEquals("PUT /v1/chat/groups/g-1/name {\"name\":\"Beach\"}", body())
        assertEquals(SocialAnswer.Done(Unit), http.add("g-1", listOf("u-pedro")))
        assertEquals("POST /v1/chat/groups/g-1/people {\"people\":[\"u-pedro\"]}", body())
        assertEquals(SocialAnswer.Done(Unit), http.remove("g-1", "u-pedro"))
        assertEquals("DELETE /v1/chat/groups/g-1/people/u-pedro ", body())
        assertEquals(SocialAnswer.Done(Unit), http.edit("m-1", "Hello"))
        assertEquals("PUT /v1/chat/messages/m-1 {\"text\":\"Hello\"}", body())
        assertEquals(SocialAnswer.Done(Unit), http.delete("m-1"))
        assertEquals("DELETE /v1/chat/messages/m-1 ", body())
        assertEquals(SocialAnswer.Done(Unit), http.reportMessage("m-1", "spam", null))
        assertEquals("POST /v1/reports {\"messageId\":\"m-1\",\"reason\":\"spam\",\"text\":null}", body())
        assertEquals(SocialAnswer.Refused("BR-CHT-005", "full"), http.add("g-1", listOf("u-x")))
        assertEquals(SocialAnswer.Refused("BR-CHT-004", "unavailable"), http.rename("g-1", "x"))
        assertEquals(SocialAnswer.Refused("BR-CHT-004", "too_many"), http.rename("g-1", "x"))
        assertEquals(SocialAnswer.NoConnection, http.rename("g-1", "x"))
        assertEquals(SocialAnswer.NoConnection, http.openDirect("u-luis"))
    }
}
