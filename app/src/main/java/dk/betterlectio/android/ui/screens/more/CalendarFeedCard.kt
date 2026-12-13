package dk.betterlectio.android.ui.screens.more

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.betterlectio.android.R
import dk.betterlectio.android.core.lectio.session.SessionController
import dk.betterlectio.android.feature.calendarfeed.CalendarFeedException
import dk.betterlectio.android.feature.calendarfeed.CalendarFeedLinks
import dk.betterlectio.android.feature.calendarfeed.CalendarFeedStateStore
import dk.betterlectio.android.feature.calendarfeed.CalendarFeedStatus
import dk.betterlectio.android.feature.calendarfeed.CalendarFeedTokenStore
import dk.betterlectio.android.feature.calendarfeed.CalendarFeedWeekSync
import dk.betterlectio.android.feature.calendarfeed.SupabaseCalendarFeedService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.inject.Inject

enum class CalendarFeedLoad { IDLE, LOADING, READY, UNAVAILABLE, NO_CONNECTION, ERROR }

enum class CalendarFeedConfirm { REGENERATE, DISABLE }

data class CalendarFeedUiState(
    val load: CalendarFeedLoad = CalendarFeedLoad.IDLE,
    val status: CalendarFeedStatus = CalendarFeedStatus(),
    val links: CalendarFeedLinks? = null,
    val busy: Boolean = false,
    val confirm: CalendarFeedConfirm? = null,
    @StringRes val message: Int? = null,
)

@HiltViewModel
class CalendarFeedViewModel @Inject constructor(
    private val session: SessionController,
    private val service: SupabaseCalendarFeedService,
    private val tokenStore: CalendarFeedTokenStore,
    private val stateStore: CalendarFeedStateStore,
    private val weekSync: CalendarFeedWeekSync,
) : ViewModel() {
    private val _state = MutableStateFlow(CalendarFeedUiState())
    val state: StateFlow<CalendarFeedUiState> = _state.asStateFlow()

    val available: Boolean get() = session.currentStudent?.isDemo == false

    fun loadIfNeeded() {
        if (_state.value.load == CalendarFeedLoad.IDLE) load()
    }

    fun load() {
        val student = session.currentStudent ?: return
        _state.update { it.copy(load = CalendarFeedLoad.LOADING) }
        viewModelScope.launch {
            try {
                val status = service.status(student)
                stateStore.update(student) {
                    it.copy(enabled = status.enabled, statusCheckedAtMs = System.currentTimeMillis())
                }
                val links = if (status.enabled) {
                    tokenStore.load(student.gymId, student.studentId)
                        ?.takeIf { CalendarFeedTokenStore.isCurrent(it, CalendarFeedStatus.parseTimestamp(status.rotatedAt)) }
                        ?.let { CalendarFeedLinks.build(service.supabaseUrl, it.token) }
                } else {
                    tokenStore.delete(student.gymId, student.studentId)
                    null
                }
                _state.update { it.copy(load = CalendarFeedLoad.READY, status = status, links = links) }
            } catch (e: CalendarFeedException) {
                val load = when (e.reason) {
                    CalendarFeedException.Reason.UNAVAILABLE -> CalendarFeedLoad.UNAVAILABLE
                    CalendarFeedException.Reason.NOT_AUTHENTICATED,
                    CalendarFeedException.Reason.NOT_CONFIGURED -> CalendarFeedLoad.NO_CONNECTION
                    else -> CalendarFeedLoad.ERROR
                }
                _state.update { it.copy(load = load) }
            }
        }
    }

    fun createLink(rotating: Boolean) {
        val student = session.currentStudent ?: return
        _state.update { it.copy(busy = true, confirm = null) }
        viewModelScope.launch {
            try {
                val token = service.createOrRotate(student)
                tokenStore.save(student.gymId, student.studentId, token)
                stateStore.update(student) {
                    // lastSyncAt reset: fill the coming weeks right away.
                    it.copy(enabled = true, statusCheckedAtMs = System.currentTimeMillis(), lastSyncAtMs = 0L)
                }
                weekSync.maybeSyncAhead()
                _state.update {
                    it.copy(
                        busy = false,
                        status = it.status.copy(
                            enabled = true,
                            includeHomework = it.status.includeHomework ?: true,
                            rotatedAt = null,
                            lastFetchedAt = null,
                        ),
                        links = CalendarFeedLinks.build(service.supabaseUrl, token),
                        message = if (rotating) R.string.calendar_feed_regenerated else null,
                    )
                }
            } catch (e: CalendarFeedException) {
                _state.update { it.copy(busy = false, message = R.string.calendar_feed_error) }
            }
        }
    }

    fun disable() {
        val student = session.currentStudent ?: return
        _state.update { it.copy(busy = true, confirm = null) }
        viewModelScope.launch {
            try {
                service.revoke(student)
                tokenStore.delete(student.gymId, student.studentId)
                stateStore.update(student) {
                    it.copy(enabled = false, statusCheckedAtMs = System.currentTimeMillis())
                }
                _state.update {
                    it.copy(
                        busy = false,
                        status = CalendarFeedStatus(enabled = false),
                        links = null,
                        message = R.string.calendar_feed_disabled,
                    )
                }
            } catch (e: CalendarFeedException) {
                _state.update { it.copy(busy = false, message = R.string.calendar_feed_error) }
            }
        }
    }

    fun setIncludeHomework(include: Boolean) {
        val student = session.currentStudent ?: return
        val previous = _state.value.status.includeHomework ?: true
        if (include == previous) return
        _state.update { it.copy(status = it.status.copy(includeHomework = include)) }
        viewModelScope.launch {
            try {
                if (!service.setIncludeHomework(student, include)) load() // turned off on another device
            } catch (e: CalendarFeedException) {
                _state.update {
                    it.copy(status = it.status.copy(includeHomework = previous), message = R.string.calendar_feed_error)
                }
            }
        }
    }

    fun ask(confirm: CalendarFeedConfirm?) = _state.update { it.copy(confirm = confirm) }

    fun showMessage(@StringRes message: Int) = _state.update { it.copy(message = message) }

    fun consumeMessage() = _state.update { it.copy(message = null) }
}

