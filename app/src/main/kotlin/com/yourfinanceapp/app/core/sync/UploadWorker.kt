package com.yourfinanceapp.app.core.sync

import com.yourfinanceapp.app.settings.domain.SettingsUseCases
import com.yourfinanceapp.app.core.guardedSuspend
import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.yourfinanceapp.app.auth.EndedSession
import com.yourfinanceapp.app.core.guarded
import com.yourfinanceapp.app.currencies.domain.CurrencyRefresher
import com.yourfinanceapp.app.notifications.domain.NotificationSync
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.concurrent.TimeUnit

/** Uploads pending changes and downloads the server's when there is a connection; waits longer after each technical failure. */
@HiltWorker
class UploadWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val uploader: OutboxUploader,
    private val downloader: ChangeDownloader,
    private val currencies: CurrencyRefresher,
    private val notifications: NotificationSync,
    private val settings: SettingsUseCases,
    private val ended: EndedSession,
) : CoroutineWorker(context, parameters) {

    // An unexpected exception (a row the app cannot read, a full disk) is tried again with back-off instead of
    // ending the sync for good.
    override suspend fun doWork(): Result {
        turn.begin()
        try {
            return work()
        } finally {
            // Asked for meanwhile: a fresh one, whatever this one ended in.
            if (turn.end()) start(applicationContext)
        }
    }

    private suspend fun work(): Result = guarded("sync", Result.retry()) {
        // BR-AUT-017: the changes wait untouched for their user, who starts a sync by signing in.
        if (ended.userId.value != null) return@guarded Result.success()
        // DEC-187: a fresh start (the app opened, a new change, the connection back), not a back-off retry,
        // gives a change stopped by technical failures another round of attempts.
        if (runAttemptCount == 0) guardedSuspend("resume stopped uploads", Unit) { uploader.resumeTechnical() }
        // Starting the app asks for a sync more than once while the database opens: one is enough.
        turn.covers()
        sync()
    }

    private suspend fun sync(): Result = when (uploader.upload()) {
        UploadOutcome.RETRY -> Result.retry()
        // After the uploads, and also while a stopped change waits for the user, bring what changed on the server.
        // Then the user's currencies and their latest rates, kept for offline conversions (FR-CUR-004), the
        // notification settings, and this device's registration for pushes (ADR-0012). The search keys of the
        // default categories follow their names in the app's language (BR-XCT-012).
        UploadOutcome.DONE, UploadOutcome.BLOCKED -> when (bring()) {
            Download.DONE -> if (notifications.refreshPreferences() && notifications.registerDevice()) Result.success() else Result.retry()
            Download.LATER -> Result.retry()
            // Trying again would wake the phone for nothing (ADR-0029).
            Download.NOBODY -> Result.success()
        }
    }

    private suspend fun bring(): Download = coroutineScope {
        val first = downloader.isFirst()
        // DEC-322: the first time on this phone the rates come beside the data, so the home is whole when it is shown.
        val rates = if (first) async { currencies.refresh() } else null
        val brought = downloader.bring()
        if (brought != Download.DONE) return@coroutineScope brought
        val named = guardedSuspend("names in the language", false) { settings.restore(); settings.refreshNames(); true }
        val converted = rates?.await() ?: currencies.refresh()
        // What the user has is here, also when the rates could not come yet.
        if (first) downloader.arrived()
        if (named && converted) Download.DONE else Download.LATER
    }

    companion object {
        private const val NAME = "upload-outbox"
        private val turn = SyncTurn()

        /**
         * Called after every local change, at app start and on "sync now"; one sync at a time ([SyncTurn]). A new call
         * replaces a sync that waits out the back-off of earlier failures (up to hours), so a change or a
         * request of the user is never stuck behind it; a running one ends first and another follows it.
         */
        fun schedule(context: Context) {
            if (!turn.ask()) start(context)
        }

        private fun start(context: Context) {
            val request = OneTimeWorkRequestBuilder<UploadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, request)
        }

        /** Whether no sync is running: the last one ended, or the next one waits for the connection or for its turn after a failure. */
        fun observeIdle(context: Context): Flow<Boolean> =
            WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(NAME).map { all -> all.none { it.state == WorkInfo.State.RUNNING } }
    }
}
