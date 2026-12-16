package com.hamp.vid.ui.player

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.BrightnessHigh
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.FullscreenExit
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hamp.vid.domain.LiveState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
internal fun PlayerGestureSurface(
    playerWidthPx: Float,
    playerHeightPx: Float,
    showNativeVideo: Boolean,
    isSeekable: Boolean,
    isFullscreen: Boolean,
    onToggleControls: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onDragStartBrightness: () -> Unit,
    onAdjustBrightness: (Float) -> Unit,
    onSyncVolumeStart: () -> Unit,
    onAdjustVolume: (Float) -> Unit
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val edgeGuardPx = remember(density) { with(density) { 20.dp.toPx() } }
    val travelRangePx = remember(density, playerHeightPx) {
        with(density) { 210.dp.toPx() }.coerceAtLeast(playerHeightPx * 0.65f)
    }

    val currentShowNative by rememberUpdatedState(showNativeVideo)
    val currentIsSeekable by rememberUpdatedState(isSeekable)
    val currentIsFullscreen by rememberUpdatedState(isFullscreen)
    val currentWidth by rememberUpdatedState(playerWidthPx)
    val currentHeight by rememberUpdatedState(playerHeightPx)
    val currentToggleControls by rememberUpdatedState(onToggleControls)
    val currentSeekBy by rememberUpdatedState(onSeekBy)
    val currentStartBrightness by rememberUpdatedState(onDragStartBrightness)
    val currentAdjustBrightness by rememberUpdatedState(onAdjustBrightness)
    val currentSyncVolumeStart by rememberUpdatedState(onSyncVolumeStart)
    val currentAdjustVolume by rememberUpdatedState(onAdjustVolume)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(edgeGuardPx, travelRangePx) {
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

                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.changes.size > 1) {
                            movedBeyondSlop = true
                            break
                        }
                        val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.first()
                        if (!change.pressed) {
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
                                }
                            }
                        } else if (activeDragMode != PlayerDragMode.NONE && delta.y != 0f) {
                            change.consume()
                            val normalizedDelta = PlayerGestureMath.computeVerticalDelta(
                                dragAmountY = delta.y,
                                travelRangePx = travelRangePx
                            )
                            if (activeDragMode == PlayerDragMode.BRIGHTNESS) {
                                currentAdjustBrightness(normalizedDelta)
                            } else if (activeDragMode == PlayerDragMode.VOLUME) {
                                currentAdjustVolume(normalizedDelta)
                            }
                        }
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
    if (isBackward && seekBurst != null) lastBackward = seekBurst
    if (isForward && seekBurst != null) lastForward = seekBurst

    AnimatedVisibility(
        visible = isBackward,
        enter = fadeIn(tween(120)),
        exit = fadeOut(tween(220)),
        modifier = Modifier
            .align(Alignment.CenterStart)
            .fillMaxHeight()
            .fillMaxWidth(0.38f)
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
            .fillMaxWidth(0.38f)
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
                PlayerDragMode.NONE -> Icons.Outlined.BrightnessHigh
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

    // WebVTT Caption Overlay cleanly clears the measured bottom seek bar & time row
    if (props.captionText.isNotBlank() && showNativeVideo) {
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
    if (showNativeVideo && props.isBuffering && !props.showControls) {
        CircularProgressIndicator(
            modifier = Modifier
                .align(Alignment.Center)
                .size(34.dp),
            strokeWidth = 3.dp,
            color = Color.White.copy(alpha = 0.9f)
        )
    }

    // Top Player Bar: Back + Title/Channel + CC + Quality (keeps title readable at all widths)
    AnimatedVisibility(
        visible = props.showControls,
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

    // Center Transport / Loading / Retry
    AnimatedVisibility(
        visible = props.showControls,
        enter = fadeIn(tween(150)),
        exit = fadeOut(tween(180)),
        modifier = Modifier.align(Alignment.Center)
    ) {
        if (!showNativeVideo) {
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
        } else {
            val centerButtonSize = if (isCompactHeight) 48.dp else 58.dp
            val centerIconSize = if (isCompactHeight) 28.dp else 34.dp
            val seekIconSize = if (isCompactHeight) 28.dp else 34.dp
            val centerSpacing = if (isCompactHeight) 18.dp else 28.dp

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(centerSpacing)
            ) {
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
                            imageVector = if (props.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (props.isPlaying) "Pause" else "Play",
                            tint = Color.White,
                            modifier = Modifier.size(centerIconSize)
                        )
                    }
                }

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

    // Bottom Seek Bar & Controls Row (Time/LIVE + Speed + Aspect + Fullscreen)
    AnimatedVisibility(
        visible = props.showControls && showNativeVideo,
        enter = fadeIn(tween(150)),
        exit = fadeOut(tween(180)),
        modifier = Modifier.align(Alignment.BottomCenter)
    ) {
        val isLive = state.details?.liveState == LiveState.LIVE || state.details?.livestream == true
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { bottomBarHeightPx = it.height }
                .then(controlsCutoutPadding)
                .padding(horizontal = 10.dp, vertical = if (isCompactHeight) 0.dp else 2.dp)
        ) {
            if (!isLive || props.durationMs > 0L) {
                val sliderMax = props.durationMs.takeIf { it > 0 }?.toFloat() ?: 1f
                Slider(
                    value = props.displayedPositionMs.coerceIn(0L, props.durationMs.coerceAtLeast(1L)).toFloat(),
                    onValueChange = { newVal -> props.onScrubChange(newVal.toLong()) },
                    onValueChangeFinished = props.onScrubFinish,
                    enabled = props.durationMs > 0L,
                    valueRange = 0f..sliderMax,
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.primary,
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                        inactiveTrackColor = Color.White.copy(alpha = 0.28f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("player_seek_slider")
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
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = if (props.durationMs > 0L) formatPlayerTime(props.durationMs) else "Streaming",
                            color = Color.White.copy(alpha = 0.85f),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                } else {
                    Text(
                        text = "${formatPlayerTime(props.displayedPositionMs)} / ${
                            if (props.durationMs > 0L) formatPlayerTime(props.durationMs) else state.details?.duration ?: "--:--"
                        }",
                        color = Color.White.copy(alpha = 0.85f),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    PlayerControlPill(
                        onClick = props.onOpenSpeed,
                        testTag = "player_speed_button"
                    ) {
                        Text(
                            text = if (state.playbackSpeed == 1.0f) "1×" else "${state.playbackSpeed}×",
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    PlayerControlPill(
                        onClick = props.onToggleAspectRatio,
                        testTag = "player_aspect_button"
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AspectRatio,
                            contentDescription = "Toggle aspect ratio",
                            tint = if (state.fillScreen) MaterialTheme.colorScheme.primary else Color.White,
                            modifier = Modifier.size(16.dp)
                        )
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
