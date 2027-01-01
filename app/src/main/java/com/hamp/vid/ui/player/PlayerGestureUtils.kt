package com.hamp.vid.ui.player

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import com.hamp.vid.data.DefaultScreenOrientation
import com.hamp.vid.domain.StoryboardFrame
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class PlayerTapZone {
    LEFT,
    CENTER,
    RIGHT
}

enum class PlayerDragMode {
    NONE,
    BRIGHTNESS,
    VOLUME,
    SEEK_HORIZONTAL
}

enum class SeekBurstSide {
    BACKWARD,
    FORWARD
}

@Immutable
data class SeekBurstState(
    val side: SeekBurstSide,
    val cumulativeDeltaMs: Long,
    val targetPositionMs: Long,
    val lastUpdatedMs: Long,
    val token: Int
)

@Immutable
data class VerticalGaugeHud(
    val mode: PlayerDragMode,
    val fraction: Float,
    val displayPercent: Int,
    val label: String,
    val token: Int
)

@Immutable
data class HorizontalScrubHud(
    val originPositionMs: Long,
    val targetPositionMs: Long,
    val deltaMs: Long,
    val chapterTitle: String? = null,
    val storyboardFrame: StoryboardFrame? = null,
    val fineScrubScale: Float = 1f,
    val isCancelSeek: Boolean = false
)

@Immutable
data class ToastHud(
    val icon: ImageVector,
    val label: String,
    val token: Int
)

object PlayerGestureMath {
    const val DEFAULT_SEEK_STEP_MS = 10_000L
    const val DEFAULT_BURST_WINDOW_MS = 900L
    const val DOUBLE_TAP_WINDOW_MS = 230L
    const val HOLD_SPEED_DELAY_MS = 420L
    const val PINCH_ZOOM_FILL_RATIO = 1.18f
    const val PINCH_ZOOM_FIT_RATIO = 0.84f
    const val SEEK_CANCEL_PULL_DOWN_DP = 44f
    const val VERTICAL_NAV_SWIPE_DP = 56f
    const val MIN_BRIGHTNESS = 0.02f
    const val MAX_BRIGHTNESS = 1.0f

    fun resolveTapZone(x: Float, widthPx: Float): PlayerTapZone {
        if (widthPx <= 0f) return PlayerTapZone.CENTER
        val ratio = (x / widthPx).coerceIn(0f, 1f)
        return when {
            ratio < 0.28f -> PlayerTapZone.LEFT
            ratio > 0.72f -> PlayerTapZone.RIGHT
            else -> PlayerTapZone.CENTER
        }
    }

    fun resolveDragMode(
        startX: Float,
        startY: Float,
        widthPx: Float,
        heightPx: Float,
        edgeGuardPx: Float,
        enforceBottomGuard: Boolean = true
    ): PlayerDragMode {
        if (widthPx <= 0f || heightPx <= 0f) return PlayerDragMode.NONE
        val guard = edgeGuardPx.coerceAtLeast(0f)
        if (startX < guard || startX > widthPx - guard) return PlayerDragMode.NONE
        if (startY < guard) return PlayerDragMode.NONE
        if (enforceBottomGuard && startY > heightPx - guard) return PlayerDragMode.NONE
        val xRatio = startX / widthPx
        return when {
            xRatio < 0.25f -> PlayerDragMode.BRIGHTNESS
            xRatio > 0.75f -> PlayerDragMode.VOLUME
            else -> PlayerDragMode.NONE
        }
    }

    fun canStartHorizontalSeekDrag(
        startX: Float,
        startY: Float,
        widthPx: Float,
        heightPx: Float,
        edgeGuardPx: Float,
        bottomGuardPx: Float = 0f
    ): Boolean {
        if (widthPx <= 0f || heightPx <= 0f) return false
        val guard = edgeGuardPx.coerceAtLeast(0f)
        if (startX < guard || startX > widthPx - guard) return false
        if (startY < guard) return false
        val effectiveBottomGuard = maxOf(guard, bottomGuardPx.coerceAtLeast(0f))
        if (startY > heightPx - effectiveBottomGuard) return false
        return true
    }

