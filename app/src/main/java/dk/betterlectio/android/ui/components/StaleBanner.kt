package dk.betterlectio.android.ui.components

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dk.betterlectio.android.R
import dk.betterlectio.android.core.result.Stale
import dk.betterlectio.android.core.result.StaleReason
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * When a saved copy was made, in words: "i dag kl. 14.05", "i går kl. 14.05", "12. dec. kl. 14.05".
 * Pure (no Android), so the rules are unit-tested.
 */
object StaleTimeFormat {
    sealed interface Label {
        /** No timestamp (0 or in the future beyond clock skew). */
        data object Unknown : Label
        data class Today(val time: String) : Label
        data class Yesterday(val time: String) : Label
        data class OnDate(val date: String, val time: String) : Label
    }

    /** Clock skew we still read as "now". */
    private const val SKEW_MS = 5 * 60_000L

    fun label(cachedAtMs: Long, nowMs: Long, zone: ZoneId, locale: Locale): Label {
        if (cachedAtMs <= 0L || cachedAtMs - nowMs > SKEW_MS) return Label.Unknown
        val at = Instant.ofEpochMilli(cachedAtMs).atZone(zone)
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val time = clock(at.hour, at.minute, locale)
        return when (ChronoUnit.DAYS.between(at.toLocalDate(), today)) {
            0L, -1L -> Label.Today(time) // -1: a few minutes of skew across midnight
            1L -> Label.Yesterday(time)
            else -> Label.OnDate(date(at.toLocalDate(), today, locale), time)
        }
    }

    /** Danish writes 14.05, English 14:05. */
    fun clock(hour: Int, minute: Int, locale: Locale): String =
        if (locale.language == "da") "%02d.%02d".format(hour, minute) else "%02d:%02d".format(hour, minute)

    private fun date(date: LocalDate, today: LocalDate, locale: Locale): String {
        val danish = locale.language == "da"
        val pattern = when {
            date.year == today.year -> if (danish) "d. MMM" else "d MMM"
            else -> if (danish) "d. MMM yyyy" else "d MMM yyyy"
        }
        return date.format(DateTimeFormatter.ofPattern(pattern, locale))
    }

    /**
     * The whole banner line from its string templates, e.g. "Gemt kopi fra i går kl. 14.05 · Du er offline".
     */
    fun line(label: Label, reason: StaleReason, t: Templates): String {
        val whenText = when (label) {
            Label.Unknown -> null
            is Label.Today -> t.today.format(label.time)
            is Label.Yesterday -> t.yesterday.format(label.time)
            is Label.OnDate -> t.onDate.format(label.date, label.time)
        }
        val saved = whenText?.let { t.savedFrom.format(it) } ?: t.savedUnknown
        val why = when (reason) {
            StaleReason.OFFLINE -> t.offline
            StaleReason.UNAVAILABLE -> t.unavailable
        }
        return "$saved · $why"
    }

    /** String templates (from resources in the app, literals in tests). */
    data class Templates(
        val savedFrom: String,
        val savedUnknown: String,
        val today: String,
        val yesterday: String,
        val onDate: String,
        val offline: String,
        val unavailable: String,
    )
}

/**
 * "Gemt kopi fra i går kl. 14.05 · Du er offline" with "Prøv igen", shown above data that is an
 * older saved copy because Lectio could not be reached. While [refreshing] the button turns into
 * a spinner. For an offline copy it also refreshes once by itself when the connection is back.
 */
@Composable
fun StaleBanner(
    stale: Stale,
    refreshing: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val locale = LocalConfiguration.current.locales[0]
    val templates = StaleTimeFormat.Templates(
        savedFrom = stringResource(R.string.stale_saved_from),
        savedUnknown = stringResource(R.string.stale_saved_unknown),
        today = stringResource(R.string.stale_today),
        yesterday = stringResource(R.string.stale_yesterday),
        onDate = stringResource(R.string.stale_on_date),
        offline = stringResource(R.string.stale_offline),
        unavailable = stringResource(R.string.stale_unavailable),
    )
    val text = remember(stale, locale, templates) {
        StaleTimeFormat.line(
            StaleTimeFormat.label(stale.cachedAtMs, System.currentTimeMillis(), ZoneId.systemDefault(), locale),
            stale.reason,
            templates,
        )
    }
    if (stale.reason == StaleReason.OFFLINE) RefreshWhenBackOnline(stale, onRetry)

    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = if (stale.reason == StaleReason.OFFLINE) Icons.Outlined.CloudOff else Icons.Outlined.History,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            if (refreshing) {
                CircularProgressIndicator(
                    strokeWidth = 2.dp,
                    modifier = Modifier
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                        .size(20.dp),
                )
            } else {
                TextButton(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
            }
        }
    }
}

/** Under a write action that is off while the data is a saved copy. */
@Composable
fun StaleWritesHint(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.stale_writes_disabled),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

/**
 * Calls [onOnline] once when the device gets a working connection back. Only reacts after it has
 * seen the device without one (at the start or later), so a copy that is stale for another
 * reason never loops into retries. Uses ACCESS_NETWORK_STATE, which the app already holds.
 */
@Composable
private fun RefreshWhenBackOnline(key: Any, onOnline: () -> Unit) {
    val context = LocalContext.current
    val currentOnOnline by rememberUpdatedState(onOnline)
    DisposableEffect(key) {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return@DisposableEffect onDispose { }
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        var sawOffline = !hasInternet(cm, cm.activeNetwork)
        var fired = false
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) {
                main.post { sawOffline = true }
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val usable = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                if (!usable) return
                main.post {
                    if (sawOffline && !fired) {
                        fired = true
                        currentOnOnline()
                    }
                }
            }
        }
        val registered = try {
            cm.registerDefaultNetworkCallback(callback)
            true
        } catch (e: RuntimeException) {
            // Too many callbacks / no permission on an odd ROM: the button still works.
            false
        }
        onDispose {
            main.removeCallbacksAndMessages(null)
            if (registered) {
                try {
                    cm.unregisterNetworkCallback(callback)
                } catch (_: RuntimeException) {
                }
            }
        }
    }
}

private fun hasInternet(cm: ConnectivityManager, network: Network?): Boolean {
    network ?: return false
    val caps = cm.getNetworkCapabilities(network) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}
