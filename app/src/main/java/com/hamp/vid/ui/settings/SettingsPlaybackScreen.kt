package com.hamp.vid.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.outlined.AccessibilityNew
import androidx.compose.material.icons.outlined.DataSaverOn
import androidx.compose.material.icons.outlined.FastForward
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.HighQuality
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.text.font.FontWeight
import kotlin.math.abs
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hamp.vid.R
import com.hamp.vid.data.DefaultScreenOrientation
import com.hamp.vid.data.PlaybackPreferences
import com.hamp.vid.ui.player.isPipPermissionAllowed
import com.hamp.vid.ui.player.isPipSupported
import com.hamp.vid.ui.player.openPipSettings
import com.hamp.vid.ui.profile.ProfileSettingsViewModel

@Composable
fun SettingsPlaybackScreen(
    viewModel: ProfileSettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val autoplayNextEnabled by viewModel.autoplayNextEnabled.collectAsStateWithLifecycle()
    val backgroundPlaybackEnabled by viewModel.backgroundPlaybackEnabled.collectAsStateWithLifecycle()
    val autoEnterPipEnabled by viewModel.autoEnterPipEnabled.collectAsStateWithLifecycle()
    val maxAutoQualityHeight by viewModel.maxAutoQualityHeight.collectAsStateWithLifecycle()
    val defaultOrientation by viewModel.defaultOrientation.collectAsStateWithLifecycle()
    val autoFullscreen by viewModel.autoFullscreen.collectAsStateWithLifecycle()
    val holdSpeed by viewModel.holdSpeed.collectAsStateWithLifecycle()
    val seekIntervalSeconds by viewModel.seekIntervalSeconds.collectAsStateWithLifecycle()
    val accessibilityPlayerEnabled by viewModel.accessibilityPlayerEnabled.collectAsStateWithLifecycle()
    val controlsTimeoutSeconds by viewModel.controlsTimeoutSeconds.collectAsStateWithLifecycle()
    val dataSaverMode by viewModel.dataSaverMode.collectAsStateWithLifecycle()
    val showSearchSuggestions by viewModel.showSearchSuggestions.collectAsStateWithLifecycle()
    val showRelatedContent by viewModel.showRelatedContent.collectAsStateWithLifecycle()
    val showSubscriptionBadges by viewModel.showSubscriptionBadges.collectAsStateWithLifecycle()
    var showQualityDialog by remember { mutableStateOf(false) }
    var showOrientationDialog by remember { mutableStateOf(false) }
    var showHoldSpeedDialog by remember { mutableStateOf(false) }
    var showSeekIntervalDialog by remember { mutableStateOf(false) }
    var showTimeoutDialog by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val pipSupported = remember(context) { context.isPipSupported() }
    var pipPermissionAllowed by remember(context, pipSupported) {
        mutableStateOf(if (pipSupported) context.isPipPermissionAllowed() else false)
    }
    DisposableEffect(lifecycleOwner, context, pipSupported) {
        if (!pipSupported) return@DisposableEffect onDispose {}
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                pipPermissionAllowed = context.isPipPermissionAllowed()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* Background playback still functions without notification permission */ }

    SettingsSubScreenScaffold(
        title = stringResource(R.string.settings_playback_title),
        onBack = onBack,
        backButtonTestTag = "settings_playback_back_button",
        modifier = modifier
    ) {
        item(key = "playback_toggles") {
            SettingsSection(title = "BEHAVIOR") {
                SettingsToggleRow(
                    icon = Icons.Outlined.PlayCircle,
                    label = "Autoplay next video",
                    detail = "5-second countdown after a video ends",
                    checked = autoplayNextEnabled,
                    onCheckedChange = { viewModel.setAutoplayNext(it) },
                    testTag = "settings_autoplay_switch"
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                SettingsToggleRow(
                    icon = Icons.Outlined.Headphones,
                    label = "Background playback",
                    detail = "Keep audio playing when switching apps",
                    checked = backgroundPlaybackEnabled,
                    onCheckedChange = { enabled ->
                        viewModel.setBackgroundPlayback(enabled)
                        if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.POST_NOTIFICATIONS
                            ) == PackageManager.PERMISSION_GRANTED
                            if (!granted) {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                    },
                    testTag = "settings_background_playback_switch"
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                SettingsToggleRow(
                    icon = Icons.Outlined.PictureInPictureAlt,
                    label = "Picture-in-Picture",
                    detail = if (pipSupported) {
                        "Floating window when leaving the app"
                    } else {
                        "Not supported on this device"
                    },
                    checked = autoEnterPipEnabled && pipSupported,
                    onCheckedChange = { if (pipSupported) viewModel.setAutoEnterPip(it) },
                    testTag = "settings_pip_switch"
                )
                if (pipSupported && autoEnterPipEnabled && !pipPermissionAllowed) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                    SettingsRow(
                        icon = Icons.Outlined.WarningAmber,
                        label = "System PiP permission disabled",
                        value = "Open settings",
                        detail = "Allow HampVid to float over other apps",
                        onClick = { context.openPipSettings() },
                        testTag = "settings_pip_permission_row"
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                SettingsRow(
                    icon = Icons.Outlined.Speed,
                    label = "Press-and-hold speed",
                    value = PlaybackPreferences.formatHoldSpeedLabel(holdSpeed),
                    detail = "Temporary speed while holding anywhere on the video",
                    onClick = { showHoldSpeedDialog = true },
                    testTag = "settings_hold_speed_row"
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                SettingsRow(
                    icon = Icons.Outlined.FastForward,
                    label = "Double-tap to seek",
                    value = PlaybackPreferences.formatSecondsLabel(seekIntervalSeconds),
                    detail = "Jump interval for double-tap, buttons, and PiP skip",
                    onClick = { showSeekIntervalDialog = true },
                    testTag = "settings_seek_interval_row"
                )
            }
        }
        item(key = "playback_quality") {
            SettingsSection(title = "QUALITY") {
                SettingsRow(
                    icon = Icons.Outlined.HighQuality,
                    label = stringResource(R.string.settings_max_auto_quality_title),
                    value = PlaybackPreferences.maxAutoHeightLabel(maxAutoQualityHeight),
                    detail = stringResource(R.string.settings_max_auto_quality_detail),
                    onClick = { showQualityDialog = true },
                    testTag = "settings_max_auto_quality_row"
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                SettingsToggleRow(
                    icon = Icons.Outlined.DataSaverOn,
                    label = "Data-saver mode",
                    detail = "Cap auto quality to 480p & skip thumbnails on mobile data",
                    checked = dataSaverMode,
                    onCheckedChange = { viewModel.setDataSaverMode(it) },
                    testTag = "settings_playback_data_saver_toggle"
                )
            }
        }
        item(key = "playback_accessibility") {
            SettingsSection(title = "ACCESSIBILITY") {
                SettingsToggleRow(
                    icon = Icons.Outlined.AccessibilityNew,
                    label = "Accessibility player",
                    detail = "Keep player controls visible until you tap to hide them",
                    checked = accessibilityPlayerEnabled,
                    onCheckedChange = { viewModel.setAccessibilityPlayerEnabled(it) },
                    testTag = "settings_accessibility_player_switch"
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                SettingsRow(
                    icon = Icons.Outlined.Timer,
                    label = "Hide player controls",
                    value = if (accessibilityPlayerEnabled) {
                        "Manual"
                    } else {
                        PlaybackPreferences.formatSecondsLabel(controlsTimeoutSeconds)
                    },
                    detail = if (accessibilityPlayerEnabled) {
                        "Disabled while Accessibility player is on"
                    } else {
                        "Auto-hide delay while video is playing"
                    },
                    onClick = if (!accessibilityPlayerEnabled) {
                        { showTimeoutDialog = true }
                    } else null,
                    dimmed = accessibilityPlayerEnabled,
                    testTag = "settings_controls_timeout_row"
                )
            }
        }
        item(key = "playback_display") {
            SettingsSection(title = "DISPLAY") {
                SettingsRow(
                    icon = Icons.Outlined.ScreenRotation,
                    label = "Default screen orientation",
                    value = defaultOrientation.label,
                    detail = "Orientation used when opening the player",
                    onClick = { showOrientationDialog = true },
                    testTag = "settings_default_orientation_row"
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                SettingsToggleRow(
                    icon = Icons.Outlined.Fullscreen,
                    label = "Auto-fullscreen",
                    detail = "Opens videos fullscreen and hides the manual toggle",
                    checked = autoFullscreen,
                    onCheckedChange = { viewModel.setAutoFullscreen(it) },
                    testTag = "settings_auto_fullscreen_switch"
                )
            }
        }
        item(key = "playback_experience") {
            SettingsSection(title = "EXPERIENCE") {
                SettingsToggleRow(
                    icon = Icons.Outlined.Search,
                    label = "Search suggestions",
                    detail = "Show live autocomplete queries while typing",
                    checked = showSearchSuggestions,
                    onCheckedChange = { viewModel.setShowSearchSuggestions(it) },
                    testTag = "settings_search_suggestions_switch"
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                SettingsToggleRow(
                    icon = Icons.AutoMirrored.Outlined.PlaylistPlay,
                    label = "Related videos",
                    detail = "Show Up Next suggestions below the player",
                    checked = showRelatedContent,
                    onCheckedChange = { viewModel.setShowRelatedContent(it) },
                    testTag = "settings_related_content_switch"
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                SettingsToggleRow(
                    icon = Icons.Outlined.NotificationsActive,
                    label = "New-video subscription badges",
                    detail = "Highlight subscribed channels with unseen uploads",
                    checked = showSubscriptionBadges,
                    onCheckedChange = { viewModel.setShowSubscriptionBadges(it) },
                    testTag = "settings_subscription_badges_switch"
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                SettingsRow(
                    icon = Icons.Outlined.TouchApp,
                    label = "Replay gesture guide",
                    value = "Reset",
                    detail = "Show the 4-step swipe, double-tap, hold, and pinch tips on your next video",
                    onClick = {
                        viewModel.replayGestureTutorial()
                        android.widget.Toast.makeText(
                            context,
                            "Gesture guide will show on your next video",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    },
                    testTag = "settings_replay_gesture_guide_row"
                )
            }
        }
    }

    if (showOrientationDialog) {
        AlertDialog(
            onDismissRequest = { showOrientationDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Default screen orientation") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    DefaultScreenOrientation.entries.forEach { option ->
                        val selected = defaultOrientation == option
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = {
                                        viewModel.setDefaultOrientation(option)
                                        showOrientationDialog = false
                                    }
                                )
                                .testTag("settings_orientation_option_${option.key}")
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = null
                            )
                            Text(
                                text = option.label,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showOrientationDialog = false }) {
                    Text(stringResource(R.string.cd_close))
                }
            }
        )
    }

    if (showQualityDialog) {
        AlertDialog(
            onDismissRequest = { showQualityDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text(stringResource(R.string.settings_max_auto_quality_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    PlaybackPreferences.MAX_AUTO_QUALITY_OPTIONS.forEach { optionHeight ->
                        val selected = maxAutoQualityHeight == optionHeight
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = {
                                        viewModel.setMaxAutoQualityHeight(optionHeight)
                                        showQualityDialog = false
                                    }
                                )
                                .testTag("max_auto_quality_option_$optionHeight")
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = null
                            )
                            Text(
                                text = PlaybackPreferences.maxAutoHeightLabel(optionHeight),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showQualityDialog = false }) {
                    Text(stringResource(R.string.cd_close))
                }
            }
        )
    }

    if (showHoldSpeedDialog) {
        var draftHoldSpeed by remember(showHoldSpeedDialog, holdSpeed) {
            mutableFloatStateOf(PlaybackPreferences.sanitizeHoldSpeed(holdSpeed))
        }
        val presetRows = remember { PlaybackPreferences.HOLD_SPEED_PRESETS.chunked(3) }
        AlertDialog(
            onDismissRequest = { showHoldSpeedDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Press-and-hold speed") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = PlaybackPreferences.formatHoldSpeedLabel(draftHoldSpeed),
                            style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        TextButton(
                            onClick = {
                                draftHoldSpeed = PlaybackPreferences.DEFAULT_HOLD_SPEED
                                viewModel.setHoldSpeed(PlaybackPreferences.DEFAULT_HOLD_SPEED)
                            },
                            enabled = abs(draftHoldSpeed - PlaybackPreferences.DEFAULT_HOLD_SPEED) >= 0.01f,
                            modifier = Modifier.testTag("settings_hold_speed_reset")
                        ) {
                            Text("Default (2×)")
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        presetRows.forEach { rowPresets ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                rowPresets.forEach { preset ->
                                    val selected = abs(draftHoldSpeed - preset) < 0.01f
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
                                                    draftHoldSpeed = preset
                                                    viewModel.setHoldSpeed(preset)
                                                }
                                            )
                                            .padding(horizontal = 4.dp, vertical = 8.dp)
                                            .testTag("settings_hold_speed_option_${(preset * 100).toInt()}"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = PlaybackPreferences.formatHoldSpeedLabel(preset),
                                            color = if (selected) MaterialTheme.colorScheme.onPrimary
                                            else MaterialTheme.colorScheme.onSurface,
                                            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Slider(
                        value = draftHoldSpeed,
                        onValueChange = { raw ->
                            draftHoldSpeed = PlaybackPreferences.sanitizeHoldSpeed(raw)
                        },
                        onValueChangeFinished = {
                            viewModel.setHoldSpeed(draftHoldSpeed)
                        },
                        valueRange = PlaybackPreferences.MIN_HOLD_SPEED..PlaybackPreferences.MAX_HOLD_SPEED,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_hold_speed_slider")
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.setHoldSpeed(draftHoldSpeed)
                        showHoldSpeedDialog = false
                    }
                ) {
                    Text("Done")
                }
            }
        )
    }

    if (showSeekIntervalDialog) {
        AlertDialog(
            onDismissRequest = { showSeekIntervalDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Double-tap to seek") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    PlaybackPreferences.SEEK_INTERVAL_OPTIONS_SECONDS.forEach { seconds ->
                        val selected = seekIntervalSeconds == seconds
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = {
                                        viewModel.setSeekIntervalSeconds(seconds)
                                        showSeekIntervalDialog = false
                                    }
                                )
                                .testTag("settings_seek_interval_option_$seconds")
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Text(
                                text = "$seconds seconds",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSeekIntervalDialog = false }) {
                    Text(stringResource(R.string.cd_close))
                }
            }
        )
    }

    if (showTimeoutDialog) {
        AlertDialog(
            onDismissRequest = { showTimeoutDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Hide player controls") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    PlaybackPreferences.CONTROLS_TIMEOUT_OPTIONS_SECONDS.forEach { seconds ->
                        val selected = controlsTimeoutSeconds == seconds
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = {
                                        viewModel.setControlsTimeoutSeconds(seconds)
                                        showTimeoutDialog = false
                                    }
                                )
                                .testTag("settings_controls_timeout_option_$seconds")
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Text(
                                text = "$seconds seconds",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showTimeoutDialog = false }) {
                    Text(stringResource(R.string.cd_close))
                }
            }
        )
    }
}
