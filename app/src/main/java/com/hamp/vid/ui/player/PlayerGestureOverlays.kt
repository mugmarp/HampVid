package com.hamp.vid.ui.player

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.outlined.BrightnessHigh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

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
