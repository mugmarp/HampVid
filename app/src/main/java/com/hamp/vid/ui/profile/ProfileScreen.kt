package com.hamp.vid.ui.profile

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PeopleOutline
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.hamp.vid.data.db.SubscriptionEntity
import com.hamp.vid.ui.theme.HampVidSemantic
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    viewModel: ProfileSettingsViewModel,
    onOpenSettings: () -> Unit,
    onOpenLibraryTab: (String) -> Unit,
    modifier: Modifier = Modifier,
    cloudSyncError: String? = null
) {
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val likedIds by viewModel.likedVideoIds.collectAsStateWithLifecycle()
    val savedIds by viewModel.savedVideoIds.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val subscriptions by viewModel.subscriptions.collectAsStateWithLifecycle()
    val pendingMutationCount by viewModel.pendingMutationCount.collectAsStateWithLifecycle()
    val showSubscriptionBadges by viewModel.showSubscriptionBadges.collectAsStateWithLifecycle()
    val subscriptionStatuses by viewModel.subscriptionStatuses.collectAsStateWithLifecycle()
    val unreadSubCount = if (showSubscriptionBadges) {
        subscriptions.count { subscriptionStatuses[it.channelId]?.hasNewVideo == true }
    } else 0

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
    var clearLikesOnSignOut by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        com.hamp.vid.ui.components.HampVidTopBarSurface {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                val avatarUrl = authState.avatarUrl
                if (authState.isSignedIn && !avatarUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = avatarUrl,
                        contentDescription = authState.displayName ?: "Google account avatar",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(54.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center
                    ) {
                        val initial = authState.displayName
                            ?.takeIf { authState.isSignedIn && it.isNotBlank() }
                            ?.take(1)
                            ?.uppercase()
                            ?: "H"
                        Text(
                            text = initial,
                            color = MaterialTheme.colorScheme.onPrimary,
                            style = MaterialTheme.typography.displaySmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = authState.displayName?.takeIf { authState.isSignedIn && it.isNotBlank() }
                            ?: stringResource(R.string.profile_title_anonymous),
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    authState.email?.takeIf { authState.isSignedIn && it.isNotBlank() }?.let { email ->
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = email,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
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
            contentPadding = PaddingValues(top = 14.dp, bottom = 28.dp)
        ) {
            item(key = "stats_row") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatPill(
                        label = "History",
                        value = history.size.toString(),
                        onClick = { onOpenLibraryTab("history") },
                        testTag = "profile_stat_history",
                        modifier = Modifier.weight(1f)
                    )
                    StatPill(
                        label = "Liked",
                        value = likedIds.size.toString(),
                        onClick = { onOpenLibraryTab("liked") },
                        testTag = "profile_stat_liked",
                        modifier = Modifier.weight(1f)
                    )
                    StatPill(
                        label = "Saved",
                        value = savedIds.size.toString(),
                        onClick = { onOpenLibraryTab("saved") },
                        testTag = "profile_stat_saved",
                        modifier = Modifier.weight(1f)
                    )
                    StatPill(
                        label = "Subscriptions",
                        value = subscriptions.size.toString(),
                        onClick = { showSubscriptionsSheet = true },
                        testTag = "profile_stat_following",
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            item(key = "account_bridge") {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 20.dp)) {
                    Text(
                        text = "YouTube Account Sync (Optional)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(HampVidSemantic.colors.cardBackground)
                            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = when {
                                        authState.hasYouTubeScope -> Icons.Filled.CloudDone
                                        authState.isSignedIn -> Icons.Filled.AccountCircle
                                        else -> Icons.Filled.Lock
                                    },
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = when {
                                        authState.hasYouTubeScope -> "Cloud + YouTube Sync"
                                        authState.isCloudSynced -> "Cloud Backup Active"
                                        authState.isSignedIn -> "YouTube Permission Needed"
                                        else -> "Local Library"
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                                val lastSyncedAt = authState.lastSyncedAt
                                val subtitleText = when {
                                    lastSyncedAt != null ->
                                        "Synced ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(lastSyncedAt))}"
                                    authState.isCloudSynced -> "Backed up privately"
                                    authState.isSignedIn -> "Authorize to sync YouTube"
                                    else -> "Optional backup & YouTube sync"
                                }
                                Text(
                                    text = subtitleText,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = HampVidSemantic.colors.foregroundMuted
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(HampVidSemantic.colors.success.copy(alpha = 0.15f))
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = when {
                                        authState.hasYouTubeScope || authState.isCloudSynced -> "Cloud"
                                        else -> "Local"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = HampVidSemantic.colors.success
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
                                com.hamp.vid.domain.ErrorContext.AUTH
                            } else {
                                com.hamp.vid.domain.ErrorContext.CLOUD_SYNC
                            }
                            val authErrorDetail = authState.errorDetail.takeIf { authState.errorMessage != null }
                            val mapped = remember(authErrorDetail, profileErrorRaw, profileErrorContext) {
                                authErrorDetail ?: com.hamp.vid.data.AppErrorMapper.fromMessage(
                                    rawMessage = profileErrorRaw,
                                    context = profileErrorContext
                                )
                            }
                            com.hamp.vid.ui.components.FriendlyErrorCard(
                                error = mapped,
                                compact = true,
                                testTagPrefix = "profile_error"
                            )
                        }

                        if (!authState.isSignedIn) {
                            Button(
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
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("profile_google_signin_button")
                            ) {
                                if (authState.isAuthorizing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Connecting…")
                                } else {
                                    Icon(Icons.Filled.AccountCircle, contentDescription = null)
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
                                    Button(
                                        onClick = {
                                            activity?.let { act ->
                                                viewModel.authorizeYouTube(act) { req ->
                                                    authLauncher.launch(req)
                                                }
                                            }
                                        },
                                        enabled = !authState.isAuthorizing && activity != null,
                                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("profile_authorize_youtube_button")
                                    ) {
                                        if (authState.isAuthorizing) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                                color = MaterialTheme.colorScheme.onPrimary
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text("Authorizing…")
                                        } else {
                                            Icon(Icons.Filled.Sync, contentDescription = null)
                                            Spacer(Modifier.width(6.dp))
                                            Text("Authorize YouTube")
                                        }
                                    }
                                } else {
                                    Button(
                                        onClick = { viewModel.syncNow() },
                                        enabled = !authState.isSyncing,
                                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("profile_sync_now_button")
                                    ) {
                                        if (authState.isSyncing) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                                color = MaterialTheme.colorScheme.onPrimary
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text("Syncing…")
                                        } else {
                                            Icon(Icons.Filled.Sync, contentDescription = null)
                                            Spacer(Modifier.width(6.dp))
                                            Text("Sync now")
                                        }
                                    }
                                }
                                OutlinedButton(
                                    onClick = { confirmSignOut = true },
                                    modifier = Modifier.testTag("profile_sign_out_button")
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Sign out")
                                }
                            }
                        }
                    }
                }
            }

            if (subscriptions.isNotEmpty()) {
                item(key = "followed_channels") {
                    Column(modifier = Modifier.padding(horizontal = 14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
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
                                    text = "Manage (${subscriptions.size})",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                        ) {
                            val preview = subscriptions.take(4)
                            preview.forEachIndexed { idx, sub ->
                                val hasNew = showSubscriptionBadges && subscriptionStatuses[sub.channelId]?.hasNewVideo == true
                                SubscriptionRow(
                                    sub = sub,
                                    actionLabel = "Subscribed",
                                    isDestructiveStyle = false,
                                    hasNewBadge = hasNew,
                                    onRowClick = if (hasNew) ({ viewModel.markChannelSeen(sub.channelId) }) else null,
                                    onAction = { unsubscribeTarget = sub }
                                )
                                if (idx < preview.lastIndex) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }
            }

            item(key = "playlists_link") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                        .clickable(role = Role.Button) { onOpenLibraryTab("playlists") }
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .testTag("profile_local_playlists_link"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.List,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Text(
                        text = "Playlists",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = playlists.size.toString(),
                        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        color = HampVidSemantic.colors.foregroundMuted
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = HampVidSemantic.colors.foregroundMuted
                    )
                }
            }
        }
    }

    if (showSubscriptionsSheet) {
        SubscriptionsModalSheet(
            subscriptions = subscriptions,
            showBadges = showSubscriptionBadges,
            statuses = subscriptionStatuses,
            onMarkChannelSeen = { viewModel.markChannelSeen(it) },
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
        AlertDialog(
            onDismissRequest = {
                confirmSignOut = false
                clearLikesOnSignOut = false
            },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Sign out of Google?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("HampVid will clear cached YouTube subscriptions and playlists. Your local playlists, history, saves, and offline downloads stay intact.")
                    if (pendingMutationCount > 0) {
                        val pendingLabel = if (pendingMutationCount == 1) {
                            "1 unsent offline change will be discarded."
                        } else {
                            "$pendingMutationCount unsent offline changes will be discarded."
                        }
                        Text(
                            text = pendingLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = HampVidSemantic.colors.destructive,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(role = Role.Checkbox) { clearLikesOnSignOut = !clearLikesOnSignOut }
                            .padding(vertical = 2.dp)
                            .testTag("signout_clear_likes_checkbox_row"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Checkbox(
                            checked = clearLikesOnSignOut,
                            onCheckedChange = null
                        )
                        Text(
                            text = "Also remove all cached liked videos (${likedIds.size}) from this device",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.signOut(clearSyncedLikes = clearLikesOnSignOut)
                        confirmSignOut = false
                        clearLikesOnSignOut = false
                    }
                ) {
                    Text("Sign out", color = HampVidSemantic.colors.destructive)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        confirmSignOut = false
                        clearLikesOnSignOut = false
                    }
                ) {
                    Text("Cancel")
                }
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
private fun StatPill(
    label: String,
    value: String,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 4.dp)
            .testTag(testTag),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = HampVidSemantic.colors.foregroundMuted,
            maxLines = 1
        )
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
                        onClickLabel = if (hasNewBadge) "Mark as seen" else null,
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
    statuses: Map<String, com.hamp.vid.data.SubscriptionChannelStatus> = emptyMap(),
    onMarkChannelSeen: (String) -> Unit = {},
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
                            onRowClick = if (hasNew) ({ onMarkChannelSeen(sub.channelId) }) else null,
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
