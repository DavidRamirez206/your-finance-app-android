package com.yourfinanceapp.app.ui.shell

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.core.view.WindowCompat

/**
 * The app draws behind the system bars on every Android version, as Android 15 does by itself. AndroidX's
 * `enableEdgeToEdge` is not used: it sets the colors of the bars with calls Android 15 deprecates, which here are
 * in the theme of the window (`Theme.YourFinanceApp`).
 */
fun Activity.drawBehindSystemBars() = WindowCompat.setDecorFitsSystemWindows(window, false)

/** Before Android 10 the system puts nothing behind the navigation buttons: the app does, so they read over a list. */
@Composable
fun NavigationBarScrim(sdk: Int = Build.VERSION.SDK_INT) {
    if (sdk >= Build.VERSION_CODES.Q) return
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Box(
            Modifier.fillMaxWidth().windowInsetsBottomHeight(WindowInsets.navigationBars)
                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.9f)).testTag("navigation-scrim"),
        )
    }
}
