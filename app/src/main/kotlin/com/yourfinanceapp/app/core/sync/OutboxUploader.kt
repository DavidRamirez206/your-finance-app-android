package com.yourfinanceapp.app.core.sync

import com.yourfinanceapp.app.planned.domain.PendingInstallments
import com.yourfinanceapp.app.pockets.domain.PocketIncome
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.interest.PrepaidPlan
import androidx.room.withTransaction
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.remove
import com.yourfinanceapp.app.core.db.OutboxEntity
import com.yourfinanceapp.app.core.db.OutboxState
import com.yourfinanceapp.app.core.db.SyncState
import com.yourfinanceapp.app.core.db.SyncStateEntity
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** How an upload pass ended. */
enum class UploadOutcome {
    /** Nothing left to upload. */
    DONE,

    /** A technical failure: try again later, with a longer wait each time. */
    RETRY,

    /** The oldest command failed for good; the rest wait until the user retries or discards it. */
    BLOCKED,
}

/**
 * Uploads the outbox one command at a time, in the order the changes were made (BR-XCT-005). A
 * business rejection stops at once; a technical failure is retried up to [MAX_ATTEMPTS] times
 * (BR-XCT-006). Either way the following commands wait.
 */
class OutboxUploader(
    private val db: AppDatabase,
    private val api: CommandApi,
    private val notifier: SyncNotifier,
    /** Whether the device has internet now: tells "no connection" from "the server does not answer". */
    private val isOnline: () -> Boolean = { true },
) {

    suspend fun upload(): UploadOutcome {
        while (true) {
            val head = db.outbox().head() ?: return UploadOutcome.DONE
            if (head.state == OutboxState.FAILED) return UploadOutcome.BLOCKED
            when (val result = api.send(head)) {
                CommandResult.Accepted -> accepted(head)
                is CommandResult.Rejected -> {
                    failed(head.copy(failureRuleId = result.ruleId, failureMessageKey = result.messageKey))
                    notifier.rejected(head, result.ruleId, result.messageKey)
                    return UploadOutcome.BLOCKED
                }
                is CommandResult.TechnicalFailure -> {
                    val attempts = head.attempts + 1
                    if (attempts < MAX_ATTEMPTS) {
                        db.outbox().update(head.copy(attempts = attempts))
                        return UploadOutcome.RETRY
                    }
                    failed(head.copy(attempts = attempts, failureRuleId = null, failureMessageKey = technicalKey(result.reason)))
                    notifier.uploadFailed(head)
                    return UploadOutcome.BLOCKED
                }
            }
        }
    }

    /**
     * DEC-187: a command stopped by technical failures only (the server unreachable, never a rule) goes back
     * to the queue with its attempts reset and its id kept; a rejected one stays for the user.
     */
    suspend fun resumeTechnical() {
        db.withTransaction {
            val head = db.outbox().head() ?: return@withTransaction
            if (head.state != OutboxState.FAILED || head.failureRuleId != null) return@withTransaction
            db.outbox().update(head.copy(state = OutboxState.PENDING, attempts = 0, failureMessageKey = null))
            mark(head.entityId, SyncState.PENDING)
        }
    }

    /**
     * The user asks to try a stopped command again (BR-XCT-005). After a technical failure it keeps its id:
     * the server may have applied it and answers the same id only once. After a rejection the server
     * applied nothing and keeps answering that id with the same rejection, so it goes as a new command.
     */
    suspend fun retry(position: Long) {
        db.withTransaction {
            val command = db.outbox().byPosition(position) ?: return@withTransaction
            if (command.state != OutboxState.FAILED) return@withTransaction
            val id = if (command.failureRuleId != null) UUID.randomUUID().toString() else command.commandId
            db.outbox().update(command.copy(commandId = id, state = OutboxState.PENDING, attempts = 0, failureRuleId = null, failureMessageKey = null))
            mark(command.entityId, SyncState.PENDING)
        }
    }

    /** DEC-286: the changes that would be given up with the stopped one at [position], in their order; null when it is not stopped. */
    suspend fun givenUpWith(position: Long): List<OutboxEntity>? = db.withTransaction {
        val command = db.outbox().byPosition(position)?.takeIf { it.state == OutboxState.FAILED } ?: return@withTransaction null
        Dependents(db).of(command, db.outbox().all())
    }

    /**
     * The user gives up a stopped change (BR-XCT-005) and, with it, the ones that cannot be made without it: [shown], the
     * positions the user saw before accepting. When they are no longer those, nothing is given up and it returns false
     * (DEC-286). What only this device had is removed at once; anything else returns to what the server has when the
     * device reloads its data, as soon as nothing is left waiting.
     */
    suspend fun discard(position: Long, shown: Collection<Long> = emptyList()): Boolean = db.withTransaction {
        val dependents = givenUpWith(position) ?: return@withTransaction false
        if (dependents.map { it.position }.toSet() != shown.toSet()) return@withTransaction false
        // The last one first: each finds what it had when it was made.
        for (command in (listOf(db.outbox().byPosition(position)!!) + dependents).reversed()) {
            db.outbox().delete(command.position)
            undo(command)
        }
        db.sync().save((db.sync().get() ?: SyncStateEntity()).copy(resyncNeeded = true))
        true
    }

    private suspend fun undo(command: OutboxEntity) {
        when (command.type) {
            // Debt movements: the movement goes like a transaction; the debt or record returns when the device reloads.
            "CreateDebt", "AddDebtRecord" -> {
                takeBack(command.entityId)
                db.debts().recordOf(command.entityId)?.let { db.debts().deleteRecord(it.id) }
                (db.debts().debtCreatedBy(command.entityId) ?: db.debts().debt(command.entityId))?.let { db.debts().delete(it.id) }
                forgetPlan(command.entityId)
            }
            "RecordTransaction", "RecordCardCashback" -> {
                takeBack(command.entityId)
                PocketIncome(db).forget(command.entityId)
                forgetPlan(command.entityId)
            }
            "PrepayOccurrences", "RefundExpense" -> {
                val movement = db.ledger().transaction(command.entityId)
                val prepaid = PrepaidPlan.decode(movement?.prepaidPlan)
                // BR-TRX-031: the expense counts whole again.
                if (command.type == "RefundExpense") movement?.originRef?.let { db.ledger().transaction(it) }?.let { db.ledger().updateTransactionRow(it.copy(refundedMinor = it.refundedMinor - movement.amountMinor)) }
                takeBack(command.entityId)
                db.debts().recordOf(command.entityId)?.let { db.debts().deleteRecord(it.id) }
                prepaid?.let { PendingInstallments(db).restore(it) }
            }
            "ConfirmOccurrence" -> {
                // In reverse order: the insurance, the interest, then the principal.
                for (transaction in db.ledger().installmentTransactions(command.entityId).reversed()) {
                    takeBack(transaction.id)
                    PocketIncome(db).forget(transaction.id)
                    // The repayment of a bank loan: what it owes returns when the device reloads.
                    db.debts().recordOf(transaction.id)?.let { db.debts().deleteRecord(it.id) }
                }
                db.plans().occurrence(command.entityId)?.let { db.plans().upsertOccurrence(it.copy(state = "pending", transactionId = null)) }
            }
            "MovePocketMoney" -> {
                val move = (Json.parseToJsonElement(command.payload).jsonObject["id"] as? JsonPrimitive)?.let { db.pockets().move(it.content) } ?: return
                db.pockets().pocket(move.pocketId)?.let { db.pockets().upsert(it.copy(amountMinor = maxOf(0, it.amountMinor - move.deltaMinor))) }
                db.pockets().deleteMove(move.id)
            }
            "CreateAccount" -> {
                db.ledger().deleteEntriesOfAccount(command.entityId)
                db.ledger().deleteAccount(command.entityId)
            }
            "CreatePocket" -> db.pockets().remove(command.entityId)
            // What had no installments has them no more; the plans that changed return when the device reloads.
            "DeferCardDebt" -> (Json.parseToJsonElement(command.payload).jsonObject["id"] as? JsonPrimitive)?.let { forget(it.content) }
            "PutInInstallments" -> {
                forget(putInInstallments(command.payload) ?: return)
                // The purchase is in one installment again, as it was recorded.
                db.ledger().transaction(command.entityId)?.let { db.ledger().updateTransactionRow(it.copy(installments = 1, interestFree = false, interestInOne = false)) }
            }
        }
    }

    /** The installments of what was given up go with it. */
    private suspend fun forgetPlan(originId: String) = forget(PlanIds.forTransaction(originId))

    private suspend fun forget(planId: String) {
        val payment = PlanIds.payment(planId)
        db.plans().deleteOccurrencesOf(payment)
        db.plans().deletePayment(payment)
    }

    /** The movement leaves the device: its accounts, and what they held after each later movement, are as if it never was. */
    private suspend fun takeBack(transactionId: String) {
        for (entry in db.ledger().activeEntries(transactionId)) {
            val account = db.ledger().account(entry.accountId) ?: continue
            db.ledger().setBalance(account.id, account.balanceMinor - entry.deltaMinor, account.lastSequence)
            db.ledger().shiftBalancesAfter(account.id, entry.sequence, -entry.deltaMinor)
        }
        db.ledger().deleteEntriesOfTransaction(transactionId)
        db.ledger().deleteTags(transactionId)
        db.ledger().deleteTransactionRow(transactionId)
    }

    private suspend fun accepted(command: OutboxEntity) {
        db.withTransaction {
            db.outbox().delete(command.position)
            // The row is in step with the server once none of its changes is waiting.
            if (db.outbox().pendingFor(command.entityId) == 0) mark(command.entityId, SyncState.SYNCED)
        }
    }

    /** The cause of a technical failure, as the user is told it: connection, server, session or answer. */
    private fun technicalKey(reason: String): String = when {
        reason == "network" -> if (isOnline()) SERVER_UNREACHABLE else NO_CONNECTION
        reason == "signed_out" -> SIGNED_OUT
        reason.startsWith("http_5") -> SERVER_ERROR
        else -> UNEXPECTED_ANSWER
    }

    private suspend fun failed(command: OutboxEntity) {
        db.withTransaction {
            db.outbox().update(command.copy(state = OutboxState.FAILED))
            mark(command.entityId, SyncState.FAILED)
        }
    }

    private suspend fun mark(entityId: String, state: SyncState) {
        db.ledger().setAccountSync(entityId, state)
        db.ledger().setTransactionSync(entityId, state)
        // The two transactions of an installment go together: by their occurrence, or by one of them.
        db.ledger().setTransactionSyncByOrigin(entityId, state)
        db.ledger().setSiblingSync(entityId, state)
    }

    companion object {
        /** BR-XCT-006. */
        const val MAX_ATTEMPTS = 5
        const val UPLOAD_FAILED = "error.upload_failed"
        const val NO_CONNECTION = "error.upload_failed.no_connection"
        const val SERVER_UNREACHABLE = "error.upload_failed.server_unreachable"
        const val SERVER_ERROR = "error.upload_failed.server_error"
        const val SIGNED_OUT = "error.upload_failed.signed_out"
        const val UNEXPECTED_ANSWER = "error.upload_failed.unexpected_answer"
    }
}
