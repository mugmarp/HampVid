package com.hamp.vid.ui.player

import kotlin.math.roundToInt

enum class MiniPlayerEdge {
    NONE,
    LEFT,
    RIGHT
}

object FloatingMiniPlayerMath {
    const val MIN_WIDTH_DP = 168f
    const val DEFAULT_WIDTH_DP = 224f
    const val MAX_WIDTH_DP = 340f
    const val MIN_ASPECT_RATIO = 0.78f // Keep portrait shorts compact inside floating window
    const val MAX_ASPECT_RATIO = 1.90f
    const val DEFAULT_ASPECT_RATIO = 16f / 9f
    const val TUCK_PEEK_WIDTH_DP = 28f
    const val TUCK_OVERSHOOT_FRACTION = 0.28f
    const val DISMISS_DOWN_THRESHOLD_DP = 72f
    const val FLICK_VELOCITY_PX_PER_SEC = 1400f
    const val DOUBLE_TAP_WINDOW_MS = 240L

    fun computeMinWidthPx(containerWidthPx: Float, density: Float): Float {
        if (containerWidthPx <= 0f || density <= 0f) return 168f
        val ideal = MIN_WIDTH_DP * density
        val maxAllowed = (containerWidthPx * 0.52f).coerceAtLeast(1f)
        return ideal.coerceAtMost(maxAllowed)
    }

    fun computeMaxWidthPx(containerWidthPx: Float, density: Float, minWidthPx: Float): Float {
        if (containerWidthPx <= 0f || density <= 0f) return minWidthPx
        val ideal = MAX_WIDTH_DP * density
        val maxByScreen = (containerWidthPx * 0.80f).coerceAtLeast(minWidthPx)
        return minOf(ideal, maxByScreen).coerceAtLeast(minWidthPx)
    }

    fun computeDefaultWidthPx(containerWidthPx: Float, density: Float): Float {
        val minW = computeMinWidthPx(containerWidthPx, density)
        val maxW = computeMaxWidthPx(containerWidthPx, density, minW)
        return (DEFAULT_WIDTH_DP * density).coerceIn(minW, maxW)
    }

    fun computeHeightPx(widthPx: Float, videoWidth: Int, videoHeight: Int): Float {
        val safeW = widthPx.coerceAtLeast(1f)
        val rawRatio = if (videoWidth > 0 && videoHeight > 0) {
            videoWidth.toFloat() / videoHeight.toFloat()
        } else {
            DEFAULT_ASPECT_RATIO
        }
        val clampedRatio = rawRatio.coerceIn(MIN_ASPECT_RATIO, MAX_ASPECT_RATIO)
        return (safeW / clampedRatio).roundToInt().toFloat().coerceAtLeast(1f)
    }

    fun clampPosition(
        xPx: Float,
        yPx: Float,
        widthPx: Float,
        heightPx: Float,
        minX: Float,
        maxX: Float,
        minY: Float,
        maxY: Float
    ): Pair<Float, Float> {
        val safeMaxX = (maxX - widthPx).coerceAtLeast(minX)
        val safeMaxY = (maxY - heightPx).coerceAtLeast(minY)
        return xPx.coerceIn(minX, safeMaxX) to yPx.coerceIn(minY, safeMaxY)
    }

    fun resizeByPinch(
        currentWidthPx: Float,
        zoomRatio: Float,
        minWidthPx: Float,
        maxWidthPx: Float
    ): Float {
        if (zoomRatio <= 0f || zoomRatio.isNaN()) return currentWidthPx.coerceIn(minWidthPx, maxWidthPx)
        return (currentWidthPx * zoomRatio).coerceIn(minWidthPx, maxWidthPx)
    }

    fun toggleDoubleTapWidth(
        currentWidthPx: Float,
        minWidthPx: Float,
        maxWidthPx: Float
    ): Float {
        val midpoint = (minWidthPx + maxWidthPx) * 0.5f
        return if (currentWidthPx < midpoint) maxWidthPx else minWidthPx
    }

    fun resolveTuckEdge(
        xPx: Float,
        widthPx: Float,
        containerWidthPx: Float,
        velocityXPxPerSec: Float
    ): MiniPlayerEdge {
        if (containerWidthPx <= 0f || widthPx <= 0f) return MiniPlayerEdge.NONE
        val overshootPx = widthPx * TUCK_OVERSHOOT_FRACTION
        return when {
            xPx <= -overshootPx || (velocityXPxPerSec <= -FLICK_VELOCITY_PX_PER_SEC && xPx < containerWidthPx * 0.25f) ->
                MiniPlayerEdge.LEFT
            xPx + widthPx >= containerWidthPx + overshootPx || (velocityXPxPerSec >= FLICK_VELOCITY_PX_PER_SEC && xPx + widthPx > containerWidthPx * 0.75f) ->
                MiniPlayerEdge.RIGHT
            else -> MiniPlayerEdge.NONE
        }
    }

    fun computeTuckedX(
        edge: MiniPlayerEdge,
        widthPx: Float,
        containerWidthPx: Float,
        peekWidthPx: Float
    ): Float {
        return when (edge) {
            MiniPlayerEdge.LEFT -> -(widthPx - peekWidthPx)
            MiniPlayerEdge.RIGHT -> containerWidthPx - peekWidthPx
            MiniPlayerEdge.NONE -> 0f
        }
    }

    fun shouldDismissDown(
        yPx: Float,
        heightPx: Float,
        safeMaxY: Float,
        dismissThresholdPx: Float,
        velocityYPxPerSec: Float
    ): Boolean {
        val maxAllowedY = (safeMaxY - heightPx)
        val pulledPastBottomPx = yPx - maxAllowedY
        if (pulledPastBottomPx >= dismissThresholdPx) return true
        return pulledPastBottomPx >= dismissThresholdPx * 0.35f &&
            velocityYPxPerSec >= FLICK_VELOCITY_PX_PER_SEC
    }

    fun computeDismissAlpha(
        yPx: Float,
        heightPx: Float,
        safeMaxY: Float,
        dismissThresholdPx: Float
    ): Float {
        if (dismissThresholdPx <= 1f) return 1f
        val maxAllowedY = safeMaxY - heightPx
        val pulledPast = (yPx - maxAllowedY).coerceAtLeast(0f)
        val fraction = (pulledPast / (dismissThresholdPx * 1.4f)).coerceIn(0f, 1f)
        return (1f - fraction * 0.65f).coerceIn(0.35f, 1f)
    }
}
