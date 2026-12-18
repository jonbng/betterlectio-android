package dk.betterlectio.android.ui.screens.more

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dk.betterlectio.android.R
import dk.betterlectio.android.feature.grades.DiplomaLine
import dk.betterlectio.android.feature.grades.GradeAverage
import dk.betterlectio.android.feature.grades.GradeColumn
import dk.betterlectio.android.feature.grades.GradeNoteEntry
import dk.betterlectio.android.feature.grades.GradeRow
import dk.betterlectio.android.feature.grades.GradeSubjectDetail
import dk.betterlectio.android.ui.components.AppListDivider
import dk.betterlectio.android.ui.components.AppListMeta
import dk.betterlectio.android.ui.components.AppListPrimary
import dk.betterlectio.android.ui.components.AppListRow
import dk.betterlectio.android.ui.components.AppListSecondary
import dk.betterlectio.android.ui.components.SectionHeader

@Composable
internal fun GradesOverviewContent(
    report: dk.betterlectio.android.feature.grades.GradesReport?,
    selectedColumnKey: String?,
    onSelectColumn: (String?) -> Unit,
    onOpenDetail: (GradeRow) -> Unit,
    listState: androidx.compose.foundation.lazy.LazyListState,
    modifier: Modifier = Modifier,
) {
    val columns = report?.columns.orEmpty()
    val grades = report?.grades.orEmpty()
    val notes = report?.notes.orEmpty()
    val diplomaTypes = report?.diplomaTypes.orEmpty()
    val protocolLines = report?.protocolLines.orEmpty()
    val alerts = report?.alerts.orEmpty()
    val visible = GradeAverage.filterRows(grades, selectedColumnKey)
    val isAll = selectedColumnKey == null
    val columnAverages = remember(grades, columns) {
        GradeAverage.columnAverages(grades, columns)
    }
    val gradeDistribution = remember(grades) {
        val order = listOf("12", "10", "7", "4", "02", "00", "-3")
        val counts = grades.mapNotNull { row ->
            GradeAverage.representativeGrade(row)?.value?.trim()?.let { value ->
                GradeAverage.gradeToNumber(value)?.let { value to it }
            }
        }.groupingBy { it.first }.eachCount()
        order.mapNotNull { grade -> counts[grade]?.let { grade to it } }
    }
    val singleAvg = selectedColumnKey?.let { GradeAverage.weightedAverageDisplay(grades, it) }
    val typeLabel = selectedColumnKey?.let { key ->
        columns.find { it.key == key }?.let { GradeAverage.shortLabel(it) }
            ?: GradeAverage.shortLabelForKey(key)
    } ?: stringResource(R.string.grades_type_all)

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
    ) {
        if (grades.isNotEmpty()) item {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                FilterChip(
                    selected = isAll,
                    onClick = { onSelectColumn(null) },
                    label = { Text(stringResource(R.string.grades_type_all)) },
                )
                }
                items(columns, key = { it.key }) { col ->
                    FilterChip(
                        selected = selectedColumnKey == col.key,
                        onClick = { onSelectColumn(col.key) },
                        label = { Text(GradeAverage.shortLabel(col)) },
                    )
                }
            }
        }

        if (grades.isNotEmpty()) item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                if (isAll) {
                    Column(Modifier.padding(20.dp)) {
                        Text(
                            stringResource(R.string.grades_averages_title) +
                                " · " + stringResource(R.string.grades_averages_weighted_note),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f),
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(12.dp))
                        if (columnAverages.isEmpty()) {
                            Text(
                                stringResource(R.string.grades_no_average),
                                style = MaterialTheme.typography.displaySmall,
                                fontWeight = FontWeight.Bold,
                            )
                        } else {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(20.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                columnAverages.forEach { (col, avg) ->
                                    Column {
                                        Text(
                                            avg,
                                            style = MaterialTheme.typography.headlineSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        )
                                        Text(
                                            GradeAverage.shortLabel(col),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f),
                                        )
                                    }
                                }
                            }
                        }
                        if (gradeDistribution.isNotEmpty()) {
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 14.dp),
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.12f),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    stringResource(R.string.grades_distribution),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f),
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    stringResource(
                                        R.string.grades_subjects_total,
                                        gradeDistribution.sumOf { it.second },
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.62f),
                                )
                            }
                            FlowRow(
                                modifier = Modifier.padding(top = 9.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                gradeDistribution.forEach { (grade, count) ->
                                    GradeDistributionPill(grade = grade, count = count)
                                }
                            }
                        }
                    }
                } else {
                    Column(Modifier.padding(20.dp)) {
                        Text(
                            stringResource(R.string.grades_average_label, typeLabel),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f),
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            singleAvg ?: stringResource(R.string.grades_no_average),
                            style = MaterialTheme.typography.displaySmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }
        }

        if (visible.isEmpty() && grades.isNotEmpty()) {
            item {
                Text(
                    stringResource(R.string.grades_empty),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 24.dp),
                    textAlign = TextAlign.Center,
                )
            }
        } else if (grades.isNotEmpty() && isAll) {
            item { GradeSectionLabel(stringResource(R.string.grades_subjects)) }
            itemsIndexed(
                visible,
                key = { index, g ->
                    listOf(g.teamId.orEmpty(), g.team, g.subject, "all", index.toString())
                        .joinToString("|")
                },
            ) { _, g ->
                GradeAllSubjectRow(
                    row = g,
                    columns = columns,
                    noteCount = GradeAverage.notesForHold(notes, g.team).size,
                    onClick = { onOpenDetail(g) },
                )
            }
        } else if (grades.isNotEmpty()) {
            val colKey = selectedColumnKey!!
            item { GradeSectionLabel(stringResource(R.string.grades_subjects)) }
            itemsIndexed(
                visible,
                key = { index, g ->
                    listOf(g.teamId.orEmpty(), g.team, g.subject, colKey, index.toString())
                        .joinToString("|")
                },
            ) { _, g ->
                GradeSingleTypeRow(
                    row = g,
                    columnKey = colKey,
                    noteCount = GradeAverage.notesForHold(notes, g.team).size,
                    onClick = { onOpenDetail(g) },
                )
            }
        }

        if (notes.isNotEmpty() && isAll) {
            item { SectionHeader(stringResource(R.string.grades_notes)) }
            items(
                notes,
                key = { "${it.hold}|${it.gradeType}|${it.insertedAt}|${it.grade}" },
            ) { note ->
                GradeNoteRow(note)
                AppListDivider()
            }
        }

        diplomaTypes.forEachIndexed { diplomaIndex, diploma ->
                if (diploma.average.isNotBlank()) {
                    item(key = "diploma-average-$diplomaIndex") {
                        DiplomaAverageCard(
                            average = diplomaAverageDisplay(diploma.average),
                            diplomaName = diploma.name,
                        )
                    }
                }
                if (diploma.lines.isNotEmpty()) {
                    item(key = "diploma-header-$diplomaIndex") {
                        GradeSectionLabel(
                            if (diploma.name.isBlank()) {
                                stringResource(R.string.grades_diploma_lines)
                            } else {
                                stringResource(R.string.grades_diploma_lines_named, diploma.name)
                            },
                        )
                    }
                }
                if (diploma.lines.isNotEmpty()) {
                    item(key = "diploma-lines-$diplomaIndex") {
                        DiplomaLinesCard(diploma.lines)
                    }
                }
        }

        if (alerts.isNotEmpty()) {
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Row(
                        Modifier.padding(16.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            Icons.Default.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(20.dp),
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(
                                stringResource(R.string.grades_information),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            alerts.forEach { alert ->
                                Text(
                                    alert,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (protocolLines.isNotEmpty()) {
            item { SectionHeader(stringResource(R.string.grades_protocol_lines)) }
            itemsIndexed(
                protocolLines,
                key = { index, line ->
                    "protocol-${line.term}-${line.subject}-${line.type}-$index"
                },
            ) { _, line ->
                AppListRow(
                    trailing = {
                        Text(
                            gradeOrDash(line.grade),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = gradeSpectrumColor(line.grade),
                        )
                    },
                ) {
                    AppListPrimary(line.subject, emphasized = true)
                    AppListSecondary(
                        listOf(line.term, line.type, line.evaluationForm, line.team)
                            .filter { it.isNotBlank() }
                            .joinToString(" · "),
                    )
                }
                AppListDivider()
            }
        }

        if (grades.isEmpty() && diplomaTypes.isEmpty() && protocolLines.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.grades_empty),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 24.dp),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

internal fun gradeOrDash(value: String): String = value.trim()
    .takeUnless { it.isEmpty() || it == "-" || it == "–" || it == "—" }
    ?: "–"

internal fun diplomaAverageDisplay(value: String): String =
    Regex("-?\\d+(?:[,.]\\d+)?")
        .findAll(value)
        .lastOrNull()
        ?.value
        ?: gradeOrDash(value)

@Composable
internal fun DiplomaAverageCard(
    average: String,
    diplomaName: String,
) {
    val resultLabel = if (diplomaName.isBlank()) {
        stringResource(R.string.grades_exam_result)
    } else {
        "${stringResource(R.string.grades_exam_result)} · $diplomaName"
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.primary.copy(alpha = 0.3f),
        ),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(48.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.School,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    average,
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    resultLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(R.string.grades_based_on_current),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
        }
    }
}

@Composable
internal fun DiplomaLinesCard(lines: List<DiplomaLine>) {
    val showExam = lines.any { gradeOrDash(it.examGrade) != "–" }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.grades_subject_header),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    stringResource(R.string.grades_type_year),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(68.dp),
                )
                if (showExam) {
                    Text(
                        stringResource(R.string.grades_type_exam),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(68.dp),
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            lines.forEachIndexed { index, line ->
                DiplomaLineRow(line = line, showExam = showExam)
                if (index < lines.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 16.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
                    )
                }
            }
        }
    }
}

@Composable
internal fun DiplomaLineRow(
    line: DiplomaLine,
    showExam: Boolean,
) {
    Row(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            line.subject,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp),
        )
        CompactGradeColumn(
            grade = line.yearGrade,
            weight = line.yearWeight,
            ects = line.yearEcts,
        )
        if (showExam) {
            CompactGradeColumn(
                grade = line.examGrade,
                weight = line.examWeight,
                ects = line.examEcts,
            )
        }
    }
}

