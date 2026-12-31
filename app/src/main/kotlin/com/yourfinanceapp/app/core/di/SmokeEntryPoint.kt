package com.yourfinanceapp.app.core.di

import android.content.Context
import androidx.annotation.Keep
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.yourfinanceapp.app.auth.PasswordAuth
import com.yourfinanceapp.app.auth.PasswordAuthState
import com.yourfinanceapp.app.auth.SignOut
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.sync.UploadWorker
import com.yourfinanceapp.app.planned.domain.HorizonWorker
import com.yourfinanceapp.app.tags.domain.TagUseCases
import com.yourfinanceapp.rules.RuleResult
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/**
 * The smoke test of the minified build reaches the app only through this facade, kept by name with plain
 * types, so it tests the app as R8 left it: starting, its work in the background, signing in, syncing and one write.
 * What the app does in the background is done in the background here too: that is where what R8 took away is missed.
 */
@Keep
class SmokeChecks @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val auth: PasswordAuth,
    private val tags: TagUseCases,
    private val signOut: SignOut,
) {
    /** Opens the encrypted database and answers how many changes wait to be uploaded. */
    suspend fun waitingChanges(): Int = db.outbox().count()

    /** True when WorkManager takes a one-time work to its end, as the synchronization is. */
    suspend fun worksInTheBackground(): Boolean {
        val work = OneTimeWorkRequestBuilder<HorizonWorker>().build()
        val works = WorkManager.getInstance(context)
        works.enqueue(work)
        return withTimeoutOrNull(PATIENCE) { works.getWorkInfoByIdFlow(work.id).first { it.state.isFinished } }?.state == WorkInfo.State.SUCCEEDED
    }

    /** True when the account signed in and has its profile. */
    suspend fun signIn(email: String, password: String): Boolean = auth.signIn(email, password) is PasswordAuthState.SignedIn

    /** The first download, by the synchronization the app starts after signing in; true when all of it arrived. */
    suspend fun download(): Boolean {
        UploadWorker.schedule(context)
        return withTimeoutOrNull(PATIENCE) { db.sync().observe().first { it?.complete == true } } != null
    }

    /** Creates a tag and deletes it; true when the synchronization the app starts after a change uploaded each one. */
    suspend fun writeTagAndRemoveIt(name: String): Boolean {
        val created = tags.create(name, "#2E7D32") as? RuleResult.Ok ?: return false
        return uploaded() && tags.delete(created.value) is RuleResult.Ok && uploaded()
    }

    private suspend fun uploaded(): Boolean {
        UploadWorker.schedule(context)
        return withTimeoutOrNull(PATIENCE) { db.outbox().observeCount().first { it == 0 } } != null
    }

    suspend fun signOut() {
        signOut.request(confirmed = true)
    }

    private companion object {
        /** What each step may take, in milliseconds. */
        const val PATIENCE = 60_000L
    }
}

@Keep
@EntryPoint
@InstallIn(SingletonComponent::class)
interface SmokeEntryPoint {
    fun smoke(): SmokeChecks
}
