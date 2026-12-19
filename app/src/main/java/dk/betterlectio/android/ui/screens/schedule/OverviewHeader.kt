package dk.betterlectio.android.ui.screens.schedule

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.EventBusy
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dk.betterlectio.android.R
import dk.betterlectio.android.core.lectio.scrape.LectioUrls
import dk.betterlectio.android.feature.assignments.DeadlineLabels
import dk.betterlectio.android.feature.forside.AnnouncementLink
import dk.betterlectio.android.feature.forside.ForsideAnnouncement
import dk.betterlectio.android.feature.forside.NeedsYouRanking
import dk.betterlectio.android.feature.schedule.ScheduleEvent
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale

private const val AKTUELT_VISIBLE_ROWS = 3

/**
 * The 'I dag' overview above today's schedule: now/next, 'Brug for dig' and
 * 'Aktuelt fra skolen'. Collapsing hides it for the rest of the day.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayOverviewHeader(
    state: OverviewUiState,
    todayEvents: List<ScheduleEvent>,
    now: LocalDateTime,
    displayTitle: (ScheduleEvent) -> String,
    accentFor: (ScheduleEvent) -> Color,
    onLessonClick: (ScheduleEvent) -> Unit,
    onCollapsedChange: (Boolean) -> Unit,
    onOpenTarget: (NeedsYouRanking.Target) -> Unit,
    onRetryAktuelt: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showAllNeeds by remember { mutableStateOf(false) }
    var showAllAktuelt by remember { mutableStateOf(false) }
    var openAnnouncement by remember { mutableStateOf<ForsideAnnouncement?>(null) }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .animateContentSize(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        if (state.collapsed) {
            CollapsedOverview(
                urgentCount = state.needsYou.size,
                urgent = state.needsYou.any { NeedsYouRanking.isUrgent(it.group) },
                onExpand = { onCollapsedChange(false) },
            )
        } else {
            Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 12.dp)) {
                OverviewTitleRow(onCollapse = { onCollapsedChange(true) })
                Column(Modifier.padding(end = 12.dp)) {
                    NowNextCard(
                        nowNext = remember(todayEvents, now) { NowNext.compute(todayEvents, now) },
                        displayTitle = displayTitle,
                        accentFor = accentFor,
                        onLessonClick = onLessonClick,
                    )
                    Spacer(Modifier.height(16.dp))
                    NeedsYouSection(
                        state = state,
                        now = now,
                        onOpenTarget = onOpenTarget,
                        onShowAll = { showAllNeeds = true },
                        onRetry = onRetryAktuelt,
                    )
                    // The remote kill switch can turn the forside part off: no 'Aktuelt' then.
                    if (state.aktueltEnabled) {
                        Spacer(Modifier.height(16.dp))
                        AktueltSection(
                            state = state,
                            onOpen = { openAnnouncement = it },
                            onShowAll = { showAllAktuelt = true },
                            onRetry = onRetryAktuelt,
                        )
                    }
                }
            }
        }
    }

    if (showAllNeeds) {
        ModalBottomSheet(onDismissRequest = { showAllNeeds = false }) {
            SheetColumn(title = stringResource(R.string.overview_needs_you_title)) {
                state.needsYou.forEach { item ->
                    NeedsYouRow(item, now) {
                        showAllNeeds = false
                        onOpenTarget(item.target)
                    }
                }
            }
        }
    }

    if (showAllAktuelt && state.aktueltEnabled) {
        ModalBottomSheet(onDismissRequest = { showAllAktuelt = false }) {
            SheetColumn(title = stringResource(R.string.overview_aktuelt_title)) {
                state.aktuelt.forEach { announcement ->
                    AnnouncementRow(announcement, maxLines = 3) {
                        openAnnouncement = announcement
                    }
                }
            }
        }
    }

    openAnnouncement?.let { announcement ->
        ModalBottomSheet(onDismissRequest = { openAnnouncement = null }) {
            AnnouncementDetail(announcement)
        }
    }
}

// ── Title / collapsed ────────────────────────────────────────────────────

@Composable
private fun OverviewTitleRow(onCollapse: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val today = remember { LocalDate.now() }
    val dateLabel = remember(today, locale) {
        val weekday = today.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
        val month = today.month.getDisplayName(TextStyle.FULL, locale)
        "$weekday ${today.dayOfMonth}. $month"
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.overview_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                dateLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onCollapse) {
            Icon(
                Icons.Filled.ExpandLess,
                contentDescription = stringResource(R.string.overview_collapse),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun CollapsedOverview(urgentCount: Int, urgent: Boolean, onExpand: () -> Unit) {
    val expandLabel = stringResource(R.string.overview_expand)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = expandLabel, role = Role.Button, onClick = onExpand)
            .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.overview_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        if (urgentCount > 0) {
            CountPill(
                text = pluralStringResource(R.plurals.overview_needs_you_count, urgentCount, urgentCount),
                urgent = urgent,
            )
            Spacer(Modifier.width(4.dp))
        }
        Icon(
            Icons.Filled.ExpandMore,
            contentDescription = expandLabel,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(8.dp),
        )
    }
}

// ── Now / next ───────────────────────────────────────────────────────────

private fun clock(t: LocalDateTime): String = DeadlineLabels.time(t)

@Composable
private fun NowNextCard(
    nowNext: NowNext,
    displayTitle: (ScheduleEvent) -> String,
    accentFor: (ScheduleEvent) -> Color,
    onLessonClick: (ScheduleEvent) -> Unit,
) {
    val event = when (nowNext) {
        is NowNext.Current -> nowNext.event
        is NowNext.Upcoming -> nowNext.event
        else -> null
    }
    if (event == null) {
        Text(
            stringResource(
                if (nowNext is NowNext.DoneForToday) R.string.overview_done_today else R.string.overview_no_lessons,
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 6.dp),
        )
        return
    }
    val accent = accentFor(event)
    val title = displayTitle(event)
    val room = event.room?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.overview_room, it) }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(accent.copy(alpha = 0.12f))
            .clickable(role = Role.Button) { onLessonClick(event) }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(4.dp)
                .height(if (nowNext is NowNext.Current) 56.dp else 36.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(accent),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            when (nowNext) {
                is NowNext.Current -> {
                    Text(
                        stringResource(R.string.overview_now_running, nowNext.minutesLeft),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = listOfNotNull(
                        room,
                        event.end?.let { stringResource(R.string.overview_ends_at, clock(it)) },
                    ).joinToString(" · ")
                    if (meta.isNotBlank()) {
                        Text(
                            meta,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    ElapsedBar(nowNext.progress, accent)
                    nowNext.next?.let { next ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            stringResource(R.string.overview_after, displayTitle(next), clock(next.start!!)),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                is NowNext.Upcoming -> {
                    val main = if (nowNext.minutesUntil <= NowNext.RELATIVE_MINUTES_LIMIT) {
                        stringResource(R.string.overview_next_in, title, nowNext.minutesUntil)
                    } else {
                        stringResource(R.string.overview_next_at, title, clock(event.start!!))
                    }
                    Text(
                        listOfNotNull(main, room).joinToString(" · "),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                else -> Unit
            }
        }
    }
}

@Composable
private fun ElapsedBar(progress: Float, accent: Color) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(RoundedCornerShape(50))
            .background(accent.copy(alpha = 0.2f)),
    ) {
        Box(
            Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .height(4.dp)
                .clip(RoundedCornerShape(50))
                .background(accent),
        )
    }
}

// ── Brug for dig ─────────────────────────────────────────────────────────

@Composable
private fun SectionTitle(text: String, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 32.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() },
        )
        trailing?.invoke()
    }
}

@Composable
private fun NeedsYouSection(
    state: OverviewUiState,
    now: LocalDateTime,
    onOpenTarget: (NeedsYouRanking.Target) -> Unit,
    onShowAll: () -> Unit,
    onRetry: () -> Unit,
) {
    val items = state.needsYou
    SectionTitle(stringResource(R.string.overview_needs_you_title)) {
        if (items.isNotEmpty()) {
            CountPill(
                text = items.size.toString(),
                urgent = items.any { NeedsYouRanking.isUrgent(it.group) },
            )
        }
    }
    when {
        items.isNotEmpty() -> {
            items.take(NeedsYouRanking.VISIBLE_ROWS).forEach { item ->
                NeedsYouRow(item, now) { onOpenTarget(item.target) }
            }
            if (items.size > NeedsYouRanking.VISIBLE_ROWS) {
                TextButton(onClick = onShowAll) {
                    Text(stringResource(R.string.overview_show_all, items.size))
                }
            }
        }
        !state.needsYouHasData && state.aktueltLoading -> LoadingLine(stringResource(R.string.overview_needs_you_loading))
        !state.needsYouHasData -> HintWithRetry(stringResource(R.string.overview_needs_you_unknown), onRetry)
        else -> Row(
            Modifier.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Outlined.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.overview_needs_you_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun groupLabel(group: NeedsYouRanking.Group): String = stringResource(
    when (group) {
        NeedsYouRanking.Group.MISSING_CAUSE -> R.string.overview_group_missing_cause
        NeedsYouRanking.Group.OVERDUE -> R.string.overview_group_overdue
        NeedsYouRanking.Group.TODAY -> R.string.overview_group_today
        NeedsYouRanking.Group.TOMORROW -> R.string.overview_group_tomorrow
        NeedsYouRanking.Group.THIS_WEEK -> R.string.overview_group_this_week
    },
)

private fun shortDay(date: LocalDate, locale: Locale): String =
    "${date.dayOfWeek.getDisplayName(TextStyle.FULL, locale)} ${date.dayOfMonth}/${date.monthValue}"

@Composable
private fun NeedsYouRow(item: NeedsYouRanking.Item, now: LocalDateTime, onClick: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val icon: ImageVector
    val title: String
    val subtitle: String?
    when (item.kind) {
        NeedsYouRanking.Kind.ABSENCE -> {
            icon = Icons.Outlined.EventBusy
            when {
                item.count == 0 -> {
                    title = item.lectioText ?: stringResource(R.string.overview_absence_generic)
                    subtitle = stringResource(R.string.overview_absence_generic_meta)
                }
                item.count >= NeedsYouRanking.ABSENCE_SUMMARY_THRESHOLD -> {
                    title = stringResource(R.string.overview_absence_summary, item.count)
                    subtitle = item.team.ifBlank { null }
                }
                else -> {
                    title = stringResource(R.string.overview_absence_lesson)
                    subtitle = listOfNotNull(
                        item.team.ifBlank { null },
                        item.at?.let { shortDay(it.toLocalDate(), locale) },
                    ).joinToString(" · ").ifBlank { null }
                }
            }
        }
        NeedsYouRanking.Kind.ASSIGNMENT -> {
            icon = Icons.Outlined.Description
            title = item.title
            val due = item.at?.let { at ->
                when {
                    item.group == NeedsYouRanking.Group.OVERDUE ->
                        stringResource(R.string.overview_deadline_was, DeadlineLabels.exact(at, locale))
                    at.toLocalDate() == now.toLocalDate() ->
                        stringResource(R.string.overview_deadline_today, DeadlineLabels.time(at))
                    else -> DeadlineLabels.exact(at, locale)
                }
            }
            subtitle = listOfNotNull(item.team.ifBlank { null }, due).joinToString(" · ").ifBlank { null }
        }
        NeedsYouRanking.Kind.HOMEWORK -> {
            icon = Icons.AutoMirrored.Outlined.MenuBook
            title = item.title.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: item.title
            subtitle = listOfNotNull(
                stringResource(R.string.overview_kind_homework),
                item.team.ifBlank { null },
            ).joinToString(" · ")
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            subtitle?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        GroupChip(item.group)
    }
}

@Composable
private fun GroupChip(group: NeedsYouRanking.Group) {
    val scheme = MaterialTheme.colorScheme
    val (bg, fg) = when (group) {
        NeedsYouRanking.Group.MISSING_CAUSE, NeedsYouRanking.Group.OVERDUE -> scheme.errorContainer to scheme.onErrorContainer
        NeedsYouRanking.Group.TODAY -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        else -> scheme.surfaceVariant to scheme.onSurfaceVariant
    }
    Text(
        groupLabel(group),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = fg,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

@Composable
private fun CountPill(text: String, urgent: Boolean) {
    val scheme = MaterialTheme.colorScheme
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = if (urgent) scheme.onError else scheme.onSecondaryContainer,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (urgent) scheme.error else scheme.secondaryContainer)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
private fun LoadingLine(text: String) {
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(10.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun HintWithRetry(text: String, onRetry: () -> Unit) {
    Column(Modifier.padding(vertical = 2.dp)) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
    }
}

// ── Aktuelt fra skolen ───────────────────────────────────────────────────

@Composable
private fun AktueltSection(
    state: OverviewUiState,
    onOpen: (ForsideAnnouncement) -> Unit,
    onShowAll: () -> Unit,
    onRetry: () -> Unit,
) {
    SectionTitle(stringResource(R.string.overview_aktuelt_title)) {
        if (state.aktueltLoading && state.aktueltLoaded) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
        }
    }
    when {
        !state.aktueltLoaded && state.aktueltError != null ->
            HintWithRetry(stringResource(R.string.overview_aktuelt_error), onRetry)
        !state.aktueltLoaded -> LoadingLine(stringResource(R.string.overview_aktuelt_loading))
        state.aktuelt.isEmpty() -> Text(
            stringResource(R.string.overview_aktuelt_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 6.dp),
        )
        else -> {
            state.aktuelt.take(AKTUELT_VISIBLE_ROWS).forEach { announcement ->
                AnnouncementRow(announcement, maxLines = 2) { onOpen(announcement) }
            }
            if (state.aktuelt.size > AKTUELT_VISIBLE_ROWS) {
                TextButton(onClick = onShowAll) {
                    Text(stringResource(R.string.overview_show_all, state.aktuelt.size))
                }
            }
        }
    }
    if (state.aktueltLoaded && state.aktueltError != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.overview_aktuelt_stale),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
        }
    }
}

@Composable
private fun AnnouncementRow(announcement: ForsideAnnouncement, maxLines: Int, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            Icons.Outlined.Campaign,
            contentDescription = null,
            tint = if (announcement.priority <= 1) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier
                .padding(top = 1.dp)
                .size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                announcement.text.replace('\n', ' '),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
            announcement.dateLabel?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun AnnouncementDetail(announcement: ForsideAnnouncement) {
    val context = LocalContext.current
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 24.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.overview_aktuelt_title),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        announcement.dateLabel?.let {
            Text(it, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        }
        SelectionContainer {
            Text(announcement.text, style = MaterialTheme.typography.bodyLarge)
        }
        if (announcement.links.isNotEmpty()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            announcement.links.forEach { link ->
                LinkButton(link) { openInBrowser(context, link.url) }
            }
        }
    }
}

@Composable
private fun LinkButton(link: AnnouncementLink, onClick: () -> Unit) {
    val isLectio = link.url.startsWith(LectioUrls.ORIGIN, ignoreCase = true)
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Icon(
            Icons.AutoMirrored.Outlined.OpenInNew,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            if (isLectio) stringResource(R.string.overview_open_in_lectio_label, link.label) else link.label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SheetColumn(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        content()
    }
}

/**
 * Opens [url] in the system browser. A plain ACTION_VIEW: the app's Lectio cookies are
 * never handed over, so Lectio pages may ask the student to log in there.
 */
internal fun openInBrowser(context: Context, url: String) {
    val uri = runCatching { Uri.parse(url) }.getOrNull()
    if (uri == null || (uri.scheme != "https" && uri.scheme != "http")) return
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.overview_link_open_failed, Toast.LENGTH_SHORT).show()
    }
}
