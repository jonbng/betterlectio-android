package dk.betterlectio.android.ui.screens.more

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dk.betterlectio.android.R
import dk.betterlectio.android.feature.absence.AbsenceChartSeries
import dk.betterlectio.android.feature.absence.AbsenceOverview
import dk.betterlectio.android.feature.absence.AbsencePresentation
import dk.betterlectio.android.feature.absence.AbsenceRegistration
import dk.betterlectio.android.feature.absence.AbsenceSummary
import dk.betterlectio.android.ui.components.AbsenceBarChart
import dk.betterlectio.android.ui.components.AbsenceRing
import dk.betterlectio.android.ui.components.AppListDivider
import dk.betterlectio.android.ui.components.AppListMeta
import dk.betterlectio.android.ui.components.AppListPrimary
import dk.betterlectio.android.ui.components.AppListRow
import dk.betterlectio.android.ui.components.AppListSecondary
import dk.betterlectio.android.ui.components.LoadingBox
import dk.betterlectio.android.ui.components.SectionHeader
import kotlinx.coroutines.launch

// region Absence (Flutter-style: Oversigt | Registreringer + edit sheet)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AbsenceScreenContent(
    loading: Boolean,
    overview: AbsenceOverview?,
    causes: List<String>,
    displaySubject: (String) -> String,
    onSaveCause: (id: String, cause: String, note: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (loading && overview == null) {
        LoadingBox(modifier)
        return
    }

    var tab by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<AbsenceRegistration?>(null) }

    Column(modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = tab) {
            Tab(
                selected = tab == 0,
                onClick = { tab = 0 },
                text = { Text(stringResource(R.string.absence_tab_overview)) },
            )
            Tab(
                selected = tab == 1,
                onClick = { tab = 1 },
                text = {
                    val missingCount = overview?.missingReasons?.size ?: 0
                    if (missingCount > 0) {
                        Text(
                            "${stringResource(R.string.absence_tab_registrations)} ($missingCount)",
                        )
                    } else {
                        Text(stringResource(R.string.absence_tab_registrations))
                    }
                },
            )
        }
        when (tab) {
            0 -> AbsenceOverviewTab(
                overview = overview,
                displaySubject = displaySubject,
                modifier = Modifier.fillMaxSize(),
            )
            else -> AbsenceRegistrationsTab(
                overview = overview,
                displaySubject = displaySubject,
                onEdit = { editing = it },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    val sheetReg = editing
    if (sheetReg != null) {
        EditAbsenceSheet(
            reg = sheetReg,
            causes = causes,
            displaySubject = displaySubject,
            onDismiss = { editing = null },
            onSave = { cause, note ->
                onSaveCause(sheetReg.id, cause, note)
                editing = null
            },
        )
    }
}

@Composable
internal fun AbsenceOverviewTab(
    overview: AbsenceOverview?,
    displaySubject: (String) -> String,
    modifier: Modifier = Modifier,
) {
    val dual = overview?.let { AbsenceSummary.dual(it) }
    val warning = overview?.let { AbsencePresentation.warningFromOverview(it) }
    val bars = AbsenceChartSeries.fromTeams(overview?.teams.orEmpty()).map { bar ->
        bar.copy(label = displaySubject(bar.label))
    }
    val teams = overview?.teams.orEmpty()
    val regs = overview?.registrations.orEmpty()

    // Use Lectio's own total row. Re-aggregating subject percentages can diverge
    // because the metrics have different denominators and may include Ej hold.
    val totals = overview?.totals
    val regularAssessed = totals?.regular?.assessedPercent ?: dual?.regularFraction
    val regularPeriod = totals?.regular?.periodPercent
    val regularYear = totals?.regular?.yearPercent
    val writtenAssessed = totals?.written?.assessedPercent ?: dual?.writtenFraction
    val writtenPeriod = totals?.written?.periodPercent
    val writtenYear = totals?.written?.yearPercent
    val assessedModules = totals?.regular?.assessedAmount?.current
    val writtenAssessedAmount = totals?.written?.assessedAmount?.current

    fun percentLabel(value: Double?): String = value?.let { "%.1f%%".format(it * 100) } ?: "—"
    fun amountLabel(value: Double?, suffix: String): String =
        value?.let { "%.1f".format(it).trimEnd('0').trimEnd('.') + suffix } ?: "—"

    LazyColumn(modifier = modifier) {
        item {
            SectionHeader(stringResource(R.string.absence_overview))
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    AbsenceRing(
                        fraction = dual?.regularFraction ?: regularAssessed ?: 0.0,
                        size = 80.dp,
                        useSummaryBands = true,
                        oneDecimal = true,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.absence_regular),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    AbsenceRing(
                        fraction = dual?.writtenFraction ?: writtenAssessed ?: 0.0,
                        size = 80.dp,
                        useSummaryBands = true,
                        oneDecimal = true,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.absence_written),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (warning != null) {
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        Icons.Default.Warning,
                        contentDescription = null,
                        tint = Color(0xFFEF6C00),
                    )
                    Text(
                        warning,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (bars.isNotEmpty()) {
            item {
                SectionHeader(stringResource(R.string.absence_chart_modules))
                AbsenceBarChart(bars = bars)
            }
        }

        // Flutter Statistic cards: Normalt / Skriftligt
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AbsenceStatCard(
                    header = stringResource(R.string.absence_regular),
                    rows = listOf(
                        stringResource(R.string.absence_stat_year) to
                            percentLabel(regularYear),
                        stringResource(R.string.absence_period) to
                            percentLabel(regularPeriod),
                        stringResource(R.string.absence_stat_current) to
                            percentLabel(regularAssessed),
                        stringResource(R.string.absence_modules) to
                            amountLabel(assessedModules, " moduler"),
                    ),
                    modifier = Modifier.weight(1f),
                )
                AbsenceStatCard(
                    header = stringResource(R.string.absence_written),
                    rows = listOf(
                        stringResource(R.string.absence_stat_year) to
                            percentLabel(writtenYear),
                        stringResource(R.string.absence_period) to
                            percentLabel(writtenPeriod),
                        stringResource(R.string.absence_stat_current) to
                            percentLabel(writtenAssessed),
                        stringResource(R.string.absence_modules) to
                            amountLabel(writtenAssessedAmount, " t"),
                    ),
                    modifier = Modifier.weight(1f),
                )
            }
        }

        if (teams.isNotEmpty()) {
            item { SectionHeader(stringResource(R.string.absence_per_subject)) }
            items(teams, key = { "team-${it.team}" }) { row ->
                AppListRow(
                    leading = {
                        AbsenceRing(
                            fraction = row.regularFinalPercent,
                            size = 44.dp,
                            useSummaryBands = true,
                            oneDecimal = false,
                        )
                    },
                ) {
                    AppListPrimary(displaySubject(row.team), emphasized = true)
                    AppListSecondary(
                        stringResource(
                            R.string.absence_period_assessed,
                            "%.1f".format(row.regularCurrentPercent * 100),
                            "%.1f".format(row.regularFinalPercent * 100),
                        ),
                    )
                    if (row.assignmentFinalDisplayPercent > 0) {
                        AppListMeta(
                            stringResource(
                                R.string.absence_assignments_pct,
                                "%.1f".format(row.assignmentFinalDisplayPercent * 100),
                            ),
                        )
                    }
                }
                AppListDivider()
            }
        }

        if (regs.isNotEmpty()) {
            item {
                val suffix = if (regs.size == 1) {
                    ""
                } else {
                    stringResource(R.string.absence_total_count_suffix_plural)
                }
                Text(
                    stringResource(R.string.absence_total_count, regs.size, suffix),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                )
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
internal fun AbsenceStatCard(
    header: String,
    rows: List<Pair<String, String>>,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(
                header,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            rows.forEach { (title, value) ->
                HorizontalDivider(
                    Modifier.padding(vertical = 6.dp),
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.2f),
                )
                Text(
                    title,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                )
                Text(
                    value,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun AbsenceRegistrationsTab(
    overview: AbsenceOverview?,
    displaySubject: (String) -> String,
    onEdit: (AbsenceRegistration) -> Unit,
    modifier: Modifier = Modifier,
) {
    val missing = overview?.missingReasons.orEmpty()
        .let { AbsencePresentation.sortNewestFirst(it) }
    val filled = overview?.withCause.orEmpty()
        .let { AbsencePresentation.sortNewestFirst(it) }

    if (missing.isEmpty() && filled.isEmpty()) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text(
                stringResource(R.string.absence_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(24.dp),
            )
        }
        return
    }

    LazyColumn(modifier = modifier) {
        if (missing.isNotEmpty()) {
            item {
                SectionHeader(
                    "${stringResource(R.string.absence_missing_section)} (${missing.size})",
                )
            }
            items(missing, key = { "miss-${it.id}" }) { reg ->
                AbsenceRegistrationRow(
                    reg = reg,
                    displaySubject = displaySubject,
                    onClick = { onEdit(reg) },
                )
                AppListDivider()
            }
        }
        if (filled.isNotEmpty()) {
            item {
                SectionHeader(
                    "${stringResource(R.string.absence_filled_section)} (${filled.size})",
                )
            }
            items(filled, key = { "reg-${it.id}" }) { reg ->
                AbsenceRegistrationRow(
                    reg = reg,
                    displaySubject = displaySubject,
                    onClick = { onEdit(reg) },
                )
                AppListDivider()
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
internal fun AbsenceRegistrationRow(
    reg: AbsenceRegistration,
    displaySubject: (String) -> String,
    onClick: () -> Unit,
) {
    val hold = reg.team.ifBlank { reg.activityTitle }
    val subjectName = displaySubject(hold)
    val fraction = reg.percent ?: 0.0
    val missingLabel = stringResource(R.string.absence_missing_label)
    val causeLine = buildString {
        if (reg.missingCause || reg.cause.isBlank()) {
            append(missingLabel)
        } else {
            append(reg.cause)
        }
        if (reg.note.isNotBlank()) {
            append(" · ")
            append(reg.note)
        }
    }
    val dateLabel = reg.dateTimeLabel.ifBlank {
        reg.date?.toString().orEmpty()
    }

    AppListRow(
        onClick = onClick,
        leading = {
            AbsenceRing(
                fraction = fraction,
                size = 48.dp,
                useSummaryBands = false,
                approved = reg.isApproved,
                oneDecimal = false,
            )
        },
        trailing = {
            Icon(
                Icons.Default.Edit,
                contentDescription = stringResource(R.string.absence_edit_title),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        },
    ) {
        AppListPrimary(subjectName.ifBlank { "—" }, emphasized = true)
        if (dateLabel.isNotBlank() || reg.week.isNotBlank()) {
            val meta = listOfNotNull(
                dateLabel.takeIf { it.isNotBlank() },
                reg.week.takeIf { it.isNotBlank() }?.let {
                    stringResource(R.string.absence_week, it)
                },
            ).joinToString(" · ")
            AppListMeta(meta)
        }
        AppListSecondary(
            causeLine,
            maxLines = 2,
        )
        if (reg.lessonTitle.isNotBlank() && reg.lessonTitle != hold) {
            AppListMeta(reg.lessonTitle)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditAbsenceSheet(
    reg: AbsenceRegistration,
    causes: List<String>,
    displaySubject: (String) -> String,
    onDismiss: () -> Unit,
    onSave: (cause: String, note: String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedCause by remember(reg.id) {
        mutableStateOf(
            causes.firstOrNull { it.equals(reg.cause, ignoreCase = true) }
                ?: reg.cause.takeIf { it.isNotBlank() },
        )
    }
    var note by remember(reg.id) { mutableStateOf(reg.note) }
    val scope = rememberCoroutineScope()
    val canSave = !selectedCause.isNullOrBlank() &&
        (
            !selectedCause.equals(reg.cause, ignoreCase = true) ||
                note != reg.note ||
                reg.missingCause
            )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.absence_edit_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )

            val hold = reg.team.ifBlank { reg.activityTitle }
            Text(
                displaySubject(hold),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
            )
            val detail = listOfNotNull(
                reg.lessonTitle.takeIf { it.isNotBlank() },
                reg.dateTimeLabel.takeIf { it.isNotBlank() },
                reg.teacher.takeIf { it.isNotBlank() },
                reg.room.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            if (detail.isNotBlank()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Text(
                stringResource(R.string.absence_edit_cause),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                causes.forEach { cause ->
                    val selected = cause.equals(selectedCause, ignoreCase = true)
                    Surface(
                        onClick = { selectedCause = cause },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) {
                            causeColor(cause).copy(alpha = 0.18f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        border = if (selected) {
                            BorderStroke(1.5.dp, causeColor(cause))
                        } else {
                            null
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            cause,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) {
                                causeColor(cause)
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        )
                    }
                }
            }

            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.absence_edit_note)) },
                placeholder = { Text(stringResource(R.string.absence_edit_note_hint)) },
                minLines = 2,
                maxLines = 4,
            )

            Button(
                onClick = {
                    val c = selectedCause ?: return@Button
                    scope.launch { sheetState.hide() }.invokeOnCompletion {
                        onSave(c, note.trim())
                    }
                },
                enabled = canSave,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
            ) {
                Text(stringResource(R.string.absence_edit_save))
            }
        }
    }
}

/** Flutter colorFromCause-ish mapping for selected cause accents. */
internal fun causeColor(cause: String): Color = when {
    cause.contains("Syg", ignoreCase = true) -> Color(0xFFB71C1C)
    cause.contains("Privat", ignoreCase = true) -> Color(0xFF0D47A1)
    cause.contains("Skole", ignoreCase = true) -> Color(0xFF1B5E20)
    cause.contains("sent", ignoreCase = true) -> Color(0xFFF9A825)
    else -> Color(0xFF455A64)
}

// endregion
