package com.yourfinanceapp.app.streaks.data

import com.yourfinanceapp.app.core.net.ApiAnswer
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.social.data.SocialAnswer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A streak as the server computed it (BR-STK-003). */
data class StreakNumbers(val current: Int, val best: Int)

/** Streak calls (FR-STK-001, FR-STK-002, DEC-158). */
interface StreakApi {
    /** Only a real opening of the app in the foreground calls this; nothing in the background does. */
    suspend fun opened(): SocialAnswer<StreakNumbers>
    suspend fun mine(): SocialAnswer<StreakNumbers>
    suspend fun chat(conversationId: String): SocialAnswer<StreakNumbers>
}

class HttpStreakApi(private val api: ApiClient) : StreakApi {
    override suspend fun opened() = read(api.post(OPENED, "{}"))
    override suspend fun mine() = read(api.get("/v1/streak"))
    override suspend fun chat(conversationId: String) = read(api.get("/v1/chat/$conversationId/streak"))

    private fun read(answer: ApiAnswer): SocialAnswer<StreakNumbers> = try {
        when (answer.code) {
            200 -> Json.parseToJsonElement(answer.body).jsonObject.let {
                SocialAnswer.Done(StreakNumbers(it.getValue("current").jsonPrimitive.content.toInt(), it.getValue("best").jsonPrimitive.content.toInt()))
            }
            404 -> SocialAnswer.Refused("BR-STK-002", "unavailable")
            else -> SocialAnswer.NoConnection
        }
    } catch (e: RuntimeException) {
        SocialAnswer.NoConnection
    }

    companion object {
        const val OPENED = "/v1/streak/opened"
    }
}
