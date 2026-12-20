package com.hamp.vid.ui.settings

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DataSaverOn
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.HighQuality
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PeopleOutline
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SignalCellularAlt
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hamp.vid.BuildConfig
import com.hamp.vid.R
import com.hamp.vid.data.PlaybackPreferences
import com.hamp.vid.data.db.SubscriptionEntity
import com.hamp.vid.ui.profile.ClearAllDataState
import com.hamp.vid.ui.profile.ProfileSettingsViewModel
import com.hamp.vid.ui.profile.SubscriptionRow
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SettingsBrightness
import androidx.compose.ui.text.font.FontWeight
import com.hamp.vid.data.AppThemeMode
import com.hamp.vid.data.DefaultScreenOrientation
import com.hamp.vid.ui.theme.HampVidSemantic
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun SettingsAccountScreen(
    viewModel: ProfileSettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val authLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        viewModel.handleAuthorizationResult(result.data, result.resultCode)
    }
    val legacySignInLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        viewModel.handleLegacyGoogleSignInResult(activity, result.resultCode, result.data) { req ->
            authLauncher.launch(req)
        }
    }
    var confirmSignOut by remember { mutableStateOf(false) }

    SettingsSubScreenScaffold(
        title = stringResource(R.string.settings_account_title),
        onBack = onBack,
        backButtonTestTag = "settings_account_back_button",
        modifier = modifier
    ) {
        item(key = "account_actions") {
            SettingsSection {
                SettingsRow(
                    icon = when {
                        authState.hasYouTubeScope || authState.isCloudSynced -> Icons.Outlined.CloudDone
                        authState.isSignedIn -> Icons.Outlined.AccountCircle
                        else -> Icons.Outlined.Lock
                    },
                    label = if (authState.isSignedIn) (authState.displayName ?: "Google account") else "Local library only",
                    detail = when {
                        authState.hasYouTubeScope -> authState.email ?: "Cloud backup & YouTube sync active"
                        authState.isCloudSynced -> authState.email ?: "Cloud backup active"
                        authState.isSignedIn -> authState.email ?: "YouTube permission needed"
                        else -> "Sign in for backup & YouTube sync"
                    }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                if (!authState.isSignedIn) {
                    SettingsRow(
                        icon = Icons.Outlined.AccountCircle,
                        label = if (authState.isAuthorizing) "Connecting…" else "Sign in with Google",
                        onClick = if (!authState.isAuthorizing && activity != null) {
                            {
                                viewModel.signInAndAuthorize(
                                    activity = activity,
                                    onResolutionNeeded = { req -> authLauncher.launch(req) },
                                    onLegacySignInNeeded = { intent -> legacySignInLauncher.launch(intent) }
                                )
                            }
                        } else null,
                        showProgress = authState.isAuthorizing,
                        testTag = "settings_google_signin_row"
                    )
                } else {
                    if (!authState.hasYouTubeScope) {
                        SettingsRow(
                            icon = Icons.Outlined.Sync,
                            label = if (authState.isAuthorizing) "Authorizing…" else "Authorize YouTube",
                            detail = "Sync subscriptions and playlists",
                            onClick = if (!authState.isAuthorizing && activity != null) {
                                {
                                    viewModel.authorizeYouTube(activity) { req ->
                                        authLauncher.launch(req)
                                    }
                                }
                            } else null,
                            showProgress = authState.isAuthorizing,
                            testTag = "settings_authorize_youtube_row"
                        )
                    } else {
                        SettingsRow(
                            icon = Icons.Outlined.Sync,
                            label = if (authState.isSyncing) "Syncing…" else "Sync now",
                            detail = authState.statusMessage ?: "Refresh subscriptions & playlists",
                            onClick = if (!authState.isSyncing) ({ viewModel.syncNow() }) else null,
                            showProgress = authState.isSyncing,
                            testTag = "settings_sync_youtube_row"
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                    SettingsRow(
                        icon = Icons.AutoMirrored.Filled.Logout,
                        label = "Sign out",
                        detail = "Keep local playlists and history",
                        onClick = { confirmSignOut = true },
                        destructive = true,
                        testTag = "settings_sign_out_row"
                    )
                }
            }
        }
        authState.statusMessage?.let { msg ->
            item(key = "account_status") {
                val isNeutralStatus = msg.contains("cancelled", ignoreCase = true) ||
                    msg.contains("signed out", ignoreCase = true)
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isNeutralStatus) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        HampVidSemantic.colors.success
                    },
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }
        authState.nonBlockingNotice?.let { notice ->
            item(key = "account_notice") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                        .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp)
                        .testTag("settings_account_notice"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { viewModel.dismissAuthNotice() },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("settings_dismiss_notice_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.cd_close),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
        authState.errorMessage?.let { err ->
            item(key = "account_error") {
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = HampVidSemantic.colors.destructive,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }
    }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Sign out of Google?") },
            text = { Text("Synced YouTube data will be cleared from cache. Local playlists and history stay on this device.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.signOut()
                        confirmSignOut = false
                    }
                ) {
                    Text("Sign out", color = HampVidSemantic.colors.destructive)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") }
            }
        )
    }
}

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
    val showSearchSuggestions by viewModel.showSearchSuggestions.collectAsStateWithLifecycle()
    val showRelatedContent by viewModel.showRelatedContent.collectAsStateWithLifecycle()
    val showSubscriptionBadges by viewModel.showSubscriptionBadges.collectAsStateWithLifecycle()
    var showQualityDialog by remember { mutableStateOf(false) }
    var showOrientationDialog by remember { mutableStateOf(false) }
    val context = LocalContext.current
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
                    detail = "Floating window when leaving the app",
                    checked = autoEnterPipEnabled,
                    onCheckedChange = { viewModel.setAutoEnterPip(it) },
                    testTag = "settings_pip_switch"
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
}

@Composable
fun SettingsStorageScreen(
    viewModel: ProfileSettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val history by viewModel.history.collectAsStateWithLifecycle()
    val storageUsedMB by viewModel.storageUsedMB.collectAsStateWithLifecycle()
    val clearAllState by viewModel.clearAllState.collectAsStateWithLifecycle()
    val allowMobileDataDownloads by viewModel.allowMobileDataDownloads.collectAsStateWithLifecycle()
    val maxWifiDownloads by viewModel.maxWifiDownloads.collectAsStateWithLifecycle()
    val maxCellularDownloads by viewModel.maxCellularDownloads.collectAsStateWithLifecycle()
    val downloadSpeedLimitKbps by viewModel.downloadSpeedLimitKbps.collectAsStateWithLifecycle()
    val dataSaverMode by viewModel.dataSaverMode.collectAsStateWithLifecycle()
    val backupBusy by viewModel.backupBusy.collectAsStateWithLifecycle()
    val backupStatusMessage by viewModel.backupStatusMessage.collectAsStateWithLifecycle()
    val backupErrorMessage by viewModel.backupErrorMessage.collectAsStateWithLifecycle()
    val pendingBackupImport by viewModel.pendingBackupImport.collectAsStateWithLifecycle()

    val context = LocalContext.current
    var confirmClearHistory by remember { mutableStateOf(false) }
    var confirmClearAll by remember { mutableStateOf(false) }
    var showConcurrencyDialog by remember { mutableStateOf(false) }
    var showSpeedLimitDialog by remember { mutableStateOf(false) }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { targetUri ->
        if (targetUri != null) {
            viewModel.exportBackupToUri(context, targetUri)
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { sourceUri ->
        if (sourceUri != null) {
            viewModel.previewBackupImportFromUri(context, sourceUri)
        }
    }

    SettingsSubScreenScaffold(
        title = stringResource(R.string.settings_storage_title),
        onBack = onBack,
        backButtonTestTag = "settings_storage_back_button",
        modifier = modifier
    ) {
        val isClearing = clearAllState is ClearAllDataState.InProgress
        item(key = "download_controls_section") {
            SettingsSection(title = "DOWNLOADS") {
                SettingsRow(
                    icon = Icons.Outlined.Tune,
                    label = "Max download tasks",
                    detail = "Wi-Fi: $maxWifiDownloads · Mobile data: $maxCellularDownloads",
                    onClick = { showConcurrencyDialog = true },
                    testTag = "settings_max_downloads_row"
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                SettingsRow(
                    icon = Icons.Outlined.Speed,
                    label = "Download speed limit",
                    value = PlaybackPreferences.speedLimitLabel(downloadSpeedLimitKbps),
                    detail = "Caps combined download bandwidth",
                    onClick = { showSpeedLimitDialog = true },
                    testTag = "settings_speed_limit_row"
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                SettingsToggleRow(
                    icon = Icons.Outlined.SignalCellularAlt,
                    label = "Download via mobile data",
                    detail = if (allowMobileDataDownloads) "Uses Wi-Fi or cellular data" else "Downloads wait for Wi-Fi",
                    checked = allowMobileDataDownloads,
                    onCheckedChange = { viewModel.setAllowMobileDataDownloads(it) },
                    testTag = "settings_mobile_data_downloads_toggle"
                )
            }
        }
        item(key = "data_saver_section") {
            SettingsSection(title = "DATA SAVER") {
                SettingsToggleRow(
                    icon = Icons.Outlined.DataSaverOn,
                    label = "Data-saver mode",
                    detail = "Skip remote thumbnails & avatars on mobile data",
                    checked = dataSaverMode,
                    onCheckedChange = { viewModel.setDataSaverMode(it) },
                    testTag = "settings_data_saver_toggle"
                )
            }
        }
        item(key = "backup_restore_section") {
            SettingsSection(title = "BACKUP & RESTORE") {
                SettingsRow(
                    icon = Icons.Outlined.FileUpload,
                    label = "Export local backup",
                    detail = "Save playlists, subscriptions, likes & history as JSON",
                    onClick = if (!backupBusy && !isClearing) {
                        {
                            val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                            exportBackupLauncher.launch("hampvid-backup-$stamp.json")
                        }
                    } else null,
                    showProgress = backupBusy,
                    dimmed = isClearing,
                    testTag = "settings_export_backup_row"
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                SettingsRow(
                    icon = Icons.Outlined.FileDownload,
                    label = "Import local backup",
                    detail = "Merge a JSON backup without erasing current items",
                    onClick = if (!backupBusy && !isClearing) {
                        { importBackupLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
                    } else null,
                    dimmed = isClearing || backupBusy,
                    testTag = "settings_import_backup_row"
                )
            }
        }
        backupStatusMessage?.let { msg ->
            item(key = "backup_status_msg") {
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = HampVidSemantic.colors.success,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }
        backupErrorMessage?.let { err ->
            item(key = "backup_error_msg") {
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = HampVidSemantic.colors.destructive,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }
        item(key = "storage_usage") {
            SettingsSection(title = "STORAGE") {
                SettingsRow(
                    icon = Icons.Outlined.CloudDownload,
                    label = "Offline downloads",
                    value = storageUsedMB?.let { String.format(Locale.US, "%.1f MB", it) } ?: "—",
                    detail = "Saved files on this device"
                )
            }
        }
        item(key = "storage_actions") {
            SettingsSection(title = "MANAGE DATA") {
                SettingsRow(
                    icon = Icons.Outlined.History,
                    label = "Clear watch history",
                    value = history.size.toString(),
                    detail = "Keeps saved videos and playlists",
                    onClick = if (history.isNotEmpty() && !isClearing) ({ confirmClearHistory = true }) else null,
                    dimmed = history.isEmpty() || isClearing,
                    testTag = "settings_clear_history_row"
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                SettingsRow(
                    icon = Icons.Outlined.DeleteOutline,
                    label = if (isClearing) "Clearing data…" else "Clear all HampVid data",
                    detail = "Deletes likes, saves, playlists, history & files",
                    onClick = if (!isClearing) ({ confirmClearAll = true }) else null,
                    dimmed = isClearing,
                    destructive = true,
                    showProgress = isClearing,
                    testTag = "settings_clear_all_row"
                )
            }
        }
    }

    if (showConcurrencyDialog) {
        var wifiDraft by remember(maxWifiDownloads) { mutableStateOf(maxWifiDownloads.toFloat()) }
        var cellDraft by remember(maxCellularDownloads) { mutableStateOf(maxCellularDownloads.toFloat()) }
        AlertDialog(
            onDismissRequest = { showConcurrencyDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Max download tasks") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column {
                        Text(
                            text = "Wi-Fi: ${wifiDraft.roundToInt()} ${if (wifiDraft.roundToInt() == 1) "task" else "tasks"}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Slider(
                            value = wifiDraft,
                            onValueChange = { wifiDraft = it },
                            valueRange = 1f..4f,
                            steps = 2,
                            modifier = Modifier.testTag("settings_wifi_tasks_slider")
                        )
                    }
                    Column {
                        Text(
                            text = "Mobile data: ${cellDraft.roundToInt()} ${if (cellDraft.roundToInt() == 1) "task" else "tasks"}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Slider(
                            value = cellDraft,
                            onValueChange = { cellDraft = it },
                            valueRange = 1f..4f,
                            steps = 2,
                            modifier = Modifier.testTag("settings_cellular_tasks_slider")
                        )
                    }
                    Text(
                        text = "Higher concurrency may slow down your device on slower storage or networks.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.setMaxWifiDownloads(wifiDraft.roundToInt())
                        viewModel.setMaxCellularDownloads(cellDraft.roundToInt())
                        showConcurrencyDialog = false
                    },
                    modifier = Modifier.testTag("settings_max_downloads_save_button")
                ) {
                    Text("Save", color = MaterialTheme.colorScheme.primary)
                }
            },
            dismissButton = {
                TextButton(onClick = { showConcurrencyDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showSpeedLimitDialog) {
        AlertDialog(
            onDismissRequest = { showSpeedLimitDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Download speed limit") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    PlaybackPreferences.SPEED_LIMIT_OPTIONS_KBPS.forEach { kbps ->
                        val selected = downloadSpeedLimitKbps == kbps
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = {
                                        viewModel.setDownloadSpeedLimitKbps(kbps)
                                        showSpeedLimitDialog = false
                                    }
                                )
                                .testTag("settings_speed_limit_option_$kbps")
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = null
                            )
                            Text(
                                text = PlaybackPreferences.speedLimitLabel(kbps),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSpeedLimitDialog = false }) {
                    Text(stringResource(R.string.cd_close))
                }
            }
        )
    }

    pendingBackupImport?.let { payload ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissPendingBackupImport() },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Import backup?") },
            text = {
                Text(
                    "Found ${payload.playlists.size} playlists, ${payload.subscriptions.size} subscriptions, " +
                        "${payload.likes.size} likes, ${payload.saves.size} saves, and ${payload.history.size} history items. " +
                        "Existing local data will be kept and merged."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { viewModel.confirmBackupImport() },
                    modifier = Modifier.testTag("settings_confirm_import_backup_button")
                ) {
                    Text("Merge backup", color = MaterialTheme.colorScheme.primary)
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissPendingBackupImport() }) { Text("Cancel") }
            }
        )
    }

    if (confirmClearHistory) {
        AlertDialog(
            onDismissRequest = { confirmClearHistory = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Clear watch history?") },
            text = { Text("Removes recent history from this device. Saved videos, playlists, and subscriptions remain.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearHistory()
                        confirmClearHistory = false
                    }
                ) {
                    Text("Clear history", color = HampVidSemantic.colors.destructive)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearHistory = false }) { Text("Cancel") }
            }
        )
    }

    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Clear all HampVid data?") },
            text = { Text("Permanently removes likes, saves, playlists, watch history, subscriptions, and downloads (plus Cloud Backup when signed in).") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearAllLocalData(localOnlyFallback = false)
                        confirmClearAll = false
                    }
                ) {
                    Text("Clear all data", color = HampVidSemantic.colors.destructive)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearAll = false }) { Text("Cancel") }
            }
        )
    }

    val cloudDeleteFailure = clearAllState as? ClearAllDataState.CloudDeleteFailed
    if (cloudDeleteFailure != null) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissClearAllFailure() },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Could not delete Cloud Backup") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Cloud Backup could not be reached (${cloudDeleteFailure.message}). Sign-out was paused so your remote backup is not orphaned.")
                    Text(
                        "Retry when back online, or clear this device locally only.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = { viewModel.clearAllLocalData(localOnlyFallback = true) },
                        modifier = Modifier.testTag("settings_clear_local_only_button")
                    ) {
                        Text("Sign out locally", color = HampVidSemantic.colors.destructive)
                    }
                    TextButton(
                        onClick = { viewModel.clearAllLocalData(localOnlyFallback = false) },
                        modifier = Modifier.testTag("settings_retry_cloud_clear_button")
                    ) {
                        Text("Retry", color = MaterialTheme.colorScheme.primary)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissClearAllFailure() }) { Text("Cancel") }
            }
        )
    }
}

