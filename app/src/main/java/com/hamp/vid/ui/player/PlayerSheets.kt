package com.hamp.vid.ui.player

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.mutableFloatStateOf
import kotlin.math.abs
import kotlin.math.roundToInt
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.hamp.vid.R
import com.hamp.vid.data.db.PlaylistModel
import com.hamp.vid.data.download.OfflineDownloadItem
import com.hamp.vid.domain.ContentType
import com.hamp.vid.domain.DownloadFormat
import com.hamp.vid.domain.DownloadRequestSpec
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.domain.QualityOption
import com.hamp.vid.ui.theme.HampVidSemantic

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerModalSheets(
    state: PlayerUiState,
    playlists: List<PlaylistModel>,
    showDownloadSheet: Boolean,
    onDismissDownloadSheet: () -> Unit,
    showSpeedSheet: Boolean,
    onDismissSpeedSheet: () -> Unit,
    onSelectSpeed: (Float) -> Unit,
    showCaptionsSheet: Boolean,
    onDismissCaptionsSheet: () -> Unit,
    showAudioTracksSheet: Boolean = false,
    onDismissAudioTracksSheet: () -> Unit = {},
    onSelectAudioTrack: (String) -> Unit = {},
    showQualitySheet: Boolean,
    onDismissQualitySheet: () -> Unit,
    onSelectQualityOption: (QualityOption) -> Unit,
    showPlaylistSheet: Boolean,
    onDismissPlaylistSheet: () -> Unit,
    isSaved: Boolean = false,
    onToggleSave: () -> Unit = {},
    showQueueSheet: Boolean = false,
    onDismissQueueSheet: () -> Unit = {},
    showChaptersSheet: Boolean = false,
    onDismissChaptersSheet: () -> Unit = {},
    currentPositionMs: Long = 0L,
    onSeekToPosition: (Long) -> Unit = {},
    onSelectQueueIndex: (Int) -> Unit = {},
    onRemoveQueueIndex: (Int) -> Unit = {},
    onMoveQueueItem: (fromIndex: Int, toIndex: Int) -> Unit = { _, _ -> },
    onClearUpcomingQueue: () -> Unit = {},
    onSaveQueueAsPlaylist: (String) -> Unit = {},
    onToggleAutoplayNext: () -> Unit = {},
    onToggleLoopQueue: () -> Unit = {},
    onOpenPlaylists: () -> Unit,
    viewModel: PlayerViewModel,
    downloadsForVideo: List<OfflineDownloadItem> = emptyList(),
    allowMobileData: Boolean = true,
    speedLimitKbps: Int = 0
) {
    val context = LocalContext.current
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        viewModel.consumePendingDownloadSpec()?.let { spec ->
            viewModel.startDownload(spec)
        }
    }

    fun startDownloadWithNotificationCheck(spec: DownloadRequestSpec) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasAskedNotificationPermission(context) &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            markNotificationPermissionAsked(context)
            viewModel.stagePendingDownloadSpec(spec)
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.startDownload(spec)
        }
    }

    if (showDownloadSheet) {
        SaveOfflineComposerSheet(
            state = state.toSaveOfflineSheetState(),
            downloadsForVideo = downloadsForVideo,
            allowMobileData = allowMobileData,
            speedLimitKbps = speedLimitKbps,
            onDismiss = onDismissDownloadSheet,
            onRefreshSources = { format -> viewModel.refreshDownloadSources(format) },
            onRetryFormat = { item ->
                onDismissDownloadSheet()
                viewModel.retryDownload(item)
            },
            onRemoveFormat = { item -> viewModel.removeDownloadFormat(item) },
            onSubmit = { spec ->
                onDismissDownloadSheet()
                startDownloadWithNotificationCheck(spec)
            }
        )
    }

    if (showSpeedSheet) {
        val speedPresets = remember {
            listOf(0.25f, 1.0f, 1.25f, 1.5f, 2.0f)
        }
        var draftSpeed by remember(showSpeedSheet, state.playbackSpeed) {
            mutableFloatStateOf(state.playbackSpeed.coerceIn(0.25f, 3.0f))
        }
        ModalBottomSheet(
            onDismissRequest = onDismissSpeedSheet,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 6.dp)
                    .padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SheetHeader("Playback Speed", onDismissSpeedSheet)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = formatSpeedLabel(draftSpeed),
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("speed_current_label")
                    )
                    TextButton(
                        onClick = {
                            draftSpeed = 1.0f
                            onSelectSpeed(1.0f)
                        },
                        enabled = abs(draftSpeed - 1.0f) >= 0.01f,
                        modifier = Modifier.testTag("speed_reset_button")
                    ) {
                        Text("Reset (1×)")
                    }
                }

                // Single sleek row of 5 quick presets paired with the continuous 0.25x–3.0x slider below
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("speed_grid_picker"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    speedPresets.forEach { preset ->
                        val selected = abs(draftSpeed - preset) < 0.01f
                        val isNormal = abs(preset - 1.0f) < 0.01f
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 50.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outlineVariant,
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = {
                                        draftSpeed = preset
                                        onSelectSpeed(preset)
                                        onDismissSpeedSheet()
                                    }
                                )
                                .padding(horizontal = 2.dp, vertical = 6.dp)
                                .testTag("speed_chip_${(preset * 100).roundToInt()}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(1.dp)
                            ) {
                                Text(
                                    text = if (isNormal) "1.0" else formatSpeedLabel(preset).removeSuffix("×"),
                                    color = if (selected) MaterialTheme.colorScheme.onPrimary
                                    else MaterialTheme.colorScheme.onSurface,
                                    style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false
                                )
                                if (isNormal) {
                                    Text(
                                        text = "Normal",
                                        color = if (selected) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.88f)
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(
                        onClick = {
                            val next = ((draftSpeed - 0.25f) * 20f).roundToInt() / 20f
                            val clamped = next.coerceIn(0.25f, 3.0f)
                            draftSpeed = clamped
                            onSelectSpeed(clamped)
                        },
                        enabled = draftSpeed > 0.25f,
                        modifier = Modifier.testTag("speed_decrease_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Remove,
                            contentDescription = "Decrease speed by 0.25x"
                        )
                    }
                    Slider(
                        value = draftSpeed,
                        onValueChange = { raw ->
                            val snapped = (raw * 20f).roundToInt() / 20f
                            draftSpeed = snapped.coerceIn(0.25f, 3.0f)
                        },
                        onValueChangeFinished = {
                            onSelectSpeed(draftSpeed)
                        },
                        valueRange = 0.25f..3.0f,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("speed_slider")
                    )
                    IconButton(
                        onClick = {
                            val next = ((draftSpeed + 0.25f) * 20f).roundToInt() / 20f
                            val clamped = next.coerceIn(0.25f, 3.0f)
                            draftSpeed = clamped
                            onSelectSpeed(clamped)
                        },
                        enabled = draftSpeed < 3.0f,
                        modifier = Modifier.testTag("speed_increase_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Add,
                            contentDescription = "Increase speed by 0.25x"
                        )
                    }
                }
            }
        }
    }

    if (showChaptersSheet) {
        val chapters = state.details?.chapters.orEmpty()
        val activeChapter = MediaSelection.chapterAt(chapters, currentPositionMs)
        ModalBottomSheet(
            onDismissRequest = onDismissChaptersSheet,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 6.dp)
                    .padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SheetHeader("Chapters", onDismissChaptersSheet)
                if (chapters.isEmpty()) {
                    Text(
                        text = "No chapters available for this video.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = HampVidSemantic.colors.foregroundMuted,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(chapters, key = { "sheet_chap_${it.startMs}_${it.title}" }) { chapter ->
                            val isActive = activeChapter == chapter
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 50.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        if (isActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                    )
                                    .border(
                                        width = 1.dp,
                                        color = if (isActive) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.outlineVariant,
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                    .clickable(role = Role.Button) {
                                        onSeekToPosition(chapter.startMs)
                                        onDismissChaptersSheet()
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                                    .testTag("chapters_sheet_item_${chapter.startMs}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = formatPlayerTime(chapter.startMs),
                                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = chapter.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCaptionsSheet) {
        ModalBottomSheet(
            onDismissRequest = onDismissCaptionsSheet,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 8.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SheetHeader("Captions", onDismissCaptionsSheet)
                if (state.captionLoading) {
                    Text("Loading captions…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                state.captionError?.let { err ->
                    val mapped = remember(state.captionErrorDetail, err) {
                        state.captionErrorDetail ?: com.hamp.vid.data.AppErrorMapper.fromMessage(
                            rawMessage = err,
                            context = com.hamp.vid.domain.ErrorContext.PLAYBACK
                        )
                    }
                    com.hamp.vid.ui.components.FriendlyErrorCard(
                        error = mapped,
                        compact = true,
                        onRetry = {
                            if (state.selectedCaptionTrackId != null) {
                                viewModel.retryCaptions()
                            } else {
                                viewModel.refreshCaptionTracks()
                            }
                        },
                        primaryActionLabel = "Retry captions",
                        testTagPrefix = "player_captions_error"
                    )
                }
                if (state.captionTracks.isEmpty()) {
                    Text(
                        text = when {
                            state.offlineOnly -> "No cached captions were saved with this download."
                            state.detailsLoading -> "Loading caption tracks…"
                            else -> "No caption tracks were returned for this video."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            viewModel.selectCaptionTrack(null)
                            onDismissCaptionsSheet()
                        }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Off", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
                    if (state.selectedCaptionTrackId == null) {
                        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
                state.captionTracks.forEach { track ->
                    val selected = state.selectedCaptionTrackId == track.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent)
                            .clickable {
                                viewModel.selectCaptionTrack(track.id)
                                onDismissCaptionsSheet()
                            }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val suffix = buildString {
                            if (track.autoGenerated) append(" (auto-generated)")
                            if (state.offlineOnly) append(" · cached")
                        }
                        Text(
                            text = track.label + suffix,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground
                        )
                        if (selected) {
                            Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                if (!state.offlineOnly) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.captionError != null && state.selectedCaptionTrackId != null) {
                            Button(onClick = { viewModel.retryCaptions() }) {
                                Text("Retry captions")
                            }
                        }
                        Button(
                            onClick = { viewModel.refreshCaptionTracks() },
                            enabled = !state.captionRefreshing && !state.detailsLoading,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                        ) {
                            Text(if (state.captionRefreshing) "Refreshing…" else "Refresh caption tracks")
                        }
                    }
                }
            }
        }
    }

    if (showQualitySheet) {
        ModalBottomSheet(
            onDismissRequest = onDismissQualitySheet,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 8.dp)
                    .padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SheetHeader("Stream Quality", onDismissQualitySheet)
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(state.qualityOptions, key = { it.id }) { option ->
                        val active = state.activeSource
                        val isAdaptiveContainer = active?.contentType == ContentType.DASH ||
                            active?.contentType == ContentType.HLS
                        val selected = if (isAdaptiveContainer && option.candidateIndex == state.candidateIndex) {
                            if (option.isAuto) state.selectedQualityHeight == null
                            else state.selectedQualityHeight == option.targetHeight
                        } else {
                            option.candidateIndex == state.candidateIndex
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                    else Color.Transparent
                                )
                                .clickable(role = Role.Button) {
                                    onSelectQualityOption(option)
                                    onDismissQualitySheet()
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                .testTag("quality_option_${option.id}"),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = option.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground
                                )
                                Text(
                                    text = option.subtitle,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = HampVidSemantic.colors.foregroundMuted
                                )
                            }
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = "Selected quality",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPlaylistSheet) {
        ModalBottomSheet(
            onDismissRequest = onDismissPlaylistSheet,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 8.dp)
                    .padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SheetHeader("Save to…", onDismissPlaylistSheet)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (isSaved) MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
                            else Color.Transparent
                        )
                        .clickable(role = Role.Checkbox) { onToggleSave() }
                        .padding(horizontal = 4.dp, vertical = 10.dp)
                        .testTag("save_sheet_quick_saved_row"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.background),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isSaved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                            contentDescription = "Saved",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Saved (Watch later)",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "This device & HampVid Cloud Backup",
                            style = MaterialTheme.typography.labelMedium,
                            color = HampVidSemantic.colors.foregroundMuted
                        )
                    }
                    Icon(
                        imageVector = if (isSaved) Icons.Filled.CheckCircle else Icons.Outlined.AddCircleOutline,
                        contentDescription = if (isSaved) "Remove from Saved" else "Add to Saved",
                        tint = if (isSaved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                val editablePlaylists = playlists.filterNot { it.isLikedVideosSystemPlaylist }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (editablePlaylists.isEmpty()) {
                        Text(
                            text = "Create a playlist in Library to organize this video further.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = {
                                onDismissPlaylistSheet()
                                onOpenPlaylists()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Open playlists")
                        }
                    } else {
                        editablePlaylists.forEach { playlist ->
                            val added = state.videoId in playlist.videoIds
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        viewModel.togglePlaylistMembership(playlist.id, playlist.name, added)
                                    }
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.background),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (playlist.isSyncedWithYouTube) Icons.Filled.CloudDone else Icons.Filled.Lock,
                                        contentDescription = if (playlist.isSyncedWithYouTube) "Synced with YouTube" else "Local playlist",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(playlist.name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
                                    val syncLabel = if (playlist.isSyncedWithYouTube) "Synced with YouTube" else "Private to this device"
                                    Text(
                                        "${playlist.videoIds.size} videos · $syncLabel",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = HampVidSemantic.colors.foregroundMuted
                                    )
                                }
                                Icon(
                                    imageVector = if (added) Icons.Filled.CheckCircle else Icons.Outlined.AddCircleOutline,
                                    contentDescription = if (added) "Remove from playlist" else "Add to playlist",
                                    tint = if (added) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAudioTracksSheet) {
        ModalBottomSheet(
            onDismissRequest = onDismissAudioTracksSheet,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 8.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SheetHeader("Audio Track", onDismissAudioTracksSheet)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    state.audioTracks.forEach { track ->
                        val selected = state.selectedAudioTrackId == track.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                    else Color.Transparent
                                )
                                .selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = {
                                        onSelectAudioTrack(track.id)
                                        onDismissAudioTracksSheet()
                                    }
                                )
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                .testTag("player_audio_option_${track.id}"),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = track.label,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = track.subtitle,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = HampVidSemantic.colors.foregroundMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showQueueSheet) {
        ModalBottomSheet(
            onDismissRequest = onDismissQueueSheet,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 8.dp)
                    .padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SheetHeader(
                    title = state.playlistName?.takeIf { it.isNotBlank() } ?: "Playback Queue",
                    onClose = onDismissQueueSheet
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (state.queue.size > 1) {
                            "Track ${state.queueIndex + 1} of ${state.queue.size}"
                        } else {
                            "Single item"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = HampVidSemantic.colors.foregroundMuted
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (state.queue.size > 1) {
                            Row(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(
                                        if (state.loopQueue) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                        else MaterialTheme.colorScheme.background
                                    )
                                    .border(
                                        1.dp,
                                        if (state.loopQueue) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                        RoundedCornerShape(16.dp)
                                    )
                                    .clickable(role = Role.Switch, onClick = onToggleLoopQueue)
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                                    .testTag("queue_loop_toggle"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Repeat,
                                    contentDescription = "Loop queue",
                                    tint = if (state.loopQueue) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Loop",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (state.loopQueue) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (!state.offlineOnly || state.queue.size > 1) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "Autoplay",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Switch(
                                    checked = state.autoplayNextEnabled,
                                    onCheckedChange = { onToggleAutoplayNext() },
                                    modifier = Modifier.testTag("queue_autoplay_switch")
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                val queueListState = rememberLazyListState()
                LaunchedEffect(showQueueSheet, state.queueIndex, state.queue.size) {
                    if (showQueueSheet && state.queue.isNotEmpty()) {
                        queueListState.scrollToItem(state.queueIndex.coerceIn(0, state.queue.lastIndex))
                    }
                }
                LazyColumn(
                    state = queueListState,
                    modifier = Modifier.heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(
                        state.queue,
                        key = { idx, item ->
                            val occurrence = state.queue.subList(0, idx).count { it.videoId == item.videoId }
                            if (occurrence == 0) item.videoId else "${item.videoId}#$occurrence"
                        }
                    ) { index, item ->
                        val isActive = index == state.queueIndex
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (isActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                    else MaterialTheme.colorScheme.background
                                )
                                .border(
                                    1.dp,
                                    if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                    RoundedCornerShape(10.dp)
                                )
                                .clickable(role = Role.Button) {
                                    onSelectQueueIndex(index)
                                    onDismissQueueSheet()
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                                .testTag("queue_item_${index}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (isActive) {
                                Icon(
                                    imageVector = Icons.Filled.PlayArrow,
                                    contentDescription = "Now playing",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            } else {
                                Text(
                                    text = "${index + 1}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = HampVidSemantic.colors.foregroundMuted,
                                    modifier = Modifier.width(18.dp)
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .width(72.dp)
                                    .height(40.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(MaterialTheme.colorScheme.surface),
                                contentAlignment = Alignment.Center
                            ) {
                                if (item.thumbnail.isNotBlank()) {
                                    AsyncImage(
                                        model = item.thumbnail,
                                        contentDescription = item.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxWidth().height(40.dp)
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.PlaylistPlay,
                                        contentDescription = null,
                                        tint = HampVidSemantic.colors.foregroundMuted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (item.channel.isNotBlank()) {
                                    Text(
                                        text = item.channel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = HampVidSemantic.colors.foregroundMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (!isActive && state.queue.size > 1) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (index > 0) {
                                        IconButton(
                                            onClick = { onMoveQueueItem(index, index - 1) },
                                            modifier = Modifier.testTag("queue_move_up_${index}")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.KeyboardArrowUp,
                                                contentDescription = "Move up in queue",
                                                tint = HampVidSemantic.colors.foregroundMuted,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                    if (index < state.queue.lastIndex) {
                                        IconButton(
                                            onClick = { onMoveQueueItem(index, index + 1) },
                                            modifier = Modifier.testTag("queue_move_down_${index}")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.KeyboardArrowDown,
                                                contentDescription = "Move down in queue",
                                                tint = HampVidSemantic.colors.foregroundMuted,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = { onRemoveQueueIndex(index) },
                                        modifier = Modifier.testTag("queue_remove_${index}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.DeleteOutline,
                                            contentDescription = "Remove from queue",
                                            tint = HampVidSemantic.colors.foregroundMuted,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (state.queue.size > 1) {
                    var showSaveQueueDialog by remember { mutableStateOf(false) }
                    var queuePlaylistName by remember { mutableStateOf("") }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = {
                                queuePlaylistName = state.playlistName?.takeIf { it.isNotBlank() } ?: "My Queue"
                                showSaveQueueDialog = true
                            },
                            modifier = Modifier.testTag("queue_save_as_playlist")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.PlaylistAdd,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Save as playlist")
                        }
                        TextButton(
                            onClick = onClearUpcomingQueue,
                            modifier = Modifier.testTag("queue_clear_upcoming")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.DeleteOutline,
                                contentDescription = null,
                                tint = HampVidSemantic.colors.destructive,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Clear", color = HampVidSemantic.colors.destructive)
                        }
                    }
                    if (showSaveQueueDialog) {
                        AlertDialog(
                            onDismissRequest = { showSaveQueueDialog = false },
                            containerColor = MaterialTheme.colorScheme.surface,
                            title = { Text("Save queue as playlist") },
                            text = {
                                OutlinedTextField(
                                    value = queuePlaylistName,
                                    onValueChange = { if (it.length <= 60) queuePlaylistName = it },
                                    singleLine = true,
                                    label = { Text("Playlist name") },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("queue_save_playlist_name_input")
                                )
                            },
                            confirmButton = {
                                Button(
                                    onClick = {
                                        onSaveQueueAsPlaylist(queuePlaylistName)
                                        showSaveQueueDialog = false
                                    },
                                    enabled = queuePlaylistName.trim().isNotEmpty(),
                                    modifier = Modifier.testTag("queue_save_playlist_confirm")
                                ) {
                                    Text("Save")
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { showSaveQueueDialog = false }) {
                                    Text("Cancel")
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun PlayerControlPill(
    onClick: () -> Unit,
    testTag: String,
    enabled: Boolean = true,
    content: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .padding(end = 2.dp)
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(Color.White.copy(alpha = 0.14f))
                .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            content()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PlayerActionButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    enabled: Boolean = true,
    shortLabel: String = label,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    testTag: String
) {
    val tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    val bgColor = if (active) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
    } else {
        MaterialTheme.colorScheme.surface
    }
    val borderColor = if (active) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
    Column(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(12.dp))
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(
                        enabled = enabled,
                        role = Role.Button,
                        onClick = onClick,
                        onLongClick = onLongClick
                    )
                } else {
                    Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                }
            )
            .padding(horizontal = 2.dp, vertical = 4.dp)
            .testTag(testTag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(bgColor)
                .border(0.75.dp, borderColor, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(18.dp)
            )
        }
        Text(
            text = shortLabel,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) MaterialTheme.colorScheme.primary else HampVidSemantic.colors.foregroundMuted,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun SheetHeader(title: String, onClose: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
        IconButton(onClick = onClose) {
            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.cd_close), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun DownloadOptionCard(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.background)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(14.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(iconTint.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = iconTint)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = HampVidSemantic.colors.foregroundMuted)
        }
        Icon(Icons.Outlined.CloudDownload, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

internal fun formatSpeedLabel(speed: Float): String {
    val rounded = (speed * 100f).roundToInt() / 100f
    return if (rounded == rounded.toInt().toFloat()) {
        "${rounded.toInt()}×"
    } else {
        val text = String.format(java.util.Locale.US, "%.2f", rounded)
            .trimEnd('0')
            .trimEnd('.')
        "$text×"
    }
}

internal fun formatPlayerTime(ms: Long): String {
    val totalSecs = (ms / 1000L).coerceAtLeast(0L)
    val hours = totalSecs / 3600L
    val mins = (totalSecs % 3600L) / 60L
    val secs = totalSecs % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d".format(hours, mins, secs)
    } else {
        "%d:%02d".format(mins, secs)
    }
}
