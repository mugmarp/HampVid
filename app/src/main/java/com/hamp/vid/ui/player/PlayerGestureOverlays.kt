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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot

@Composable
internal fun PlayerGestureSurface(
    playerWidthPx: Float,
    playerHeightPx: Float,
    durationMs: Long,
    showNativeVideo: Boolean,
    isSeekable: Boolean,
    isFullscreen: Boolean,
    isLocked: Boolean = false,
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
    onAdjustVolume: (Float) -> Unit,
    onHoldSpeedStart: () -> Unit = {},
    onHoldSpeedEnd: () -> Unit = {},
    onPinchFillScreen: (Boolean) -> Unit = {},
    onVerticalSwipeUp: () -> Unit = {},
    onVerticalSwipeDown: () -> Unit = {},
    onVerticalNavDragProgress: (Float) -> Unit = {},
    onVerticalNavDragCancel: () -> Unit = {},
    onDoubleTapPlayPause: () -> Unit = {},
    seekStepMs: Long = PlayerGestureMath.DEFAULT_SEEK_STEP_MS
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val edgeGuardPx = remember(density) { with(density) { 20.dp.toPx() } }
    val bottomBarGuardPx = remember(density) { with(density) { 88.dp.toPx() } }
    val verticalNavSwipePx = remember(density) { with(density) { PlayerGestureMath.VERTICAL_NAV_SWIPE_DP.dp.toPx() } }
    val travelRangePx = remember(density, playerHeightPx) {
        with(density) { 210.dp.toPx() }.coerceAtLeast(playerHeightPx * 0.65f)
    }

    val currentShowNative by rememberUpdatedState(showNativeVideo)
    val currentIsSeekable by rememberUpdatedState(isSeekable)
    val currentDurationMs by rememberUpdatedState(durationMs)
    val currentIsFullscreen by rememberUpdatedState(isFullscreen)
    val currentIsLocked by rememberUpdatedState(isLocked)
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
    val currentHoldSpeedStart by rememberUpdatedState(onHoldSpeedStart)
    val currentHoldSpeedEnd by rememberUpdatedState(onHoldSpeedEnd)
    val currentPinchFillScreen by rememberUpdatedState(onPinchFillScreen)
    val currentSwipeUp by rememberUpdatedState(onVerticalSwipeUp)
    val currentSwipeDown by rememberUpdatedState(onVerticalSwipeDown)
    val currentVerticalNavDragProgress by rememberUpdatedState(onVerticalNavDragProgress)
    val currentVerticalNavDragCancel by rememberUpdatedState(onVerticalNavDragCancel)
    val currentDoubleTapPlayPause by rememberUpdatedState(onDoubleTapPlayPause)
    val currentSeekStepMs by rememberUpdatedState(seekStepMs.coerceAtLeast(1_000L))

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(edgeGuardPx, bottomBarGuardPx, verticalNavSwipePx, travelRangePx) {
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
                    var isCenterVerticalNav = false
                    var movedBeyondSlop = false
                    var completedCleanly = false
                    var holdSpeedActive = false
                    var pinchHandled = false
                    var initialPinchSpan = 0f
                    var holdSpeedJob: Job? = null

                    if (!currentIsLocked && currentShowNative) {
                        holdSpeedJob = scope.launch {
                            delay(PlayerGestureMath.HOLD_SPEED_DELAY_MS)
                            if (!dragDecided && !movedBeyondSlop && !currentIsLocked && currentShowNative) {
                                holdSpeedActive = true
                                pendingSingleTapJob?.cancel()
                                pendingSingleTapJob = null
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                currentHoldSpeedStart()
                            }
                        }
                    }

                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressedChanges = event.changes.filter { it.pressed }
                            if (event.changes.size > 1 || pressedChanges.size > 1) {
                                holdSpeedJob?.cancel()
                                holdSpeedJob = null
                                if (holdSpeedActive) {
                                    holdSpeedActive = false
                                    currentHoldSpeedEnd()
                                }
                                if (activeDragMode == PlayerDragMode.SEEK_HORIZONTAL) {
                                    currentHorizCancel()
                                    activeDragMode = PlayerDragMode.NONE
                                }
                                movedBeyondSlop = true
                                dragDecided = true
                                if (!currentIsLocked && currentShowNative && pressedChanges.size >= 2) {
                                    val p0 = pressedChanges[0].position
                                    val p1 = pressedChanges[1].position
                                    val span = hypot(p1.x - p0.x, p1.y - p0.y)
                                    if (initialPinchSpan <= 1f) {
                                        initialPinchSpan = span
                                    } else if (!pinchHandled) {
                                        val zoomTarget = PlayerGestureMath.resolvePinchZoomTarget(
                                            initialSpanPx = initialPinchSpan,
                                            currentSpanPx = span
                                        )
                                        if (zoomTarget != null) {
                                            pinchHandled = true
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            currentPinchFillScreen(zoomTarget)
                                        }
                                    }
                                    pressedChanges.forEach { it.consume() }
                                    continue
                                }
                                if (pressedChanges.isEmpty()) {
                                    break
                                }
                                continue
                            }

                            val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.first()
                            if (!change.pressed) {
                                completedCleanly = true
                                if (holdSpeedActive) {
                                    change.consume()
                                }
                                break
                            }
                            if (holdSpeedActive) {
                                change.consume()
                                continue
                            }
                            val delta = change.positionChange()
                            totalDx += delta.x
                            totalDy += delta.y

                            if (!dragDecided) {
                                val absDx = abs(totalDx)
                                val absDy = abs(totalDy)
                                if (absDx > touchSlop || absDy > touchSlop) {
                                    movedBeyondSlop = true
                                    holdSpeedJob?.cancel()
                                    holdSpeedJob = null
                                    dragDecided = true
                                    if (currentIsLocked) {
                                        continue
                                    }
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
                                        } else if (
                                            PlayerGestureMath.canStartCenterVerticalNav(
                                                startX = downX,
                                                startY = downY,
                                                widthPx = width,
                                                heightPx = height,
                                                edgeGuardPx = edgeGuardPx
                                            )
                                        ) {
                                            isCenterVerticalNav = true
                                            pendingSingleTapJob?.cancel()
                                            pendingSingleTapJob = null
                                            val adjustedDy = (totalDy - touchSlop).coerceAtLeast(0f)
                                            currentVerticalNavDragProgress(if (totalDy > 0f) adjustedDy else 0f)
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
                            } else if (isCenterVerticalNav) {
                                val adjustedDy = (totalDy - touchSlop).coerceAtLeast(0f)
                                currentVerticalNavDragProgress(if (totalDy > 0f) adjustedDy else 0f)
                                change.consume()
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
                        holdSpeedJob?.cancel()
                        holdSpeedJob = null
                        if (holdSpeedActive) {
                            holdSpeedActive = false
                            currentHoldSpeedEnd()
                        }
                        if (activeDragMode == PlayerDragMode.SEEK_HORIZONTAL) {
                            currentHorizCancel()
                        }
                        if (isCenterVerticalNav) {
                            currentVerticalNavDragCancel()
                        }
                        throw ce
                    } finally {
                        holdSpeedJob?.cancel()
                        holdSpeedJob = null
                    }

                    if (holdSpeedActive) {
                        holdSpeedActive = false
                        currentHoldSpeedEnd()
                        return@awaitEachGesture
                    }

                    if (isCenterVerticalNav) {
                        if (completedCleanly && abs(totalDy) >= verticalNavSwipePx && abs(totalDy) > abs(totalDx) * 1.2f) {
                            if (totalDy < 0f) {
                                currentVerticalNavDragCancel()
                                currentSwipeUp()
                            } else {
                                currentSwipeDown()
                            }
                        } else {
                            currentVerticalNavDragCancel()
                        }
                        return@awaitEachGesture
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
                        if (currentIsLocked) {
                            pendingSingleTapJob?.cancel()
                            pendingSingleTapJob = null
                            currentToggleControls()
                            return@awaitEachGesture
                        }
                        val now = SystemClock.uptimeMillis()
                        val zone = PlayerGestureMath.resolveTapZone(downX, width)
                        val canDoubleTapSeek = currentShowNative && currentIsSeekable &&
                            (zone == PlayerTapZone.LEFT || zone == PlayerTapZone.RIGHT)
                        val canDoubleTapCenterPlayPause = currentShowNative && zone == PlayerTapZone.CENTER

                        if (!canDoubleTapSeek && !canDoubleTapCenterPlayPause) {
                            pendingSingleTapJob?.cancel()
                            pendingSingleTapJob = null
                            lastTapZone = null
                            burstZone = null
                            burstActiveUntilMs = 0L
                            currentToggleControls()
                        } else if (canDoubleTapCenterPlayPause) {
                            burstZone = null
                            burstActiveUntilMs = 0L
                            if (lastTapZone == PlayerTapZone.CENTER && (now - lastTapAtMs) <= PlayerGestureMath.DOUBLE_TAP_WINDOW_MS) {
                                pendingSingleTapJob?.cancel()
                                pendingSingleTapJob = null
                                lastTapZone = null
                                lastTapAtMs = 0L
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                currentDoubleTapPlayPause()
                            } else {
                                pendingSingleTapJob?.cancel()
                                lastTapAtMs = now
                                lastTapZone = PlayerTapZone.CENTER
                                pendingSingleTapJob = scope.launch {
                                    delay(PlayerGestureMath.DOUBLE_TAP_WINDOW_MS)
                                    lastTapZone = null
                                    currentToggleControls()
                                }
                            }
                        } else if (now <= burstActiveUntilMs && burstZone == zone) {
                            pendingSingleTapJob?.cancel()
                            pendingSingleTapJob = null
                            burstActiveUntilMs = now + 750L
                            lastTapAtMs = now
                            lastTapZone = zone
                            currentSeekBy(
                                if (zone == PlayerTapZone.LEFT) {
                                    -currentSeekStepMs
                                } else {
                                    currentSeekStepMs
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
                                    -currentSeekStepMs
                                } else {
                                    currentSeekStepMs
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
internal fun BoxScope.PlayerHoldSpeedOverlay(
    visible: Boolean,
    speedLabel: String,
    topPadding: Dp
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(90)),
        exit = fadeOut(tween(150)),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .padding(top = topPadding)
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(Color.Black.copy(alpha = 0.84f))
                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.65f), RoundedCornerShape(20.dp))
                .padding(horizontal = 14.dp, vertical = 7.dp)
                .testTag("player_hold_speed_hud"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = speedLabel,
                color = Color.White,
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
            Icon(
                imageVector = Icons.Filled.FastForward,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp)
            )
        }
    }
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
        Alignment.CenterEnd
    } else {
        Alignment.CenterStart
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
            val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val hudPillWidth = remember(fontScale) {
                maxOf(38.dp, (26f * fontScale + 12f).dp)
            }
            val displayLabel = remember(hud.label, fontScale) {
                if (fontScale > 1.2f) hud.label.removeSuffix("%") else hud.label
            }
            Column(
                modifier = Modifier
                    .width(hudPillWidth)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black.copy(alpha = 0.78f))
                    .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = displayLabel,
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false
                )
                Box(
                    modifier = Modifier
                        .width(4.dp)
                        .height(barHeight)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color.White.copy(alpha = 0.25f)),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillMaxHeight(animatedFraction.coerceAtLeast(0.03f))
                            .clip(RoundedCornerShape(2.dp))
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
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
