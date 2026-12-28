package com.hamp.vid.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hamp.vid.ui.theme.HampVidSemantic

/**
 * Shared confirmation dialog for signing out of Google with opt-in checkboxes
 * to remove cached likes, watch history, or disliked videos from this device.
 */
@Composable
fun SignOutConfirmDialog(
    pendingMutationCount: Int,
    likedCount: Int,
    historyCount: Int,
    dislikedCount: Int,
    testTagPrefix: String,
    onDismiss: () -> Unit,
    onConfirmSignOut: (clearLikes: Boolean, clearHistory: Boolean, clearDislikes: Boolean) -> Unit
) {
    var clearLikes by remember { mutableStateOf(false) }
    var clearHistory by remember { mutableStateOf(false) }
    var clearDislikes by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("Sign out of Google?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "HampVid will clear cached YouTube subscriptions and playlists. Your local playlists, saves, and offline downloads stay intact."
                )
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
                SignOutClearOptionRow(
                    checked = clearLikes,
                    label = "Also remove all cached liked videos ($likedCount) from this device",
                    testTag = "${testTagPrefix}_clear_likes_checkbox_row",
                    onToggle = { clearLikes = !clearLikes }
                )
                SignOutClearOptionRow(
                    checked = clearHistory,
                    label = "Also clear watch history ($historyCount) from this device",
                    testTag = "${testTagPrefix}_clear_history_checkbox_row",
                    onToggle = { clearHistory = !clearHistory }
                )
                SignOutClearOptionRow(
                    checked = clearDislikes,
                    label = "Also clear disliked videos ($dislikedCount) from this device",
                    testTag = "${testTagPrefix}_clear_dislikes_checkbox_row",
                    onToggle = { clearDislikes = !clearDislikes }
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirmSignOut(clearLikes, clearHistory, clearDislikes) },
                modifier = Modifier.testTag("${testTagPrefix}_confirm_button")
            ) {
                Text("Sign out", color = HampVidSemantic.colors.destructive)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun SignOutClearOptionRow(
    checked: Boolean,
    label: String,
    testTag: String,
    onToggle: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Checkbox, onClick = onToggle)
            .padding(vertical = 2.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = null
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
