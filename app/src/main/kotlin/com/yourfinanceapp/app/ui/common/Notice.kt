package com.yourfinanceapp.app.ui.common

import androidx.annotation.StringRes
import androidx.compose.runtime.staticCompositionLocalOf

/** Every result is told in words (BR-XCT-017): a short text, and the error sound when it failed (ADR-0034). */
fun interface Notice {
    /** [values] fill the placeholders of [text], such as the name of what uses a currency. */
    fun show(@StringRes text: Int, error: Boolean, values: List<String>)

    fun show(@StringRes text: Int, error: Boolean) = show(text, error, emptyList())

    /** BR-XCT-010: what was just recorded, with a few seconds to take it back; [undo] answers with what to tell next. */
    fun undoable(@StringRes text: Int, undo: suspend () -> Pair<Int, Boolean>) = show(text, false)
}

val LocalNotice = staticCompositionLocalOf { Notice { _, _, _ -> } }
