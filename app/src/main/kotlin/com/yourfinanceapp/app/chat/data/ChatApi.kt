package com.yourfinanceapp.app.chat.data

import com.yourfinanceapp.app.core.net.ApiAnswer
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.social.data.SocialAnswer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** What the server answered to a message (BR-CHT-002, BR-CHT-007). */
sealed interface SendAnswer {
    /** Stored, with the place and time the server gave it; also when the same id was sent before. */
    data class Stored(val position: Long, val receivedAt: String) : SendAnswer

    /** Over the limit: it may go after [seconds]. */
    data class Wait(val seconds: Long) : SendAnswer

    /** Refused for good: the chat no longer allows it, or the text is not valid. */
    data class Refused(val ruleId: String, val reason: String) : SendAnswer

    /** No usable answer: it stays pending and goes again later with the same id. */
    data object NoConnection : SendAnswer
}

/** The chat calls of the server (FR-CHT-001 to FR-CHT-007, ADR-0028). */
interface ChatApi {
    suspend fun openDirect(userId: String): SocialAnswer<String>
    suspend fun createGroup(id: String, name: String, people: List<String>): SocialAnswer<String>
    suspend fun rename(id: String, name: String): SocialAnswer<Unit>
    suspend fun add(id: String, people: List<String>): SocialAnswer<Unit>
    suspend fun remove(id: String, userId: String): SocialAnswer<Unit>
    suspend fun send(id: String, conversationId: String, text: String): SendAnswer
    suspend fun edit(id: String, text: String): SocialAnswer<Unit>
    suspend fun delete(id: String): SocialAnswer<Unit>
    suspend fun reportMessage(id: String, reason: String, text: String?): SocialAnswer<Unit>
}

class HttpChatApi(private val api: ApiClient) : ChatApi {
    override suspend fun openDirect(userId: String) =
        read(api.post("/v1/chat/direct", buildJsonObject { put("userId", userId) }.toString()), 200) { it.getValue("conversationId").jsonPrimitive.content }

    override suspend fun createGroup(id: String, name: String, people: List<String>) = read(
        api.post(
            "/v1/chat/groups",
            buildJsonObject {
                put("id", id)
                put("name", name)
                putJsonArray("people") { people.forEach { add(it) } }
            }.toString(),
        ),
        201,
    ) { it.getValue("conversationId").jsonPrimitive.content }

    override suspend fun rename(id: String, name: String) = done(api.put("/v1/chat/groups/$id/name", buildJsonObject { put("name", name) }.toString()))

    override suspend fun add(id: String, people: List<String>) =
        done(api.post("/v1/chat/groups/$id/people", buildJsonObject { putJsonArray("people") { people.forEach { add(it) } } }.toString()))

    override suspend fun remove(id: String, userId: String) = done(api.delete("/v1/chat/groups/$id/people/$userId"))

    override suspend fun send(id: String, conversationId: String, text: String): SendAnswer {
        val answer = api.post(
            "/v1/chat/messages",
            buildJsonObject {
                put("id", id)
                put("conversationId", conversationId)
                put("text", text)
            }.toString(),
        )
        return try {
            when (answer.code) {
                200 -> json(answer).let { SendAnswer.Stored(it.getValue("position").jsonPrimitive.content.toLong(), it.getValue("receivedAt").jsonPrimitive.content) }
                429 -> SendAnswer.Wait(json(answer)["details"]?.jsonObject?.get("retryAfterSeconds")?.jsonPrimitive?.content?.toLong() ?: DEFAULT_WAIT)
                404, 422 -> json(answer).let { body -> SendAnswer.Refused(body.text("ruleId") ?: "BR-CHT-004", body.text("messageKey")?.substringAfterLast('.') ?: "unavailable") }
                else -> SendAnswer.NoConnection
            }
        } catch (e: RuntimeException) {
            SendAnswer.NoConnection
        }
    }

    override suspend fun edit(id: String, text: String) = read(api.put("/v1/chat/messages/$id", buildJsonObject { put("text", text) }.toString()), 200) { }

    override suspend fun delete(id: String) = read(api.delete("/v1/chat/messages/$id"), 200) { }

    override suspend fun reportMessage(id: String, reason: String, text: String?) = done(
        api.post(
            "/v1/reports",
            buildJsonObject {
                put("messageId", id)
                put("reason", reason)
                put("text", text)
            }.toString(),
        ),
    )

    private fun done(answer: ApiAnswer): SocialAnswer<Unit> = read(answer, 204) { }

    private fun json(answer: ApiAnswer): JsonObject = Json.parseToJsonElement(answer.body.ifBlank { "{}" }).jsonObject

    private fun <T> read(answer: ApiAnswer, success: Int, parse: (JsonObject) -> T): SocialAnswer<T> = try {
        when (answer.code) {
            success -> SocialAnswer.Done(parse(json(answer)))
            404, 422, 429 -> json(answer).let { body ->
                SocialAnswer.Refused(body.text("ruleId") ?: "BR-CHT-004", body.text("messageKey")?.substringAfterLast('.') ?: "unavailable")
            }
            else -> SocialAnswer.NoConnection
        }
    } catch (e: RuntimeException) {
        SocialAnswer.NoConnection
    }

    private fun JsonObject.text(key: String): String? = this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content

    private companion object {
        const val DEFAULT_WAIT = 60L
    }
}
