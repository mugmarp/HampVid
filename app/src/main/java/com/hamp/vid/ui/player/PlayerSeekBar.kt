package com.hamp.vid.ui.player

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.hamp.vid.domain.SponsorCategory
import com.hamp.vid.domain.SponsorSegment
import com.hamp.vid.domain.StoryboardFrame
import com.hamp.vid.domain.VideoChapter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun PlayerSeekBar(
    positionMs: Long,
    bufferedPositionMs: Long,
    cachedRanges: List<Pair<Float, Float>>,
    isBuffering: Boolean,
    durationMs: Long,
    chapters: List<VideoChapter>,
    sponsorSegments: List<SponsorSegment>,
    sponsorCategories: Set<SponsorCategory>,
    isScrubbing: Boolean,
    isCompactHeight: Boolean,
    enabled: Boolean,
    onScrubChange: (Long, Float) -> Unit,
    onScrubFinish: () -> Unit,
    onScrubCancel: () -> Unit,
    originPositionMs: Long = positionMs,
    onScrubCancelStateChanged: (Boolean) -> Unit = {}
) {
    val density = LocalDensity.current
    val horizontalPadPx = remember(density) { with(density) { 14.dp.toPx() } }
    val trackHeightDp by animateDpAsState(
        targetValue = if (isScrubbing) 5.5.dp else 3.5.dp,
        animationSpec = tween(durationMillis = 120),
        label = "seekbar_track_height"
    )
    val thumbRadiusDp by animateDpAsState(
        targetValue = if (isScrubbing) 9.5.dp else 6.5.dp,
        animationSpec = tween(durationMillis = 120),
        label = "seekbar_thumb_radius"
    )
    val bufferShimmerAlpha = if (isBuffering) {
        val transition = rememberInfiniteTransition(label = "seekbar_buffer_pulse")
        transition.animateFloat(
            initialValue = 0.25f,
            targetValue = 0.72f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "seekbar_buffer_alpha"
        ).value
    } else {
        0.52f
    }

    val safeDuration = durationMs.coerceAtLeast(1L)
    val clampedPos = positionMs.coerceIn(0L, safeDuration)
    val progressFraction = if (durationMs > 0L) (clampedPos.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f) else 0f
    val bufferedFraction = if (durationMs > 0L) {
        (bufferedPositionMs.coerceIn(0L, safeDuration).toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    val currentEnabled by rememberUpdatedState(enabled)
    val currentDuration by rememberUpdatedState(durationMs)
    val currentOnScrubChange by rememberUpdatedState(onScrubChange)
    val currentOnScrubFinish by rememberUpdatedState(onScrubFinish)
    val currentOnScrubCancel by rememberUpdatedState(onScrubCancel)
    val currentOriginPositionMs by rememberUpdatedState(originPositionMs)
    val currentOnCancelStateChanged by rememberUpdatedState(onScrubCancelStateChanged)
    val haptic = LocalHapticFeedback.current

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "Seek bar"
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = clampedPos.toFloat(),
                    range = 0f..safeDuration.toFloat()
                )
                if (enabled && durationMs > 0L) {
                    setProgress { target ->
                        val clamped = target.toLong().coerceIn(0L, durationMs)
                        currentOnScrubChange(clamped, 1f)
                        currentOnScrubFinish()
                        true
                    }
                }
            }
            .pointerInput(horizontalPadPx, density.density) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!currentEnabled || currentDuration <= 0L) {
                        return@awaitEachGesture
                    }
                    down.consume()
                    val trackWidth = (size.width.toFloat() - horizontalPadPx * 2f).coerceAtLeast(1f)
                    val initialPosMs = PlayerGestureMath.computeScrubPositionFromX(
                        touchX = down.position.x,
                        trackStartX = horizontalPadPx,
                        trackWidthPx = trackWidth,
                        durationMs = currentDuration
                    )
                    val dragOriginMs = currentOriginPositionMs.coerceIn(0L, currentDuration)
                    var accumFloatMs = initialPosMs.toFloat()
                    var lastTouchX = down.position.x
                    val anchorY = down.position.y
                    var hasEnteredFineScrub = false
                    var lastPrecisionScale = 1f
                    var hasMovedAway = PlayerGestureMath.hasMovedAwayFromSeekOrigin(
                        currentPosMs = initialPosMs,
                        originPosMs = dragOriginMs,
                        durationMs = currentDuration
                    )
                    var inCancelZone = false
                    currentOnCancelStateChanged(false)
                    currentOnScrubChange(initialPosMs, 1f)

                    var finishedCleanly = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.size > 1) {
                                break
                            }
                            val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.first()
                            if (!change.pressed) {
                                change.consume()
                                finishedCleanly = true
                                break
                            }
                            change.consume()
                            val activeTrackWidth = (size.width.toFloat() - horizontalPadPx * 2f).coerceAtLeast(1f)
                            val liftDp = ((anchorY - change.position.y) / density.density).coerceAtLeast(0f)
                            val pullDownDp = ((change.position.y - anchorY) / density.density).coerceAtLeast(0f)
                            val precisionScale = PlayerGestureMath.computeFineScrubScale(liftDp)
                            if (precisionScale != lastPrecisionScale) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                lastPrecisionScale = precisionScale
                            }
                            if (precisionScale < 1f) {
                                hasEnteredFineScrub = true
                            }
                            val dx = change.position.x - lastTouchX
                            lastTouchX = change.position.x
                            val dur = currentDuration
                            val nextPosMs = if (precisionScale == 1f && !hasEnteredFineScrub) {
                                val direct = PlayerGestureMath.computeScrubPositionFromX(
                                    touchX = change.position.x,
                                    trackStartX = horizontalPadPx,
                                    trackWidthPx = activeTrackWidth,
                                    durationMs = dur
                                )
                                accumFloatMs = direct.toFloat()
                                direct
                            } else {
                                val deltaMs = PlayerGestureMath.computeScrubDeltaMsFloat(
                                    dragAmountX = dx,
                                    trackWidthPx = activeTrackWidth,
                                    durationMs = dur,
                                    precisionScale = precisionScale
                                )
                                accumFloatMs = (accumFloatMs + deltaMs).coerceIn(0f, dur.toFloat())
                                accumFloatMs.toLong().coerceIn(0L, dur)
                            }
                            if (!hasMovedAway && PlayerGestureMath.hasMovedAwayFromSeekOrigin(nextPosMs, dragOriginMs, dur)) {
                                hasMovedAway = true
                            }
                            val shouldCancel = PlayerGestureMath.shouldCancelSeek(
                                currentPosMs = nextPosMs,
                                originPosMs = dragOriginMs,
                                durationMs = dur,
                                pullDownDp = pullDownDp,
                                hasMovedAway = hasMovedAway
                            )
                            if (shouldCancel != inCancelZone) {
                                inCancelZone = shouldCancel
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                currentOnCancelStateChanged(shouldCancel)
                            }
                            currentOnScrubChange(nextPosMs, precisionScale)
                        }
                    } catch (ce: CancellationException) {
                        currentOnCancelStateChanged(false)
                        currentOnScrubCancel()
                        throw ce
                    }
                    currentOnCancelStateChanged(false)
                    if (finishedCleanly && !inCancelZone) {
                        currentOnScrubFinish()
                    } else {
                        currentOnScrubCancel()
                    }
                }
            }
            .testTag("player_seek_slider"),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val trackStart = horizontalPadPx
            val trackEnd = (size.width - horizontalPadPx).coerceAtLeast(trackStart + 1f)
            val trackWidth = (trackEnd - trackStart).coerceAtLeast(1f)
            val trackHeight = trackHeightDp.toPx()
            val centerY = size.height * if (isCompactHeight) 0.58f else 0.52f
            val topY = centerY - trackHeight / 2f
            val corner = CornerRadius(trackHeight / 2f, trackHeight / 2f)

            // Inactive base track
            drawRoundRect(
                color = Color.White.copy(alpha = 0.22f),
                topLeft = Offset(trackStart, topY),
                size = Size(trackWidth, trackHeight),
                cornerRadius = corner
            )

            // Subtle full-track pulse behind cached spans when actively buffering with empty forward buffer
            if (isBuffering && bufferedFraction <= 0f) {
                drawRoundRect(
                    color = Color.White.copy(alpha = bufferShimmerAlpha * 0.35f),
                    topLeft = Offset(trackStart, topY),
                    size = Size(trackWidth, trackHeight),
                    cornerRadius = corner
                )
            }

            // Multi-segment disk-cached byte spans (dim translucent gray behind active buffer)
            if (cachedRanges.isNotEmpty()) {
                val cachedColor = Color.White.copy(alpha = 0.42f)
                cachedRanges.forEach { (startFrac, endFrac) ->
                    val s = startFrac.coerceIn(0f, 1f)
                    val e = endFrac.coerceIn(s, 1f)
                    val segWidth = (e - s) * trackWidth
                    if (segWidth >= 1f) {
                        drawRoundRect(
                            color = cachedColor,
                            topLeft = Offset(trackStart + s * trackWidth, topY),
                            size = Size(segWidth, trackHeight),
                            cornerRadius = corner
                        )
                    }
                }
            }

            // Active forward in-memory buffer range track (pulses subtly while buffering)
            if (bufferedFraction > 0f) {
                drawRoundRect(
                    color = Color.White.copy(alpha = bufferShimmerAlpha),
                    topLeft = Offset(trackStart, topY),
                    size = Size(trackWidth * bufferedFraction, trackHeight),
                    cornerRadius = corner
                )
            }

            // Played progress track
            if (progressFraction > 0f) {
                drawRoundRect(
                    color = primaryColor,
                    topLeft = Offset(trackStart, topY),
                    size = Size(trackWidth * progressFraction, trackHeight),
                    cornerRadius = corner
                )
            }

            // SponsorBlock segment markers along the seek bar (with dark backing outline for bright colors)
            if (durationMs > 0L && sponsorSegments.isNotEmpty() && sponsorCategories.isNotEmpty()) {
                val safeDur = durationMs.toFloat()
                val outlinePad = 1.dp.toPx()
                sponsorSegments.forEach { seg ->
                    if (seg.category in sponsorCategories && seg.endMs > seg.startMs) {
                        val s = (seg.startMs.toFloat() / safeDur).coerceIn(0f, 1f)
                        val e = (seg.endMs.toFloat() / safeDur).coerceIn(s, 1f)
                        val left = trackStart + s * trackWidth
                        val segW = ((e - s) * trackWidth).coerceAtLeast(2.5.dp.toPx())
                        val maxW = (trackStart + trackWidth) - left
                        if (maxW > 0f) {
                            val clampedW = segW.coerceAtMost(maxW)
                            drawRoundRect(
                                color = Color.Black.copy(alpha = 0.6f),
                                topLeft = Offset((left - outlinePad).coerceAtLeast(trackStart), topY - outlinePad),
                                size = Size(
                                    (clampedW + outlinePad * 2f).coerceAtMost((trackStart + trackWidth) - (left - outlinePad).coerceAtLeast(trackStart)),
                                    trackHeight + outlinePad * 2f
                                ),
                                cornerRadius = corner
                            )
                            drawRoundRect(
                                color = Color(seg.category.colorHex).copy(alpha = 0.92f),
                                topLeft = Offset(left, topY - 0.5f),
                                size = Size(clampedW, trackHeight + 1f),
                                cornerRadius = corner
                            )
                        }
                    }
                }
            }

            // Chapter boundary notches along the timeline
            if (durationMs > 0L && chapters.size >= 2) {
                val notchWidth = 2.dp.toPx()
                chapters.forEach { chapter ->
                    if (chapter.startMs in 1L until durationMs) {
                        val frac = (chapter.startMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                        val notchX = trackStart + (trackWidth * frac) - (notchWidth / 2f)
                        drawRect(
                            color = Color.Black.copy(alpha = 0.85f),
                            topLeft = Offset(notchX, topY - 0.5f),
                            size = Size(notchWidth, trackHeight + 1f)
                        )
                    }
                }
            }

            // Thumb
            if (durationMs > 0L) {
                val thumbX = trackStart + (trackWidth * progressFraction)
                val thumbR = thumbRadiusDp.toPx()
                if (isScrubbing) {
                    drawCircle(
                        color = primaryColor.copy(alpha = 0.30f),
                        radius = thumbR + 4.dp.toPx(),
                        center = Offset(thumbX, centerY)
                    )
                }
                drawCircle(
                    color = primaryColor,
                    radius = thumbR,
                    center = Offset(thumbX, centerY)
                )
            }
        }
    }
}

