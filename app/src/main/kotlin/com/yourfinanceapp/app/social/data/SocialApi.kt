package com.yourfinanceapp.app.social.data

import com.yourfinanceapp.app.core.net.ApiAnswer
import com.yourfinanceapp.app.core.net.ApiClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.URLEncoder

/** Public fields of another user (BR-SOC-002). */
data class PublicProfile(
    val userId: String,
    val username: String,
    val firstName: String,
    val lastName: String,
    val profileIcon: String,
    val photoVersion: Int?,
)

/** A page of the user search (BR-SOC-001). */
data class UserPage(val users: List<PublicProfile>, val more: Boolean)

/** A public profile and how the user stands with that person: self, friend, request_sent, request_received or none. */
/** Another user's profile; [currentStreak] and [bestStreak] are their personal streak (AC-SOC-002-01). */
data class ProfileView(val profile: PublicProfile, val relation: String, val requestId: String?, val currentStreak: Int = 0, val bestStreak: Int = 0)

/** The terms of use in force and the version the user accepted (BR-SOC-007). */
data class TermsState(val currentVersion: Int, val acceptedVersion: Int?, val mustAccept: Boolean)

/** Answer of a social call: done, refused for a rule (with the reason the app translates), or no answer. */
sealed interface SocialAnswer<out T> {
    data class Done<T>(val value: T) : SocialAnswer<T>

    data class Refused(val ruleId: String, val reason: String) : SocialAnswer<Nothing>

    /** The device was offline: nothing was sent or kept for later, and the user is told a connection is needed (BR-XCT-009). */
    data object Offline : SocialAnswer<Nothing>

    /** The call was made but no usable answer came back: nothing changed, the user can try again. */
    data object NoConnection : SocialAnswer<Nothing>
}

/** Calls of the social domain; all of them need the server (BR-XCT-009). */
interface SocialApi {
    suspend fun search(query: String, page: Int): SocialAnswer<UserPage>
    suspend fun profile(userId: String): SocialAnswer<ProfileView>
    suspend fun sendRequest(userId: String): SocialAnswer<String>
    suspend fun answer(requestId: String, accept: Boolean): SocialAnswer<Unit>
    suspend fun cancel(requestId: String): SocialAnswer<Unit>
    suspend fun unfriend(userId: String): SocialAnswer<Unit>
    suspend fun block(userId: String): SocialAnswer<Unit>
    suspend fun unblock(userId: String): SocialAnswer<Unit>
    suspend fun report(userId: String, reason: String, text: String?): SocialAnswer<Unit>
    suspend fun terms(): SocialAnswer<TermsState>
    suspend fun acceptTerms(version: Int): SocialAnswer<Unit>
}

class HttpSocialApi(private val api: ApiClient) : SocialApi {
    override suspend fun search(query: String, page: Int) =
        read(api.get("/v1/users?query=${URLEncoder.encode(query, Charsets.UTF_8)}&page=$page"), 200) { body ->
            UserPage(body.getValue("users").jsonArray.map { profile(it.jsonObject) }, body.getValue("more").jsonPrimitive.content.toBoolean())
        }

    override suspend fun profile(userId: String) = read(api.get("/v1/users/$userId"), 200) { body ->
        ProfileView(
            profile(body), body.getValue("relation").jsonPrimitive.content, body.text("requestId"),
            body.text("currentStreak")?.toInt() ?: 0, body.text("bestStreak")?.toInt() ?: 0,
        )
    }

    override suspend fun sendRequest(userId: String) =
        read(api.post("/v1/friend-requests", buildJsonObject { put("userId", userId) }.toString()), 201) { it.getValue("id").jsonPrimitive.content }

    override suspend fun answer(requestId: String, accept: Boolean) =
        done(api.post("/v1/friend-requests/$requestId/answer", buildJsonObject { put("accept", accept) }.toString()))

    override suspend fun cancel(requestId: String) = done(api.delete("/v1/friend-requests/$requestId"))

    override suspend fun unfriend(userId: String) = done(api.delete("/v1/friends/$userId"))

    override suspend fun block(userId: String) = done(api.put("/v1/blocks/$userId", "{}"))

    override suspend fun unblock(userId: String) = done(api.delete("/v1/blocks/$userId"))

    override suspend fun report(userId: String, reason: String, text: String?) = done(
        api.post(
            "/v1/reports",
            buildJsonObject {
                put("userId", userId)
                put("reason", reason)
                put("text", text)
            }.toString(),
        ),
    )

    override suspend fun terms() = read(api.get("/v1/terms"), 200) { body ->
        TermsState(
            body.getValue("currentVersion").jsonPrimitive.content.toInt(), body.text("acceptedVersion")?.toInt(),
            body.getValue("mustAccept").jsonPrimitive.content.toBoolean(),
        )
    }

    override suspend fun acceptTerms(version: Int) = done(api.post("/v1/terms-acceptance", buildJsonObject { put("version", version) }.toString()))

    private fun done(answer: ApiAnswer): SocialAnswer<Unit> = read(answer, 204) { }

    private fun <T> read(answer: ApiAnswer, success: Int, parse: (JsonObject) -> T): SocialAnswer<T> = try {
        when (answer.code) {
            success -> SocialAnswer.Done(parse(if (answer.body.isBlank()) JsonObject(emptyMap()) else Json.parseToJsonElement(answer.body).jsonObject))
            404, 422, 429 -> Json.parseToJsonElement(answer.body.ifBlank { "{}" }).jsonObject.let { body ->
                val key = body.text("messageKey")
                // Nothing to say beyond "not available" when the server gives no rule.
                SocialAnswer.Refused(body.text("ruleId") ?: "BR-SOC-002", key?.substringAfterLast('.') ?: "unavailable")
            }
            else -> SocialAnswer.NoConnection
        }
    } catch (e: RuntimeException) {
        // An answer this version cannot read: as if there were none.
        SocialAnswer.NoConnection
    }

    private fun profile(json: JsonObject) = PublicProfile(
        json.getValue("id").jsonPrimitive.content, json.getValue("username").jsonPrimitive.content, json.getValue("firstName").jsonPrimitive.content,
        json.getValue("lastName").jsonPrimitive.content, json.getValue("profileIcon").jsonPrimitive.content, json.text("photoVersion")?.toInt(),
    )

    private fun JsonObject.text(key: String): String? = this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
}
