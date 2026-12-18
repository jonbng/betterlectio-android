package dk.betterlectio.android.ui.screens.more

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import dk.betterlectio.android.R
import dk.betterlectio.android.ui.components.AppListDivider
import dk.betterlectio.android.ui.components.AppListPrimary
import dk.betterlectio.android.ui.components.AppListRow
import dk.betterlectio.android.ui.components.AppListSecondary

@Composable
internal fun TermContent(
    state: MoreUiState,
    viewModel: MoreViewModel,
    listState: LazyListState,
    padding: PaddingValues,
) {
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(padding),
    ) {
        items(state.terms, key = { it.id }) { t ->
            AppListRow(
                onClick = { viewModel.selectTerm(t.id) },
                trailing = {
                    if (t.selected) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
            ) {
                AppListPrimary(t.name, emphasized = t.selected)
                if (t.selected) AppListSecondary(stringResource(R.string.term_selected))
            }
            AppListDivider()
        }
    }
}
