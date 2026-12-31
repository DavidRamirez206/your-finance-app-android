package com.yourfinanceapp.app

import com.yourfinanceapp.app.core.crash.CrashReporting
import com.yourfinanceapp.app.core.crash.CrashlyticsSink
import com.yourfinanceapp.app.core.sync.LiveSocketKeeper
import com.yourfinanceapp.app.streaks.data.StreakOpenings
import com.yourfinanceapp.app.streaks.domain.StreakReporter
import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.yourfinanceapp.app.core.Opening
import com.yourfinanceapp.app.core.guarded
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.sync.ForegroundSync
import com.yourfinanceapp.app.core.sync.SyncTriggers
import com.yourfinanceapp.app.core.sync.UploadWorker
import com.yourfinanceapp.app.notifications.domain.NoticeWatch
import com.yourfinanceapp.app.notifications.push.NoticeChannel
import com.yourfinanceapp.app.notifications.push.NotifyAccess
import com.yourfinanceapp.app.planned.domain.HorizonWorker
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@HiltAndroidApp
class YourFinanceApplication : Application(), Configuration.Provider {
    @Inject lateinit var workerFactory: HiltWorkerFactory
    // Made on the first signal, so the start-up never opens the database or the keystore for it.
    @Inject lateinit var streaks: dagger.Lazy<StreakReporter>
    @Inject lateinit var liveSocket: dagger.Lazy<com.yourfinanceapp.app.core.sync.LiveSocket>
    @Inject lateinit var database: dagger.Lazy<com.yourfinanceapp.app.core.db.AppDatabase>
    @Inject lateinit var widgets: dagger.Lazy<com.yourfinanceapp.app.widget.MoneyWidgets>

    @Inject lateinit var notices: dagger.Lazy<NoticeWatch>
    @Inject lateinit var access: dagger.Lazy<NotifyAccess>

    @Inject lateinit var identity: dagger.Lazy<com.yourfinanceapp.app.auth.FirebaseIdentity>
    @Inject lateinit var session: dagger.Lazy<com.yourfinanceapp.app.auth.SessionKeeper>

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        // ADR-0019: first, so every later failure is reported, scrubbed.
        guarded("crash reporting", Unit) { CrashReporting(CrashlyticsSink(this)).install(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE, BuildConfig.DEBUG) }
        // NFR-PERF-001: the encrypted database opens while the rest starts, away from the thread that draws.
        guarded("database", Unit) { CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { guardedSuspend("database", Unit) { database.get() } } }
        // Each start-up step on its own: one that fails is logged and retried at the next start, never a crash.
        // ADR-0012: every notification arrives on one of these channels.
        guarded("notification channels", Unit) { NoticeChannel.create(this) }
        // DEC-158: only a real opening counts for the streak: the foreground, unlocking, or the connection coming back while open. It waits
        // for nothing, so a glance at the app counts too.
        guarded("streak openings", Unit) { StreakOpenings.watch(this) { streaks.get() } }
        // ADR-0035: the launcher icon of the theme in use, and the mode the phone opens the app in, changed while the app is in the background.
        guarded("opening", Unit) {
            ProcessLifecycleOwner.get().lifecycle.addObserver(com.yourfinanceapp.app.ui.theme.OpeningKeeper(this) { database.get().preferences().get() })
        }
        // ADR-0041: the widgets show what changed as soon as the user leaves the app.
        guarded("widgets", Unit) { ProcessLifecycleOwner.get().lifecycle.addObserver(com.yourfinanceapp.app.widget.WidgetKeeper { widgets.get() }) }
        // NFR-PERF-001: the rest once the first screen is whole. What watches the app come and go is told where it is when it joins.
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch { Opening.app.over(); besideTheScreens() }
    }

    private fun besideTheScreens() {
        // FR-AUT-016: an ended session takes the app to the sign-in, and the widgets stop showing figures.
        guarded("session watch", Unit) {
            val work = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            identity.get().watch { work.launch { guardedSuspend("session lost", Unit) { session.get().lost(); widgets.get().refresh() } } }
        }
        // Changes made while the app was closed or offline are uploaded as soon as there is a connection.
        guarded("upload schedule", Unit) { UploadWorker.schedule(this) }
        // FR-XCT-012: a sync each time the app comes to the foreground, and every 12 hours as a safety net.
        guarded("foreground sync", Unit) { ProcessLifecycleOwner.get().lifecycle.addObserver(ForegroundSync(this)) }
        guarded("safety sync", Unit) { SyncTriggers.scheduleSafetySync(this) }
        // ADR-0044: the reminders and alerts of this phone, with or without a connection, for as long as its data changes.
        guarded("notices", Unit) {
            val work = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            work.launch { guardedSuspend("notice watch", Unit) { notices.get().run() } }
            ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    work.launch { guardedSuspend("notices", Unit) { access.get().refresh(); notices.get().look() } }
                }
            })
        }
        // ADR-0024: occurrences up to the horizon, also when no occurrence was confirmed or skipped for a while.
        guarded("horizon schedule", Unit) { HorizonWorker.schedule(this) }
        // ADR-0039: while the app is in the foreground, changes made by other people arrive at once.
        guarded("live socket", Unit) { ProcessLifecycleOwner.get().lifecycle.addObserver(LiveSocketKeeper { liveSocket.get() }) }
    }
}
