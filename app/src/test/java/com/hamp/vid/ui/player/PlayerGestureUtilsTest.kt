package com.hamp.vid.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerGestureUtilsTest {

    @Test
    fun `resolveTapZone splits outer double-tap thirds and center zone cleanly`() {
        assertEquals(PlayerTapZone.LEFT, PlayerGestureMath.resolveTapZone(100f, 1000f))
        assertEquals(PlayerTapZone.CENTER, PlayerGestureMath.resolveTapZone(350f, 1000f))
        assertEquals(PlayerTapZone.CENTER, PlayerGestureMath.resolveTapZone(500f, 1000f))
        assertEquals(PlayerTapZone.CENTER, PlayerGestureMath.resolveTapZone(650f, 1000f))
        assertEquals(PlayerTapZone.RIGHT, PlayerGestureMath.resolveTapZone(850f, 1000f))
    }

    @Test
    fun `resolveDragMode ignores screen edge bezel guards and center deadzone`() {
        val width = 1000f
        val height = 500f
        val guard = 40f

        assertEquals(PlayerDragMode.NONE, PlayerGestureMath.resolveDragMode(15f, 250f, width, height, guard))
        assertEquals(PlayerDragMode.NONE, PlayerGestureMath.resolveDragMode(985f, 250f, width, height, guard))
        assertEquals(PlayerDragMode.NONE, PlayerGestureMath.resolveDragMode(200f, 15f, width, height, guard))
        assertEquals(PlayerDragMode.NONE, PlayerGestureMath.resolveDragMode(200f, 485f, width, height, guard, enforceBottomGuard = true))
        assertEquals(PlayerDragMode.BRIGHTNESS, PlayerGestureMath.resolveDragMode(200f, 485f, width, height, guard, enforceBottomGuard = false))
        assertEquals(PlayerDragMode.VOLUME, PlayerGestureMath.resolveDragMode(800f, 485f, width, height, guard, enforceBottomGuard = false))
        assertEquals(PlayerDragMode.NONE, PlayerGestureMath.resolveDragMode(500f, 250f, width, height, guard))
        assertEquals(PlayerDragMode.NONE, PlayerGestureMath.resolveDragMode(280f, 250f, width, height, guard))
        assertEquals(PlayerDragMode.NONE, PlayerGestureMath.resolveDragMode(720f, 250f, width, height, guard))

        assertEquals(PlayerDragMode.BRIGHTNESS, PlayerGestureMath.resolveDragMode(200f, 250f, width, height, guard))
        assertEquals(PlayerDragMode.VOLUME, PlayerGestureMath.resolveDragMode(800f, 250f, width, height, guard))
    }

    @Test
    fun `brightness normalization and delta clamping stay within safe bounds`() {
        assertEquals(0.5f, PlayerGestureMath.normalizeSystemBrightness(-1), 0.001f)
        assertEquals(0.05f, PlayerGestureMath.normalizeSystemBrightness(0), 0.001f)
        assertEquals(1.0f, PlayerGestureMath.normalizeSystemBrightness(255), 0.001f)

        val dimmed = PlayerGestureMath.applyBrightnessDelta(0.10f, -0.5f)
        assertEquals(PlayerGestureMath.MIN_BRIGHTNESS, dimmed, 0.001f)

        val maxed = PlayerGestureMath.applyBrightnessDelta(0.90f, 0.4f)
        assertEquals(PlayerGestureMath.MAX_BRIGHTNESS, maxed, 0.001f)
    }

    @Test
    fun `volume stepping keeps accumulator smooth and percent synced with OS integer steps`() {
        var frac = 0f
        var step = 0
        // Small gradual upward deltas across 15 steps should smoothly reach step 1, then step 2
        repeat(6) {
            val res = PlayerGestureMath.stepVolumeFraction(frac, 0.02f, maxSteps = 15)
            frac = res.first
            step = res.second
        }
        assertEquals(0.12f, frac, 0.001f)
        assertEquals(2, step)
        assertEquals(13, PlayerGestureMath.syncedVolumePercent(step, 15))
        assertEquals(0, PlayerGestureMath.syncedVolumePercent(0, 15))
        assertEquals(100, PlayerGestureMath.syncedVolumePercent(15, 15))
    }

    @Test
    fun `accumulateSeekBurst stacks rapid same-direction seeks without stale player position`() {
        val first = PlayerGestureMath.accumulateSeekBurst(
            previous = null,
            deltaMs = 10_000L,
            livePlayerPosMs = 30_000L,
            maxDurationMs = 120_000L,
            nowMs = 1_000L
        )
        assertEquals(SeekBurstSide.FORWARD, first.side)
        assertEquals(10_000L, first.cumulativeDeltaMs)
        assertEquals(40_000L, first.targetPositionMs)
        assertEquals("+10s", PlayerGestureMath.formatSeekBurstLabel(first.cumulativeDeltaMs))

        // Rapid 2nd tap while ExoPlayer might still report ~30_000ms
        val second = PlayerGestureMath.accumulateSeekBurst(
            previous = first,
            deltaMs = 10_000L,
            livePlayerPosMs = 30_200L,
            maxDurationMs = 120_000L,
            nowMs = 1_350L
        )
        assertEquals(20_000L, second.cumulativeDeltaMs)
        assertEquals(50_000L, second.targetPositionMs)
        assertEquals("+20s", PlayerGestureMath.formatSeekBurstLabel(second.cumulativeDeltaMs))

        // Reversing direction resets burst from current player position
        val reversed = PlayerGestureMath.accumulateSeekBurst(
            previous = second,
            deltaMs = -10_000L,
            livePlayerPosMs = 50_000L,
            maxDurationMs = 120_000L,
            nowMs = 1_600L
        )
        assertEquals(SeekBurstSide.BACKWARD, reversed.side)
        assertEquals(-10_000L, reversed.cumulativeDeltaMs)
        assertEquals(40_000L, reversed.targetPositionMs)
        assertEquals("-10s", PlayerGestureMath.formatSeekBurstLabel(reversed.cumulativeDeltaMs))
    }

    @Test
    fun `portrait vs landscape video helpers lock fullscreen orientation properly`() {
        assertTrue(PlayerGestureMath.isPortraitVideo(1080, 1920))
        assertTrue(PlayerGestureMath.shouldLockPortraitForFullscreen(1080, 1920))
        assertEquals(0.75f, PlayerGestureMath.compactContainerAspectRatio(1080, 1920), 0.001f)

        assertFalse(PlayerGestureMath.isPortraitVideo(1920, 1080))
        assertFalse(PlayerGestureMath.shouldLockPortraitForFullscreen(1920, 1080))
        assertEquals(16f / 9f, PlayerGestureMath.compactContainerAspectRatio(1920, 1080), 0.001f)
    }

    @Test
    fun `horizontal seek drag guards, delta scaling, and seekbar X mapping work accurately`() {
        assertFalse(PlayerGestureMath.canStartHorizontalSeekDrag(10f, 250f, 1000f, 500f, 30f, 80f))
        assertFalse(PlayerGestureMath.canStartHorizontalSeekDrag(500f, 450f, 1000f, 500f, 30f, 80f))
        assertTrue(PlayerGestureMath.canStartHorizontalSeekDrag(500f, 250f, 1000f, 500f, 30f, 80f))

        // Short 60s video -> full width covers 60s (half width = +30s)
        assertEquals(30_000L, PlayerGestureMath.computeHorizontalSeekDeltaMs(500f, 1000f, 60_000L))
        // Long 2h video -> capped span at 300s (half width = +150s)
        assertEquals(150_000L, PlayerGestureMath.computeHorizontalSeekDeltaMs(500f, 1000f, 7_200_000L))

        assertEquals(0L, PlayerGestureMath.computeScrubPositionFromX(0f, 20f, 960f, 100_000L))
        assertEquals(50_000L, PlayerGestureMath.computeScrubPositionFromX(500f, 20f, 960f, 100_000L))
        assertEquals(100_000L, PlayerGestureMath.computeScrubPositionFromX(1000f, 20f, 960f, 100_000L))

        assertEquals("+45s", PlayerGestureMath.formatSignedDeltaLabel(45_000L))
        assertEquals("-1:15", PlayerGestureMath.formatSignedDeltaLabel(-75_000L))
        assertEquals("0s", PlayerGestureMath.formatSignedDeltaLabel(400L))
    }

    @Test
    fun `fine scrub vertical lift scales precision smoothly`() {
        assertEquals(1.0f, PlayerGestureMath.computeFineScrubScale(0f), 0.001f)
        assertEquals(1.0f, PlayerGestureMath.computeFineScrubScale(35f), 0.001f)
        assertEquals(0.50f, PlayerGestureMath.computeFineScrubScale(36f), 0.001f)
        assertEquals(0.50f, PlayerGestureMath.computeFineScrubScale(71f), 0.001f)
        assertEquals(0.25f, PlayerGestureMath.computeFineScrubScale(72f), 0.001f)

        val fullDelta = PlayerGestureMath.computeScrubDeltaMsFloat(100f, 1000f, 120_000L, 1.0f)
        val halfDelta = PlayerGestureMath.computeScrubDeltaMsFloat(100f, 1000f, 120_000L, 0.50f)
        val quarterDelta = PlayerGestureMath.computeScrubDeltaMsFloat(100f, 1000f, 120_000L, 0.25f)

        assertEquals(12_000f, fullDelta, 0.01f)
        assertEquals(6_000f, halfDelta, 0.01f)
        assertEquals(3_000f, quarterDelta, 0.01f)
    }

    @Test
    fun `pinch zoom and center vertical nav helpers respect thresholds and edge guards`() {
        assertEquals(null, PlayerGestureMath.resolvePinchZoomTarget(200f, 210f))
        assertEquals(true, PlayerGestureMath.resolvePinchZoomTarget(200f, 240f))
        assertEquals(false, PlayerGestureMath.resolvePinchZoomTarget(200f, 160f))
        assertEquals(null, PlayerGestureMath.resolvePinchZoomTarget(0f, 200f))

        assertTrue(PlayerGestureMath.canStartCenterVerticalNav(500f, 250f, 1000f, 500f, 30f))
        assertTrue(PlayerGestureMath.canStartCenterVerticalNav(280f, 250f, 1000f, 500f, 30f))
        assertTrue(PlayerGestureMath.canStartCenterVerticalNav(720f, 250f, 1000f, 500f, 30f))
        assertFalse(PlayerGestureMath.canStartCenterVerticalNav(150f, 250f, 1000f, 500f, 30f))
        assertFalse(PlayerGestureMath.canStartCenterVerticalNav(850f, 250f, 1000f, 500f, 30f))
        assertFalse(PlayerGestureMath.canStartCenterVerticalNav(500f, 15f, 1000f, 500f, 30f))
        assertFalse(PlayerGestureMath.canStartCenterVerticalNav(500f, 485f, 1000f, 500f, 30f))
    }

    @Test
    fun `cancel seek triggers on pull down or returning near origin after moving away`() {
        assertFalse(PlayerGestureMath.hasMovedAwayFromSeekOrigin(31_000L, 30_000L, 120_000L))
        assertTrue(PlayerGestureMath.hasMovedAwayFromSeekOrigin(45_000L, 30_000L, 120_000L))

        // Before moving away, staying near origin should NOT cancel
        assertFalse(
            PlayerGestureMath.shouldCancelSeek(
                currentPosMs = 30_500L,
                originPosMs = 30_000L,
                durationMs = 120_000L,
                pullDownDp = 0f,
                hasMovedAway = false
            )
        )
        // After moving away, returning near origin triggers cancel
        assertTrue(
            PlayerGestureMath.shouldCancelSeek(
                currentPosMs = 30_800L,
                originPosMs = 30_000L,
                durationMs = 120_000L,
                pullDownDp = 0f,
                hasMovedAway = true
            )
        )
        // Explicit pull-down cancels even when far from origin
        assertTrue(
            PlayerGestureMath.shouldCancelSeek(
                currentPosMs = 90_000L,
                originPosMs = 30_000L,
                durationMs = 120_000L,
                pullDownDp = 48f,
                hasMovedAway = true
            )
        )
    }

    @Test
    fun `hold speed preference sanitizes within 1x to 3x and formats cleanly`() {
        val prefs = com.hamp.vid.data.InMemoryPlaybackPreferences()
        assertEquals(2.0f, prefs.holdSpeed.value, 0.001f)
        assertEquals("2×", com.hamp.vid.data.PlaybackPreferences.formatHoldSpeedLabel(2.0f))
        assertEquals("1.5×", com.hamp.vid.data.PlaybackPreferences.formatHoldSpeedLabel(1.5f))
        assertEquals("2.75×", com.hamp.vid.data.PlaybackPreferences.formatHoldSpeedLabel(2.75f))

        prefs.setHoldSpeed(0.5f)
        assertEquals(1.0f, prefs.holdSpeed.value, 0.001f)
        prefs.setHoldSpeed(4.5f)
        assertEquals(3.0f, prefs.holdSpeed.value, 0.001f)
        prefs.setHoldSpeed(Float.NaN)
        assertEquals(2.0f, prefs.holdSpeed.value, 0.001f)
        prefs.setHoldSpeed(1.52f)
        assertEquals(1.5f, prefs.holdSpeed.value, 0.001f)
    }

    @Test
    fun `resolveFullscreenPortraitLock respects override, auto video dimensions, and fallback`() {
        // Explicit PORTRAIT overrides LANDSCAPE default and landscape video
        assertTrue(
            PlayerGestureMath.resolveFullscreenPortraitLock(
                overrideOrientation = com.hamp.vid.data.DefaultScreenOrientation.PORTRAIT,
                defaultOrientation = com.hamp.vid.data.DefaultScreenOrientation.LANDSCAPE,
                videoWidth = 1920,
                videoHeight = 1080,
                lastAutoLock = false
            )
        )
        // Explicit LANDSCAPE overrides PORTRAIT default and portrait video
        assertFalse(
            PlayerGestureMath.resolveFullscreenPortraitLock(
                overrideOrientation = com.hamp.vid.data.DefaultScreenOrientation.LANDSCAPE,
                defaultOrientation = com.hamp.vid.data.DefaultScreenOrientation.PORTRAIT,
                videoWidth = 1080,
                videoHeight = 1920,
                lastAutoLock = true
            )
        )
        // AUTO matches video dimensions when known
        assertTrue(
            PlayerGestureMath.resolveFullscreenPortraitLock(
                overrideOrientation = com.hamp.vid.data.DefaultScreenOrientation.AUTO,
                defaultOrientation = com.hamp.vid.data.DefaultScreenOrientation.LANDSCAPE,
                videoWidth = 1080,
                videoHeight = 1920,
                lastAutoLock = false
            )
        )
        assertFalse(
            PlayerGestureMath.resolveFullscreenPortraitLock(
                overrideOrientation = com.hamp.vid.data.DefaultScreenOrientation.AUTO,
                defaultOrientation = com.hamp.vid.data.DefaultScreenOrientation.PORTRAIT,
                videoWidth = 1920,
                videoHeight = 1080,
                lastAutoLock = true
            )
        )
        // AUTO preserves lastAutoLock when dimensions are unknown (0x0)
        assertTrue(
            PlayerGestureMath.resolveFullscreenPortraitLock(
                overrideOrientation = com.hamp.vid.data.DefaultScreenOrientation.AUTO,
                defaultOrientation = com.hamp.vid.data.DefaultScreenOrientation.LANDSCAPE,
                videoWidth = 0,
                videoHeight = 0,
                lastAutoLock = true
            )
        )
        assertFalse(
            PlayerGestureMath.resolveFullscreenPortraitLock(
                overrideOrientation = com.hamp.vid.data.DefaultScreenOrientation.AUTO,
                defaultOrientation = com.hamp.vid.data.DefaultScreenOrientation.LANDSCAPE,
                videoWidth = 0,
                videoHeight = 0,
                lastAutoLock = false
            )
        )
        // Null override delegates to global defaultOrientation
        assertTrue(
            PlayerGestureMath.resolveFullscreenPortraitLock(
                overrideOrientation = null,
                defaultOrientation = com.hamp.vid.data.DefaultScreenOrientation.PORTRAIT,
                videoWidth = 1920,
                videoHeight = 1080,
                lastAutoLock = false
            )
        )
        assertFalse(
            PlayerGestureMath.resolveFullscreenPortraitLock(
                overrideOrientation = null,
                defaultOrientation = com.hamp.vid.data.DefaultScreenOrientation.LANDSCAPE,
                videoWidth = 1080,
                videoHeight = 1920,
                lastAutoLock = true
            )
        )
    }

    @Test
    fun `resolveVerticalSwipeUp matches YouTube inline landscape and portrait fullscreen exit`() {
        assertEquals(
            PlayerVerticalSwipeAction.ENTER_LANDSCAPE_FULLSCREEN,
            PlayerGestureMath.resolveVerticalSwipeUp(
                isFullscreen = false,
                isFullscreenPortrait = false,
                autoFullscreenEnabled = false,
                canShowMoreVideos = true
            )
        )
        assertEquals(
            PlayerVerticalSwipeAction.ENTER_PORTRAIT_FULLSCREEN,
            PlayerGestureMath.resolveVerticalSwipeUp(
                isFullscreen = false,
                isFullscreenPortrait = false,
                autoFullscreenEnabled = false,
                canShowMoreVideos = true,
                isPortraitVideo = true
            )
        )
        assertEquals(
            PlayerVerticalSwipeAction.EXIT_FULLSCREEN,
            PlayerGestureMath.resolveVerticalSwipeUp(
                isFullscreen = true,
                isFullscreenPortrait = true,
                autoFullscreenEnabled = false,
                canShowMoreVideos = true
            )
        )
        assertEquals(
            PlayerVerticalSwipeAction.OPEN_MORE_VIDEOS,
            PlayerGestureMath.resolveVerticalSwipeUp(
                isFullscreen = true,
                isFullscreenPortrait = false,
                autoFullscreenEnabled = false,
                canShowMoreVideos = true
            )
        )
        assertEquals(
            PlayerVerticalSwipeAction.OPEN_MORE_VIDEOS,
            PlayerGestureMath.resolveVerticalSwipeUp(
                isFullscreen = true,
                isFullscreenPortrait = true,
                autoFullscreenEnabled = true,
                canShowMoreVideos = true
            )
        )
        assertEquals(
            PlayerVerticalSwipeAction.NONE,
            PlayerGestureMath.resolveVerticalSwipeUp(
                isFullscreen = false,
                isFullscreenPortrait = false,
                autoFullscreenEnabled = true,
                canShowMoreVideos = false
            )
        )
    }

    @Test
    fun `resolveVerticalSwipeDown enters portrait fullscreen inline and exits landscape fullscreen`() {
        assertEquals(
            PlayerVerticalSwipeAction.ENTER_PORTRAIT_FULLSCREEN,
            PlayerGestureMath.resolveVerticalSwipeDown(
                isFullscreen = false,
                isFullscreenPortrait = false,
                isWideLandscape = false,
                autoFullscreenEnabled = false
            )
        )
        assertEquals(
            PlayerVerticalSwipeAction.MINIMIZE_TO_MINIPLAYER,
            PlayerGestureMath.resolveVerticalSwipeDown(
                isFullscreen = false,
                isFullscreenPortrait = false,
                isWideLandscape = true,
                autoFullscreenEnabled = false
            )
        )
        assertEquals(
            PlayerVerticalSwipeAction.EXIT_FULLSCREEN,
            PlayerGestureMath.resolveVerticalSwipeDown(
                isFullscreen = true,
                isFullscreenPortrait = false,
                isWideLandscape = false,
                autoFullscreenEnabled = false
            )
        )
        assertEquals(
            PlayerVerticalSwipeAction.NONE,
            PlayerGestureMath.resolveVerticalSwipeDown(
                isFullscreen = true,
                isFullscreenPortrait = true,
                isWideLandscape = false,
                autoFullscreenEnabled = false
            )
        )
        assertEquals(
            PlayerVerticalSwipeAction.MINIMIZE_TO_MINIPLAYER,
            PlayerGestureMath.resolveVerticalSwipeDown(
                isFullscreen = true,
                isFullscreenPortrait = true,
                isWideLandscape = false,
                autoFullscreenEnabled = true
            )
        )
    }
}
