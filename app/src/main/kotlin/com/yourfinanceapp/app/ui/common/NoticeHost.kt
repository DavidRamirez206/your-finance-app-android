package com.yourfinanceapp.app.ui.common

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources

/** Where the messages of [LocalNotice] are; a sheet covers the screen, so it shows them over itself. */
val LocalNoticeHost = staticCompositionLocalOf<SnackbarHostState?> { null }

/** A message by its text of the app and what fills it, so it can be said again in another language. */
class NoticeVisuals(
    private val resources: Resources,
    @StringRes private val text: Int,
    private val values: List<String> = emptyList(),
    @StringRes private val action: Int? = null,
    override val duration: SnackbarDuration = SnackbarDuration.Short,
) : SnackbarVisuals {
    override val message: String get() = if (values.isEmpty()) resources.getString(text) else resources.getString(text, *values.toTypedArray())
    override val actionLabel: String? get() = action?.let(resources::getString)
    override val withDismissAction get() = false

    fun said(resources: Resources) = NoticeVisuals(resources, text, values, action, duration)
}

/** The messages, always in the language of the app: also the one that tells that the language was changed (BR-XCT-017). */
@Composable
fun NoticeHost(state: SnackbarHostState, modifier: Modifier = Modifier) {
    val resources = LocalResources.current
    SnackbarHost(state, modifier) { data ->
        val said = (data.visuals as? NoticeVisuals)?.said(resources) ?: data.visuals
        Snackbar(object : SnackbarData by data { override val visuals = said })
    }
}
