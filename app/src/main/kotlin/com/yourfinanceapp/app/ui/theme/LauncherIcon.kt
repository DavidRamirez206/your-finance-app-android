package com.yourfinanceapp.app.ui.theme

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.yourfinanceapp.app.core.guardedSuspend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The launcher icon follows the theme (ADR-0035): each theme has its own launcher entry and exactly one is
 * enabled. The change is applied when the app goes to the background, so the screen in use is never closed.
 */
object LauncherIcon {
    const val NEUTRAL = "com.yourfinanceapp.app.LauncherNeutral"
    const val FEMININE = "com.yourfinanceapp.app.LauncherFeminine"

    /** The entry to enable for [theme] and the one to disable. */
    fun entries(theme: String?): Pair<String, String> = if (theme == "feminine") FEMININE to NEUTRAL else NEUTRAL to FEMININE

    /** Enables the entry of [theme]; nothing changes when it already is the one in use. */
    fun apply(context: Context, theme: String?) {
        val (on, off) = entries(theme)
        val pm = context.packageManager
        val wanted = ComponentName(context.packageName, on)
        if (pm.getComponentEnabledSetting(wanted) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED &&
            pm.getComponentEnabledSetting(ComponentName(context.packageName, off)) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) return
        // The new entry first, so the app always has one in the launcher.
        pm.setComponentEnabledSetting(wanted, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        pm.setComponentEnabledSetting(ComponentName(context.packageName, off), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
    }
}

/** Applies the launcher icon of the stored theme each time the app goes to the background. */
class LauncherIconKeeper(private val context: Context, private val theme: suspend () -> String?) : DefaultLifecycleObserver {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStop(owner: LifecycleOwner) {
        scope.launch { guardedSuspend("launcher icon", Unit) { LauncherIcon.apply(context, theme()) } }
    }
}
