package com.hamp.vid.ui.components

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.QueuePlayNext
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.WatchLater
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.ui.theme.HampVidSemantic

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoOptionsSheet(
    video: LiveVideo,
    isSaved: Boolean,
    onDismiss: () -> Unit,
    onAddToQueue: ((LiveVideo) -> Unit)? = null,
    onPlayNext: ((LiveVideo) -> Unit)? = null,
    onPlayLast: ((LiveVideo) -> Unit)? = null,
    onDownload: ((LiveVideo) -> Unit)? = null,
    onToggleSave: ((LiveVideo) -> Unit)? = null,
    onSaveToPlaylist: ((LiveVideo) -> Unit)? = null
) {
    val context = LocalContext.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
                .testTag("video_options_sheet")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(88.dp)
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    if (video.thumbnail.isNotBlank()) {
                        AsyncImage(
                            model = video.thumbnail,
                            contentDescription = video.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.matchParentSize()
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = video.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (video.channel.isNotBlank()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = video.channel,
                            style = MaterialTheme.typography.labelMedium,
                            color = HampVidSemantic.colors.foregroundMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("video_options_close")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Close options",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)

            if (onAddToQueue != null) {
                VideoOptionRow(
                    icon = Icons.AutoMirrored.Outlined.QueueMusic,
                    label = "Add to queue",
                    testTag = "video_option_add_to_queue",
                    onClick = {
                        onDismiss()
                        onAddToQueue(video)
                    }
                )
            }
            if (onPlayNext != null) {
                VideoOptionRow(
                    icon = Icons.Outlined.QueuePlayNext,
                    label = "Play next in queue",
                    testTag = "video_option_play_next",
                    onClick = {
                        onDismiss()
                        onPlayNext(video)
                    }
                )
            }
            if (onPlayLast != null) {
                VideoOptionRow(
                    icon = Icons.AutoMirrored.Outlined.PlaylistPlay,
                    label = "Play last in queue",
                    testTag = "video_option_play_last",
                    onClick = {
                        onDismiss()
                        onPlayLast(video)
                    }
                )
            }
            if (onDownload != null) {
                VideoOptionRow(
                    icon = Icons.Outlined.Download,
                    label = "Download",
                    testTag = "video_option_download",
                    onClick = {
                        onDismiss()
                        onDownload(video)
                    }
                )
            }
            if (onToggleSave != null) {
                VideoOptionRow(
                    icon = if (isSaved) Icons.Filled.Bookmark else Icons.Outlined.WatchLater,
                    label = if (isSaved) "Remove from Watch later" else "Save to Watch later",
                    highlight = isSaved,
                    testTag = "video_option_watch_later",
                    onClick = {
                        onDismiss()
                        onToggleSave(video)
                    }
                )
            }
            if (onSaveToPlaylist != null) {
                VideoOptionRow(
                    icon = Icons.AutoMirrored.Outlined.PlaylistAdd,
                    label = "Save to playlist",
                    testTag = "video_option_save_playlist",
                    onClick = {
                        onDismiss()
                        onSaveToPlaylist(video)
                    }
                )
            }
            VideoOptionRow(
                icon = Icons.Outlined.Share,
                label = "Share",
                testTag = "video_option_share",
                onClick = {
                    onDismiss()
                    val url = video.watchUrl.ifBlank { "https://www.youtube.com/watch?v=${video.id}" }
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, video.title)
                        putExtra(Intent.EXTRA_TEXT, url)
                    }
                    runCatching {
                        context.startActivity(Intent.createChooser(intent, "Share video"))
                    }
                }
            )
        }
    }
}

@Composable
private fun VideoOptionRow(
    icon: ImageVector,
    label: String,
    testTag: String,
    highlight: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(22.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SaveVideoToPlaylistSheet(
    video: LiveVideo,
    isSaved: Boolean,
    playlists: List<com.hamp.vid.data.db.PlaylistModel>,
    onDismiss: () -> Unit,
    onToggleSave: () -> Unit,
    onTogglePlaylist: (playlistId: String, playlistName: String, currentlyAdded: Boolean) -> Unit,
    onOpenPlaylists: () -> Unit
) {
    val editablePlaylists = playlists.filterNot { it.isLikedVideosSystemPlaylist }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 8.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Save to…",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("video_save_sheet_close")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Close save sheet",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (isSaved) MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
                        else MaterialTheme.colorScheme.surface
                    )
                    .semantics {
                        stateDescription = if (isSaved) "Saved" else "Not saved"
                    }
                    .toggleable(
                        value = isSaved,
                        role = Role.Checkbox,
                        onValueChange = { onToggleSave() }
                    )
                    .padding(horizontal = 8.dp, vertical = 10.dp)
                    .testTag("video_save_sheet_watch_later"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = if (isSaved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Saved (Watch later)",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "This device & HampVid Cloud Backup",
                        style = MaterialTheme.typography.labelSmall,
                        color = HampVidSemantic.colors.foregroundMuted
                    )
                }
                Icon(
                    imageVector = if (isSaved) Icons.Filled.CheckCircle else Icons.Outlined.AddCircleOutline,
                    contentDescription = null,
                    tint = if (isSaved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (editablePlaylists.isEmpty()) {
                    androidx.compose.material3.TextButton(
                        onClick = {
                            onDismiss()
                            onOpenPlaylists()
                        }
                    ) {
                        Text("Open playlists")
                    }
                } else {
                    editablePlaylists.forEach { playlist ->
                        val added = video.id in playlist.videoIds
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .semantics {
                                    stateDescription = if (added) "Added" else "Not added"
                                }
                                .toggleable(
                                    value = added,
                                    role = Role.Checkbox,
                                    onValueChange = {
                                        onTogglePlaylist(playlist.id, playlist.name, added)
                                    }
                                )
                                .padding(horizontal = 8.dp, vertical = 8.dp)
                                .testTag("video_save_sheet_playlist_${playlist.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            androidx.compose.material3.Checkbox(
                                checked = added,
                                onCheckedChange = null
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = playlist.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${playlist.videoIds.size} videos",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = HampVidSemantic.colors.foregroundMuted
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
