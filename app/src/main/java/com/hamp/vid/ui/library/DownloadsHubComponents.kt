package com.hamp.vid.ui.library

import android.os.StatFs
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.outlined.ClearAll
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.hamp.vid.data.download.OfflineDownloadItem
import com.hamp.vid.domain.DownloadComposerLogic
import com.hamp.vid.domain.DownloadFormat
import com.hamp.vid.domain.DownloadHubFilter
import com.hamp.vid.domain.DownloadHubSort
import com.hamp.vid.domain.DownloadHubSummary
import com.hamp.vid.domain.DownloadsHubLogic
import com.hamp.vid.ui.theme.HampVidColors
import com.hamp.vid.ui.theme.HampVidSemantic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
internal fun DownloadsHubHeaderCard(
    summary: DownloadHubSummary,
    storageUsedMB: Double?,
    onResumeAll: () -> Unit,
    onPauseAll: () -> Unit,
    onClearQueue: () -> Unit,
    onClearAll: () -> Unit
) {
    val context = LocalContext.current
    var freeBytes by remember(context) { mutableStateOf<Long?>(null) }
    LaunchedEffect(context, summary.totalCount, summary.readyCount) {
        freeBytes = withContext(Dispatchers.IO) {
            runCatching { StatFs(context.filesDir.absolutePath).availableBytes }.getOrNull()
        }
    }
    val usedLabel = DownloadsHubLogic.formatStorageUsed(storageUsedMB)
    val freeLabel = DownloadComposerLogic.formatBytesHuman(freeBytes)?.let { "$it free" }
    val speedLabel = DownloadsHubLogic.formatSpeed(summary.totalSpeedBytesPerSec)
    var lastSpeedLabel by remember { mutableStateOf("") }
    if (speedLabel != null) {
        lastSpeedLabel = speedLabel
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        MaterialTheme.colorScheme.surface,
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
                    )
                )
            )
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f), RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Top row: Title + storage + live throughput pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Storage,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Column {
                    Text(
                        text = "Downloads Hub",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = listOfNotNull(usedLabel, freeLabel).joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = HampVidSemantic.colors.foregroundMuted
                    )
                }
            }

            AnimatedVisibility(visible = speedLabel != null) {
                if (lastSpeedLabel.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.testTag("downloads_live_speed_pill")
                    ) {
                        Text(
                            text = lastSpeedLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        // Segmented storage breakdown bar (Video vs Audio vs Pending)
        val totalBar = summary.totalBreakdownBytes
        if (totalBar > 0L) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (summary.videoBytes > 0L) {
                        Box(
                            modifier = Modifier
                                .weight((summary.videoBytes.toFloat() / totalBar.toFloat()).coerceAtLeast(0.03f))
                                .height(6.dp)
                                .background(MaterialTheme.colorScheme.primary)
                        )
                    }
                    if (summary.audioBytes > 0L) {
                        Box(
                            modifier = Modifier
                                .weight((summary.audioBytes.toFloat() / totalBar.toFloat()).coerceAtLeast(0.03f))
                                .height(6.dp)
                                .background(MaterialTheme.colorScheme.tertiary)
                        )
                    }
                    if (summary.pendingBytes > 0L) {
                        Box(
                            modifier = Modifier
                                .weight((summary.pendingBytes.toFloat() / totalBar.toFloat()).coerceAtLeast(0.03f))
                                .height(6.dp)
                                .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.65f))
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (summary.readyVideoCount > 0) {
                        StorageLegendDot(
                            color = MaterialTheme.colorScheme.primary,
                            label = "Video (${summary.readyVideoCount})"
                        )
                    }
                    if (summary.readyAudioCount > 0) {
                        StorageLegendDot(
                            color = MaterialTheme.colorScheme.tertiary,
                            label = "Audio (${summary.readyAudioCount})"
                        )
                    }
                    if (summary.pendingCount > 0) {
                        StorageLegendDot(
                            color = MaterialTheme.colorScheme.outline,
                            label = "Pending (${summary.pendingCount})"
                        )
                    }
                }
            }
        }

        // Batch action bar
        val hasBatchActions = summary.resumableCount > 0 ||
            summary.pausableCount > 0 ||
            summary.clearableQueueCount > 0 ||
            summary.readyCount > 0
        if (hasBatchActions) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (summary.resumableCount > 0) {
                    HubBatchChip(
                        icon = Icons.Outlined.PlayArrow,
                        label = if (summary.resumableCount == 1) "Resume (1)" else "Resume all (${summary.resumableCount})",
                        emphasized = true,
                        onClick = onResumeAll,
                        modifier = Modifier.testTag("offline_resume_all_button")
                    )
                }
                if (summary.pausableCount > 0) {
                    HubBatchChip(
                        icon = Icons.Outlined.Pause,
                        label = if (summary.pausableCount == 1) "Pause (1)" else "Pause all (${summary.pausableCount})",
                        emphasized = false,
                        onClick = onPauseAll,
                        modifier = Modifier.testTag("offline_pause_all_button")
                    )
                }
                if (summary.clearableQueueCount > 0) {
                    HubBatchChip(
                        icon = Icons.Outlined.ClearAll,
                        label = "Clear queue (${summary.clearableQueueCount})",
                        emphasized = false,
                        onClick = onClearQueue,
                        modifier = Modifier.testTag("offline_clear_queue_button")
                    )
                }
                if (summary.readyCount > 0) {
                    HubBatchChip(
                        icon = Icons.Outlined.DeleteOutline,
                        label = "Clear all",
                        emphasized = false,
                        onClick = onClearAll,
                        modifier = Modifier.testTag("offline_clear_all_button")
                    )
                }
            }
        }
    }
}

