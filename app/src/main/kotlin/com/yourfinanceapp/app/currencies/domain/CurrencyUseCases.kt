package com.yourfinanceapp.app.currencies.domain

import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.OutboxEntity
import com.yourfinanceapp.app.core.sync.CommandApi
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.time.ServerClock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/** Outcome of a change to the user's currencies, which needs a connection (BR-XCT-009). */
sealed interface CurrencyChange {
    data object Done : CurrencyChange

    /**
     * A rule refuses it: [reason] is what uses the currency (`account`, `planned_payment`, `budget`, `goal`,
     * `debt`, `local_currency`) or why it cannot be added, and [usedBy] the name of that record when known.
     */
    data class Refused(val ruleId: String, val reason: String?, val usedBy: String? = null) : CurrencyChange

    /** No connection or no answer: nothing changed and the user can retry later. */
    data object NoConnection : CurrencyChange
}

/**
 * FR-CUR-002, FR-CUR-003: adding and removing the user's currencies. Both go straight to the server, not
 * through the outbox: adding loads the currency's rate, and removing has to see everything that uses it.
 */
class CurrencyUseCases(
    private val db: AppDatabase,
    private val api: CommandApi,
    private val refresher: CurrencyRefresher,
    private val clock: ServerClock,
) {
    suspend fun add(code: String): CurrencyChange = guardedSuspend("currencies.add", CurrencyChange.NoConnection) { send("AddCurrency", code.trim().uppercase(), owned = true)
    }

    /** BR-CUR-004: what this device knows uses the currency is refused at once, also changes not uploaded yet. */
    suspend fun remove(code: String): CurrencyChange = guardedSuspend("currencies.remove", CurrencyChange.NoConnection) {
        val currency = code.trim().uppercase()
        val dao = db.currencies()
        if (dao.local()?.code == currency) return@guardedSuspend CurrencyChange.Refused(RULE_IN_USE, "local_currency")
        dao.accountUsing(currency)?.let { return@guardedSuspend CurrencyChange.Refused(RULE_IN_USE, "account", it) }
        dao.plannedPaymentUsing(currency)?.let { return@guardedSuspend CurrencyChange.Refused(RULE_IN_USE, "planned_payment", it) }
        return@guardedSuspend send("RemoveCurrency", currency, owned = false)
    }

    private suspend fun send(type: String, code: String, owned: Boolean): CurrencyChange {
        val time = clock.now()
        val command = OutboxEntity(
            commandId = UUID.randomUUID().toString(), type = type, entityId = code,
            payload = buildJsonObject { put("code", code) }.toString(),
            recordedAt = time.instant.toEpochMilli(), recordedZone = time.zone,
        )
        return when (val answer = api.send(command)) {
            CommandResult.Accepted -> {
                db.currencies().setOwned(code, owned)
                // The new currency's rates; without an answer they come with the next download.
                refresher.refresh()
                CurrencyChange.Done
            }
            is CommandResult.Rejected -> CurrencyChange.Refused(answer.ruleId, answer.messageKey?.let(::reasonOf), answer.details["name"])
            is CommandResult.TechnicalFailure -> CurrencyChange.NoConnection
        }
    }

    /** `error.br_cur_004.account` → `account`; a key without a reason gives null. */
    private fun reasonOf(messageKey: String): String? = messageKey.split('.').takeIf { it.size > 2 }?.last()

    private companion object {
        const val RULE_IN_USE = "BR-CUR-004"
    }
}
