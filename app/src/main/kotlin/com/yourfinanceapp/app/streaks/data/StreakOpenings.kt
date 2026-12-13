package com.yourfinanceapp.app.streaks.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.streaks.domain.StreakReporter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * DEC-158: the device's signals of a real opening, for [StreakReporter]: the whole app coming to the foreground
 * or leaving it, the user unlocking, and the connection coming back. Workers and pushes have none of these.
 */
object StreakOpenings {
    fun watch(context: Context, reporter: () -> StreakReporter) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        fun run(step: suspend () -> Unit) {
            scope.launch { guardedSuspend("streak", Unit) { step() } }
        }
        var ticking: kotlinx.coroutines.Job? = null
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                run { reporter().foreground() }
                // While the app stays open, a new local day counts as soon as it starts.
                ticking?.cancel()
                ticking = scope.launch { while (true) { kotlinx.coroutines.delay(60_000); guardedSuspend("streak", Unit) { reporter().tick() } } }
            }
            override fun onStop(owner: LifecycleOwner) {
                ticking?.cancel()
                run { reporter().background() }
            }
        })
        context.getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = run { reporter().connected() }
        })
    }
}
