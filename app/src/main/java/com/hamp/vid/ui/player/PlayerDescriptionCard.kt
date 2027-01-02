package com.hamp.vid.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.hamp.vid.domain.LiveState
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.ui.components.mutedAvatarColor
import com.hamp.vid.ui.theme.HampVidColors
import com.hamp.vid.ui.theme.HampVidSemantic
import kotlinx.coroutines.launch

private val DESCRIPTION_TOKEN_REGEX = Regex(
    """(https?://[^\s<>]+)|((?<!\S)#[A-Za-z_][A-Za-z0-9_]{1,39})|(\b(?:\d{1,2}:)?\d{1,2}:\d{2}\b)"""
)

private const val TAG_URL = "url"
private const val TAG_TIMESTAMP = "ts"

internal data class VideoStatusBadgeSpec(
    val label: String,
    val containerColor: Color,
    val contentColor: Color
)

@Composable
internal fun rememberVideoStatusBadge(
    liveState: LiveState?,
    isRecent: Boolean
): VideoStatusBadgeSpec? {
    val errorColor = MaterialTheme.colorScheme.error
    val onErrorColor = MaterialTheme.colorScheme.onError
    val primaryColor = MaterialTheme.colorScheme.primary
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    return when {
        liveState == LiveState.LIVE -> VideoStatusBadgeSpec(
            label = "LIVE",
            containerColor = errorColor,
            contentColor = onErrorColor
        )
        liveState == LiveState.UPCOMING -> VideoStatusBadgeSpec(
            label = "UPCOMING",
            containerColor = primaryColor.copy(alpha = 0.14f),
            contentColor = primaryColor
        )
        liveState == LiveState.ENDED -> VideoStatusBadgeSpec(
            label = "STREAMED",
            containerColor = surfaceVariant,
            contentColor = onSurfaceVariant
        )
        isRecent -> VideoStatusBadgeSpec(
            label = "NEW",
            containerColor = surfaceVariant,
            contentColor = onSurfaceVariant
        )
        else -> null
    }
}

@Composable
internal fun VideoStatusPill(
    badge: VideoStatusBadgeSpec,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(badge.containerColor)
            .padding(horizontal = 5.dp, vertical = 1.5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = badge.label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = badge.contentColor,
            maxLines = 1
        )
    }
}

