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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.util.UUID
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Marks work that only checks a change and captures its command for the server: nothing stays written. */
object OnlineWrite : AbstractCoroutineContextElement(Key) {
    object Key : CoroutineContext.Key<OnlineWrite>
}

/** Whether the running change is only checked, or captured to be sent: nothing it writes stays. */
suspend fun inOnlineWrite(): Boolean = currentCoroutineContext()[OnlineWrite.Key] != null

/**
 * BR-ACC-020: a joint account is never written on the device first. Outside an online write, a change
 * that touches one is refused before anything is stored or queued.
 */
suspend fun AppDatabase.requireWritable(accountIds: Collection<String?>) {
    if (inOnlineWrite()) return
    if (accountIds.filterNotNull().any { sharing().isJoint(it) }) throw RuleStop(JointAccounts.ONLINE_RULE, "online_only")
}

/** BR-XCT-009: the rule of a change that needs the server, and why it was not made. */
const val ONLINE_CHANGE_RULE = "BR-XCT-009"
const val OFFLINE_REASON = "offline"

/** No answer came in time and nothing is queued; the screens offer to try again ([OnlineCommands.retry]). */
const val NOT_SAVED_REASON = "not_saved"

/** The answer of an online change as the result every use case gives, so the screens tell both the same way. */
fun <T> SocialAnswer<T>.asResult(): RuleResult<T> = when (this) {
    is SocialAnswer.Done -> RuleResult.ok(value)
    is SocialAnswer.Refused -> RuleResult.rejected(ruleId, reason)
    SocialAnswer.Offline -> RuleResult.rejected(ONLINE_CHANGE_RULE, OFFLINE_REASON)
    SocialAnswer.NoConnection -> RuleResult.rejected(ONLINE_CHANGE_RULE, NOT_SAVED_REASON)
}

/**
 * BR-ACC-020: [change] of [accountIds] goes to the server first when one of them is a joint account, and is
 * made on the device otherwise. Inside an online write it only runs, for its checks and its command.
 */
suspend fun <T> OnlineCommands?.throughJoint(db: AppDatabase, accountIds: suspend () -> List<String?>, change: suspend () -> RuleResult<T>): RuleResult<T> {
    // Without a sender the change runs as it is, and [requireWritable] refuses it.
    if (this == null || inOnlineWrite()) return change()
    val joint = guardedSuspend("joint.route", null) { accountIds().filterNotNull().firstOrNull { db.sharing().isJoint(it) } } ?: return change()
    return sendChange(OnlineCommands.jointAccount(joint), change).asResult()
}

/** BR-ACC-021, BR-ACC-024: only its author changes a transaction of a joint account; nobody one of a deleted user. */
fun requireAuthor(transaction: TransactionEntity) {
    val author = if (transaction.authorKnown) transaction.recordedBy ?: ME else null
    (JointAccounts.checkAuthor(author, ME) as? RuleResult.Rejected)?.let { throw RuleStop(it) }
}

private const val ME = "me"

/**
 * How long an online write is tried again by itself when no answer comes back (DEC-140): for at most
 * [windowMillis] since the first attempt, waiting [delaysMillis] between attempts.
 */
data class RetryPolicy(val windowMillis: Long = 20_000, val delaysMillis: List<Long> = listOf(1_000, 2_000, 4_000, 8_000))

/** What the screens show about online writes (DEC-140). */
sealed interface OnlineState {
    data object Idle : OnlineState

    /** A change is on its way, possibly being tried again: "Sending…". */
    data object Sending : OnlineState

    /** The last change got no answer in time and is not queued: "Not saved", with [OnlineCommands.retry]. */
    data object NotSaved : OnlineState
}

/**
 * Changes that need the server (BR-XCT-009, DEC-128): groups, shared lists and joint accounts. The command
 * is sent now and nothing is kept for later; the device learns the outcome from the download that follows.
 * Offline, it is refused at once. Changes still waiting in the outbox go first, in their order, so the
 * server knows everything the command builds on (BR-XCT-005).
 *
 * DEC-140: every command carries its own id, the idempotency key the server keeps the answer under. When
 * the connection drops halfway, the same command is sent again by itself for a short time ([RetryPolicy]):
 * if the server had already saved it, it answers the same and nothing is applied twice. When no answer
 * comes in time the change is not queued: [state] says it was not saved and [retry] sends the very same
 * commands again when the user asks.
 */
class OnlineCommands(
    private val db: AppDatabase,
    private val api: CommandApi,
    private val uploader: OutboxUploader,
    private val clock: ServerClock,
    private val isOnline: () -> Boolean,
    private val policy: RetryPolicy = RetryPolicy(),
    private val elapsedMillis: () -> Long = { System.nanoTime() / 1_000_000 },
    private val pause: suspend (Long) -> Unit = { delay(it) },
    private val refresh: suspend () -> Unit,
) {
    private class Unsent(val commands: List<OutboxEntity>, val path: String)

    private val current = MutableStateFlow<OnlineState>(OnlineState.Idle)
    private var unsent: Unsent? = null

    val state: StateFlow<OnlineState> = current

    /**
     * The user asks again for the change that was not saved: the same commands, with the same ids, so a
     * change the server did save is not applied twice.
     */
    suspend fun retry(): SocialAnswer<Unit> = guardedSuspend("online.retry", SocialAnswer.NoConnection) {
        val waiting = unsent ?: return@guardedSuspend SocialAnswer.Done(Unit)
        if (!isOnline()) return@guardedSuspend SocialAnswer.Offline
        deliver(waiting.commands, waiting.path) ?: SocialAnswer.Done(Unit)
    }

    /** The user gives up the change that was not saved; nothing of it stays. */
    fun giveUp() {
        unsent = null
        current.value = OnlineState.Idle
    }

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
        unsent = null
        current.value = OnlineState.Sending
        val started = elapsedMillis()
        var failure: SocialAnswer<Nothing>? = null
        var index = 0
        var attempt = 0
        while (index < commands.size && failure == null) {
            when (val answer = api.send(commands[index], path)) {
                CommandResult.Accepted -> {
                    index++
                    attempt = 0
                }
                is CommandResult.Rejected -> failure = SocialAnswer.Refused(answer.ruleId, answer.messageKey?.split('.')?.takeIf { it.size > 2 }?.last().orEmpty())
                is CommandResult.TechnicalFailure -> {
                    // The same command, with its id, after a short wait; never past the window.
                    val wait = policy.delaysMillis.getOrNull(attempt)
                    if (answer.reason != SIGNED_OUT && wait != null && elapsedMillis() - started + wait <= policy.windowMillis) {
                        pause(wait)
                        attempt++
                    } else {
                        unsent = Unsent(commands.drop(index), path)
                        failure = SocialAnswer.NoConnection
                    }
                }
            }
        }
        current.value = if (unsent == null) OnlineState.Idle else OnlineState.NotSaved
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

        /** Nobody is signed in: sending again cannot help. */
        private const val SIGNED_OUT = "signed_out"

        fun jointAccount(accountId: String) = "/v1/joint-accounts/$accountId/transactions"
    }
}
