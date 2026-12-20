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
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dk.betterlectio.android.R
import dk.betterlectio.android.core.i18n.asString
import dk.betterlectio.android.core.i18n.toUiText
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.Stale
import dk.betterlectio.android.feature.forside.NeedsYouRanking
import dk.betterlectio.android.ui.components.StaleBanner
import dk.betterlectio.android.ui.components.StaleWritesHint
import androidx.compose.runtime.LaunchedEffect
import dk.betterlectio.android.feature.absence.AbsenceChartSeries
import dk.betterlectio.android.feature.absence.AbsenceForecast
import dk.betterlectio.android.feature.absence.AbsenceOverview
import dk.betterlectio.android.feature.absence.AbsenceOverviewState
import dk.betterlectio.android.feature.absence.AbsencePresentation
import dk.betterlectio.android.feature.absence.AbsenceRegistration
import dk.betterlectio.android.feature.absence.AbsenceSummary
import dk.betterlectio.android.feature.settings.SettingsStore
import dk.betterlectio.android.ui.components.AbsenceBarChart
import dk.betterlectio.android.ui.components.AbsenceRing
import dk.betterlectio.android.ui.components.AppListDivider
import dk.betterlectio.android.ui.components.AppListMeta
import dk.betterlectio.android.ui.components.AppListPrimary
import dk.betterlectio.android.ui.components.AppListRow
import dk.betterlectio.android.ui.components.AppListSecondary
import dk.betterlectio.android.ui.components.EmptyBox
import dk.betterlectio.android.ui.components.ErrorBox
import dk.betterlectio.android.ui.components.LoadingBox
import dk.betterlectio.android.ui.components.SectionHeader
import dk.betterlectio.android.ui.components.limitBandColor
import kotlin.math.floor
import kotlinx.coroutines.launch

