package com.hamp.vid.ui.player

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.positionChange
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
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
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
import com.hamp.vid.domain.LiveState
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.ui.components.mutedAvatarColor
import com.hamp.vid.ui.theme.HampVidColors
import com.hamp.vid.ui.theme.HampVidSemantic

@Composable
internal fun VideoInfoBlock(
    state: PlayerUiState,
    isSubscribed: Boolean,
    onToggleSubscribe: () -> Unit,
    onOpenDescription: () -> Unit = {},
    onPullDownFullscreen: (() -> Unit)? = null,
    onOpenChannel: (() -> Unit)? = null,
    canPullDownFullscreen: () -> Boolean = { true }
) {
    val density = LocalDensity.current
    val pullThresholdPx = remember(density) { with(density) { 48.dp.toPx() } }
    val titleDragModifier = if (onPullDownFullscreen != null) {
        Modifier.pointerInput(pullThresholdPx, onPullDownFullscreen) {
            val touchSlop = viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (!canPullDownFullscreen()) return@awaitEachGesture
                var totalDy = 0f
                var totalDx = 0f
                var fired = false
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    val delta = change.positionChange()
                    totalDx += delta.x
                    totalDy += delta.y
                    if (totalDy < -touchSlop || (kotlin.math.abs(totalDx) > touchSlop && kotlin.math.abs(totalDx) > kotlin.math.abs(totalDy))) {
                        break
                    }
                    if (!fired && totalDy >= pullThresholdPx) {
                        if (!canPullDownFullscreen()) break
                        fired = true
                        change.consume()
                        onPullDownFullscreen()
                        break
                    }
                }
            }
        }
    } else {
        Modifier
    }
    val rawViews = state.details?.views?.takeIf { it.isNotBlank() && it != "0" }
        ?: state.watchNextViews.takeIf { it.isNotBlank() }
    val rawPublished = state.details?.publishedAt?.takeIf { it.isNotBlank() }
        ?: state.watchNextRelativeDate.takeIf { it.isNotBlank() }
        ?: state.watchNextDateText.takeIf { it.isNotBlank() }
    val formattedDate = remember(rawPublished) {
        MediaSelection.formatPublishedDate(rawPublished)
    }
    val compactViews = remember(rawViews) {
        MediaSelection.formatCompactViewCount(rawViews)
    }
    val liveState = state.details?.liveState
    val statusBadge = rememberVideoStatusBadge(
        liveState = liveState,
        isRecent = formattedDate?.isRecent == true
    )
    val ageLabel = when {
        liveState == LiveState.LIVE -> "Live now"
        liveState == LiveState.UPCOMING -> formattedDate?.relative ?: "Upcoming"
        state.watchNextRelativeDate.isNotBlank() -> MediaSelection.formatPublishedDate(state.watchNextRelativeDate)?.relative
        formattedDate != null -> formattedDate.relative
        else -> null
    }
    val metaSummary = when {
        compactViews != null || ageLabel != null ->
            listOfNotNull(compactViews, ageLabel).joinToString(" · ")
        state.detailsLoading -> "Loading details…"
        state.detailsError != null -> "Details unavailable"
        else -> "Video info"
    }

    Column(modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 6.dp)) {
        Text(
            text = state.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .then(titleDragModifier)
                .clickable(role = Role.Button, onClick = onOpenDescription)
                .testTag("player_video_title")
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(8.dp))
                .clickable(
                    role = Role.Button,
                    onClickLabel = "Open video description",
                    onClick = onOpenDescription
                )
                .padding(vertical = 4.dp)
                .testTag("player_metadata_more_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (statusBadge != null) {
                VideoStatusPill(badge = statusBadge)
            }
            Text(
                text = metaSummary,
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = HampVidSemantic.colors.foregroundMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            Text(
                text = "…more",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val initials = state.channel.trim().take(2).uppercase().ifEmpty { "YT" }
            val avatarFallbackBg = remember(state.channel) { mutedAvatarColor(state.channel) }
            val hasChannel = state.channel.isNotBlank() || !state.details?.channelId.isNullOrBlank()
            val channelClickModifier = if (onOpenChannel != null && hasChannel) {
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(role = Role.Button, onClick = onOpenChannel)
                    .testTag("player_channel_button")
            } else {
                Modifier
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .then(channelClickModifier)
                    .padding(vertical = 2.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(avatarFallbackBg),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = initials,
                        color = HampVidColors.PlayerOverlayForeground,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Text(
                    text = state.channel.ifBlank { "YouTube" },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onBackground,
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
    val badgeText: String? = null,
    val active: Boolean,
    val enabled: Boolean = true,
    val testTag: String,
    val onClick: () -> Unit,
    val onLongClick: (() -> Unit)? = null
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
        ?: state.watchNextLikes.takeIf { it.isNotBlank() && it != "0" }
    val compactLikes = remember(rawLikes) { MediaSelection.formatCompactLikeCount(rawLikes) }
    val likeContentDescription = if (compactLikes != null) "Like ($compactLikes)" else "Like"
    val showAudioAction = state.activeSource != null &&
        !com.hamp.vid.playback.isLikelyAudioOnlyUri(state.localUri)

    val actions = buildList {
        add(
            VideoActionSpec(
                icon = if (isLiked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
                label = likeContentDescription,
                badgeText = compactLikes,
                active = isLiked,
                testTag = "player_like_button",
                onClick = onToggleLike
            )
        )
        add(
            VideoActionSpec(
                icon = if (isDisliked) Icons.Filled.ThumbDown else Icons.Outlined.ThumbDown,
                label = "Dislike",
                active = isDisliked,
                testTag = "player_dislike_button",
                onClick = onToggleDislike
            )
        )
        add(
            VideoActionSpec(
                icon = Icons.Outlined.Share,
                label = "Share",
                active = false,
                testTag = "player_share_button",
                onClick = {
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, state.watchUrl)
                    }
                    runCatching {
                        context.startActivity(Intent.createChooser(share, state.title))
                    }.onFailure {
                        android.widget.Toast.makeText(
                            context,
                            "No app available to share",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            )
        )
        add(
            VideoActionSpec(
                icon = if (isSaved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                label = if (isSaved) "Saved — manage playlists" else "Save to playlist",
                active = isSaved,
                testTag = "player_save_button",
                onClick = onOpenPlaylistSheet,
                onLongClick = onToggleSave
            )
        )
        add(
            VideoActionSpec(
                icon = if (isDownloaded) Icons.Filled.CheckCircle else Icons.Outlined.CloudDownload,
                label = when {
                    state.resolvingDownload -> "Resolving download…"
                    isDownloaded -> "Downloaded"
                    else -> "Download"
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
                    label = if (state.audioOnlyMode) "Switch to video" else "Play as audio",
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
                .padding(horizontal = 6.dp, vertical = 2.dp)
        ) {
            val fitsSingleRow = maxWidth >= (actions.size * 48).dp
            if (fitsSingleRow) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    actions.forEach { action ->
                        PlayerActionButton(
                            icon = action.icon,
                            label = action.label,
                            badgeText = action.badgeText,
                            active = action.active,
                            enabled = action.enabled,
                            onClick = action.onClick,
                            onLongClick = action.onLongClick,
                            testTag = action.testTag,
                            modifier = Modifier.weight(if (action.badgeText != null) 1.35f else 1f)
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
                                    badgeText = action.badgeText,
                                    active = action.active,
                                    enabled = action.enabled,
                                    onClick = action.onClick,
                                    onLongClick = action.onLongClick,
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
    onOpenChapters: () -> Unit = {},
    onOpenVideoOptions: ((LiveVideo) -> Unit)? = null,
    currentPositionMs: Long = 0L,
    onSeekToPosition: (Long) -> Unit = {},
    onOpenCommentsSheet: () -> Unit = {}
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
                    val mapped = remember(state.detailsErrorDetail, msg) {
                        state.detailsErrorDetail ?: com.hamp.vid.data.AppErrorMapper.fromMessage(
                            rawMessage = msg,
                            context = com.hamp.vid.domain.ErrorContext.VIDEO_DETAILS
                        )
                    }
                    com.hamp.vid.ui.components.FriendlyErrorCard(
                        error = mapped,
                        compact = true,
                        onRetry = onRetryDetails,
                        initiallyExpanded = showNativeDiagnostics,
                        testTagPrefix = "player_details_error"
                    )
                }
                state.playbackError?.let { msg ->
                    val mapped = remember(state.playbackErrorDetail, msg) {
                        state.playbackErrorDetail ?: com.hamp.vid.data.AppErrorMapper.fromMessage(
                            rawMessage = msg,
                            context = com.hamp.vid.domain.ErrorContext.PLAYBACK
                        )
                    }
                    com.hamp.vid.ui.components.FriendlyErrorCard(
                        error = mapped,
                        compact = true,
                        onRetry = if (!state.offlineOnly) onRetryStreamError else null,
                        primaryActionLabel = "Retry stream",
                        testTagPrefix = "player_playback_error"
                    )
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

    if (state.detailsLoading && state.details == null && !state.offlineOnly && state.detailsError == null) {
        item(key = "player_loading_skeleton") {
            PlayerLoadingSkeleton()
        }
        return
    }

    val chapters = state.details?.chapters.orEmpty()
    if (chapters.size >= 2) {
        item(key = "chapters_row") {
            val activeChapter = MediaSelection.chapterAt(chapters, currentPositionMs) ?: chapters.first()
            val activeIdx = chapters.indexOfFirst { it === activeChapter }.takeIf { it >= 0 } ?: 0
            val prevChapter = chapters.getOrNull(activeIdx - 1)
            val nextChapter = chapters.getOrNull(activeIdx + 1)
            val totalDurationMs = (state.details?.durationSeconds?.toLong()?.times(1000L) ?: 0L)
            val chapterEndMs = nextChapter?.startMs
                ?: totalDurationMs.takeIf { it > activeChapter.startMs }
                ?: activeChapter.startMs
            val chapterSpanMs = (chapterEndMs - activeChapter.startMs).coerceAtLeast(1L)
            val chapterProgress = if (chapterEndMs > activeChapter.startMs) {
                ((currentPositionMs - activeChapter.startMs).toFloat() / chapterSpanMs.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClick = onOpenChapters)
                    .testTag("player_current_chapter_card")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Chapter ${activeIdx + 1}/${chapters.size} · ${formatPlayerTime(activeChapter.startMs)}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        Text(
                            text = activeChapter.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = { prevChapter?.let { onSeekToPosition(it.startMs) } },
                        enabled = prevChapter != null,
                        modifier = Modifier.testTag("player_chapter_prev_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SkipPrevious,
                            contentDescription = "Previous chapter",
                            tint = if (prevChapter != null) {
                                MaterialTheme.colorScheme.onBackground
                            } else {
                                HampVidSemantic.colors.foregroundMuted.copy(alpha = 0.4f)
                            }
                        )
                    }
                    IconButton(
                        onClick = { nextChapter?.let { onSeekToPosition(it.startMs) } },
                        enabled = nextChapter != null,
                        modifier = Modifier.testTag("player_chapter_next_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SkipNext,
                            contentDescription = "Next chapter",
                            tint = if (nextChapter != null) {
                                MaterialTheme.colorScheme.onBackground
                            } else {
                                HampVidSemantic.colors.foregroundMuted.copy(alpha = 0.4f)
                            }
                        )
                    }
                }
                LinearProgressIndicator(
                    progress = { chapterProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }
        }
    }

    item(key = "comments_preview_card") {
        CommentsPreviewCard(
            state = state,
            onOpenSheet = onOpenCommentsSheet,
            onRetryComments = onRetryComments
        )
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
                    val mapped = remember(state.relatedErrorDetail, err) {
                        state.relatedErrorDetail ?: com.hamp.vid.data.AppErrorMapper.fromMessage(
                            rawMessage = err,
                            context = com.hamp.vid.domain.ErrorContext.RELATED
                        )
                    }
                    com.hamp.vid.ui.components.FriendlyErrorCard(
                        error = mapped,
                        compact = true,
                        onRetry = onRetryRelated,
                        primaryActionLabel = "Retry related videos",
                        testTagPrefix = "player_related_error"
                    )
                }
            }
        }

        items(state.relatedVideos, key = { "rel_${it.id}" }) { rel ->
            val relIsLive = remember(rel.publishedAt, rel.views) {
                MediaSelection.isLiveMetadataHint(rel.publishedAt, rel.views)
            }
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
                    val relBadgeLabel = when {
                        relIsLive -> "LIVE"
                        rel.isShort -> "SHORT"
                        else -> rel.duration?.takeIf { it.isNotBlank() }
                    }
                    if (relBadgeLabel != null) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(4.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(
                                    if (relIsLive) MaterialTheme.colorScheme.error
                                    else HampVidColors.PlayerBadgeScrim
                                )
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = relBadgeLabel,
                                color = if (relIsLive) MaterialTheme.colorScheme.onError else HampVidColors.PlayerOverlayForeground,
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
                    Spacer(modifier = Modifier.height(3.dp))
                    if (rel.channel.isNotBlank()) {
                        Text(
                            text = rel.channel,
                            style = MaterialTheme.typography.labelMedium,
                            color = HampVidSemantic.colors.foregroundMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    val relFormattedDate = remember(rel.publishedAt) {
                        MediaSelection.formatPublishedDate(rel.publishedAt)
                    }
                    val relCompactViews = remember(rel.views) {
                        MediaSelection.formatCompactViewCount(rel.views)
                    }
                    val relAgeLabel = if (relIsLive) "Live now" else relFormattedDate?.relative
                    val relStats = listOfNotNull(relCompactViews, relAgeLabel).joinToString(" · ")
                    if (relStats.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.padding(top = 1.dp)
                        ) {
                            if (!relIsLive && relFormattedDate?.isRecent == true) {
                                Text(
                                    text = "NEW",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = relStats,
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = HampVidSemantic.colors.foregroundMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (onOpenVideoOptions != null) {
                    IconButton(
                        onClick = { onOpenVideoOptions(rel) },
                        modifier = Modifier.testTag("player_up_next_more_${rel.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = "More options for ${rel.title}",
                            tint = HampVidSemantic.colors.foregroundMuted,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}
