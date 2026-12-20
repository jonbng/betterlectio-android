package dk.betterlectio.android.ui.screens.schedule

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dk.betterlectio.android.R
import dk.betterlectio.android.feature.directory.DirectoryEntityKind
import dk.betterlectio.android.feature.schedule.EventStatus
import dk.betterlectio.android.feature.schedule.ScheduleEvent
import dk.betterlectio.android.feature.schedule.lessonActivitySubtitle
import dk.betterlectio.android.feature.schedule.ScheduleMultiDay
import dk.betterlectio.android.feature.schedule.ScheduleQuickWins
import dk.betterlectio.android.feature.schedule.timeLabelText
import dk.betterlectio.android.ui.components.LeadingAccentBar
import dk.betterlectio.android.ui.components.PersonAvatar
import dk.betterlectio.android.ui.theme.scheduleWash
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max

// iOS professional timeline: ~1dp per minute, day starts 08:00
private const val REFERENCE_HOUR = 8
private val MinCardHeight = 30.dp
private val TimeGutter = 52.dp
/** Room under the last row so the '+' button never covers it. */
private val FabClearance = 88.dp

internal data class EventLayout(
    val event: ScheduleEvent,
    val column: Int,
    val totalColumns: Int,
    val startMin: Int,
    val endMin: Int,
)

internal data class CardPlacement(
    val xFraction: Float,
    val widthFraction: Float,
)

/**
 * iOS ModernTimelineListView-style hour grid with subject-tinted cards,
 * overlap columns, and a red now-line with leading dot.
 */
