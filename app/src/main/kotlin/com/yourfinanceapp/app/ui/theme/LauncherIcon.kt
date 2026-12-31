package com.yourfinanceapp.app.ui.theme

import android.app.UiModeManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.yourfinanceapp.app.core.db.PreferencesEntity
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.rules.settings.AppearanceMode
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

/**
 * DEC-322: from Android 12 on the phone opens the app over a background of its own, light or dark. It is told the mode of the app, which
 * may not be the phone's, and keeps it; in automatic it follows itself. Before Android 12 it always follows itself.
 */
object OpeningMode {
    fun of(mode: String?): Int = when (mode) {
        AppearanceMode.LIGHT.code -> UiModeManager.MODE_NIGHT_NO
        AppearanceMode.DARK.code -> UiModeManager.MODE_NIGHT_YES
        else -> UiModeManager.MODE_NIGHT_AUTO
    }

    fun apply(context: Context, mode: String?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) context.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(of(mode))
    }
}

/** What the phone shows of the app before the app draws: the launcher icon and the mode of the stored preferences, each time the app goes to the background. */
class OpeningKeeper(private val context: Context, private val preferences: suspend () -> PreferencesEntity?) : DefaultLifecycleObserver {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStop(owner: LifecycleOwner) {
        scope.launch {
            val stored = guardedSuspend("opening", null) { preferences() }
            guardedSuspend("opening mode", Unit) { OpeningMode.apply(context, stored?.appearanceMode) }
            guardedSuspend("launcher icon", Unit) { LauncherIcon.apply(context, stored?.theme) }
        }
    }
}
