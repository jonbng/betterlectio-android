package dk.betterlectio.android.ui.screens.questionnaires

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.betterlectio.android.R
import dk.betterlectio.android.core.i18n.asString
import dk.betterlectio.android.core.i18n.lenientStringResource
import dk.betterlectio.android.feature.questionnaires.Questionnaire
import dk.betterlectio.android.feature.questionnaires.QuestionnaireSection
import dk.betterlectio.android.ui.components.AppListDivider
import dk.betterlectio.android.ui.components.AppListPrimary
import dk.betterlectio.android.ui.components.AppListRow
import dk.betterlectio.android.ui.components.AppListSecondary
import dk.betterlectio.android.ui.components.EmptyBox
import dk.betterlectio.android.ui.components.ErrorBox
import dk.betterlectio.android.ui.components.LoadingBox
import dk.betterlectio.android.ui.components.SectionHeader

/**
 * Spørgeskemaer: list from Lectio's overview; tapping opens Lectio's own form in a WebView.
 * Rendered inside the More tab's scaffold.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuestionnairesContent(
    modifier: Modifier = Modifier,
    viewModel: QuestionnairesViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val overviewTitle = stringResource(R.string.more_questionnaires)

    Box(modifier.fillMaxSize()) {
        when {
            state.loading && state.list == null -> LoadingBox()
            state.error != null && state.list == null -> ErrorBox(
                error = state.error,
                onRetry = { viewModel.load() },
            )
            else -> PullToRefreshBox(
                isRefreshing = state.refreshing,
                onRefresh = { viewModel.load(silent = true) },
                modifier = Modifier.fillMaxSize(),
            ) {
                val list = state.list
                if (list == null || list.isEmpty) {
                    EmptyBox(
                        text = stringResource(R.string.questionnaires_empty),
                        description = stringResource(R.string.questionnaires_empty_hint),
                        icon = Icons.AutoMirrored.Outlined.Assignment,
                        actionLabel = stringResource(R.string.questionnaires_open_lectio_page),
                        onAction = { viewModel.openOverview(overviewTitle) },
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 24.dp),
                    ) {
                        item(key = "hint") {
                            Text(
                                stringResource(R.string.questionnaires_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                        item(key = "open-header") {
                            SectionHeader(stringResource(R.string.questionnaires_section_open))
                        }
                        if (list.open.isEmpty()) {
                            item(key = "open-empty") {
                                AppListRow {
                                    AppListSecondary(stringResource(R.string.questionnaires_none_open))
                                }
                            }
                        }
                        items(list.open, key = { "open-${it.url}" }) { item ->
                            QuestionnaireRow(item, onClick = { viewModel.open(item) })
                            AppListDivider()
                        }
                        if (list.results.isNotEmpty()) {
                            item(key = "results-header") {
                                SectionHeader(stringResource(R.string.questionnaires_section_results))
                            }
                            items(list.results, key = { "results-${it.url}" }) { item ->
                                QuestionnaireRow(item, onClick = { viewModel.open(item) })
                                AppListDivider()
                            }
                        }
                        item(key = "lectio-page") {
                            TextButton(
                                onClick = { viewModel.openOverview(overviewTitle) },
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.OpenInNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp).padding(end = 4.dp),
                                )
                                Text(stringResource(R.string.questionnaires_open_lectio_page))
                            }
                        }
                    }
                }
            }
        }

        if (state.opening) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }

        state.notice?.let { notice ->
            Snackbar(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(12.dp),
                action = {
                    TextButton(onClick = viewModel::dismissNotice) {
                        Text(stringResource(R.string.action_close))
                    }
                },
            ) {
                Text(notice.asString())
            }
        }
    }

    state.form?.let { target ->
        LectioFormWebViewDialog(
            target = target,
            onClose = { sessionLost -> viewModel.closeForm(sessionLost) },
        )
    }
}

@Composable
private fun QuestionnaireRow(item: Questionnaire, onClick: () -> Unit) {
    AppListRow(
        onClick = onClick,
        leading = {
            Icon(
                if (item.section == QuestionnaireSection.RESULTS) Icons.Outlined.BarChart else Icons.AutoMirrored.Outlined.Assignment,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        trailing = {
            Icon(
                Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    ) {
        AppListPrimary(item.title, emphasized = item.section == QuestionnaireSection.OPEN, maxLines = 2)
        val details = buildList {
            when (item.section) {
                QuestionnaireSection.OPEN -> {
                    item.deadlineText?.let { add(lenientStringResource(R.string.questionnaires_deadline, it)) }
                    if (item.answered == true) add(stringResource(R.string.questionnaires_answered))
                    if (item.anonymous == true) add(stringResource(R.string.questionnaires_anonymous))
                }
                QuestionnaireSection.RESULTS -> {
                    item.expiresText?.let { add(lenientStringResource(R.string.questionnaires_results_until, it)) }
                }
            }
        }
        item.owner?.let { AppListSecondary(it) }
        if (details.isNotEmpty()) AppListSecondary(details.joinToString(" · "), maxLines = 2)
    }
}
