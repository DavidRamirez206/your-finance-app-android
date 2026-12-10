package com.yourfinanceapp.app.ui.shell

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import java.util.Locale

/**
 * The screens in the user's language (ADR-0013), whatever the phone's language: the texts are read from a
 * context of that locale, so switching language recomposes instead of restarting (NFR-REL-001).
 */
@Composable
fun Localized(language: String, content: @Composable () -> Unit) {
    val base = LocalContext.current
    val configuration = LocalConfiguration.current
    val localized = remember(base, configuration, language) {
        val changed = Configuration(configuration).apply { setLocale(Locale.forLanguageTag(language)) }
        base.createConfigurationContext(changed) to changed
    }
    CompositionLocalProvider(LocalContext provides localized.first, LocalConfiguration provides localized.second, content = content)
}
