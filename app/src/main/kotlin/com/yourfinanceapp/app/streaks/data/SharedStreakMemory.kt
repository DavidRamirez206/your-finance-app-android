package com.yourfinanceapp.app.streaks.data

import android.content.Context
import com.yourfinanceapp.app.core.guarded
import com.yourfinanceapp.app.streaks.domain.StreakMemory
import com.yourfinanceapp.app.streaks.domain.StreakNote
import java.time.LocalDate

/** The last personal streak seen, in the app's private preferences: two numbers and three dates, nothing about the user. */
class SharedStreakMemory(context: Context) : StreakMemory {
    private val prefs = context.getSharedPreferences("streak", Context.MODE_PRIVATE)

    /** An earlier version of the app kept only the number. */
    override fun read(): StreakNote? = guarded("streak memory", null) {
        if (!prefs.contains(COUNT)) return@guarded null
        val count = prefs.getInt(COUNT, 0)
        StreakNote(count, prefs.getInt(BEST, count), day(DAY), day(CELEBRATED), day(TOLD))
    }

    override fun write(note: StreakNote?) = guarded("streak memory", Unit) {
        val edit = prefs.edit().clear()
        if (note != null) edit.putInt(COUNT, note.count).putInt(BEST, note.best).putString(DAY, note.day?.toString()).putString(CELEBRATED, note.celebrated?.toString()).putString(TOLD, note.told?.toString())
        edit.apply()
    }

    private fun day(key: String): LocalDate? = prefs.getString(key, null)?.let(LocalDate::parse)

    private companion object {
        const val COUNT = "last"
        const val BEST = "best"
        const val DAY = "day"
        const val CELEBRATED = "celebrated"
        const val TOLD = "told"
    }
}
