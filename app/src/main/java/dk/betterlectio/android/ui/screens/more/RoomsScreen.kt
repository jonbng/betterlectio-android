package dk.betterlectio.android.ui.screens.more

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dk.betterlectio.android.R
import dk.betterlectio.android.feature.schedule.timeLabelText
import dk.betterlectio.android.ui.components.AppListDivider
import dk.betterlectio.android.ui.components.AppListMeta
import dk.betterlectio.android.ui.components.AppListPrimary
import dk.betterlectio.android.ui.components.AppListRow
import dk.betterlectio.android.ui.components.AppListSecondary
import dk.betterlectio.android.ui.components.EmptyBox
import dk.betterlectio.android.ui.components.ErrorBox
import dk.betterlectio.android.ui.components.LoadingBox
import dk.betterlectio.android.ui.components.SectionHeader
import dk.betterlectio.android.ui.components.uniqueLazyKeys
import java.time.format.TextStyle

@Composable
internal fun RoomsContent(
    state: MoreUiState,
    viewModel: MoreViewModel,
    listState: LazyListState,
    padding: PaddingValues,
) {
    val locale = LocalConfiguration.current.locales[0]
    if (state.roomEntity != null) {
        if (state.loading) LoadingBox(Modifier.padding(padding))
        else {
            val week = state.roomSchedule
            LazyColumn(
                state = listState,
                modifier = Modifier.padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    Text(
                        stringResource(R.string.room_schedule) +
                            if (week != null) " · uge ${week.week}" else "",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (week == null || week.days.all { it.events.isEmpty() }) {
                    item {
                        Text(
                            stringResource(R.string.room_schedule_empty),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    week.days.forEach { day ->
                        if (day.events.isEmpty()) return@forEach
                        item(key = "rday-${day.date}") {
                            Text(
                                day.date.dayOfWeek.getDisplayName(TextStyle.FULL, locale) +
                                    " ${day.date.dayOfMonth}/${day.date.monthValue}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                        // Event ids repeat (multi-day activities on every day,
                        // repeated bricks), and duplicate keys crash LazyColumn.
                        val eventKeys = uniqueLazyKeys(day.events, "re-${day.date}") { it.id }
                        itemsIndexed(day.events, key = { index, _ -> eventKeys[index] }) { _, ev ->
                            AppListRow {
                                AppListPrimary(ev.title, emphasized = true)
                                AppListSecondary(ev.timeLabelText())
                                ev.teacher?.let { AppListMeta(it) }
                            }
                            AppListDivider()
                        }
                    }
                }
            }
        }
    } else if (state.loading) {
        LoadingBox(Modifier.padding(padding))
    } else if (state.roomsOccupancy.isEmpty()) {
        if (state.error != null) {
            ErrorBox(state.error, onRetry = viewModel::retry, modifier = Modifier.padding(padding))
        } else {
            EmptyBox(
                text = stringResource(R.string.rooms_empty),
                icon = Icons.Default.MeetingRoom,
                modifier = Modifier.padding(padding),
            )
        }
    } else {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            item { SectionHeader(stringResource(R.string.rooms_occupancy_header)) }
            items(state.roomsOccupancy, key = { it.id }) { room ->
                AppListRow(
                    onClick = { viewModel.openRoomFromOccupancy(room) },
                ) {
                    AppListPrimary("${room.shortName} · ${room.name}", emphasized = true)
                    AppListSecondary(
                        when (room.inUse) {
                            true -> stringResource(R.string.room_in_use)
                            false -> stringResource(R.string.room_free)
                            null -> stringResource(R.string.room_status_unknown)
                        },
                    )
                }
                AppListDivider()
            }
        }
    }
}
