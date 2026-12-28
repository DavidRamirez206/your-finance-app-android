package com.yourfinanceapp.app.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.snapshots.SnapshotStateMap

/**
 * What a form holds, by field: every Compose state, list and map, also in the forms it contains. It keeps
 * what was typed while the screen is not shown (BR-SET-001) and tells whether something was (BR-XCT-010).
 */
object FormFields {
    fun read(form: Any): HashMap<String, Any?> = HashMap<String, Any?>().also { out ->
        held(form).forEach { (name, value) ->
            out[name] = when (value) {
                is State<*> -> value.value
                is SnapshotStateList<*> -> ArrayList(value)
                is SnapshotStateMap<*, *> -> HashMap(value)
                else -> read(value)
            }
        }
    }

    /** Puts back what [read] gave; a field that is not in [saved] keeps its value. */
    @Suppress("UNCHECKED_CAST")
    fun write(form: Any, saved: Map<String, Any?>): Unit = held(form).forEach { (name, value) ->
        if (name !in saved) return@forEach
        val before = saved[name]
        when (value) {
            is MutableState<*> -> (value as MutableState<Any?>).value = before
            is SnapshotStateList<*> -> (value as SnapshotStateList<Any?>).run { clear(); addAll(before as List<Any?>) }
            is SnapshotStateMap<*, *> -> (value as SnapshotStateMap<Any?, Any?>).run { clear(); putAll(before as Map<Any?, Any?>) }
            is State<*> -> Unit
            else -> write(value, before as Map<String, Any?>)
        }
    }

    private fun held(form: Any): List<Pair<String, Any>> = form.javaClass.declaredFields.mapNotNull { field ->
        val value = runCatching { field.isAccessible = true; field.get(form) }.getOrNull() ?: return@mapNotNull null
        (field.name to value).takeIf { value is State<*> || value is SnapshotStateList<*> || value is SnapshotStateMap<*, *> || isForm(value) }
    }

    private fun isForm(value: Any) = value.javaClass.declaredFields.any {
        State::class.java.isAssignableFrom(it.type) || SnapshotStateList::class.java.isAssignableFrom(it.type)
    }
}

/**
 * A form (a class whose fields are Compose states) kept while its screen is in the stack: turning the phone,
 * the system's dark mode, the app lock, or the system closing the app in the background lose nothing typed.
 */
@Composable
fun <T : Any> rememberForm(vararg keys: Any?, create: () -> T): T = rememberSaveable(
    *keys,
    saver = Saver<T, HashMap<String, Any?>>(save = { FormFields.read(it) }, restore = { saved -> create().also { FormFields.write(it, saved) } }),
) { create() }

/** Puts what is stored in the form of [key] the first time only: when the screen comes back, what the user typed stays. */
@Composable
fun FillOnce(key: Any?, fill: suspend () -> Unit) {
    var filled by rememberSaveable(key) { mutableStateOf(false) }
    LaunchedEffect(key) {
        if (!filled) {
            fill()
            filled = true
        }
    }
}
