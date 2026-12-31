package com.yourfinanceapp.app.core.sync

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.yourfinanceapp.app.core.guarded
import java.util.concurrent.TimeUnit

/**
 * When the device syncs (FR-XCT-012, ADR-0029): when the app comes to the foreground, when the server
 * sends a change notice, after uploading its own changes (in [UploadWorker]) and, as a safety net, every
 * 12 hours. Nothing else asks the server for changes: there is no polling.
 */
object SyncTriggers {
    /** The `type` of the server's change notice: a data message without text (BR-NOT-008). */
    const val CHANGE_NOTICE = "changes"

    const val SAFETY_INTERVAL_HOURS = 12L
    const val SAFETY_SYNC = "safety-sync"

    /** A change notice is never shown to the user; it only starts a sync. */
    fun isChangeNotice(data: Map<String, String>): Boolean = data["type"] == CHANGE_NOTICE

    /** Registers the 12-hour safety sync once; calling it again keeps the schedule it has. */
    fun scheduleSafetySync(context: Context) {
        val request = PeriodicWorkRequestBuilder<SafetySyncWorker>(SAFETY_INTERVAL_HOURS, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(SAFETY_SYNC, ExistingPeriodicWorkPolicy.KEEP, request)
    }
}

/** Every 12 hours, the same sync as any other trigger: a notice that never arrived is repaired here. */
class SafetySyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = guarded("safety sync", Result.success()) {
        UploadWorker.schedule(applicationContext)
        Result.success()
    }
}

/** The app came to the foreground: what changed while it was away is downloaded, with the latest rates the server stored (DEC-179). */
class ForegroundSync(private val context: Context) : DefaultLifecycleObserver {
    override fun onStart(owner: LifecycleOwner) {
        guarded("foreground sync", Unit) { UploadWorker.schedule(context) }
    }
}

/** ADR-0039: the live socket is open exactly while the app is in the foreground. */
class LiveSocketKeeper(private val socket: () -> LiveSocket) : DefaultLifecycleObserver {
    override fun onStart(owner: LifecycleOwner) {
        guarded("live socket start", Unit) { socket().start() }
    }

    override fun onStop(owner: LifecycleOwner) {
        guarded("live socket stop", Unit) { socket().stop() }
    }
}
