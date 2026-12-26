package com.hamp.vid.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DataSaverOn
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.SignalCellularAlt
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hamp.vid.R
import com.hamp.vid.data.PlaybackPreferences
import com.hamp.vid.domain.DownloadsHubLogic
import com.hamp.vid.ui.profile.ClearAllDataState
import com.hamp.vid.ui.profile.ProfileSettingsViewModel
import com.hamp.vid.ui.theme.HampVidSemantic
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun SettingsStorageScreen(
    viewModel: ProfileSettingsViewModel,
    onBack: () -> Unit,
    onOpenDownloadsHub: (() -> Unit)? = null,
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
    val backupErrorDetail by viewModel.backupErrorDetail.collectAsStateWithLifecycle()
    val pendingBackupImport by viewModel.pendingBackupImport.collectAsStateWithLifecycle()

    val context = LocalContext.current
    var confirmClearHistory by rememberSaveable { mutableStateOf(false) }
    var confirmClearAll by rememberSaveable { mutableStateOf(false) }
    var showConcurrencyDialog by rememberSaveable { mutableStateOf(false) }
    var showSpeedLimitDialog by rememberSaveable { mutableStateOf(false) }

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
                if (onOpenDownloadsHub != null) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                    SettingsRow(
                        icon = Icons.Outlined.FolderOpen,
                        label = "Open Downloads Hub",
                        detail = "Manage queue, rename files, filter & export",
                        onClick = onOpenDownloadsHub,
                        testTag = "settings_open_downloads_hub_row"
                    )
                }
            }
        }
        item(key = "data_saver_section") {
            SettingsSection(title = "DATA SAVER") {
                SettingsToggleRow(
                    icon = Icons.Outlined.DataSaverOn,
                    label = "Data-saver mode",
                    detail = "Cap auto quality to 480p & skip thumbnails on mobile data",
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
                val mapped = remember(backupErrorDetail, err) {
                    backupErrorDetail ?: com.hamp.vid.data.AppErrorMapper.fromMessage(
                        rawMessage = err,
                        context = com.hamp.vid.domain.ErrorContext.BACKUP_IMPORT
                    )
                }
                com.hamp.vid.ui.components.FriendlyErrorCard(
                    error = mapped,
                    compact = true,
                    testTagPrefix = "backup_error"
                )
            }
        }
        item(key = "storage_usage") {
            SettingsSection(title = "STORAGE") {
                SettingsRow(
                    icon = Icons.Outlined.CloudDownload,
                    label = "Offline downloads",
                    value = if (storageUsedMB == null) "—" else DownloadsHubLogic.formatStorageUsed(storageUsedMB, includeSuffix = false),
                    detail = "Saved files on this device",
                    onClick = onOpenDownloadsHub,
                    testTag = "settings_offline_storage_row"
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
        var wifiDraft by rememberSaveable(maxWifiDownloads) { mutableStateOf(maxWifiDownloads.toFloat()) }
        var cellDraft by rememberSaveable(maxCellularDownloads) { mutableStateOf(maxCellularDownloads.toFloat()) }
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
                val mapped = remember(cloudDeleteFailure.errorDetail, cloudDeleteFailure.message) {
                    cloudDeleteFailure.errorDetail ?: com.hamp.vid.data.AppErrorMapper.fromMessage(
                        rawMessage = cloudDeleteFailure.message,
                        context = com.hamp.vid.domain.ErrorContext.CLOUD_SYNC
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    com.hamp.vid.ui.components.FriendlyErrorCard(
                        error = mapped,
                        compact = true,
                        onRetry = null,
                        testTagPrefix = "cloud_delete_error"
                    )
                    Text(
                        "Sign-out was paused so your remote backup is not orphaned. Retry when back online, or clear this device locally only.",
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
