package com.yourfinanceapp.app.core.di

import androidx.annotation.Keep
import com.yourfinanceapp.app.auth.PasswordAuth
import com.yourfinanceapp.app.auth.PasswordAuthState
import com.yourfinanceapp.app.auth.SignOut
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.sync.ChangeDownloader
import com.yourfinanceapp.app.core.sync.OutboxUploader
import com.yourfinanceapp.app.tags.domain.TagUseCases
import com.yourfinanceapp.rules.RuleResult
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject

/**
 * The smoke test of the minified build reaches the app only through this facade, kept by name with plain
 * types, so it tests the app as R8 left it: starting, signing in, syncing and one write.
 */
@Keep
class SmokeChecks @Inject constructor(
    private val db: AppDatabase,
    private val auth: PasswordAuth,
    private val downloader: ChangeDownloader,
    private val uploader: OutboxUploader,
    private val tags: TagUseCases,
    private val signOut: SignOut,
) {
    /** Opens the encrypted database and answers how many changes wait to be uploaded. */
    suspend fun waitingChanges(): Int = db.outbox().count()

    /** True when the account signed in and has its profile. */
    suspend fun signIn(email: String, password: String): Boolean = auth.signIn(email, password) is PasswordAuthState.SignedIn

    suspend fun download(): Boolean = downloader.download()

    /** Creates a tag, uploads it, deletes it and uploads that; true when nothing is left waiting. */
    suspend fun writeTagAndRemoveIt(name: String): Boolean {
        val created = tags.create(name, "#2E7D32") as? RuleResult.Ok ?: return false
        uploader.upload()
        if (db.outbox().count() != 0) return false
        if (tags.delete(created.value) !is RuleResult.Ok) return false
        uploader.upload()
        return db.outbox().count() == 0
    }

    suspend fun signOut() {
        signOut.request(confirmed = true)
    }
}

@Keep
@EntryPoint
@InstallIn(SingletonComponent::class)
interface SmokeEntryPoint {
    fun smoke(): SmokeChecks
}