@Composable
fun TimelineDayView(
    date: LocalDate,
    events: List<ScheduleEvent>,
    displayTitle: (ScheduleEvent) -> String,
    accentFor: (ScheduleEvent) -> Color,
    onEventClick: (ScheduleEvent) -> Unit,
    modifier: Modifier = Modifier,
    dayStartHour: Int = REFERENCE_HOUR,
    dayEndHour: Int = 16,
    minuteHeight: Dp = 1.dp,
    /** Scrolls with the day (e.g. the 'I dag' overview on today's page). */
    header: (@Composable () -> Unit)? = null,
    /** Dashed 'Fri · 10.05–11.40' rows between lessons (own schedule). */
    showFreePeriods: Boolean = false,
    /** 'Næste skoledag: …' under the header, or under the empty-day message. */
    nextDayLine: (@Composable () -> Unit)? = null,
) {
    val allDay = events.filter { it.isAllDay }
    val timed = events.filter { !it.isAllDay }
    val freePeriods = remember(timed, date, showFreePeriods) {
        if (showFreePeriods) freePeriodsOn(timed, date) else emptyList()
    }

    val layouts = remember(timed, date, dayStartHour) {
        calculateOverlapLayouts(timed, date, dayStartHour)
    }
    val latestEnd = layouts.maxOfOrNull { it.endMin } ?: ((dayEndHour - dayStartHour) * 60)
    val spanMinutes = max((dayEndHour - dayStartHour) * 60, latestEnd + 40)
    val totalHeight = minuteHeight * spanMinutes
    val scroll = rememberScrollState()
    val now = LocalDateTime.now()
    val showNow = now.toLocalDate() == date

    Column(modifier.fillMaxSize()) {
        if (allDay.isNotEmpty()) {
            AllDayStrip(
                events = allDay,
                displayTitle = displayTitle,
                accentFor = accentFor,
                onEventClick = onEventClick,
            )
        }

        if (timed.isEmpty()) {
            if (header != null || nextDayLine != null) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(scroll),
                ) {
                    header?.invoke()
                    if (allDay.isEmpty()) EmptyDayState(Modifier.fillMaxWidth())
                    nextDayLine?.let {
                        it()
                        Spacer(Modifier.height(FabClearance))
                    }
                }
            } else if (allDay.isEmpty()) {
                EmptyDayState(Modifier.fillMaxSize())
            }
            return@Column
        }

        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(scroll),
        ) {
            header?.invoke()
            nextDayLine?.invoke()
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(totalHeight + 80.dp)
                    .padding(top = 8.dp),
            ) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val laneWidth = maxWidth - TimeGutter
                    val maxHour = dayStartHour + (spanMinutes / 60) + 1
                    for (hour in dayStartHour..maxHour) {
                        val yMin = (hour - dayStartHour) * 60
                        if (yMin < 0 || yMin > spanMinutes + 60) continue
                        Row(
                            Modifier
                                .zIndex(0f)
                                .offset(y = minuteHeight * yMin - 7.dp)
                                .fillMaxWidth()
                                .height(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "%d:00".format(hour),
                                modifier = Modifier
                                    .width(TimeGutter)
                                    .padding(end = 6.dp),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                textAlign = TextAlign.End,
                            )
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(1.dp)
                                    .background(
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                                    ),
                            )
                        }
                    }

                    // Free periods sit under the cards in the lane, between two lessons.
                    freePeriods.forEach { period ->
                        val startMin = minuteOfDay(period.start) - dayStartHour * 60
                        val endMin = minuteOfDay(period.end) - dayStartHour * 60
                        if (startMin < 0 || endMin <= startMin) return@forEach
                        FreePeriodBlock(
                            period = period,
                            // Label at the top: a cancelled card may sit over the rest.
                            labelOnTop = true,
                            modifier = Modifier
                                .zIndex(0.5f)
                                .offset(x = TimeGutter + 2.dp, y = minuteHeight * startMin + 3.dp)
                                .width((laneWidth - 4.dp).coerceAtLeast(24.dp))
                                .height((minuteHeight * (endMin - startMin) - 6.dp).coerceAtLeast(20.dp)),
                        )
                    }

                    // Cancelled leftovers paint first so live/changed cards stay opaque,
                    // rounded, and above the hour grid.
                    val painted = layouts.sortedBy { layout ->
                        if (layout.event.status == EventStatus.CANCELLED) 0 else 1
                    }
                    painted.forEach { layout ->
                        val event = layout.event
                        val top = minuteHeight * layout.startMin
                        val h = (minuteHeight * (layout.endMin - layout.startMin))
                            .coerceAtLeast(MinCardHeight)
                        val placement = overlapPlacement(layout, layouts)
                        val cancelled = event.status == EventStatus.CANCELLED
                        val cardTitle = displayTitle(event)
                        ModernScheduleCard(
                            title = cardTitle,
                            subtitle = lessonActivitySubtitle(event, cardTitle),
                            room = event.room,
                            teacher = event.teacher,
                            teacherId = event.teacherId,
                            status = event.status,
                            accent = accentFor(event),
                            showTeacherAvatar = true,
                            onClick = { onEventClick(event) },
                            modifier = Modifier
                                .zIndex(if (cancelled) 1f else 2f)
                                .offset(
                                    x = TimeGutter + laneWidth * placement.xFraction + 2.dp,
                                    y = top,
                                )
                                .width(
                                    (laneWidth * placement.widthFraction - 4.dp)
                                        .coerceAtLeast(24.dp),
                                )
                                .height(h),
                        )
                    }

                    if (showNow) {
                        val nowMin = (now.hour * 60 + now.minute) - dayStartHour * 60
                        if (nowMin in 0 until spanMinutes) {
                            val y = minuteHeight * nowMin
                            Row(
                                Modifier
                                    .zIndex(3f)
                                    .offset(y = y - 3.dp)
                                    .fillMaxWidth()
                                    .padding(start = TimeGutter - 6.dp)
                                    .height(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFFE53935)),
                                )
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .height(1.5.dp)
                                        .background(Color(0xFFE53935)),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AllDayStrip(
    events: List<ScheduleEvent>,
    displayTitle: (ScheduleEvent) -> String,
    accentFor: (ScheduleEvent) -> Color,
    onEventClick: (ScheduleEvent) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            stringResource(R.string.event_all_day),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            events.forEachIndexed { index, ev ->
                val accent = accentFor(ev)
                val cancelled = ev.status == EventStatus.CANCELLED
                Row(
                    modifier = Modifier
                        .then(if (index == events.lastIndex) Modifier.weight(1f) else Modifier)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (cancelled) {
                                scheme.surfaceVariant
                            } else {
                                scheme.surfaceContainerLow.scheduleWash(accent)
                            },
                        )
                        .clickable { onEventClick(ev) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier
                            .width(3.dp)
                            .height(16.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (cancelled) Color.Transparent else accent),
                    )
                    Text(
                        displayTitle(ev),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textDecoration = if (cancelled) TextDecoration.LineThrough else null,
                    )
                }
            }
        }
    }
}

