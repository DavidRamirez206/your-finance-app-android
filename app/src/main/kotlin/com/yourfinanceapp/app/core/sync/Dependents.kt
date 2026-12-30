package com.yourfinanceapp.app.core.sync

import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.OutboxEntity
import com.yourfinanceapp.rules.account.CardPaymentIds
import com.yourfinanceapp.rules.debt.DebtAction
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.interest.PrepaidPlan
import com.yourfinanceapp.rules.ledger.AccountType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The plan that a `PutInInstallments` made (FR-ACC-038): that of its purchase, or the one it names. */
internal fun putInInstallments(payload: String): String? {
    val said = runCatching { Json.parseToJsonElement(payload) as JsonObject }.getOrNull() ?: return null
    fun text(key: String) = (said[key] as? JsonPrimitive)?.contentOrNull
    return text("transactionId")?.let(PlanIds::forTransaction) ?: text("id")
}

/**
 * DEC-286: which of the changes waiting behind a stopped one cannot be made without it. They are the ones that use
 * something it creates, and the ones that spend money that would not be there; and so on with each of them.
 */
class Dependents(private val db: AppDatabase) {

    suspend fun of(stopped: OutboxEntity, queue: List<OutboxEntity>): List<OutboxEntity> {
        val behind = queue.filter { it.position > stopped.position }.sortedBy { it.position }
        if (behind.isEmpty()) return emptyList()
        val effects = behind.associate { it.position to effects(it) }
        // What each place holds after each change: from what it holds now, back to the first one.
        val after = HashMap<Long, Map<String, Long>>()
        val holds = HashMap<String, Long>()
        for (change in behind.reversed()) {
            val moved = effects.getValue(change.position)
            after[change.position] = moved.keys.associateWith { place -> holds.getOrPut(place) { held(place) } }
            moved.forEach { (place, delta) -> holds[place] = holds.getValue(place) - delta }
        }

        val gone = created(stopped, behind).toMutableSet()
        val missing = HashMap(effects(stopped))
        return behind.filter { change ->
            val moved = effects.getValue(change.position)
            val depends = uses(change, gone) || moved.any { (place, delta) ->
                val lost = missing[place] ?: 0
                delta < 0 && lost > 0 && after.getValue(change.position).getValue(place) < lost
            }
            if (depends) {
                gone += created(change, behind)
                moved.forEach { (place, delta) -> missing.merge(place, delta, Long::plus) }
            }
            depends
        }
    }

    /**
     * What [change] added to each place that cannot go below zero, or took from it: the money of an account that is not
     * in its pockets, a pocket, and what is owed of a debt.
     */
    private suspend fun effects(change: OutboxEntity): Map<String, Long> {
        val moved = HashMap<String, Long>()
        suspend fun inAccount(id: String, delta: Long) {
            val type = db.ledger().account(id)?.type ?: return
            if (!AccountType.fromCode(type).isDebt) moved.merge(ACCOUNT + id, delta, Long::plus)
        }
        suspend fun inPocket(id: String, delta: Long) {
            val pocket = db.pockets().pocket(id) ?: return
            moved.merge(POCKET + id, delta, Long::plus)
            inAccount(pocket.accountId, -delta)
        }
        if (change.type == "MovePocketMoney") {
            field(change, "id")?.let { db.pockets().move(it) }?.let { inPocket(it.pocketId, it.deltaMinor) }
            return moved
        }
        if (!RECORDS.matches(change.type)) return moved
        val transactions = if (change.type == CONFIRM || change.type == PAY_CARD) db.ledger().installmentTransactions(change.entityId).map { it.id } else listOf(change.entityId)
        for (id in transactions) {
            db.ledger().activeEntries(id).forEach { inAccount(it.accountId, it.deltaMinor) }
            db.pockets().movesOfIncome(id).forEach { inPocket(it.pocketId, it.deltaMinor) }
            db.debts().recordOf(id)?.let { moved.merge(DEBT + it.debtId, if (it.action == DebtAction.INCREASE.code) it.amountMinor else -it.amountMinor, Long::plus) }
        }
        return moved
    }

    private suspend fun held(place: String): Long {
        val id = place.substringAfter(':')
        return when {
            place.startsWith(ACCOUNT) -> (db.ledger().account(id)?.balanceMinor ?: 0) - db.pockets().pocketedMinor(id)
            place.startsWith(POCKET) -> db.pockets().pocket(id)?.amountMinor ?: 0
            else -> db.debts().debt(id)?.outstandingMinor ?: 0
        }
    }