    fun computeHorizontalSeekSpanMs(durationMs: Long): Long {
        if (durationMs <= 0L) return 0L
        if (durationMs <= 120_000L) return durationMs
        return minOf(durationMs, maxOf(120_000L, durationMs / 5L)).coerceAtMost(300_000L)
    }

    fun computeHorizontalSeekDeltaMsExact(
        dragAmountX: Float,
        containerWidthPx: Float,
        durationMs: Long
    ): Float {
        if (containerWidthPx <= 0f || durationMs <= 0L) return 0f
        val spanMs = computeHorizontalSeekSpanMs(durationMs)
        return (dragAmountX / containerWidthPx) * spanMs.toFloat()
    }

    fun computeHorizontalSeekDeltaMs(
        dragAmountX: Float,
        containerWidthPx: Float,
        durationMs: Long
    ): Long {
        return computeHorizontalSeekDeltaMsExact(dragAmountX, containerWidthPx, durationMs).roundToLong()
    }

    fun computeScrubPositionFromX(
        touchX: Float,
        trackStartX: Float,
        trackWidthPx: Float,
        durationMs: Long
    ): Long {
        if (trackWidthPx <= 0f || durationMs <= 0L) return 0L
        val fraction = ((touchX - trackStartX) / trackWidthPx).coerceIn(0f, 1f)
        return (fraction.toDouble() * durationMs.toDouble()).roundToLong().coerceIn(0L, durationMs)
    }

    fun computeFineScrubScale(verticalLiftDp: Float): Float {
        return when {
            verticalLiftDp >= 72f -> 0.25f
            verticalLiftDp >= 36f -> 0.50f
            else -> 1.0f
        }
    }

    fun computeScrubDeltaMsFloat(
        dragAmountX: Float,
        trackWidthPx: Float,
        durationMs: Long,
        precisionScale: Float
    ): Float {
        if (trackWidthPx <= 0f || durationMs <= 0L) return 0f
        return (dragAmountX / trackWidthPx) * durationMs.toFloat() * precisionScale.coerceIn(0.1f, 1.0f)
    }

    fun canStartCenterVerticalNav(
        startX: Float,
        startY: Float,
        widthPx: Float,
        heightPx: Float,
        edgeGuardPx: Float
    ): Boolean {
        if (widthPx <= 0f || heightPx <= 0f) return false
        val guard = edgeGuardPx.coerceAtLeast(0f)
        if (startY < guard || startY > heightPx - guard) return false
        val xRatio = startX / widthPx
        return xRatio in 0.25f..0.75f
    }

    fun resolvePinchZoomTarget(initialSpanPx: Float, currentSpanPx: Float): Boolean? {
        if (initialSpanPx <= 1f || currentSpanPx <= 1f) return null
        val ratio = currentSpanPx / initialSpanPx
        return when {
            ratio >= PINCH_ZOOM_FILL_RATIO -> true
            ratio <= PINCH_ZOOM_FIT_RATIO -> false
            else -> null
        }
    }

    fun shouldCancelSeek(
        currentPosMs: Long,
        originPosMs: Long,
        durationMs: Long,
        pullDownDp: Float,
        hasMovedAway: Boolean
    ): Boolean {
        if (pullDownDp >= SEEK_CANCEL_PULL_DOWN_DP) return true
        if (!hasMovedAway || durationMs <= 0L) return false
        val toleranceMs = maxOf(1_500L, (durationMs * 0.015f).toLong().coerceAtMost(3_000L))
        return abs(currentPosMs - originPosMs) <= toleranceMs
    }

