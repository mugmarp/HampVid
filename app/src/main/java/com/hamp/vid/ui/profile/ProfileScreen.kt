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
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PeopleOutline
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.hamp.vid.R
import com.hamp.vid.data.db.SubscriptionEntity
import com.hamp.vid.ui.theme.HampVidColors
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    viewModel: ProfileSettingsViewModel,
    onOpenSettings: () -> Unit,
    onOpenLibraryTab: (String) -> Unit,
    onOpenVideo: (videoId: String, title: String, channel: String, thumbnail: String) -> Unit,
    modifier: Modifier = Modifier,
    cloudSyncError: String? = null
) {
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val likedIds by viewModel.likedVideoIds.collectAsStateWithLifecycle()
    val savedIds by viewModel.savedVideoIds.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val subscriptions by viewModel.subscriptions.collectAsStateWithLifecycle()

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

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 840.dp),
            contentPadding = PaddingValues(bottom = 28.dp)
        ) {
            item(key = "profile_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 16.dp),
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
                                .size(58.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(58.dp)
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
                                fontSize = 28.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = authState.displayName?.takeIf { authState.isSignedIn && it.isNotBlank() }
                                    ?: stringResource(R.string.profile_title_anonymous),
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                                    .border(
                                        1.dp,
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
                                        RoundedCornerShape(10.dp)
                                    )
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = when {
                                        authState.hasYouTubeScope || authState.isCloudSynced -> Icons.Filled.CloudDone
                                        else -> Icons.Filled.VerifiedUser
                                    },
                                    contentDescription = null,
                                    tint = HampVidColors.Success,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = when {
                                        authState.hasYouTubeScope -> "Synced"
                                        authState.isCloudSynced -> "Cloud Synced"
                                        else -> "Private"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = authState.email?.takeIf { authState.isSignedIn && it.isNotBlank() }
                                ?: stringResource(R.string.profile_subtitle_anonymous),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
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
                            .background(HampVidColors.CardBackground)
                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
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
                                        authState.hasYouTubeScope -> "Cloud + YouTube Sync Connected"
                                        authState.isCloudSynced -> "Cloud Library Synced · YouTube optional"
                                        authState.isSignedIn -> "Signed in · Needs YouTube permission"
                                        else -> "Local Private Profile"
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                                val subtitleText = when {
                                    authState.lastSyncedAt != null ->
                                        "Last synced ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(authState.lastSyncedAt!!))}"
                                    authState.isCloudSynced -> authState.email ?: "Firestore cloud backup active"
                                    authState.isSignedIn -> authState.email ?: "Authorize YouTube scope to sync"
                                    else -> "Local SQLite only · Sign in with Google for Cloud Firestore backup & YouTube sync"
                                }
                                Text(
                                    text = subtitleText,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = HampVidColors.ForegroundMuted
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(HampVidColors.Success.copy(alpha = 0.15f))
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = when {
                                        authState.hasYouTubeScope || authState.isCloudSynced -> "Cloud"
                                        else -> "Local"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = HampVidColors.Success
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
                                    HampVidColors.Success
                                }
                            )
                        }
                        authState.nonBlockingNotice?.let { notice ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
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
                        (authState.errorMessage ?: cloudSyncError)?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = HampVidColors.Destructive
                            )
                        }

                        if (!authState.isSignedIn) {
                            Text(
                                text = "Anonymous use works offline with no account. Sign in with Google to back up your library to Cloud Firestore and optionally sync YouTube subscriptions and playlists.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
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

            item(key = "followed_channels") {
                Column(modifier = Modifier.padding(horizontal = 14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Subscriptions",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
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
                                    text = "Manage (${subscriptions.size})",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    if (subscriptions.isEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                                .padding(vertical = 24.dp, horizontal = 18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.PeopleOutline,
                                contentDescription = null,
                                tint = HampVidColors.ForegroundMuted,
                                modifier = Modifier.size(30.dp)
                            )
                            Text(
                                text = "No subscriptions yet.",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = "Tap \"Subscribe\" on any video to save it here.",
                                style = MaterialTheme.typography.labelMedium,
                                color = HampVidColors.ForegroundMuted,
                                textAlign = TextAlign.Center
                            )
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                        ) {
                            val preview = subscriptions.take(4)
                            preview.forEachIndexed { idx, sub ->
                                SubscriptionRow(
                                    sub = sub,
                                    actionLabel = "Subscribed",
                                    isDestructiveStyle = false,
                                    onAction = { unsubscribeTarget = sub }
                                )
                                if (idx < preview.lastIndex) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                                }
                            }
                        }
                    }
                }
            }

            item(key = "on_device_links") {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 20.dp)) {
                    Text(
                        text = "On this device",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button) { onOpenLibraryTab("playlists") }
                            .padding(vertical = 12.dp)
                            .testTag("profile_local_playlists_link"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.List,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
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
                            style = MaterialTheme.typography.bodyMedium,
                            color = HampVidColors.ForegroundMuted
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = HampVidColors.ForegroundMuted
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                }
            }

            item(key = "recently_watched_heading") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Recently watched",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    if (history.size > 5) {
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(role = Role.Button) { onOpenLibraryTab("history") }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .testTag("profile_see_all_history"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "See all",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            if (history.isEmpty()) {
                item(key = "history_empty") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
                            .padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.History,
                            contentDescription = null,
                            tint = HampVidColors.ForegroundMuted,
                            modifier = Modifier.size(30.dp)
                        )
                        Text(
                            text = "Videos you open will appear here.",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                }
            } else {
                items(history.take(5), key = { it.videoId }) { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button) {
                                onOpenVideo(item.videoId, item.title, item.channel, item.thumbnail)
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                            .testTag("profile_history_row_${item.videoId}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(104.dp)
                                .height(58.dp)
                                .clip(RoundedCornerShape(7.dp))
                                .background(MaterialTheme.colorScheme.surface)
                        ) {
                            if (item.thumbnail.isNotBlank()) {
                                AsyncImage(
                                    model = item.thumbnail,
                                    contentDescription = item.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = item.channel,
                                style = MaterialTheme.typography.labelMedium,
                                color = HampVidColors.ForegroundMuted,
                                maxLines = 1
                            )
                        }
                        Icon(
                            imageVector = Icons.Outlined.PlayCircle,
                            contentDescription = "Play ${item.title}",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        thickness = 0.5.dp,
                        modifier = Modifier.padding(horizontal = 14.dp)
                    )
                }
            }
        }
    }

    if (showSubscriptionsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSubscriptionsSheet = false },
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
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    IconButton(onClick = { showSubscriptionsSheet = false }) {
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
                            tint = HampVidColors.ForegroundMuted,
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
                            color = HampVidColors.ForegroundMuted,
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    subscriptions.forEach { sub ->
                        SubscriptionRow(
                            sub = sub,
                            actionLabel = "Unsubscribe",
                            isDestructiveStyle = true,
                            onAction = { unsubscribeTarget = sub }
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

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Sign out of Google?") },
            text = {
                Text("HampVid will clear cached YouTube account subscriptions and playlists. Your local playlists, history, saves, likes, and offline downloads stay intact.")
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
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 4.dp)
            .testTag(testTag),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = HampVidColors.ForegroundMuted,
            maxLines = 1
        )
    }
}

@Composable
private fun SubscriptionRow(
    sub: SubscriptionEntity,
    actionLabel: String,
    isDestructiveStyle: Boolean,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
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
            Text(
                text = sub.name,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (sub.isSyncedWithYouTube) "Synced with YouTube" else "Local Subscription",
                style = MaterialTheme.typography.labelMedium,
                color = HampVidColors.ForegroundMuted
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
                        if (isDestructiveStyle) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                        else MaterialTheme.colorScheme.surfaceVariant
                    )
                    .border(
                        1.dp,
                        if (isDestructiveStyle) MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)
                        else MaterialTheme.colorScheme.outline,
                        RoundedCornerShape(14.dp)
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isDestructiveStyle) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
