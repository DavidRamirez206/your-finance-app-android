package com.yourfinanceapp.app.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import com.yourfinanceapp.app.ui.common.FormFields

/**
 * BR-XCT-010: leaving a form with something typed asks first, from the back arrow and from the phone's
 * back. A form says what it holds with [GuardBack]; the values it has when the user first touches the
 * screen (after it loaded) are the starting point, and any difference afterwards counts as typed. Leaving
 * after saving goes through the navigator and never asks.
 */
class BackGuard {
    private var form: Any? = null
    private var start: MutableState<HashMap<String, Any?>?> = mutableStateOf(null)

    fun watch(form: Any, start: MutableState<HashMap<String, Any?>?> = mutableStateOf(null)) { this.form = form; this.start = start }

    fun release(form: Any) { if (this.form === form) this.form = null }

    /** The user touched the screen: the form's values from now on are compared with these. */
    fun touched() { form?.let { if (start.value == null) start.value = FormFields.read(it) } }

    fun dirty(): Boolean {
        val before = start.value ?: return false
        return form?.let { FormFields.read(it) != before } ?: false
    }
}

val LocalBackGuard = compositionLocalOf { BackGuard() }

/** Registers [form] (a form class whose fields are Compose states) for the question before leaving. */
@Composable
fun GuardBack(form: Any) {
    val guard = LocalBackGuard.current
    // Kept with the form, so what was typed before the phone turned still counts as typed.
    val start = rememberSaveable { mutableStateOf<HashMap<String, Any?>?>(null) }
    DisposableEffect(guard, form) {
        guard.watch(form, start)
        onDispose { guard.release(form) }
    }
}
