package com.yourfinanceapp.app.core.sync

import com.yourfinanceapp.app.core.db.OutboxDao
import com.yourfinanceapp.app.core.db.OutboxEntity
import com.yourfinanceapp.app.core.time.RecordedTime
import kotlinx.serialization.json.JsonObject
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

/** The signed-in user's ID token, or null while nobody is signed in (ADR-0010). */
fun interface TokenSource {
    suspend fun idToken(): String?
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
        dao.insert(
            OutboxEntity(
                commandId = UUID.randomUUID().toString(),
                type = type,
                entityId = entityId,
                payload = payload.toString(),
                recordedAt = time.instant.toEpochMilli(),
                recordedZone = time.zone,
            ),
        )
}
