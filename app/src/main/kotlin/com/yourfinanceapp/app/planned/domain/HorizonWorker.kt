package com.yourfinanceapp.app.planned.domain

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.yourfinanceapp.app.core.guarded
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/** ADR-0024: completes the horizon of planned payments when the app opens, with or without a connection. */
@HiltWorker
class HorizonWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val plannedPayments: PlannedPaymentUseCases,
) : CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result = guarded("horizon", Result.retry()) {
        plannedPayments.completeHorizon()
        Result.success()
    }

    companion object {
        private const val NAME = "planned-payments-horizon"

        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<HorizonWorker>().build())
        }
    }
}