    fun hasMovedAwayFromSeekOrigin(
        currentPosMs: Long,
        originPosMs: Long,
        durationMs: Long
    ): Boolean {
        if (durationMs <= 0L) return false
        val thresholdMs = maxOf(3_000L, (durationMs * 0.035f).toLong().coerceAtMost(8_000L))
        return abs(currentPosMs - originPosMs) >= thresholdMs
    }

    fun formatSignedDeltaLabel(deltaMs: Long): String {
        val absSecs = abs(deltaMs) / 1000L
        if (absSecs == 0L) return "0s"
        val sign = if (deltaMs < 0L) "-" else "+"
        val hrs = absSecs / 3600L
        val mins = (absSecs % 3600L) / 60L
        val secs = absSecs % 60L
        return when {
            hrs > 0L -> "$sign$hrs:${mins.toString().padStart(2, '0')}:${secs.toString().padStart(2, '0')}"
            mins > 0L -> "$sign$mins:${secs.toString().padStart(2, '0')}"
            else -> "$sign${secs}s"
        }
    }

    fun computeVerticalDelta(dragAmountY: Float, travelRangePx: Float): Float {
        if (travelRangePx <= 0f) return 0f
        return (-dragAmountY / travelRangePx).coerceIn(-0.5f, 0.5f)
    }

    fun normalizeSystemBrightness(rawBrightness0To255: Int): Float {
        if (rawBrightness0To255 < 0) return 0.5f
        return (rawBrightness0To255.toFloat() / 255f).coerceIn(0.05f, MAX_BRIGHTNESS)
    }

