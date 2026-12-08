package com.yourfinanceapp.app.sharing.data

import com.yourfinanceapp.app.core.net.ApiAnswer
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.social.data.SocialAnswer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Calls of shared things (ADR-0030); all of them need the server (BR-XCT-009). */
interface SharingApi {
    /** All the friends are invited, or none; the ids of the new invitations. */
    suspend fun invite(kind: String, thingId: String, userIds: List<String>): SocialAnswer<List<String>>
    suspend fun answer(invitationId: String, accept: Boolean): SocialAnswer<Unit>
    suspend fun cancel(invitationId: String): SocialAnswer<Unit>
    suspend fun leave(kind: String, thingId: String): SocialAnswer<Unit>
    suspend fun remove(kind: String, thingId: String, userId: String): SocialAnswer<Unit>
}

class HttpSharingApi(private val api: ApiClient) : SharingApi {
    override suspend fun invite(kind: String, thingId: String, userIds: List<String>) = read(
        api.post(
            "/v1/invitations",
            JsonObject(mapOf("kind" to JsonPrimitive(kind), "thingId" to JsonPrimitive(thingId), "userIds" to JsonArray(userIds.map(::JsonPrimitive)))).toString(),
        ),
        201,
    ) { body -> body.getValue("ids").jsonArray.map { it.jsonPrimitive.content } }

    override suspend fun answer(invitationId: String, accept: Boolean) =
        done(api.post("/v1/invitations/$invitationId/answer", buildJsonObject { put("accept", accept) }.toString()))

    override suspend fun cancel(invitationId: String) = done(api.delete("/v1/invitations/$invitationId"))

    override suspend fun leave(kind: String, thingId: String) = done(api.delete("/v1/memberships/$kind/$thingId"))

    override suspend fun remove(kind: String, thingId: String, userId: String) = done(api.delete("/v1/memberships/$kind/$thingId/members/$userId"))

    private fun done(answer: ApiAnswer): SocialAnswer<Unit> = read(answer, 204) { }

    private fun <T> read(answer: ApiAnswer, success: Int, parse: (JsonObject) -> T): SocialAnswer<T> = try {
        when (answer.code) {
            success -> SocialAnswer.Done(parse(if (answer.body.isBlank()) JsonObject(emptyMap()) else Json.parseToJsonElement(answer.body).jsonObject))
            404, 422, 429 -> Json.parseToJsonElement(answer.body.ifBlank { "{}" }).jsonObject.let { body ->
                // A thing or invitation that no longer exists for the user.
                SocialAnswer.Refused(body.text("ruleId") ?: "BR-SHR-001", body.text("messageKey")?.substringAfterLast('.') ?: "not_found")
            }
            else -> SocialAnswer.NoConnection
        }
    } catch (e: RuntimeException) {
        // An answer this version cannot read: as if there were none.
        SocialAnswer.NoConnection
    }

    private fun JsonObject.text(key: String): String? = this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
}
