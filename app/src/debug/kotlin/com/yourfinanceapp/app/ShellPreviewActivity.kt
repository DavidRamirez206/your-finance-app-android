package com.yourfinanceapp.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.rememberNavBackStack
import com.yourfinanceapp.app.ui.shell.AppShell
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.shell.LockScreen
import com.yourfinanceapp.app.ui.shell.LockState
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.shell.ShellActions
import com.yourfinanceapp.app.ui.shell.ShellState
import com.yourfinanceapp.app.ui.shell.drawBehindSystemBars
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.app.ui.theme.systemReducesMotion

/**
 * Debug builds only (phase 6): the app's frame with sample data, to review the side menu, the toolbar, the
 * transitions and the lock without a backend. The PIN of the sample lock is 2468.
 */
class ShellPreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        drawBehindSystemBars()
        val language = intent.getStringExtra("language") ?: "en"
        setContent {
            var dark by remember { mutableStateOf<Boolean?>(null) }
            val feminine = remember { intent.getBooleanExtra("feminine", false) }
            var hide by remember { mutableStateOf(false) }
            var locked by remember { mutableStateOf(true) }
            val systemDark = isSystemInDarkTheme()
            val choice = ThemeChoice(feminine, dark ?: systemDark, reduceMotion = systemReducesMotion())
            Localized(language) {
                AppTheme(choice) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        if (locked) {
                            LockScreen(LockState(fingerprint = false, needsSignIn = false), onPin = { (it == "2468").also { ok -> if (ok) locked = false } }, onFingerprint = {})
                        } else {
                            AppShell(
                                ShellState("Ana Pérez", if (feminine) "avatar_cat" else "avatar_fox", unreadNotifications = 3, dark = choice.dark, hideAmounts = hide),
                                ShellActions({ dark = it }, { hide = it }),
                                rememberNavBackStack(Route.Home),
                            )
                        }
                    }
                }
            }
        }
    }
}
