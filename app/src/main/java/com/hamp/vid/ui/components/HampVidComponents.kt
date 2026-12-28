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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.Download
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
    onClick: () -> Unit,
    onSaveOffline: (() -> Unit)? = null,
    onMoreClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    roundedThumbnail: Boolean = false
) {
    val channelInitials = video.channel.trim().take(2).uppercase().ifEmpty { "YT" }
    val avatarFallbackBg = remember(video.channel) { mutedAvatarColor(video.channel) }
    val statsText = listOfNotNull(
        MediaSelection.formatViewCount(video.views),
        video.publishedAt.takeIf { it.isNotBlank() }
    ).joinToString(" · ").ifEmpty { "YouTube video" }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(bottom = 24.dp)
            .testTag("video_card_${video.id}")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .then(if (roundedThumbnail) Modifier.clip(MaterialTheme.shapes.medium) else Modifier)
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

            val badgeLabel = if (video.isShort) "SHORT" else video.duration?.takeIf { it.isNotBlank() }
            if (badgeLabel != null) {
                Surface(
                    color = HampVidColors.PlayerBadgeScrim,
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                ) {
                    Text(
                        text = badgeLabel,
                        color = HampVidColors.PlayerOverlayForeground,
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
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
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = video.channel,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(1.dp))
                Text(
                    text = statsText,
                    color = HampVidSemantic.colors.foregroundMuted,
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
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
    val bg = if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.surfaceVariant
    val textColor = if (selected) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurfaceVariant

    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Tab, onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(bg)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = textColor,
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
}

val HampVidBarCornerRadius: Dp = 24.dp

/**
 * Top screen bar surface with rounded bottom corners and a curved bottom-edge
 * hairline stroke (no stray line along the top status-bar edge).
 */
@Composable
fun HampVidTopBarSurface(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = HampVidBarCornerRadius,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    borderColor: Color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
    content: @Composable () -> Unit
) {
    val shape = remember(cornerRadius) {
        RoundedCornerShape(bottomStart = cornerRadius, bottomEnd = cornerRadius)
    }
    Surface(
        color = containerColor,
        shape = shape,
        tonalElevation = 2.dp,
        modifier = modifier
            .fillMaxWidth()
            .drawWithContent {
                drawContent()
                val r = cornerRadius.toPx().coerceAtMost(minOf(size.width / 2f, size.height))
                val strokeWidth = 1.dp.toPx()
                val inset = strokeWidth / 2f
                val path = Path().apply {
                    arcTo(
                        rect = Rect(inset, size.height - 2f * r + inset, 2f * r - inset, size.height - inset),
                        startAngleDegrees = 180f,
                        sweepAngleDegrees = -90f,
                        forceMoveTo = true
                    )
                    lineTo(size.width - r, size.height - inset)
                    arcTo(
                        rect = Rect(size.width - 2f * r + inset, size.height - 2f * r + inset, size.width - inset, size.height - inset),
                        startAngleDegrees = 90f,
                        sweepAngleDegrees = -90f,
                        forceMoveTo = false
                    )
                }
                drawPath(path = path, color = borderColor, style = Stroke(width = strokeWidth))
            },
        content = content
    )
}

/**
 * Bottom navigation bar surface with rounded top corners and a curved top-edge
 * hairline stroke (no stray seam along the bottom or vertical screen edges).
 */
@Composable
fun HampVidBottomBarSurface(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = HampVidBarCornerRadius,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    borderColor: Color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
    content: @Composable () -> Unit
) {
    val shape = remember(cornerRadius) {
        RoundedCornerShape(topStart = cornerRadius, topEnd = cornerRadius)
    }
    Surface(
        color = containerColor,
        shape = shape,
        tonalElevation = 2.dp,
        modifier = modifier
            .fillMaxWidth()
            .drawWithContent {
                drawContent()
                val r = cornerRadius.toPx().coerceAtMost(minOf(size.width / 2f, size.height))
                val strokeWidth = 1.dp.toPx()
                val inset = strokeWidth / 2f
                val path = Path().apply {
                    arcTo(
                        rect = Rect(inset, inset, 2f * r - inset, 2f * r - inset),
                        startAngleDegrees = 180f,
                        sweepAngleDegrees = 90f,
                        forceMoveTo = true
                    )
                    lineTo(size.width - r, inset)
                    arcTo(
                        rect = Rect(size.width - 2f * r + inset, inset, size.width - inset, 2f * r - inset),
                        startAngleDegrees = 270f,
                        sweepAngleDegrees = 90f,
                        forceMoveTo = false
                    )
                }
                drawPath(path = path, color = borderColor, style = Stroke(width = strokeWidth))
            },
        content = content
    )
}
