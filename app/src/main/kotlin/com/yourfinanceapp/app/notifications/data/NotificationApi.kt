package com.yourfinanceapp.app.notifications.data

import com.yourfinanceapp.app.core.db.NotificationPreferenceEntity
import com.yourfinanceapp.app.core.net.ApiAnswer
import com.yourfinanceapp.app.core.net.ApiClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Outcome of a call that has no data to bring. */
enum class CallOutcome { DONE, SIGNED_OUT, FAILED }

interface NotificationApi {
    /** `GET /v1/notification-preferences`, in catalog order; null when it fails. */
    suspend fun preferences(): List<NotificationPreferenceEntity>?

    /** `POST /v1/devices`: this installation, its push token and its time zone (ADR-0012). */
    suspend fun registerDevice(installationId: String, pushToken: String?, timeZone: String): CallOutcome
}

class HttpNotificationApi(private val api: ApiClient) : NotificationApi {
    override suspend fun preferences(): List<NotificationPreferenceEntity>? {
        val answer = api.get("/v1/notification-preferences")
        if (answer.code != 200) return null
        return try {
            Json.parseToJsonElement(answer.body).jsonArray.mapIndexed { index, element ->
                val node = element.jsonObject
                NotificationPreferenceEntity(
                    type = node.getValue("type").jsonPrimitive.content,
                    enabled = node.getValue("enabled").jsonPrimitive.content.toBoolean(),
                    reminderTime = node["reminderTime"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content?.take(5),
                    position = index,
                    // DEC-204: a server before it sends no days.
                    reminderDays = node["reminderDays"]?.takeIf { it !is JsonNull }?.jsonArray?.joinToString(",") { it.jsonPrimitive.content },
                )
            }
        } catch (e: RuntimeException) {
            null
        }
    }

    override suspend fun registerDevice(installationId: String, pushToken: String?, timeZone: String): CallOutcome {
        val body = buildJsonObject {
            put("id", installationId)
            put("pushToken", pushToken)
            put("timeZone", timeZone)
        }
        val answer = api.post("/v1/devices", body.toString())
        return when (answer.code) {
            200, 204 -> CallOutcome.DONE
            ApiAnswer.SIGNED_OUT -> CallOutcome.SIGNED_OUT
            else -> CallOutcome.FAILED
        }
    }
}
