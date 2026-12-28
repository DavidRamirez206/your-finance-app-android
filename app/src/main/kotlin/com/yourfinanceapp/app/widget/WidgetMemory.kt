package com.yourfinanceapp.app.widget

import android.content.Context

/** What the user did on the widgets themselves; it stays on this device and changes nothing of the app. */
class WidgetMemory(context: Context) {
    private val prefs = context.getSharedPreferences("widgets", Context.MODE_PRIVATE)

    /** The figures covered from a widget, on every widget of the phone (BR-HOM-007). */
    var covered: Boolean
        get() = prefs.getBoolean(COVERED, false)
        set(value) = prefs.edit().putBoolean(COVERED, value).apply()

    /** The budget, goal or period the widget [id] shows. */
    fun choice(id: Int): String? = prefs.getString(key(id), null)
    fun choose(id: Int, choice: String) = prefs.edit().putString(key(id), choice).apply()

    /** A widget taken off the phone leaves nothing behind. */
    fun forget(ids: IntArray) = prefs.edit().apply { ids.forEach { remove(key(it)) } }.apply()

    private fun key(id: Int) = "choice-$id"

    private companion object { const val COVERED = "covered" }
}

/** The one after or before [current] in a circle; one that no longer exists gives the first. */
fun <T> List<T>.step(current: T?, by: Int): T? {
    val at = indexOf(current)
    return if (isEmpty()) null else if (at < 0) first() else this[(at + by).mod(size)]
}
