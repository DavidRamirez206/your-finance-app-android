package com.yourfinanceapp.app.core.sync

import com.yourfinanceapp.app.core.db.OutboxDao
import com.yourfinanceapp.app.core.db.OutboxEntity
import com.yourfinanceapp.app.core.db.OutboxState
import com.yourfinanceapp.app.core.time.RecordedTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.util.UUID

/** Answer of the server to one command (ADR-0002). */
sealed interface CommandResult {
    /** Applied, now or in an earlier attempt. */
    data object Accepted : CommandResult

    /** A business rule stops it: retrying cannot help (BR-XCT-006). */
    data class Rejected(val ruleId: String, val messageKey: String?, val details: Map<String, String> = emptyMap()) : CommandResult

    /** No answer, a server error or no session: worth retrying. */
    data class TechnicalFailure(val reason: String) : CommandResult
}

/** Sends one command to `POST /v1/commands`. */
interface CommandApi {
    suspend fun send(command: OutboxEntity): CommandResult

    /** The same contract at another [path]: the online writes of a joint account (ADR-0027). */
    suspend fun send(command: OutboxEntity, path: String): CommandResult = send(command)
}

/**
 * The signed-in user's ID token, or null while nobody is signed in (ADR-0010). When it cannot be known, such
 * as without a connection, it fails with an [java.io.IOException]: that is not a session that ended.
 */
fun interface TokenSource {
    suspend fun idToken(): String?

    /** A token asked for again after the server refused the last one; null when there is none. */
    suspend fun renewed(): String? = null
}

/** Tells the user about uploads that stopped (FR-XCT-007); the notifications feature provides it. */
interface SyncNotifier {
    suspend fun rejected(command: OutboxEntity, ruleId: String, messageKey: String?)
    suspend fun uploadFailed(command: OutboxEntity)
}

/**
 * Queue of changes to upload. [enqueue] must run inside the same local transaction that writes the
 * change, so a change and its command exist together or not at all (ADR-0002).
 */
class Outbox(private val dao: OutboxDao) {
    suspend fun enqueue(type: String, entityId: String, payload: JsonObject, time: RecordedTime): Long =
        correctRejected(type, entityId, payload) ?: dao.insert(
            OutboxEntity(
                commandId = UUID.randomUUID().toString(),
                type = type,
                entityId = entityId,
                payload = payload.toString(),
                recordedAt = time.instant.toEpochMilli(),
                recordedZone = time.zone,
            ),
        )

    /**
     * BR-XCT-005, FR-XCT-007: something the server refused to create, such as an account whose name another phone
     * took, is corrected by changing it. The creation takes what the change says and goes again as a new command;
     * otherwise the change would wait forever behind it. Null when [type] changes nothing that was refused.
     */
    private suspend fun correctRejected(type: String, entityId: String, payload: JsonObject): Long? {
        if (!type.startsWith("Update")) return null
        val queued = dao.all().filter { it.entityId == entityId }
        val creation = queued.firstOrNull { it.type == type.replaceFirst("Update", "Create") && it.state == OutboxState.FAILED && it.failureRuleId != null } ?: return null
        // An earlier change of the same thing said less than this one.
        queued.filter { it.type == type }.forEach { dao.delete(it.position) }
        val whole = JsonObject(Json.parseToJsonElement(creation.payload).jsonObject + payload)
        dao.update(creation.copy(commandId = UUID.randomUUID().toString(), payload = whole.toString(), state = OutboxState.PENDING, attempts = 0, failureRuleId = null, failureMessageKey = null))
        return creation.position
    }

    /**
     * BR-XCT-005: a [type] command of [entityId] that the server rejected has not changed anything there, so
     * the user can still edit what it carries: its payload becomes [payload], and later commands of the same
     * row, which never left the device while it blocked the queue, are dropped because it now says
     * everything. Returns false when there is no such command: the edit is then a command of its own.
     */
    suspend fun amendRejected(type: String, entityId: String, payload: JsonObject): Boolean {
        val queued = dao.all().filter { it.entityId == entityId }
        val rejected = queued.firstOrNull { it.type == type && it.state == OutboxState.FAILED && it.failureRuleId != null } ?: return false
        dao.update(rejected.copy(payload = payload.toString()))
        queued.filter { it.position > rejected.position }.forEach { dao.delete(it.position) }
        return true
    }
}
