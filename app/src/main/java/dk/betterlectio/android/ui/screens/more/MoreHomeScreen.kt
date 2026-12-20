package dk.betterlectio.android.ui.screens.more

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.DoorFront
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Grade
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material.icons.outlined.Feedback
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dk.betterlectio.android.R
import dk.betterlectio.android.feature.directory.DirectoryEntityKind
import dk.betterlectio.android.feature.referral.referralUnlockProgress
import dk.betterlectio.android.ui.components.PersonAvatar
import dk.betterlectio.android.ui.components.SectionHeader
import dk.betterlectio.android.ui.screens.notifications.rememberUnreadNotificationCount

@Composable
internal fun MoreRoot(
    padding: PaddingValues,
    listState: androidx.compose.foundation.lazy.LazyListState,
    studentName: String,
    classLabel: String?,
    photoUrl: String?,
    referralConversions: Int?,
    onNavigate: (MoreDestination) -> Unit,
    onOpenCatalogKind: (DirectoryEntityKind) -> Unit,
    onOpenExtensionInvite: () -> Unit,
    onEditProfilePicture: () -> Unit,
    onOpenFeedback: () -> Unit,
    onLogout: () -> Unit,
) {
    val unreadNotifications = rememberUnreadNotificationCount()
    val unlock = referralUnlockProgress(referralConversions ?: 0)
    val referralSubtitle = when {
        referralConversions == null -> null
        unlock.unlocked -> stringResource(R.string.referral_subtitle_unlocked)
        else -> stringResource(
            R.string.referral_subtitle_progress,
            unlock.current,
            unlock.target,
        )
    }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(padding),
    ) {
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { onNavigate(MoreDestination.STUDIEKORT) },
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 0.dp,
            ) {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PersonAvatar(
                        name = studentName,
                        size = 64.dp,
                        knownUrl = photoUrl,
                    )
                    Spacer(Modifier.size(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            studentName,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        classLabel?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            stringResource(R.string.more_open_studiekort),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    IconButton(onClick = onEditProfilePicture) {
                        Icon(
                            Icons.Default.Edit,
                            contentDescription = stringResource(R.string.profile_picture_edit),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
        item(key = "notifications") {
            MoreLink(
                icon = Icons.Default.Notifications,
                title = stringResource(R.string.notif_centre_title),
                badgeCount = unreadNotifications,
                onClick = { onNavigate(MoreDestination.NOTIF_HISTORY) },
            )
        }
        item { SectionHeader(stringResource(R.string.more_section_school)) }
        item {
            MoreLink(
                icon = Icons.Default.Grade,
                title = stringResource(R.string.more_grades),
                onClick = { onNavigate(MoreDestination.GRADES) },
            )
        }
        item {
            MoreLink(
                icon = Icons.Default.Warning,
                title = stringResource(R.string.more_absence),
                onClick = { onNavigate(MoreDestination.ABSENCE) },
            )
        }
        // Study plan is temporarily hidden from the menu; implementation kept under MoreDestination.PLANS.
        item {
            MoreLink(
                icon = Icons.AutoMirrored.Outlined.Assignment,
                title = stringResource(R.string.more_questionnaires),
                onClick = { onNavigate(MoreDestination.QUESTIONNAIRES) },
            )
        }
        item {
            MoreLink(
                icon = Icons.Default.Folder,
                title = stringResource(R.string.more_documents),
                onClick = { onNavigate(MoreDestination.DOCUMENTS) },
            )
        }
        item {
            MoreLink(
                icon = Icons.Default.BarChart,
                title = stringResource(R.string.more_module_stats),
                onClick = { onNavigate(MoreDestination.MODULE_STATS) },
            )
        }
        item {
            MoreLink(
                icon = Icons.Default.CalendarMonth,
                title = stringResource(R.string.more_term),
                onClick = { onNavigate(MoreDestination.TERM) },
            )
        }
        item { SectionHeader(stringResource(R.string.more_catalog)) }
        // Søg: one search over what the app already has; the grid below browses one kind.
        item {
            MoreLink(
                icon = Icons.Default.Search,
                title = stringResource(R.string.search_title),
                subtitle = stringResource(R.string.search_menu_subtitle),
                onClick = { onNavigate(MoreDestination.DIRECTORY) },
            )
        }
        item {
            CatalogGrid(onOpenCatalogKind = onOpenCatalogKind)
        }
        item { SectionHeader(stringResource(R.string.more_section_find)) }
        // Katalog is the grid above; this is the live "which rooms are free" list.
        item {
            MoreLink(
                icon = Icons.Default.DoorFront,
                title = stringResource(R.string.more_free_rooms),
                onClick = { onNavigate(MoreDestination.ROOMS) },
            )
        }
        item { SectionHeader(stringResource(R.string.more_section_app)) }
        item {
            MoreLink(
                icon = Icons.Default.PersonAdd,
                title = stringResource(R.string.more_referral),
                subtitle = referralSubtitle,
                onClick = { onNavigate(MoreDestination.REFERRAL) },
            )
        }
        item {
            MoreLink(
                icon = Icons.Default.Extension,
                title = stringResource(R.string.more_browser_extension),
                onClick = onOpenExtensionInvite,
            )
        }
        item {
            MoreLink(
                icon = Icons.Outlined.Feedback,
                title = stringResource(R.string.more_feedback),
                onClick = onOpenFeedback,
            )
        }
        item {
            MoreLink(
                icon = Icons.Default.Settings,
                title = stringResource(R.string.more_settings),
                onClick = { onNavigate(MoreDestination.SETTINGS) },
            )
        }
        item {
            MoreLink(
                icon = Icons.AutoMirrored.Filled.ExitToApp,
                title = stringResource(R.string.action_logout),
                onClick = onLogout,
            )
        }
        item { Spacer(Modifier.height(24.dp)) }
    }

}

@Composable
internal fun CatalogGrid(onOpenCatalogKind: (DirectoryEntityKind) -> Unit) {
    val tiles = listOf(
        Triple(DirectoryEntityKind.TEACHER, Icons.Default.Person, R.string.catalog_teachers),
        Triple(DirectoryEntityKind.CLASS, Icons.Default.School, R.string.catalog_classes),
        Triple(DirectoryEntityKind.HOLD, Icons.Default.Groups, R.string.catalog_holds),
        Triple(DirectoryEntityKind.ROOM, Icons.Default.MeetingRoom, R.string.catalog_rooms),
        Triple(DirectoryEntityKind.GROUP, Icons.Default.People, R.string.catalog_groups),
        Triple(DirectoryEntityKind.RESOURCE, Icons.Default.Widgets, R.string.catalog_resources),
    )
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CatalogTile(
            icon = Icons.Default.People,
            title = stringResource(R.string.catalog_students),
            onClick = { onOpenCatalogKind(DirectoryEntityKind.STUDENT) },
            modifier = Modifier.fillMaxWidth(),
            featured = true,
        )
        for (row in tiles.chunked(2)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                row.forEach { (kind, icon, labelRes) ->
                    CatalogTile(
                        icon = icon,
                        title = stringResource(labelRes),
                        onClick = { onOpenCatalogKind(kind) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
internal fun CatalogTile(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    featured: Boolean = false,
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
    ) {
        if (featured) {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp),
                )
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        } else {
            Column(
                Modifier.padding(horizontal = 14.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}


@Composable
internal fun MoreLink(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String? = null,
    badgeCount: Int = 0,
    onClick: () -> Unit,
) {
    val badgeLabel = if (badgeCount > 0) {
        pluralStringResource(R.plurals.notif_centre_unread, badgeCount, badgeCount)
    } else {
        null
    }
    ListItem(
        headlineContent = { Text(title, style = MaterialTheme.typography.bodyLarge) },
        supportingContent = subtitle?.let {
            {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        leadingContent = {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        trailingContent = badgeLabel?.let { label ->
            {
                Badge(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.semantics { contentDescription = label },
                ) {
                    Text(if (badgeCount > 99) "99+" else badgeCount.toString())
                }
            }
        },
        modifier = Modifier.clickable(onClick = onClick),
        colors = ListItemDefaults.colors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
    )
}
