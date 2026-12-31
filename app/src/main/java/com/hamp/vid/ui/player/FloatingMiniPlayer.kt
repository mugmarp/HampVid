package com.hamp.vid.ui.player

import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.TextureView
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toAndroidRectF
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.toRect
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.hamp.vid.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * YouTube-style free-floating, resizable, edge-tuckable in-app miniplayer that floats
 * over app feeds/screens with a live TextureView video surface and minimalist controls:
 * - auto-fading top-left Play/Pause/Replay
 * - top-right Close (X)
 * - thin bottom progress bar
 * - drag/flick anywhere, pinch or double-tap to resize, tuck to left/right edge,
 *   tap center to expand, drag/flick down off the bottom to dismiss.
 */
@OptIn(UnstableApi::class)
@Composable
fun FloatingMiniPlayer(
    title: String,
    thumbnailUrl: String,
    exoPlayer: ExoPlayer?,
    videoWidth: Int,
    videoHeight: Int,
    posterVisible: Boolean,
    isPlaying: Boolean,
    isEnded: Boolean,
    audioOnlyMode: Boolean,
    positionMs: Long,
    durationMs: Long,
    bottomInsetPadding: Dp,
    topInsetPadding: Dp,
    onExpand: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onClose: () -> Unit,
    onBoundsChanged: (Rect) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val currentOnExpand by rememberUpdatedState(onExpand)
    val currentOnClose by rememberUpdatedState(onClose)

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val containerWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val containerHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val densityVal = density.density

        val marginPx = with(density) { 12.dp.toPx() }
        val peekWidthPx = with(density) { FloatingMiniPlayerMath.TUCK_PEEK_WIDTH_DP.dp.toPx() }
        val dismissThresholdPx = with(density) { FloatingMiniPlayerMath.DISMISS_DOWN_THRESHOLD_DP.dp.toPx() }
        val safeMinX = marginPx
        val safeMaxX = (containerWidthPx - marginPx).coerceAtLeast(safeMinX + 1f)
        val safeMinY = with(density) { topInsetPadding.toPx() } + marginPx
        val safeMaxY = (containerHeightPx - with(density) { bottomInsetPadding.toPx() } - marginPx)
            .coerceAtLeast(safeMinY + 1f)

        val minWidthPx = FloatingMiniPlayerMath.computeMinWidthPx(containerWidthPx, densityVal)
        val maxWidthPx = FloatingMiniPlayerMath.computeMaxWidthPx(containerWidthPx, densityVal, minWidthPx)
        val defaultWidthPx = FloatingMiniPlayerMath.computeDefaultWidthPx(containerWidthPx, densityVal)

        var targetWidthPx by remember { mutableFloatStateOf(defaultWidthPx) }
        var initializedPosition by remember { mutableStateOf(false) }
        val initialHeightPx = FloatingMiniPlayerMath.computeHeightPx(defaultWidthPx, videoWidth, videoHeight)
        val (initialXPx, initialYPx) = remember(containerWidthPx, containerHeightPx, safeMaxY) {
            FloatingMiniPlayerMath.clampPosition(
                xPx = safeMaxX - defaultWidthPx,
                yPx = safeMaxY - initialHeightPx,
                widthPx = defaultWidthPx,
                heightPx = initialHeightPx,
                minX = safeMinX,
                maxX = safeMaxX,
                minY = safeMinY,
                maxY = safeMaxY
            )
        }
        var targetXPx by remember { mutableFloatStateOf(initialXPx) }
        var targetYPx by remember { mutableFloatStateOf(initialYPx) }
        var tuckedEdge by remember { mutableStateOf(MiniPlayerEdge.NONE) }
        var isDragging by remember { mutableStateOf(false) }
        var useSpringMotion by remember { mutableStateOf(false) }
        var isDismissing by remember { mutableStateOf(false) }
        var controlsVisible by remember { mutableStateOf(true) }
        var controlsToken by remember { mutableIntStateOf(0) }
        var singleTapCancelToken by remember { mutableIntStateOf(0) }

        val enterProgress = remember { Animatable(0f) }
        LaunchedEffect(Unit) {
            enterProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing)
            )
        }

        val clampedWidthPx = targetWidthPx.coerceIn(minWidthPx, maxWidthPx)
        val targetHeightPx = FloatingMiniPlayerMath.computeHeightPx(clampedWidthPx, videoWidth, videoHeight)

        // Position at bottom-right safe corner on first layout, and keep inside bounds on resize/rotation/tab switches
        LaunchedEffect(containerWidthPx, containerHeightPx, safeMaxY, targetHeightPx, tuckedEdge) {
            if (!initializedPosition) {
                targetWidthPx = defaultWidthPx
                val initH = FloatingMiniPlayerMath.computeHeightPx(defaultWidthPx, videoWidth, videoHeight)
                val (cx, cy) = FloatingMiniPlayerMath.clampPosition(
                    xPx = safeMaxX - defaultWidthPx,
                    yPx = safeMaxY - initH,
                    widthPx = defaultWidthPx,
                    heightPx = initH,
                    minX = safeMinX,
                    maxX = safeMaxX,
                    minY = safeMinY,
                    maxY = safeMaxY
                )
                targetXPx = cx
                targetYPx = cy
                initializedPosition = true
            } else if (!isDragging && !isDismissing) {
                // Keep inset/aspect re-clamps smooth & non-bouncy; reserve spring for user gestures.
                useSpringMotion = false
                val (cx, cy) = if (tuckedEdge != MiniPlayerEdge.NONE) {
                    val tx = FloatingMiniPlayerMath.computeTuckedX(
                        edge = tuckedEdge,
                        widthPx = clampedWidthPx,
                        containerWidthPx = containerWidthPx,
                        peekWidthPx = peekWidthPx
                    )
                    val clampedY = targetYPx.coerceIn(safeMinY, (safeMaxY - targetHeightPx).coerceAtLeast(safeMinY))
                    tx to clampedY
                } else {
                    FloatingMiniPlayerMath.clampPosition(
                        xPx = targetXPx,
                        yPx = targetYPx,
                        widthPx = clampedWidthPx,
                        heightPx = targetHeightPx,
                        minX = safeMinX,
                        maxX = safeMaxX,
                        minY = safeMinY,
                        maxY = safeMaxY
                    )
                }
                targetXPx = cx
                targetYPx = cy
            }
        }

        // Auto-hide top-left play/pause overlay after 3.2s while actively playing
        LaunchedEffect(controlsVisible, isPlaying, isEnded, controlsToken, isDragging, tuckedEdge) {
            if (controlsVisible && isPlaying && !isEnded && !isDragging && tuckedEdge == MiniPlayerEdge.NONE) {
                delay(3200L)
                controlsVisible = false
            }
        }

        val animatedWidthPx by animateFloatAsState(
            targetValue = clampedWidthPx,
            animationSpec = when {
                !initializedPosition || isDragging -> snap()
                useSpringMotion -> spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMedium
                )
                else -> tween(durationMillis = 160, easing = FastOutSlowInEasing)
            },
            label = "floating_mini_width"
        )
        val animatedHeightPx = FloatingMiniPlayerMath.computeHeightPx(animatedWidthPx, videoWidth, videoHeight)

        val animatedXPx by animateFloatAsState(
            targetValue = targetXPx,
            animationSpec = when {
                !initializedPosition || isDragging -> snap()
                isDismissing -> tween(durationMillis = 160, easing = FastOutSlowInEasing)
                useSpringMotion -> spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
                else -> tween(durationMillis = 160, easing = FastOutSlowInEasing)
            },
            label = "floating_mini_x"
        )
        val animatedYPx by animateFloatAsState(
            targetValue = targetYPx,
            animationSpec = when {
                !initializedPosition || isDragging -> snap()
                isDismissing -> tween(durationMillis = 160, easing = FastOutSlowInEasing)
                useSpringMotion -> spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
                else -> tween(durationMillis = 160, easing = FastOutSlowInEasing)
            },
            label = "floating_mini_y"
        )

        val dismissAlpha = if (isDismissing) {
            0.2f
        } else if (isDragging && tuckedEdge == MiniPlayerEdge.NONE) {
            FloatingMiniPlayerMath.computeDismissAlpha(
                yPx = targetYPx,
                heightPx = targetHeightPx,
                safeMaxY = safeMaxY,
                dismissThresholdPx = dismissThresholdPx
            )
        } else {
            1f
        }

        val currentWidthState by rememberUpdatedState(clampedWidthPx)
        val currentHeightState by rememberUpdatedState(targetHeightPx)
        val currentMinWidthState by rememberUpdatedState(minWidthPx)
        val currentMaxWidthState by rememberUpdatedState(maxWidthPx)
        val currentSafeMinX by rememberUpdatedState(safeMinX)
        val currentSafeMaxX by rememberUpdatedState(safeMaxX)
        val currentSafeMinY by rememberUpdatedState(safeMinY)
        val currentSafeMaxY by rememberUpdatedState(safeMaxY)
        val currentContainerW by rememberUpdatedState(containerWidthPx)
        val currentContainerH by rememberUpdatedState(containerHeightPx)
        val currentVideoW by rememberUpdatedState(videoWidth)
        val currentVideoH by rememberUpdatedState(videoHeight)
        val currentPeekW by rememberUpdatedState(peekWidthPx)
        val currentDismissThreshold by rememberUpdatedState(dismissThresholdPx)
        val currentSingleTapCancelToken by rememberUpdatedState(singleTapCancelToken)

        val windowWidthDp = with(density) { animatedWidthPx.toDp() }
        val windowHeightDp = with(density) { animatedHeightPx.toDp() }
        val shape = RoundedCornerShape(14.dp)

        val enterSlidePx = with(density) { 18.dp.toPx() }
        val progress = enterProgress.value

        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        x = animatedXPx.roundToInt(),
                        y = animatedYPx.roundToInt()
                    )
                }
                .width(windowWidthDp)
                .height(windowHeightDp)
                .graphicsLayer {
                    val scale = 0.90f + 0.10f * progress
                    scaleX = scale
                    scaleY = scale
                    translationY = (1f - progress) * enterSlidePx
                    alpha = progress * dismissAlpha
                }
                .shadow(elevation = 10.dp, shape = shape, clip = false)
                .clip(shape)
                .background(Color.Black)
                .border(
                    width = 1.dp,
                    color = Color.White.copy(alpha = 0.16f),
                    shape = shape
                )
                .onGloballyPositioned { coords ->
                    if (tuckedEdge == MiniPlayerEdge.NONE && !isDismissing) {
                        val bounds = coords.boundsInWindow().toAndroidRectF().toRect()
                        if (bounds.width() > 0 && bounds.height() > 0) {
                            onBoundsChanged(bounds)
                        }
                    }
                }
                .testTag("floating_mini_player")
        ) {
            // 1) Live TextureView video surface (respects rounded corners & floating Z-order)
            var textureFrameReady by remember(exoPlayer) { mutableStateOf(false) }
            val latestExoPlayer by rememberUpdatedState(exoPlayer)
            if (exoPlayer != null) {
                AndroidView(
                    factory = { ctx ->
                        val view = LayoutInflater.from(ctx).inflate(
                            R.layout.hampvid_texture_player_view,
                            FrameLayout(ctx),
                            false
                        ) as PlayerView
                        view.apply {
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                            val tv = videoSurfaceView as? TextureView
                            if (tv != null) {
                                val existingListener = tv.surfaceTextureListener
                                tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                    override fun onSurfaceTextureAvailable(
                                        surface: SurfaceTexture,
                                        width: Int,
                                        height: Int
                                    ) {
                                        existingListener?.onSurfaceTextureAvailable(surface, width, height)
                                    }

                                    override fun onSurfaceTextureSizeChanged(
                                        surface: SurfaceTexture,
                                        width: Int,
                                        height: Int
                                    ) {
                                        existingListener?.onSurfaceTextureSizeChanged(surface, width, height)
                                    }

                                    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                                        textureFrameReady = false
                                        return existingListener?.onSurfaceTextureDestroyed(surface) ?: true
                                    }

                                    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
                                        existingListener?.onSurfaceTextureUpdated(surface)
                                        if (!textureFrameReady) {
                                            textureFrameReady = true
                                        }
                                    }
                                }
                            }
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            // Defer attaching by one UI frame so PlayerScreen's PlayerView.onRelease
                            // finishes releasing the surface first during route pop.
                            val pendingAttach = object : Runnable {
                                override fun run() {
                                    if (tag === this) {
                                        tag = null
                                    }
                                    if (isAttachedToWindow && player !== latestExoPlayer) {
                                        player = latestExoPlayer
                                    }
                                }
                            }
                            tag = pendingAttach
                            post(pendingAttach)
                        }
                    },
                    update = { view ->
                        if (view.player !== exoPlayer && view.tag !is Runnable) {
                            textureFrameReady = false
                            view.player = exoPlayer
                        }
                        view.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        view.keepScreenOn = isPlaying && !audioOnlyMode && tuckedEdge == MiniPlayerEdge.NONE
                    },
                    onRelease = { view ->
                        (view.tag as? Runnable)?.let { view.removeCallbacks(it) }
                        view.tag = null
                        view.keepScreenOn = false
                        view.player = null
                        textureFrameReady = false
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }

            // Poster / Audio-only / First-frame handoff thumbnail (eliminates black flash while TextureView warms up)
            val showPosterFallback = (exoPlayer == null || posterVisible || audioOnlyMode || !textureFrameReady) &&
                thumbnailUrl.isNotBlank()
            AnimatedVisibility(
                visible = showPosterFallback,
                enter = fadeIn(tween(0)),
                exit = fadeOut(tween(120)),
                modifier = Modifier.fillMaxSize()
            ) {
                AsyncImage(
                    model = thumbnailUrl,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }

            if (audioOnlyMode) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.56f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Headphones,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            // Subtle top gradient scrim when controls are visible
            AnimatedVisibility(
                visible = (controlsVisible || !isPlaying || isEnded) && tuckedEdge == MiniPlayerEdge.NONE,
                enter = fadeIn(tween(150)),
                exit = fadeOut(tween(250)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .align(Alignment.TopCenter)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Black.copy(alpha = 0.68f), Color.Transparent)
                            )
                        )
                )
            }

            // 2) Unified drag / pinch / tap / double-tap gesture layer (underneath top corner buttons)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        var pendingSingleTapJob: Job? = null
                        var lastTapAtMs = 0L

                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val touchSlop = viewConfiguration.touchSlop
                            val velocityTracker = VelocityTracker()
                            velocityTracker.addPosition(down.uptimeMillis, down.position)

                            var totalDx = 0f
                            var totalDy = 0f
                            var movedBeyondSlop = false
                            var pinchMode = false
                            var lastPinchSpan = 0f
                            var completedCleanly = false

                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val pressed = event.changes.filter { it.pressed }

                                    if (pressed.size >= 2) {
                                        pendingSingleTapJob?.cancel()
                                        pendingSingleTapJob = null
                                        movedBeyondSlop = true
                                        pinchMode = true
                                        isDragging = true
                                        val p0 = pressed[0].position
                                        val p1 = pressed[1].position
                                        val span = hypot(p1.x - p0.x, p1.y - p0.y)
                                        if (lastPinchSpan > 1f && span > 1f) {
                                            val prevW = currentWidthState
                                            val prevH = FloatingMiniPlayerMath.computeHeightPx(prevW, currentVideoW, currentVideoH)
                                            val nextW = FloatingMiniPlayerMath.resizeByPinch(
                                                currentWidthPx = prevW,
                                                zoomRatio = span / lastPinchSpan,
                                                minWidthPx = currentMinWidthState,
                                                maxWidthPx = currentMaxWidthState
                                            )
                                            val nextH = FloatingMiniPlayerMath.computeHeightPx(nextW, currentVideoW, currentVideoH)
                                            targetWidthPx = nextW
                                            targetXPx -= (nextW - prevW) * 0.5f
                                            targetYPx -= (nextH - prevH) * 0.5f
                                        }
                                        lastPinchSpan = span
                                        pressed.forEach { it.consume() }
                                        continue
                                    }

                                    val change = event.changes.firstOrNull { it.id == down.id }
                                        ?: event.changes.firstOrNull()
                                        ?: break
                                    if (!change.pressed) {
                                        completedCleanly = true
                                        break
                                    }

                                    if (pinchMode) {
                                        lastPinchSpan = 0f
                                        change.consume()
                                        continue
                                    }

                                    val delta = change.positionChange()
                                    totalDx += delta.x
                                    totalDy += delta.y
                                    velocityTracker.addPosition(change.uptimeMillis, change.position)

                                    if (!movedBeyondSlop && hypot(totalDx, totalDy) > touchSlop) {
                                        movedBeyondSlop = true
                                        pendingSingleTapJob?.cancel()
                                        pendingSingleTapJob = null
                                        isDragging = true
                                        controlsVisible = true
                                        controlsToken++
                                    }

                                    if (movedBeyondSlop) {
                                        targetXPx += delta.x
                                        targetYPx += delta.y
                                        change.consume()
                                    }
                                }
                            } finally {
                                isDragging = false
                            }

                            if (!completedCleanly) return@awaitEachGesture

                            if (pinchMode) {
                                val nextW = currentWidthState.coerceIn(currentMinWidthState, currentMaxWidthState)
                                val nextH = FloatingMiniPlayerMath.computeHeightPx(nextW, currentVideoW, currentVideoH)
                                val (cx, cy) = FloatingMiniPlayerMath.clampPosition(
                                    xPx = targetXPx,
                                    yPx = targetYPx,
                                    widthPx = nextW,
                                    heightPx = nextH,
                                    minX = currentSafeMinX,
                                    maxX = currentSafeMaxX,
                                    minY = currentSafeMinY,
                                    maxY = currentSafeMaxY
                                )
                                targetXPx = cx
                                targetYPx = cy
                                tuckedEdge = MiniPlayerEdge.NONE
                                controlsVisible = true
                                controlsToken++
                                return@awaitEachGesture
                            }

                            if (!movedBeyondSlop) {
                                val now = SystemClock.uptimeMillis()
                                if (tuckedEdge != MiniPlayerEdge.NONE) {
                                    // Un-tuck smoothly back into view
                                    useSpringMotion = true
                                    val wasLeft = tuckedEdge == MiniPlayerEdge.LEFT
                                    tuckedEdge = MiniPlayerEdge.NONE
                                    targetXPx = if (wasLeft) {
                                        currentSafeMinX
                                    } else {
                                        (currentSafeMaxX - currentWidthState).coerceAtLeast(currentSafeMinX)
                                    }
                                    controlsVisible = true
                                    controlsToken++
                                    return@awaitEachGesture
                                }

                                if (now - lastTapAtMs <= FloatingMiniPlayerMath.DOUBLE_TAP_WINDOW_MS) {
                                    pendingSingleTapJob?.cancel()
                                    pendingSingleTapJob = null
                                    lastTapAtMs = 0L
                                    useSpringMotion = true
                                    val nextW = FloatingMiniPlayerMath.toggleDoubleTapWidth(
                                        currentWidthPx = currentWidthState,
                                        minWidthPx = currentMinWidthState,
                                        maxWidthPx = currentMaxWidthState
                                    )
                                    val prevH = FloatingMiniPlayerMath.computeHeightPx(currentWidthState, currentVideoW, currentVideoH)
                                    val nextH = FloatingMiniPlayerMath.computeHeightPx(nextW, currentVideoW, currentVideoH)
                                    val centerDiffX = (nextW - currentWidthState) * 0.5f
                                    val centerDiffY = (nextH - prevH) * 0.5f
                                    targetWidthPx = nextW
                                    val (cx, cy) = FloatingMiniPlayerMath.clampPosition(
                                        xPx = targetXPx - centerDiffX,
                                        yPx = targetYPx - centerDiffY,
                                        widthPx = nextW,
                                        heightPx = nextH,
                                        minX = currentSafeMinX,
                                        maxX = currentSafeMaxX,
                                        minY = currentSafeMinY,
                                        maxY = currentSafeMaxY
                                    )
                                    targetXPx = cx
                                    targetYPx = cy
                                    controlsVisible = true
                                    controlsToken++
                                } else {
                                    lastTapAtMs = now
                                    val expectedCancelToken = currentSingleTapCancelToken
                                    pendingSingleTapJob?.cancel()
                                    pendingSingleTapJob = scope.launch {
                                        delay(FloatingMiniPlayerMath.DOUBLE_TAP_WINDOW_MS)
                                        lastTapAtMs = 0L
                                        if (currentSingleTapCancelToken == expectedCancelToken && !isDismissing) {
                                            currentOnExpand()
                                        }
                                    }
                                }
                                return@awaitEachGesture
                            }

                            val velocity = velocityTracker.calculateVelocity()
                            val curW = currentWidthState
                            val curH = currentHeightState

                            // 1) Dismiss if dragged/flicked straight down off the bottom
                            if (tuckedEdge == MiniPlayerEdge.NONE &&
                                FloatingMiniPlayerMath.shouldDismissDown(
                                    yPx = targetYPx,
                                    heightPx = curH,
                                    safeMaxY = currentSafeMaxY,
                                    dismissThresholdPx = currentDismissThreshold,
                                    velocityYPxPerSec = velocity.y
                                )
                            ) {
                                isDismissing = true
                                targetYPx = currentContainerH + curH * 0.4f
                                scope.launch {
                                    delay(160L)
                                    currentOnClose()
                                }
                                return@awaitEachGesture
                            }

                            // 2) Edge tucking (left/right side docking)
                            useSpringMotion = true
                            val edge = FloatingMiniPlayerMath.resolveTuckEdge(
                                xPx = targetXPx,
                                widthPx = curW,
                                containerWidthPx = currentContainerW,
                                velocityXPxPerSec = velocity.x
                            )
                            if (edge != MiniPlayerEdge.NONE) {
                                tuckedEdge = edge
                                targetXPx = FloatingMiniPlayerMath.computeTuckedX(
                                    edge = edge,
                                    widthPx = curW,
                                    containerWidthPx = currentContainerW,
                                    peekWidthPx = currentPeekW
                                )
                                targetYPx = targetYPx.coerceIn(
                                    currentSafeMinY,
                                    (currentSafeMaxY - curH).coerceAtLeast(currentSafeMinY)
                                )
                                return@awaitEachGesture
                            }

                            // 3) Otherwise snap cleanly inside safe screen bounds
                            tuckedEdge = MiniPlayerEdge.NONE
                            val (cx, cy) = FloatingMiniPlayerMath.clampPosition(
                                xPx = targetXPx,
                                yPx = targetYPx,
                                widthPx = curW,
                                heightPx = curH,
                                minX = currentSafeMinX,
                                maxX = currentSafeMaxX,
                                minY = currentSafeMinY,
                                maxY = currentSafeMaxY
                            )
                            targetXPx = cx
                            targetYPx = cy
                            controlsVisible = true
                            controlsToken++
                        }
                    }
            )

            // 3) Minimalist overlay buttons (top-left Play/Pause/Replay, top-right X)
            if (tuckedEdge == MiniPlayerEdge.NONE) {
                val showPlayPause = controlsVisible || !isPlaying || isEnded
                AnimatedVisibility(
                    visible = showPlayPause,
                    enter = fadeIn(tween(140)),
                    exit = fadeOut(tween(240)),
                    modifier = Modifier.align(Alignment.TopStart)
                ) {
                    IconButton(
                        onClick = {
                            singleTapCancelToken++
                            controlsToken++
                            controlsVisible = true
                            onTogglePlayPause()
                        },
                        modifier = Modifier.testTag("floating_mini_player_play_pause")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.58f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = when {
                                    isEnded -> Icons.Filled.Replay
                                    isPlaying -> Icons.Filled.Pause
                                    else -> Icons.Filled.PlayArrow
                                },
                                contentDescription = stringResource(
                                    when {
                                        isEnded -> R.string.cd_mini_player_play
                                        isPlaying -> R.string.cd_mini_player_pause
                                        else -> R.string.cd_mini_player_play
                                    }
                                ),
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                // Top-right Close (X) stays gently reachable so dismissing is always 1 tap away
                val closeAlpha by animateFloatAsState(
                    targetValue = if (showPlayPause) 1f else 0.58f,
                    animationSpec = tween(220),
                    label = "floating_mini_close_alpha"
                )
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .alpha(closeAlpha)
                        .testTag("floating_mini_player_close")
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.58f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.cd_mini_player_close),
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                // 4) Thin YouTube-style progress bar along the bottom edge
                val safeDur = durationMs.coerceAtLeast(1L)
                val playedFraction = if (durationMs > 0L) {
                    (positionMs.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(Color.White.copy(alpha = 0.24f))
                ) {
                    if (playedFraction > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(playedFraction)
                                .fillMaxHeight()
                                .background(MaterialTheme.colorScheme.primary)
                        )
                    }
                }
            } else {
                // Edge-tucked pull handle / chevron tab (visual indicator + accessibility action; parent pointerInput handles both tap & drag inward)
                val isLeft = tuckedEdge == MiniPlayerEdge.LEFT
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(FloatingMiniPlayerMath.TUCK_PEEK_WIDTH_DP.dp)
                        .align(if (isLeft) Alignment.CenterEnd else Alignment.CenterStart)
                        .semantics {
                            role = Role.Button
                            contentDescription = "Restore miniplayer"
                            onClick(label = "Restore miniplayer") {
                                useSpringMotion = true
                                tuckedEdge = MiniPlayerEdge.NONE
                                targetXPx = if (isLeft) {
                                    safeMinX
                                } else {
                                    (safeMaxX - clampedWidthPx).coerceAtLeast(safeMinX)
                                }
                                controlsVisible = true
                                controlsToken++
                                true
                            }
                        }
                        .testTag("floating_mini_player_untuck_tab")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isLeft) Icons.Filled.ChevronRight else Icons.Filled.ChevronLeft,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}
