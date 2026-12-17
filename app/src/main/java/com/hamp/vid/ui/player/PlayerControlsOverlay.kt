package com.hamp.vid.ui.player

import android.graphics.drawable.BitmapDrawable
import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.BrightnessHigh
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.FullscreenExit
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.hamp.vid.R
import com.hamp.vid.domain.LiveState
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.domain.StoryboardFrame
import com.hamp.vid.domain.VideoChapter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun PlayerGestureSurface(
    playerWidthPx: Float,
    playerHeightPx: Float,
    durationMs: Long,
    showNativeVideo: Boolean,
    isSeekable: Boolean,
    isFullscreen: Boolean,
    controlsVisible: Boolean,
    onToggleControls: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onHorizontalScrubStart: () -> Unit,
    onHorizontalScrubBy: (Float) -> Unit,
    onHorizontalScrubFinish: () -> Unit,
    onHorizontalScrubCancel: () -> Unit,
    onDragStartBrightness: () -> Unit,
    onAdjustBrightness: (Float) -> Unit,
    onSyncVolumeStart: () -> Unit,
    onAdjustVolume: (Float) -> Unit
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val edgeGuardPx = remember(density) { with(density) { 20.dp.toPx() } }
    val bottomBarGuardPx = remember(density) { with(density) { 88.dp.toPx() } }
    val travelRangePx = remember(density, playerHeightPx) {
        with(density) { 210.dp.toPx() }.coerceAtLeast(playerHeightPx * 0.65f)
    }

    val currentShowNative by rememberUpdatedState(showNativeVideo)
    val currentIsSeekable by rememberUpdatedState(isSeekable)
    val currentDurationMs by rememberUpdatedState(durationMs)
    val currentIsFullscreen by rememberUpdatedState(isFullscreen)
    val currentControlsVisible by rememberUpdatedState(controlsVisible)
    val currentWidth by rememberUpdatedState(playerWidthPx)
    val currentHeight by rememberUpdatedState(playerHeightPx)
    val currentToggleControls by rememberUpdatedState(onToggleControls)
    val currentSeekBy by rememberUpdatedState(onSeekBy)
    val currentHorizStart by rememberUpdatedState(onHorizontalScrubStart)
    val currentHorizBy by rememberUpdatedState(onHorizontalScrubBy)
    val currentHorizFinish by rememberUpdatedState(onHorizontalScrubFinish)
    val currentHorizCancel by rememberUpdatedState(onHorizontalScrubCancel)
    val currentStartBrightness by rememberUpdatedState(onDragStartBrightness)
    val currentAdjustBrightness by rememberUpdatedState(onAdjustBrightness)
    val currentSyncVolumeStart by rememberUpdatedState(onSyncVolumeStart)
    val currentAdjustVolume by rememberUpdatedState(onAdjustVolume)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(edgeGuardPx, bottomBarGuardPx, travelRangePx) {
                var pendingSingleTapJob: Job? = null
                var lastTapAtMs = 0L
                var lastTapZone: PlayerTapZone? = null
                var burstActiveUntilMs = 0L
                var burstZone: PlayerTapZone? = null

                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downX = down.position.x
                    val downY = down.position.y
                    val width = currentWidth
                    val height = currentHeight
                    val touchSlop = viewConfiguration.touchSlop

                    var totalDx = 0f
                    var totalDy = 0f
                    var dragDecided = false
                    var activeDragMode = PlayerDragMode.NONE
                    var movedBeyondSlop = false
                    var completedCleanly = false

                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.size > 1) {
                                movedBeyondSlop = true
                                break
                            }
                            val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.first()
                            if (!change.pressed) {
                                completedCleanly = true
                                break
                            }
                            val delta = change.positionChange()
                            totalDx += delta.x
                            totalDy += delta.y

                            if (!dragDecided) {
                                val absDx = abs(totalDx)
                                val absDy = abs(totalDy)
                                if (absDx > touchSlop || absDy > touchSlop) {
                                    movedBeyondSlop = true
                                    dragDecided = true
                                    val dur = currentDurationMs
                                    if (absDy > absDx * 1.15f) {
                                        val candidate = PlayerGestureMath.resolveDragMode(
                                            startX = downX,
                                            startY = downY,
                                            widthPx = width,
                                            heightPx = height,
                                            edgeGuardPx = edgeGuardPx,
                                            enforceBottomGuard = currentIsFullscreen
                                        )
                                        if (candidate != PlayerDragMode.NONE) {
                                            activeDragMode = candidate
                                            pendingSingleTapJob?.cancel()
                                            pendingSingleTapJob = null
                                            if (candidate == PlayerDragMode.BRIGHTNESS) {
                                                currentStartBrightness()
                                            } else {
                                                currentSyncVolumeStart()
                                            }
                                            change.consume()
                                        }
                                    } else if (
                                        absDx > absDy * 1.25f &&
                                        currentShowNative &&
                                        currentIsSeekable &&
                                        dur > 0L &&
                                        PlayerGestureMath.canStartHorizontalSeekDrag(
                                            startX = downX,
                                            startY = downY,
                                            widthPx = width,
                                            heightPx = height,
                                            edgeGuardPx = edgeGuardPx,
                                            bottomGuardPx = if (currentControlsVisible) bottomBarGuardPx else 0f
                                        )
                                    ) {
                                        activeDragMode = PlayerDragMode.SEEK_HORIZONTAL
                                        pendingSingleTapJob?.cancel()
                                        pendingSingleTapJob = null
                                        currentHorizStart()
                                        val initialDeltaMs = PlayerGestureMath.computeHorizontalSeekDeltaMsExact(
                                            dragAmountX = totalDx,
                                            containerWidthPx = width,
                                            durationMs = dur
                                        )
                                        if (initialDeltaMs != 0f) {
                                            currentHorizBy(initialDeltaMs)
                                        }
                                        change.consume()
                                    }
                                }
                            } else if (activeDragMode == PlayerDragMode.SEEK_HORIZONTAL && delta.x != 0f) {
                                change.consume()
                                val dur = currentDurationMs
                                if (dur > 0L) {
                                    currentHorizBy(
                                        PlayerGestureMath.computeHorizontalSeekDeltaMsExact(
                                            dragAmountX = delta.x,
                                            containerWidthPx = width,
                                            durationMs = dur
                                        )
                                    )
                                }
                            } else if (
                                (activeDragMode == PlayerDragMode.BRIGHTNESS || activeDragMode == PlayerDragMode.VOLUME) &&
                                delta.y != 0f
                            ) {
                                change.consume()
                                val normalizedDelta = PlayerGestureMath.computeVerticalDelta(
                                    dragAmountY = delta.y,
                                    travelRangePx = travelRangePx
                                )
                                if (activeDragMode == PlayerDragMode.BRIGHTNESS) {
                                    currentAdjustBrightness(normalizedDelta)
                                } else {
                                    currentAdjustVolume(normalizedDelta)
                                }
                            }
                        }
                    } catch (ce: CancellationException) {
                        if (activeDragMode == PlayerDragMode.SEEK_HORIZONTAL) {
                            currentHorizCancel()
                        }
                        throw ce
                    }

                    if (activeDragMode == PlayerDragMode.SEEK_HORIZONTAL) {
                        if (completedCleanly) {
                            currentHorizFinish()
                        } else {
                            currentHorizCancel()
                        }
                        return@awaitEachGesture
                    }

                    if (!movedBeyondSlop && activeDragMode == PlayerDragMode.NONE) {
                        val now = SystemClock.uptimeMillis()
                        val zone = PlayerGestureMath.resolveTapZone(downX, width)
                        val canDoubleTapSeek = currentShowNative && currentIsSeekable &&
                            (zone == PlayerTapZone.LEFT || zone == PlayerTapZone.RIGHT)

                        if (!canDoubleTapSeek) {
                            pendingSingleTapJob?.cancel()
                            pendingSingleTapJob = null
                            lastTapZone = null
                            burstZone = null
                            burstActiveUntilMs = 0L
                            currentToggleControls()
                        } else if (now <= burstActiveUntilMs && burstZone == zone) {
                            pendingSingleTapJob?.cancel()
                            pendingSingleTapJob = null
                            burstActiveUntilMs = now + 750L
                            lastTapAtMs = now
                            lastTapZone = zone
                            currentSeekBy(
                                if (zone == PlayerTapZone.LEFT) {
                                    -PlayerGestureMath.DEFAULT_SEEK_STEP_MS
                                } else {
                                    PlayerGestureMath.DEFAULT_SEEK_STEP_MS
                                }
                            )
                        } else if (lastTapZone == zone && (now - lastTapAtMs) <= PlayerGestureMath.DOUBLE_TAP_WINDOW_MS) {
                            pendingSingleTapJob?.cancel()
                            pendingSingleTapJob = null
                            burstZone = zone
                            burstActiveUntilMs = now + 750L
                            lastTapAtMs = now
                            currentSeekBy(
                                if (zone == PlayerTapZone.LEFT) {
                                    -PlayerGestureMath.DEFAULT_SEEK_STEP_MS
                                } else {
                                    PlayerGestureMath.DEFAULT_SEEK_STEP_MS
                                }
                            )
                        } else {
                            pendingSingleTapJob?.cancel()
                            lastTapAtMs = now
                            lastTapZone = zone
                            burstZone = null
                            burstActiveUntilMs = 0L
                            pendingSingleTapJob = scope.launch {
                                delay(PlayerGestureMath.DOUBLE_TAP_WINDOW_MS)
                                lastTapZone = null
                                currentToggleControls()
                            }
                        }
                    }
                }
            }
    )
}

