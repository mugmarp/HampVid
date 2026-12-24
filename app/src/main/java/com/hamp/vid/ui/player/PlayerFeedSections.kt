package com.hamp.vid.ui.player

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.ui.components.mutedAvatarColor
import com.hamp.vid.ui.theme.HampVidColors
import com.hamp.vid.ui.theme.HampVidSemantic

@Composable
internal fun VideoInfoBlock(
    state: PlayerUiState,
    isSubscribed: Boolean,
    onToggleSubscribe: () -> Unit
) {
    Column(modifier = Modifier.padding(14.dp)) {
        Text(
            text = state.title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val initials = state.channel.trim().take(2).uppercase().ifEmpty { "YT" }
            val avatarFallbackBg = remember(state.channel) { mutedAvatarColor(state.channel) }
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(avatarFallbackBg),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = initials,
                    color = HampVidColors.PlayerOverlayForeground,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = state.channel.ifBlank { "YouTube" },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val subtitle = when {
                    state.details != null -> {
                        val d = state.details
                        val viewsLabel = MediaSelection.formatViewCount(d.views)
                        val ageLabel = if (d.livestream) "Live" else d.publishedAt.takeIf { it.isNotBlank() }
                        listOfNotNull(viewsLabel, ageLabel).joinToString(" · ").ifEmpty { "YouTube video" }
                    }
                    state.detailsLoading -> "Loading video details…"
                    state.detailsError != null -> "Stream unavailable"
                    else -> "YouTube video"
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = HampVidSemantic.colors.foregroundMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (state.channel.isNotBlank() || !state.details?.channelId.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(20.dp))
                        .background(
                            if (isSubscribed) MaterialTheme.colorScheme.surface
                            else MaterialTheme.colorScheme.primary
                        )
                        .border(
                            if (isSubscribed) 0.5.dp else 1.dp,
                            if (isSubscribed) MaterialTheme.colorScheme.outlineVariant else MaterialTheme.colorScheme.primary,
                            RoundedCornerShape(20.dp)
                        )
                        .clickable(role = Role.Button, onClick = onToggleSubscribe)
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .testTag("player_subscribe_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (isSubscribed) "Subscribed" else "Subscribe",
                        color = if (isSubscribed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onPrimary,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

private data class VideoActionSpec(
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val label: String,
    val shortLabel: String,
    val active: Boolean,
    val enabled: Boolean = true,
    val testTag: String,
    val onClick: () -> Unit
)

@Composable
internal fun VideoActionsRow(
    state: PlayerUiState,
    context: Context,
    isLiked: Boolean,
    isDisliked: Boolean = false,
    isSaved: Boolean,
    isDownloaded: Boolean,
    onToggleLike: () -> Unit,
    onToggleDislike: () -> Unit = {},
    onToggleSave: () -> Unit,
    onOpenPlaylistSheet: () -> Unit,
    onOpenDownload: () -> Unit,
    onToggleAudioOnly: () -> Unit = {}
) {
    val rawLikes = state.details?.likes?.takeIf { it.isNotBlank() && it != "0" }
    val likeShortLabel = rawLikes ?: "Like"
    val likeContentDescription = if (rawLikes != null) "$rawLikes likes" else "Like"
    val showAudioAction = state.activeSource != null && !state.offlineOnly
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)

    val actions = buildList {
        add(
            VideoActionSpec(
                icon = if (isLiked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                label = likeContentDescription,
                shortLabel = likeShortLabel,
                active = isLiked,
                testTag = "player_like_button",
                onClick = onToggleLike
            )
        )
        add(
            VideoActionSpec(
                icon = if (isDisliked) Icons.Filled.ThumbDown else Icons.Outlined.ThumbDown,
                label = "Dislike",
                shortLabel = "Dislike",
                active = isDisliked,
                testTag = "player_dislike_button",
                onClick = onToggleDislike
            )
        )
        add(
            VideoActionSpec(
                icon = Icons.Outlined.Share,
                label = "Share",
                shortLabel = "Share",
                active = false,
                testTag = "player_share_button",
                onClick = {
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, state.watchUrl)
                    }
                    context.startActivity(Intent.createChooser(share, state.title))
                }
            )
        )
        add(
            VideoActionSpec(
                icon = if (isSaved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                label = "Save",
                shortLabel = if (isSaved) "Saved" else "Save",
                active = isSaved,
                testTag = "player_save_button",
                onClick = onToggleSave
            )
        )
        add(
            VideoActionSpec(
                icon = Icons.AutoMirrored.Outlined.List,
                label = "Playlist",
                shortLabel = "List",
                active = false,
                testTag = "player_playlist_button",
                onClick = onOpenPlaylistSheet
            )
        )
        add(
            VideoActionSpec(
                icon = if (isDownloaded) Icons.Filled.CheckCircle else Icons.Outlined.CloudDownload,
                label = when {
                    state.resolvingDownload -> "Resolving…"
                    isDownloaded -> "Downloaded"
                    else -> "Download"
                },
                shortLabel = when {
                    state.resolvingDownload -> "…"
                    isDownloaded -> "Offline"
                    else -> "DL"
                },
                active = isDownloaded,
                enabled = !state.resolvingDownload,
                testTag = "player_download_button",
                onClick = onOpenDownload
            )
        )
        if (showAudioAction) {
            add(
                VideoActionSpec(
                    icon = if (state.audioOnlyMode) Icons.Filled.Headphones else Icons.Outlined.Headphones,
                    label = if (state.audioOnlyMode) "Audio on" else "Play as audio",
                    shortLabel = if (state.audioOnlyMode) "On" else "Audio",
                    active = state.audioOnlyMode,
                    testTag = "player_audio_only_button",
                    onClick = onToggleAudioOnly
                )
            )
        }
    }

    Column {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 4.dp)
        ) {
            val minItemWidthDp = 48f * fontScale
            val fitsSingleRow = maxWidth >= (actions.size * minItemWidthDp).dp
            if (fitsSingleRow) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    actions.forEach { action ->
                        PlayerActionButton(
                            icon = action.icon,
                            label = action.label,
                            shortLabel = action.shortLabel,
                            active = action.active,
                            enabled = action.enabled,
                            onClick = action.onClick,
                            testTag = action.testTag,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    actions.chunked(4).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            rowItems.forEach { action ->
                                PlayerActionButton(
                                    icon = action.icon,
                                    label = action.label,
                                    shortLabel = action.shortLabel,
                                    active = action.active,
                                    enabled = action.enabled,
                                    onClick = action.onClick,
                                    testTag = action.testTag,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            repeat(4 - rowItems.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
    }
}

internal fun LazyListScope.playerFeedDetailsItems(
    state: PlayerUiState,
    showNativeDiagnostics: Boolean,
    onToggleDiagnostics: () -> Unit,
    descriptionExpanded: Boolean,
    onToggleDescription: () -> Unit,
    onRetryDetails: () -> Unit,
    onRetryStreamError: () -> Unit,
    onPlayOnline: () -> Unit,
    onRetryComments: () -> Unit,
    onLoadMoreComments: () -> Unit,
    onRetryRelated: () -> Unit,
    onOpenVideo: (LiveVideo) -> Unit,
    onPrevious: () -> Unit = {},
    onNext: () -> Unit = {},
    onOpenQueue: () -> Unit = {},
    currentPositionMs: Long = 0L,
    onSeekToPosition: (Long) -> Unit = {}
) {
    if (state.queue.size > 1 || state.playlistName != null) {
        item(key = "queue_summary_card") {
            val nextItem = state.nextQueueItem
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClick = onOpenQueue)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("player_queue_summary_card"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.PlaylistPlay,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${state.playlistName ?: "Playback Queue"} · ${state.queueIndex + 1}/${state.queue.size}",
                        style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = nextItem?.let { "Next: ${it.title}" } ?: "End of queue",
                        style = MaterialTheme.typography.labelMedium,
                        color = HampVidSemantic.colors.foregroundMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onPrevious,
                    enabled = state.hasPrevious,
                    modifier = Modifier.testTag("player_feed_previous_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.SkipPrevious,
                        contentDescription = "Previous track",
                        tint = if (state.hasPrevious) MaterialTheme.colorScheme.onBackground else HampVidSemantic.colors.foregroundMuted.copy(alpha = 0.4f)
                    )
                }
                IconButton(
                    onClick = onNext,
                    enabled = nextItem != null,
                    modifier = Modifier.testTag("player_feed_next_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.SkipNext,
                        contentDescription = "Next track",
                        tint = if (nextItem != null) MaterialTheme.colorScheme.onBackground else HampVidSemantic.colors.foregroundMuted.copy(alpha = 0.4f)
                    )
                }
            }
        }
    }

    if (state.detailsError != null || state.playbackError != null || state.offlineOnly) {
        item(key = "error_controls") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                state.detailsError?.let { msg ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Couldn’t load this video",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Button(
                            onClick = onRetryDetails,
                            shape = RoundedCornerShape(18.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                            modifier = Modifier.testTag("player_retry_details_button")
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Try again")
                        }
                        TextButton(
                            onClick = onToggleDiagnostics,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("player_toggle_diagnostics_button")
                        ) {
                            Text(
                                text = if (showNativeDiagnostics) "Hide technical details" else "Show technical details",
                                style = MaterialTheme.typography.labelMedium,
                                color = HampVidSemantic.colors.foregroundMuted
                            )
                        }
                        if (showNativeDiagnostics) {
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.labelSmall,
                                color = HampVidSemantic.colors.foregroundMuted
                            )
                        }
                    }
                }
                state.playbackError?.let { msg ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (!state.offlineOnly) {
                            Button(
                                onClick = onRetryStreamError,
                                shape = RoundedCornerShape(18.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                modifier = Modifier.testTag("player_retry_playback_error_button")
                            ) {
                                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Retry stream")
                            }
                        }
                    }
                }
                if (state.offlineOnly) {
                    Button(
                        onClick = onPlayOnline,
                        shape = RoundedCornerShape(18.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        modifier = Modifier.testTag("player_play_online_button")
                    ) {
                        Text("Play online")
                    }
                }
            }
        }
    }

    val chapters = state.details?.chapters.orEmpty()
    if (chapters.size >= 2) {
        item(key = "chapters_row") {
            val activeChapter = MediaSelection.chapterAt(chapters, currentPositionMs)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
            ) {
                Text(
                    text = "Chapters",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(horizontal = 14.dp)
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(chapters, key = { "chap_${it.startMs}_${it.title}" }) { chapter ->
                        val isActive = activeChapter == chapter
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(role = Role.Button) { onSeekToPosition(chapter.startMs) }
                                .testTag("player_chapter_chip_${chapter.startMs}"),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (isActive) {
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                        } else {
                                            MaterialTheme.colorScheme.surface
                                        }
                                    )
                                    .border(
                                        1.dp,
                                        if (isActive) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.outlineVariant
                                        },
                                        RoundedCornerShape(10.dp)
                                    )
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = formatPlayerTime(chapter.startMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = chapter.title,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val desc = state.details?.description.orEmpty()
    if (desc.isNotBlank()) {
        item(key = "description") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        role = Role.Button,
                        onClickLabel = if (descriptionExpanded) "Collapse description" else "Expand description",
                        onClick = onToggleDescription
                    )
                    .padding(horizontal = 14.dp, vertical = 14.dp)
            ) {
                Text(
                    text = desc,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (descriptionExpanded) Int.MAX_VALUE else 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
        }
    }

    item(key = "comments_header") {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 16.dp)) {
            val countSuffix = state.commentCount?.let { " · $it" }.orEmpty()
            Text(
                text = "Comments$countSuffix",
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(modifier = Modifier.height(10.dp))
            when {
                state.offlineOnly && state.comments.isNotEmpty() -> {
                    Text(
                        text = "Saved offline for this video",
                        style = MaterialTheme.typography.labelMedium,
                        color = HampVidSemantic.colors.foregroundMuted
                    )
                }
                state.offlineOnly && state.commentsDisabled -> {
                    Text(
                        text = "Comments are turned off for this video.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                state.offlineOnly -> {
                    Text(
                        text = "Comments are available when you play online.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                state.commentsError != null -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = state.commentsError,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = onRetryComments,
                            shape = RoundedCornerShape(18.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                        ) {
                            Text("Retry comments")
                        }
                    }
                }
                state.commentsLoading -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Loading comments…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                state.comments.isEmpty() -> {
                    Text(
                        text = if (state.commentsDisabled) {
                            "Comments are turned off for this video."
                        } else {
                            "No comments were returned."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    if (state.comments.isNotEmpty()) {
        items(state.comments, key = { "c_${it.id}" }) { comment ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = comment.author.trim().removePrefix("@").take(1).uppercase().ifEmpty { "?" },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (comment.thumbnail.isNotBlank()) {
                        AsyncImage(
                            model = comment.thumbnail,
                            contentDescription = comment.author,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = comment.author,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        if (comment.published.isNotBlank()) {
                            Text(
                                text = comment.published,
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                color = HampVidSemantic.colors.foregroundMuted
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    var commentExpanded by remember(comment.id) { mutableStateOf(false) }
                    var commentOverflows by remember(comment.id) { mutableStateOf(false) }
                    Text(
                        text = comment.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (commentExpanded) Int.MAX_VALUE else 4,
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = { result ->
                            if (!commentExpanded) {
                                commentOverflows = result.hasVisualOverflow
                            }
                        }
                    )
                    if (commentOverflows || commentExpanded) {
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clickable(role = Role.Button) { commentExpanded = !commentExpanded },
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Text(
                                text = if (commentExpanded) "Show less" else "Read more",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    if (comment.likes > 0) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = if (comment.likes == 1L) "1 like" else "${comment.likes} likes",
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = HampVidSemantic.colors.foregroundMuted
                        )
                    }
                }
            }
        }

        if (state.commentsNextPage != null && !state.commentsDisabled) {
            item(key = "load_more_comments") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    state.commentsPageError?.let { err ->
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Button(
                        onClick = onLoadMoreComments,
                        enabled = !state.commentsLoadingMore,
                        shape = RoundedCornerShape(18.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        modifier = Modifier.testTag("player_load_more_comments_button")
                    ) {
                        if (state.commentsLoadingMore) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Text(
                                if (state.commentsPageError != null) "Retry more comments" else "Load more comments"
                            )
                        }
                    }
                }
            }
        }
    }

    if (!state.offlineOnly && state.showRelatedContent) {
        item(key = "up_next_header") {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp)) {
                Text(
                    text = "Up Next",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                if (state.relatedLoading) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Loading related videos…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                state.relatedError?.let { err ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Button(
                        onClick = onRetryRelated,
                        shape = RoundedCornerShape(18.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                    ) {
                        Text("Retry related videos")
                    }
                }
            }
        }

        items(state.relatedVideos, key = { "rel_${it.id}" }) { rel ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { onOpenVideo(rel) }
                    .padding(horizontal = 14.dp, vertical = 7.dp)
                    .testTag("player_up_next_${rel.id}"),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(140.dp)
                        .height(79.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surface)
                ) {
                    if (rel.thumbnail.isNotBlank()) {
                        AsyncImage(
                            model = rel.thumbnail,
                            contentDescription = rel.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    val relDuration = rel.duration?.takeIf { it.isNotBlank() }
                    if (relDuration != null) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(4.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(HampVidColors.PlayerBadgeScrim)
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = relDuration,
                                color = HampVidColors.PlayerOverlayForeground,
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = rel.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    val relStats = listOfNotNull(
                        rel.channel.takeIf { it.isNotBlank() },
                        MediaSelection.formatViewCount(rel.views),
                        rel.publishedAt.takeIf { it.isNotBlank() }
                    ).joinToString(" · ")
                    Text(
                        text = relStats.ifEmpty { "YouTube video" },
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = HampVidSemantic.colors.foregroundMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
