package com.yourfinanceapp.app.core.sync

import com.yourfinanceapp.app.core.db.OutboxEntity
import com.yourfinanceapp.app.core.net.ApiAnswer
import com.yourfinanceapp.app.core.net.ApiClient
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.Instant

/** `POST /v1/commands` over HTTP. */
class HttpCommandApi(private val api: ApiClient) : CommandApi {

    override suspend fun send(command: OutboxEntity): CommandResult = send(command, COMMANDS)

    override suspend fun send(command: OutboxEntity, path: String): CommandResult {
        val body = buildJsonObject {
            put("commandId", command.commandId)
            put("type", command.type)
            put("recordedAt", Instant.ofEpochMilli(command.recordedAt).toString())
            put("recordedZone", command.recordedZone)
            put("payload", Json.parseToJsonElement(command.payload))
        }
        val answer = api.post(path, body.toString())
        return when (answer.code) {
            200 -> CommandResult.Accepted
            422 -> try {
                val rejection = Json.parseToJsonElement(answer.body).jsonObject
                val details = (rejection["details"] as? JsonObject)?.mapValues { (_, value) -> text(value) }.orEmpty()
                CommandResult.Rejected(rejection.getValue("ruleId").jsonPrimitive.content, rejection["messageKey"]?.jsonPrimitive?.content, details)
            } catch (e: SerializationException) {
                CommandResult.TechnicalFailure("unreadable_answer")
            } catch (e: RuntimeException) {
                CommandResult.TechnicalFailure("unreadable_answer")
            }
            // The server cannot read the command: retrying the same bytes cannot help.
            400 -> CommandResult.Rejected(MALFORMED, null)
            ApiAnswer.SIGNED_OUT -> CommandResult.TechnicalFailure("signed_out")
            ApiAnswer.NETWORK -> CommandResult.TechnicalFailure("network")
            else -> CommandResult.TechnicalFailure("http_${answer.code}")
        }
    }

    /** A count, or the names of what uses it. */
    private fun text(value: JsonElement): String = if (value is JsonArray) value.joinToString(", ") { text(it) } else (value as? JsonPrimitive)?.content ?: value.toString()

    companion object {
        const val MALFORMED = "malformed_command"
        const val COMMANDS = "/v1/commands"
    }
}
