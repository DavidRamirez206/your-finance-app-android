package com.yourfinanceapp.app

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.theme.Spacing

/** One event of ADR-0034 with what its sound must convey. */
data class SoundSlot(val folder: String, val title: String, val purpose: String)

/** The events in the order of ADR-0034; their candidates live in assets/sound-candidates/<folder>. */
val SOUND_SLOTS = listOf(
    SoundSlot("save", "Save", "Something was created or updated: a short, bright, rising confirmation."),
    SoundSlot("delete", "Delete", "Something was removed: a soft, falling sound, never alarming."),
    SoundSlot("error", "Error", "The action could not be done: low and gentle, not a buzzer."),
    SoundSlot("notice", "Notice", "An alert or reminder arrived: a neutral bell that asks for a look."),
    SoundSlot("goal_reached", "Goal reached", "A savings goal was completed: a cheerful celebration, up to 2.5 s."),
    SoundSlot("streak_up", "Streak up", "The streak grew one more day: short, energetic, rising."),
    SoundSlot("debt_closed", "Debt closed", "A debt was fully paid: relief, a warm resolving tune."),
    SoundSlot("message_sent", "Message sent", "A chat message left: a light whoosh or pop upward."),
    SoundSlot("message_received", "Message received", "A chat message arrived in the open chat: a soft drop or bell."),
    SoundSlot("tap", "Button tap", "Every button press: almost imperceptible, very short."),
)

/** Plays one candidate from the debug assets; the previous one stops first. */
class CandidatePlayer(private val context: Context) {
    private var player: MediaPlayer? = null

    fun play(path: String) {
        stop()
        runCatching {
            context.assets.openFd(path).use { fd ->
                player = MediaPlayer().apply {
                    setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build())
                    setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
                    setOnCompletionListener { it.release(); if (player === it) player = null }
                    prepare()
                    start()
                }
            }
        }
    }

    fun stop() {
        player?.runCatching { stop(); release() }
        player = null
    }
}

/** Under review (ADR-0034): every candidate sound, next to what it is for. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SoundCandidates() {
    val context = LocalContext.current
    val player = remember { CandidatePlayer(context) }
    DisposableEffect(Unit) { onDispose { player.stop() } }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        SOUND_SLOTS.forEach { slot ->
            val files = remember(slot.folder) { context.assets.list("sound-candidates/${slot.folder}").orEmpty().sorted() }
            AppCard(Modifier.fillMaxWidth().testTag("sound-${slot.folder}")) {
                Text(slot.title, style = MaterialTheme.typography.titleMedium)
                Text(slot.purpose, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(Modifier.padding(top = Spacing.s), horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    files.forEach { file ->
                        SecondaryButton("Option ${file.substringBefore('-')}", { player.play("sound-candidates/${slot.folder}/$file") })
                    }
                }
            }
        }
    }
}
