package com.hamp.vid.ui.settings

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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.FastForward
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PeopleOutline
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hamp.vid.R
import com.hamp.vid.data.DefaultScreenOrientation
import com.hamp.vid.data.FeedMode
import com.hamp.vid.domain.AppUpdateState
import com.hamp.vid.ui.profile.ProfileSettingsViewModel
import com.hamp.vid.ui.theme.HampVidSemantic
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun SettingsScreen(
    viewModel: ProfileSettingsViewModel,
    onBack: () -> Unit,
    onOpenAccount: () -> Unit,
    onOpenPlayback: () -> Unit,
    onOpenStorage: () -> Unit,
    onOpenSubscriptions: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenAppearance: () -> Unit = {},
    onOpenSponsorBlock: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val subscriptions by viewModel.subscriptions.collectAsStateWithLifecycle()
    val autoplayNextEnabled by viewModel.autoplayNextEnabled.collectAsStateWithLifecycle()
    val backgroundPlaybackEnabled by viewModel.backgroundPlaybackEnabled.collectAsStateWithLifecycle()
    val autoEnterPipEnabled by viewModel.autoEnterPipEnabled.collectAsStateWithLifecycle()
    val maxAutoQualityHeight by viewModel.maxAutoQualityHeight.collectAsStateWithLifecycle()
    val storageUsedMB by viewModel.storageUsedMB.collectAsStateWithLifecycle()

    val dataSaverMode by viewModel.dataSaverMode.collectAsStateWithLifecycle()
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val defaultOrientation by viewModel.defaultOrientation.collectAsStateWithLifecycle()
    val autoFullscreen by viewModel.autoFullscreen.collectAsStateWithLifecycle()
    val showSubscriptionBadges by viewModel.showSubscriptionBadges.collectAsStateWithLifecycle()
    val subscriptionStatuses by viewModel.subscriptionStatuses.collectAsStateWithLifecycle()
    val sponsorBlockEnabled by viewModel.sponsorBlockEnabled.collectAsStateWithLifecycle()
    val sponsorBlockBehavior by viewModel.sponsorBlockBehavior.collectAsStateWithLifecycle()
    val sponsorBlockCategories by viewModel.sponsorBlockCategories.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val lastKnownLatestVersion by viewModel.lastKnownLatestVersion.collectAsStateWithLifecycle()
    val feedMode by viewModel.feedMode.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showFeedModeDialog by remember { mutableStateOf(false) }
    var showResetFeedDialog by remember { mutableStateOf(false) }
    val unreadSubCount = if (showSubscriptionBadges) {
        subscriptions.count { subscriptionStatuses[it.channelId]?.hasNewVideo == true }
    } else 0
    val sponsorBlockSummary = when {
        !sponsorBlockEnabled -> "Off"
        sponsorBlockCategories.isEmpty() -> "${sponsorBlockBehavior.label} · No categories selected"
        else -> "${sponsorBlockBehavior.label} · ${sponsorBlockCategories.size} ${if (sponsorBlockCategories.size == 1) "category" else "categories"}"
    }
    val cachedNewer = lastKnownLatestVersion?.takeIf {
        com.hamp.vid.domain.AppUpdateLogic.isNewerVersion(it, viewModel.currentAppVersion)
    }
    val aboutSummary = when (val state = updateState) {
        is AppUpdateState.UpdateAvailable -> "v${state.release.versionName} available · GitHub Releases"
        AppUpdateState.Idle -> {
            if (cachedNewer != null) "v$cachedNewer available · GitHub Releases"
            else "v${viewModel.currentAppVersion} · Privacy & updates"
        }
        else -> "v${viewModel.currentAppVersion} · Privacy & updates"
    }

    val accountSummary = when {
        authState.hasYouTubeScope -> authState.email ?: "YouTube synced"
        authState.isCloudSynced -> authState.email ?: "Cloud backup active"
        authState.isSignedIn -> authState.email ?: "Signed in"
        else -> "Not signed in"
    }

    val playbackSummary = buildList {
        if (autoplayNextEnabled) add("Autoplay")
        if (backgroundPlaybackEnabled) add("Background")
        if (autoEnterPipEnabled) add("PiP")
        if (defaultOrientation != DefaultScreenOrientation.AUTO) add(defaultOrientation.label)
        if (autoFullscreen) add("Auto-fullscreen")
        if (maxAutoQualityHeight > 0) add("${maxAutoQualityHeight}p max")
    }.ifEmpty { listOf("All off") }.joinToString(" · ")

    val storageSummary = buildList {
        storageUsedMB?.let { mb ->
            add(String.format(Locale.US, "%.1f MB offline", mb))
        }
        add(if (history.size == 1) "1 watched" else "${history.size} watched")
        if (dataSaverMode) add("Data saver")
    }.joinToString(" · ")

    val subscriptionsSummary = buildList {
        add(
            when (subscriptions.size) {
                0 -> "None"
                1 -> "1 channel"
                else -> "${subscriptions.size} channels"
            }
        )
        if (unreadSubCount > 0) add("$unreadSubCount new")
    }.joinToString(" · ")

    Box(modifier = modifier.fillMaxSize()) {
        SettingsSubScreenScaffold(
            title = stringResource(R.string.settings_title),
            onBack = onBack,
            backButtonTestTag = "settings_back_button",
            modifier = Modifier.fillMaxSize()
        ) {
            item(key = "settings_hub_categories") {
                SettingsSection(title = "PREFERENCES") {
                    SettingsRow(
                        icon = Icons.Outlined.AccountCircle,
                        label = stringResource(R.string.settings_account_title),
                        detail = accountSummary,
                        onClick = onOpenAccount,
                        testTag = "settings_category_account"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                    SettingsRow(
                        icon = Icons.Outlined.PlayCircle,
                        label = stringResource(R.string.settings_playback_title),
                        detail = playbackSummary,
                        onClick = onOpenPlayback,
                        testTag = "settings_category_playback"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                    SettingsRow(
                        icon = Icons.Outlined.Storage,
                        label = stringResource(R.string.settings_storage_title),
                        detail = storageSummary,
                        onClick = onOpenStorage,
                        testTag = "settings_category_storage"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                    SettingsRow(
                        icon = Icons.Outlined.PeopleOutline,
                        label = stringResource(R.string.settings_subscriptions_title),
                        detail = subscriptionsSummary,
                        onClick = onOpenSubscriptions,
                        testTag = "settings_category_subscriptions"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                    SettingsRow(
                        icon = Icons.Outlined.Palette,
                        label = stringResource(R.string.settings_appearance_title),
                        detail = themeMode.label,
                        onClick = onOpenAppearance,
                        testTag = "settings_category_appearance"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                    SettingsRow(
                        icon = Icons.Outlined.FastForward,
                        label = stringResource(R.string.settings_sponsorblock_title),
                        detail = sponsorBlockSummary,
                        onClick = onOpenSponsorBlock,
                        testTag = "settings_category_sponsorblock"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                    SettingsRow(
                        icon = Icons.Outlined.Info,
                        label = stringResource(R.string.settings_about_title),
                        detail = aboutSummary,
                        onClick = onOpenAbout,
                        testTag = "settings_category_about"
                    )
                }
            }
            item(key = "settings_discovery_feed") {
                SettingsSection(title = "DISCOVERY & FEED") {
                    SettingsRow(
                        icon = Icons.Outlined.AutoAwesome,
                        label = "Feed mode",
                        value = feedMode.label,
                        detail = feedMode.description,
                        onClick = { showFeedModeDialog = true },
                        testTag = "settings_feed_mode_row"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                    SettingsRow(
                        icon = Icons.Outlined.RestartAlt,
                        label = "Reset feed recommendations",
                        detail = "Fresh start using only new watches and searches",
                        onClick = { showResetFeedDialog = true },
                        testTag = "settings_reset_feed_row"
                    )
                }
            }
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 12.dp)
        )
    }

    if (showFeedModeDialog) {
        AlertDialog(
            onDismissRequest = { showFeedModeDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Feed mode") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FeedMode.entries.forEach { mode ->
                        val selected = mode == feedMode
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = {
                                        viewModel.setFeedMode(mode)
                                        showFeedModeDialog = false
                                    }
                                )
                                .padding(horizontal = 4.dp, vertical = 6.dp)
                                .testTag("settings_feed_mode_option_${mode.key}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = mode.description,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = HampVidSemantic.colors.foregroundMuted
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showFeedModeDialog = false }) {
                    Text("Close")
                }
            }
        )
    }

    if (showResetFeedDialog) {
        AlertDialog(
            onDismissRequest = { showResetFeedDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Reset feed recommendations?") },
            text = {
                Text(
                    "Your watch history, likes, saves, and subscriptions stay intact. Home and Shorts will start fresh and only learn from new activity going forward."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.resetFeedRecommendations()
                        showResetFeedDialog = false
                        scope.launch {
                            snackbarHostState.showSnackbar("Feed recommendations reset")
                        }
                    },
                    modifier = Modifier.testTag("settings_reset_feed_confirm")
                ) {
                    Text("Reset", color = HampVidSemantic.colors.destructive)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetFeedDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
internal fun SettingsSubScreenScaffold(
    title: String,
    onBack: () -> Unit,
    backButtonTestTag: String,
    modifier: Modifier = Modifier,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        com.hamp.vid.ui.components.HampVidTopBarSurface {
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
                    modifier = Modifier.testTag(backButtonTestTag)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.cd_back),
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp)
                )
                Spacer(modifier = Modifier.width(48.dp))
            }
        }

        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp)
                    .navigationBarsPadding(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                content = content
            )
        }
    }
}

@Composable
internal fun SettingsSection(
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Column {
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = HampVidSemantic.colors.foregroundMuted
            )
            Spacer(modifier = Modifier.height(10.dp))
        }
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
internal fun SettingsRow(
    icon: ImageVector,
    label: String,
    value: String? = null,
    detail: String? = null,
    onClick: (() -> Unit)? = null,
    dimmed: Boolean = false,
    destructive: Boolean = false,
    showProgress: Boolean = false,
    testTag: String? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(if (dimmed) Modifier.alpha(0.55f) else Modifier)
            .then(
                if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick)
                else Modifier
            )
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (destructive) HampVidSemantic.colors.destructive else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (destructive) HampVidSemantic.colors.destructive else MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!detail.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelMedium,
                    color = HampVidSemantic.colors.foregroundMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (value != null) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
        if (showProgress) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary
            )
        } else if (onClick != null) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = HampVidSemantic.colors.foregroundMuted
            )
        }
    }
}

@Composable
internal fun SettingsToggleRow(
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
            .heightIn(min = 56.dp)
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange
            )
            .testTag(testTag)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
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
                color = HampVidSemantic.colors.foregroundMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = null
        )
    }
}
