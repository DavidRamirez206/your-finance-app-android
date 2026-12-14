package com.yourfinanceapp.app.currencies.data

import com.yourfinanceapp.app.core.db.CurrencyEntity
import com.yourfinanceapp.app.core.db.ExchangeRateEntity
import com.yourfinanceapp.app.core.net.ApiClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** What `GET /v1/currencies` answers: the offered currencies, the user's ones and the stored rates. */
data class CurrencySnapshot(
    val localCurrency: String,
    val userCurrencies: List<String>,
    val currencies: List<CurrencyEntity>,
    val rates: List<ExchangeRateEntity>,
)

fun interface CurrencyApi {
    /** Rates from [ratesSince] on (`yyyy-MM-dd`), or the server's default period when null; null when it fails. */
    suspend fun currencies(ratesSince: String?): CurrencySnapshot?

    /** DEC-200: asks the server for the latest rates; false when it could not get them. */
    suspend fun refreshRates(): Boolean = false
}

class HttpCurrencyApi(private val api: ApiClient) : CurrencyApi {
    override suspend fun refreshRates(): Boolean {
        val answer = api.post("/v1/currencies/rates/refresh", "{}")
        if (answer.code != 200) return false
        return runCatching { Json.parseToJsonElement(answer.body).jsonObject["refreshed"]?.jsonPrimitive?.content == "true" }.getOrDefault(false)
    }

    override suspend fun currencies(ratesSince: String?): CurrencySnapshot? {
        val answer = api.get("/v1/currencies" + (ratesSince?.let { "?ratesSince=$it" } ?: ""))
        if (answer.code != 200) return null
        return try {
            val body = Json.parseToJsonElement(answer.body).jsonObject
            fun text(node: kotlinx.serialization.json.JsonObject, key: String) = node.getValue(key).jsonPrimitive.content
            val local = text(body, "localCurrency")
            val owned = body.getValue("userCurrencies").jsonArray.map { it.jsonPrimitive.content }
            CurrencySnapshot(
                localCurrency = local,
                userCurrencies = owned,
                currencies = body.getValue("currencies").jsonArray.map { it.jsonObject }.map {
                    val code = text(it, "code")
                    CurrencyEntity(code, text(it, "symbol"), text(it, "nameEn"), text(it, "nameEs"), text(it, "hasRates").toBoolean(), code in owned, code == local)
                },
                rates = body.getValue("rates").jsonArray.map { it.jsonObject }.map {
                    ExchangeRateEntity(text(it, "date"), text(it, "currency"), text(it, "unitsPerUsd"), text(it, "source"),
                        it["fetchedAt"]?.takeIf { v -> v !is kotlinx.serialization.json.JsonNull }?.jsonPrimitive?.content?.let { v -> runCatching { java.time.Instant.parse(v).toEpochMilli() }.getOrNull() })
                },
            )
        } catch (e: RuntimeException) {
            null
        }
    }
}
