package dk.betterlectio.android.ui.screens.more

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import dk.betterlectio.android.R
import dk.betterlectio.android.ui.components.AppListDivider
import dk.betterlectio.android.ui.components.AppListPrimary
import dk.betterlectio.android.ui.components.AppListRow
import dk.betterlectio.android.ui.components.AppListSecondary
import dk.betterlectio.android.ui.components.ErrorBox
import dk.betterlectio.android.ui.components.LoadingBox

@Composable
internal fun TermContent(
    state: MoreUiState,
    viewModel: MoreViewModel,
    listState: LazyListState,
    padding: PaddingValues,
) {
    if (state.terms.isEmpty()) {
        if (state.error != null && !state.loading) {
            ErrorBox(state.error, onRetry = viewModel::retry, modifier = Modifier.padding(padding))
        } else {
            LoadingBox(Modifier.padding(padding))
        }
        return
    }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(padding),
    ) {
        items(state.terms, key = { it.id }) { t ->
            val switching = state.switchingTermId == t.id
            val canSwitch = state.termsSwitchable && !t.selected && state.switchingTermId == null
            AppListRow(
                onClick = if (canSwitch) {
                    { viewModel.selectTerm(t) }
                } else {
                    null
                },
                trailing = {
                    when {
                        switching -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        t.selected -> Icon(
                            Icons.Default.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
            ) {
                AppListPrimary(t.name, emphasized = t.selected)
                when {
                    switching -> AppListSecondary(stringResource(R.string.term_switching))
                    t.selected -> AppListSecondary(stringResource(R.string.term_selected))
                }
            }
            AppListDivider()
        }
        if (!state.termsSwitchable) {
            item {
                Text(
                    stringResource(
                        if (state.terms.size <= 1) R.string.term_single_hint else R.string.term_locked_hint,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                )
            }
        }
    }
}
