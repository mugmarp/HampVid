package com.hamp.vid.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.ui.theme.HampVidColors
import com.hamp.vid.ui.theme.HampVidSemantic
import kotlin.math.abs

internal fun mutedAvatarColor(channelName: String): Color {
    val palette = HampVidColors.AvatarFallbackPalette
    val idx = abs(channelName.trim().lowercase().hashCode()) % palette.size
    return palette[idx]
}

private val loadedAvatarUrls: MutableSet<String> = java.util.Collections.synchronizedSet(
    object : java.util.LinkedHashMap<String, Boolean>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean = size > 256
    }.let { java.util.Collections.newSetFromMap(it) }
)

@Composable
fun VideoCard(
    video: LiveVideo,
    progress: Float? = null,
    isDownloaded: Boolean = false,
    onClick: () -> Unit,
    onSaveOffline: (() -> Unit)? = null,
    onMoreClick: (() -> Unit)? = null,
    onChannelClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    roundedThumbnail: Boolean = false,
    horizontalInset: Dp = 0.dp
) {
    val channelInitials = video.channel.trim().take(2).uppercase().ifEmpty { "YT" }
    val avatarFallbackBg = remember(video.channel) { mutedAvatarColor(video.channel) }
    val isCompleted = progress != null && progress >= 0.90f
    val isLive = remember(video.publishedAt, video.views) {
        MediaSelection.isLiveMetadataHint(video.publishedAt, video.views)
    }
    val formattedDate = remember(video.publishedAt) {
        MediaSelection.formatPublishedDate(video.publishedAt)
    }
    val compactViews = remember(video.views) {
        MediaSelection.formatCompactViewCount(video.views)
    }
    val statsLine = remember(isLive, compactViews, formattedDate) {
        val age = if (isLive) "Live now" else formattedDate?.relative
        listOfNotNull(compactViews, age).joinToString(" · ")
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(bottom = 18.dp)
            .testTag("video_card_${video.id}")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = horizontalInset)
                .aspectRatio(16f / 9f)
                .then(if (roundedThumbnail) Modifier.clip(RoundedCornerShape(14.dp)) else Modifier)
                .background(
                    if (video.isShort) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface
                )
        ) {
            if (video.thumbnail.isNotBlank()) {
                AsyncImage(
                    model = video.thumbnail,
                    contentDescription = "Thumbnail for ${video.title}",
                    contentScale = if (video.isShort) ContentScale.Fit else ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.BrokenImage,
                        contentDescription = null,
                        tint = HampVidSemantic.colors.foregroundMuted
                    )
                }
            }

            if (isDownloaded || isCompleted) {
                Surface(
                    color = HampVidColors.PlayerBadgeScrim,
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = if (isDownloaded) Icons.Filled.DownloadDone else Icons.Filled.CheckCircle,
                            contentDescription = if (isDownloaded) "Downloaded" else "Watched",
                            tint = if (isDownloaded) HampVidSemantic.colors.success else HampVidColors.PlayerOverlayForeground,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = if (isDownloaded) "Offline" else "Watched",
                            color = HampVidColors.PlayerOverlayForeground,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            val badgeLabel = when {
                isLive -> "LIVE"
                video.isShort -> "SHORT"
                else -> video.duration?.takeIf { it.isNotBlank() }
            }
            if (badgeLabel != null) {
                Surface(
                    color = if (isLive) MaterialTheme.colorScheme.error else HampVidColors.PlayerBadgeScrim,
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                ) {
                    Text(
                        text = badgeLabel,
                        color = if (isLive) MaterialTheme.colorScheme.onError else HampVidColors.PlayerOverlayForeground,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            if (progress != null && progress > 0f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(HampVidColors.PlayerOverlayForeground.copy(alpha = 0.2f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress.coerceIn(0f, 1f))
                            .height(3.dp)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            val context = LocalContext.current
            val alreadyLoaded = remember(video.channelAvatar) {
                video.channelAvatar.isNotBlank() && loadedAvatarUrls.contains(video.channelAvatar)
            }
            var avatarLoaded by remember(video.channelAvatar) { mutableStateOf(alreadyLoaded) }
            Box(
                modifier = Modifier
                    .then(
                        if (onChannelClick != null) {
                            Modifier
                                .minimumInteractiveComponentSize()
                                .clip(CircleShape)
                                .clickable(role = Role.Button, onClick = onChannelClick)
                                .testTag("video_card_channel_avatar_${video.id}")
                        } else {
                            Modifier
                        }
                    )
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(avatarFallbackBg),
                contentAlignment = Alignment.Center
            ) {
                if (!avatarLoaded) {
                    Text(
                        text = channelInitials,
                        color = HampVidColors.PlayerOverlayForeground,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (video.channelAvatar.isNotBlank()) {
                    val avatarRequest = remember(video.channelAvatar, context, alreadyLoaded) {
                        ImageRequest.Builder(context)
                            .data(video.channelAvatar)
                            .crossfade(!alreadyLoaded)
                            .build()
                    }
                    AsyncImage(
                        model = avatarRequest,
                        contentDescription = video.channel,
                        contentScale = ContentScale.Crop,
                        onSuccess = {
                            loadedAvatarUrls.add(video.channelAvatar)
                            avatarLoaded = true
                        },
                        onError = {
                            loadedAvatarUrls.remove(video.channelAvatar)
                            avatarLoaded = false
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = video.title,
                    color = MaterialTheme.colorScheme.onBackground,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (video.channel.isNotBlank() || statsLine.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(3.dp))
                    if (video.channel.isNotBlank()) {
                        Text(
                            text = video.channel,
                            color = HampVidSemantic.colors.foregroundMuted,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (onChannelClick != null) {
                                Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .clickable(role = Role.Button, onClick = onChannelClick)
                                    .padding(vertical = 1.dp)
                                    .testTag("video_card_channel_name_${video.id}")
                            } else {
                                Modifier
                            }
                        )
                    }
                    if (statsLine.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(top = 1.dp)
                        ) {
                            if (!isLive && formattedDate?.isRecent == true) {
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(4.dp)
                                ) {
                                    Text(
                                        text = "NEW",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                    )
                                }
                            }
                            Text(
                                text = statsLine,
                                color = HampVidSemantic.colors.foregroundMuted,
                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            if (onMoreClick != null) {
                IconButton(
                    onClick = onMoreClick,
                    modifier = Modifier.testTag("video_card_more_${video.id}")
                ) {
                    Icon(
                        imageVector = Icons.Filled.MoreVert,
                        contentDescription = "More options for ${video.title}",
                        tint = HampVidSemantic.colors.foregroundMuted,
                        modifier = Modifier.size(20.dp)
                    )
                }
            } else if (onSaveOffline != null) {
                IconButton(
                    onClick = onSaveOffline,
                    modifier = Modifier.testTag("video_card_download_${video.id}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Download,
                        contentDescription = "Save ${video.title} offline",
                        tint = HampVidSemantic.colors.foregroundMuted,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun HampVidCategoryChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val bg by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
        animationSpec = tween(180),
        label = "chip_bg"
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(180),
        label = "chip_text"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) Color.Transparent else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
        animationSpec = tween(180),
        label = "chip_border"
    )

    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(50))
            .clickable(role = Role.Tab, onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = bg,
            shape = RoundedCornerShape(50),
            border = BorderStroke(0.75.dp, borderColor)
        ) {
            Text(
                text = label,
                color = textColor,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = 15.dp, vertical = 8.dp)
            )
        }
    }
}

val HampVidBarCornerRadius: Dp = 24.dp

/**
 * Top screen bar surface with a clean translucent ground and subtle bottom hairline
 * so media breathes edge-to-edge without heavy boxed borders.
 */
@Composable
fun HampVidTopBarSurface(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.background.copy(alpha = 0.94f),
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
    content: @Composable () -> Unit
) {
    Surface(
        color = containerColor,
        tonalElevation = 0.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            content()
            HorizontalDivider(color = borderColor, thickness = 0.5.dp)
        }
    }
}

/**
 * Bottom navigation bar surface with a crisp translucent ground and subtle top hairline.
 */
@Composable
fun HampVidBottomBarSurface(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = HampVidBarCornerRadius,
    containerColor: Color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f),
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(topStart = cornerRadius, topEnd = cornerRadius)
    Surface(
        color = containerColor,
        tonalElevation = 2.dp,
        shape = shape,
        modifier = modifier
            .fillMaxWidth()
            .drawWithContent {
                drawContent()
                val r = cornerRadius.toPx().coerceAtMost(minOf(size.width / 2f, size.height))
                val strokeWidth = 0.75.dp.toPx()
                val half = strokeWidth / 2f
                val path = Path().apply {
                    if (r > half) {
                        val d = (r - half) * 2f
                        arcTo(
                            rect = Rect(left = half, top = half, right = half + d, bottom = half + d),
                            startAngleDegrees = 180f,
                            sweepAngleDegrees = 90f,
                            forceMoveTo = true
                        )
                        lineTo(size.width - r, half)
                        arcTo(
                            rect = Rect(
                                left = size.width - half - d,
                                top = half,
                                right = size.width - half,
                                bottom = half + d
                            ),
                            startAngleDegrees = 270f,
                            sweepAngleDegrees = 90f,
                            forceMoveTo = false
                        )
                    } else {
                        moveTo(0f, half)
                        lineTo(size.width, half)
                    }
                }
                drawPath(
                    path = path,
                    color = borderColor,
                    style = Stroke(width = strokeWidth)
                )
            }
    ) {
        content()
    }
}
