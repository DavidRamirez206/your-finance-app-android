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
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.yourfinanceapp.app.auth.EndedSession
import com.yourfinanceapp.app.core.guarded
import com.yourfinanceapp.app.currencies.domain.CurrencyRefresher
import com.yourfinanceapp.app.notifications.domain.NotificationSync
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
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
    override suspend fun doWork(): Result = guarded("sync", Result.retry()) {
        // BR-AUT-017: the changes wait untouched for their user, who starts a sync by signing in.
        if (ended.userId.value != null) return@guarded Result.success()
        // DEC-187: a fresh start (the app opened, a new change, the connection back), not a back-off retry,
        // gives a change stopped by technical failures another round of attempts.
        if (runAttemptCount == 0) guardedSuspend("resume stopped uploads", Unit) { uploader.resumeTechnical() }
        sync()
    }

    private suspend fun sync(): Result = when (uploader.upload()) {
        UploadOutcome.RETRY -> Result.retry()
        // After the uploads, and also while a stopped change waits for the user, bring what changed on the server.
        // Then the user's currencies and their latest rates, kept for offline conversions (FR-CUR-004), the
        // notification settings, and this device's registration for pushes (ADR-0012). The search keys of the
        // default categories follow their names in the app's language (BR-XCT-012).
        UploadOutcome.DONE, UploadOutcome.BLOCKED ->
            if (downloader.download() && guardedSuspend("names in the language", false) { settings.restore(); settings.refreshNames(); true } && currencies.refresh() && notifications.refreshPreferences() && notifications.registerDevice()) Result.success() else Result.retry()
    }

    companion object {
        private const val NAME = "upload-outbox"

        /**
         * Called after every local change, at app start and on "sync now"; one sync at a time. A new call
         * replaces a sync that waits out the back-off of earlier failures (up to hours), so a change or a
         * request of the user is never stuck behind it. Replacing a running sync is safe: commands are
         * idempotent by command id (ADR-0002) and every download page is applied in one transaction.
         */
        fun schedule(context: Context) {
            val request = OneTimeWorkRequestBuilder<UploadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