@Composable
private fun StorageLegendDot(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = HampVidSemantic.colors.foregroundMuted
        )
    }
}

@Composable
private fun HubBatchChip(
    icon: ImageVector,
    label: String,
    emphasized: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (emphasized) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
    val fg = if (emphasized) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = 1
        )
    }
}

@Composable
internal fun DownloadsSearchAndFilterBar(
    items: List<OfflineDownloadItem>,
    query: String,
    activeFilter: DownloadHubFilter,
    activeSort: DownloadHubSort,
    onQueryChange: (String) -> Unit,
    onFilterChange: (DownloadHubFilter) -> Unit,
    onSortChange: (DownloadHubSort) -> Unit
) {
    var sortMenuOpen by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = {
                    Text(
                        text = "Search downloads…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = HampVidSemantic.colors.foregroundMuted
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = null,
                        tint = HampVidSemantic.colors.foregroundMuted,
                        modifier = Modifier.size(20.dp)
                    )
                },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(
                            onClick = { onQueryChange("") },
                            modifier = Modifier.testTag("downloads_search_clear")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Clear search",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("downloads_search_input")
            )

            Box {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button) { sortMenuOpen = true }
                        .testTag("downloads_sort_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.Sort,
                            contentDescription = "Sort downloads",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = activeSort.label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                    }
                }
                DropdownMenu(
                    expanded = sortMenuOpen,
                    onDismissRequest = { sortMenuOpen = false }
                ) {
                    DownloadHubSort.entries.forEach { option ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = option.label,
                                    fontWeight = if (option == activeSort) FontWeight.Bold else FontWeight.Normal,
                                    color = if (option == activeSort) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                            },
                            onClick = {
                                sortMenuOpen = false
                                onSortChange(option)
                            },
                            modifier = Modifier.testTag("downloads_sort_${option.name.lowercase(Locale.US)}")
                        )
                    }
                }
            }
        }

        // Filter chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DownloadHubFilter.entries.forEach { filter ->
                val count = DownloadsHubLogic.filterCount(items, filter)
                if (filter != DownloadHubFilter.ALL && count == 0 && activeFilter != filter) {
                    return@forEach
                }
                val selected = filter == activeFilter
                Row(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(20.dp))
                        .background(
                            if (selected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                        )
                        .clickable(role = Role.Tab) { onFilterChange(filter) }
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                        .testTag("downloads_filter_${filter.name.lowercase(Locale.US)}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = filter.label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "$count",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = if (selected) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f) else HampVidSemantic.colors.foregroundMuted
                    )
                }
            }
        }
    }
}