private const val STORYBOARD_USER_AGENT =
    "Mozilla/5.0 (Android 14; Mobile; rv:128.0) Gecko/128.0 Firefox/128.0"

internal suspend fun loadStoryboardSheetBitmap(
    context: Context,
    url: String
): ImageBitmap? = withContext(Dispatchers.IO) {
    val loader = context.imageLoader
    repeat(2) { attempt ->
        val loaded = runCatching {
            val request = ImageRequest.Builder(context)
                .data(url)
                .addHeader("User-Agent", STORYBOARD_USER_AGENT)
                .addHeader("Referer", "https://www.youtube.com")
                .allowHardware(false)
                .build()
            val result = loader.execute(request) as? SuccessResult
            (result?.drawable as? BitmapDrawable)?.bitmap?.asImageBitmap()
        }.getOrNull()
        if (loaded != null) return@withContext loaded
        if (attempt == 0) delay(160L)
    }
    null
}

@Composable
internal fun StoryboardScrubPreviewCard(
    hud: HorizontalScrubHud,
    durationMs: Long,
    isCompactHeight: Boolean,
    showDeltaBadge: Boolean,
    sheetBitmapCache: SnapshotStateMap<String, ImageBitmap>,
    offlineLocalUri: String? = null,
    offlineFrameCache: SnapshotStateMap<Long, ImageBitmap>? = null
) {
    val offlineFramePath = remember(offlineLocalUri) {
        val raw = offlineLocalUri?.trim().orEmpty()
        if (raw.startsWith("file://")) {
            val parsed = runCatching { Uri.parse(raw).path }.getOrNull()
            parsed?.takeIf { File(it).exists() }
        } else {
            null
        }
    }
    val showThumbnail = hud.storyboardFrame != null || offlineFramePath != null
    val cardWidth = if (showThumbnail) {
        if (isCompactHeight) 96.dp else 156.dp
    } else {
        if (isCompactHeight) 116.dp else 148.dp
    }
    val borderColor = if (hud.isCancelSeek) {
        MaterialTheme.colorScheme.error.copy(alpha = 0.85f)
    } else {
        Color.White.copy(alpha = 0.24f)
    }
    Column(
        modifier = Modifier
            .width(cardWidth)
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Black.copy(alpha = 0.88f))
            .border(1.dp, borderColor, RoundedCornerShape(10.dp))
            .padding(if (isCompactHeight) 4.dp else 6.dp)
            .testTag("player_scrub_preview_card"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (isCompactHeight) 2.dp else 4.dp)
    ) {
        val storyboardFrame = hud.storyboardFrame
        if (storyboardFrame != null) {
            StoryboardSpriteThumbnail(
                frame = storyboardFrame,
                sheetBitmapCache = sheetBitmapCache,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio((storyboardFrame.width.toFloat() / storyboardFrame.height.coerceAtLeast(1).toFloat()).coerceIn(0.5f, 2.5f))
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.White.copy(alpha = 0.08f))
            )
        } else if (offlineFramePath != null) {
            OfflineFrameThumbnail(
                filePath = offlineFramePath,
                positionMs = hud.targetPositionMs,
                externalCache = offlineFrameCache,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.White.copy(alpha = 0.08f))
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = formatPlayerTime(hud.targetPositionMs),
                color = Color.White,
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
            if (showDeltaBadge && abs(hud.deltaMs) >= 1_000L && !hud.isCancelSeek) {
                Text(
                    text = PlayerGestureMath.formatSignedDeltaLabel(hud.deltaMs),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            } else if (durationMs > 0L) {
                Text(
                    text = "/ ${formatPlayerTime(durationMs)}",
                    color = Color.White.copy(alpha = 0.65f),
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1
                )
            }
        }
        if (hud.isCancelSeek) {
            Text(
                text = "Release to cancel",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier.testTag("player_scrub_cancel_label")
            )
        } else if (hud.fineScrubScale < 1f) {
            val precisionText = if (hud.fineScrubScale <= 0.30f) "0.25× Precision" else "0.5× Fine"
            Text(
                text = precisionText,
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        } else if (!hud.chapterTitle.isNullOrBlank()) {
            Text(
                text = hud.chapterTitle,
                color = Color.White.copy(alpha = 0.86f),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun OfflineFrameThumbnail(
    filePath: String,
    positionMs: Long,
    externalCache: SnapshotStateMap<Long, ImageBitmap>? = null,
    modifier: Modifier = Modifier
) {
    val localCache = remember(filePath) { mutableStateMapOf<Long, ImageBitmap>() }
    val frameCache = externalCache ?: localCache
    val bucketMs = (positionMs.coerceAtLeast(0L) / 2_000L) * 2_000L
    val cachedBitmap = frameCache[bucketMs] ?: frameCache.entries.minByOrNull { abs(it.key - bucketMs) }?.value

    LaunchedEffect(filePath, bucketMs) {
        if (frameCache.containsKey(bucketMs)) return@LaunchedEffect
        delay(60L)
        val loaded = withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(filePath)
                val frame = retriever.getFrameAtTime(
                    bucketMs * 1_000L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                )
                frame?.asImageBitmap()
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }
        if (loaded != null) {
            if (frameCache.size >= 24) {
                frameCache.keys.firstOrNull()?.let { oldest -> frameCache.remove(oldest) }
            }
            frameCache[bucketMs] = loaded
        }
    }

    Canvas(modifier = modifier) {
        val bmp = cachedBitmap ?: return@Canvas
        drawImage(
            image = bmp,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(bmp.width, bmp.height),
            dstSize = IntSize(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1))
        )
    }
}

@Composable
private fun StoryboardSpriteThumbnail(
    frame: StoryboardFrame,
    sheetBitmapCache: SnapshotStateMap<String, ImageBitmap>,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val cachedBitmap = sheetBitmapCache[frame.url]

    LaunchedEffect(frame.url) {
        if (sheetBitmapCache.containsKey(frame.url)) return@LaunchedEffect
        val loaded = loadStoryboardSheetBitmap(context, frame.url)
        if (loaded != null) {
            if (sheetBitmapCache.size >= 16) {
                sheetBitmapCache.keys.firstOrNull()?.let { oldest -> sheetBitmapCache.remove(oldest) }
            }
            sheetBitmapCache[frame.url] = loaded
        }
    }

    Canvas(modifier = modifier) {
        val bmp = cachedBitmap ?: return@Canvas
        val cols = frame.cols.coerceAtLeast(1)
        val rows = frame.rows.coerceAtLeast(1)
        val tileW = (bmp.width / cols).coerceAtLeast(1)
        val tileH = (bmp.height / rows).coerceAtLeast(1)
        val srcX = (frame.col.coerceIn(0, cols - 1) * tileW).coerceIn(0, (bmp.width - tileW).coerceAtLeast(0))
        val srcY = (frame.row.coerceIn(0, rows - 1) * tileH).coerceIn(0, (bmp.height - tileH).coerceAtLeast(0))
        drawImage(
            image = bmp,
            srcOffset = IntOffset(srcX, srcY),
            srcSize = IntSize(tileW, tileH),
            dstSize = IntSize(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1))
        )
    }
}

@Composable
internal fun UpNextCountdownOverlayCard(
    nextItem: QueuedVideoItem,
    secondsLeft: Int,
    isCompactHeight: Boolean,
    onPlayNow: () -> Unit,
    onCancel: () -> Unit
) {
    Column(
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .widthIn(max = 340.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.Black.copy(alpha = 0.88f))
            .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(16.dp))
            .padding(
                horizontal = if (isCompactHeight) 12.dp else 16.dp,
                vertical = if (isCompactHeight) 8.dp else 14.dp
            )
            .testTag("player_up_next_countdown_card"),
        verticalArrangement = Arrangement.spacedBy(if (isCompactHeight) 6.dp else 10.dp)
    ) {
        Text(
            text = "Up next in ${secondsLeft}s",
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Bold
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(if (isCompactHeight) 60.dp else 92.dp)
                    .height(if (isCompactHeight) 34.dp else 52.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White.copy(alpha = 0.1f)),
                contentAlignment = Alignment.Center
            ) {
                if (nextItem.thumbnail.isNotBlank()) {
                    AsyncImage(
                        model = nextItem.thumbnail,
                        contentDescription = nextItem.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.7f)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = nextItem.title,
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = if (isCompactHeight) 1 else 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (nextItem.channel.isNotBlank()) {
                    Text(
                        text = nextItem.channel,
                        color = Color.White.copy(alpha = 0.7f),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
        ) {
            OutlinedButton(
                onClick = onCancel,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.testTag("player_up_next_cancel_button")
            ) {
                Text("Cancel", color = Color.White)
            }
            Button(
                onClick = onPlayNow,
                shape = RoundedCornerShape(20.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                modifier = Modifier.testTag("player_up_next_play_now_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.SkipNext,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("Play now")
            }
        }
    }
}
