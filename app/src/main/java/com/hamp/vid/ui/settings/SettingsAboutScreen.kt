package com.hamp.vid.ui.settings

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.FastForward
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Update
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hamp.vid.BuildConfig
import com.hamp.vid.R
import com.hamp.vid.domain.AppReleaseInfo
import com.hamp.vid.domain.AppUpdateLogic
import com.hamp.vid.domain.AppUpdateState
import com.hamp.vid.ui.profile.ProfileSettingsViewModel
import com.hamp.vid.ui.theme.HampVidSemantic

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsAboutScreen(
    viewModel: ProfileSettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    val sponsorBlockEnabled by viewModel.sponsorBlockEnabled.collectAsStateWithLifecycle()
    val autoCheckUpdates by viewModel.autoCheckUpdates.collectAsStateWithLifecycle()
    val lastCheckAtMs by viewModel.lastUpdateCheckAtMs.collectAsStateWithLifecycle()
    val lastKnownLatestVersion by viewModel.lastKnownLatestVersion.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val cachedNewerVersion = remember(lastKnownLatestVersion, viewModel.currentAppVersion) {
        lastKnownLatestVersion?.takeIf {
            AppUpdateLogic.isNewerVersion(it, viewModel.currentAppVersion)
        }
    }

    var releaseSheetInfo by remember { mutableStateOf<AppReleaseInfo?>(null) }
    var linkError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        viewModel.checkForUpdates(force = false)
    }

    val openSafeUrl = { rawUrl: String ->
        val safeUrl = AppUpdateLogic.sanitizeGitHubUrl(rawUrl)
        linkError = openExternalGitHubLink(context, safeUrl)
    }

    val updateDetail = when (val state = updateState) {
        is AppUpdateState.Checking -> "Checking GitHub Releases…"
        is AppUpdateState.UpdateAvailable -> "Version ${state.release.versionName} available · Tap to view notes"
        is AppUpdateState.UpToDate -> "Up to date · ${AppUpdateLogic.formatRelativeLastChecked(state.checkedAtMs, System.currentTimeMillis())}"
        is AppUpdateState.Error -> (state.errorDetail ?: com.hamp.vid.data.AppErrorMapper.fromMessage(
            rawMessage = state.message,
            context = com.hamp.vid.domain.ErrorContext.APP_UPDATE
        )).message
        AppUpdateState.Idle -> {
            if (cachedNewerVersion != null) {
                "Version $cachedNewerVersion available · Tap to refresh notes"
            } else {
                AppUpdateLogic.formatRelativeLastChecked(lastCheckAtMs, System.currentTimeMillis())
            }
        }
    }

    val updateValue = when (val state = updateState) {
        is AppUpdateState.UpdateAvailable -> "v${state.release.versionName}"
        is AppUpdateState.UpToDate -> "Latest"
        AppUpdateState.Idle -> cachedNewerVersion?.let { "v$it" }
        else -> null
    }
    val hasUpdateBadge = updateState is AppUpdateState.UpdateAvailable ||
        (updateState is AppUpdateState.Idle && cachedNewerVersion != null)

    SettingsSubScreenScaffold(
        title = stringResource(R.string.settings_about_title),
        onBack = onBack,
        backButtonTestTag = "settings_about_back_button",
        modifier = modifier
    ) {
        item(key = "about_hero_card") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Private, local-first video player",
                            style = MaterialTheme.typography.bodyMedium,
                            color = HampVidSemantic.colors.foregroundMuted
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "v${viewModel.currentAppVersion}",
                            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
                Text(
                    text = "Open source · ${AppUpdateLogic.GITHUB_OWNER}/${AppUpdateLogic.GITHUB_REPO}",
                    style = MaterialTheme.typography.labelMedium,
                    color = HampVidSemantic.colors.foregroundMuted
                )
            }
        }

        item(key = "about_updates_section") {
            SettingsSection(title = "UPDATES") {
                SettingsRow(
                    icon = if (hasUpdateBadge) {
                        Icons.Outlined.NewReleases
                    } else {
                        Icons.Outlined.SystemUpdate
                    },
                    label = if (hasUpdateBadge) {
                        "Update available"
                    } else {
                        "Check for updates"
                    },
                    value = updateValue,
                    detail = updateDetail,
                    showProgress = updateState is AppUpdateState.Checking,
                    onClick = {
                        val current = updateState
                        if (current is AppUpdateState.UpdateAvailable) {
                            releaseSheetInfo = current.release
                        } else if (current !is AppUpdateState.Checking) {
                            viewModel.checkForUpdates(force = true)
                        }
                    },
                    testTag = "settings_about_check_updates_row"
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                SettingsToggleRow(
                    icon = Icons.Outlined.Update,
                    label = "Auto-check for updates",
                    detail = "Checks GitHub Releases at most once every 24h",
                    checked = autoCheckUpdates,
                    onCheckedChange = { viewModel.setAutoCheckUpdates(it) },
                    testTag = "settings_about_auto_check_switch"
                )
            }
        }

        if (updateState is AppUpdateState.Error) {
            item(key = "about_update_error") {
                val errState = updateState as AppUpdateState.Error
                val mapped = remember(errState.errorDetail, errState.message) {
                    errState.errorDetail ?: com.hamp.vid.data.AppErrorMapper.fromMessage(
                        rawMessage = errState.message,
                        context = com.hamp.vid.domain.ErrorContext.APP_UPDATE
                    )
                }
                com.hamp.vid.ui.components.FriendlyErrorCard(
                    error = mapped,
                    compact = true,
                    onRetry = { viewModel.checkForUpdates(force = true) },
                    testTagPrefix = "about_update_error"
                )
            }
        }

        item(key = "privacy_about_section") {
            SettingsSection(title = "PRIVACY & STORAGE") {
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
                    icon = Icons.Outlined.FastForward,
                    label = "SponsorBlock lookup",
                    value = if (sponsorBlockEnabled) "Enabled" else "Off",
                    detail = if (sponsorBlockEnabled) {
                        "Sends only a 4-char SHA-256 hash prefix to sponsor.ajay.app."
                    } else {
                        "No requests are sent to SponsorBlock while turned off."
                    }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                SettingsRow(
                    icon = Icons.Outlined.PhoneAndroid,
                    label = "Local storage",
                    detail = "Likes, saves, playlists, downloads & history stay on this device."
                )
            }
        }

        item(key = "project_about_section") {
            SettingsSection(title = "PROJECT") {
                SettingsRow(
                    icon = Icons.Outlined.Code,
                    label = "GitHub repository",
                    detail = AppUpdateLogic.GITHUB_REPO_URL.removePrefix("https://"),
                    onClick = { openSafeUrl(AppUpdateLogic.GITHUB_REPO_URL) },
                    testTag = "settings_about_github_row"
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                SettingsRow(
                    icon = Icons.Outlined.NewReleases,
                    label = "Releases & changelog",
                    detail = "View builds and release notes on GitHub",
                    onClick = { openSafeUrl(AppUpdateLogic.GITHUB_RELEASES_URL) },
                    testTag = "settings_about_releases_row"
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                SettingsRow(
                    icon = Icons.Outlined.Info,
                    label = "Build version",
                    value = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
                )
            }
        }

    }

    linkError?.let { msg ->
        AlertDialog(
            onDismissRequest = { linkError = null },
            title = { Text("Couldn't open link") },
            text = { Text(msg) },
            confirmButton = {
                TextButton(onClick = { linkError = null }) {
                    Text("OK")
                }
            }
        )
    }

    releaseSheetInfo?.let { release ->
        ReleaseNotesBottomSheet(
            release = release,
            onOpenOnGitHub = {
                releaseSheetInfo = null
                openSafeUrl(release.htmlUrl)
            },
            onRecheck = {
                releaseSheetInfo = null
                viewModel.checkForUpdates(force = true)
            },
            onDismiss = { releaseSheetInfo = null }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReleaseNotesBottomSheet(
    release: AppReleaseInfo,
    onOpenOnGitHub: () -> Unit,
    onRecheck: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val publishedLabel = remember(release.publishedAt) {
        AppUpdateLogic.formatPublishedDate(release.publishedAt)
    }
    val formattedNotes = remember(release.releaseNotes) {
        AppUpdateLogic.formatReleaseNotesPlainText(release.releaseNotes)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("about_release_notes_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.NewReleases,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = release.title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val meta = buildList {
                        add(release.tagName)
                        if (!publishedLabel.isNullOrBlank()) add(publishedLabel)
                        if (release.isPrerelease) add("Pre-release")
                    }.joinToString(" · ")
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelMedium,
                        color = HampVidSemantic.colors.foregroundMuted
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = formattedNotes.ifBlank { "No release notes were provided for this version." },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            TextButton(
                onClick = onRecheck,
                modifier = Modifier
                    .align(Alignment.Start)
                    .testTag("about_release_recheck_button")
            ) {
                Text("Check again for newer release")
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("about_release_close_button")
                ) {
                    Text("Close")
                }
                Button(
                    onClick = onOpenOnGitHub,
                    modifier = Modifier
                        .weight(1.4f)
                        .testTag("about_open_release_button")
                ) {
                    Text("Open on GitHub")
                }
            }
        }
    }
}

private fun openExternalGitHubLink(context: Context, rawUrl: String): String? {
    val safeUrl = AppUpdateLogic.sanitizeGitHubUrl(rawUrl)
    val intent = Intent(Intent.ACTION_VIEW, safeUrl.toUri()).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        if (!context.isActivityContext()) {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
    return runCatching {
        context.startActivity(intent)
        null
    }.getOrElse {
        "No browser app available to open GitHub."
    }
}

private tailrec fun Context.isActivityContext(): Boolean = when (this) {
    is Activity -> true
    is ContextWrapper -> baseContext.isActivityContext()
    else -> false
}