@Composable
internal fun DownloadHubCard(
    item: OfflineDownloadItem,
    onOpenOffline: () -> Unit,
    onOpenSourceOnline: () -> Unit,
    onPause: () -> Unit,
    onResumeOrRetry: () -> Unit,
    onRename: () -> Unit,
    onSaveToDevice: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit
) {
    val isComplete = item.status == "completed"
    val canAccessFile = isComplete && item.uri != null
    val isPausable = DownloadsHubLogic.isPausable(item.status)
    val isResumable = DownloadsHubLogic.isResumable(item.status)
    val isPublishing = item.status == "publishing"
    val isAudio = DownloadFormat.fromKey(item.format) == DownloadFormat.AUDIO
    val tags = remember(item.format, item.resolutionHeight, item.audioBitrateKbps, item.audioLanguage, item.audioTrackKey, item.hasCaptions, item.fileName) {
        DownloadsHubLogic.formatFormatTags(item)
    }
    var menuExpanded by remember { mutableStateOf(false) }

    val cardBg = if (isComplete) {
        MaterialTheme.colorScheme.surface
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.36f)
    }
    val cardBorder = if (item.status == "failed" || item.status == "needs-source") {
        HampVidSemantic.colors.destructive.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(cardBg)
            .border(1.dp, cardBorder, RoundedCornerShape(14.dp))
            .clickable(enabled = canAccessFile, role = Role.Button, onClick = onOpenOffline)
            .padding(10.dp)
            .testTag("offline_download_row_${item.fileName}"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Thumbnail with format badge and duration / live percent overlay
            Box(
                modifier = Modifier
                    .width(96.dp)
                    .height(56.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                if (item.thumbnail.isNotBlank()) {
                    AsyncImage(
                        model = item.thumbnail,
                        contentDescription = item.effectiveTitle,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = if (isAudio) Icons.Filled.MusicNote else Icons.Outlined.Movie,
                        contentDescription = null,
                        tint = HampVidSemantic.colors.foregroundMuted
                    )
                }
                // Kind icon pill
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(HampVidColors.PlayerBadgeScrim)
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                ) {
                    Icon(
                        imageVector = if (isAudio) Icons.Filled.MusicNote else Icons.Filled.Videocam,
                        contentDescription = null,
                        tint = HampVidColors.PlayerOverlayForeground,
                        modifier = Modifier.size(11.dp)
                    )
                }
                // Bottom-end badge: duration (when complete) or progress % / spinner
                if (isComplete && !item.duration.isNullOrBlank()) {
                    Text(
                        text = item.duration,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = HampVidColors.PlayerOverlayForeground,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(4.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(HampVidColors.PlayerBadgeScrim)
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                } else if (!isComplete) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(4.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(HampVidColors.PlayerBadgeScrim)
                            .padding(horizontal = 5.dp, vertical = 2.dp)
                    ) {
                        if (item.isIndeterminateProgress && item.status in setOf("downloading", "processing", "publishing")) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(10.dp),
                                strokeWidth = 1.5.dp,
                                color = HampVidColors.PlayerOverlayForeground
                            )
                        } else {
                            Text(
                                text = "${(item.progress * 100f).toInt().coerceIn(0, 99)}%",
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.SemiBold,
                                color = HampVidColors.PlayerOverlayForeground
                            )
                        }
                    }
                }
            }

            // Title + metadata + format tags
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = item.effectiveTitle,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val subtitle = if (isComplete) {
                    listOfNotNull(
                        item.channel.takeIf { it.isNotBlank() },
                        DownloadComposerLogic.formatBytesHuman(item.sizeBytes ?: item.total.takeIf { it > 0L })
                    ).joinToString(" · ")
                } else {
                    item.channel.ifBlank { "Offline transfer" }
                }
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = HampVidSemantic.colors.foregroundMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    tags.forEach { tag ->
                        val isCaptionTag = tag == "CC"
                        Text(
                            text = tag,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isCaptionTag) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(
                                    if (isCaptionTag) MaterialTheme.colorScheme.secondaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant
                                )
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
            }

            // Trailing primary action + overflow menu (both 48.dp targets)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isResumable) {
                    IconButton(
                        onClick = onResumeOrRetry,
                        modifier = Modifier.testTag("offline_retry_${item.fileName}")
                    ) {
                        Icon(
                            imageVector = if (item.status == "paused" || item.status == "waiting-network") Icons.Outlined.PlayArrow else Icons.Outlined.Refresh,
                            contentDescription = if (item.status == "paused" || item.status == "waiting-network") "Resume download" else "Retry download",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                } else if (isPausable) {
                    IconButton(
                        onClick = onPause,
                        modifier = Modifier.testTag("offline_pause_${item.fileName}")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Pause,
                            contentDescription = "Pause download",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                } else if (isPublishing) {
                    Box(
                        modifier = Modifier.size(48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                }

                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.testTag("offline_menu_${item.fileName}")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = "More actions",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        if (canAccessFile) {
                            DropdownMenuItem(
                                text = { Text("Play offline") },
                                leadingIcon = { Icon(Icons.Filled.PlayArrow, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onOpenOffline()
                                }
                            )
                        }
                        if (isResumable && isPausable) {
                            DropdownMenuItem(
                                text = { Text("Pause transfer") },
                                leadingIcon = { Icon(Icons.Outlined.Pause, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onPause()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Rename title") },
                            leadingIcon = { Icon(Icons.Outlined.DriveFileRenameOutline, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onRename()
                            },
                            modifier = Modifier.testTag("offline_action_rename_${item.id}")
                        )
                        if (canAccessFile) {
                            DropdownMenuItem(
                                text = { Text("Save to device") },
                                leadingIcon = { Icon(Icons.Outlined.SaveAlt, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onSaveToDevice()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Share / Export") },
                                leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onExport()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Open source video") },
                            leadingIcon = { Icon(Icons.Outlined.OpenInNew, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onOpenSourceOnline()
                            }
                        )
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = if (isComplete) "Delete file" else "Cancel & remove",
                                    color = HampVidSemantic.colors.destructive
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Outlined.DeleteOutline,
                                    contentDescription = null,
                                    tint = HampVidSemantic.colors.destructive
                                )
                            },
                            enabled = !isPublishing,
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            },
                            modifier = Modifier.testTag("offline_action_delete_${item.id}")
                        )
                    }
                }
            }
        }

        // Progress bar + live stage/speed/ETA line for non-completed transfers
        if (!isComplete) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val trackColor = MaterialTheme.colorScheme.surfaceVariant
                val barColor = when (item.status) {
                    "failed", "needs-source" -> HampVidSemantic.colors.destructive
                    "paused", "waiting-network" -> MaterialTheme.colorScheme.outline
                    else -> MaterialTheme.colorScheme.primary
                }
                if (item.isIndeterminateProgress && item.status in setOf("downloading", "processing", "publishing")) {
                    LinearProgressIndicator(
                        color = barColor,
                        trackColor = trackColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { item.progress.coerceIn(0f, 1f) },
                        color = barColor,
                        trackColor = trackColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                    )
                }

                val metaLine = DownloadsHubLogic.buildTransferMetaLine(item)
                val isErrorStatus = item.status == "failed" || item.status == "needs-source"
                Text(
                    text = metaLine,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = if (isErrorStatus) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isErrorStatus) {
                        HampVidSemantic.colors.destructive
                    } else {
                        HampVidSemantic.colors.foregroundMuted
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (isErrorStatus && !item.error.isNullOrBlank()) {
                    Text(
                        text = item.error,
                        style = MaterialTheme.typography.labelSmall,
                        color = HampVidSemantic.colors.destructive.copy(alpha = 0.85f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
internal fun RenameDownloadDialog(
    item: OfflineDownloadItem,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var draft by rememberSaveable(item.id) { mutableStateOf(item.effectiveTitle) }
    val trimmed = draft.trim()
    val hasCustomTitle = !item.displayTitle.isNullOrBlank() && item.displayTitle != item.title

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("Rename download") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { if (it.length <= 180) draft = it },
                    label = { Text("Display title") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rename_download_input")
                )
                if (hasCustomTitle) {
                    TextButton(
                        onClick = { draft = item.title },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("Reset to original")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(trimmed) },
                enabled = trimmed.isNotEmpty(),
                modifier = Modifier.testTag("rename_download_confirm")
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
