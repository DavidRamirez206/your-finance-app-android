package com.yourfinanceapp.app.counterparties.data

import com.yourfinanceapp.app.core.net.ApiClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Answer of the server to a link (FR-CPT-005). */
sealed interface LinkAnswer {
    data class Linked(val username: String) : LinkAnswer

    /** [messageKey] says why, in words the app translates (BR-XCT-017). */
    data class Refused(val ruleId: String, val messageKey: String) : LinkAnswer

    data object NoConnection : LinkAnswer
}

/** The online link of a counterparty to a friend (BR-XCT-009, DEC-108). */
fun interface CounterpartyApi {
    suspend fun link(counterpartyId: String, friendUserId: String): LinkAnswer
}

class HttpCounterpartyApi(private val api: ApiClient) : CounterpartyApi {
    override suspend fun link(counterpartyId: String, friendUserId: String): LinkAnswer {
        val answer = api.put("/v1/counterparties/$counterpartyId/link", buildJsonObject { put("userId", friendUserId) }.toString())
        return try {
            when (answer.code) {
                200 -> LinkAnswer.Linked(Json.parseToJsonElement(answer.body).jsonObject.getValue("username").jsonPrimitive.content)
                422 -> Json.parseToJsonElement(answer.body).jsonObject.let {
                    LinkAnswer.Refused(it.getValue("ruleId").jsonPrimitive.content, it.getValue("messageKey").jsonPrimitive.content)
                }
                else -> LinkAnswer.NoConnection
            }
        } catch (e: RuntimeException) {
            // An answer this version cannot read: as if there were none.
            LinkAnswer.NoConnection
        }
    }
}
