package com.yourfinanceapp.app.settings.domain

import androidx.room.withTransaction
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.SyncStateEntity
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.net.ApiAnswer
import com.yourfinanceapp.app.core.net.ApiClient

/** What to delete: all data, keeping the profile (FR-SET-009), or the profile too (FR-SET-010). */
enum class DeletionScope(val code: String) { DATA("data"), PROFILE("profile") }

/** The outcome of signing in again just before deleting (BR-SET-008, DEC-094). */
/** OTHER_ACCOUNT: a Google user chose a Google account that is not theirs (BR-AUT-016). */
enum class SignInAgain { OK, WRONG_PASSWORD, CANCELLED, OTHER_ACCOUNT }

sealed interface DeletionResult {
    data object Done : DeletionResult

    /** No connection: nothing was asked and nothing deleted (BR-SET-008). */
    data object Offline : DeletionResult

    /** The password was wrong or the Google sign-in was cancelled: nothing deleted. */
    data class NotSignedInAgain(val outcome: SignInAgain) : DeletionResult

    /** The server found the sign-in older than 5 minutes (ADR-0025): sign in again and retry. */
    data object SignInExpired : DeletionResult

    /** The server could not be reached or failed: nothing deleted here. */
    data object Failed : DeletionResult
}

/** `POST /v1/account-deletion`; the HTTP status, or [ApiAnswer.NETWORK] without a connection. */
fun interface DeletionApi {
    suspend fun delete(scope: DeletionScope): Int
}

class HttpDeletionApi(private val api: ApiClient) : DeletionApi {
    override suspend fun delete(scope: DeletionScope): Int = api.post("/v1/account-deletion", """{"scope":"${scope.code}"}""").code
}

/**
 * Deleting all data or the profile (FR-SET-009, FR-SET-010, BR-SET-007, BR-SET-008, ADR-0020). Needs a
 * connection; the user signs in again first ([signInAgain]: email and password, or the Google account);
 * changes still waiting to be uploaded are discarded.
 */
class AccountDeletion(
    private val db: AppDatabase,
    private val api: DeletionApi,
    private val isOnline: () -> Boolean,
    private val download: suspend () -> Boolean,
    private val signOut: () -> Unit,
    private val lock: DeviceLock? = null,
) {
    suspend fun delete(scope: DeletionScope, signInAgain: suspend () -> SignInAgain): DeletionResult = guardedSuspend("settings.deletion", DeletionResult.Failed) {
        if (!isOnline()) return@guardedSuspend DeletionResult.Offline
        val signedIn = signInAgain()
        if (signedIn != SignInAgain.OK) return@guardedSuspend DeletionResult.NotSignedInAgain(signedIn)
        when (api.delete(scope)) {
            in 200..299 -> Unit
            403 -> return@guardedSuspend DeletionResult.SignInExpired
            else -> return@guardedSuspend DeletionResult.Failed
        }
        when (scope) {
            DeletionScope.DATA -> {
                // Pending changes are discarded; everything is downloaded again: the server's tombstones
                // remove the old rows and the default categories arrive (BR-SET-007).
                db.withTransaction {
                    db.outbox().deleteAll()
                    db.sync().save((db.sync().get() ?: SyncStateEntity()).copy(resyncNeeded = true))
                }
                guardedSuspend("deletion download", false) { download() }
            }
            DeletionScope.PROFILE -> {
                db.clearAllTables()
                lock?.turnOff()
                signOut()
            }
        }
        return@guardedSuspend DeletionResult.Done
    }
}
