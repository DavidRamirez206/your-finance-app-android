package com.yourfinanceapp.app.ui.shell

import android.content.ComponentName
import android.content.Context
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.MainActivity
import com.yourfinanceapp.app.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class EdgeToEdgeTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `the app's window has transparent system bars from its theme`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val main = context.packageManager.getActivityInfo(ComponentName(context, MainActivity::class.java), 0)
        assertEquals(R.style.Theme_YourFinanceApp, main.themeResource)
        val colors = context.obtainStyledAttributes(main.themeResource, intArrayOf(android.R.attr.statusBarColor, android.R.attr.navigationBarColor))
        assertEquals(Color.TRANSPARENT, colors.getColor(0, Color.RED))
        assertEquals(Color.TRANSPARENT, colors.getColor(1, Color.RED))
        colors.recycle()
    }

    @Test
    fun `the content takes the whole window, behind the system bars`() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.drawBehindSystemBars()
        val fits = android.view.Window::class.java.getMethod("decorFitsSystemWindows")
        assertEquals(false, fits.invoke(activity.window))
    }

    @Test
    fun `the navigation buttons get a background only where the system gives none`() {
        val sdk = androidx.compose.runtime.mutableIntStateOf(28)
        compose.setContent { MaterialTheme { NavigationBarScrim(sdk.intValue) } }
        compose.onAllNodesWithTag("navigation-scrim").assertCountEquals(1)
        sdk.intValue = 29
        compose.onAllNodesWithTag("navigation-scrim").assertCountEquals(0)
    }
}