@Composable
internal fun CompactGradeColumn(
    grade: String,
    weight: String,
    ects: String,
) {
    Column(
        modifier = Modifier.width(68.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CompactGradePill(grade)
        val metadata = listOfNotNull(
            weight.trim().takeIf { it.isNotEmpty() && it != "-" }?.let { "×$it" },
            ects.trim().takeIf { it.isNotEmpty() && it != "-" },
        )
            .joinToString(" · ")
        if (metadata.isNotBlank()) {
            Text(
                metadata,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                maxLines = 1,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
    }
}

@Composable
internal fun CompactGradePill(grade: String) {
    val value = gradeOrDash(grade)
    if (value == "–") {
        Text(
            value,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
        )
        return
    }
    val gradeColor = gradeSpectrumColor(value)
    Surface(
        shape = RoundedCornerShape(7.dp),
        color = gradeColor.copy(alpha = 0.14f),
    ) {
        Text(
            value,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = gradeColor,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
        )
    }
}

@Composable
internal fun GradeDistributionPill(grade: String, count: Int) {
    val gradeColor = gradeSpectrumColor(grade)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(7.dp),
            color = gradeColor.copy(alpha = 0.16f),
        ) {
            Text(
                grade,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = gradeColor,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            )
        }
        Text(
            "×$count",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f),
        )
    }
}