    /** What exists only because of [change], with the installments that come from it; [behind] is what was done later. */
    private suspend fun created(change: OutboxEntity, behind: List<OutboxEntity>): Set<String> {
        val ids = when {
            change.type == CONFIRM || change.type == "PrepayOccurrences" -> MOVEMENT_KEYS.mapNotNull { field(change, it) }
            change.type == PAY_CARD -> CardPaymentIds.of(change.entityId)
            change.type == "PutInInstallments" -> {
                val plan = putInInstallments(change.payload) ?: return emptySet()
                return setOf(plan) + withOccurrences(listOf(PlanIds.payment(plan)))
            }
            // What was paid of its plan afterwards was calculated with the change, so it cannot be made without it (FR-ACC-039).
            change.type == "ChangeInstallments" -> {
                val plan = field(change, "id") ?: return emptySet()
                return setOf(plan) + withOccurrences(listOf(PlanIds.payment(plan)))
            }
            // And of any plan that the card had, for all its debt (FR-ACC-040): those of what was bought later do not need it.
            change.type == "DeferCardDebt" -> {
                val plans = plansBefore(change, behind)
                return plans.toSet() + withOccurrences(plans.map(PlanIds::payment))
            }
            // With other days, the installments of a credit card have other dates (FR-ACC-041), which the server does not have yet.
            change.type == "UpdateAccount" -> return plansBefore(change, behind).flatMap { db.plans().occurrencesOf(PlanIds.payment(it)) }.filter { it.version == 0L }.map { it.id }.toSet()
            // BR-ACC-047: the payments of what the card asked for as the user had said it, until they said it again.
            change.type == SAY_STATEMENT -> return behind.filter { it.position > change.position }.takeWhile { it.type != SAY_STATEMENT || it.entityId != change.entityId }
                .filter { it.type == PAY_CARD && field(it, "accountId") == change.entityId }.map { it.entityId }.toSet()
            CREATES.matches(change.type) -> listOfNotNull(change.entityId, field(change, "id"), field(change, "transactionId").takeIf { change.type.contains("Debt") })
            else -> return emptySet()
        }
        return withOccurrences(ids + ids.flatMap { listOf(PlanIds.payment(PlanIds.forTransaction(it)), PlanIds.payment(PlanIds.forAccount(it))) })
    }

    /** The plans that the credit card of [change] had when it was made: those of what was bought later are not among them. */
    private suspend fun plansBefore(change: OutboxEntity, behind: List<OutboxEntity>): List<String> {
        val later = behind.filter { it.position > change.position }.flatMap { listOfNotNull(PlanIds.forTransaction(it.entityId), if (it.type == "PutInInstallments") putInInstallments(it.payload) else null) }.toSet()
        return db.plans().paymentsOfAccount(change.entityId).mapNotNull { it.installmentPlanId } - later
    }

    private suspend fun withOccurrences(payments: List<String>): Set<String> = (payments + payments.flatMap { payment -> db.plans().occurrencesOf(payment).map { it.id } }).toSet()

    private suspend fun uses(change: OutboxEntity, gone: Set<String>): Boolean =
        gone.isNotEmpty() && (change.entityId in gone || texts(payload(change)).any { it in gone } || paidByCard(change).any { it in gone })

    /** The installments that the payment of a credit card paid and the debts that it lowered (FR-ACC-042), which its change does not say. */
    private suspend fun paidByCard(change: OutboxEntity): List<String> = if (change.type != PAY_CARD) emptyList() else CardPaymentIds.of(change.entityId).flatMap { id ->
        db.plans().occurrencesOfTransaction(id).map { it.id } + PrepaidPlan.decode(db.ledger().transaction(id)?.prepaidPlan).map { it.paymentId }
    }

    private fun payload(change: OutboxEntity): JsonObject = runCatching { Json.parseToJsonElement(change.payload) as JsonObject }.getOrDefault(JsonObject(emptyMap()))

    private fun field(change: OutboxEntity, key: String): String? = (payload(change)[key] as? JsonPrimitive)?.contentOrNull

    /** BR-TRX-028: the debit card of a movement may no longer exist, so nothing depends on it. */
    private fun texts(element: JsonElement): Sequence<String> = when (element) {
        is JsonNull -> emptySequence()
        is JsonPrimitive -> sequenceOf(element.content)
        is JsonArray -> element.asSequence().flatMap(::texts)
        is JsonObject -> element.asSequence().filter { it.key != "debitCardId" }.flatMap { texts(it.value) }
    }

    private companion object {
        const val ACCOUNT = "account:"
        const val POCKET = "pocket:"
        const val DEBT = "debt:"
        const val CONFIRM = "ConfirmOccurrence"
        const val PAY_CARD = "PayCard"
        const val SAY_STATEMENT = "SayCardStatement"
        val MOVEMENT_KEYS = listOf("transactionId", "transferId", "interestId", "insuranceId")
        /** The changes whose movements, all of them, exist because of them. */
        val RECORDS = Regex("RecordTransaction|RecordCardCashback|RefundExpense|PrepayOccurrences|ConfirmOccurrence|PayCard|CreateDebt|AddDebtRecord")
        val CREATES = Regex("Create.+|RecordTransaction|RecordCardCashback|RefundExpense|AddDebtRecord|AddShoppingItem|ShareWithPerson")
    }
}
