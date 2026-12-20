package dk.betterlectio.android.ui.screens.notifications

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.EditCalendar
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.EventAvailable
import androidx.compose.material.icons.filled.EventBusy
import androidx.compose.material.icons.filled.Grade
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material.icons.filled.PersonOff
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.betterlectio.android.R
import dk.betterlectio.android.feature.notifications.NotificationCheckStatus
import dk.betterlectio.android.feature.notifications.NotificationEntry
import dk.betterlectio.android.feature.notifications.NotificationKind
import dk.betterlectio.android.ui.components.AppListDivider
import dk.betterlectio.android.ui.components.AppListRow
import dk.betterlectio.android.ui.components.EmptyBox
import dk.betterlectio.android.ui.components.SectionHeader
import dk.betterlectio.android.ui.theme.BrandBlue
import dk.betterlectio.android.ui.theme.StatusCancelled
import dk.betterlectio.android.ui.theme.StatusChanged
import kotlinx.coroutines.delay
import java.time.ZoneId

/**
 * Notifikationer: everything the app has notified about, grouped by day. A tap marks a row
 * read and opens what it is about. Hosted by Mere (`MoreDestination.NOTIF_HISTORY`).
 */
@Composable
fun NotificationCentreScreen(
    listState: LazyListState,
    padding: PaddingValues,
    viewModel: NotificationCentreViewModel = hiltViewModel(),
) {
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val unread by viewModel.unreadCount.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    // Re-renders the "for 12 min. siden" text and the day groups once a minute.
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            nowMs = System.currentTimeMillis()
        }
    }
    val zone = remember { ZoneId.systemDefault() }
    val today = remember(nowMs) { java.time.Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate() }
    val locale = LocalConfiguration.current.locales[0]
    val sections = remember(entries, today) { NotificationCentreModel.sections(entries, today, zone) }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(padding),
    ) {
        item(key = "status") {
            CentreHeader(
                status = status,
                nowMs = nowMs,
                canMarkRead = unread > 0,
                canClear = entries.isNotEmpty(),
                onMarkAllRead = viewModel::markAllRead,
                onClear = { confirmClear = true },
            )
        }
        if (sections.isEmpty()) {
            item(key = "empty") {
                EmptyBox(
                    text = stringResource(R.string.notif_centre_empty_title),
                    description = stringResource(R.string.notif_centre_empty_body),
                    icon = Icons.Outlined.NotificationsNone,
                    modifier = Modifier.padding(top = 48.dp),
                )
            }
        }
        sections.forEach { section ->
            item(key = "header-${section.group}") {
                SectionHeader(
                    when (section.group) {
                        NotificationCentreModel.Group.TODAY -> stringResource(R.string.notif_centre_today)
                        NotificationCentreModel.Group.YESTERDAY -> stringResource(R.string.notif_centre_yesterday)
                        NotificationCentreModel.Group.EARLIER -> stringResource(R.string.notif_centre_earlier)
                    },
                )
            }
            items(section.entries, key = { it.id }) { entry ->
                NotificationRow(
                    entry = entry,
                    time = NotificationCentreModel.timeLabel(entry.postedAt, today, zone, locale),
                    onClick = { viewModel.open(entry) },
                )
                AppListDivider()
            }
        }
        item(key = "bottom") { Spacer(Modifier.height(24.dp)) }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.notif_centre_clear_confirm_title)) },
            text = { Text(stringResource(R.string.notif_centre_clear_confirm_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        viewModel.clear()
                    },
                ) { Text(stringResource(R.string.notif_centre_clear)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@Composable
private fun CentreHeader(
    status: NotificationCheckStatus,
    nowMs: Long,
    canMarkRead: Boolean,
    canClear: Boolean,
    onMarkAllRead: () -> Unit,
    onClear: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (status.paused) Icons.Outlined.PauseCircle else Icons.Outlined.CheckCircle,
                contentDescription = null,
                tint = if (status.paused) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.size(6.dp))
            Text(
                statusText(status, nowMs),
                style = MaterialTheme.typography.bodySmall,
                color = if (status.paused) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(onClick = onMarkAllRead, enabled = canMarkRead) {
                Text(stringResource(R.string.notif_centre_mark_all_read))
            }
            TextButton(onClick = onClear, enabled = canClear) {
                Text(stringResource(R.string.notif_centre_clear))
            }
        }
    }
}

@Composable
private fun statusText(status: NotificationCheckStatus, nowMs: Long): String {
    if (status.paused) return stringResource(R.string.notif_centre_paused)
    val checked = status.checkedAtMs ?: return stringResource(R.string.notif_centre_not_checked)
    val span = when (val ago = NotificationCentreModel.ago(checked, nowMs)) {
        NotificationCentreModel.Ago.JustNow -> return stringResource(R.string.notif_centre_checked_now)
        is NotificationCentreModel.Ago.Minutes -> stringResource(R.string.notif_centre_ago_minutes, ago.n)
        is NotificationCentreModel.Ago.Hours -> stringResource(R.string.notif_centre_ago_hours, ago.n)
        is NotificationCentreModel.Ago.Days -> pluralStringResource(R.plurals.notif_centre_ago_days, ago.n, ago.n)
    }
    return stringResource(R.string.notif_centre_checked, span)
}

@Composable
private fun NotificationRow(entry: NotificationEntry, time: String, onClick: () -> Unit) {
    val (icon, color) = kindVisual(entry.kind)
    val unreadLabel = pluralStringResource(R.plurals.notif_centre_unread, 1, 1)
    AppListRow(
        onClick = onClick,
        modifier = if (entry.read) Modifier else Modifier.semantics { contentDescription = unreadLabel },
        leading = {
            Box(
                Modifier
                    .size(36.dp)
                    .background(color.copy(alpha = 0.14f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
            }
        },
        trailing = {
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    time,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (entry.read) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                )
                if (!entry.read) {
                    Spacer(Modifier.height(6.dp))
                    Box(
                        Modifier
                            .size(8.dp)
                            .background(MaterialTheme.colorScheme.primary, CircleShape),
                    )
                }
            }
        },
    ) {
        Text(
            entry.title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (entry.read) FontWeight.Normal else FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (entry.body.isNotBlank()) {
            Text(
                entry.body,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (entry.read) FontWeight.Normal else FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun kindVisual(kind: NotificationKind): Pair<ImageVector, Color> = when (kind) {
    NotificationKind.CHANGED -> Icons.Filled.EditCalendar to StatusChanged
    NotificationKind.CANCELLED -> Icons.Filled.EventBusy to StatusCancelled
    NotificationKind.REINSTATED -> Icons.Filled.EventAvailable to Color(0xFF2E9E5B)
    NotificationKind.ROOM -> Icons.Filled.MeetingRoom to Color(0xFF00897B)
    NotificationKind.HOMEWORK -> Icons.AutoMirrored.Filled.MenuBook to Color(0xFF8E24AA)
    NotificationKind.MESSAGE -> Icons.Filled.Email to BrandBlue
    NotificationKind.ASSIGNMENT -> Icons.AutoMirrored.Outlined.Assignment to Color(0xFF039BE5)
    NotificationKind.DEADLINE -> Icons.Filled.Alarm to Color(0xFFF4511E)
    NotificationKind.GRADE -> Icons.Filled.Grade to Color(0xFF0B8043)
    NotificationKind.ABSENCE -> Icons.Filled.PersonOff to Color(0xFFC2185B)
    NotificationKind.OTHER -> Icons.Outlined.Notifications to MaterialTheme.colorScheme.onSurfaceVariant
}

/** Unread count for the Mere row badge. */
@Composable
fun rememberUnreadNotificationCount(viewModel: NotificationCentreViewModel = hiltViewModel()): Int {
    val count by viewModel.unreadCount.collectAsStateWithLifecycle()
    return count
}
