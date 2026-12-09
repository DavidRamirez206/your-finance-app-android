package com.yourfinanceapp.app.core.sync

import androidx.room.withTransaction
import com.yourfinanceapp.app.core.RuleStop
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.OutboxEntity
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.JointAccounts
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.util.UUID
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Marks work that only checks a change and captures its command for the server: nothing stays written. */
object OnlineWrite : AbstractCoroutineContextElement(Key) {
    object Key : CoroutineContext.Key<OnlineWrite>
}

/**
 * BR-ACC-020: a joint account is never written on the device first. Outside an online write, a change
 * that touches one is refused before anything is stored or queued.
 */
suspend fun AppDatabase.requireWritable(accountIds: Collection<String?>) {
    if (currentCoroutineContext()[OnlineWrite.Key] != null) return
    if (accountIds.filterNotNull().any { sharing().isJoint(it) }) throw RuleStop(JointAccounts.ONLINE_RULE, "online_only")
}

/** BR-ACC-021, BR-ACC-024: only its author changes a transaction of a joint account; nobody one of a deleted user. */
fun requireAuthor(transaction: TransactionEntity) {
    val author = if (transaction.authorKnown) transaction.recordedBy ?: ME else null
    (JointAccounts.checkAuthor(author, ME) as? RuleResult.Rejected)?.let { throw RuleStop(it) }
}

private const val ME = "me"

/**
 * Changes that need the server (BR-XCT-009, DEC-128): groups, shared lists and joint accounts. The command
 * is sent now and nothing is kept for later; the device learns the outcome from the download that follows.
 * Offline, it is refused at once. Changes still waiting in the outbox go first, in their order, so the
 * server knows everything the command builds on (BR-XCT-005).
 */
class OnlineCommands(
    private val db: AppDatabase,
    private val api: CommandApi,
    private val uploader: OutboxUploader,
    private val clock: ServerClock,
    private val isOnline: () -> Boolean,
    private val refresh: suspend () -> Unit,
) {
    /** One command with [payload], sent to [path]. */
    suspend fun send(type: String, entityId: String, payload: JsonObject, path: String = COMMANDS): SocialAnswer<Unit> =
        guardedSuspend("online.$type", SocialAnswer.NoConnection) {
            ready()?.let { return@guardedSuspend it }
            val time = clock.now()
            val command = OutboxEntity(
                commandId = UUID.randomUUID().toString(), type = type, entityId = entityId, payload = payload.toString(),
                recordedAt = time.instant.toEpochMilli(), recordedZone = time.zone,
            )
            deliver(listOf(command), path) ?: SocialAnswer.Done(Unit)
        }

    /**
     * Runs [change], a use case that writes on the device and queues its commands, with every check it
     * makes; rolls it back and sends those commands to [path] instead (ADR-0027).
     */
    suspend fun <T> sendChange(path: String, change: suspend () -> RuleResult<T>): SocialAnswer<T> =
        guardedSuspend("online.change", SocialAnswer.NoConnection) {
            ready()?.let { return@guardedSuspend it }
            val captured = capture(change)
            when (val result = captured.result) {
                is RuleResult.Rejected -> SocialAnswer.Refused(result.violation.ruleId, result.violation.detail)
                is RuleResult.Ok -> deliver(captured.commands, path) ?: SocialAnswer.Done(result.value)
            }
        }

    /** Null when the command can be sent now. */
    private suspend fun ready(): SocialAnswer<Nothing>? = when {
        !isOnline() -> SocialAnswer.Offline
        uploader.upload() != UploadOutcome.DONE -> SocialAnswer.Refused(PENDING_RULE, "pending")
        else -> null
    }

    /** Null when every command was accepted; the device then downloads what changed. */
    private suspend fun deliver(commands: List<OutboxEntity>, path: String): SocialAnswer<Nothing>? {
        var failure: SocialAnswer<Nothing>? = null
        for (command in commands) {
            failure = when (val answer = api.send(command, path)) {
                CommandResult.Accepted -> null
                is CommandResult.Rejected -> SocialAnswer.Refused(answer.ruleId, answer.messageKey?.split('.')?.takeIf { it.size > 2 }?.last().orEmpty())
                is CommandResult.TechnicalFailure -> SocialAnswer.NoConnection
            }
            if (failure != null) break
        }
        // A failed download is repaired by the next sync: the change is on the server already.
        guardedSuspend("online.refresh", Unit) { refresh() }
        return failure
    }

    private class Captured(val result: RuleResult<*>, val commands: List<OutboxEntity>) : RuntimeException()

    private class Capture<T>(val result: RuleResult<T>, val commands: List<OutboxEntity>)

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T> capture(change: suspend () -> RuleResult<T>): Capture<T> = try {
        withContext(OnlineWrite) {
            db.withTransaction {
                val queued = db.outbox().all().map { it.position }.toSet()
                val result = change()
                throw Captured(result, db.outbox().all().filter { it.position !in queued })
            }
        }
    } catch (e: Captured) {
        Capture(e.result as RuleResult<T>, e.commands)
    }

    companion object {
        const val COMMANDS = "/v1/commands"

        /** BR-XCT-005: earlier changes are still waiting or stopped; they go first. */
        const val PENDING_RULE = "BR-XCT-005"

        fun jointAccount(accountId: String) = "/v1/joint-accounts/$accountId/transactions"
    }
}
