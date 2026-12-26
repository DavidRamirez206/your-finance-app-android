package com.yourfinanceapp.app.currencies.domain

import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.OutboxEntity
import com.yourfinanceapp.app.core.sync.CommandApi
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.rules.currency.RateTable
import com.yourfinanceapp.rules.ledger.OriginalAmount
import androidx.room.withTransaction
import kotlinx.serialization.json.JsonObjectBuilder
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
 * FR-CUR-002, FR-CUR-003, FR-CUR-007: adding and removing the user's currencies, and choosing the local one.
 * All go straight to the server, not through the outbox: adding loads the currency's rates, removing has to see
 * everything that uses it, and the local currency changes what every transaction is worth. [sync] downloads
 * what the server changed with it.
 */
class CurrencyUseCases(
    private val db: AppDatabase,
    private val api: CommandApi,
    private val refresher: CurrencyRefresher,
    private val clock: ServerClock,
    private val sync: () -> Unit = {},
) {
    suspend fun add(code: String): CurrencyChange = guardedSuspend("currencies.add", CurrencyChange.NoConnection) {
        val currency = code.trim().uppercase()
        send("AddCurrency", currency) { put("code", currency) }.also { if (it == CurrencyChange.Done) keep { db.currencies().setOwned(currency, true) } }
    }

    /** BR-CUR-004: what this device knows uses the currency is refused at once, also changes not uploaded yet. */
    suspend fun remove(code: String): CurrencyChange = guardedSuspend("currencies.remove", CurrencyChange.NoConnection) {
        val currency = code.trim().uppercase()
        val dao = db.currencies()
        if (dao.local()?.code == currency) return@guardedSuspend CurrencyChange.Refused(RULE_IN_USE, "local_currency")
        dao.accountUsing(currency)?.let { return@guardedSuspend CurrencyChange.Refused(RULE_IN_USE, "account", it) }
        dao.plannedPaymentUsing(currency)?.let { return@guardedSuspend CurrencyChange.Refused(RULE_IN_USE, "planned_payment", it) }
        return@guardedSuspend send("RemoveCurrency", currency) { put("code", currency) }.also { if (it == CurrencyChange.Done) keep { db.currencies().setOwned(currency, false) } }
    }

    /**
     * FR-CUR-007, BR-CUR-002: [code], one of the user's currencies, becomes the local one. No amount changes; each
     * transaction is worth, in the new currency, what the rate of its date says, and exactly what was typed when it
     * was typed in it (BR-TRX-027). Without any rate of the currency the change is not made (A1).
     */
    suspend fun makeLocal(code: String): CurrencyChange = guardedSuspend("currencies.makeLocal", CurrencyChange.NoConnection) {
        val currency = code.trim().uppercase()
        val dao = db.currencies()
        if (dao.local()?.code == currency) return@guardedSuspend CurrencyChange.Done
        if (currency != RateTable.BASE && dao.firstRate(currency) == null) {
            if (!refresher.refresh()) return@guardedSuspend CurrencyChange.NoConnection
            if (dao.firstRate(currency) == null) return@guardedSuspend CurrencyChange.Refused(RULE_LOCAL, "no_rates")
        }
        val change = send("UpdatePreferences", ENTITY_PREFERENCES) { put("localCurrency", currency) }
        if (change == CurrencyChange.Done) {
            keep {
                dao.setLocal(currency)
                db.ledger().forgetLocalRates()
                db.ledger().typedIn(currency).forEach { t ->
                    db.ledger().setLocalRate(t.id, OriginalAmount.exactRate(t.amountMinor, OriginalAmount.of(t.originalAmountMinor, t.originalCurrency), currency)?.toPlainString())
                }
            }
            sync()
        }
        change
    }

    /** What the server accepted, written here at once; the new rates come with the refresh or with the next download. */
    private suspend fun keep(write: suspend () -> Unit) {
        db.withTransaction { write() }
        refresher.refresh()
    }

    private suspend fun send(type: String, entityId: String, payload: JsonObjectBuilder.() -> Unit): CurrencyChange {
        val time = clock.now()
        val command = OutboxEntity(
            commandId = UUID.randomUUID().toString(), type = type, entityId = entityId, payload = buildJsonObject(payload).toString(),
            recordedAt = time.instant.toEpochMilli(), recordedZone = time.zone,
        )
        return when (val answer = api.send(command)) {
            CommandResult.Accepted -> CurrencyChange.Done
            is CommandResult.Rejected -> CurrencyChange.Refused(answer.ruleId, answer.messageKey?.let(::reasonOf), answer.details["name"])
            is CommandResult.TechnicalFailure -> CurrencyChange.NoConnection
        }
    }

    /** `error.br_cur_004.account` → `account`; a key without a reason gives null. */
    private fun reasonOf(messageKey: String): String? = messageKey.split('.').takeIf { it.size > 2 }?.last()

    private companion object {
        const val RULE_IN_USE = "BR-CUR-004"
        const val RULE_LOCAL = "FR-CUR-007"
        const val ENTITY_PREFERENCES = "preferences"
    }
}
