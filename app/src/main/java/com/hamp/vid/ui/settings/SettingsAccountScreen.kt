package com.hamp.vid.ui.settings

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hamp.vid.R
import com.hamp.vid.ui.profile.ProfileSettingsViewModel
import com.hamp.vid.ui.theme.HampVidSemantic

@Composable
fun SettingsAccountScreen(
    viewModel: ProfileSettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    val pendingMutationCount by viewModel.pendingMutationCount.collectAsStateWithLifecycle()
    val likedIds by viewModel.likedVideoIds.collectAsStateWithLifecycle()
    var clearLikesOnSignOut by remember { mutableStateOf(false) }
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
        item(key = "sync_scope_info") {
            SettingsSection(title = "WHAT SYNCS") {
                SettingsRow(
                    icon = Icons.Outlined.Sync,
                    label = "YouTube sync",
                    detail = "Subscriptions, custom playlists, likes & dislikes"
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                SettingsRow(
                    icon = Icons.Outlined.CloudDone,
                    label = "HampVid cloud backup",
                    detail = "Watch history, resume progress & saved videos (YouTube doesn’t expose history or Watch Later via its API)"
                )
            }
        }
        if (pendingMutationCount > 0) {
            item(key = "pending_sync_queue") {
                val pendingLabel = if (pendingMutationCount == 1) {
                    "1 change waiting to sync"
                } else {
                    "$pendingMutationCount changes waiting to sync"
                }
                SettingsSection {
                    SettingsRow(
                        icon = Icons.Outlined.Sync,
                        label = pendingLabel,
                        detail = if (authState.hasYouTubeScope) {
                            "Tap Sync now to send your queued YouTube updates."
                        } else {
                            "Reconnect YouTube access to finish sending queued updates."
                        },
                        onClick = if (authState.hasYouTubeScope && !authState.isSyncing) {
                            { viewModel.syncNow() }
                        } else null,
                        showProgress = authState.isSyncing,
                        testTag = "settings_pending_sync_row"
                    )
                }
            }
        }
        authState.statusMessage?.let { msg ->
            item(key = "account_status") {
                val isWarningStatus = msg.contains("couldn't", ignoreCase = true) ||
                    msg.contains("couldn’t", ignoreCase = true) ||
                    msg.contains("will retry", ignoreCase = true) ||
                    msg.contains("warning", ignoreCase = true) ||
                    msg.contains("reconnect", ignoreCase = true) ||
                    msg.contains("cleared", ignoreCase = true)
                val isNeutralStatus = msg.contains("cancelled", ignoreCase = true) ||
                    msg.contains("signed out", ignoreCase = true)
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        isWarningStatus -> MaterialTheme.colorScheme.primary
                        isNeutralStatus -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> HampVidSemantic.colors.success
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
                val mapped = remember(authState.errorDetail, err) {
                    authState.errorDetail ?: com.hamp.vid.data.AppErrorMapper.fromMessage(
                        rawMessage = err,
                        context = com.hamp.vid.domain.ErrorContext.AUTH
                    )
                }
                com.hamp.vid.ui.components.FriendlyErrorCard(
                    error = mapped,
                    compact = true,
                    testTagPrefix = "account_error"
                )
            }
        }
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
                    Text("Synced YouTube subscriptions and playlists will be cleared from cache. Local playlists, history, saves, and downloads stay on this device.")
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
                            .testTag("settings_signout_clear_likes_checkbox_row"),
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
                ) { Text("Cancel") }
            }
        )
    }
}

private tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