@Composable
internal fun PlayerDockedDescriptionSheet(
    visible: Boolean,
    state: PlayerUiState,
    onDismiss: () -> Unit,
    onOpenChannel: () -> Unit,
    onSeekToPosition: (Long) -> Unit,
    onOpenChapters: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dragOffsetPx = remember { Animatable(0f) }
    var sheetHeightPx by remember { mutableFloatStateOf(0f) }

    val baseDismissThresholdPx = with(density) { 110.dp.toPx() }
    val dismissVelocityPx = with(density) { 750.dp.toPx() }
    val dismissThresholdPx = if (sheetHeightPx > 0f) {
        minOf(baseDismissThresholdPx, sheetHeightPx * 0.25f)
    } else {
        baseDismissThresholdPx
    }

    LaunchedEffect(visible) {
        if (visible) {
            dragOffsetPx.snapTo(0f)
        }
    }

    fun settleOrDismiss(velocityY: Float) {
        val current = dragOffsetPx.value
        if (current > dismissThresholdPx || velocityY > dismissVelocityPx) {
            onDismiss()
        } else if (current > 0f) {
            scope.launch {
                dragOffsetPx.animateTo(0f, animationSpec = spring())
            }
        }
    }

    val nestedScrollConnection = remember(dismissThresholdPx, dismissVelocityPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y < 0f && dragOffsetPx.value > 0f) {
                    val consumedY = available.y.coerceAtLeast(-dragOffsetPx.value)
                    val target = (dragOffsetPx.value + consumedY).coerceAtLeast(0f)
                    scope.launch { dragOffsetPx.snapTo(target) }
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0f) {
                    val target = (dragOffsetPx.value + available.y).coerceAtLeast(0f)
                    scope.launch { dragOffsetPx.snapTo(target) }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (dragOffsetPx.value > 0f) {
                    settleOrDismiss(available.y)
                    return available
                }
                return Velocity.Zero
            }
        }
    }

    val headerDragModifier = Modifier.pointerInput(dismissThresholdPx, dismissVelocityPx) {
        val velocityTracker = VelocityTracker()
        detectVerticalDragGestures(
            onDragStart = {
                velocityTracker.resetTracking()
            },
            onVerticalDrag = { change, dragAmount ->
                val next = (dragOffsetPx.value + dragAmount).coerceAtLeast(0f)
                if (next != dragOffsetPx.value || dragAmount > 0f) {
                    change.consume()
                }
                velocityTracker.addPosition(change.uptimeMillis, change.position)
                scope.launch { dragOffsetPx.snapTo(next) }
            },
            onDragEnd = {
                settleOrDismiss(velocityTracker.calculateVelocity().y)
            },
            onDragCancel = {
                settleOrDismiss(0f)
            }
        )
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + slideInVertically(initialOffsetY = { it / 2 }),
        exit = fadeOut() + slideOutVertically(targetOffsetY = { it / 2 }),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .onSizeChanged { sheetHeightPx = it.height.toFloat() }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val dragFraction = if (sheetHeightPx > 0f) {
                            (dragOffsetPx.value / sheetHeightPx).coerceIn(0f, 1f)
                        } else {
                            (dragOffsetPx.value / dismissThresholdPx.coerceAtLeast(1f) * 0.4f).coerceIn(0f, 1f)
                        }
                        alpha = (0.98f * (1f - dragFraction * 0.7f)).coerceIn(0.2f, 0.98f)
                    }
                    .background(MaterialTheme.colorScheme.background)
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { translationY = dragOffsetPx.value }
                    .nestedScroll(nestedScrollConnection)
                    .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(
                        width = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
                    )
                    .testTag("player_description_sheet")
            ) {
                PlayerDescriptionSheetContent(
                    state = state,
                    showDragHandle = true,
                    headerDragModifier = headerDragModifier,
                    onDismiss = onDismiss,
                    onOpenChannel = onOpenChannel,
                    onSeekToPosition = onSeekToPosition,
                    onOpenChapters = onOpenChapters
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerDescriptionModalSheet(
    state: PlayerUiState,
    onDismiss: () -> Unit,
    onOpenChannel: () -> Unit,
    onSeekToPosition: (Long) -> Unit,
    onOpenChapters: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("player_description_sheet")
    ) {
        PlayerDescriptionSheetContent(
            state = state,
            showDragHandle = false,
            headerDragModifier = Modifier,
            onDismiss = onDismiss,
            onOpenChannel = onOpenChannel,
            onSeekToPosition = onSeekToPosition,
            onOpenChapters = onOpenChapters
        )
    }
}

@Composable
private fun PlayerDescriptionSheetContent(
    state: PlayerUiState,
    showDragHandle: Boolean,
    headerDragModifier: Modifier,
    onDismiss: () -> Unit,
    onOpenChannel: () -> Unit,
    onSeekToPosition: (Long) -> Unit,
    onOpenChapters: () -> Unit
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val details = state.details
    val rawDescription = details?.description?.takeIf { it.isNotBlank() }
        ?: state.watchNextDescription.takeIf { it.isNotBlank() }
        ?: ""
    val rawViews = details?.views?.takeIf { it.isNotBlank() && it != "0" }
        ?: state.watchNextViews.takeIf { it.isNotBlank() }
    val rawPublished = details?.publishedAt?.takeIf { it.isNotBlank() }
        ?: state.watchNextRelativeDate.takeIf { it.isNotBlank() }
        ?: state.watchNextDateText.takeIf { it.isNotBlank() }
    val rawLikes = details?.likes?.takeIf { it.isNotBlank() && it != "0" }
        ?: state.watchNextLikes.takeIf { it.isNotBlank() && it != "0" }

    val formattedDate = remember(rawPublished) { MediaSelection.formatPublishedDate(rawPublished) }
    val exactViewsNumber = remember(rawViews) {
        MediaSelection.formatViewCount(rawViews)?.replace(Regex("""(?i)\s*views?$"""), "")
    }
    val compactViewsNumber = remember(rawViews) {
        MediaSelection.formatCompactViewCount(rawViews)?.replace(Regex("""(?i)\s*(?:views?|watching)$"""), "")
    }
    val compactLikes = remember(rawLikes) { MediaSelection.formatCompactLikeCount(rawLikes) }
    val exactDate = state.watchNextDateText.takeIf { it.isNotBlank() } ?: formattedDate?.exact
    val relativeDate = when {
        details?.liveState == LiveState.LIVE -> "Live"
        state.watchNextRelativeDate.isNotBlank() -> MediaSelection.formatPublishedDate(state.watchNextRelativeDate)?.relative
        else -> formattedDate?.relative
    }

    val linkColor = MaterialTheme.colorScheme.primary
    val hashtagColor = MaterialTheme.colorScheme.onSurfaceVariant
    val annotatedBody = remember(rawDescription, linkColor, hashtagColor) {
        buildAnnotatedDescription(rawDescription, linkColor, hashtagColor)
    }
    var bodyLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val scrollState = rememberScrollState()

    Column(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(headerDragModifier)
        ) {
            if (showDragHandle) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = 2.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(36.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.outlineVariant)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Description",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("player_description_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Close description",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = state.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground
            )

            val hasChannel = state.channel.isNotBlank() || !details?.channelId.isNullOrBlank()
            if (hasChannel) {
                val initials = state.channel.trim().take(2).uppercase().ifEmpty { "YT" }
                val avatarFallbackBg = remember(state.channel) { mutedAvatarColor(state.channel) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button, onClick = onOpenChannel)
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(avatarFallbackBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = initials,
                            color = HampVidColors.PlayerOverlayForeground,
                            style = MaterialTheme.typography.labelSmall,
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
            }

            if (compactLikes != null || exactViewsNumber != null || relativeDate != null || exactDate != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    if (compactLikes != null) {
                        DescriptionStatColumn(
                            value = compactLikes,
                            label = "Likes",
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (compactViewsNumber != null || exactViewsNumber != null) {
                        DescriptionStatColumn(
                            value = compactViewsNumber ?: exactViewsNumber.orEmpty(),
                            label = if (details?.liveState == LiveState.LIVE) "Watching" else "Views",
                            subLabel = exactViewsNumber?.takeIf { it != compactViewsNumber },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (relativeDate != null || exactDate != null) {
                        val headline = relativeDate?.removeSuffix(" ago")?.trim()
                            ?: exactDate.orEmpty()
                        val caption = if (relativeDate?.endsWith("ago") == true) {
                            exactDate ?: "Ago"
                        } else if (details?.liveState == LiveState.LIVE) {
                            "Streaming"
                        } else {
                            "Published"
                        }
                        DescriptionStatColumn(
                            value = headline,
                            label = caption,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f))
                    .padding(14.dp)
            ) {
                when {
                    rawDescription.isNotBlank() -> {
                        Text(
                            text = annotatedBody,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.9f),
                            onTextLayout = { bodyLayout = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .pointerInput(annotatedBody) {
                                    detectTapGestures { offset ->
                                        val layout = bodyLayout ?: return@detectTapGestures
                                        val charIndex = layout.getOffsetForPosition(offset)
                                        val urlHit = annotatedBody
                                            .getStringAnnotations(TAG_URL, charIndex, charIndex)
                                            .firstOrNull()
                                        if (urlHit != null) {
                                            runCatching { uriHandler.openUri(urlHit.item) }
                                                .onFailure {
                                                    android.widget.Toast.makeText(
                                                        context,
                                                        "Could not open link",
                                                        android.widget.Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            return@detectTapGestures
                                        }
                                        val tsHit = annotatedBody
                                            .getStringAnnotations(TAG_TIMESTAMP, charIndex, charIndex)
                                            .firstOrNull()
                                        if (tsHit != null) {
                                            val seconds = tsHit.item.toLongOrNull()
                                            if (seconds != null) {
                                                onSeekToPosition(seconds * 1000L)
                                            }
                                        }
                                    }
                                }
                        )
                    }
                    state.detailsLoading -> {
                        Text(
                            text = "Loading description…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = HampVidSemantic.colors.foregroundMuted
                        )
                    }
                    else -> {
                        Text(
                            text = "No description provided.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = HampVidSemantic.colors.foregroundMuted
                        )
                    }
                }
            }

            val chapters = details?.chapters.orEmpty()
            if (chapters.size >= 2) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f))
                        .clickable(role = Role.Button) {
                            onDismiss()
                            onOpenChapters()
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Chapters",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "${chapters.size} sections available",
                            style = MaterialTheme.typography.bodySmall,
                            color = HampVidSemantic.colors.foregroundMuted
                        )
                    }
                    Text(
                        text = "View all",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Spacer(modifier = Modifier.navigationBarsPadding().height(16.dp))
        }
    }
}

@Composable
private fun DescriptionStatColumn(
    value: String,
    label: String,
    subLabel: String? = null,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = HampVidSemantic.colors.foregroundMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!subLabel.isNullOrBlank()) {
            Text(
                text = subLabel,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = HampVidSemantic.colors.foregroundMuted.copy(alpha = 0.72f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun buildAnnotatedDescription(
    text: String,
    linkColor: Color,
    hashtagColor: Color
): AnnotatedString {
    if (text.isBlank()) return AnnotatedString("")
    return buildAnnotatedString {
        var cursor = 0
        for (match in DESCRIPTION_TOKEN_REGEX.findAll(text)) {
            val range = match.range
            if (range.first > cursor) {
                append(text.substring(cursor, range.first))
            }
            val token = match.value
            val start = length
            when {
                match.groupValues[1].isNotEmpty() -> {
                    val cleanUrl = token.trimEnd('.', ',', ';', ')', ']')
                    val trailing = token.removePrefix(cleanUrl)
                    append(cleanUrl)
                    addStyle(
                        SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
                        start,
                        length
                    )
                    addStringAnnotation(TAG_URL, cleanUrl, start, length)
                    if (trailing.isNotEmpty()) append(trailing)
                }
                match.groupValues[2].isNotEmpty() -> {
                    append(token)
                    addStyle(
                        SpanStyle(color = hashtagColor, fontWeight = FontWeight.Medium),
                        start,
                        length
                    )
                }
                match.groupValues[3].isNotEmpty() -> {
                    val secs = MediaSelection.parseTimestampSeconds(token)
                    append(token)
                    if (secs != null) {
                        addStyle(
                            SpanStyle(color = linkColor, fontWeight = FontWeight.Medium),
                            start,
                            length
                        )
                        addStringAnnotation(TAG_TIMESTAMP, secs.toString(), start, length)
                    }
                }
                else -> append(token)
            }
            cursor = range.last + 1
        }
        if (cursor < text.length) {
            append(text.substring(cursor))
        }
    }
}
