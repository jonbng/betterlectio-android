package dk.betterlectio.android.ui.screens.more

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import dk.betterlectio.android.R
import dk.betterlectio.android.feature.referral.REFERRAL_UNLOCK_THRESHOLD
import dk.betterlectio.android.feature.referral.ReferralStats
import dk.betterlectio.android.feature.referral.referralUnlockProgress
import dk.betterlectio.android.ui.components.PersonAvatar

@Composable
internal fun ReferralScreenContent(
    padding: PaddingValues,
    listState: androidx.compose.foundation.lazy.LazyListState,
    stats: ReferralStats?,
    loading: Boolean,
    copied: Boolean,
    shareUrl: String?,
    onShare: (String) -> Unit,
    onCopy: (String) -> Unit,
    onOpenProfilePicture: () -> Unit,
) {
    var showingQrCode by remember { mutableStateOf(false) }
    val conversions = stats?.conversions ?: 0
    val clicks = stats?.totalClicks ?: 0
    val unlock = referralUnlockProgress(conversions)
    val progress = if (loading) 0f else unlock.current.toFloat() / unlock.target.toFloat()

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(padding),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Surface(
                modifier = Modifier.clickable(enabled = unlock.unlocked, onClick = onOpenProfilePicture),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        Text(
                            if (unlock.unlocked) {
                                stringResource(R.string.referral_unlock_done_title)
                            } else {
                                stringResource(R.string.referral_unlock_title)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            if (loading) "…" else "${unlock.current}/${unlock.target}",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(999.dp)),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        if (unlock.unlocked) {
                            stringResource(R.string.referral_unlock_done_body)
                        } else {
                            stringResource(R.string.referral_unlock_body, unlock.remaining)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f),
            ) {
                Row(
                    Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (unlock.unlocked) Icons.Default.Edit else Icons.Outlined.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.size(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.referral_teaser_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            stringResource(
                                R.string.referral_teaser_body,
                                REFERRAL_UNLOCK_THRESHOLD,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (unlock.unlocked) {
                        Text(
                            stringResource(R.string.profile_picture_edit),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { shareUrl?.let(onShare) },
                    enabled = shareUrl != null,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.Share, contentDescription = null)
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.referral_share_cta))
                }
                androidx.compose.material3.OutlinedButton(
                    onClick = { shareUrl?.let(onCopy) },
                    enabled = shareUrl != null,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        if (copied) Icons.Default.Check else Icons.Default.ContentCopy,
                        contentDescription = null,
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(
                        if (copied) {
                            stringResource(R.string.referral_copied)
                        } else {
                            stringResource(R.string.referral_copy_link)
                        },
                    )
                }
                androidx.compose.material3.OutlinedButton(
                    onClick = {
                        showingQrCode = true
                        com.posthog.PostHog.capture(
                            event = "referral_qr_opened",
                            properties = mapOf("platform" to "android"),
                        )
                    },
                    enabled = shareUrl != null,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.QrCode2, contentDescription = null)
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.referral_show_qr))
                }
                if (shareUrl != null) {
                    Text(
                        shareUrl.removePrefix("https://"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.size(8.dp))
                        Text(
                            stringResource(R.string.referral_count_explainer),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column {
                    Text(
                        if (loading) "…" else conversions.toString(),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        stringResource(R.string.referral_stat_invited),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column {
                    Text(
                        if (loading) "…" else clicks.toString(),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        stringResource(R.string.referral_stat_clicks),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        val recents = stats?.recentReferrals.orEmpty()
        if (recents.isNotEmpty()) {
            item {
                Text(
                    stringResource(R.string.referral_recent_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(recents, key = { it.studentId }) { r ->
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PersonAvatar(name = r.name ?: r.studentId, size = 32.dp)
                    Spacer(Modifier.size(10.dp))
                    Text(
                        r.name ?: stringResource(R.string.referral_anonymous),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }

    if (showingQrCode && shareUrl != null) {
        val qrImage = remember(shareUrl) { referralQrBitmap(shareUrl) }
        AlertDialog(
            onDismissRequest = { showingQrCode = false },
            title = { Text(stringResource(R.string.referral_qr_title)) },
            text = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        stringResource(R.string.referral_qr_body),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    qrImage?.let {
                        Image(
                            bitmap = it,
                            contentDescription = stringResource(R.string.referral_qr_title),
                            modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showingQrCode = false }) {
                    Text(stringResource(R.string.referral_qr_close))
                }
            },
        )
    }
}


internal fun referralQrBitmap(value: String, size: Int = 768): androidx.compose.ui.graphics.ImageBitmap? =
    runCatching {
        val matrix = MultiFormatWriter().encode(value, BarcodeFormat.QR_CODE, size, size)
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                pixels[y * size + x] = if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
            }
        }
        Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).asImageBitmap()
    }.getOrNull()
