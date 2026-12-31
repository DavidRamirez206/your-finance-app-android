package com.yourfinanceapp.app.ui.theme

import android.app.UiModeManager
import android.content.ComponentName
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals

/** ADR-0035: the launcher icon follows the theme; exactly one launcher entry is enabled. */
@RunWith(RobolectricTestRunner::class)
class LauncherIconTest {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private fun state(name: String) = context.packageManager.getComponentEnabledSetting(ComponentName(context.packageName, name))

    @Test
    fun `ADR-0035 the feminine theme shows the feminine icon, any other theme the neutral one`() {
        assertEquals(LauncherIcon.FEMININE to LauncherIcon.NEUTRAL, LauncherIcon.entries("feminine"))
        assertEquals(LauncherIcon.NEUTRAL to LauncherIcon.FEMININE, LauncherIcon.entries("neutral"))
        assertEquals(LauncherIcon.NEUTRAL to LauncherIcon.FEMININE, LauncherIcon.entries(null))
    }

    @Test
    fun `ADR-0035 switching the theme enables its entry and disables the other, and again changes nothing`() {
        LauncherIcon.apply(context, "feminine")
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, state(LauncherIcon.FEMININE))
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, state(LauncherIcon.NEUTRAL))
        LauncherIcon.apply(context, "feminine")
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, state(LauncherIcon.FEMININE))
        LauncherIcon.apply(context, "neutral")
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, state(LauncherIcon.NEUTRAL))
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, state(LauncherIcon.FEMININE))
    }

    @Test
    fun `DEC-322 the phone opens the app in the mode of the app, and in its own one while it is automatic`() {
        assertEquals(UiModeManager.MODE_NIGHT_NO, OpeningMode.of("light"))
        assertEquals(UiModeManager.MODE_NIGHT_YES, OpeningMode.of("dark"))
        assertEquals(UiModeManager.MODE_NIGHT_AUTO, OpeningMode.of("automatic"))
        assertEquals(UiModeManager.MODE_NIGHT_AUTO, OpeningMode.of(null))
        for (mode in listOf("dark", "light", null)) OpeningMode.apply(context, mode)
    }
}