    fun applyBrightnessDelta(currentBrightness: Float, delta: Float): Float {
        return (currentBrightness + delta).coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS)
    }

    fun stepVolumeFraction(
        currentFraction: Float,
        delta: Float,
        maxSteps: Int
    ): Pair<Float, Int> {
        val clampedMax = maxSteps.coerceAtLeast(1)
        val nextFraction = (currentFraction + delta).coerceIn(0f, 1f)
        val targetStep = (nextFraction * clampedMax).roundToInt().coerceIn(0, clampedMax)
        return nextFraction to targetStep
    }

    fun syncedVolumePercent(step: Int, maxSteps: Int): Int {
        if (maxSteps <= 0) return 0
        val clamped = step.coerceIn(0, maxSteps)
        return ((clamped.toFloat() / maxSteps.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
    }

    fun accumulateSeekBurst(
        previous: SeekBurstState?,
        deltaMs: Long,
        livePlayerPosMs: Long,
        maxDurationMs: Long,
        nowMs: Long,
        burstWindowMs: Long = DEFAULT_BURST_WINDOW_MS
    ): SeekBurstState {
        val sameDirectionWithinWindow = previous != null &&
            (nowMs - previous.lastUpdatedMs) in 0L..burstWindowMs &&
            ((deltaMs < 0L && previous.cumulativeDeltaMs < 0L) ||
                (deltaMs > 0L && previous.cumulativeDeltaMs > 0L))

        val basePos = if (sameDirectionWithinWindow) {
            previous.targetPositionMs
        } else {
            livePlayerPosMs.coerceAtLeast(0L)
        }
        val cumulative = if (sameDirectionWithinWindow) {
            previous.cumulativeDeltaMs + deltaMs
        } else {
            deltaMs
        }
        val upperBound = if (maxDurationMs > 0L) maxDurationMs else Long.MAX_VALUE
        val target = (basePos + deltaMs).coerceIn(0L, upperBound)
        val side = if (deltaMs < 0L) SeekBurstSide.BACKWARD else SeekBurstSide.FORWARD
        val nextToken = (previous?.token ?: 0) + 1
        return SeekBurstState(
            side = side,
            cumulativeDeltaMs = cumulative,
            targetPositionMs = target,
            lastUpdatedMs = nowMs,
            token = nextToken
        )
    }

    fun formatSeekBurstLabel(deltaMs: Long): String {
        val secs = abs(deltaMs) / 1000L
        return if (deltaMs < 0L) "-${secs}s" else "+${secs}s"
    }

    fun isPortraitVideo(videoWidth: Int, videoHeight: Int): Boolean {
        return videoWidth > 0 && videoHeight > videoWidth
    }

    fun compactContainerAspectRatio(videoWidth: Int, videoHeight: Int): Float {
        return if (isPortraitVideo(videoWidth, videoHeight)) 3f / 4f else 16f / 9f
    }

    fun shouldLockPortraitForFullscreen(videoWidth: Int, videoHeight: Int): Boolean {
        return isPortraitVideo(videoWidth, videoHeight)
    }

    fun resolveFullscreenPortraitLock(
        overrideOrientation: DefaultScreenOrientation?,
        defaultOrientation: DefaultScreenOrientation,
        videoWidth: Int,
        videoHeight: Int,
        lastAutoLock: Boolean? = null
    ): Boolean {
        return when (overrideOrientation ?: defaultOrientation) {
            DefaultScreenOrientation.PORTRAIT -> true
            DefaultScreenOrientation.LANDSCAPE -> false
            DefaultScreenOrientation.AUTO -> {
                if (videoWidth > 0 && videoHeight > 0) {
                    shouldLockPortraitForFullscreen(videoWidth, videoHeight)
                } else {
                    lastAutoLock ?: false
                }
            }
        }
    }

    fun resolveVerticalSwipeUp(
        isFullscreen: Boolean,
        isFullscreenPortrait: Boolean,
        autoFullscreenEnabled: Boolean,
        canShowMoreVideos: Boolean,
        isPortraitVideo: Boolean = false
    ): PlayerVerticalSwipeAction = when {
        !isFullscreen && !autoFullscreenEnabled -> {
            if (isPortraitVideo) {
                PlayerVerticalSwipeAction.ENTER_PORTRAIT_FULLSCREEN
            } else {
                PlayerVerticalSwipeAction.ENTER_LANDSCAPE_FULLSCREEN
            }
        }
        isFullscreen && isFullscreenPortrait && !autoFullscreenEnabled -> PlayerVerticalSwipeAction.EXIT_FULLSCREEN
        isFullscreen && canShowMoreVideos -> PlayerVerticalSwipeAction.OPEN_MORE_VIDEOS
        else -> PlayerVerticalSwipeAction.NONE
    }

    fun resolveVerticalSwipeDown(
        isFullscreen: Boolean,
        isFullscreenPortrait: Boolean,
        isWideLandscape: Boolean,
        autoFullscreenEnabled: Boolean
    ): PlayerVerticalSwipeAction = when {
        !isFullscreen && !autoFullscreenEnabled && !isWideLandscape -> PlayerVerticalSwipeAction.ENTER_PORTRAIT_FULLSCREEN
        !isFullscreen && isWideLandscape -> PlayerVerticalSwipeAction.MINIMIZE_TO_MINIPLAYER
        isFullscreen && !isFullscreenPortrait && !autoFullscreenEnabled -> PlayerVerticalSwipeAction.EXIT_FULLSCREEN
        isFullscreen && autoFullscreenEnabled -> PlayerVerticalSwipeAction.MINIMIZE_TO_MINIPLAYER
        else -> PlayerVerticalSwipeAction.NONE
    }
}

enum class PlayerVerticalSwipeAction {
    NONE,
    ENTER_PORTRAIT_FULLSCREEN,
    ENTER_LANDSCAPE_FULLSCREEN,
    EXIT_FULLSCREEN,
    OPEN_MORE_VIDEOS,
    MINIMIZE_TO_MINIPLAYER
}

internal fun readSystemScreenBrightnessFraction(context: Context): Float {
    val raw = runCatching {
        Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, -1)
    }.getOrDefault(-1)
    return PlayerGestureMath.normalizeSystemBrightness(raw)
}
