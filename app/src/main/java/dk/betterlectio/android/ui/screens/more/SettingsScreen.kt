package dk.betterlectio.android.ui.screens.more

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.betterlectio.android.R
import dk.betterlectio.android.core.i18n.UiText
import dk.betterlectio.android.feature.settings.AppLanguage
import dk.betterlectio.android.feature.settings.AppearanceMode
import dk.betterlectio.android.feature.settings.CalendarStyle
import dk.betterlectio.android.feature.settings.SettingsStore
import dk.betterlectio.android.ui.components.AppListDivider
import dk.betterlectio.android.ui.components.AppListPrimary
import dk.betterlectio.android.ui.components.AppListRow
import dk.betterlectio.android.ui.components.AppListSecondary
import dk.betterlectio.android.ui.components.EmptyBox
import dk.betterlectio.android.ui.components.SectionHeader

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SubjectEditSheet(
    code: String,
    displayName: String,
    defaultName: String,
    colorHue: Int,
    curatedHues: List<Int>,
    hasOverride: Boolean,
    onDismiss: () -> Unit,
    onSave: (displayName: String?, colorHue: Int?) -> Unit,
    onReset: () -> Unit,
) {
    var name by remember(code) {
        mutableStateOf(if (displayName == defaultName) "" else displayName)
    }
    var selectedHue by remember(code, colorHue) { mutableStateOf(colorHue) }
    val previewName = name.trim().ifEmpty { defaultName }
    val previewColor = Color(
        dk.betterlectio.android.feature.supabase.SupabaseSubjectService.hueToArgb(selectedHue),
    )

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp)
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .size(88.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(previewColor.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(previewColor),
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                previewName,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                code.uppercase(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.settings_subject_rename)) },
                placeholder = { Text(defaultName) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(R.string.settings_subject_color),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                curatedHues.forEachIndexed { index, hue ->
                    val argb = dk.betterlectio.android.feature.supabase.SupabaseSubjectService.hueToArgb(hue)
                    val selected = selectedHue == hue
                    val colorLabel = stringResource(R.string.settings_subject_color_option, index + 1)
                    Box(
                        Modifier
                            .size(48.dp)
                            .selectable(
                                selected = selected,
                                role = Role.RadioButton,
                                onClick = { selectedHue = hue },
                            )
                            .semantics { contentDescription = colorLabel },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color(argb))
                                .then(
                                    if (selected) {
                                        Modifier.border(
                                            2.dp,
                                            MaterialTheme.colorScheme.onSurface,
                                            CircleShape,
                                        )
                                    } else {
                                        Modifier
                                    },
                                ),
                        )
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (hasOverride) {
                    TextButton(onClick = onReset) {
                        Text(stringResource(R.string.settings_subject_reset))
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_cancel))
                }
                TextButton(
                    onClick = {
                        onSave(
                            name.trim().ifEmpty { defaultName },
                            selectedHue,
                        )
                    },
                ) {
                    Text(stringResource(R.string.settings_subject_rename_save))
                }
            }
        }
    }

}