internal fun formatModuleNumber(value: Double?): String = value
    ?.toString()
    ?.removeSuffix(".0")
    ?.replace('.', ',')
    ?: "–"

@Composable
internal fun GradesDetailContent(
    detail: GradeSubjectDetail,
    listState: androidx.compose.foundation.lazy.LazyListState,
    modifier: Modifier = Modifier,
) {
    val columns = detail.columns
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
    ) {
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
                Text(
                    GradeAverage.displaySubject(detail.row.subject),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                if (detail.row.team.isNotBlank()) {
                    Text(
                        detail.row.team,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                thickness = 0.5.dp,
            )
        }

        val orderedKeys = if (columns.isNotEmpty()) {
            columns.map { it.key }
        } else {
            detail.row.grades.keys.toList()
        }
        items(orderedKeys) { key ->
            val cell = detail.row.cell(key) ?: return@items
            val label = columns.find { it.key == key }?.let { GradeAverage.shortLabel(it) }
                ?: GradeAverage.shortLabelForKey(key)
            AppListRow(
                trailing = {
                    Text(
                        cell.value,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = gradeSpectrumColor(cell.value),
                    )
                },
            ) {
                AppListPrimary(label, emphasized = true)
                val w = cell.weight
                if (w != null && w != 1.0) {
                    AppListMeta(
                        stringResource(
                            R.string.grades_weight_label,
                            w.toString().replace('.', ','),
                        ),
                    )
                }
            }
            AppListDivider()
        }

        item { SectionHeader(stringResource(R.string.grades_notes)) }
        if (detail.notes.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.grades_no_notes),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        } else {
            items(detail.notes) { note ->
                GradeNoteRow(note)
                AppListDivider()
            }
        }
    }
}

