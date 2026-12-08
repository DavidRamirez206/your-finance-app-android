package com.yourfinanceapp.app.core.sync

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
) : CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result = when (uploader.upload()) {
        UploadOutcome.RETRY -> Result.retry()
        // After the uploads, and also while a stopped change waits for the user, bring what changed on the server.
        // Then the user's currencies and their latest rates, kept for offline conversions (FR-CUR-004), the
        // notification settings, and this device's registration for pushes (ADR-0012).
        UploadOutcome.DONE, UploadOutcome.BLOCKED ->
            if (downloader.download() && currencies.refresh() && notifications.refreshPreferences() && notifications.registerDevice()) Result.success() else Result.retry()
    }

    companion object {
        private const val NAME = "upload-outbox"

        /** Called after every local change and at app start; one upload chain at a time. */
        fun schedule(context: Context) {
            val request = OneTimeWorkRequestBuilder<UploadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}
