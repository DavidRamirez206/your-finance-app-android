package com.yourfinanceapp.app.core.crash

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.crashlytics.FirebaseCrashlytics

/** Firebase Crashlytics (ADR-0019); without a Firebase configuration nothing is reported. */
class CrashlyticsSink(private val context: Context) : CrashSink {
    private fun crashlytics(): FirebaseCrashlytics? = if (FirebaseApp.getApps(context).isEmpty()) null else FirebaseCrashlytics.getInstance()

    override fun enabled(on: Boolean) {
        crashlytics()?.isCrashlyticsCollectionEnabled = on
    }

    override fun key(name: String, value: String) {
        crashlytics()?.setCustomKey(name, value)
    }
}
