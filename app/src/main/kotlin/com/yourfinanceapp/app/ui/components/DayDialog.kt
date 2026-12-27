package com.yourfinanceapp.app.ui.components

import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.shell.keepLanguage
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

private fun dayOf(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()

/** The calendar of the app: one day, of those between [from] and [to] when there are limits. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayDialog(initial: LocalDate, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit, from: LocalDate? = null, to: LocalDate? = null) {
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean = dayOf(utcTimeMillis).let { (from == null || it >= from) && (to == null || it <= to) }
            override fun isSelectableYear(year: Int): Boolean = (from == null || year >= from.year) && (to == null || year <= to.year)
        },
    )
    val keep = keepLanguage()
    DatePickerDialog(
        onDismissRequest = onDismiss, modifier = Modifier.testTag("day-dialog"),
        confirmButton = { keep { QuietButton(stringResource(R.string.action_save), { state.selectedDateMillis?.let { onPick(dayOf(it)) } ?: onDismiss() }, Modifier.testTag("day-save")) } },
        dismissButton = { keep { QuietButton(stringResource(R.string.action_cancel), onDismiss) } },
    ) { keep { DatePicker(state) } }
}
