package com.hamp.vid.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingMiniPlayerMathTest {

    @Test
    fun `width bounds scale safely across phone and tablet widths`() {
        val phoneMin = FloatingMiniPlayerMath.computeMinWidthPx(containerWidthPx = 1080f, density = 3f)
        val phoneMax = FloatingMiniPlayerMath.computeMaxWidthPx(containerWidthPx = 1080f, density = 3f, minWidthPx = phoneMin)
        val phoneDefault = FloatingMiniPlayerMath.computeDefaultWidthPx(containerWidthPx = 1080f, density = 3f)
        assertTrue(phoneMin in 400f..562f)
        assertTrue(phoneMax >= phoneDefault)
        assertTrue(phoneDefault >= phoneMin)
        assertTrue(phoneMax <= 1080f * 0.80f + 0.5f)
    }

    @Test
    fun `height clamps extreme portrait and ultrawide ratios`() {
        val default16x9 = FloatingMiniPlayerMath.computeHeightPx(widthPx = 320f, videoWidth = 0, videoHeight = 0)
        assertEquals(180f, default16x9, 1f)

        val portrait = FloatingMiniPlayerMath.computeHeightPx(widthPx = 320f, videoWidth = 1080, videoHeight = 1920)
        assertEquals(320f / FloatingMiniPlayerMath.MIN_ASPECT_RATIO, portrait, 2f)

        val ultrawide = FloatingMiniPlayerMath.computeHeightPx(widthPx = 380f, videoWidth = 3840, videoHeight = 1080)
        assertEquals(380f / FloatingMiniPlayerMath.MAX_ASPECT_RATIO, ultrawide, 2f)
    }

    @Test
    fun `clampPosition keeps floating window inside safe bounds`() {
        val (leftX, topY) = FloatingMiniPlayerMath.clampPosition(
            xPx = -200f, yPx = -50f, widthPx = 400f, heightPx = 225f,
            minX = 24f, maxX = 1056f, minY = 96f, maxY = 2100f
        )
        assertEquals(24f, leftX, 0.5f)
        assertEquals(96f, topY, 0.5f)

        val (rightX, bottomY) = FloatingMiniPlayerMath.clampPosition(
            xPx = 999f, yPx = 2500f, widthPx = 400f, heightPx = 225f,
            minX = 24f, maxX = 1056f, minY = 96f, maxY = 2100f
        )
        assertEquals(656f, rightX, 0.5f)
        assertEquals(1875f, bottomY, 0.5f)
    }

    @Test
    fun `double tap toggles cleanly between min and max width`() {
        val minW = 504f
        val maxW = 864f
        assertEquals(maxW, FloatingMiniPlayerMath.toggleDoubleTapWidth(minW, minW, maxW), 0.5f)
        assertEquals(minW, FloatingMiniPlayerMath.toggleDoubleTapWidth(maxW, minW, maxW), 0.5f)
        assertEquals(maxW, FloatingMiniPlayerMath.toggleDoubleTapWidth(600f, minW, maxW), 0.5f)
        assertEquals(minW, FloatingMiniPlayerMath.toggleDoubleTapWidth(760f, minW, maxW), 0.5f)
    }

    @Test
    fun `pinch resize clamps within min and max bounds`() {
        assertEquals(800f, FloatingMiniPlayerMath.resizeByPinch(600f, 1.5f, 400f, 800f), 0.5f)
        assertEquals(400f, FloatingMiniPlayerMath.resizeByPinch(500f, 0.5f, 400f, 800f), 0.5f)
        assertEquals(660f, FloatingMiniPlayerMath.resizeByPinch(600f, 1.1f, 400f, 800f), 0.5f)
    }

    @Test
    fun `edge tucking detects left right drag overshoot and flicks`() {
        assertEquals(
            MiniPlayerEdge.LEFT,
            FloatingMiniPlayerMath.resolveTuckEdge(xPx = -160f, widthPx = 500f, containerWidthPx = 1080f, velocityXPxPerSec = 0f)
        )
        assertEquals(
            MiniPlayerEdge.RIGHT,
            FloatingMiniPlayerMath.resolveTuckEdge(xPx = 740f, widthPx = 500f, containerWidthPx = 1080f, velocityXPxPerSec = 0f)
        )
        assertEquals(
            MiniPlayerEdge.LEFT,
            FloatingMiniPlayerMath.resolveTuckEdge(xPx = 80f, widthPx = 500f, containerWidthPx = 1080f, velocityXPxPerSec = -1600f)
        )
        assertEquals(
            MiniPlayerEdge.RIGHT,
            FloatingMiniPlayerMath.resolveTuckEdge(xPx = 500f, widthPx = 500f, containerWidthPx = 1080f, velocityXPxPerSec = 1600f)
        )
        assertEquals(
            MiniPlayerEdge.NONE,
            FloatingMiniPlayerMath.resolveTuckEdge(xPx = 300f, widthPx = 500f, containerWidthPx = 1080f, velocityXPxPerSec = 0f)
        )
    }

    @Test
    fun `tucked X leaves exact peek width visible on either side`() {
        assertEquals(-416f, FloatingMiniPlayerMath.computeTuckedX(MiniPlayerEdge.LEFT, 500f, 1080f, 84f), 0.5f)
        assertEquals(996f, FloatingMiniPlayerMath.computeTuckedX(MiniPlayerEdge.RIGHT, 500f, 1080f, 84f), 0.5f)
    }

    @Test
    fun `dismiss down triggers on pull past threshold or fast downward flick`() {
        assertTrue(
            FloatingMiniPlayerMath.shouldDismissDown(
                yPx = 2000f, heightPx = 280f, safeMaxY = 2060f, dismissThresholdPx = 200f, velocityYPxPerSec = 0f
            )
        )
        assertTrue(
            FloatingMiniPlayerMath.shouldDismissDown(
                yPx = 1860f, heightPx = 280f, safeMaxY = 2060f, dismissThresholdPx = 200f, velocityYPxPerSec = 1600f
            )
        )
        assertFalse(
            FloatingMiniPlayerMath.shouldDismissDown(
                yPx = 1790f, heightPx = 280f, safeMaxY = 2060f, dismissThresholdPx = 200f, velocityYPxPerSec = 200f
            )
        )
    }
}
