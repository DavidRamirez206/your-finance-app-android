package com.yourfinanceapp.app.ui.components

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.TimePickerDialogDefaults
import androidx.compose.material3.TimePickerDisplayMode
import androidx.compose.material3.TimePickerSelectionMode
import androidx.compose.material3.TimePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Whether the phone shows its clock with 24 hours, whatever the language of the app. */
@Composable
private fun hours24(): Boolean = DateFormat.is24HourFormat(LocalContext.current.applicationContext)

/** A time as the phone's clock shows it, 9:00 a. m. or 9:00, in the language of the app. */
@Composable
fun timeLabel(time: LocalTime): String = timeText(LocalContext.current, time, LocalResources.current.configuration.locales[0])

/** [timeLabel] outside a screen. */
fun timeText(context: Context, time: LocalTime, locale: Locale): String =
    time.format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context.applicationContext)) "H:mm" else "h:mm a", locale))

/** What the dial, its title and its answers take, also with large letters. */
private const val HEIGHT_FOR_DIAL = 600

/** The two typed fields of Material and what is between them. */
private val FIELD = DpSize(96.dp, 72.dp)
private val BETWEEN_FIELDS = 24.dp

/**
 * The time typed. Material leaves the cursor where a field is touched and mixes what is typed there with the digits it had:
 * 15 over 00 ended as 05. Here a touch starts its field again, so what is typed replaces it whole (BR-NOT-005).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TypedTime(state: TimePickerState) {
    var touches by rememberSaveable { mutableIntStateOf(0) }
    Box {
        key(touches) { TimeInput(state, Modifier.testTag("time-input")) }
        // Over the fields, which go from left to right in every language.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(Modifier.align(AbsoluteAlignment.TopLeft), Arrangement.spacedBy(BETWEEN_FIELDS)) {
                listOf(TimePickerSelectionMode.Hour, TimePickerSelectionMode.Minute).forEach { field ->
                    Box(Modifier.size(FIELD).pointerInput(field) { detectTapGestures { state.selection = field; touches++ } })
                }
            }
        }
    }
}

/** Changes between the dial and the keyboard. Material tells a screen reader each one in place of the other, so the words are put here (NFR-A11Y-001). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModeButton(typing: Boolean, onChange: () -> Unit) {
    val words = stringResource(if (typing) R.string.time_use_dial else R.string.time_use_keyboard)
    TimePickerDialogDefaults.DisplayModeToggle(
        onChange, if (typing) TimePickerDisplayMode.Input else TimePickerDisplayMode.Picker,
        Modifier.testTag("time-mode").clearAndSetSemantics { contentDescription = words; role = Role.Button; onClick { onChange(); true } },
    )
}

/**
 * The clock of the app: a time to the minute, touched on the dial or typed, as the one of an alarm. [other] is a second way
 * to answer, such as going back to the general time.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeDialog(title: String, initial: LocalTime, onPick: (LocalTime) -> Unit, onDismiss: () -> Unit, other: Pair<String, () -> Unit>? = null) {
    val state = rememberTimePickerState(initial.hour, initial.minute, hours24())
    // In a low window, such as half a screen, the dial would push the answers out: there the time is only typed.
    val roomForDial = LocalResources.current.configuration.screenHeightDp >= HEIGHT_FOR_DIAL
    var chose by rememberSaveable { mutableStateOf(false) }
    val typing = chose || !roomForDial
    val keep = keepLanguage()
    TimePickerDialog(
        onDismissRequest = onDismiss, modifier = Modifier.testTag("time-dialog"),
        title = { keep { Text(title, Modifier.padding(bottom = Spacing.m), style = MaterialTheme.typography.titleMedium) } },
        modeToggleButton = if (!roomForDial) null else {
            {
                keep {
                    ModeButton(typing) {
                        // The dial of Material opens with its hand on the hour, so the hour is what it has to show.
                        if (typing) state.selection = TimePickerSelectionMode.Hour
                        chose = !chose
                    }
                }
            }
        },
        // Both together, so with large letters they go one under the other: in the row of the dialog the last one would be left without room.
        confirmButton = {
            keep {
                FlowRow(horizontalArrangement = Arrangement.End) {
                    QuietButton(stringResource(R.string.action_cancel), onDismiss, Modifier.testTag("time-cancel"))
                    QuietButton(stringResource(R.string.action_save), { onPick(LocalTime.of(state.hour, state.minute)) }, Modifier.testTag("time-save"))
                }
            }
        },
    ) {
        keep {
            if (typing) TypedTime(state) else TimePicker(state, Modifier.testTag("time-dial"))
            other?.let { (label, use) -> QuietButton(label, use, Modifier.testTag("time-other")) }
        }
    }
}
