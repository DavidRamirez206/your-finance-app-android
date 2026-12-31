package com.yourfinanceapp.app.streaks.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.yourfinanceapp.app.core.guarded
import com.yourfinanceapp.app.streaks.domain.StreakReporter

/**
 * DEC-158: the device's signals of a real opening, for [StreakReporter]: the whole app coming to the foreground
 * or leaving it, the user unlocking, and the connection coming back. Workers and pushes have none of these.
 */
object StreakOpenings {
    fun watch(context: Context, reporter: () -> StreakReporter) {
        val app = ProcessLifecycleOwner.get().lifecycle
        app.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = guarded("streak foreground", Unit) { reporter().foreground() }
            override fun onStop(owner: LifecycleOwner) = guarded("streak background", Unit) { reporter().background() }
        })
        context.getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            // A process that only works in the background has no opening to tell.
            override fun onAvailable(network: Network) = guarded("streak connection", Unit) { if (app.currentState.isAtLeast(Lifecycle.State.STARTED)) reporter().connected() }
        })
    }
}
