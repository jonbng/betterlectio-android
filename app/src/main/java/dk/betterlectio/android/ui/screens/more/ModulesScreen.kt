package dk.betterlectio.android.ui.screens.more

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dk.betterlectio.android.R
import dk.betterlectio.android.core.i18n.lenientStringResource
import dk.betterlectio.android.ui.components.AppListDivider
import dk.betterlectio.android.ui.components.AppListPrimary
import dk.betterlectio.android.ui.components.AppListRow
import dk.betterlectio.android.ui.components.AppListSecondary
import dk.betterlectio.android.ui.components.EmptyBox
import dk.betterlectio.android.ui.components.ErrorBox
import dk.betterlectio.android.ui.components.LoadingBox

@Composable
internal fun ModuleStatsContent(
    state: MoreUiState,
    listState: LazyListState,
    padding: PaddingValues,
    onRetry: () -> Unit,
) {
    if (state.moduleStats.isEmpty()) {
        when {
            state.loading -> LoadingBox(Modifier.padding(padding))
            state.error != null -> ErrorBox(state.error, onRetry = onRetry, modifier = Modifier.padding(padding))
            else -> EmptyBox(
                text = stringResource(R.string.module_stats_empty),
                description = stringResource(R.string.module_stats_empty_hint),
                icon = Icons.Default.BarChart,
                modifier = Modifier.padding(padding),
            )
        }
        return
    }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(padding),
    ) {
        itemsIndexed(
            state.moduleStats,
            key = { index, s -> "module-${s.team}#$index" },
        ) { _, s ->
            AppListRow {
                AppListPrimary(s.team, emphasized = true)
                AppListSecondary(
                    lenientStringResource(
                        R.string.module_stats_line,
                        formatModuleNumber(s.total),
                        formatModuleNumber(s.norm),
                        s.deviation.ifBlank { "–" },
                    ),
                )
                AppListSecondary(
                    lenientStringResource(
                        R.string.module_stats_teaching_line,
                        formatModuleNumber(s.teachingHeld),
                        formatModuleNumber(s.teachingPlanned),
                    ),
                )
                if (s.otherHeld != null || s.otherPlanned != null) {
                    AppListSecondary(
                        lenientStringResource(
                            R.string.module_stats_other_line,
                            formatModuleNumber(s.otherHeld),
                            formatModuleNumber(s.otherPlanned),
                        ),
                    )
                }
            }
            AppListDivider()
        }
    }
}
