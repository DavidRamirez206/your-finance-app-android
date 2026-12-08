package com.yourfinanceapp.app

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.yourfinanceapp.app.core.sync.UploadWorker
import com.yourfinanceapp.app.notifications.push.PushChannel
import com.yourfinanceapp.app.planned.domain.HorizonWorker
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class YourFinanceApplication : Application(), Configuration.Provider {
    @Inject lateinit var workerFactory: HiltWorkerFactory

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        // ADR-0012: pushes arrive on this channel.
        PushChannel.create(this)
        // Changes made while the app was closed or offline are uploaded as soon as there is a connection.
        UploadWorker.schedule(this)
        // ADR-0024: occurrences up to the horizon, also when no occurrence was confirmed or skipped for a while.
        HorizonWorker.schedule(this)
    }
}
