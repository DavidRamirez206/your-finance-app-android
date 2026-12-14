package com.yourfinanceapp.app.streaks.data

import android.content.Context
import com.yourfinanceapp.app.core.guarded
import com.yourfinanceapp.app.streaks.domain.StreakMemory

/** The last personal streak seen, in the app's private preferences: only a number, nothing about the user. */
class SharedStreakMemory(context: Context) : StreakMemory {
    private val prefs = context.getSharedPreferences("streak", Context.MODE_PRIVATE)
    override fun last(): Int? = guarded("streak memory", null) { if (prefs.contains(KEY)) prefs.getInt(KEY, 0) else null }
    override fun remember(count: Int) = guarded("streak memory", Unit) { prefs.edit().putInt(KEY, count).apply() }

    private companion object { const val KEY = "last" }
}
