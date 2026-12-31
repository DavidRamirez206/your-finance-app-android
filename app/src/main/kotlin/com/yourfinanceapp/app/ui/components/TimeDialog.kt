package com.yourfinanceapp.app.ui.components

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.TimePickerDialogDefaults
import androidx.compose.material3.TimePickerDisplayMode
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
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
            { keep { TimePickerDialogDefaults.DisplayModeToggle({ chose = !chose }, if (typing) TimePickerDisplayMode.Input else TimePickerDisplayMode.Picker, Modifier.testTag("time-mode")) } }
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
            if (typing) TimeInput(state, Modifier.testTag("time-input")) else TimePicker(state, Modifier.testTag("time-dial"))
            other?.let { (label, use) -> QuietButton(label, use, Modifier.testTag("time-other")) }
        }
    }
}