@Composable
private fun ModernScheduleCard(
    title: String,
    room: String?,
    teacher: String?,
    status: EventStatus,
    accent: Color,
    onClick: () -> Unit,
    showTeacherAvatar: Boolean = false,
    teacherId: String? = null,
    /** Teacher's own lesson title ("Kemi workshop"), shown under the subject. */
    subtitle: String? = null,
    modifier: Modifier = Modifier,
) {
    val cancelled = status == EventStatus.CANCELLED
    val scheme = MaterialTheme.colorScheme
    val bg = if (cancelled) {
        scheme.surfaceVariant
    } else {
        scheme.surfaceContainerLow.scheduleWash(accent)
    }
    val titleColor = scheme.onSurface.copy(alpha = if (cancelled) 0.55f else 1f)
    val metaColor = scheme.onSurfaceVariant
    val shape = RoundedCornerShape(15.dp)

    Box(
        modifier
            .clip(shape)
            .background(bg)
            .clickable(onClick = onClick),
    ) {
        Row(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .padding(start = 6.dp, top = 10.dp, bottom = 10.dp)
                    .width(3.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (cancelled) Color.Transparent else accent),
            )
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .padding(start = 10.dp, end = 12.dp, top = 12.dp, bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        title,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = titleColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textDecoration = if (cancelled) TextDecoration.LineThrough else null,
                    )
                    if (showTeacherAvatar && !teacher.isNullOrBlank()) {
                        PersonAvatar(
                            name = teacher,
                            size = 20.dp,
                            teacherNumericId = teacherId,
                            kind = DirectoryEntityKind.TEACHER,
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    Icon(
                        subjectIcon(title),
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = if (cancelled) metaColor else accent.copy(alpha = 0.8f),
                    )
                }
                // Lesson title on the card itself, not only in the sheet (a5f0019a).
                subtitle?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = titleColor.copy(alpha = titleColor.alpha * 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textDecoration = if (cancelled) TextDecoration.LineThrough else null,
                    )
                }
                val meta = buildList {
                    room?.takeIf { it.isNotBlank() }?.let(::add)
                    teacher?.takeIf { it.isNotBlank() }?.let { add("· $it") }
                }.joinToString(" ")
                if (meta.isNotBlank()) {
                    Text(
                        meta,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = metaColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textDecoration = if (cancelled) TextDecoration.LineThrough else null,
                    )
                }
                Spacer(Modifier.weight(1f, fill = true))
            }
        }

        if (status != EventStatus.NORMAL) {
            Icon(
                imageVector = if (status == EventStatus.CANCELLED) {
                    Icons.Default.Cancel
                } else {
                    Icons.Default.Error
                },
                contentDescription = null,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(14.dp),
                tint = if (status == EventStatus.CANCELLED) {
                    Color(0xFFE53935)
                } else {
                    Color(0xFFFF9800)
                },
            )
        }
    }
}