/** Opens the link in an app that handles webcal:// (calendar apps); share sheet if none does. */
internal fun openWebcal(context: Context, links: CalendarFeedLinks, chooserTitle: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(links.webcal)))
    } catch (_: ActivityNotFoundException) {
        shareLink(context, links, chooserTitle)
    }
}

internal fun shareLink(context: Context, links: CalendarFeedLinks, chooserTitle: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, links.https)
    }
    context.startActivity(Intent.createChooser(send, chooserTitle))
}

private fun formatTimestamp(value: String?): String? =
    CalendarFeedStatus.parseTimestamp(value)?.let {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
            .withZone(ZoneId.systemDefault())
            .format(it)
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CalendarFeedCard(viewModel: CalendarFeedViewModel = hiltViewModel()) {
    if (!viewModel.available) return
    val context = LocalContext.current
    val state by viewModel.state.collectAsState()
    LaunchedEffect(Unit) { viewModel.loadIfNeeded() }

    val chooserTitle = stringResource(R.string.calendar_feed_share)
    val bodyStyle = MaterialTheme.typography.bodyMedium
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when (state.load) {
            CalendarFeedLoad.IDLE, CalendarFeedLoad.LOADING -> {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            }
            CalendarFeedLoad.UNAVAILABLE -> {
                Text(stringResource(R.string.calendar_feed_unavailable), style = bodyStyle, color = muted)
            }
            CalendarFeedLoad.NO_CONNECTION, CalendarFeedLoad.ERROR -> {
                Text(
                    stringResource(
                        if (state.load == CalendarFeedLoad.NO_CONNECTION) R.string.calendar_feed_no_connection
                        else R.string.calendar_feed_error,
                    ),
                    style = bodyStyle,
                    color = muted,
                )
                TextButton(onClick = viewModel::load) { Text(stringResource(R.string.calendar_feed_retry)) }
            }
            CalendarFeedLoad.READY -> if (!state.status.enabled) {
                Text(stringResource(R.string.calendar_feed_intro), style = bodyStyle, color = muted)
                Text(stringResource(R.string.calendar_feed_privacy), style = bodyStyle, color = muted)
                Button(onClick = { viewModel.createLink(rotating = false) }, enabled = !state.busy) {
                    if (state.busy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.DateRange, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Text(
                        stringResource(if (state.busy) R.string.calendar_feed_enabling else R.string.calendar_feed_enable),
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            } else {
                val links = state.links
                if (links != null) {
                    Text(stringResource(R.string.calendar_feed_link_label), style = MaterialTheme.typography.titleSmall)
                    SelectionContainer {
                        Text(
                            links.https,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = muted,
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(onClick = {
                            try {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(links.google)))
                            } catch (_: ActivityNotFoundException) {
                                shareLink(context, links, chooserTitle)
                            }
                        }) { Text(stringResource(R.string.calendar_feed_add_google)) }
                        OutlinedButton(onClick = { openWebcal(context, links, chooserTitle) }) {
                            Text(stringResource(R.string.calendar_feed_add_app))
                        }
                        FilledTonalButton(onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("BetterLectio", links.https))
                            viewModel.showMessage(R.string.calendar_feed_copied)
                        }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(stringResource(R.string.calendar_feed_copy), modifier = Modifier.padding(start = 6.dp))
                        }
                        FilledTonalButton(onClick = { shareLink(context, links, chooserTitle) }) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(stringResource(R.string.calendar_feed_share), modifier = Modifier.padding(start = 6.dp))
                        }
                    }
                    Text(stringResource(R.string.calendar_feed_google_hint), style = MaterialTheme.typography.bodySmall, color = muted)
                } else {
                    Text(stringResource(R.string.calendar_feed_hidden_link), style = bodyStyle, color = muted)
                }

                ListItem(
                    headlineContent = { Text(stringResource(R.string.calendar_feed_include_homework)) },
                    supportingContent = { Text(stringResource(R.string.calendar_feed_include_homework_hint)) },
                    trailingContent = {
                        Switch(
                            checked = state.status.includeHomework ?: true,
                            onCheckedChange = viewModel::setIncludeHomework,
                        )
                    },
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
                )

                val lastFetched = formatTimestamp(state.status.lastFetchedAt)
                val lastSynced = formatTimestamp(state.status.lastSyncedAt)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val small = MaterialTheme.typography.bodySmall
                    Text(
                        if (lastFetched != null) stringResource(R.string.calendar_feed_last_fetched, lastFetched)
                        else stringResource(R.string.calendar_feed_never_fetched),
                        style = small,
                        color = muted,
                    )
                    if (lastSynced != null) {
                        Text(stringResource(R.string.calendar_feed_last_synced, lastSynced), style = small, color = muted)
                    }
                    Text(stringResource(R.string.calendar_feed_sync_note), style = small, color = muted)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { viewModel.ask(CalendarFeedConfirm.REGENERATE) }, enabled = !state.busy) {
                        Text(stringResource(R.string.calendar_feed_regenerate))
                    }
                    TextButton(onClick = { viewModel.ask(CalendarFeedConfirm.DISABLE) }, enabled = !state.busy) {
                        Text(stringResource(R.string.calendar_feed_disable), color = MaterialTheme.colorScheme.error)
                    }
                    if (state.busy) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                }
            }
        }

        state.message?.let { message ->
            Text(stringResource(message), style = bodyStyle, color = MaterialTheme.colorScheme.primary)
            LaunchedEffect(message) {
                kotlinx.coroutines.delay(4_000)
                viewModel.consumeMessage()
            }
        }
    }

    state.confirm?.let { confirm ->
        AlertDialog(
            onDismissRequest = { viewModel.ask(null) },
            title = { Text(stringResource(R.string.calendar_feed_title)) },
            text = {
                Text(
                    stringResource(
                        if (confirm == CalendarFeedConfirm.DISABLE) R.string.calendar_feed_disable_confirm
                        else R.string.calendar_feed_regenerate_confirm,
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (confirm == CalendarFeedConfirm.DISABLE) viewModel.disable() else viewModel.createLink(rotating = true)
                }) { Text(stringResource(R.string.calendar_feed_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.ask(null) }) { Text(stringResource(R.string.calendar_feed_cancel)) }
            },
        )
    }
}