@Composable
internal fun BoxScope.PlayerSeekRippleOverlay(
    seekBurst: SeekBurstState?
) {
    val isBackward = seekBurst?.side == SeekBurstSide.BACKWARD
    val isForward = seekBurst?.side == SeekBurstSide.FORWARD
    var lastBackward by remember { mutableStateOf<SeekBurstState?>(null) }
    var lastForward by remember { mutableStateOf<SeekBurstState?>(null) }
    if (isBackward) lastBackward = seekBurst
    if (isForward) lastForward = seekBurst

    AnimatedVisibility(
        visible = isBackward,
        enter = fadeIn(tween(120)),
        exit = fadeOut(tween(220)),
        modifier = Modifier
            .align(Alignment.CenterStart)
            .fillMaxHeight()
            .fillMaxWidth(0.34f)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(topEnd = 160.dp, bottomEnd = 160.dp))
                .background(Color.Black.copy(alpha = 0.45f)),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.FastRewind,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(30.dp)
                )
                Text(
                    text = lastBackward?.let { PlayerGestureMath.formatSeekBurstLabel(it.cumulativeDeltaMs) } ?: "",
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }

    AnimatedVisibility(
        visible = isForward,
        enter = fadeIn(tween(120)),
        exit = fadeOut(tween(220)),
        modifier = Modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
            .fillMaxWidth(0.34f)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(topStart = 160.dp, bottomStart = 160.dp))
                .background(Color.Black.copy(alpha = 0.45f)),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.FastForward,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(30.dp)
                )
                Text(
                    text = lastForward?.let { PlayerGestureMath.formatSeekBurstLabel(it.cumulativeDeltaMs) } ?: "",
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
internal fun BoxScope.PlayerVerticalGaugeOverlay(
    gauge: VerticalGaugeHud?,
    isCompactHeight: Boolean,
    isFullscreen: Boolean
) {
    var lastGauge by remember { mutableStateOf<VerticalGaugeHud?>(null) }
    if (gauge != null) {
        lastGauge = gauge
    }
    val edgePadding = if (isFullscreen) Modifier.displayCutoutPadding() else Modifier
    val barHeight = if (isCompactHeight) 74.dp else 108.dp
    val displayGauge = gauge ?: lastGauge
    val gaugeAlignment = if (displayGauge?.mode == PlayerDragMode.BRIGHTNESS) {
        Alignment.CenterStart
    } else {
        Alignment.CenterEnd
    }

    AnimatedVisibility(
        visible = gauge != null,
        enter = fadeIn(tween(90)),
        exit = fadeOut(tween(200)),
        modifier = Modifier
            .align(gaugeAlignment)
            .then(edgePadding)
            .padding(horizontal = 14.dp)
    ) {
        displayGauge?.let { hud ->
            val animatedFraction by animateFloatAsState(
                targetValue = hud.fraction.coerceIn(0f, 1f),
                animationSpec = tween(durationMillis = 60),
                label = "gauge_fraction"
            )
            val icon = when (hud.mode) {
                PlayerDragMode.BRIGHTNESS -> Icons.Outlined.BrightnessHigh
                PlayerDragMode.VOLUME -> when {
                    hud.displayPercent <= 0 -> Icons.AutoMirrored.Filled.VolumeOff
                    hud.displayPercent <= 45 -> Icons.AutoMirrored.Filled.VolumeDown
                    else -> Icons.AutoMirrored.Filled.VolumeUp
                }
                PlayerDragMode.NONE,
                PlayerDragMode.SEEK_HORIZONTAL -> Icons.Outlined.BrightnessHigh
            }
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.Black.copy(alpha = 0.78f))
                    .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(20.dp))
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = hud.label,
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Box(
                    modifier = Modifier
                        .width(6.dp)
                        .height(barHeight)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color.White.copy(alpha = 0.25f)),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillMaxHeight(animatedFraction.coerceAtLeast(0.03f))
                            .clip(RoundedCornerShape(3.dp))
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
internal fun BoxScope.PlayerToastOverlay(
    toast: ToastHud?,
    topPadding: Dp
) {
    var lastToast by remember { mutableStateOf<ToastHud?>(null) }
    if (toast != null) {
        lastToast = toast
    }
    val displayToast = toast ?: lastToast

    AnimatedVisibility(
        visible = toast != null,
        enter = fadeIn(tween(120)),
        exit = fadeOut(tween(180)),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .padding(top = topPadding, start = 16.dp, end = 16.dp)
    ) {
        displayToast?.let { hud ->
            Row(
                modifier = Modifier
                    .widthIn(max = 280.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.Black.copy(alpha = 0.82f))
                    .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(20.dp))
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = hud.icon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = hud.label,
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
internal fun BoxScope.PlayerControlsLayer(
    props: VideoContainerProps,
    showNativeVideo: Boolean,
    isCompactWidth: Boolean,
    isCompactHeight: Boolean,
    isSeekable: Boolean
) {
    val state = props.state
    val activeSource = props.activeSource
    val controlsCutoutPadding = when {
        state.isFullscreen -> Modifier.displayCutoutPadding()
        props.isWideLandscape -> Modifier.windowInsetsPadding(
            WindowInsets.safeDrawing.only(WindowInsetsSides.Start)
        )
        else -> Modifier
    }
    val density = LocalDensity.current
    var bottomBarHeightPx by remember { mutableIntStateOf(0) }
    val measuredBottomBarDp = with(density) { bottomBarHeightPx.toDp() }
    val isLive = state.details?.liveState == LiveState.LIVE || state.details?.livestream == true
    val autoAdvanceSeconds = props.autoAdvanceSecondsLeft
    val upcomingItem = state.nextQueueItem
    val showingAutoAdvance = autoAdvanceSeconds != null && upcomingItem != null
    val isScrubActive = (props.isScrubbing || props.isHorizontalGestureScrubbing) && props.durationMs > 0L && !isLive

    // WebVTT Caption Overlay cleanly clears the measured bottom seek bar & time row
    if (props.captionText.isNotBlank() && showNativeVideo && !isScrubActive) {
        val visibleOffset = (measuredBottomBarDp + 6.dp).coerceAtLeast(
            if (isCompactHeight) 94.dp else 104.dp
        )
        val captionBottom by animateDpAsState(
            targetValue = if (props.showControls) visibleOffset else 16.dp,
            animationSpec = tween(durationMillis = 150),
            label = "caption_bottom_padding"
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .widthIn(max = 560.dp)
                .padding(start = 16.dp, end = 16.dp, bottom = captionBottom)
                .clip(RoundedCornerShape(4.dp))
                .background(Color.Black.copy(alpha = 0.8f))
                .padding(horizontal = 8.dp, vertical = 3.dp)
        ) {
            Text(
                text = props.captionText,
                color = Color.White,
                fontSize = if (isCompactHeight) 13.sp else 15.sp,
                textAlign = TextAlign.Center
            )
        }
    }

    // Subtle passive buffering indicator even when controls are hidden
    if (showNativeVideo && props.isBuffering && !props.showControls && !isScrubActive) {
        CircularProgressIndicator(
            modifier = Modifier
                .align(Alignment.Center)
                .size(34.dp),
            strokeWidth = 3.dp,
            color = Color.White.copy(alpha = 0.9f)
        )
    }

    // Floating Storyboard + Chapter + Delta Scrubbing HUD
    if (isScrubActive) {
        val targetPos = props.displayedPositionMs.coerceIn(0L, props.durationMs)
        val frame = state.details?.storyboardSpec?.resolveFrameForPosition(targetPos)
        val chapter = MediaSelection.chapterAt(state.details?.chapters.orEmpty(), targetPos)
        val scrubHud = HorizontalScrubHud(
            originPositionMs = props.scrubOriginPositionMs,
            targetPositionMs = targetPos,
            deltaMs = targetPos - props.scrubOriginPositionMs,
            chapterTitle = chapter?.title,
            storyboardFrame = frame
        )
        if (props.isHorizontalGestureScrubbing || !props.showControls) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 16.dp)
            ) {
                StoryboardScrubPreviewCard(
                    hud = scrubHud,
                    durationMs = props.durationMs,
                    isCompactHeight = isCompactHeight,
                    showDeltaBadge = true
                )
            }
        } else {
            BoxWithConstraints(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .then(controlsCutoutPadding)
                    .padding(
                        start = 10.dp,
                        end = 10.dp,
                        bottom = measuredBottomBarDp.coerceAtLeast(64.dp) + 6.dp
                    )
            ) {
                val cardWidth = if (scrubHud.storyboardFrame != null) {
                    if (isCompactHeight) 132.dp else 156.dp
                } else {
                    148.dp
                }
                val fraction = (targetPos.toFloat() / props.durationMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
                val maxOffsetDp = (maxWidth - cardWidth).coerceAtLeast(0.dp)
                val targetX = ((maxWidth * fraction) - (cardWidth / 2f)).coerceIn(0.dp, maxOffsetDp)
                Box(modifier = Modifier.offset(x = targetX)) {
                    StoryboardScrubPreviewCard(
                        hud = scrubHud,
                        durationMs = props.durationMs,
                        isCompactHeight = isCompactHeight,
                        showDeltaBadge = abs(scrubHud.deltaMs) >= 1_000L
                    )
                }
            }
        }
    }

    // Watch-history Auto-Resume notice pill ("Resumed from MM:SS · Start over")
    val resumedMs = state.historyResumedFromMs
    AnimatedVisibility(
        visible = resumedMs != null && showNativeVideo && !showingAutoAdvance && !isScrubActive,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(220)),
        modifier = Modifier
            .align(Alignment.BottomStart)
            .then(controlsCutoutPadding)
            .padding(
                start = 12.dp,
                end = 12.dp,
                bottom = if (props.showControls) {
                    measuredBottomBarDp.coerceAtLeast(72.dp) + 8.dp
                } else {
                    16.dp
                }
            )
    ) {
        resumedMs?.let { ms ->
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(20.dp))
                    .clickable(role = Role.Button, onClick = props.onRestartFromBeginning)
                    .testTag("player_resume_restart_button"),
                contentAlignment = Alignment.CenterStart
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.Black.copy(alpha = 0.84f))
                        .border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(20.dp))
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Replay,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Resumed from ${formatPlayerTime(ms)}",
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1
                    )
                    Text(
                        text = "Start over",
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }
        }
    }

    // Top Player Bar: Back + Title/Channel + Queue/Autoplay + CC + Quality
    AnimatedVisibility(
        visible = props.showControls && !props.isHorizontalGestureScrubbing,
        enter = fadeIn(tween(150)),
        exit = fadeOut(tween(180)),
        modifier = Modifier.align(Alignment.TopCenter)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(controlsCutoutPadding)
                .padding(
                    horizontal = 6.dp,
                    vertical = if (isCompactHeight) 2.dp else 6.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = props.onBackOrExitFullscreen,
                modifier = Modifier.testTag("player_back_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (state.isFullscreen) "Exit fullscreen" else "Close player",
                    tint = Color.White,
                    modifier = Modifier.size(28.dp)
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 6.dp)
            ) {
                Text(
                    text = state.title,
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (state.channel.isNotBlank() && !isCompactHeight) {
                    Text(
                        text = state.channel,
                        color = Color.White.copy(alpha = 0.72f),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            val showQueuePill = state.queue.size > 1 || state.playlistName != null
            if (showQueuePill) {
                PlayerControlPill(
                    onClick = props.onOpenQueue,
                    testTag = "player_queue_button"
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.PlaylistPlay,
                            contentDescription = "Open playback queue",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "${state.queueIndex + 1}/${state.queue.size}",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }

            if ((!state.offlineOnly || state.queue.size > 1) && (!isCompactWidth || !showQueuePill)) {
                PlayerControlPill(
                    onClick = props.onToggleAutoplayNext,
                    testTag = "player_autoplay_button"
                ) {
                    Icon(
                        imageVector = if (state.autoplayNextEnabled) {
                            Icons.Filled.PlayCircle
                        } else {
                            Icons.Outlined.PauseCircle
                        },
                        contentDescription = if (state.autoplayNextEnabled) {
                            "Autoplay next on"
                        } else {
                            "Autoplay next off"
                        },
                        tint = if (state.autoplayNextEnabled) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            Color.White.copy(alpha = 0.7f)
                        },
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            if (!state.offlineOnly) {
                PlayerControlPill(
                    onClick = props.onOpenCaptions,
                    testTag = "player_captions_button"
                ) {
                    Text(
                        text = "CC",
                        color = if (state.selectedCaptionTrack != null) MaterialTheme.colorScheme.primary else Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (activeSource != null) {
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button, onClick = props.onOpenQuality)
                        .testTag("player_quality_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
                            .border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = state.qualityBadgeLabel.ifBlank { activeSource.qualityLabel },
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }

    // Center Transport / Loading / Retry / Up Next Countdown
    AnimatedVisibility(
        visible = (props.showControls || showingAutoAdvance) && !props.isHorizontalGestureScrubbing,
        enter = fadeIn(tween(150)),
        exit = fadeOut(tween(180)),
        modifier = Modifier.align(Alignment.Center)
    ) {
        if (showingAutoAdvance) {
            UpNextCountdownOverlayCard(
                nextItem = upcomingItem,
                secondsLeft = autoAdvanceSeconds,
                isCompactHeight = isCompactHeight,
                onPlayNow = props.onPlayNextNow,
                onCancel = props.onCancelAutoAdvance
            )
        } else if (!showNativeVideo) {
            val hasAdjacent = state.hasAnyAdjacentTrack
            val skipIconSize = if (isCompactHeight) 26.dp else 30.dp
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (isCompactHeight) 16.dp else 24.dp)
            ) {
                if (hasAdjacent) {
                    IconButton(
                        onClick = props.onPrevious,
                        enabled = state.hasPrevious,
                        modifier = Modifier.testTag("player_previous_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SkipPrevious,
                            contentDescription = "Previous video",
                            tint = if (state.hasPrevious) Color.White else Color.White.copy(alpha = 0.35f),
                            modifier = Modifier.size(skipIconSize)
                        )
                    }
                }

                if (state.detailsLoading) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(color = Color.White)
                        Text(
                            text = "Loading video…",
                            color = Color.White,
                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                } else {
                    Button(
                        onClick = {
                            if (state.offlineOnly) props.onPlayOnline() else props.onRetryDetails()
                        },
                        shape = RoundedCornerShape(24.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        modifier = Modifier.testTag("player_retry_playback_button")
                    ) {
                        Icon(imageVector = Icons.Filled.Refresh, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (state.offlineOnly) "Play online" else "Retry playback")
                    }
                }

                if (hasAdjacent) {
                    val hasNext = state.nextQueueItem != null
                    IconButton(
                        onClick = props.onNext,
                        enabled = hasNext,
                        modifier = Modifier.testTag("player_next_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SkipNext,
                            contentDescription = "Next video",
                            tint = if (hasNext) Color.White else Color.White.copy(alpha = 0.35f),
                            modifier = Modifier.size(skipIconSize)
                        )
                    }
                }
            }
        } else {
            val hasAdjacent = state.hasAnyAdjacentTrack
            val centerButtonSize = if (isCompactHeight) 48.dp else 56.dp
            val centerIconSize = if (isCompactHeight) 26.dp else 32.dp
            val seekIconSize = if (isCompactHeight) 24.dp else 30.dp
            val skipIconSize = if (isCompactHeight) 26.dp else 30.dp
            val centerSpacing = when {
                isCompactHeight -> 18.dp
                else -> 26.dp
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(centerSpacing)
            ) {
                if (hasAdjacent) {
                    val canRestartOrPrev = state.hasPrevious || (isSeekable && props.displayedPositionMs > 5_000L)
                    IconButton(
                        onClick = props.onPrevious,
                        enabled = canRestartOrPrev,
                        modifier = Modifier.testTag("player_previous_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SkipPrevious,
                            contentDescription = if (isSeekable && props.displayedPositionMs > 5_000L) {
                                "Restart video"
                            } else {
                                "Previous video"
                            },
                            tint = if (canRestartOrPrev) Color.White else Color.White.copy(alpha = 0.35f),
                            modifier = Modifier.size(skipIconSize)
                        )
                    }
                } else {
                    IconButton(
                        onClick = { props.onSeekBy(-PlayerGestureMath.DEFAULT_SEEK_STEP_MS) },
                        enabled = isSeekable,
                        modifier = Modifier.testTag("player_rewind_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.FastRewind,
                            contentDescription = "Rewind 10 seconds",
                            tint = if (isSeekable) Color.White else Color.White.copy(alpha = 0.35f),
                            modifier = Modifier.size(seekIconSize)
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(centerButtonSize)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.16f))
                        .border(1.5.dp, Color.White.copy(alpha = 0.35f), CircleShape)
                        .clickable(role = Role.Button, onClick = props.onPlayPause)
                        .testTag("player_play_pause_button"),
                    contentAlignment = Alignment.Center
                ) {
                    if (props.isBuffering) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(if (isCompactHeight) 24.dp else 28.dp),
                            strokeWidth = 2.5.dp,
                            color = Color.White
                        )
                    } else {
                        Icon(
                            imageVector = when {
                                props.isPlaying -> Icons.Filled.Pause
                                props.isEnded -> Icons.Filled.Replay
                                else -> Icons.Filled.PlayArrow
                            },
                            contentDescription = when {
                                props.isPlaying -> "Pause"
                                props.isEnded -> "Replay"
                                else -> "Play"
                            },
                            tint = Color.White,
                            modifier = Modifier.size(centerIconSize)
                        )
                    }
                }

                if (hasAdjacent) {
                    val hasNext = state.nextQueueItem != null
                    IconButton(
                        onClick = props.onNext,
                        enabled = hasNext,
                        modifier = Modifier.testTag("player_next_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SkipNext,
                            contentDescription = "Next video",
                            tint = if (hasNext) Color.White else Color.White.copy(alpha = 0.35f),
                            modifier = Modifier.size(skipIconSize)
                        )
                    }
                } else {
                    IconButton(
                        onClick = { props.onSeekBy(PlayerGestureMath.DEFAULT_SEEK_STEP_MS) },
                        enabled = isSeekable,
                        modifier = Modifier.testTag("player_forward_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.FastForward,
                            contentDescription = "Forward 10 seconds",
                            tint = if (isSeekable) Color.White else Color.White.copy(alpha = 0.35f),
                            modifier = Modifier.size(seekIconSize)
                        )
                    }
                }
            }
        }
    }

    // Bottom Seek Bar (with buffered progress + chapter ticks) & Controls Row
    AnimatedVisibility(
        visible = props.showControls && !showingAutoAdvance && !props.isHorizontalGestureScrubbing,
        enter = fadeIn(tween(150)),
        exit = fadeOut(tween(180)),
        modifier = Modifier.align(Alignment.BottomCenter)
    ) {
        val chapters = state.details?.chapters.orEmpty()
        val currentChapter = if (showNativeVideo && chapters.isNotEmpty() && !isLive) {
            MediaSelection.chapterAt(chapters, props.displayedPositionMs)
        } else {
            null
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { bottomBarHeightPx = it.height }
                .then(controlsCutoutPadding)
                .padding(horizontal = 10.dp, vertical = if (isCompactHeight) 0.dp else 2.dp)
        ) {
            if (showNativeVideo && (!isLive || props.durationMs > 0L)) {
                PlayerSeekBar(
                    positionMs = props.displayedPositionMs,
                    bufferedPositionMs = props.bufferedPositionMs,
                    durationMs = props.durationMs,
                    chapters = chapters,
                    isScrubbing = props.isScrubbing,
                    enabled = props.durationMs > 0L,
                    onScrubChange = props.onScrubChange,
                    onScrubFinish = props.onScrubFinish,
                    onScrubCancel = props.onScrubCancel
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isLive) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(MaterialTheme.colorScheme.primary)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "LIVE",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        Text(
                            text = if (props.durationMs > 0L) formatPlayerTime(props.durationMs) else "Streaming",
                            color = Color.White.copy(alpha = 0.85f),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    val timeLabel = if (showNativeVideo) {
                        "${formatPlayerTime(props.displayedPositionMs)} / ${
                            if (props.durationMs > 0L) formatPlayerTime(props.durationMs) else state.details?.duration ?: "--:--"
                        }"
                    } else {
                        "--:-- / ${state.details?.duration ?: "--:--"}"
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = timeLabel,
                            color = Color.White.copy(alpha = 0.88f),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            softWrap = false
                        )
                        if (currentChapter != null && !isCompactWidth) {
                            Text(
                                text = "· ${currentChapter.title}",
                                color = Color.White.copy(alpha = 0.68f),
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    PlayerControlPill(
                        onClick = props.onOpenSpeed,
                        testTag = "player_speed_button",
                        enabled = showNativeVideo
                    ) {
                        Text(
                            text = if (state.playbackSpeed == 1.0f) "1×" else "${state.playbackSpeed}×",
                            color = if (showNativeVideo) Color.White else Color.White.copy(alpha = 0.4f),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    PlayerControlPill(
                        onClick = props.onToggleAspectRatio,
                        testTag = "player_aspect_button",
                        enabled = showNativeVideo
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AspectRatio,
                            contentDescription = "Toggle aspect ratio",
                            tint = when {
                                !showNativeVideo -> Color.White.copy(alpha = 0.4f)
                                state.fillScreen -> MaterialTheme.colorScheme.primary
                                else -> Color.White
                            },
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    if (props.pipSupported) {
                        PlayerControlPill(
                            onClick = props.onEnterPip,
                            testTag = "player_pip_button",
                            enabled = props.canEnterPipManually && showNativeVideo
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.PictureInPictureAlt,
                                contentDescription = stringResource(R.string.cd_pip_enter),
                                tint = if (props.canEnterPipManually && showNativeVideo) {
                                    Color.White
                                } else {
                                    Color.White.copy(alpha = 0.4f)
                                },
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = props.onToggleFullscreen,
                        modifier = Modifier.testTag("player_fullscreen_button")
                    ) {
                        Icon(
                            imageVector = if (state.isFullscreen) {
                                Icons.Outlined.FullscreenExit
                            } else {
                                Icons.Outlined.Fullscreen
                            },
                            contentDescription = if (state.isFullscreen) "Exit fullscreen" else "Enter fullscreen",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerSeekBar(
    positionMs: Long,
    bufferedPositionMs: Long,
    durationMs: Long,
    chapters: List<VideoChapter>,
    isScrubbing: Boolean,
    enabled: Boolean,
    onScrubChange: (Long) -> Unit,
    onScrubFinish: () -> Unit,
    onScrubCancel: () -> Unit
) {
    val density = LocalDensity.current
    val horizontalPadPx = remember(density) { with(density) { 10.dp.toPx() } }
    val trackHeightDp by animateDpAsState(
        targetValue = if (isScrubbing) 6.dp else 3.5.dp,
        animationSpec = tween(durationMillis = 120),
        label = "seekbar_track_height"
    )
    val thumbRadiusDp by animateDpAsState(
        targetValue = if (isScrubbing) 10.dp else 6.5.dp,
        animationSpec = tween(durationMillis = 120),
        label = "seekbar_thumb_radius"
    )

    val safeDuration = durationMs.coerceAtLeast(1L)
    val clampedPos = positionMs.coerceIn(0L, safeDuration)
    val progressFraction = if (durationMs > 0L) (clampedPos.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f) else 0f
    val bufferedFraction = if (durationMs > 0L) {
        (bufferedPositionMs.coerceIn(clampedPos, safeDuration).toFloat() / safeDuration.toFloat()).coerceIn(progressFraction, 1f)
    } else {
        0f
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    val currentEnabled by rememberUpdatedState(enabled)
    val currentDuration by rememberUpdatedState(durationMs)
    val currentOnScrubChange by rememberUpdatedState(onScrubChange)
    val currentOnScrubFinish by rememberUpdatedState(onScrubFinish)
    val currentOnScrubCancel by rememberUpdatedState(onScrubCancel)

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
                        currentOnScrubChange(clamped)
                        currentOnScrubFinish()
                        true
                    }
                }
            }
            .pointerInput(horizontalPadPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!currentEnabled || currentDuration <= 0L) {
                        return@awaitEachGesture
                    }
                    down.consume()
                    val trackWidth = (size.width.toFloat() - horizontalPadPx * 2f).coerceAtLeast(1f)
                    currentOnScrubChange(
                        PlayerGestureMath.computeScrubPositionFromX(
                            touchX = down.position.x,
                            trackStartX = horizontalPadPx,
                            trackWidthPx = trackWidth,
                            durationMs = currentDuration
                        )
                    )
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
                            currentOnScrubChange(
                                PlayerGestureMath.computeScrubPositionFromX(
                                    touchX = change.position.x,
                                    trackStartX = horizontalPadPx,
                                    trackWidthPx = activeTrackWidth,
                                    durationMs = currentDuration
                                )
                            )
                        }
                    } catch (ce: CancellationException) {
                        currentOnScrubCancel()
                        throw ce
                    }
                    if (finishedCleanly) {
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
            val centerY = size.height / 2f
            val topY = centerY - trackHeight / 2f
            val corner = CornerRadius(trackHeight / 2f, trackHeight / 2f)

            // Inactive base track
            drawRoundRect(
                color = Color.White.copy(alpha = 0.24f),
                topLeft = Offset(trackStart, topY),
                size = Size(trackWidth, trackHeight),
                cornerRadius = corner
            )

            // Buffered range track
            if (bufferedFraction > 0f) {
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.50f),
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

@Composable
private fun StoryboardScrubPreviewCard(
    hud: HorizontalScrubHud,
    durationMs: Long,
    isCompactHeight: Boolean,
    showDeltaBadge: Boolean
) {
    val cardWidth = if (hud.storyboardFrame != null) {
        if (isCompactHeight) 132.dp else 156.dp
    } else {
        148.dp
    }
    Column(
        modifier = Modifier
            .width(cardWidth)
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Black.copy(alpha = 0.86f))
            .border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(10.dp))
            .padding(6.dp)
            .testTag("player_scrub_preview_card"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        hud.storyboardFrame?.let { frame ->
            StoryboardSpriteThumbnail(
                frame = frame,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio((frame.width.toFloat() / frame.height.coerceAtLeast(1).toFloat()).coerceIn(0.5f, 2.5f))
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.White.copy(alpha = 0.08f))
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = formatPlayerTime(hud.targetPositionMs),
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
            if (showDeltaBadge && abs(hud.deltaMs) >= 1_000L) {
                Text(
                    text = PlayerGestureMath.formatSignedDeltaLabel(hud.deltaMs),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            } else if (durationMs > 0L) {
                Text(
                    text = "/ ${formatPlayerTime(durationMs)}",
                    color = Color.White.copy(alpha = 0.65f),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1
                )
            }
        }
        if (!hud.chapterTitle.isNullOrBlank()) {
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
private fun StoryboardSpriteThumbnail(
    frame: StoryboardFrame,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var sheetBitmap by remember(frame.url) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(frame.url) {
        val loader = context.imageLoader
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val request = ImageRequest.Builder(context)
                    .data(frame.url)
                    .allowHardware(false)
                    .build()
                val result = loader.execute(request) as? SuccessResult
                (result?.drawable as? BitmapDrawable)?.bitmap?.asImageBitmap()
            }.getOrNull()
        }
        sheetBitmap = loaded
    }

    Canvas(modifier = modifier) {
        val bmp = sheetBitmap ?: return@Canvas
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
private fun UpNextCountdownOverlayCard(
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
            style = MaterialTheme.typography.labelLarge,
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
