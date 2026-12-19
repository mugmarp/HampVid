package com.hamp.vid.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PeopleOutline
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hamp.vid.BuildConfig
import com.hamp.vid.R
import com.hamp.vid.data.db.SubscriptionEntity
import com.hamp.vid.ui.profile.ClearAllDataState
import com.hamp.vid.ui.profile.ProfileSettingsViewModel
import com.hamp.vid.ui.profile.SubscriptionsModalSheet
import com.hamp.vid.ui.theme.HampVidColors

@Composable
fun SettingsScreen(
    viewModel: ProfileSettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    val clearAllState by viewModel.clearAllState.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val subscriptions by viewModel.subscriptions.collectAsStateWithLifecycle()
    val autoplayNextEnabled by viewModel.autoplayNextEnabled.collectAsStateWithLifecycle()
    val backgroundPlaybackEnabled by viewModel.backgroundPlaybackEnabled.collectAsStateWithLifecycle()
    val autoEnterPipEnabled by viewModel.autoEnterPipEnabled.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* Background playback continues to work cleanly even if user declines notification permission */ }

    var confirmClearHistory by remember { mutableStateOf(false) }
    var confirmClearAll by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    var showSubscriptionsSheet by remember { mutableStateOf(false) }
    var unsubscribeTarget by remember { mutableStateOf<SubscriptionEntity?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("settings_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(modifier = Modifier.width(48.dp))
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)

        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp)
            ) {
                item(key = "section_google_account") {
                    SettingsSection(title = "GOOGLE ACCOUNT & YOUTUBE SYNC") {
                        SettingsRow(
                            icon = Icons.Outlined.AccountCircle,
                            label = if (authState.isSignedIn) "Connected Google account" else "On this device only",
                            value = authState.email?.takeIf { authState.isSignedIn } ?: "Not signed in",
                            detail = when {
                                authState.hasYouTubeScope -> "YouTube subscriptions and playlists sync in two-way mode."
                                authState.isCloudSynced -> "Cloud backup is active. YouTube sync is optional on Profile."
                                authState.isSignedIn -> "Open the Profile tab and tap Authorize YouTube to sync subscriptions and playlists."
                                else -> "Sign in optionally on the Profile tab to sync your YouTube subscriptions and playlists."
                            }
                        )
                        if (authState.hasYouTubeScope) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                            SettingsRow(
                                icon = Icons.Outlined.Sync,
                                label = if (authState.isSyncing) "Syncing with YouTube…" else "Sync subscriptions & playlists",
                                detail = authState.statusMessage ?: "Refresh subscriptions and playlists now.",
                                onClick = if (!authState.isSyncing) ({ viewModel.syncNow() }) else null,
                                testTag = "settings_sync_youtube_row"
                            )
                        }
                        if (authState.isSignedIn) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                            SettingsRow(
                                icon = Icons.AutoMirrored.Filled.Logout,
                                label = "Sign out & keep local data",
                                detail = "Disconnects your Google account and removes synced YouTube data while keeping your local playlists and history.",
                                onClick = { confirmSignOut = true },
                                testTag = "settings_sign_out_row"
                            )
                        }
                    }
                }

                item(key = "section_playback") {
                    SettingsSection(title = "PLAYBACK") {
                        SettingsToggleRow(
                            icon = Icons.Outlined.PlayCircle,
                            label = "Autoplay next video",
                            detail = "Automatically start the next video after a 5-second countdown when playback ends.",
                            checked = autoplayNextEnabled,
                            onCheckedChange = { viewModel.setAutoplayNext(it) },
                            testTag = "settings_autoplay_switch"
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                        SettingsToggleRow(
                            icon = Icons.Outlined.Headphones,
                            label = "Background playback",
                            detail = "Keep playing audio with media notification controls when the screen turns off or you switch apps.",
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
                            detail = "Automatically shrink active video into a floating window when leaving the app.",
                            checked = autoEnterPipEnabled,
                            onCheckedChange = { viewModel.setAutoEnterPip(it) },
                            testTag = "settings_pip_switch"
                        )
                    }
                }

                item(key = "section_local_data") {
                    SettingsSection(title = "LOCAL DATA & SUBSCRIPTIONS") {
                        SettingsRow(
                            icon = Icons.Outlined.PeopleOutline,
                            label = "Subscribed channels",
                            value = subscriptions.size.toString(),
                            detail = "View or manage channels saved on this device and synced with YouTube.",
                            onClick = { showSubscriptionsSheet = true },
                            testTag = "settings_subscriptions_row"
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                        SettingsRow(
                            icon = Icons.Outlined.History,
                            label = "Clear watch history",
                            value = history.size.toString(),
                            detail = "Saved videos, playlists, and subscriptions will remain.",
                            onClick = if (history.isNotEmpty()) ({ confirmClearHistory = true }) else null,
                            dimmed = history.isEmpty(),
                            testTag = "settings_clear_history_row"
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                        SettingsRow(
                            icon = Icons.Outlined.DeleteOutline,
                            label = "Clear all HampVid data",
                            detail = "Removes local likes, saves, playlists, subscriptions, history, and downloaded files.",
                            onClick = { confirmClearAll = true },
                            testTag = "settings_clear_all_row"
                        )
                    }
                }

                item(key = "section_storage_privacy") {
                    SettingsSection(title = "STORAGE & PRIVACY") {
                        SettingsRow(
                            icon = Icons.Outlined.Storage,
                            label = "Library storage",
                            value = if (authState.isCloudSynced) "Device + Cloud backup" else "On this device",
                            detail = if (authState.isCloudSynced) {
                                "Saved on this device and backed up privately to your Google account."
                            } else {
                                "Saved privately on this device with no remote tracking."
                            }
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                        SettingsRow(
                            icon = Icons.Outlined.Security,
                            label = "Privacy",
                            value = when {
                                authState.hasYouTubeScope -> "Cloud & YouTube sync"
                                authState.isCloudSynced -> "Private cloud backup"
                                authState.isSignedIn -> "YouTube connected"
                                else -> "Private on-device"
                            },
                            detail = "No account required. Cloud backup and YouTube sync run only when you sign in with Google."
                        )
                    }
                }

                item(key = "section_about") {
                    SettingsSection(title = "ABOUT") {
                        SettingsRow(
                            icon = Icons.Outlined.Info,
                            label = "Version",
                            value = BuildConfig.VERSION_NAME
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                        SettingsRow(
                            icon = Icons.Outlined.PhoneAndroid,
                            label = "Offline storage",
                            detail = "Likes, saves, playlists, downloads, and history stay on this device."
                        )
                    }
                }
            }
        }
    }

    if (confirmClearHistory) {
        AlertDialog(
            onDismissRequest = { confirmClearHistory = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Clear watch history?") },
            text = { Text("This removes recent history from this device. Saved videos, playlists, and subscriptions will remain.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearHistory()
                        confirmClearHistory = false
                    }
                ) {
                    Text("Clear history", color = HampVidColors.Destructive)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearHistory = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Clear all HampVid data?") },
            text = {
                Text("This permanently removes local likes, saves, playlists, watch history, subscribed channels, downloaded files, and cached data from this device (and Cloud Backup when signed in).")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearAllLocalData(localOnlyFallback = false)
                        confirmClearAll = false
                    }
                ) {
                    Text("Clear all data", color = HampVidColors.Destructive)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearAll = false }) {
                    Text("Cancel")
                }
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
                    Text(
                        "Cloud Backup could not be reached (${cloudDeleteFailure.message}). Sign-out was paused so your remote backup is not orphaned."
                    )
                    Text(
                        "You can retry once back online, or clear this device and sign out locally only.",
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
                        Text("Sign out locally", color = HampVidColors.Destructive)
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
                TextButton(onClick = { viewModel.dismissClearAllFailure() }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Sign out of Google?") },
            text = {
                Text("Synced YouTube playlists and subscriptions will be cleared from cache while your local playlists, history, and offline media remain on this device.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.signOut()
                        confirmSignOut = false
                    }
                ) {
                    Text("Sign out", color = HampVidColors.Destructive)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmSignOut = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showSubscriptionsSheet) {
        SubscriptionsModalSheet(
            subscriptions = subscriptions,
            onDismiss = { showSubscriptionsSheet = false },
            onUnsubscribe = { unsubscribeTarget = it }
        )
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
                    Text("Unsubscribe", color = HampVidColors.Destructive)
                }
            },
            dismissButton = {
                TextButton(onClick = { unsubscribeTarget = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Column {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = HampVidColors.ForegroundMuted
        )
        Spacer(modifier = Modifier.height(10.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp)),
            content = content
        )
    }
}

@Composable
private fun SettingsRow(
    icon: ImageVector,
    label: String,
    value: String? = null,
    detail: String? = null,
    onClick: (() -> Unit)? = null,
    dimmed: Boolean = false,
    testTag: String? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(if (dimmed) Modifier.alpha(0.55f) else Modifier)
            .then(
                if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick)
                else Modifier
            )
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
            if (detail != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelMedium,
                    color = HampVidColors.ForegroundMuted
                )
            }
        }
        if (value != null) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (onClick != null) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = HampVidColors.ForegroundMuted
            )
        }
    }
}

@Composable
private fun SettingsToggleRow(
    icon: ImageVector,
    label: String,
    detail: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Switch) { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = detail,
                style = MaterialTheme.typography.labelMedium,
                color = HampVidColors.ForegroundMuted
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
