package com.hamp.vid.ui.library

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.QueuePlayNext
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.hamp.vid.data.db.HistoryEntity
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.data.db.PlaylistModel
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.ui.theme.HampVidColors
import com.hamp.vid.ui.theme.HampVidSemantic

@Composable
internal fun LibraryDateHeader(
    label: String,
    summary: String? = null,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground
        )
        if (!summary.isNullOrBlank()) {
            Text(
                text = summary,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = HampVidSemantic.colors.foregroundMuted,
                maxLines = 1
            )
        }
    }
}

@Composable
internal fun HistoryHorizontalStrip(
    items: List<HistoryEntity>,
    catalog: Map<String, LocalVideoMetadata>,
    onViewAll: () -> Unit,
    onOpenVideo: (HistoryEntity, LocalVideoMetadata?) -> Unit,
    knownShortIds: Set<String> = emptySet(),
    modifier: Modifier = Modifier
) {
    if (items.isEmpty()) return
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .testTag("library_history_strip")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable(role = Role.Button, onClick = onViewAll)
                .padding(vertical = 4.dp)
                .testTag("library_history_strip_header"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "History",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "View all",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "Open full history",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        LazyRow(
            contentPadding = PaddingValues(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(items.take(12), key = { "strip_${it.videoId}" }) { entry ->
                val meta = catalog[entry.videoId]
                val title = meta?.title?.takeIf { it.isNotBlank() } ?: entry.title.ifBlank { "Video ${entry.videoId}" }
                val channel = meta?.channel?.takeIf { it.isNotBlank() } ?: entry.channel
                val thumb = meta?.thumbnail?.takeIf { it.isNotBlank() } ?: entry.thumbnail
                val progress = entry.progress.takeIf { it > 0f }?.coerceIn(0f, 1f)
                val entryIsShort = com.hamp.vid.data.ShortsSupport.isShortEntry(
                    videoId = entry.videoId,
                    title = title,
                    knownShortIds = knownShortIds
                )
                Column(
                    modifier = Modifier
                        .width(146.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button) { onOpenVideo(entry, meta) }
                        .testTag("library_history_strip_item_${entry.videoId}")
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (entryIsShort) MaterialTheme.colorScheme.surfaceVariant
                                else MaterialTheme.colorScheme.surface
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (thumb.isNotBlank()) {
                            AsyncImage(
                                model = thumb,
                                contentDescription = title,
                                contentScale = if (entryIsShort) ContentScale.Fit else ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.Movie,
                                contentDescription = null,
                                tint = HampVidSemantic.colors.foregroundMuted
                            )
                        }
                        if (entryIsShort) {
                            ShortBadgePill(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(4.dp)
                            )
                        }
                        if (progress != null) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .height(3.dp)
                                    .background(HampVidColors.PlayerOverlayForeground.copy(alpha = 0.25f))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(progress)
                                        .height(3.dp)
                                        .background(MaterialTheme.colorScheme.primary)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(5.dp))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (channel.isNotBlank()) {
                        Text(
                            text = channel,
                            style = MaterialTheme.typography.labelSmall,
                            color = HampVidSemantic.colors.foregroundMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun LocalVideoRow(
    videoId: String,
    metadata: LocalVideoMetadata?,
    progress: Float? = null,
    lastWatchedAt: Long? = null,
    isShort: Boolean = false,
    onOpen: () -> Unit,
    onRemove: (() -> Unit)?,
    onMoreClick: (() -> Unit)? = null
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
                .background(
                    if (isShort) MaterialTheme.colorScheme.surfaceVariant
                    else MaterialTheme.colorScheme.surface
                ),
            contentAlignment = Alignment.Center
        ) {
            if (!metadata?.thumbnail.isNullOrBlank()) {
                AsyncImage(
                    model = metadata.thumbnail,
                    contentDescription = metadata.title.ifBlank { "Video thumbnail" },
                    contentScale = if (isShort) ContentScale.Fit else ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Outlined.Movie,
                    contentDescription = null,
                    tint = HampVidSemantic.colors.foregroundMuted
                )
            }
            if (isShort) {
                ShortBadgePill(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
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
        if (onMoreClick != null) {
            IconButton(
                onClick = onMoreClick,
                modifier = Modifier.testTag("library_more_video_$videoId")
            ) {
                val displayTitle = metadata?.title?.takeIf { it.isNotBlank() } ?: "Video $videoId"
                Icon(
                    imageVector = Icons.Filled.MoreVert,
                    contentDescription = "More options for $displayTitle",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        } else if (onRemove != null) {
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
internal fun PlaylistListRow(
    playlist: PlaylistModel,
    coverThumbnail: String? = null,
    onClick: () -> Unit
) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(vertical = 10.dp)
                .testTag("library_playlist_${playlist.id}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Stacked 16:9 cover with offset backing cards and corner badges
            Box(
                modifier = Modifier
                    .width(108.dp)
                    .height(68.dp),
                contentAlignment = Alignment.BottomCenter
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .width(86.dp)
                        .height(48.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .offset(y = 3.dp)
                        .width(96.dp)
                        .height(54.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(7.dp))
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(60.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    if (!coverThumbnail.isNullOrBlank()) {
                        AsyncImage(
                            model = coverThumbnail,
                            contentDescription = playlist.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = if (playlist.isSyncedWithYouTube) Icons.Filled.CloudDone else Icons.Filled.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    // Bottom-start sync/local indicator pill
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(4.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(HampVidColors.PlayerBadgeScrim)
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Icon(
                            imageVector = if (playlist.isSyncedWithYouTube) Icons.Filled.CloudDone else Icons.Filled.Lock,
                            contentDescription = null,
                            tint = HampVidColors.PlayerOverlayForeground,
                            modifier = Modifier.size(11.dp)
                        )
                    }
                    // Bottom-end item count corner badge
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(4.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(HampVidColors.PlayerBadgeScrim)
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.PlaylistPlay,
                            contentDescription = null,
                            tint = HampVidColors.PlayerOverlayForeground,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = "${playlist.videoIds.size}",
                            color = HampVidColors.PlayerOverlayForeground,
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HistoryItemOptionsSheet(
    videoId: String,
    title: String,
    channel: String,
    thumbnail: String,
    isSaved: Boolean,
    isInHistory: Boolean = true,
    onDismiss: () -> Unit,
    onPlayNow: () -> Unit,
    onAddToQueue: (() -> Unit)? = null,
    onPlayNext: (() -> Unit)? = null,
    onDownload: (() -> Unit)? = null,
    onToggleSave: () -> Unit,
    onSaveToPlaylist: () -> Unit,
    onRemoveFromHistory: () -> Unit
) {
    val context = LocalContext.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
                .testTag("history_options_sheet")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 6.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(84.dp)
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    if (thumbnail.isNotBlank()) {
                        AsyncImage(
                            model = thumbnail,
                            contentDescription = title,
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
                        text = title.ifBlank { "Video $videoId" },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (channel.isNotBlank()) {
                        Text(
                            text = channel,
                            style = MaterialTheme.typography.labelMedium,
                            color = HampVidSemantic.colors.foregroundMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("history_options_close")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Close options",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
            HistoryOptionRow(
                icon = Icons.Filled.PlayArrow,
                label = "Play video",
                testTag = "history_option_play",
                onClick = {
                    onDismiss()
                    onPlayNow()
                }
            )
            if (onAddToQueue != null) {
                HistoryOptionRow(
                    icon = Icons.AutoMirrored.Outlined.QueueMusic,
                    label = "Add to queue",
                    testTag = "history_option_add_to_queue",
                    onClick = {
                        onDismiss()
                        onAddToQueue()
                    }
                )
            }
            if (onPlayNext != null) {
                HistoryOptionRow(
                    icon = Icons.Outlined.QueuePlayNext,
                    label = "Play next in queue",
                    testTag = "history_option_play_next",
                    onClick = {
                        onDismiss()
                        onPlayNext()
                    }
                )
            }
            if (onDownload != null) {
                HistoryOptionRow(
                    icon = Icons.Outlined.Download,
                    label = "Download",
                    testTag = "history_option_download",
                    onClick = {
                        onDismiss()
                        onDownload()
                    }
                )
            }
            HistoryOptionRow(
                icon = if (isSaved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                label = if (isSaved) "Remove from Watch later" else "Save to Watch later",
                testTag = "history_option_save",
                onClick = {
                    onDismiss()
                    onToggleSave()
                }
            )
            HistoryOptionRow(
                icon = Icons.AutoMirrored.Outlined.PlaylistAdd,
                label = "Save to playlist",
                testTag = "history_option_playlist",
                onClick = {
                    onDismiss()
                    onSaveToPlaylist()
                }
            )
            HistoryOptionRow(
                icon = Icons.Outlined.Share,
                label = "Share",
                testTag = "history_option_share",
                onClick = {
                    onDismiss()
                    val shareUrl = "https://www.youtube.com/watch?v=$videoId"
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, title)
                        putExtra(Intent.EXTRA_TEXT, "$title\n$shareUrl")
                    }
                    runCatching {
                        context.startActivity(Intent.createChooser(shareIntent, "Share video"))
                    }.onFailure {
                        android.widget.Toast.makeText(
                            context,
                            "No app available to share",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            )
            if (isInHistory) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                HistoryOptionRow(
                    icon = Icons.Outlined.DeleteOutline,
                    label = "Remove from watch history",
                    isDestructive = true,
                    testTag = "history_option_remove",
                    onClick = {
                        onDismiss()
                        onRemoveFromHistory()
                    }
                )
            }
        }
    }
}

@Composable
private fun HistoryOptionRow(
    icon: ImageVector,
    label: String,
    testTag: String,
    isDestructive: Boolean = false,
    onClick: () -> Unit
) {
    val tint = if (isDestructive) HampVidSemantic.colors.destructive else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = tint
        )
    }
}

@Composable
internal fun LibraryEmptyState(
    icon: ImageVector,
    title: String,
    detail: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    actionTestTag: String? = null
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
        if (actionLabel != null && onAction != null) {
            TextButton(
                onClick = onAction,
                modifier = if (actionTestTag != null) Modifier.testTag(actionTestTag) else Modifier
            ) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
internal fun ShortBadgePill(modifier: Modifier = Modifier) {
    Surface(
        color = HampVidColors.PlayerBadgeScrim,
        shape = RoundedCornerShape(4.dp),
        modifier = modifier.testTag("library_short_badge")
    ) {
        Text(
            text = "SHORT",
            color = HampVidColors.PlayerOverlayForeground,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
        )
    }
}

@Composable
internal fun SavedShortsCoverCard(
    count: Int,
    coverThumbnail: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val countLabel = if (count == 1) "1 Short" else "$count Shorts"
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(12.dp)
            .testTag("saved_shorts_cover_card"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier
                .width(64.dp)
                .height(92.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surface),
            contentAlignment = Alignment.Center
        ) {
            if (!coverThumbnail.isNullOrBlank()) {
                AsyncImage(
                    model = coverThumbnail,
                    contentDescription = "Saved Shorts cover",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
            }
            ShortBadgePill(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(4.dp)
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "Saved Shorts",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "$countLabel · Tap to watch in vertical player",
                style = MaterialTheme.typography.bodySmall,
                color = HampVidSemantic.colors.foregroundMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = "Open Saved Shorts",
            tint = MaterialTheme.colorScheme.primary
        )
    }
}

