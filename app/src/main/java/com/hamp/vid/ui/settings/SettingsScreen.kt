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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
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
import androidx.compose.material.icons.outlined.FastForward
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PeopleOutline
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hamp.vid.R
import com.hamp.vid.data.DefaultScreenOrientation
import com.hamp.vid.domain.AppUpdateState
import com.hamp.vid.ui.profile.ProfileSettingsViewModel
import com.hamp.vid.ui.theme.HampVidSemantic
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

    SettingsSubScreenScaffold(
        title = stringResource(R.string.settings_title),
        onBack = onBack,
        backButtonTestTag = "settings_back_button",
        modifier = modifier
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
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)

        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
            val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp),
                contentPadding = PaddingValues(
                    start = 14.dp,
                    end = 14.dp,
                    top = 20.dp,
                    bottom = 20.dp + navBarBottom
                ),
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
