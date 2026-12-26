package com.hamp.vid.ui.player

import android.os.StatFs
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.SignalCellularAlt
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.hamp.vid.HampVidApplication
import com.hamp.vid.R
import com.hamp.vid.data.db.OfflineExtrasCodec
import com.hamp.vid.data.download.OfflineDownloadItem
import com.hamp.vid.data.network.AndroidNetworkPolicy
import com.hamp.vid.domain.AudioTrackKind
import com.hamp.vid.domain.AudioTrackOption
import com.hamp.vid.domain.CaptionTrack
import com.hamp.vid.domain.DownloadComposerLogic
import com.hamp.vid.domain.DownloadFormat
import com.hamp.vid.domain.DownloadFormatOption
import com.hamp.vid.domain.DownloadRequestSpec
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.ui.theme.HampVidSemantic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SaveOfflineComposerSheet(
    state: SaveOfflineSheetState,
    downloadsForVideo: List<OfflineDownloadItem>,
    allowMobileData: Boolean,
    speedLimitKbps: Int,
    onDismiss: () -> Unit,
    onRefreshSources: (DownloadFormat) -> Unit,
    onRetryFormat: (OfflineDownloadItem) -> Unit,
    onRemoveFormat: (OfflineDownloadItem) -> Unit,
    onSubmit: (DownloadRequestSpec) -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var selectedFormat by rememberSaveable(state.videoId) { mutableStateOf(DownloadFormat.MP4) }
    var selectedAudioTrackKey by rememberSaveable(state.videoId) { mutableStateOf<String?>(null) }
    var selectedOptionId by rememberSaveable(state.videoId, selectedFormat) { mutableStateOf<String?>(null) }
    var extrasExpanded by rememberSaveable(state.videoId) { mutableStateOf(false) }
    var pendingRemoveItem by remember { mutableStateOf<OfflineDownloadItem?>(null) }
    var audioTrackFallbackNotice by remember(state.videoId) { mutableStateOf<String?>(null) }

    val availableCaptions = remember(state.captionTracks, state.details?.captionTracks) {
        (state.captionTracks + state.details?.captionTracks.orEmpty()).distinctBy { it.id }
    }
    var includeCaptions by rememberSaveable(state.videoId) { mutableStateOf(false) }
    var includeCaptionsUserToggled by rememberSaveable(state.videoId) { mutableStateOf(false) }
    var captionsInitialized by rememberSaveable(state.videoId) { mutableStateOf(false) }
    var selectedCaptionIdList by rememberSaveable(state.videoId) { mutableStateOf(ArrayList<String>()) }
    var saveComments by rememberSaveable(state.videoId) { mutableStateOf(true) }

    LaunchedEffect(availableCaptions) {
        if (availableCaptions.isEmpty()) return@LaunchedEffect
        val validIds = availableCaptions.map { it.id }.toSet()
        if (!captionsInitialized) {
            val preferred = OfflineExtrasCodec.selectPreferredOfflineCaptionTrack(availableCaptions)
            selectedCaptionIdList = ArrayList(listOfNotNull(preferred?.id))
            captionsInitialized = true
            if (!includeCaptionsUserToggled) {
                includeCaptions = true
            }
        } else {
            val retained = selectedCaptionIdList.filter { it in validIds }
            if (retained.size != selectedCaptionIdList.size) {
                selectedCaptionIdList = ArrayList(retained)
            }
        }
    }
    val selectedCaptionIds = remember(selectedCaptionIdList) { selectedCaptionIdList.toSet() }

    val sources = state.details?.nativePlaybackCandidates.orEmpty()
    val durationSeconds = state.details?.durationSeconds ?: 0

    val audioTrackOptions = remember(sources, selectedFormat) {
        MediaSelection.buildDownloadAudioTrackOptions(sources, selectedFormat)
    }

    LaunchedEffect(audioTrackOptions, selectedFormat) {
        val currentKey = selectedAudioTrackKey
        if (currentKey == null || audioTrackOptions.none { it.id == currentKey }) {
            val fallback = audioTrackOptions.firstOrNull { it.isOriginal }?.id
                ?: audioTrackOptions.firstOrNull()?.id
            if (currentKey != null && fallback != null && fallback != currentKey && selectedFormat == DownloadFormat.MP4) {
                audioTrackFallbackNotice = "Previous audio track isn't available for MP4 muxing. Switched to original."
            } else {
                audioTrackFallbackNotice = null
            }
            selectedAudioTrackKey = fallback
        }
    }

    val formatOptions = remember(sources, selectedFormat, durationSeconds, selectedAudioTrackKey) {
        val direct = MediaSelection.buildDownloadFormatOptions(
            sources = sources,
            format = selectedFormat,
            durationSeconds = durationSeconds,
            preferredAudioTrackKey = selectedAudioTrackKey
        )
        if (direct.isEmpty() && selectedFormat == DownloadFormat.AUDIO) {
            listOfNotNull(
                DownloadComposerLogic.buildAudioExtractFallbackOption(sources, durationSeconds)
            )
        } else {
            direct
        }
    }

    val activeFormatError = state.errorFor(selectedFormat)
    val activeFormatErrorDetail = state.errorDetailFor(selectedFormat)

    // Trigger lazy refresh if current candidates lack HD MP4 or only yielded a single option for the chosen mode.
    // Scope error guards per format tab so a Video error does not stick on or block Audio (and vice versa).
    var requestedRefreshFor by remember(state.videoId) { mutableStateOf<Set<DownloadFormat>>(emptySet()) }
    LaunchedEffect(selectedFormat, formatOptions.size, state.detailsLoading, state.offlineOnly, activeFormatError, activeFormatErrorDetail) {
        if (state.detailsLoading || state.offlineOnly) return@LaunchedEffect
        if (!activeFormatError.isNullOrBlank() || activeFormatErrorDetail != null) return@LaunchedEffect
        val onlyLowRes = selectedFormat == DownloadFormat.MP4 &&
            formatOptions.isNotEmpty() &&
            formatOptions.all { (it.height ?: 0) <= 360 && !it.requiresMux }
        val needsRefresh = formatOptions.isEmpty() || onlyLowRes || formatOptions.size <= 1
        if (needsRefresh && selectedFormat !in requestedRefreshFor) {
            requestedRefreshFor = requestedRefreshFor + selectedFormat
            onRefreshSources(selectedFormat)
        }
    }

    LaunchedEffect(formatOptions, selectedFormat) {
        if (formatOptions.isNotEmpty() && formatOptions.none { it.id == selectedOptionId }) {
            selectedOptionId = if (selectedFormat == DownloadFormat.MP4) {
                formatOptions.firstOrNull { (it.height ?: 0) == 720 }?.id
                    ?: formatOptions.firstOrNull { (it.height ?: 0) in 1..1080 }?.id
                    ?: formatOptions.first().id
            } else {
                formatOptions.firstOrNull { it.extension == "m4a" && (it.audioBitrateKbps ?: 0) in 96..192 }?.id
                    ?: formatOptions.first().id
            }
        }
    }

    val activeOption = formatOptions.firstOrNull { it.id == selectedOptionId } ?: formatOptions.firstOrNull()
    val activeMatch = remember(activeOption, downloadsForVideo, selectedAudioTrackKey) {
        activeOption?.let { DownloadComposerLogic.findMatchingDownload(it, downloadsForVideo, selectedAudioTrackKey) }
    }

    val networkProfileFlow = remember(context) {
        val app = context.applicationContext as? HampVidApplication
        app?.networkMonitor?.profile ?: AndroidNetworkPolicy.observeNetworkProfile(context)
    }
    val initialNetworkProfile = remember(context) {
        runCatching { AndroidNetworkPolicy.currentProfile(context) }.getOrNull()
    }
    val networkProfile by networkProfileFlow.collectAsStateWithLifecycle(initialValue = initialNetworkProfile)

    var availableStorageBytes by remember(context) { mutableStateOf<Long?>(null) }
    LaunchedEffect(context) {
        availableStorageBytes = withContext(Dispatchers.IO) {
            runCatching { StatFs(context.filesDir.absolutePath).availableBytes }.getOrNull()
        }
    }
    val freeStorageLabel = remember(availableStorageBytes) {
        DownloadComposerLogic.formatBytesHuman(availableStorageBytes)
    }
    val isLowStorage = DownloadComposerLogic.isLowStorage(activeOption?.estimatedBytes, availableStorageBytes)

    val selectedTrackOption = audioTrackOptions.firstOrNull { it.id == selectedAudioTrackKey }
    val extrasSummary = buildList {
        if (selectedTrackOption != null) {
            add(selectedTrackOption.label)
        }
        if (availableCaptions.isNotEmpty()) {
            add(if (includeCaptions && selectedCaptionIds.isNotEmpty()) "CC: ${selectedCaptionIds.size}" else "CC: Off")
        }
        add(if (saveComments) "Comments: On" else "Comments: Off")
    }.joinToString(" · ")

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("save_offline_composer_sheet")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth()
        ) {
            // Top bar with subtle title & close
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Save offline",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("composer_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.cd_close),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Compact video context header with free storage badge
                ComposerVideoHeader(
                    title = state.title,
                    channel = state.channel,
                    duration = state.details?.duration,
                    thumbnailUrl = state.thumbnail,
                    freeStorageLabel = freeStorageLabel
                )

                // Existing saved / active formats for this video
                if (downloadsForVideo.isNotEmpty()) {
                    ExistingFormatsSection(
                        items = downloadsForVideo,
                        onRemove = { item -> pendingRemoveItem = item }
                    )
                }

                if (state.offlineOnly) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "You're playing an offline copy. Open this video while online to download additional formats.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {

                // Segmented Video / Audio switch
                ModeSegmentedSwitch(
                    selected = selectedFormat,
                    onSelect = { next ->
                        selectedFormat = next
                    }
                )

                // Format / Quality picker
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (selectedFormat == DownloadFormat.MP4) "Quality" else "Audio stream",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (state.downloadSourcesRefreshing) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp
                                )
                                Text(
                                    text = "Checking streams…",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = HampVidSemantic.colors.foregroundMuted
                                )
                            }
                        }
                    }

                    if (formatOptions.isEmpty()) {
                        EmptyFormatState(
                            refreshing = state.downloadSourcesRefreshing || state.detailsLoading,
                            errorMessage = activeFormatError,
                            errorDetail = activeFormatErrorDetail,
                            onRetry = { onRefreshSources(selectedFormat) }
                        )
                    } else {
                        formatOptions.forEach { option ->
                            val match = DownloadComposerLogic.findMatchingDownload(
                                option = option,
                                downloadsForVideo = downloadsForVideo,
                                selectedAudioTrackKey = selectedAudioTrackKey
                            )
                            val isSelected = option.id == activeOption?.id
                            ComposerFormatRow(
                                option = option,
                                selected = isSelected,
                                matchStatus = match?.status,
                                onClick = { selectedOptionId = option.id }
                            )
                        }
                    }

                    // Honest audio codec note (no fake MP3 transcoding)
                    if (selectedFormat == DownloadFormat.AUDIO && formatOptions.none { it.extension == "mp3" }) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 2.dp, start = 2.dp, end = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Info,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = HampVidSemantic.colors.foregroundMuted
                            )
                            Text(
                                text = DownloadComposerLogic.formatNativeAudioNote(formatOptions),
                                style = MaterialTheme.typography.labelSmall,
                                color = HampVidSemantic.colors.foregroundMuted
                            )
                        }
                    }
                }

                // Inline collapsible Tracks & Extras drawer
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .clickable(role = Role.Button) { extrasExpanded = !extrasExpanded }
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                                .testTag("composer_extras_toggle"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Tune,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Tracks & extras",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = extrasSummary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = HampVidSemantic.colors.foregroundMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = if (extrasExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = if (extrasExpanded) "Collapse extras" else "Expand extras",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        AnimatedVisibility(
                            visible = extrasExpanded,
                            enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)),
                            exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow))
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                                // Audio language selector
                                if (audioTrackOptions.size > 1) {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = "Audio language",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            audioTrackOptions.forEach { track ->
                                                AudioTrackChip(
                                                    track = track,
                                                    selected = track.id == selectedAudioTrackKey,
                                                    onClick = {
                                                        selectedAudioTrackKey = track.id
                                                        audioTrackFallbackNotice = null
                                                    }
                                                )
                                            }
                                        }
                                        audioTrackFallbackNotice?.let { notice ->
                                            Text(
                                                text = notice,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onTertiaryContainer
                                            )
                                        }
                                    }
                                }

                                // Captions toggle + multi-select chips
                                if (availableCaptions.isNotEmpty()) {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Subtitles,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "Offline captions",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Medium,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                                Text(
                                                    text = "Save up to ${DownloadComposerLogic.MAX_SELECTED_CAPTION_TRACKS} languages",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = HampVidSemantic.colors.foregroundMuted
                                                )
                                            }
                                            Switch(
                                                checked = includeCaptions,
                                                onCheckedChange = {
                                                    includeCaptionsUserToggled = true
                                                    includeCaptions = it
                                                },
                                                modifier = Modifier.testTag("composer_captions_switch")
                                            )
                                        }

                                        AnimatedVisibility(visible = includeCaptions) {
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                availableCaptions.forEach { track ->
                                                    val checked = track.id in selectedCaptionIds
                                                    val canSelectMore = checked || selectedCaptionIds.size < DownloadComposerLogic.MAX_SELECTED_CAPTION_TRACKS
                                                    CaptionTrackChip(
                                                        track = track,
                                                        selected = checked,
                                                        enabled = canSelectMore,
                                                        onClick = {
                                                            selectedCaptionIdList = if (checked) {
                                                                ArrayList(selectedCaptionIdList - track.id)
                                                            } else if (canSelectMore) {
                                                                ArrayList(selectedCaptionIdList + track.id)
                                                            } else {
                                                                selectedCaptionIdList
                                                            }
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                // Offline comments toggle
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.ChatBubbleOutline,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Save top comments",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = "Browse recent comments without internet",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = HampVidSemantic.colors.foregroundMuted
                                        )
                                    }
                                    Switch(
                                        checked = saveComments,
                                        onCheckedChange = { saveComments = it },
                                        modifier = Modifier.testTag("composer_comments_switch")
                                    )
                                }
                            }
                        }
                    }
                }

                } // end !state.offlineOnly

                Spacer(modifier = Modifier.height(4.dp))
            }

            // Sticky bottom action area (hidden when playing offline-only copy)
            if (!state.offlineOnly) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    NetworkPolicyNotice(
                        isOffline = networkProfile?.isOffline == true,
                        isMetered = networkProfile?.isMetered == true,
                        allowMobileData = allowMobileData,
                        speedLimitKbps = speedLimitKbps,
                        isLowStorage = isLowStorage
                    )

                    val isRetryableMatch = activeMatch != null && activeMatch.status in setOf("failed", "needs-source")
                    val alreadyBlocking = activeMatch != null && !isRetryableMatch
                    val sizeLabel = DownloadComposerLogic.formatBytesHuman(
                        activeOption?.estimatedBytes,
                        activeOption?.isEstimatedSize == true
                    )
                    val ctaLabel = when {
                        activeOption == null -> if (state.downloadSourcesRefreshing) "Loading formats…" else "Select a format"
                        isRetryableMatch -> "Retry ${activeOption.label}"
                        alreadyBlocking -> "${DownloadComposerLogic.formatMatchBadgeLabel(activeMatch.status)} · ${activeOption.label}"
                        isLowStorage -> "Not enough free storage"
                        else -> buildString {
                            append("Save ")
                            append(activeOption.label)
                            if (selectedFormat == DownloadFormat.MP4) append(" MP4") else append(" ${activeOption.extension.uppercase(Locale.US)}")
                            if (sizeLabel != null) {
                                append(" · ")
                                append(sizeLabel)
                            }
                        }
                    }
                    Button(
                        onClick = {
                            val opt = activeOption ?: return@Button
                            if (isRetryableMatch) {
                                onRetryFormat(activeMatch)
                                return@Button
                            }
                            val trackKeyForSpec = if (opt.format == DownloadFormat.AUDIO) {
                                opt.audioTrackKey ?: selectedAudioTrackKey
                            } else if (opt.requiresMux) {
                                selectedAudioTrackKey ?: opt.audioTrackKey
                            } else {
                                opt.audioTrackKey
                            }
                            val spec = DownloadRequestSpec(
                                format = opt.format,
                                targetHeight = opt.height,
                                preferredFormatId = opt.formatId,
                                audioTrackKey = trackKeyForSpec,
                                audioLanguage = if (opt.requiresMux || opt.format == DownloadFormat.AUDIO) {
                                    selectedTrackOption?.languageCode
                                } else {
                                    null
                                },
                                audioBitrateKbps = opt.audioBitrateKbps,
                                includeCaptions = includeCaptions && selectedCaptionIds.isNotEmpty(),
                                captionTrackIds = if (includeCaptions) selectedCaptionIds.toList() else emptyList(),
                                saveComments = saveComments
                            )
                            onSubmit(spec)
                        },
                        enabled = activeOption != null && !alreadyBlocking && !isLowStorage && !state.resolvingDownload,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("composer_submit_button")
                    ) {
                        if (state.resolvingDownload) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        } else {
                            Icon(
                                imageVector = when {
                                    isRetryableMatch -> Icons.Filled.Refresh
                                    alreadyBlocking -> Icons.Filled.CheckCircle
                                    else -> Icons.Filled.CloudDownload
                                },
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(
                            text = ctaLabel,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }

    pendingRemoveItem?.let { item ->
        val badge = DownloadComposerLogic.formatDownloadBadge(item)
        val isActive = item.status in setOf("downloading", "processing", "publishing", "queued", "waiting-network", "retrying")
        AlertDialog(
            onDismissRequest = { pendingRemoveItem = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text(if (isActive) "Cancel download?" else "Remove saved format?") },
            text = {
                Text(
                    if (isActive) {
                        "Stop and remove \"$badge\" from your queue?"
                    } else {
                        "Delete the offline copy \"$badge\" from this device?"
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRemoveItem = null
                        onRemoveFormat(item)
                    },
                    modifier = Modifier.testTag("composer_confirm_remove_button")
                ) {
                    Text(
                        text = if (isActive) "Cancel download" else "Remove",
                        color = HampVidSemantic.colors.destructive
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemoveItem = null }) {
                    Text("Keep")
                }
            }
        )
    }
}

@Composable
private fun ComposerVideoHeader(
    title: String,
    channel: String,
    duration: String?,
    thumbnailUrl: String,
    freeStorageLabel: String?
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(
                Brush.horizontalGradient(
                    listOf(
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                    )
                )
            )
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(92.dp)
                .height(54.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            if (thumbnailUrl.isNotBlank()) {
                AsyncImage(
                    model = thumbnailUrl,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize()
                )
            }
            if (!duration.isNullOrBlank()) {
                Text(
                    text = duration,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title.ifBlank { "Untitled video" },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (channel.isNotBlank()) {
                    Text(
                        text = channel,
                        style = MaterialTheme.typography.labelSmall,
                        color = HampVidSemantic.colors.foregroundMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
                if (!freeStorageLabel.isNullOrBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Storage,
                            contentDescription = null,
                            modifier = Modifier.size(12.dp),
                            tint = HampVidSemantic.colors.foregroundMuted
                        )
                        Text(
                            text = "$freeStorageLabel free",
                            style = MaterialTheme.typography.labelSmall,
                            color = HampVidSemantic.colors.foregroundMuted
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExistingFormatsSection(
    items: List<OfflineDownloadItem>,
    onRemove: (OfflineDownloadItem) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "Already on this device",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items.forEach { item ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                    modifier = Modifier.border(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant,
                        RoundedCornerShape(10.dp)
                    )
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 10.dp)
                    ) {
                        Column(modifier = Modifier.padding(vertical = 6.dp)) {
                            Text(
                                text = DownloadComposerLogic.formatDownloadBadge(item),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = DownloadComposerLogic.formatMatchBadgeLabel(item.status),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (item.status == "completed") {
                                    HampVidSemantic.colors.successAlt
                                } else {
                                    HampVidSemantic.colors.foregroundMuted
                                }
                            )
                        }
                        IconButton(
                            onClick = { onRemove(item) },
                            modifier = Modifier.testTag("composer_remove_existing_${item.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.DeleteOutline,
                                contentDescription = "Remove ${DownloadComposerLogic.formatDownloadBadge(item)}",
                                modifier = Modifier.size(18.dp),
                                tint = HampVidSemantic.colors.destructive
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeSegmentedSwitch(
    selected: DownloadFormat,
    onSelect: (DownloadFormat) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        ModeSegmentTab(
            icon = Icons.Filled.Videocam,
            label = "Video (MP4)",
            selected = selected == DownloadFormat.MP4,
            onClick = { onSelect(DownloadFormat.MP4) },
            modifier = Modifier
                .weight(1f)
                .testTag("composer_mode_video")
        )
        ModeSegmentTab(
            icon = Icons.Filled.MusicNote,
            label = "Audio",
            selected = selected == DownloadFormat.AUDIO,
            onClick = { onSelect(DownloadFormat.AUDIO) },
            modifier = Modifier
                .weight(1f)
                .testTag("composer_mode_audio")
        )
    }
}

@Composable
private fun ModeSegmentTab(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent
    val fg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(bg)
            .then(
                if (selected) {
                    Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), RoundedCornerShape(9.dp))
                } else {
                    Modifier
                }
            )
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = fg,
            maxLines = 1
        )
    }
}

@Composable
private fun ComposerFormatRow(
    option: DownloadFormatOption,
    selected: Boolean,
    matchStatus: String?,
    onClick: () -> Unit
) {
    val borderColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f)
    val bgColor = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f) else MaterialTheme.colorScheme.background
    val sizeLabel = DownloadComposerLogic.formatBytesHuman(option.estimatedBytes, option.isEstimatedSize)
    val deliveryTag = when {
        option.id == DownloadComposerLogic.EXTRACT_FALLBACK_OPTION_ID -> "Extract"
        option.requiresMux -> "Mux"
        else -> "Direct"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .border(if (selected) 1.5.dp else 1.dp, borderColor, RoundedCornerShape(12.dp))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("composer_format_${option.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Radio visual indicator
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
                .border(
                    width = 2.dp,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = option.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                PillBadge(
                    text = option.codecBadge,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
                PillBadge(
                    text = deliveryTag,
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (matchStatus != null) {
                    PillBadge(
                        text = DownloadComposerLogic.formatMatchBadgeLabel(matchStatus),
                        containerColor = if (matchStatus == "completed") {
                            HampVidSemantic.colors.successAlt.copy(alpha = 0.16f)
                        } else {
                            MaterialTheme.colorScheme.tertiaryContainer
                        },
                        contentColor = if (matchStatus == "completed") {
                            HampVidSemantic.colors.successAlt
                        } else {
                            MaterialTheme.colorScheme.onTertiaryContainer
                        }
                    )
                }
            }
            Text(
                text = option.detail,
                style = MaterialTheme.typography.labelSmall,
                color = HampVidSemantic.colors.foregroundMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Text(
            text = sizeLabel ?: "—",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun PillBadge(
    text: String,
    containerColor: Color,
    contentColor: Color
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = contentColor,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(containerColor)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

@Composable
private fun AudioTrackChip(
    track: AudioTrackOption,
    selected: Boolean,
    onClick: () -> Unit
) {
    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
    val border = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    val tag = when (track.kind) {
        AudioTrackKind.ORIGINAL -> "Orig"
        AudioTrackKind.DUBBED -> "Dub"
        AudioTrackKind.DESCRIPTIVE -> "AD"
        AudioTrackKind.STANDARD -> null
    }
    Row(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(10.dp))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = track.label.substringBefore(" ("),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
        if (tag != null) {
            Text(
                text = tag,
                style = MaterialTheme.typography.labelSmall,
                color = HampVidSemantic.colors.foregroundMuted
            )
        }
    }
}

@Composable
private fun CaptionTrackChip(
    track: CaptionTrack,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
    val border = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    val alpha = if (enabled || selected) 1f else 0.45f
    Row(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .background(bg.copy(alpha = alpha))
            .border(1.dp, border.copy(alpha = alpha), RoundedCornerShape(10.dp))
            .clickable(enabled = enabled || selected, role = Role.Checkbox, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (selected) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.primary
            )
        }
        Text(
            text = track.label.ifBlank { track.languageCode.uppercase(Locale.US) },
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun EmptyFormatState(
    refreshing: Boolean,
    errorMessage: String?,
    errorDetail: com.hamp.vid.domain.UserFacingError? = null,
    onRetry: () -> Unit
) {
    if (refreshing) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                Text(
                    text = "Finding downloadable formats…",
                    style = MaterialTheme.typography.bodySmall,
                    color = HampVidSemantic.colors.foregroundMuted
                )
            }
        }
    } else if (errorDetail != null || !errorMessage.isNullOrBlank()) {
        val mappedError = remember(errorMessage, errorDetail) {
            errorDetail ?: com.hamp.vid.data.AppErrorMapper.fromMessage(
                rawMessage = errorMessage,
                context = com.hamp.vid.domain.ErrorContext.DOWNLOAD_FORMATS
            )
        }
        com.hamp.vid.ui.components.FriendlyErrorCard(
            error = mappedError,
            compact = true,
            onRetry = onRetry,
            primaryActionLabel = "Refresh formats",
            testTagPrefix = "composer_retry_formats"
        )
    } else {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "No direct formats found for this video yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = HampVidSemantic.colors.foregroundMuted
                )
                TextButton(
                    onClick = onRetry,
                    modifier = Modifier.testTag("composer_retry_formats_button")
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Refresh formats")
                }
            }
        }
    }
}

@Composable
private fun NetworkPolicyNotice(
    isOffline: Boolean,
    isMetered: Boolean,
    allowMobileData: Boolean,
    speedLimitKbps: Int,
    isLowStorage: Boolean
) {
    val notices = buildList {
        if (isLowStorage) {
            add(Icons.Filled.Storage to "Not enough free space for this format")
        }
        when {
            isOffline -> add(Icons.Filled.WifiOff to "You're offline · download will start when connected")
            isMetered && !allowMobileData -> add(Icons.Outlined.SignalCellularAlt to "On mobile data · queued until Wi-Fi is available")
        }
        if (speedLimitKbps > 0) {
            add(Icons.Outlined.Speed to "Speed cap active · $speedLimitKbps KB/s")
        }
    }
    if (notices.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        notices.forEach { (icon, text) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (icon == Icons.Filled.Storage) {
                            HampVidSemantic.colors.destructive.copy(alpha = 0.14f)
                        } else {
                            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.6f)
                        }
                    )
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val tint = if (icon == Icons.Filled.Storage) {
                    HampVidSemantic.colors.destructive
                } else {
                    MaterialTheme.colorScheme.onTertiaryContainer
                }
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = tint
                )
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = tint
                )
            }
        }
    }
}
