package com.hamp.vid.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.data.db.PlaylistModel
import com.hamp.vid.data.download.OfflineDownloadItem
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.ui.theme.HampVidColors
import com.hamp.vid.ui.theme.HampVidSemantic
import java.util.Locale

@Composable
internal fun LocalVideoRow(
    videoId: String,
    metadata: LocalVideoMetadata?,
    progress: Float? = null,
    lastWatchedAt: Long? = null,
    onOpen: () -> Unit,
    onRemove: (() -> Unit)?
) {
    val safeProgress = progress?.takeIf { it > 0f }?.coerceIn(0f, 1f)
    val badgeLabel = safeProgress?.let { p ->
        when {
            p >= 0.9f -> "Watched"
            p >= 0.05f -> "${(p * 100f).toInt()}%"
            else -> null
        }
    }
    val relativeWatched = remember(lastWatchedAt) {
        lastWatchedAt?.let { MediaSelection.formatRelativeWatched(it) }.orEmpty()
    }
    val subtitle = listOfNotNull(
        metadata?.channel?.takeIf { it.isNotBlank() },
        relativeWatched.takeIf { it.isNotBlank() }
    ).joinToString(" · ")

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(vertical = 10.dp)
            .testTag("library_video_row_$videoId"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .width(112.dp)
                .height(63.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surface),
            contentAlignment = Alignment.Center
        ) {
            if (!metadata?.thumbnail.isNullOrBlank()) {
                AsyncImage(
                    model = metadata.thumbnail,
                    contentDescription = metadata.title.ifBlank { "Video thumbnail" },
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Outlined.Movie,
                    contentDescription = null,
                    tint = HampVidSemantic.colors.foregroundMuted
                )
            }
            if (badgeLabel != null) {
                Surface(
                    color = HampVidColors.PlayerBadgeScrim,
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(horizontal = 5.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = badgeLabel,
                        color = HampVidColors.PlayerOverlayForeground,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }
            if (safeProgress != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(HampVidColors.PlayerOverlayForeground.copy(alpha = 0.24f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(safeProgress)
                            .height(3.dp)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = metadata?.title?.takeIf { it.isNotBlank() } ?: "Video $videoId",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle.isNotBlank()) {
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = HampVidSemantic.colors.foregroundMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (onRemove != null) {
            IconButton(
                onClick = onRemove,
                modifier = Modifier.testTag("library_remove_video_$videoId")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Cancel,
                    contentDescription = "Remove video",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
}

@Composable
internal fun OfflineStorageCard(
    storageUsedMB: Double?,
    completedCount: Int,
    resumableCount: Int,
    onResumeAll: () -> Unit,
    onClearAll: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 14.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Memory,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Local Offline Storage",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
            Text(
                text = if (storageUsedMB == null) "…" else String.format(Locale.US, "%.1f MB", storageUsedMB),
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (completedCount == 1) "1 file ready offline" else "$completedCount files ready offline",
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = HampVidSemantic.colors.foregroundMuted
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (resumableCount > 0) {
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(role = Role.Button, onClick = onResumeAll)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                            .testTag("offline_resume_all_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (resumableCount == 1) "Resume (1)" else "Resume all ($resumableCount)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button, onClick = onClearAll)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("offline_clear_all_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Clear all",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
internal fun OfflineDownloadRow(
    item: OfflineDownloadItem,
    onOpen: () -> Unit,
    onPause: () -> Unit,
    onResumeOrRetry: () -> Unit,
    onSaveToDevice: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit
) {
    val isComplete = item.status == "completed"
    val isActive = item.status in setOf(
        "downloading", "queued", "processing", "retrying", "waiting-network", "needs-source", "publishing"
    )
    val isFailed = item.status == "failed"
    val ext = item.fileName.substringAfterLast('.', "").uppercase()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = isComplete, role = Role.Button, onClick = onOpen)
            .padding(vertical = 10.dp)
            .testTag("offline_download_row_${item.fileName}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .width(104.dp)
                .height(58.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(MaterialTheme.colorScheme.surface),
            contentAlignment = Alignment.Center
        ) {
            if (item.thumbnail.isNotBlank()) {
                AsyncImage(
                    model = item.thumbnail,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Outlined.Movie,
                    contentDescription = null,
                    tint = HampVidSemantic.colors.foregroundMuted
                )
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = buildString {
                    append(item.channel.ifBlank { "YouTube" })
                    item.fileSizeFormatted?.let { append(" · $it") }
                    if (ext.isNotBlank()) append(" · $ext")
                },
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = HampVidSemantic.colors.foregroundMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (isActive) {
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { item.progress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.outlineVariant
                )
            }
            val statusLabel = when (item.status) {
                "processing" -> "Preparing offline file…"
                "paused" -> "Paused"
                "retrying" -> "Waiting to retry…"
                "waiting-network" -> "Waiting for network…"
                "needs-source" -> "Media link needs refresh"
                "failed" -> "Download failed"
                "completed" -> "Ready offline"
                else -> "Downloading ${Math.round(item.progress * 100)}%"
            }
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = item.error?.takeIf { !isComplete && it.isNotBlank() } ?: statusLabel,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = when {
                    isComplete -> HampVidSemantic.colors.successAlt
                    isFailed -> MaterialTheme.colorScheme.primary
                    else -> HampVidSemantic.colors.foregroundMuted
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            if (isActive && item.status != "processing" && item.status != "needs-source" && item.status != "publishing") {
                IconButton(
                    onClick = onPause,
                    modifier = Modifier.testTag("download_pause_${item.id}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Pause,
                        contentDescription = "Pause download",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (item.status in setOf("paused", "needs-source", "failed", "waiting-network")) {
                IconButton(
                    onClick = onResumeOrRetry,
                    modifier = Modifier.testTag("download_resume_${item.id}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = if (isFailed) "Retry download" else "Resume download",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            if (isComplete && item.uri != null) {
                IconButton(
                    onClick = onSaveToDevice,
                    modifier = Modifier.testTag("download_save_${item.id}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.SaveAlt,
                        contentDescription = "Save to device",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onExport,
                    modifier = Modifier.testTag("download_export_${item.id}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Share,
                        contentDescription = "Export downloaded file",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.testTag("download_delete_${item.id}")
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = "Delete offline download",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
}

@Composable
internal fun PlaylistListRow(
    playlist: PlaylistModel,
    onClick: () -> Unit
) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(vertical = 12.dp)
                .testTag("library_playlist_${playlist.id}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (playlist.isSyncedWithYouTube) Icons.Filled.CloudDone else Icons.Filled.Lock,
                    contentDescription = if (playlist.isSyncedWithYouTube) "Synced with YouTube" else "Local playlist",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = playlist.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val badgeText = if (playlist.isSyncedWithYouTube) {
                    "Synced with YouTube"
                } else {
                    "Private to this device"
                }
                val countLabel = if (playlist.videoIds.size == 1) "1 video" else "${playlist.videoIds.size} videos"
                Text(
                    text = "$countLabel · $badgeText",
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = HampVidSemantic.colors.foregroundMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = HampVidSemantic.colors.foregroundMuted
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
    }
}

@Composable
internal fun LibraryEmptyState(
    icon: ImageVector,
    title: String,
    detail: String
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 68.dp, start = 28.dp, end = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = HampVidSemantic.colors.foregroundMuted,
            modifier = Modifier.size(44.dp)
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}