// region Absence (Oversigt | Registreringer + edit sheet)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AbsenceScreenContent(
    loading: Boolean,
    overview: AbsenceOverview?,
    error: AppError?,
    limitPercent: Double,
    editor: AbsenceCauseEditor?,
    /** Fravær is a saved copy (Lectio unreachable): banner on top, editing off. */
    stale: Stale? = null,
    /** Switch to this tab once (from 'Brug for dig'), then report it via [onTabRequestHandled]. */
    tabRequest: AbsenceTabRequest? = null,
    onTabRequestHandled: (AbsenceTabRequest) -> Unit = {},
    displaySubject: (String) -> String,
    onRetry: () -> Unit,
    onSetLimit: (Double) -> Unit,
    onEdit: (AbsenceRegistration) -> Unit,
    onRetryEditor: () -> Unit,
    onCloseEditor: () -> Unit,
    onSaveCause: (causeValue: String, note: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (overview == null) {
        // A failed load shows why and "Prøv igen" — never 0 % rings.
        if (error != null && !loading) ErrorBox(error, onRetry = onRetry, modifier = modifier)
        else LoadingBox(modifier)
        return
    }

    var tab by remember { mutableIntStateOf(tabRequest?.tab ?: 0) }
    LaunchedEffect(tabRequest) {
        tabRequest?.let {
            tab = it.tab
            onTabRequestHandled(it)
        }
    }

    Column(modifier.fillMaxSize()) {
        stale?.let { StaleBanner(stale = it, refreshing = loading, onRetry = onRetry) }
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
                    val missingCount = overview.missingReasons.size
                    if (missingCount > 0) {
                        Text("${stringResource(R.string.absence_tab_registrations)} ($missingCount)")
                    } else {
                        Text(stringResource(R.string.absence_tab_registrations))
                    }
                },
            )
        }
        when (tab) {
            0 -> AbsenceOverviewTab(
                overview = overview,
                limitPercent = limitPercent,
                displaySubject = displaySubject,
                onSetLimit = onSetLimit,
                modifier = Modifier.fillMaxSize(),
            )
            else -> AbsenceRegistrationsTab(
                overview = overview,
                displaySubject = displaySubject,
                // Editing needs Lectio: off while showing a saved copy.
                onEdit = if (stale == null) onEdit else null,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    if (editor != null) {
        EditAbsenceSheet(
            editor = editor,
            displaySubject = displaySubject,
            onRetry = onRetryEditor,
            onClose = onCloseEditor,
            onSave = onSaveCause,
        )
    }
}

/** The Fravær tab to open for a 'Brug for dig' target: Registreringer (1) for missing causes. */
internal fun initialAbsenceTab(target: NeedsYouRanking.Target?): Int = when (target) {
    NeedsYouRanking.Target.Absence -> ABSENCE_TAB_REGISTRATIONS
    else -> ABSENCE_TAB_OVERVIEW
}

internal const val ABSENCE_TAB_OVERVIEW = 0
internal const val ABSENCE_TAB_REGISTRATIONS = 1

/** Whole numbers without decimals ("10"), otherwise one decimal in the device locale ("7,5"). */
internal fun formatLimit(value: Double): String =
    if (value == floor(value)) value.toLong().toString() else "%.1f".format(value)

private fun formatAmount(value: Double): String =
    "%.1f".format(value).trimEnd('0').trimEnd(',', '.')

/** Plural quantity for a possibly fractional amount: only exactly 1 is singular. */
private fun pluralQuantity(value: Double): Int = if (value == 1.0) 1 else 2

@Composable
internal fun AbsenceOverviewTab(
    overview: AbsenceOverview,
    limitPercent: Double,
    displaySubject: (String) -> String,
    onSetLimit: (Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    // A page we could not read is an error, never "0 %".
    if (AbsencePresentation.overviewState(overview) == AbsenceOverviewState.PARSE_MISS) {
        EmptyBox(
            text = stringResource(R.string.absence_parse_miss_title),
            description = stringResource(R.string.absence_parse_miss_hint),
            icon = Icons.Outlined.ErrorOutline,
            modifier = modifier,
        )
        return
    }
    val dual = AbsenceSummary.dual(overview)
    val bars = AbsenceChartSeries.fromTeams(overview.teams).map { bar ->
        bar.copy(label = displaySubject(bar.label))
    }
    val teams = overview.teams
    val regs = overview.registrations
    var editLimit by remember { mutableStateOf(false) }

    // Use Lectio's own total row. Re-aggregating subject percentages can diverge
    // because the metrics have different denominators and may include Ej hold.
    val totals = overview.totals
    val regularAssessed = totals.regular.assessedPercent ?: dual.regularFraction
    val writtenAssessed = totals.written.assessedPercent ?: dual.writtenFraction
    val status = AbsenceForecast.limitStatus(
        assessed = totals.regular.assessedAmount?.let { AbsenceForecast.Fraction(it.current, it.total) },
        year = totals.regular.yearAmount?.let { AbsenceForecast.Fraction(it.current, it.total) },
        limitPct = limitPercent,
    )

    fun percentLabel(value: Double?): String? = value?.let { "%.1f%%".format(it * 100) }

    LazyColumn(modifier = modifier) {
        item {
            SectionHeader(stringResource(R.string.absence_overview))
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                AbsenceLimitRingColumn(
                    fraction = regularAssessed,
                    limitPercent = limitPercent,
                    label = stringResource(R.string.absence_regular),
                )
                AbsenceLimitRingColumn(
                    fraction = writtenAssessed,
                    limitPercent = limitPercent,
                    label = stringResource(R.string.absence_written),
                )
            }
            status?.let { AbsenceLimitSentence(it) }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                AssistChip(
                    onClick = { editLimit = true },
                    label = { Text(stringResource(R.string.absence_limit_chip, formatLimit(limitPercent))) },
                    leadingIcon = {
                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                )
            }
        }

        if (bars.isNotEmpty()) {
            item {
                SectionHeader(stringResource(R.string.absence_chart_modules))
                AbsenceBarChart(bars = bars)
            }
        }

        item {
            val regularAmount = totals.regular.assessedAmount?.current
            val writtenAmount = totals.written.assessedAmount?.current
            val regularRows = listOfNotNull(
                percentLabel(totals.regular.yearPercent)?.let { stringResource(R.string.absence_stat_year) to it },
                percentLabel(totals.regular.periodPercent)?.let { stringResource(R.string.absence_period) to it },
                percentLabel(regularAssessed)?.let { stringResource(R.string.absence_stat_current) to it },
                regularAmount?.let {
                    stringResource(R.string.absence_stat_amount) to pluralStringResource(
                        R.plurals.absence_unit_modules,
                        pluralQuantity(it),
                        formatAmount(it),
                    )
                },
            )
            val writtenRows = listOfNotNull(
                percentLabel(totals.written.yearPercent)?.let { stringResource(R.string.absence_stat_year) to it },
                percentLabel(totals.written.periodPercent)?.let { stringResource(R.string.absence_period) to it },
                percentLabel(writtenAssessed)?.let { stringResource(R.string.absence_stat_current) to it },
                writtenAmount?.let {
                    stringResource(R.string.absence_stat_amount) to pluralStringResource(
                        R.plurals.absence_unit_hours,
                        pluralQuantity(it),
                        formatAmount(it),
                    )
                },
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AbsenceStatCard(
                    header = stringResource(R.string.absence_regular),
                    rows = regularRows,
                    modifier = Modifier.weight(1f),
                )
                AbsenceStatCard(
                    header = stringResource(R.string.absence_written),
                    rows = writtenRows,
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
                            AbsencePresentation.percentLabel(row.regularCurrentPercent),
                            AbsencePresentation.percentLabel(row.regularFinalPercent),
                        ),
                    )
                    val writtenShare = row.assignmentFinalDisplayPercent
                    if (writtenShare != null && writtenShare > 0) {
                        AppListMeta(
                            stringResource(
                                R.string.absence_assignments_pct,
                                AbsencePresentation.percentLabel(writtenShare),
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

    if (editLimit) {
        AbsenceLimitDialog(
            current = limitPercent,
            onSave = {
                onSetLimit(it)
                editLimit = false
            },
            onDismiss = { editLimit = false },
        )
    }
}

@Composable
private fun AbsenceLimitRingColumn(fraction: Double?, limitPercent: Double, label: String) {
    val percentText = fraction?.let { "%.1f %%".format(it * 100) } ?: AbsencePresentation.MISSING
    val description = stringResource(
        R.string.absence_limit_ring_cd,
        "$label $percentText",
        stringResource(R.string.absence_limit_value, formatLimit(limitPercent)),
    )
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = description },
    ) {
        AbsenceRing(
            fraction = fraction,
            size = 80.dp,
            useSummaryBands = true,
            oneDecimal = true,
            limitPercent = limitPercent,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AbsenceLimitSentence(status: AbsenceForecast.LimitStatus) {
    val text = when (status) {
        is AbsenceForecast.LimitStatus.Room ->
            pluralStringResource(R.plurals.absence_limit_room, status.modules, status.modules)
        AbsenceForecast.LimitStatus.JustUnder -> stringResource(R.string.absence_limit_just_under)
        is AbsenceForecast.LimitStatus.Over -> pluralStringResource(
            R.plurals.absence_limit_over,
            status.modulesWithoutAbsence,
            status.modulesWithoutAbsence,
        )
        AbsenceForecast.LimitStatus.OverForTheYear -> stringResource(R.string.absence_limit_over_year)
    }
    val color = when (status) {
        is AbsenceForecast.LimitStatus.Room -> MaterialTheme.colorScheme.onSurface
        AbsenceForecast.LimitStatus.JustUnder -> limitBandColor(0.9)
        else -> limitBandColor(1.0)
    }
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        fontWeight = FontWeight.Medium,
        color = color,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 4.dp),
    )
}

@Composable
private fun AbsenceLimitDialog(
    current: Double,
    onSave: (Double) -> Unit,
    onDismiss: () -> Unit,
) {
    var value by remember { mutableFloatStateOf(current.toFloat().coerceIn(LIMIT_SLIDER_MIN, LIMIT_SLIDER_MAX)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.absence_limit_edit_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(R.string.absence_limit_value, formatLimit(value.toDouble())),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )
                Slider(
                    value = value,
                    onValueChange = { value = (Math.round(it * 2) / 2f) },
                    valueRange = LIMIT_SLIDER_MIN..LIMIT_SLIDER_MAX,
                    steps = ((LIMIT_SLIDER_MAX - LIMIT_SLIDER_MIN) * 2).toInt() - 1,
                )
                Text(
                    stringResource(R.string.absence_limit_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (value != SettingsStore.DEFAULT_ABSENCE_LIMIT.toFloat()) {
                    TextButton(onClick = { value = SettingsStore.DEFAULT_ABSENCE_LIMIT.toFloat() }) {
                        Text(stringResource(R.string.absence_limit_reset))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(value.toDouble()) }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

private const val LIMIT_SLIDER_MIN = 1f
private const val LIMIT_SLIDER_MAX = 25f

@Composable
internal fun AbsenceSaveProblemDialog(problem: AbsenceSaveProblem, onDismiss: () -> Unit) {
    val (title, body) = when (problem) {
        is AbsenceSaveProblem.Failed ->
            stringResource(R.string.absence_save_failed_title) to problem.message.asString()
        AbsenceSaveProblem.OutcomeUnknown ->
            stringResource(R.string.absence_save_unknown_title) to stringResource(R.string.absence_save_unknown_body)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
    )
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
    /** Null while editing is off (a saved copy): rows are read-only with a hint. */
    onEdit: ((AbsenceRegistration) -> Unit)?,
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
        if (onEdit == null) {
            item(key = "writes-off") {
                StaleWritesHint(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
        }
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
                    onClick = onEdit?.let { edit -> { edit(reg) } },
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
                    onClick = onEdit?.let { edit -> { edit(reg) } },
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
    /** Null = read-only (no edit icon). */
    onClick: (() -> Unit)?,
) {
    val hold = reg.team.ifBlank { reg.activityTitle }
    val subjectName = displaySubject(hold)
    val fraction = reg.percent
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
        trailing = if (onClick == null) null else {
            {
                Icon(
                    Icons.Default.Edit,
                    contentDescription = stringResource(R.string.absence_edit_title),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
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

/** The option the sheet starts on: Lectio's selection, else the cause shown in the list. */
internal fun initialCauseValue(editor: AbsenceCauseEditor): String? {
    val form = editor.form ?: return null
    form.selectedValue?.let { return it }
    val cause = editor.registration.cause.trim()
    if (cause.isEmpty() || editor.registration.missingCause) return null
    return form.options.firstOrNull { it.label.equals(cause, ignoreCase = true) }?.value
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditAbsenceSheet(
    editor: AbsenceCauseEditor,
    displaySubject: (String) -> String,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    onSave: (causeValue: String, note: String) -> Unit,
) {
    val reg = editor.registration
    val form = editor.form
    val initialValue = remember(reg.id, form) { initialCauseValue(editor) }
    val initialNote = remember(reg.id, form) { form?.note ?: reg.note }
    var selectedValue by remember(reg.id, form) { mutableStateOf(initialValue) }
    var note by remember(reg.id, form) { mutableStateOf(initialNote) }
    var showDiscard by remember { mutableStateOf(false) }

    val dirty = form != null && (selectedValue != initialValue || note.trim() != initialNote.trim())
    val canSave = form != null && selectedValue != null && !editor.saving && (dirty || reg.missingCause)
    val dirtyState = rememberUpdatedState(dirty)
    val savingState = rememberUpdatedState(editor.saving)

    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target ->
            if (target == SheetValue.Hidden && (dirtyState.value || savingState.value)) {
                // Swipe, scrim tap or back with unsaved changes: ask first. Never while saving.
                if (dirtyState.value && !savingState.value) showDiscard = true
                false
            } else {
                true
            }
        },
    )

    ModalBottomSheet(
        onDismissRequest = {
            when {
                editor.saving -> Unit
                dirty -> showDiscard = true
                else -> onClose()
            }
        },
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
            when {
                editor.loading -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(vertical = 12.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(
                        stringResource(R.string.absence_causes_loading),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                form == null -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(R.string.absence_causes_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    editor.error?.let {
                        Text(
                            it.toUiText().asString(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
                }
                else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    form.options.forEach { option ->
                        val selected = option.value == selectedValue
                        val accent = causeColor(option.label)
                        Surface(
                            onClick = { selectedValue = option.value },
                            enabled = !editor.saving,
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) {
                                accent.copy(alpha = 0.18f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            border = if (selected) BorderStroke(1.5.dp, accent) else null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics { this.selected = selected },
                        ) {
                            Text(
                                option.label,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) accent else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                enabled = form != null && !editor.saving,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.absence_edit_note)) },
                placeholder = { Text(stringResource(R.string.absence_edit_note_hint)) },
                minLines = 2,
                maxLines = 4,
            )

            Button(
                onClick = {
                    val value = selectedValue ?: return@Button
                    onSave(value, note.trim())
                },
                enabled = canSave,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
            ) {
                if (editor.saving) {
                    CircularProgressIndicator(
                        Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                } else {
                    Text(stringResource(R.string.absence_edit_save))
                }
            }
        }
    }

    if (showDiscard) {
        AlertDialog(
            onDismissRequest = { showDiscard = false },
            title = { Text(stringResource(R.string.absence_discard_title)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDiscard = false
                        onClose()
                    },
                ) {
                    Text(stringResource(R.string.absence_discard_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showDiscard = false
                        scope.launch { if (!sheetState.isVisible) sheetState.show() }
                    },
                ) {
                    Text(stringResource(R.string.absence_discard_keep))
                }
            },
        )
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
