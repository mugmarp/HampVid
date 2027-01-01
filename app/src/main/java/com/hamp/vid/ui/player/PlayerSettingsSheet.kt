package com.hamp.vid.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.ClosedCaption
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.HighQuality
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material.icons.outlined.Speed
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hamp.vid.R
import com.hamp.vid.data.AppErrorMapper
import com.hamp.vid.data.DefaultScreenOrientation
import com.hamp.vid.domain.AudioTrackKind
import com.hamp.vid.domain.ContentType
import com.hamp.vid.domain.ErrorContext
import com.hamp.vid.domain.QualityOption
import com.hamp.vid.ui.components.FriendlyErrorCard
import com.hamp.vid.ui.theme.HampVidSemantic
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class PlayerSettingsPage {
    ROOT,
    QUALITY,
    SPEED,
    CAPTIONS,
    AUDIO_TRACK,
    SLEEP_TIMER,
    FULLSCREEN_ORIENTATION
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerSettingsSheet(
    state: PlayerUiState,
    showNativeVideo: Boolean,
    onDismiss: () -> Unit,
    onSelectQualityOption: (QualityOption) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onSelectCaptionTrack: (String?) -> Unit,
    onRetryCaptions: () -> Unit,
    onRefreshCaptionTracks: () -> Unit,
    onSelectAudioTrack: (String) -> Unit,
    onSetSleepTimer: (Int?) -> Unit = {},
    onSelectFullscreenOrientation: (DefaultScreenOrientation?) -> Unit = {},
    onToggleLock: () -> Unit
) {
    var page by remember { mutableStateOf(PlayerSettingsPage.ROOT) }
    val activeSource = state.activeSource
    val showQuality = activeSource != null && state.qualityOptions.isNotEmpty()
    val showCaptions = showNativeVideo && (!state.offlineOnly || state.captionTracks.isNotEmpty())
    val showAudioTracks = !state.offlineOnly && showNativeVideo && state.audioTracks.size > 1

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            when (page) {
                PlayerSettingsPage.ROOT -> {
                    SettingsSheetHeader(
                        title = "Playback settings",
                        showBack = false,
                        onBack = {},
                        onClose = onDismiss
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (showQuality) {
                            val qualityValue = state.qualityBadgeLabel.ifBlank {
                                activeSource?.qualityLabel.orEmpty()
                            }
                            PlayerSettingsRow(
                                icon = Icons.Outlined.HighQuality,
                                title = "Quality",
                                value = qualityValue,
                                testTag = "player_settings_quality_row",
                                onClick = { page = PlayerSettingsPage.QUALITY }
                            )
                        }
                        if (showNativeVideo) {
                            PlayerSettingsRow(
                                icon = Icons.Outlined.Speed,
                                title = "Playback speed",
                                value = formatSpeedLabel(state.playbackSpeed),
                                testTag = "player_settings_speed_row",
                                onClick = { page = PlayerSettingsPage.SPEED }
                            )
                        }
                        if (showCaptions) {
                            val captionValue = state.selectedCaptionTrack?.let { track ->
                                if (state.offlineOnly) "${track.label} · cached" else track.label
                            } ?: "Off"
                            PlayerSettingsRow(
                                icon = Icons.Outlined.ClosedCaption,
                                title = "Captions",
                                value = captionValue,
                                testTag = "player_settings_captions_row",
                                onClick = { page = PlayerSettingsPage.CAPTIONS }
                            )
                        }
                        if (showAudioTracks) {
                            val activeAudio = state.audioTracks.firstOrNull {
                                it.id == state.selectedAudioTrackId
                            } ?: state.audioTracks.first()
                            val kindSuffix = when (activeAudio.kind) {
                                AudioTrackKind.DESCRIPTIVE -> " (AD)"
                                AudioTrackKind.DUBBED -> " (Dub)"
                                else -> ""
                            }
                            PlayerSettingsRow(
                                icon = Icons.Outlined.GraphicEq,
                                title = "Audio track",
                                value = activeAudio.label + kindSuffix,
                                testTag = "player_settings_audio_row",
                                onClick = { page = PlayerSettingsPage.AUDIO_TRACK }
                            )
                        }
                        if (showNativeVideo) {
                            val sleepLabel = state.sleepTimerRemainingSeconds?.let { formatSleepCountdown(it) } ?: "Off"
                            PlayerSettingsRow(
                                icon = Icons.Outlined.Bedtime,
                                title = "Sleep timer",
                                value = sleepLabel,
                                testTag = "player_settings_sleep_row",
                                onClick = { page = PlayerSettingsPage.SLEEP_TIMER }
                            )
                            val orientationLabel = when {
                                state.fullscreenOrientationOverride == DefaultScreenOrientation.PORTRAIT -> "Portrait"
                                state.fullscreenOrientationOverride == DefaultScreenOrientation.LANDSCAPE -> "Landscape"
                                state.fullscreenOrientationOverride == DefaultScreenOrientation.AUTO -> "Auto (match video)"
                                state.transientFullscreenOrientation == DefaultScreenOrientation.PORTRAIT -> "Portrait (this session)"
                                state.transientFullscreenOrientation == DefaultScreenOrientation.LANDSCAPE -> "Landscape (this session)"
                                else -> "Default (${state.defaultOrientation.label})"
                            }
                            PlayerSettingsRow(
                                icon = Icons.Outlined.ScreenRotation,
                                title = "Fullscreen orientation",
                                value = orientationLabel,
                                testTag = "player_settings_orientation_row",
                                onClick = { page = PlayerSettingsPage.FULLSCREEN_ORIENTATION }
                            )
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant,
                                thickness = 0.5.dp,
                                modifier = Modifier.padding(vertical = 2.dp)
                            )
                            PlayerSettingsRow(
                                icon = Icons.Outlined.Lock,
                                title = "Lock screen",
                                value = "",
                                showChevron = false,
                                testTag = "player_settings_lock_row",
                                onClick = {
                                    onDismiss()
                                    onToggleLock()
                                }
                            )
                        }
                    }
                }

                PlayerSettingsPage.QUALITY -> {
                    SettingsSheetHeader(
                        title = "Quality",
                        showBack = true,
                        onBack = { page = PlayerSettingsPage.ROOT },
                        onClose = onDismiss
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(state.qualityOptions, key = { it.id }) { option ->
                            val isAdaptiveContainer = activeSource?.contentType == ContentType.DASH ||
                                activeSource?.contentType == ContentType.HLS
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
                                        onDismiss()
                                    }
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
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
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                PlayerSettingsPage.SPEED -> {
                    val speedPresets = remember { listOf(0.5f, 1.0f, 1.25f, 1.5f, 2.0f) }
                    var draftSpeed by remember(state.playbackSpeed) {
                        mutableFloatStateOf(state.playbackSpeed.coerceIn(0.25f, 3.0f))
                    }
                    SettingsSheetHeader(
                        title = "Playback speed",
                        showBack = true,
                        onBack = { page = PlayerSettingsPage.ROOT },
                        onClose = onDismiss
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = formatSpeedLabel(draftSpeed),
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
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
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("speed_grid_picker"),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            speedPresets.forEach { preset ->
                                val selected = abs(draftSpeed - preset) < 0.01f
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(
                                            if (selected) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                        )
                                        .border(
                                            width = 1.dp,
                                            color = if (selected) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.outlineVariant,
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                        .selectable(
                                            selected = selected,
                                            role = Role.RadioButton,
                                            onClick = {
                                                draftSpeed = preset
                                                onSelectSpeed(preset)
                                                onDismiss()
                                            }
                                        )
                                        .padding(horizontal = 2.dp, vertical = 4.dp)
                                        .testTag("speed_chip_${(preset * 100).roundToInt()}"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (abs(preset - 1.0f) < 0.01f) "1×" else formatSpeedLabel(preset),
                                        color = if (selected) MaterialTheme.colorScheme.onPrimary
                                        else MaterialTheme.colorScheme.onSurface,
                                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            IconButton(
                                onClick = {
                                    val clamped = (((draftSpeed - 0.25f) * 20f).roundToInt() / 20f).coerceIn(0.25f, 3.0f)
                                    draftSpeed = clamped
                                    onSelectSpeed(clamped)
                                },
                                enabled = draftSpeed > 0.25f,
                                modifier = Modifier.testTag("speed_decrease_button")
                            ) {
                                Icon(Icons.Filled.Remove, contentDescription = "Decrease speed by 0.25x")
                            }
                            Slider(
                                value = draftSpeed,
                                onValueChange = { raw ->
                                    draftSpeed = ((raw * 20f).roundToInt() / 20f).coerceIn(0.25f, 3.0f)
                                },
                                onValueChangeFinished = { onSelectSpeed(draftSpeed) },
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
                                    val clamped = (((draftSpeed + 0.25f) * 20f).roundToInt() / 20f).coerceIn(0.25f, 3.0f)
                                    draftSpeed = clamped
                                    onSelectSpeed(clamped)
                                },
                                enabled = draftSpeed < 3.0f,
                                modifier = Modifier.testTag("speed_increase_button")
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = "Increase speed by 0.25x")
                            }
                        }
                    }
                }

                PlayerSettingsPage.CAPTIONS -> {
                    SettingsSheetHeader(
                        title = "Captions",
                        showBack = true,
                        onBack = { page = PlayerSettingsPage.ROOT },
                        onClose = onDismiss
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (state.captionLoading) {
                            Text(
                                text = "Loading captions…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        state.captionError?.let { err ->
                            val mapped = remember(state.captionErrorDetail, err) {
                                state.captionErrorDetail ?: AppErrorMapper.fromMessage(
                                    rawMessage = err,
                                    context = ErrorContext.PLAYBACK
                                )
                            }
                            FriendlyErrorCard(
                                error = mapped,
                                compact = true,
                                onRetry = {
                                    if (state.selectedCaptionTrackId != null) onRetryCaptions()
                                    else onRefreshCaptionTracks()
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
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    onSelectCaptionTrack(null)
                                    onDismiss()
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Off",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            if (state.selectedCaptionTrackId == null) {
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = "Captions off",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        state.captionTracks.forEach { track ->
                            val selected = state.selectedCaptionTrackId == track.id
                            val suffix = buildString {
                                if (track.autoGenerated) append(" (auto-generated)")
                                if (state.offlineOnly) append(" · cached")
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
                                    .clickable {
                                        onSelectCaptionTrack(track.id)
                                        onDismiss()
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = track.label + suffix,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.weight(1f)
                                )
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Filled.CheckCircle,
                                        contentDescription = "Selected caption track",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                        if (!state.offlineOnly) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(top = 6.dp)
                            ) {
                                if (state.captionError != null && state.selectedCaptionTrackId != null) {
                                    Button(onClick = onRetryCaptions) {
                                        Text("Retry captions")
                                    }
                                }
                                Button(
                                    onClick = onRefreshCaptionTracks,
                                    enabled = !state.captionRefreshing && !state.detailsLoading,
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                                ) {
                                    Text(if (state.captionRefreshing) "Refreshing…" else "Refresh caption tracks")
                                }
                            }
                        }
                    }
                }

                PlayerSettingsPage.AUDIO_TRACK -> {
                    SettingsSheetHeader(
                        title = "Audio track",
                        showBack = true,
                        onBack = { page = PlayerSettingsPage.ROOT },
                        onClose = onDismiss
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(state.audioTracks, key = { it.id }) { track ->
                            val selected = track.id == state.selectedAudioTrackId
                            val badge = when (track.kind) {
                                AudioTrackKind.ORIGINAL -> "Original"
                                AudioTrackKind.DUBBED -> "Dubbed"
                                AudioTrackKind.DESCRIPTIVE -> "Audio description"
                                AudioTrackKind.STANDARD -> null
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
                                        onSelectAudioTrack(track.id)
                                        onDismiss()
                                    }
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                                    .testTag("audio_track_option_${track.id}"),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = track.label,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground
                                    )
                                    if (badge != null) {
                                        Text(
                                            text = badge,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = HampVidSemantic.colors.foregroundMuted
                                        )
                                    }
                                }
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Filled.CheckCircle,
                                        contentDescription = "Selected audio track",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                PlayerSettingsPage.SLEEP_TIMER -> {
                    val options = remember { listOf<Int?>(null, 15, 30, 45, 60, 90) }
                    val remaining = state.sleepTimerRemainingSeconds
                    SettingsSheetHeader(
                        title = "Sleep timer",
                        showBack = true,
                        onBack = { page = PlayerSettingsPage.ROOT },
                        onClose = onDismiss
                    )
                    if (remaining != null) {
                        Text(
                            text = "Pausing in ${formatSleepCountdown(remaining)}",
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .padding(horizontal = 12.dp, vertical = 2.dp)
                                .testTag("sleep_timer_remaining_label")
                        )
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        options.forEach { minutes ->
                            val isSelected = if (minutes == null) {
                                remaining == null
                            } else {
                                remaining != null && state.sleepTimerSelectedMinutes == minutes
                            }
                            val label = if (minutes == null) "Off" else "$minutes min"
                            val tag = if (minutes == null) "sleep_timer_option_off" else "sleep_timer_option_${minutes}"
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                        else Color.Transparent
                                    )
                                    .clickable(role = Role.Button) {
                                        onSetSleepTimer(minutes)
                                        onDismiss()
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                                    .testTag(tag),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground
                                )
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Filled.CheckCircle,
                                        contentDescription = "Selected sleep timer",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                PlayerSettingsPage.FULLSCREEN_ORIENTATION -> {
                    val options = remember {
                        listOf(
                            null to "Use default",
                            DefaultScreenOrientation.PORTRAIT to "Portrait",
                            DefaultScreenOrientation.LANDSCAPE to "Landscape",
                            DefaultScreenOrientation.AUTO to "Auto (match video)"
                        )
                    }
                    SettingsSheetHeader(
                        title = "Fullscreen orientation",
                        showBack = true,
                        onBack = { page = PlayerSettingsPage.ROOT },
                        onClose = onDismiss
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        val effectiveOption = state.fullscreenOrientationOverride ?: state.transientFullscreenOrientation
                        options.forEach { (option, label) ->
                            val isSelected = effectiveOption == option
                            val tag = "fullscreen_orientation_option_${option?.key ?: "default"}"
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                        else Color.Transparent
                                    )
                                    .clickable(role = Role.Button) {
                                        onSelectFullscreenOrientation(option)
                                        onDismiss()
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                                    .testTag(tag),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground
                                )
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Filled.CheckCircle,
                                        contentDescription = "Selected fullscreen orientation",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatSleepCountdown(totalSeconds: Int): String {
    val safe = totalSeconds.coerceAtLeast(0)
    val mins = safe / 60
    val secs = safe % 60
    return if (mins >= 60) {
        val hours = mins / 60
        val remMins = mins % 60
        "%d:%02d:%02d".format(hours, remMins, secs)
    } else {
        "%02d:%02d".format(mins, secs)
    }
}

@Composable
private fun SettingsSheetHeader(
    title: String,
    showBack: Boolean,
    onBack: () -> Unit,
    onClose: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showBack) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("player_settings_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back to playback settings",
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier
                .weight(1f)
                .padding(start = if (showBack) 2.dp else 4.dp)
        )
        IconButton(onClick = onClose) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = stringResource(R.string.cd_close),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun PlayerSettingsRow(
    icon: ImageVector,
    title: String,
    value: String,
    showChevron: Boolean = true,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.weight(1f)
        )
        if (value.isNotBlank()) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = HampVidSemantic.colors.foregroundMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = if (showChevron) 4.dp else 0.dp)
            )
        }
        if (showChevron) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = HampVidSemantic.colors.foregroundMuted,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
