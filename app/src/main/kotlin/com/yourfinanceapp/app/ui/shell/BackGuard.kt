package com.yourfinanceapp.app.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.snapshots.SnapshotStateMap

/**
 * BR-XCT-010: leaving a form with something typed asks first, from the back arrow and from the phone's
 * back. A form says what it holds with [GuardBack]; the values it has when the user first touches the
 * screen (after it loaded) are the starting point, and any difference afterwards counts as typed. Leaving
 * after saving goes through the navigator and never asks.
 */
class BackGuard {
    private var form: Any? = null
    private var baseline: List<Any?>? = null

    fun watch(form: Any) { this.form = form; baseline = null }

    fun release(form: Any) { if (this.form === form) { this.form = null; baseline = null } }

    /** The user touched the screen: the form's values from now on are compared with these. */
    fun touched() { form?.let { if (baseline == null) baseline = FormValues.of(it) } }

    fun dirty(): Boolean {
        val f = form ?: return false
        val start = baseline ?: return false
        return FormValues.of(f) != start
    }
}

val LocalBackGuard = compositionLocalOf { BackGuard() }

/** Registers [form] (a form class whose fields are Compose states) for the question before leaving. */
@Composable
fun GuardBack(form: Any) {
    val guard = LocalBackGuard.current
    DisposableEffect(guard, form) {
        guard.watch(form)
        onDispose { guard.release(form) }
    }
}

/** The values of a form: every Compose state, list and map it holds, also in the forms it contains. */
object FormValues {
    fun of(form: Any, depth: Int = 0): List<Any?> = form.javaClass.declaredFields.mapNotNull { field ->
        runCatching {
            field.isAccessible = true
            when (val v = field.get(form)) {
                is State<*> -> v.value.let { inner -> if (inner != null && owned(inner) && depth < 2) of(inner, depth + 1) else inner }
                is SnapshotStateList<*> -> v.toList()
                is SnapshotStateMap<*, *> -> v.toMap()
                null -> null
                else -> if (owned(v) && depth < 2) of(v, depth + 1).takeIf { it.isNotEmpty() } else null
            }
        }.getOrNull()
    }

    private fun owned(v: Any) = v.javaClass.name.startsWith("com.yourfinanceapp.app.ui") && !v.javaClass.isEnum &&
        v.javaClass.declaredFields.any { State::class.java.isAssignableFrom(it.type) || SnapshotStateList::class.java.isAssignableFrom(it.type) }
}