@Composable
fun EmptyDayState(modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxSize()
            .padding(vertical = 60.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            Icons.Outlined.CalendarMonth,
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
        )
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(R.string.empty_schedule_day),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

internal fun calculateOverlapLayouts(
    timed: List<ScheduleEvent>,
    date: LocalDate,
    dayStartHour: Int,
): List<EventLayout> {
    val minDuration = 29
    // Clamp multi-day ranges to this day's segment so overnight / multi-day
    // events get correct height (not clock-only math across dates).
    val ranges = timed.mapNotNull { event ->
        val segment = ScheduleMultiDay.segmentMinutesOnDay(
            event = event,
            date = date,
            dayStartHour = dayStartHour,
            minDurationMinutes = minDuration,
        )
        if (segment != null) {
            Triple(event, segment.first, segment.second)
        } else {
            // Timed event missing start/end — fall back to a one-hour stub at day start.
            val start = event.start
            val end = event.end
            if (start == null || end == null) {
                Triple(event, 0, minDuration)
            } else {
                null
            }
        }
    }.sortedBy { it.second }

    val columnEndTimes = mutableMapOf<Int, Int>()
    val assignments = mutableListOf<EventLayout>()

    for ((event, startMin, endMin) in ranges) {
        var column = 0
        while ((columnEndTimes[column] ?: 0) > startMin) column++
        columnEndTimes[column] = endMin
        assignments += EventLayout(event, column, 1, startMin, endMin)
    }

    return assignments.map { a ->
        val maxCol = assignments
            .filter { o -> o.startMin < a.endMin && a.startMin < o.endMin }
            .maxOfOrNull { it.column } ?: 0
        a.copy(totalColumns = maxCol + 1)
    }
}

/**
 * Place overlapping cards. When a cancelled leftover shares a slot with a
 * live/changed lesson, keep the leftover visible as a narrow trailing strip
 * instead of a 50/50 split that mutes the real module.
 */
internal fun overlapPlacement(
    layout: EventLayout,
    layouts: List<EventLayout>,
): CardPlacement {
    val cluster = layouts.filter { other ->
        other.startMin < layout.endMin && layout.startMin < other.endMin
    }
    val live = cluster
        .filter { it.event.status != EventStatus.CANCELLED }
        .sortedWith(compareBy<EventLayout> { it.column }.thenBy { it.event.id })
    val cancelled = cluster
        .filter { it.event.status == EventStatus.CANCELLED }
        .sortedWith(compareBy<EventLayout> { it.column }.thenBy { it.event.id })

    if (live.isNotEmpty() && cancelled.isNotEmpty()) {
        val liveShare = 0.70f
        val cancelledShare = 0.30f
        if (layout.event.status == EventStatus.CANCELLED) {
            val index = cancelled.indexOfFirst { it.event.id == layout.event.id }.coerceAtLeast(0)
            val count = cancelled.size
            return CardPlacement(
                xFraction = liveShare + cancelledShare * index / count,
                widthFraction = cancelledShare / count,
            )
        }
        val index = live.indexOfFirst { it.event.id == layout.event.id }.coerceAtLeast(0)
        val count = live.size
        return CardPlacement(
            xFraction = liveShare * index / count,
            widthFraction = liveShare / count,
        )
    }

    val columns = layout.totalColumns.coerceAtLeast(1)
    return CardPlacement(
        xFraction = layout.column.toFloat() / columns,
        widthFraction = 1f / columns,
    )
}

/**
 * Standard (list) day content — subject-tinted cards stacked vertically.
 */
@Composable
fun StandardDayList(
    events: List<ScheduleEvent>,
    displayTitle: (ScheduleEvent) -> String,
    accentFor: (ScheduleEvent) -> Color,
    onEventClick: (ScheduleEvent) -> Unit,
    modifier: Modifier = Modifier,
    /** Scrolls with the day (e.g. the 'I dag' overview on today's page). */
    header: (@Composable () -> Unit)? = null,
    /** The day shown, for dashed 'Fri' rows between lessons; null shows none. */
    freePeriodsDate: LocalDate? = null,
    /** 'Næste skoledag: …' under the header, or under the empty-day message. */
    nextDayLine: (@Composable () -> Unit)? = null,
) {
    val allDay = events.filter { it.isAllDay }
    val timed = events.filter { !it.isAllDay }
    val scheme = MaterialTheme.colorScheme
    val scroll = rememberScrollState()
    val freePeriods = remember(timed, freePeriodsDate) {
        freePeriodsDate?.let { freePeriodsOn(timed, it) }.orEmpty()
    }

    if (events.isEmpty()) {
        if (header != null || nextDayLine != null) {
            Column(modifier.fillMaxSize().verticalScroll(scroll)) {
                header?.invoke()
                EmptyDayState(Modifier.fillMaxWidth())
                nextDayLine?.let {
                    it()
                    Spacer(Modifier.height(FabClearance))
                }
            }
        } else {
            EmptyDayState(modifier.fillMaxSize())
        }
        return
    }

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(scroll),
    ) {
        header?.invoke()
        nextDayLine?.invoke()
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (allDay.isNotEmpty()) {
                AllDayStrip(
                    events = allDay,
                    displayTitle = displayTitle,
                    accentFor = accentFor,
                    onEventClick = onEventClick,
                )
            }
            val pendingFree = freePeriods.toMutableList()
            timed.forEach { event ->
                // A free period goes right before the first lesson that starts after it.
                event.start?.let { start ->
                    pendingFree.filter { !it.end.isAfter(start) }.forEach { period ->
                        FreePeriodBlock(period, Modifier.fillMaxWidth().height(40.dp))
                        pendingFree.remove(period)
                    }
                }
                val accent = accentFor(event)
                val cancelled = event.status == EventStatus.CANCELLED
                val bg = if (cancelled) {
                    scheme.surfaceVariant
                } else {
                    scheme.surfaceContainerLow.scheduleWash(accent)
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(bg)
                        .clickable { onEventClick(event) }
                        .padding(14.dp)
                        .alpha(if (cancelled) 0.55f else 1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LeadingAccentBar(if (cancelled) Color.Transparent else accent)
                    Spacer(Modifier.width(10.dp))
                    Icon(
                        subjectIcon(displayTitle(event)),
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                        tint = accent.copy(alpha = 0.85f),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            displayTitle(event),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textDecoration = if (cancelled) TextDecoration.LineThrough else null,
                        )
                        lessonActivitySubtitle(event, displayTitle(event))?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = scheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            event.timeLabelText(),
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.onSurfaceVariant,
                        )
                        val meta = listOfNotNull(event.room, event.teacher).joinToString(" · ")
                        if (meta.isNotBlank()) {
                            Text(
                                meta,
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    event.teacher?.takeIf { it.isNotBlank() }?.let { t ->
                        PersonAvatar(
                            name = t,
                            size = 28.dp,
                            teacherNumericId = event.teacherId,
                            kind = DirectoryEntityKind.TEACHER,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    if (event.status != EventStatus.NORMAL) {
                        Icon(
                            if (event.status == EventStatus.CANCELLED) Icons.Default.Cancel else Icons.Default.Error,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = if (event.status == EventStatus.CANCELLED) {
                                Color(0xFFE53935)
                            } else {
                                Color(0xFFFF9800)
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.height(80.dp))
        }
    }
}

// ── Free periods ('Fri · 10.05–11.40 (1 t 35 min)') ───────────────────────────

private fun minuteOfDay(t: LocalDateTime): Int = t.hour * 60 + t.minute

/** The page's free periods: only lessons that start on [date] (no multi-day copies). */
private fun freePeriodsOn(timed: List<ScheduleEvent>, date: LocalDate): List<ScheduleQuickWins.FreePeriod> =
    ScheduleQuickWins.freePeriods(timed.filter { it.start?.toLocalDate() == date })

/** "10.05" (Danish) / "10:05". */
@Composable
@ReadOnlyComposable
internal fun quickClock(t: LocalDateTime): String =
    stringResource(R.string.schedule_qw_clock, t.hour, t.minute)

/** "1 t 35 min", "2 t", "40 min". */
@Composable
@ReadOnlyComposable
internal fun quickDuration(minutes: Int): String {
    val (h, m) = ScheduleQuickWins.splitMinutes(minutes)
    return when {
        h == 0 -> stringResource(R.string.schedule_qw_duration_min, m)
        m == 0 -> stringResource(R.string.schedule_qw_duration_h, h)
        else -> stringResource(R.string.schedule_qw_duration_h_min, h, m)
    }
}

/** "tir. 15/12". */
@Composable
@ReadOnlyComposable
internal fun quickShortDate(date: LocalDate): String {
    val days = stringArrayResource(R.array.schedule_qw_weekday_short)
    return stringResource(
        R.string.schedule_qw_short_date,
        days[date.dayOfWeek.value - 1],
        date.dayOfMonth,
        date.monthValue,
    )
}

/** "mandag 4. januar", in the language the strings are in (not the device's). */
@Composable
@ReadOnlyComposable
internal fun quickLongDate(date: LocalDate): String {
    val locale = Locale.forLanguageTag(stringResource(R.string.schedule_qw_locale_tag))
    return DateTimeFormatter.ofPattern(stringResource(R.string.schedule_qw_next_day_pattern), locale).format(date)
}

@Composable
private fun FreePeriodBlock(
    period: ScheduleQuickWins.FreePeriod,
    modifier: Modifier = Modifier,
    labelOnTop: Boolean = false,
) {
    val start = quickClock(period.start)
    val end = quickClock(period.end)
    val label = stringResource(R.string.schedule_qw_free, start, end, quickDuration(period.minutes))
    val spoken = stringResource(R.string.schedule_qw_free_a11y, start, end)
    val outline = MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)
    Box(
        modifier
            .clearAndSetSemantics { contentDescription = spoken }
            .drawBehind {
                val dash = 5.dp.toPx()
                drawRoundRect(
                    color = outline,
                    cornerRadius = CornerRadius(12.dp.toPx()),
                    style = Stroke(
                        width = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash * 0.8f)),
                    ),
                )
            }
            .padding(horizontal = 14.dp)
            .padding(top = if (labelOnTop) 4.dp else 0.dp),
        contentAlignment = if (labelOnTop) Alignment.TopStart else Alignment.CenterStart,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
