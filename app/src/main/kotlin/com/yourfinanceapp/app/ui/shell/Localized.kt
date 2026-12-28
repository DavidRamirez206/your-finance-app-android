package com.yourfinanceapp.app.ui.shell

import com.yourfinanceapp.app.ui.feedback.tapSounds
import android.content.res.Configuration
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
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
    // The context of a language is not the activity's: whoever needs the activity, as Google's sign-in does, finds it here.
    val activity = LocalActivity.current
    CompositionLocalProvider(
        LocalActivity provides activity,
        LocalContext provides localized.first,
        LocalConfiguration provides localized.second,
        LocalResources provides localized.first.resources,
        content = content,
    )
}

/**
 * Sheets, dialogs and menus open in a window of their own, which takes the phone's language again; content
 * wrapped in what this returns keeps the language of the screen that opened it.
 */
@Composable
fun keepLanguage(): @Composable (@Composable () -> Unit) -> Unit {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val resources = LocalResources.current
    return { inner ->
        CompositionLocalProvider(LocalContext provides context, LocalConfiguration provides configuration, LocalResources provides resources) {
            // A sheet or a dialog is its own window: its touches sound here (ADR-0034).
            // A column, not a box: menus and sheets give several items that must stay one under the other.
            androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.tapSounds()) { inner() }
        }
    }
}
