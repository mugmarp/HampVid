package com.hamp.vid.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.PeopleOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hamp.vid.R
import com.hamp.vid.data.db.SubscriptionEntity
import com.hamp.vid.ui.profile.ProfileSettingsViewModel
import com.hamp.vid.ui.profile.SubscriptionRow
import com.hamp.vid.ui.theme.HampVidSemantic

@Composable
fun SettingsSubscriptionsScreen(
    viewModel: ProfileSettingsViewModel,
    onBack: () -> Unit,
    onOpenChannel: (String, String, String) -> Unit = { _, _, _ -> },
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
                            onRowClick = {
                                if (hasNew) viewModel.markChannelSeen(sub.channelId)
                                onOpenChannel(sub.channelId, sub.name, sub.thumbnail)
                            },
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
