package com.yourfinanceapp.app.auth

import android.content.SharedPreferences
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.sync.TokenSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The user whose session ended without signing out (FR-AUT-016): the data and the waiting changes on this
 * device are still theirs. Null while the session is good. It survives the app being closed.
 */
class EndedSession(private val prefs: SharedPreferences) {
    private val current = MutableStateFlow(prefs.getString(KEY, null))
    val userId: StateFlow<String?> = current

    // Written before anything else goes on: a device that forgot it could mix two accounts.
    fun mark(userId: String) {
        prefs.edit().putString(KEY, userId).commit()
        current.value = userId
    }

    fun clear() {
        prefs.edit().remove(KEY).commit()
        current.value = null
    }

    companion object {
        const val FILE = "session"
        private const val KEY = "ended-user"
    }
}

/**
 * The token every part of the app uses. While an ended session waits for its user there is none, even with
 * another account already signed in at the identity provider, so nothing of one account is ever sent or
 * brought with the session of another (BR-AUT-017). Only the entry asks the provider directly.
 */
class SessionTokens(private val identity: TokenSource, private val ended: EndedSession) : TokenSource {
    override suspend fun idToken(): String? = if (ended.userId.value != null) null else identity.idToken()
    override suspend fun renewed(): String? = if (ended.userId.value != null) null else identity.renewed()
}

/**
 * What happens when the identity provider ends the session (FR-AUT-016, BR-AUT-017, DEC-274): the app goes
 * back to the sign-in and keeps the data and the waiting changes. The same user signing in continues where
 * they were; another one starts with nothing of the previous user.
 */
class SessionKeeper(
    private val db: AppDatabase,
    private val ended: EndedSession,
    private val signedIn: () -> Boolean,
    /** The phone stops showing and receiving the notifications of the account. */
    private val silence: suspend () -> Unit = {},
    /** Removes everything of the previous account from the device; false when it could not. */
    private val forget: suspend () -> Boolean,
) {
    private val one = Mutex()

    /** Nobody is signed in at the identity provider and the user did not ask for it. */
    suspend fun lost() {
        val marked = guardedSuspend("session.lost", false) {
            one.withLock {
                // Told late: someone is already back.
                if (signedIn()) return@withLock false
                val owner = db.profile().get()?.userId ?: return@withLock false
                if (ended.userId.value == owner) return@withLock false
                ended.mark(owner)
                true
            }
        }
        if (marked) guardedSuspend("session.silence", Unit) { silence() }
    }

    /**
     * [userId] signed in. False when the data of another account is still here and could not be removed: then
     * nobody enters.
     */
    suspend fun entered(userId: String): Boolean = guardedSuspend("session.entered", false) {
        one.withLock {
            val owner = ended.userId.value ?: db.profile().get()?.userId
            if (owner != null && owner != userId && !forget()) return@withLock false
            ended.clear()
            true
        }
    }
}
