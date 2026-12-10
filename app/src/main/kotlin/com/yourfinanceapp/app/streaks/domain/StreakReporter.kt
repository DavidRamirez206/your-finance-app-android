package com.yourfinanceapp.app.streaks.domain

import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.streaks.data.StreakApi
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * DEC-158: tells the server of a real opening of the app, once per visit to the foreground, when the user is
 * signed in and, with the PIN or fingerprint lock on, after unlocking. An opening without a connection is told
 * when the connection comes while the app is still in the foreground. Nothing in the background calls it: the
 * safety sync, change notices and scheduled work never count for the streak.
 */
class StreakReporter(
    private val api: StreakApi,
    private val isOnline: () -> Boolean,
    /** The signed-in account, null when nobody is signed in. */
    private val account: () -> Any?,
    private val isLocked: () -> Boolean,
) {
    private val lock = Mutex()
    @Volatile private var foreground = false
    @Volatile private var told = false

    /** The personal streak as last answered by the server; null until the first answer of this run. */
    val current = kotlinx.coroutines.flow.MutableStateFlow<Int?>(null)

    /** The app came to the foreground. */
    suspend fun foreground() {
        foreground = true
        told = false
        tell()
    }

    /** The app went to the background: until the next visit, nothing is told. */
    fun background() {
        foreground = false
    }

    /** The user unlocked the app with the PIN or the fingerprint. */
    suspend fun unlocked() = tell()

    /** The connection came back. */
    suspend fun connected() = tell()

    /** The user just signed in: the opening counts now, not only at the next visit (DEC-158). */
    suspend fun signedIn() = tell()

    /** Asks the number again, without counting an opening (the home's refresh). */
    suspend fun refresh() {
        if (account() == null || !isOnline()) return
        val answer = guardedSuspend("streak read", null) { api.mine() }
        if (answer is SocialAnswer.Done) current.value = answer.value.current
    }

    private suspend fun tell() = lock.withLock {
        if (!foreground || told || account() == null || isLocked() || !isOnline()) return@withLock
        val answer = guardedSuspend("streak opening", null) { api.opened() }
        told = answer is SocialAnswer.Done
        if (answer is SocialAnswer.Done) current.value = answer.value.current
    }
}
