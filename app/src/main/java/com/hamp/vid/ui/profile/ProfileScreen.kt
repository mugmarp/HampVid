package com.hamp.vid.ui.profile

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.FastForward
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PeopleOutline
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.hamp.vid.R
import com.hamp.vid.data.AppErrorMapper
import com.hamp.vid.data.FeedMode
import com.hamp.vid.data.SubscriptionChannelStatus
import com.hamp.vid.data.db.SubscriptionEntity
import com.hamp.vid.domain.ErrorContext
import com.hamp.vid.ui.components.FriendlyErrorCard
import com.hamp.vid.ui.components.HampVidTopBarSurface
import com.hamp.vid.ui.components.SignOutConfirmDialog
import com.hamp.vid.ui.components.mutedAvatarColor
import com.hamp.vid.ui.home.HampBrandMark
import com.hamp.vid.ui.theme.HampVidColors
import com.hamp.vid.ui.theme.HampVidSemantic
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    viewModel: ProfileSettingsViewModel,
    onOpenSettings: () -> Unit,
    onOpenLibraryTab: (String) -> Unit,
    modifier: Modifier = Modifier,
    cloudSyncError: String? = null,
    onOpenChannel: (String, String, String) -> Unit = { _, _, _ -> },
    onOpenAppearanceSettings: () -> Unit = onOpenSettings,
    onOpenPlaybackSettings: () -> Unit = onOpenSettings,
    onOpenSponsorBlockSettings: () -> Unit = onOpenSettings
) {
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val likedIds by viewModel.likedVideoIds.collectAsStateWithLifecycle()
    val dislikedIds by viewModel.dislikedVideoIds.collectAsStateWithLifecycle()
    val savedIds by viewModel.savedVideoIds.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val subscriptions by viewModel.subscriptions.collectAsStateWithLifecycle()
    val completedDownloads by viewModel.completedDownloadCount.collectAsStateWithLifecycle()
    val storageUsedMB by viewModel.storageUsedMB.collectAsStateWithLifecycle()
    val pendingMutationCount by viewModel.pendingMutationCount.collectAsStateWithLifecycle()
    val showSubscriptionBadges by viewModel.showSubscriptionBadges.collectAsStateWithLifecycle()
    val subscriptionStatuses by viewModel.subscriptionStatuses.collectAsStateWithLifecycle()
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val feedMode by viewModel.feedMode.collectAsStateWithLifecycle()
    val dataSaverMode by viewModel.dataSaverMode.collectAsStateWithLifecycle()
    val maxAutoQualityHeight by viewModel.maxAutoQualityHeight.collectAsStateWithLifecycle()
    val sponsorBlockEnabled by viewModel.sponsorBlockEnabled.collectAsStateWithLifecycle()

    val unreadSubCount = if (showSubscriptionBadges) {
        subscriptions.count { subscriptionStatuses[it.channelId]?.hasNewVideo == true }
    } else 0

    val downloadsSubtitle = remember(storageUsedMB, completedDownloads) {
        val mb = storageUsedMB
        when {
            mb != null && mb >= 1024.0 -> String.format(Locale.US, "%.1f GB used", mb / 1024.0)
            mb != null && mb >= 0.1 -> String.format(Locale.US, "%.0f MB used", mb)
            completedDownloads > 0 -> "Available offline"
            else -> "Offline videos"
        }
    }
    val qualitySummary = remember(dataSaverMode, maxAutoQualityHeight) {
        when {
            dataSaverMode -> "Data saver"
            maxAutoQualityHeight > 0 -> "${maxAutoQualityHeight}p max"
            else -> "Auto"
        }
    }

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

    var showSubscriptionsSheet by remember { mutableStateOf(false) }
    var unsubscribeTarget by remember { mutableStateOf<SubscriptionEntity?>(null) }
    var confirmSignOut by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val snackbarScope = rememberCoroutineScope()

    Box(modifier = modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        HampVidTopBarSurface {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                val avatarUrl = authState.avatarUrl
                when {
                    authState.isSignedIn && !avatarUrl.isNullOrBlank() -> {
                        AsyncImage(
                            model = avatarUrl,
                            contentDescription = authState.displayName ?: "Google account avatar",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                        )
                    }
                    authState.isSignedIn -> {
                        val initial = authState.displayName
                            ?.takeIf { it.isNotBlank() }
                            ?.take(1)
                            ?.uppercase()
                            ?: "H"
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = initial,
                                color = MaterialTheme.colorScheme.onBackground,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    else -> {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            HampBrandMark(size = 38)
                        }
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = authState.displayName?.takeIf { authState.isSignedIn && it.isNotBlank() }
                            ?: stringResource(R.string.profile_title_anonymous),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val isSynced = authState.hasYouTubeScope || authState.isCloudSynced
                        val statusLabel = when {
                            pendingMutationCount > 0 && isSynced -> "Sync pending"
                            isSynced -> "Synced"
                            else -> "Local mode"
                        }
                        val statusColor = when {
                            isSynced -> HampVidSemantic.colors.success
                            else -> HampVidSemantic.colors.foregroundMuted
                        }
                        Surface(
                            color = statusColor.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = statusLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = statusColor,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        authState.email?.takeIf { authState.isSignedIn && it.isNotBlank() }?.let { email ->
                            Text(
                                text = email,
                                style = MaterialTheme.typography.bodySmall,
                                color = HampVidSemantic.colors.foregroundMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.testTag("profile_settings_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Settings,
                        contentDescription = stringResource(R.string.cd_open_settings),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .widthIn(max = 840.dp),
            contentPadding = PaddingValues(top = 14.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 2×2 Library Grid — generous targets, tabular numerals, zero clipping
            item(key = "library_grid") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        LibraryTileCard(
                            icon = Icons.Outlined.History,
                            title = "History",
                            subtitle = "Watch history",
                            count = history.size.toString(),
                            onClick = { onOpenLibraryTab("history") },
                            testTag = "profile_stat_history",
                            modifier = Modifier.weight(1f)
                        )
                        LibraryTileCard(
                            icon = Icons.Outlined.ThumbUp,
                            title = "Liked",
                            subtitle = "Liked videos",
                            count = likedIds.size.toString(),
                            onClick = { onOpenLibraryTab("liked") },
                            testTag = "profile_stat_liked",
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        LibraryTileCard(
                            icon = Icons.Outlined.BookmarkBorder,
                            title = "Saved",
                            subtitle = "Watch later",
                            count = savedIds.size.toString(),
                            onClick = { onOpenLibraryTab("saved") },
                            testTag = "profile_stat_saved",
                            modifier = Modifier.weight(1f)
                        )
                        LibraryTileCard(
                            icon = Icons.Outlined.DownloadForOffline,
                            title = "Downloads",
                            subtitle = downloadsSubtitle,
                            count = completedDownloads.toString(),
                            onClick = { onOpenLibraryTab("offline") },
                            testTag = "profile_stat_downloads",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // De-shouted Account & Backup card — calm tonal surface, restrained action
            item(key = "account_bridge") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Account & Backup",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(HampVidSemantic.colors.cardBackground)
                            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            val isCloud = authState.hasYouTubeScope || authState.isCloudSynced
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (isCloud) HampVidSemantic.colors.success.copy(alpha = 0.14f)
                                        else MaterialTheme.colorScheme.surfaceVariant
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = when {
                                        authState.hasYouTubeScope -> Icons.Filled.CloudDone
                                        authState.isSignedIn -> Icons.Filled.AccountCircle
                                        else -> Icons.Outlined.CloudQueue
                                    },
                                    contentDescription = null,
                                    tint = if (isCloud) HampVidSemantic.colors.success
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = when {
                                        authState.hasYouTubeScope -> "Cloud + YouTube Sync"
                                        authState.isCloudSynced -> "Cloud Backup Active"
                                        authState.isSignedIn -> "YouTube Permission Needed"
                                        else -> "Local Library"
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                                val lastSyncedAt = authState.lastSyncedAt
                                val subtitleText = when {
                                    lastSyncedAt != null ->
                                        "Synced ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(lastSyncedAt))}"
                                    pendingMutationCount > 0 && isCloud ->
                                        "$pendingMutationCount change${if (pendingMutationCount == 1) "" else "s"} waiting to sync"
                                    authState.isCloudSynced -> "Backed up privately"
                                    authState.isSignedIn -> "Authorize to sync YouTube"
                                    else -> "Optional backup & YouTube sync"
                                }
                                Text(
                                    text = subtitleText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = HampVidSemantic.colors.foregroundMuted
                                )
                            }
                        }

                        authState.statusMessage?.let { msg ->
                            val isNeutralStatus = msg.contains("cancelled", ignoreCase = true) ||
                                msg.contains("signed out", ignoreCase = true)
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isNeutralStatus) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    HampVidSemantic.colors.success
                                }
                            )
                        }
                        authState.nonBlockingNotice?.let { notice ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                                    .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp)
                                    .testTag("profile_nonblocking_notice"),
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
                                        .testTag("profile_dismiss_notice_button")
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

                        val profileErrorRaw = authState.errorMessage ?: cloudSyncError
                        if (!profileErrorRaw.isNullOrBlank()) {
                            val profileErrorContext = if (authState.errorMessage != null) {
                                ErrorContext.AUTH
                            } else {
                                ErrorContext.CLOUD_SYNC
                            }
                            val authErrorDetail = authState.errorDetail.takeIf { authState.errorMessage != null }
                            val mapped = remember(authErrorDetail, profileErrorRaw, profileErrorContext) {
                                authErrorDetail ?: AppErrorMapper.fromMessage(
                                    rawMessage = profileErrorRaw,
                                    context = profileErrorContext
                                )
                            }
                            FriendlyErrorCard(
                                error = mapped,
                                compact = true,
                                testTagPrefix = "profile_error"
                            )
                        }

                        if (!authState.isSignedIn) {
                            OutlinedButton(
                                onClick = {
                                    activity?.let { act ->
                                        viewModel.signInAndAuthorize(
                                            activity = act,
                                            onResolutionNeeded = { req -> authLauncher.launch(req) },
                                            onLegacySignInNeeded = { intent -> legacySignInLauncher.launch(intent) }
                                        )
                                    }
                                },
                                enabled = !authState.isAuthorizing && activity != null,
                                border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MaterialTheme.colorScheme.onBackground
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("profile_google_signin_button")
                            ) {
                                if (authState.isAuthorizing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onBackground
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Connecting…")
                                } else {
                                    Icon(
                                        imageVector = Icons.Filled.AccountCircle,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Sign in with Google")
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (!authState.hasYouTubeScope) {
                                    FilledTonalButton(
                                        onClick = {
                                            activity?.let { act ->
                                                viewModel.authorizeYouTube(act) { req ->
                                                    authLauncher.launch(req)
                                                }
                                            }
                                        },
                                        enabled = !authState.isAuthorizing && activity != null,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("profile_authorize_youtube_button")
                                    ) {
                                        if (authState.isAuthorizing) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text("Authorizing…")
                                        } else {
                                            Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Authorize YouTube")
                                        }
                                    }
                                } else {
                                    FilledTonalButton(
                                        onClick = { viewModel.syncNow() },
                                        enabled = !authState.isSyncing,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("profile_sync_now_button")
                                    ) {
                                        if (authState.isSyncing) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text("Syncing…")
                                        } else {
                                            Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Sync now")
                                        }
                                    }
                                }
                                OutlinedButton(
                                    onClick = { confirmSignOut = true },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("profile_sign_out_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.Logout,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("Sign out")
                                }
                            }
                        }
                    }
                }
            }

            // Subscriptions section — horizontal avatar strip when active, calm prompt when empty
            item(key = "subscriptions_section") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Subscriptions",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = subscriptions.size.toString(),
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                color = HampVidSemantic.colors.foregroundMuted
                            )
                            if (unreadSubCount > 0) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(MaterialTheme.colorScheme.primary)
                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                        .testTag("profile_subs_new_badge")
                                ) {
                                    Text(
                                        text = "$unreadSubCount new",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                }
                            }
                        }
                        if (subscriptions.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(role = Role.Button) { showSubscriptionsSheet = true }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .testTag("profile_manage_subs_button"),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Manage",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    if (subscriptions.isEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                                .testTag("profile_stat_following"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.PeopleOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Text(
                                text = "Follow creators from any video or channel page to see them here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = HampVidSemantic.colors.foregroundMuted,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    } else {
                        LazyRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("profile_stat_following"),
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(subscriptions, key = { it.channelId }) { sub ->
                                val hasNew = showSubscriptionBadges && subscriptionStatuses[sub.channelId]?.hasNewVideo == true
                                SubscriptionAvatarChip(
                                    sub = sub,
                                    hasNewBadge = hasNew,
                                    onClick = {
                                        if (hasNew) viewModel.markChannelSeen(sub.channelId)
                                        onOpenChannel(sub.channelId, sub.name, sub.thumbnail)
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Grouped Library & Quick Preferences card — replaces lonely Playlists row & dead space
            item(key = "quick_preferences_group") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Library & Quick Settings",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                    ) {
                        ProfilePreferenceRow(
                            icon = Icons.AutoMirrored.Outlined.List,
                            label = "Playlists",
                            value = playlists.size.toString(),
                            onClick = { onOpenLibraryTab("playlists") },
                            testTag = "profile_local_playlists_link"
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant,
                            thickness = 0.5.dp,
                            modifier = Modifier.padding(horizontal = 14.dp)
                        )
                        ProfilePreferenceRow(
                            icon = Icons.Outlined.Palette,
                            label = "Appearance",
                            value = themeMode.label,
                            onClick = onOpenAppearanceSettings,
                            testTag = "profile_pref_appearance"
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant,
                            thickness = 0.5.dp,
                            modifier = Modifier.padding(horizontal = 14.dp)
                        )
                        ProfilePreferenceRow(
                            icon = Icons.Outlined.Explore,
                            label = "Feed mode",
                            value = feedMode.label,
                            onClick = {
                                val next = when (feedMode) {
                                    FeedMode.FOR_YOU -> FeedMode.BALANCED
                                    FeedMode.BALANCED -> FeedMode.EXPLORE
                                    FeedMode.EXPLORE -> FeedMode.FOR_YOU
                                }
                                viewModel.setFeedMode(next)
                                snackbarScope.launch {
                                    snackbarHostState.currentSnackbarData?.dismiss()
                                    snackbarHostState.showSnackbar(
                                        message = "Feed mode: ${next.label}",
                                        duration = SnackbarDuration.Short
                                    )
                                }
                            },
                            showChevron = false,
                            trailingIcon = Icons.Outlined.Autorenew,
                            testTag = "profile_pref_feed_mode"
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant,
                            thickness = 0.5.dp,
                            modifier = Modifier.padding(horizontal = 14.dp)
                        )
                        ProfilePreferenceRow(
                            icon = Icons.Outlined.Tune,
                            label = "Quality & data saver",
                            value = qualitySummary,
                            onClick = onOpenPlaybackSettings,
                            testTag = "profile_pref_quality"
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant,
                            thickness = 0.5.dp,
                            modifier = Modifier.padding(horizontal = 14.dp)
                        )
                        ProfilePreferenceRow(
                            icon = Icons.Outlined.FastForward,
                            label = "SponsorBlock",
                            value = if (sponsorBlockEnabled) "On" else "Off",
                            onClick = onOpenSponsorBlockSettings,
                            testTag = "profile_pref_sponsorblock"
                        )
                    }
                }
            }
        }
    }
    SnackbarHost(
        hostState = snackbarHostState,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    )
    }

    if (showSubscriptionsSheet) {
        SubscriptionsModalSheet(
            subscriptions = subscriptions,
            showBadges = showSubscriptionBadges,
            statuses = subscriptionStatuses,
            onMarkChannelSeen = { viewModel.markChannelSeen(it) },
            onOpenChannel = { channelId, name, thumbnail ->
                showSubscriptionsSheet = false
                onOpenChannel(channelId, name, thumbnail)
            },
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
                    Text("Unsubscribe", color = HampVidSemantic.colors.destructive)
                }
            },
            dismissButton = {
                TextButton(onClick = { unsubscribeTarget = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (confirmSignOut) {
        SignOutConfirmDialog(
            pendingMutationCount = pendingMutationCount,
            likedCount = likedIds.size,
            historyCount = history.size,
            dislikedCount = dislikedIds.size,
            testTagPrefix = "signout",
            onDismiss = { confirmSignOut = false },
            onConfirmSignOut = { clearLikes, clearHistory, clearDislikes ->
                viewModel.signOut(
                    clearSyncedLikes = clearLikes,
                    clearHistory = clearHistory,
                    clearDislikes = clearDislikes
                )
                confirmSignOut = false
            }
        )
    }
}

private tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun LibraryTileCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    count: String,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .heightIn(min = 84.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(12.dp)
            .testTag(testTag),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(17.dp)
                )
            }
            Text(
                text = count,
                style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = HampVidSemantic.colors.foregroundMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SubscriptionAvatarChip(
    sub: SubscriptionEntity,
    hasNewBadge: Boolean,
    onClick: () -> Unit
) {
    val initials = remember(sub.name) {
        sub.name.trim().take(2).uppercase().ifEmpty { "CH" }
    }
    val fallbackColor = remember(sub.name) { mutedAvatarColor(sub.name) }
    Column(
        modifier = Modifier
            .width(68.dp)
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 4.dp, horizontal = 2.dp)
            .testTag("profile_sub_chip_${sub.channelId}"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(modifier = Modifier.size(52.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(fallbackColor)
                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = initials,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = HampVidColors.PlayerOverlayForeground
                )
                if (sub.thumbnail.isNotBlank()) {
                    AsyncImage(
                        model = sub.thumbnail,
                        contentDescription = sub.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            if (hasNewBadge) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.background)
                        .padding(2.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
            }
        }
        Text(
            text = sub.name,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun ProfilePreferenceRow(
    icon: ImageVector,
    label: String,
    value: String,
    onClick: () -> Unit,
    testTag: String,
    showChevron: Boolean = true,
    trailingIcon: ImageVector? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            color = HampVidSemantic.colors.foregroundMuted,
            maxLines = 1
        )
        if (trailingIcon != null) {
            Icon(
                imageVector = trailingIcon,
                contentDescription = null,
                tint = HampVidSemantic.colors.foregroundMuted,
                modifier = Modifier.size(18.dp)
            )
        } else if (showChevron) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = HampVidSemantic.colors.foregroundMuted
            )
        }
    }
}

@Composable
fun SubscriptionRow(
    sub: SubscriptionEntity,
    actionLabel: String,
    isDestructiveStyle: Boolean,
    hasNewBadge: Boolean = false,
    onRowClick: (() -> Unit)? = null,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onRowClick != null) {
                    Modifier.clickable(
                        role = Role.Button,
                        onClickLabel = "Open channel",
                        onClick = onRowClick
                    )
                } else Modifier
            )
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("subscription_row_${sub.channelId}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (sub.thumbnail.isNotBlank()) {
            AsyncImage(
                model = sub.thumbnail,
                contentDescription = sub.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            )
        } else {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = sub.name.take(1).uppercase().ifEmpty { "?" },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = sub.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (hasNewBadge) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(MaterialTheme.colorScheme.primary)
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                            .testTag("subscription_new_badge_${sub.channelId}")
                    ) {
                        Text(
                            text = "New",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }
            }
            Text(
                text = if (sub.isSyncedWithYouTube) "Synced with YouTube" else "Local subscription",
                style = MaterialTheme.typography.labelMedium,
                color = HampVidSemantic.colors.foregroundMuted
            )
        }
        Box(
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(14.dp))
                .clickable(role = Role.Button, onClick = onAction)
                .testTag("subscription_action_${sub.channelId}"),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (isDestructiveStyle) HampVidSemantic.colors.destructiveSoftBg
                        else MaterialTheme.colorScheme.surfaceVariant
                    )
                    .border(
                        0.5.dp,
                        if (isDestructiveStyle) HampVidSemantic.colors.destructiveSoftBorder
                        else MaterialTheme.colorScheme.outlineVariant,
                        RoundedCornerShape(14.dp)
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isDestructiveStyle) HampVidSemantic.colors.destructiveText
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubscriptionsModalSheet(
    subscriptions: List<SubscriptionEntity>,
    showBadges: Boolean = false,
    statuses: Map<String, SubscriptionChannelStatus> = emptyMap(),
    onMarkChannelSeen: (String) -> Unit = {},
    onOpenChannel: (String, String, String) -> Unit = { _, _, _ -> },
    onDismiss: () -> Unit,
    onUnsubscribe: (SubscriptionEntity) -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 28.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Subscriptions (${subscriptions.size})",
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onBackground
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.cd_close),
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)

            if (subscriptions.isEmpty()) {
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
                        modifier = Modifier.size(40.dp)
                    )
                    Text(
                        text = "No subscriptions yet",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "Channels you subscribe to in the video player will be listed here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = HampVidSemantic.colors.foregroundMuted,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxWidth()) {
                    items(subscriptions, key = { it.channelId }) { sub ->
                        val hasNew = showBadges && statuses[sub.channelId]?.hasNewVideo == true
                        SubscriptionRow(
                            sub = sub,
                            actionLabel = "Unsubscribe",
                            isDestructiveStyle = true,
                            hasNewBadge = hasNew,
                            onRowClick = {
                                if (hasNew) onMarkChannelSeen(sub.channelId)
                                onOpenChannel(sub.channelId, sub.name, sub.thumbnail)
                            },
                            onAction = { onUnsubscribe(sub) }
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant,
                            thickness = 0.5.dp,
                            modifier = Modifier.padding(horizontal = 14.dp)
                        )
                    }
                }
            }
        }
    }
}
