package com.yourfinanceapp.app.ui.common

import androidx.annotation.StringRes
import androidx.compose.runtime.staticCompositionLocalOf

/** Every result is told in words (BR-XCT-017): a short text, and the error sound when it failed (ADR-0034). */
fun interface Notice {
    fun show(@StringRes text: Int, error: Boolean)
}

val LocalNotice = staticCompositionLocalOf { Notice { _, _ -> } }
