package com.yourfinanceapp.app.streaks.data

import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.social.data.SocialAnswer
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A streak as the server computed it (BR-STK-003), and the day that counted with this opening (DEC-317). */
data class StreakNumbers(val current: Int, val best: Int, val day: LocalDate? = null)

/** The only call about the personal streak (FR-STK-001, DEC-158). */
interface StreakApi {
    /** Only a real opening of the app in the foreground calls this; nothing in the background does. */
    suspend fun opened(): SocialAnswer<StreakNumbers>
}

class HttpStreakApi(private val api: ApiClient) : StreakApi {
    override suspend fun opened(): SocialAnswer<StreakNumbers> {
        val answer = api.post(OPENED, "{}")
        if (answer.code != 200) return SocialAnswer.NoConnection
        return try {
            val body = Json.parseToJsonElement(answer.body).jsonObject
            fun text(key: String) = body.getValue(key).jsonPrimitive.content
            SocialAnswer.Done(StreakNumbers(text("current").toInt(), text("best").toInt(), if ("day" in body) LocalDate.parse(text("day")) else null))
        } catch (e: RuntimeException) {
            SocialAnswer.NoConnection
        }
    }

    companion object {
        const val OPENED = "/v1/streak/opened"
    }
}
