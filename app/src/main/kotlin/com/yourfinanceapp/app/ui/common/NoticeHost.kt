package com.yourfinanceapp.app.ui.common

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.staticCompositionLocalOf

/** Where the messages of [LocalNotice] are; a sheet covers the screen, so it shows them over itself. */
val LocalNoticeHost = staticCompositionLocalOf<SnackbarHostState?> { null }