@Composable
internal fun GradeSectionLabel(label: String) {
    Text(
        label,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp),
    )
}

@Composable
internal fun GradeAllSubjectRow(
    row: GradeRow,
    columns: List<GradeColumn>,
    noteCount: Int,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                GradeAverage.displaySubject(row.subject),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (row.team.isNotBlank() || noteCount > 0) {
                Text(
                    listOfNotNull(
                        row.team.takeIf { it.isNotBlank() },
                        pluralStringResource(R.plurals.grades_notes_count, noteCount, noteCount).takeIf { noteCount > 0 },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            FlowRow(
                modifier = Modifier.padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                columns.forEach { col ->
                    row.cell(col.key)?.let { cell ->
                        GradeValueChip(
                            label = GradeAverage.shortLabel(col),
                            value = cell.value,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun GradeValueChip(label: String, value: String) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = gradeSpectrumColor(value),
            )
        }
    }
}

@Composable
internal fun GradeSingleTypeRow(
    row: GradeRow,
    columnKey: String,
    noteCount: Int,
    onClick: () -> Unit,
) {
    val cell = row.cell(columnKey)
    val gradeValue = cell?.value ?: "—"
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    GradeAverage.displaySubject(row.subject),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (row.team.isNotBlank() || noteCount > 0) {
                    Text(
                        listOfNotNull(
                            row.team.takeIf { it.isNotBlank() },
                            pluralStringResource(R.plurals.grades_notes_count, noteCount, noteCount)
                                .takeIf { noteCount > 0 },
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(52.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        gradeValue,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = gradeSpectrumColor(cell?.value),
                    )
                }
            }
        }
    }
}

@Composable
internal fun GradeNoteRow(note: GradeNoteEntry) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                note.hold,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (note.grade.isNotBlank()) {
                Text(
                    note.grade,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = gradeSpectrumColor(note.grade),
                )
            }
        }
        if (note.gradeType.isNotBlank()) {
            Text(
                note.gradeType,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (note.insertedAt.isNotBlank()) {
            Text(
                note.insertedAt,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!note.note.isNullOrBlank()) {
            Text(
                note.note,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** Discrete 7-step colors (extension-inspired). Non-scale → onSurfaceVariant. */
@Composable
internal fun gradeSpectrumColor(value: String?): Color {
    val n = value?.let { GradeAverage.gradeToNumber(it) }
        ?: return MaterialTheme.colorScheme.onSurfaceVariant
    return when (n) {
        12.0 -> Color(0xFF0B7A3B)
        10.0 -> Color(0xFF0D8A6A)
        7.0 -> Color(0xFF2563EB)
        4.0 -> Color(0xFF6366F1)
        2.0 -> Color(0xFFD97706)
        0.0 -> Color(0xFFEA580C)
        -3.0 -> Color(0xFFDC2626)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
}
