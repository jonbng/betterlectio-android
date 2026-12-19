package dk.betterlectio.android.ui.screens.schedule

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dk.betterlectio.android.R
import dk.betterlectio.android.core.i18n.asString
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

private enum class PickerTarget { START_DATE, START_TIME, END_DATE, END_TIME }

/** Create/edit a private appointment with real date and time pickers. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivateEventSheet(
    form: PrivateEventFormState,
    onDismiss: () -> Unit,
    onTitleChange: (String) -> Unit,
    onNoteChange: (String) -> Unit,
    onStartDate: (LocalDate) -> Unit,
    onStartTime: (LocalTime) -> Unit,
    onEndDate: (LocalDate) -> Unit,
    onEndTime: (LocalTime) -> Unit,
    onSave: () -> Unit,
) {
    var picker by remember { mutableStateOf<PickerTarget?>(null) }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // Opening a picker closes the keyboard first, so the dialog isn't half hidden behind it.
    fun openPicker(target: PickerTarget) {
        keyboard?.hide()
        focusManager.clearFocus(force = true)
        picker = target
    }
    val locale = LocalConfiguration.current.locales[0]
    // While a save is on its way the sheet refuses swipe-down and scrim taps, so the result
    // (success or error) always lands somewhere the student can see it.
    val saving by rememberUpdatedState(form.saving)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = remember { { target: SheetValue -> target != SheetValue.Hidden || !saving } },
    )

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(if (form.isEdit) R.string.private_event_edit_title else R.string.private_event_title),
                style = MaterialTheme.typography.headlineSmall,
            )
            OutlinedTextField(
                value = form.title,
                onValueChange = onTitleChange,
                label = { Text(stringResource(R.string.private_event_name)) },
                singleLine = true,
                enabled = !form.saving,
                modifier = Modifier.fillMaxWidth(),
            )

            DateTimeRow(
                label = stringResource(R.string.private_event_starts),
                date = form.startDate,
                time = form.startTime,
                locale = locale,
                enabled = !form.saving,
                onPickDate = { openPicker(PickerTarget.START_DATE) },
                onPickTime = { openPicker(PickerTarget.START_TIME) },
            )
            DateTimeRow(
                label = stringResource(R.string.private_event_ends),
                date = form.endDate,
                time = form.endTime,
                locale = locale,
                enabled = !form.saving,
                onPickDate = { openPicker(PickerTarget.END_DATE) },
                onPickTime = { openPicker(PickerTarget.END_TIME) },
            )

            OutlinedTextField(
                value = form.note,
                onValueChange = onNoteChange,
                label = { Text(stringResource(R.string.private_event_note)) },
                minLines = 2,
                enabled = !form.saving,
                modifier = Modifier.fillMaxWidth(),
            )

            form.error?.let {
                Text(
                    it.asString(),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            Button(
                onClick = onSave,
                enabled = !form.saving,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (form.saving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.private_event_saving))
                } else {
                    Text(stringResource(R.string.private_event_save))
                }
            }
        }
    }

    when (picker) {
        PickerTarget.START_DATE -> DatePickerPopup(form.startDate, { picker = null }) {
            onStartDate(it)
            picker = null
        }
        PickerTarget.END_DATE -> DatePickerPopup(form.endDate, { picker = null }) {
            onEndDate(it)
            picker = null
        }
        PickerTarget.START_TIME -> TimePickerPopup(
            title = stringResource(R.string.private_event_pick_start_time),
            initial = form.startTime,
            onDismiss = { picker = null },
        ) {
            onStartTime(it)
            picker = null
        }
        PickerTarget.END_TIME -> TimePickerPopup(
            title = stringResource(R.string.private_event_pick_end_time),
            initial = form.endTime,
            onDismiss = { picker = null },
        ) {
            onEndTime(it)
            picker = null
        }
        null -> Unit
    }
}

internal fun formatPickerDate(date: LocalDate, locale: Locale): String =
    if (locale.language == "da") {
        date.format(DateTimeFormatter.ofPattern("EEE d. MMM yyyy", locale))
    } else {
        date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
    }

internal fun formatPickerTime(time: LocalTime): String =
    String.format(Locale.ROOT, "%02d:%02d", time.hour, time.minute)

@Composable
private fun DateTimeRow(
    label: String,
    date: LocalDate,
    time: LocalTime,
    locale: Locale,
    enabled: Boolean,
    onPickDate: () -> Unit,
    onPickTime: () -> Unit,
) {
    Column {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PickerField(
                text = formatPickerDate(date, locale),
                icon = { Icon(Icons.Outlined.CalendarMonth, contentDescription = null, modifier = Modifier.size(18.dp)) },
                a11y = "$label, ${stringResource(R.string.private_event_pick_date)}",
                enabled = enabled,
                onClick = onPickDate,
                modifier = Modifier.weight(1.5f),
            )
            PickerField(
                text = formatPickerTime(time),
                icon = { Icon(Icons.Outlined.Schedule, contentDescription = null, modifier = Modifier.size(18.dp)) },
                a11y = "$label, ${stringResource(R.string.private_event_pick_time)}",
                enabled = enabled,
                onClick = onPickTime,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun PickerField(
    text: String,
    icon: @Composable () -> Unit,
    a11y: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier
            .height(52.dp)
            .semantics { contentDescription = "$a11y: $text" },
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            icon()
            Spacer(Modifier.width(8.dp))
            Text(text, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DatePickerPopup(
    initial: LocalDate,
    onDismiss: () -> Unit,
    onPicked: (LocalDate) -> Unit,
) {
    // Material's DatePicker works in UTC midnight millis.
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    state.selectedDateMillis?.let { millis ->
                        onPicked(Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate())
                    } ?: onDismiss()
                },
            ) { Text(stringResource(R.string.private_event_pick_ok)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    ) {
        DatePicker(state = state)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimePickerPopup(
    title: String,
    initial: LocalTime,
    onDismiss: () -> Unit,
    onPicked: (LocalTime) -> Unit,
) {
    val state = rememberTimePickerState(
        initialHour = initial.hour,
        initialMinute = initial.minute,
        is24Hour = true,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { TimePicker(state = state) },
        confirmButton = {
            TextButton(onClick = { onPicked(LocalTime.of(state.hour, state.minute)) }) {
                Text(stringResource(R.string.private_event_pick_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
