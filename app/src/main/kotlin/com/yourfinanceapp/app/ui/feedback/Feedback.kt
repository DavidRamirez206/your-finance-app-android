package com.yourfinanceapp.app.ui.feedback

import android.content.Context
import android.media.AudioManager
import android.media.SoundPool
import android.view.HapticFeedbackConstants
import android.view.View
import com.yourfinanceapp.app.core.guarded

/** Plays a sound from any screen; silent outside the app's shell (previews, tests). */
val LocalSound = androidx.compose.runtime.staticCompositionLocalOf<(SoundEvent) -> Unit> { {} }

/** The moments that sound (ADR-0034). */
enum class SoundEvent(val file: String) {
    SAVE("sound_save"), DELETE("sound_delete"), ERROR("sound_error"), NOTICE("sound_notice"),
    GOAL_REACHED("sound_goal"), STREAK_UP("sound_streak"), DEBT_CLOSED("sound_debt_closed"),
    MESSAGE_SENT("sound_message_sent"), MESSAGE_RECEIVED("sound_message_received"), TAP("sound_tap"),
    /** The streak's cheer, "u-juuu", with the big celebration. */
    STREAK_CHEER("sound_streak_cheer"),
}

/**
 * ADR-0034: the sound of a message that is not an error, from its resource name: something deleted or
 * removed, something done (saved, created, sent), or else a notice.
 */
fun soundOf(name: String): SoundEvent = when {
    name.startsWith("msg_done_") && (name.contains("deleted") || name.contains("removed")) -> SoundEvent.DELETE
    name.startsWith("msg_done_") -> SoundEvent.SAVE
    else -> SoundEvent.NOTICE
}

/** Whether a sound may play now: the user's switch, and the phone in normal ringer mode (not silent nor vibrate). */
object SoundPolicy {
    /**
     * ADR-0034: the app's sounds play on the media volume, like a game's, so the phone's "system sounds"
     * volume (often at 0) does not mute them; silent and vibrate modes are honored by [allowed].
     */
    val ATTRIBUTES: android.media.AudioAttributes = android.media.AudioAttributes.Builder()
        .setUsage(android.media.AudioAttributes.USAGE_GAME)
        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    /** ADR-0037: only the app's switch silences them; silent and vibrate modes do not, the media volume does. */
    fun allowed(enabled: Boolean, @Suppress("UNUSED_PARAMETER") ringerMode: Int): Boolean = enabled
}

/**
 * ADR-0034: short sounds from `res/raw`, and haptics through the view, which follows the system's touch
 * feedback setting. A sound whose file is not bundled yet plays nothing; nothing here ever closes the app.
 */
class Feedback(private val context: Context, private val enabled: () -> Boolean) {
    private val ready = HashSet<Int>()

    /** A sound asked for while still loading plays as soon as it is loaded, not silently skipped. */
    private val waiting = HashSet<Int>()
    private val pool: SoundPool by lazy {
        SoundPool.Builder().setMaxStreams(4).setAudioAttributes(SoundPolicy.ATTRIBUTES).build().apply {
            setOnLoadCompleteListener { pool, id, status ->
                if (status != 0) return@setOnLoadCompleteListener
                ready += id
                if (waiting.remove(id)) pool.play(id, 1f, 1f, 1, 0, 1f)
            }
        }
    }
    private val loaded = HashMap<SoundEvent, Int>()

    fun play(event: SoundEvent) = guarded("sound", Unit) {
        val audio = context.getSystemService(AudioManager::class.java) ?: return@guarded
        if (!SoundPolicy.allowed(enabled(), audio.ringerMode)) return@guarded
        val id = load(event) ?: return@guarded
        if (id in ready) pool.play(id, 1f, 1f, 1, 0, 1f) else waiting += id
    }

    /** Loads every sound ahead, so the first one asked for is not late. */
    fun preload() = guarded("sound", Unit) { SoundEvent.entries.forEach { load(it) } }

    private fun load(event: SoundEvent): Int? = loaded[event] ?: run {
        @Suppress("DiscouragedApi")
        val raw = context.resources.getIdentifier(event.file, "raw", context.packageName)
        if (raw == 0) null else pool.load(context, raw, 1).also { loaded[event] = it }
    }

    /** A light tap of the vibration motor, only if the system's touch feedback is on. */
    fun tap(view: View) = guarded("haptic", Unit) { view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK) }
}
