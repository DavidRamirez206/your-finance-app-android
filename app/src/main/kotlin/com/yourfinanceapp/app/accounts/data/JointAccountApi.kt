package com.yourfinanceapp.app.accounts.data

import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.social.data.SocialAnswer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** A member's own balance alerts on a joint account (FR-ACC-020). */
data class MemberAlerts(val minEnabled: Boolean, val minThresholdMinor: Long?, val maxEnabled: Boolean, val maxThresholdMinor: Long?)

/** Calls of joint accounts besides their transactions; they need the server (BR-XCT-009). */
fun interface JointAccountApi {
    suspend fun setAlerts(accountId: String, alerts: MemberAlerts): SocialAnswer<Unit>
}

class HttpJointAccountApi(private val api: ApiClient) : JointAccountApi {
    override suspend fun setAlerts(accountId: String, alerts: MemberAlerts): SocialAnswer<Unit> {
        val body = buildJsonObject {
            put("minAlertEnabled", alerts.minEnabled); put("minAlertThresholdMinor", alerts.minThresholdMinor)
            put("maxAlertEnabled", alerts.maxEnabled); put("maxAlertThresholdMinor", alerts.maxThresholdMinor)
        }
        val answer = api.put("/v1/joint-accounts/$accountId/alerts", body.toString())
        return try {
            when (answer.code) {
                204 -> SocialAnswer.Done(Unit)
                404, 422 -> Json.parseToJsonElement(answer.body.ifBlank { "{}" }).jsonObject.let { refusal ->
                    fun text(key: String) = refusal[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
                    SocialAnswer.Refused(text("ruleId") ?: "BR-XCT-008", text("messageKey")?.substringAfterLast('.') ?: "not_found")
                }
                else -> SocialAnswer.NoConnection
            }
        } catch (e: RuntimeException) {
            // An answer this version cannot read: as if there were none.
            SocialAnswer.NoConnection
        }
    }
}
