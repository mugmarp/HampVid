package com.hamp.vid.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.hamp.vid.domain.CommentSort
import com.hamp.vid.domain.ErrorContext
import com.hamp.vid.domain.LiveComment
import com.hamp.vid.ui.components.FriendlyErrorCard
import com.hamp.vid.ui.theme.HampVidSemantic

/**
 * Compact comments preview card displayed on the watch screen.
 * Tapping opens [CommentsBottomSheet] with sorting and threaded replies.
 */
@Composable
internal fun CommentsPreviewCard(
    state: PlayerUiState,
    onOpenSheet: () -> Unit,
    onRetryComments: () -> Unit,
    modifier: Modifier = Modifier
) {
    val countLabel = state.commentCount?.let { formatCompactCount(it) }
    val preview = remember(state.comments, state.commentSort, state.commentSortTokens) {
        sortCommentsForDisplay(state.comments, state.commentSort, state.commentSortTokens).firstOrNull()
    }
    val interactive = !state.commentsDisabled && (preview != null || state.comments.isNotEmpty() || (!state.offlineOnly && state.commentsError == null))

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            .clickable(enabled = interactive, role = Role.Button, onClick = onOpenSheet)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("player_comments_preview_card"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.ChatBubbleOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "Comments",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (countLabel != null) {
                    Text(
                        text = countLabel,
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = HampVidSemantic.colors.foregroundMuted
                    )
                }
            }
            if (state.offlineOnly && state.comments.isNotEmpty()) {
                Text(
                    text = "Offline copy",
                    style = MaterialTheme.typography.labelSmall,
                    color = HampVidSemantic.colors.foregroundMuted
                )
            } else if (preview != null && state.commentSort == CommentSort.NEWEST) {
                Text(
                    text = "Newest",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        when {
            state.offlineOnly && state.comments.isEmpty() && state.commentsDisabled -> {
                Text(
                    text = "Comments are turned off for this video.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            state.offlineOnly && state.comments.isEmpty() -> {
                Text(
                    text = "Comments are available when you play online.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            state.commentsError != null -> {
                val mapped = remember(state.commentsErrorDetail, state.commentsError) {
                    state.commentsErrorDetail ?: com.hamp.vid.data.AppErrorMapper.fromMessage(
                        rawMessage = state.commentsError,
                        context = ErrorContext.COMMENTS
                    )
                }
                FriendlyErrorCard(
                    error = mapped,
                    compact = true,
                    onRetry = onRetryComments,
                    primaryActionLabel = "Retry comments",
                    testTagPrefix = "player_comments_error"
                )
            }
            state.commentsLoading -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Loading comments…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            preview != null -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CommentAvatar(author = preview.author, thumbnail = preview.thumbnail, sizeDp = 26)
                    Text(
                        text = preview.text,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            state.commentsDisabled -> {
                Text(
                    text = "Comments are turned off for this video.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            else -> {
                Text(
                    text = "No comments yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CommentsBottomSheet(
    state: PlayerUiState,
    onDismiss: () -> Unit,
    onSelectSort: (CommentSort) -> Unit,
    onToggleReplies: (LiveComment) -> Unit,
    onLoadMoreReplies: (String) -> Unit,
    onRetryComments: () -> Unit,
    onLoadMoreComments: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val displayedComments = remember(state.comments, state.commentSort, state.commentSortTokens) {
        sortCommentsForDisplay(state.comments, state.commentSort, state.commentSortTokens)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("comments_bottom_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.84f)
                .navigationBarsPadding()
        ) {
            // Header with title, count, and close button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Comments",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    state.commentCount?.let { count ->
                        Text(
                            text = formatCompactCount(count),
                            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                            color = HampVidSemantic.colors.foregroundMuted
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("comments_sheet_close")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Close comments",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Sort chips row (Top / Newest) — hidden in offline-only mode where sorting is unavailable
            if (!state.commentsDisabled && (!state.offlineOnly || state.comments.isNotEmpty())) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!state.offlineOnly) {
                        CommentSort.entries.forEach { sort ->
                            val selected = state.commentSort == sort
                            Box(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(
                                        if (selected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                                    )
                                    .clickable(role = Role.Tab) { onSelectSort(sort) }
                                    .padding(horizontal = 14.dp, vertical = 7.dp)
                                    .testTag("comments_sort_${sort.key}"),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = sort.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            }
                        }
                    } else {
                        Text(
                            text = "Saved offline",
                            style = MaterialTheme.typography.labelSmall,
                            color = HampVidSemantic.colors.foregroundMuted,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    }
                }
            }

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant,
                thickness = 0.5.dp,
                modifier = Modifier.padding(top = 6.dp)
            )

            when {
                state.commentsLoading && displayedComments.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    }
                }
                state.commentsError != null && displayedComments.isEmpty() -> {
                    val mapped = remember(state.commentsErrorDetail, state.commentsError) {
                        state.commentsErrorDetail ?: com.hamp.vid.data.AppErrorMapper.fromMessage(
                            rawMessage = state.commentsError,
                            context = ErrorContext.COMMENTS
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(16.dp),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        FriendlyErrorCard(
                            error = mapped,
                            compact = false,
                            onRetry = onRetryComments,
                            primaryActionLabel = "Retry comments",
                            testTagPrefix = "comments_sheet_error"
                        )
                    }
                }
                displayedComments.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (state.commentsDisabled) {
                                "Comments are turned off for this video."
                            } else {
                                "No comments yet."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(vertical = 8.dp)
                    ) {
                        items(displayedComments, key = { "sheet_c_${it.id}" }) { comment ->
                            val repliesExpanded = comment.id in state.expandedReplyCommentIds
                            val repliesLoading = comment.id in state.loadingRepliesCommentIds
                            val loadedReplies = state.commentRepliesByParentId[comment.id].orEmpty()
                            val repliesNext = state.commentRepliesNextPage[comment.id]
                            val repliesError = state.commentRepliesErrors[comment.id]

                            CommentThreadItem(
                                comment = comment,
                                repliesExpanded = repliesExpanded,
                                repliesLoading = repliesLoading,
                                loadedReplies = loadedReplies,
                                hasMoreReplies = !repliesNext.isNullOrBlank() && !state.offlineOnly,
                                repliesError = repliesError,
                                offlineOnly = state.offlineOnly,
                                onToggleReplies = { onToggleReplies(comment) },
                                onLoadMoreReplies = { onLoadMoreReplies(comment.id) }
                            )
                        }

                        if (state.commentsNextPage != null && !state.commentsDisabled && !state.offlineOnly) {
                            item(key = "sheet_load_more_comments") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    state.commentsPageError?.let { err ->
                                        val mapped = remember(state.commentsPageErrorDetail, err) {
                                            state.commentsPageErrorDetail ?: com.hamp.vid.data.AppErrorMapper.fromMessage(
                                                rawMessage = err,
                                                context = ErrorContext.COMMENTS
                                            )
                                        }
                                        FriendlyErrorCard(
                                            error = mapped,
                                            compact = true,
                                            onRetry = if (!state.commentsLoadingMore) onLoadMoreComments else null,
                                            primaryActionLabel = "Retry more comments",
                                            testTagPrefix = "player_comments_page_error"
                                        )
                                    }
                                    Button(
                                        onClick = onLoadMoreComments,
                                        enabled = !state.commentsLoadingMore,
                                        shape = RoundedCornerShape(20.dp),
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
                                            Text(if (state.commentsPageError != null) "Retry more comments" else "Load more comments")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentThreadItem(
    comment: LiveComment,
    repliesExpanded: Boolean,
    repliesLoading: Boolean,
    loadedReplies: List<LiveComment>,
    hasMoreReplies: Boolean,
    repliesError: String?,
    offlineOnly: Boolean,
    onToggleReplies: () -> Unit,
    onLoadMoreReplies: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag("comment_item_${comment.id}")
    ) {
        CommentContentRow(comment = comment, isReply = false)

        val canLoadReplies = (!offlineOnly && !comment.repliesContinuation.isNullOrBlank()) || loadedReplies.isNotEmpty()
        val displayReplyCount = maxOf(comment.replyCount, loadedReplies.size.toLong())
        if (canLoadReplies) {
            Row(
                modifier = Modifier
                    .padding(start = 44.dp, top = 2.dp)
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(role = Role.Button, onClick = onToggleReplies)
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .testTag("comment_replies_toggle_${comment.id}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = if (repliesExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                val replyLabel = when {
                    repliesExpanded && displayReplyCount > 0L -> if (displayReplyCount == 1L) "Hide reply" else "Hide $displayReplyCount replies"
                    repliesExpanded -> "Hide replies"
                    displayReplyCount == 1L -> "1 reply"
                    displayReplyCount > 1L -> "$displayReplyCount replies"
                    else -> "View replies"
                }
                Text(
                    text = replyLabel,
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        if (repliesExpanded) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .padding(start = 16.dp, top = 4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .fillMaxHeight()
                        .padding(vertical = 2.dp)
                        .clip(RoundedCornerShape(1.dp))
                        .background(MaterialTheme.colorScheme.outlineVariant)
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    loadedReplies.forEach { reply ->
                        CommentContentRow(comment = reply, isReply = true)
                    }
                    if (repliesLoading) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(vertical = 4.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Loading replies…",
                                style = MaterialTheme.typography.labelMedium,
                                color = HampVidSemantic.colors.foregroundMuted
                            )
                        }
                    }
                    if (repliesError != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = repliesError,
                                style = MaterialTheme.typography.labelMedium,
                                color = HampVidSemantic.colors.destructive,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = onLoadMoreReplies,
                                modifier = Modifier.testTag("comment_replies_retry_${comment.id}")
                            ) {
                                Text("Retry")
                            }
                        }
                    } else if (hasMoreReplies && !repliesLoading) {
                        TextButton(
                            onClick = onLoadMoreReplies,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier.testTag("comment_replies_more_${comment.id}")
                        ) {
                            Text("Show more replies")
                        }
                    }
                }
            }
        }
    }
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        thickness = 0.5.dp
    )
}

@Composable
private fun CommentContentRow(
    comment: LiveComment,
    isReply: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        CommentAvatar(
            author = comment.author,
            thumbnail = comment.thumbnail,
            sizeDp = if (isReply) 26 else 34
        )
        Column(modifier = Modifier.weight(1f)) {
            if (comment.isPinned) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(bottom = 2.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.PushPin,
                        contentDescription = null,
                        tint = HampVidSemantic.colors.foregroundMuted,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = "Pinned",
                        style = MaterialTheme.typography.labelSmall,
                        color = HampVidSemantic.colors.foregroundMuted
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(modifier = Modifier.weight(1f, fill = false)) {
                    if (comment.isCreator) {
                        Surface(
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                text = comment.author,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.surface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    } else {
                        Text(
                            text = comment.author,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (comment.published.isNotBlank()) {
                    Text(
                        text = comment.published,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = HampVidSemantic.colors.foregroundMuted,
                        maxLines = 1
                    )
                }
            }
            Spacer(modifier = Modifier.height(3.dp))
            var expanded by remember(comment.id) { mutableStateOf(false) }
            var overflows by remember(comment.id) { mutableStateOf(false) }
            Text(
                text = comment.text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (expanded) Int.MAX_VALUE else 4,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { result ->
                    if (!expanded) {
                        overflows = result.hasVisualOverflow
                    }
                }
            )
            if (overflows || expanded) {
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clickable(role = Role.Button) { expanded = !expanded },
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        text = if (expanded) "Show less" else "Read more",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            if (comment.likes > 0L) {
                Spacer(modifier = Modifier.height(5.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.ThumbUp,
                        contentDescription = null,
                        tint = HampVidSemantic.colors.foregroundMuted,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = formatCompactCount(comment.likes),
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = HampVidSemantic.colors.foregroundMuted
                    )
                }
            }
        }
    }
}

@Composable
private fun CommentAvatar(
    author: String,
    thumbnail: String,
    sizeDp: Int
) {
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = author.trim().removePrefix("@").take(1).uppercase().ifEmpty { "?" },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (thumbnail.isNotBlank()) {
            AsyncImage(
                model = thumbnail,
                contentDescription = author,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

internal fun sortCommentsForDisplay(
    comments: List<LiveComment>,
    sort: CommentSort,
    sortTokens: Map<CommentSort, String>
): List<LiveComment> {
    if (sortTokens.containsKey(sort) || comments.isEmpty()) return comments
    return when (sort) {
        CommentSort.TOP -> comments.sortedWith(
            compareByDescending<LiveComment> { it.isPinned }
                .thenByDescending { it.likes }
        )
        CommentSort.NEWEST -> comments.sortedWith(
            compareBy { estimatePublishedMinutesAgo(it.published) }
        )
    }
}

internal fun formatCompactCount(count: Long): String = when {
    count >= 999_500_000L -> String.format(java.util.Locale.US, "%.1fB", count / 1_000_000_000.0).replace(".0B", "B")
    count >= 999_500L -> String.format(java.util.Locale.US, "%.1fM", count / 1_000_000.0).replace(".0M", "M")
    count >= 1_000L -> String.format(java.util.Locale.US, "%.1fK", count / 1_000.0).replace(".0K", "K")
    else -> count.toString()
}

internal fun estimatePublishedMinutesAgo(published: String): Long {
    val clean = published.trim().lowercase()
    val num = Regex("""(\d+)""").find(clean)?.groupValues?.get(1)?.toLongOrNull() ?: return Long.MAX_VALUE
    return when {
        clean.contains("second") -> 0L
        clean.contains("minute") -> num
        clean.contains("hour") -> num * 60L
        clean.contains("day") -> num * 60L * 24L
        clean.contains("week") -> num * 60L * 24L * 7L
        clean.contains("month") -> num * 60L * 24L * 30L
        clean.contains("year") -> num * 60L * 24L * 365L
        else -> Long.MAX_VALUE
    }
}
