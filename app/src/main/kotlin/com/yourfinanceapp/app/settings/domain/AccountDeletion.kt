package com.yourfinanceapp.app.settings.domain

import com.yourfinanceapp.app.auth.SignOut
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.net.ApiAnswer
import com.yourfinanceapp.app.core.net.ApiClient

/** What to delete: all data, keeping the profile (FR-SET-009), or the profile too (FR-SET-010). */
enum class DeletionScope(val code: String) { DATA("data"), PROFILE("profile") }

/**
 * The outcome of signing in again, before deleting (BR-SET-008, DEC-094) or without the PIN (BR-SET-005).
 * OTHER_ACCOUNT: a Google user chose a Google account that is not theirs (BR-AUT-016).
 */
enum class SignInAgain { OK, WRONG_PASSWORD, CANCELLED, OTHER_ACCOUNT, OFFLINE, FAILED }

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
 * connection; the user signs in again first ([delete]'s `signInAgain`: email and password, or the Google
 * account). Once the server deleted, the session on this phone ends with everything it kept here, changes
 * still waiting included (DEC-222): what the server keeps comes back at the next sign-in.
 */
class AccountDeletion(
    private val api: DeletionApi,
    private val isOnline: () -> Boolean,
    private val signOut: SignOut,
) {
    @Volatile private var deleted: DeletionScope? = null

    /** What was deleted when the session just ended, so the sign-in says so; read once. */
    fun takeDeleted(): DeletionScope? = deleted.also { deleted = null }

    suspend fun delete(scope: DeletionScope, signInAgain: suspend () -> SignInAgain): DeletionResult = guardedSuspend("settings.deletion", DeletionResult.Failed) {
        if (!isOnline()) return@guardedSuspend DeletionResult.Offline
        val signedIn = signInAgain()
        if (signedIn != SignInAgain.OK) return@guardedSuspend DeletionResult.NotSignedInAgain(signedIn)
        when (api.delete(scope)) {
            in 200..299 -> Unit
            403 -> return@guardedSuspend DeletionResult.SignInExpired
            else -> return@guardedSuspend DeletionResult.Failed
        }
        deleted = scope
        signOut.request(confirmed = true)
        return@guardedSuspend DeletionResult.Done
    }
}