@Composable
fun SettingsSubscriptionsScreen(
    viewModel: ProfileSettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val subscriptions by viewModel.subscriptions.collectAsStateWithLifecycle()
    val showSubscriptionBadges by viewModel.showSubscriptionBadges.collectAsStateWithLifecycle()
    val subscriptionStatuses by viewModel.subscriptionStatuses.collectAsStateWithLifecycle()
    val checkingUpdates by viewModel.checkingSubscriptionUpdates.collectAsStateWithLifecycle()
    val checkMessage by viewModel.subscriptionCheckMessage.collectAsStateWithLifecycle()
    var unsubscribeTarget by remember { mutableStateOf<SubscriptionEntity?>(null) }
    val unreadCount = if (showSubscriptionBadges) {
        subscriptions.count { subscriptionStatuses[it.channelId]?.hasNewVideo == true }
    } else 0

    SettingsSubScreenScaffold(
        title = stringResource(R.string.settings_subscriptions_title),
        onBack = onBack,
        backButtonTestTag = "settings_subscriptions_back_button",
        modifier = modifier
    ) {
        if (subscriptions.isEmpty()) {
            item(key = "subscriptions_empty") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp, horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.PeopleOutline,
                        contentDescription = null,
                        tint = HampVidSemantic.colors.foregroundMuted,
                        modifier = Modifier.size(36.dp)
                    )
                    Text(
                        text = "No subscriptions yet",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "Subscribe to any channel while watching a video to manage it here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            item(key = "subscriptions_actions") {
                SettingsSection {
                    SettingsRow(
                        icon = Icons.Outlined.Refresh,
                        label = if (checkingUpdates) "Checking uploads…" else "Check new uploads",
                        detail = checkMessage ?: "Check subscribed channels for newer videos",
                        onClick = if (!checkingUpdates) ({ viewModel.checkSubscriptionsForNewVideos() }) else null,
                        showProgress = checkingUpdates,
                        testTag = "settings_check_subscription_uploads_row"
                    )
                    if (unreadCount > 0) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                        SettingsRow(
                            icon = Icons.Outlined.NotificationsActive,
                            label = "Mark all seen",
                            detail = "$unreadCount channel${if (unreadCount == 1) "" else "s"} with new uploads",
                            onClick = { viewModel.markAllSubscriptionsSeen() },
                            testTag = "settings_mark_all_subscriptions_seen_row"
                        )
                    }
                }
            }
            item(key = "subscriptions_list") {
                SettingsSection {
                    subscriptions.forEachIndexed { idx, sub ->
                        val hasNew = showSubscriptionBadges && subscriptionStatuses[sub.channelId]?.hasNewVideo == true
                        SubscriptionRow(
                            sub = sub,
                            actionLabel = "Unsubscribe",
                            isDestructiveStyle = true,
                            hasNewBadge = hasNew,
                            onRowClick = if (hasNew) ({ viewModel.markChannelSeen(sub.channelId) }) else null,
                            onAction = { unsubscribeTarget = sub }
                        )
                        if (idx < subscriptions.lastIndex) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                        }
                    }
                }
            }
        }
    }

    unsubscribeTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { unsubscribeTarget = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Unsubscribe") },
            text = { Text("Unsubscribe from ${target.name}?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.unsubscribe(target.channelId, target.name)
                        unsubscribeTarget = null
                    }
                ) {
                    Text("Unsubscribe", color = HampVidSemantic.colors.destructive)
                }
            },
            dismissButton = {
                TextButton(onClick = { unsubscribeTarget = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
fun SettingsAboutScreen(
    viewModel: ProfileSettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val authState by viewModel.authState.collectAsStateWithLifecycle()

    SettingsSubScreenScaffold(
        title = stringResource(R.string.settings_about_title),
        onBack = onBack,
        backButtonTestTag = "settings_about_back_button",
        modifier = modifier
    ) {
        item(key = "privacy_about_section") {
            SettingsSection {
                SettingsRow(
                    icon = Icons.Outlined.Security,
                    label = "Privacy",
                    value = when {
                        authState.hasYouTubeScope -> "Cloud & YouTube"
                        authState.isCloudSynced -> "Private cloud"
                        authState.isSignedIn -> "Signed in"
                        else -> "On-device"
                    },
                    detail = "No account required. Sync runs only if you sign in."
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                SettingsRow(
                    icon = Icons.Outlined.PhoneAndroid,
                    label = "Local storage",
                    detail = "Likes, saves, playlists, downloads & history stay on this device."
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                SettingsRow(
                    icon = Icons.Outlined.Info,
                    label = "Version",
                    value = BuildConfig.VERSION_NAME
                )
            }
        }
    }
}

@Composable
fun SettingsAppearanceScreen(
    viewModel: ProfileSettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()

    SettingsSubScreenScaffold(
        title = stringResource(R.string.settings_appearance_title),
        onBack = onBack,
        backButtonTestTag = "settings_appearance_back_button",
        modifier = modifier
    ) {
        item(key = "theme_preview_card") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "LIVE PREVIEW",
                    style = MaterialTheme.typography.labelSmall,
                    color = HampVidSemantic.colors.foregroundMuted
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    androidx.compose.foundation.layout.Box(
                        modifier = Modifier
                            .size(width = 76.dp, height = 46.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.PlayCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "HampVid",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "Currently showing ${if (HampVidSemantic.colors.isDark) "dark" else "light"} surfaces",
                            style = MaterialTheme.typography.labelMedium,
                            color = HampVidSemantic.colors.foregroundMuted
                        )
                    }
                    androidx.compose.foundation.layout.Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = if (HampVidSemantic.colors.isDark) "Dark" else "Light",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }
        }

        item(key = "app_theme_options") {
            SettingsSection(title = "APP THEME") {
                AppThemeMode.entries.forEachIndexed { index, mode ->
                    if (index > 0) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                    }
                    val selected = themeMode == mode
                    val icon = when (mode) {
                        AppThemeMode.SYSTEM -> Icons.Outlined.SettingsBrightness
                        AppThemeMode.LIGHT -> Icons.Outlined.LightMode
                        AppThemeMode.DARK -> Icons.Outlined.DarkMode
                    }
                    val detail = when (mode) {
                        AppThemeMode.SYSTEM -> "Matches your device display setting"
                        AppThemeMode.LIGHT -> "Crisp light surfaces with high-contrast text"
                        AppThemeMode.DARK -> "Deep dark surfaces for low-light viewing"
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 58.dp)
                            .selectable(
                                selected = selected,
                                role = Role.RadioButton,
                                onClick = { viewModel.setThemeMode(mode) }
                            )
                            .testTag("settings_theme_option_${mode.key}")
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        androidx.compose.foundation.layout.Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = if (selected) MaterialTheme.colorScheme.primary else HampVidSemantic.colors.foregroundMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = detail,
                                style = MaterialTheme.typography.labelMedium,
                                color = HampVidSemantic.colors.foregroundMuted
                            )
                        }
                        RadioButton(
                            selected = selected,
                            onClick = null
                        )
                    }
                }
            }
        }
    }
}

private tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