@Composable
internal fun SettingsContent(
    state: MoreUiState,
    viewModel: MoreViewModel,
    listState: LazyListState,
    padding: PaddingValues,
    onOpenExtensionInvite: () -> Unit,
) {
    val appearance by viewModel.appearance.collectAsStateWithLifecycle()
    val language by viewModel.language.collectAsStateWithLifecycle()
    val calendarStyle by viewModel.calendarStyle.collectAsStateWithLifecycle()
    val useSubjectColors by viewModel.useSubjectColors.collectAsStateWithLifecycle()
    val notifEvents by viewModel.notifEvents.collectAsStateWithLifecycle()
    val notifMessages by viewModel.notifMessages.collectAsStateWithLifecycle()
    val notifAssignments by viewModel.notifAssignments.collectAsStateWithLifecycle()
    val notifDeadlineReminders by viewModel.notifDeadlineReminders.collectAsStateWithLifecycle()
    val notifHomeworkReminder by viewModel.notifHomeworkReminder.collectAsStateWithLifecycle()
    val notifLiveLesson by viewModel.notifLiveLesson.collectAsStateWithLifecycle()
    val disableSignature by viewModel.disableSignature.collectAsStateWithLifecycle()
    val notificationHistory by viewModel.notificationHistory.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var confirmClearCache by remember { mutableStateOf(false) }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(padding),
    ) {
        item { SectionHeader(stringResource(R.string.settings_appearance)) }
        items(AppearanceMode.entries.toList(), key = { "appearance-${it.name}" }) { mode ->
            val label = when (mode) {
                AppearanceMode.SYSTEM -> stringResource(R.string.settings_appearance_system)
                AppearanceMode.LIGHT -> stringResource(R.string.settings_appearance_light)
                AppearanceMode.DARK -> stringResource(R.string.settings_appearance_dark)
            }
            AppListRow(
                onClick = { viewModel.setAppearance(mode) },
                trailing = {
                    if (appearance == mode) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
            ) {
                AppListPrimary(label, emphasized = appearance == mode)
            }
            AppListDivider()
        }

        item { SectionHeader(stringResource(R.string.settings_language)) }
        items(AppLanguage.entries.toList(), key = { "language-${it.name}" }) { lang ->
            val label = when (lang) {
                AppLanguage.SYSTEM -> stringResource(R.string.settings_language_system)
                AppLanguage.DANISH -> stringResource(R.string.settings_language_danish)
                AppLanguage.ENGLISH -> stringResource(R.string.settings_language_english)
            }
            AppListRow(
                onClick = { viewModel.setLanguage(lang) },
                trailing = {
                    if (language == lang) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
            ) {
                AppListPrimary(label, emphasized = language == lang)
            }
            AppListDivider()
        }

        item { SectionHeader(stringResource(R.string.settings_calendar)) }
        items(CalendarStyle.entries.toList(), key = { "calendar-${it.name}" }) { style ->
            val title = if (style == CalendarStyle.PROFESSIONAL) {
                stringResource(R.string.settings_calendar_timeline)
            } else {
                stringResource(R.string.settings_calendar_list)
            }
            val hint = if (style == CalendarStyle.PROFESSIONAL) {
                stringResource(R.string.settings_calendar_timeline_hint)
            } else {
                stringResource(R.string.settings_calendar_list_hint)
            }
            AppListRow(
                onClick = { viewModel.setCalendarStyle(style) },
                trailing = {
                    if (calendarStyle == style) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
            ) {
                AppListPrimary(title, emphasized = calendarStyle == style)
                AppListSecondary(hint, maxLines = 2)
            }
            AppListDivider()
        }

        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_use_subject_colors)) },
                supportingContent = {
                    Text(stringResource(R.string.settings_use_subject_colors_hint))
                },
                trailingContent = {
                    Switch(
                        checked = useSubjectColors,
                        onCheckedChange = viewModel::setUseSubjectColors,
                    )
                },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
            )
            AppListDivider()
        }

        item {
            AppListRow(onClick = { viewModel.navigate(MoreDestination.SUBJECT_COLORS) }) {
                AppListPrimary(stringResource(R.string.settings_subject_colors), emphasized = true)
                AppListSecondary(stringResource(R.string.settings_subject_colors_hint), maxLines = 2)
            }
            AppListDivider()
        }

        item { SectionHeader(stringResource(R.string.settings_notifications)) }
        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_notif_events)) },
                trailingContent = {
                    Switch(checked = notifEvents, onCheckedChange = viewModel::setNotifEvents)
                },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_notif_messages)) },
                trailingContent = {
                    Switch(checked = notifMessages, onCheckedChange = viewModel::setNotifMessages)
                },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_notif_assignments)) },
                trailingContent = {
                    Switch(checked = notifAssignments, onCheckedChange = viewModel::setNotifAssignments)
                },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_notif_deadline_reminders)) },
                supportingContent = { Text(stringResource(R.string.settings_notif_deadline_reminders_hint)) },
                trailingContent = {
                    Switch(
                        checked = notifDeadlineReminders,
                        onCheckedChange = viewModel::setNotifDeadlineReminders,
                    )
                },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_notif_homework_reminder)) },
                supportingContent = { Text(stringResource(R.string.settings_notif_homework_reminder_hint)) },
                trailingContent = {
                    Switch(
                        checked = notifHomeworkReminder,
                        onCheckedChange = viewModel::setNotifHomeworkReminder,
                    )
                },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_notif_live_lesson)) },
                supportingContent = { Text(stringResource(R.string.settings_notif_live_lesson_hint)) },
                trailingContent = {
                    Switch(
                        checked = notifLiveLesson,
                        onCheckedChange = viewModel::setNotifLiveLesson,
                    )
                },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
            )
            AppListDivider()
        }

        item { SectionHeader(stringResource(R.string.calendar_feed_title)) }
        item {
            CalendarFeedCard()
            AppListDivider()
        }

        item { SectionHeader(stringResource(R.string.settings_messages)) }
        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_disable_signature)) },
                supportingContent = {
                    Text(stringResource(R.string.settings_disable_signature_hint))
                },
                trailingContent = {
                    Switch(
                        checked = disableSignature,
                        onCheckedChange = viewModel::setDisableSignature,
                    )
                },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
            )
            AppListDivider()
        }

        item {
            AppListRow(onClick = { viewModel.navigate(MoreDestination.NOTIF_HISTORY) }) {
                AppListPrimary(stringResource(R.string.settings_notif_history), emphasized = true)
                AppListSecondary(
                    if (notificationHistory.isEmpty()) {
                        stringResource(R.string.settings_notif_history_empty)
                    } else {
                        pluralStringResource(
                            R.plurals.settings_notif_history_count,
                            notificationHistory.size,
                            notificationHistory.size,
                        )
                    },
                )
            }
            AppListDivider()
        }

        item { SectionHeader(stringResource(R.string.settings_section_data)) }
        item {
            AppListRow(
                onClick = onOpenExtensionInvite,
            ) {
                AppListPrimary(stringResource(R.string.settings_browser_extension), emphasized = true)
                AppListSecondary(SettingsStore.DOWNLOAD_URL_DISPLAY, maxLines = 1)
            }
            AppListDivider()
            AppListRow(
                onClick = {
                    try {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(viewModel.privacyPolicyUrl)),
                        )
                    } catch (_: ActivityNotFoundException) {
                        // No browser (kiosk / work profile): say so instead of crashing.
                        viewModel.showMessage(UiText.Res(R.string.link_open_failed))
                    }
                },
            ) {
                AppListPrimary(stringResource(R.string.settings_privacy), emphasized = true)
                AppListSecondary(viewModel.privacyPolicyUrl, maxLines = 1)
            }
            AppListDivider()
            AppListRow(
                onClick = {
                    val act = context as? android.app.Activity
                    if (act != null) viewModel.checkForUpdatesWithActivity(act)
                    else viewModel.checkForUpdates()
                },
                leading = {
                    Icon(
                        Icons.Default.SystemUpdate,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
            ) {
                AppListPrimary(stringResource(R.string.settings_check_updates), emphasized = true)
                AppListSecondary(stringResource(R.string.settings_version, viewModel.appVersion()))
            }
            AppListDivider()
            AppListRow(
                onClick = { confirmClearCache = true },
                leading = {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
            ) {
                AppListPrimary(stringResource(R.string.settings_clear_cache), emphasized = true)
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmClearCache) {
        ConfirmDialog(
            title = stringResource(R.string.clear_cache_confirm_title),
            text = stringResource(R.string.clear_cache_confirm_body),
            confirmLabel = stringResource(R.string.settings_clear_cache),
            onConfirm = {
                confirmClearCache = false
                viewModel.clearCache()
            },
            onDismiss = { confirmClearCache = false },
        )
    }
}

/** Settings → Fag: names and colours per subject, sync and reset. */
@Composable
internal fun SubjectColorsContent(
    viewModel: MoreViewModel,
    listState: LazyListState,
    padding: PaddingValues,
) {
    val lessonMappings by viewModel.lessonMappings.collectAsStateWithLifecycle()
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(padding),
    ) {
        item {
            Text(
                stringResource(R.string.settings_subject_colors_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
            AppListRow(onClick = viewModel::pullSubjectSync) {
                AppListPrimary(stringResource(R.string.settings_sync_subjects), emphasized = true)
                AppListSecondary(stringResource(R.string.settings_sync_subjects_hint))
            }
            AppListDivider()
        }
        @Suppress("UNUSED_EXPRESSION")
        lessonMappings
        val subjects = viewModel.availableSubjects()
        items(subjects, key = { it.code }) { subject ->
            val accent = Color(viewModel.colorForSubject(subject.code))
            val customized = viewModel.hasSubjectOverride(subject.code)
            val canEdit = subject.mappingId != null ||
                lessonMappings.containsKey(subject.code)
            AppListRow(
                onClick = if (canEdit) {
                    { viewModel.openSubjectEditor(subject.code) }
                } else {
                    null
                },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(accent.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .size(14.dp)
                                .clip(CircleShape)
                                .background(accent),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        AppListPrimary(subject.name, emphasized = true)
                        if (customized) {
                            AppListSecondary(stringResource(R.string.settings_subject_customized))
                        } else {
                            AppListSecondary(subject.code.uppercase())
                        }
                    }
                    Box(
                        Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(accent)
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant,
                                CircleShape,
                            ),
                    )
                }
            }
            AppListDivider()
        }
        item {
            val hasAnyCustom = subjects.any { viewModel.hasSubjectOverride(it.code) }
            TextButton(
                onClick = viewModel::resetAllSubjects,
                enabled = hasAnyCustom,
                modifier = Modifier.padding(horizontal = 8.dp),
            ) {
                Text(stringResource(R.string.settings_subject_reset_all))
            }
            AppListDivider()
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

/** Settings → Notifikationshistorik. */
@Composable
internal fun NotificationHistoryContent(
    viewModel: MoreViewModel,
    listState: LazyListState,
    padding: PaddingValues,
) {
    val notificationHistory by viewModel.notificationHistory.collectAsStateWithLifecycle()
    if (notificationHistory.isEmpty()) {
        EmptyBox(
            text = stringResource(R.string.settings_notif_history_empty),
            icon = Icons.Outlined.NotificationsNone,
            modifier = Modifier.padding(padding),
        )
        return
    }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(padding),
    ) {
        items(notificationHistory) { entry ->
            val text = entry.substringAfter('|', entry)
            AppListRow { AppListSecondary(text, maxLines = 3) }
            AppListDivider()
        }
        item {
            TextButton(
                onClick = viewModel::clearNotificationHistory,
                modifier = Modifier.padding(horizontal = 8.dp),
            ) {
                Text(stringResource(R.string.settings_notif_history_clear))
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
