package com.yourfinanceapp.app

import android.content.Context
import android.media.MediaPlayer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.StreakBadge
import com.yourfinanceapp.app.ui.components.StreakFlame
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.feedback.SoundEvent
import com.yourfinanceapp.app.ui.theme.Spacing

/** One event of ADR-0034 with what its sound must convey. */
data class SoundSlot(val event: SoundEvent, val title: String, val purpose: String)

/** The events in the order of ADR-0034. */
val SOUND_SLOTS = listOf(
    SoundSlot(SoundEvent.SAVE, "Save", "Something was created or updated."),
    SoundSlot(SoundEvent.DELETE, "Delete", "Something was removed."),
    SoundSlot(SoundEvent.ERROR, "Error", "The action could not be done."),
    SoundSlot(SoundEvent.NOTICE, "Notice", "An alert or reminder arrived."),
    SoundSlot(SoundEvent.GOAL_REACHED, "Goal reached", "A savings goal was completed: a confetti burst."),
    SoundSlot(SoundEvent.STREAK_UP, "Streak up", "The streak grew one more day."),
    SoundSlot(SoundEvent.DEBT_CLOSED, "Debt closed", "A debt was fully paid."),
    SoundSlot(SoundEvent.MESSAGE_SENT, "Message sent", "A chat message left."),
    SoundSlot(SoundEvent.MESSAGE_RECEIVED, "Message received", "A chat message arrived in the open chat."),
    SoundSlot(SoundEvent.TAP, "Button tap", "Every button press."),
)

/** Plays one candidate from the debug assets; the previous one stops first. */
class CandidatePlayer(private val context: Context) {
    private var player: MediaPlayer? = null

    fun play(path: String) = start { context.assets.openFd(path) }

    @android.annotation.SuppressLint("DiscouragedApi")
    fun playApproved(event: SoundEvent) = start {
        context.resources.openRawResourceFd(context.resources.getIdentifier(event.file, "raw", context.packageName))
    }

    private fun start(open: () -> android.content.res.AssetFileDescriptor) {
        stop()
        runCatching {
            open().use { fd ->
                player = MediaPlayer().apply {
                    setAudioAttributes(com.yourfinanceapp.app.ui.feedback.SoundPolicy.ATTRIBUTES)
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

/**
 * ADR-0034: the approved sound of each event (played even in silent mode, to review them) and, for the events
 * still open, their candidates.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SoundCandidates() {
    val context = LocalContext.current
    val player = remember { CandidatePlayer(context) }
    DisposableEffect(Unit) { onDispose { player.stop() } }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        SOUND_SLOTS.forEach { slot ->
            val folder = slot.event.name.lowercase()
            val candidates = remember(folder) { context.assets.list("sound-candidates/$folder").orEmpty().sorted() }
            @android.annotation.SuppressLint("DiscouragedApi")
            val approved = remember(slot) { context.resources.getIdentifier(slot.event.file, "raw", context.packageName) != 0 }
            AppCard(Modifier.fillMaxWidth().testTag("sound-$folder")) {
                Text(slot.title, style = MaterialTheme.typography.titleMedium)
                Text(slot.purpose, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(Modifier.padding(top = Spacing.s), horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    if (approved) PrimaryButton("Approved", { player.playApproved(slot.event) })
                    candidates.forEach { file ->
                        SecondaryButton("Option ${file.substringBefore('-')}", { player.play("sound-candidates/$folder/$file") })
                    }
                }
            }
        }
    }
}

/** DEC-162: the streak flame lit and out; "+1" makes it jump with the streak sound, "Reset" puts it out. */
@Composable
fun StreakFlamePreview() {
    val context = LocalContext.current
    val player = remember { CandidatePlayer(context) }
    var count by remember { mutableIntStateOf(3) }
    Row(Modifier.fillMaxWidth().padding(vertical = Spacing.m), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        StreakFlame(count, size = 96.dp, onRise = { player.playApproved(SoundEvent.STREAK_UP) })
        StreakFlame(0, size = 96.dp)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.m, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        StreakBadge(count)
        SecondaryButton("+1", { count++ }, Modifier.testTag("streak-up"))
        QuietButton("Reset", { count = 0 }, Modifier.testTag("streak-reset"))
    }
}
