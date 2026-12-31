package com.hamp.vid.ui.player

import com.hamp.vid.data.InMemoryPlaybackPreferences
import com.hamp.vid.data.PlaybackPreferences
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.domain.NetworkPlaybackProfile
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class Phase4PreferencesTest {

    private var previousIsRisky: Boolean = false

    @Before
    fun setUp() {
        previousIsRisky = MediaSelection.isRiskyVideoDecoder()
        MediaSelection.setRiskyVideoDecoderProvider { false }
    }

    @After
    fun tearDown() {
        val restore = previousIsRisky
        MediaSelection.setRiskyVideoDecoderProvider { restore }
    }

    private fun testUiState(): MutableStateFlow<PlayerUiState> = MutableStateFlow(
        PlayerUiState(
            videoId = "test-video",
            title = "Test",
            channel = "Channel",
            thumbnail = "",
            offlineOnly = false
        )
    )

    private fun meteredProfile(initialMaxVideoHeight: Int = 720): NetworkPlaybackProfile =
        NetworkPlaybackProfile(
            initialMaxVideoHeight = initialMaxVideoHeight,
            maxAudioBitrateBps = 135_000L,
            estimatedBitrateBps = 1_200_000L,
            isMetered = true,
            isConstrained = true,
            transportLabel = "cellular"
        )

    private fun unmeteredProfile(initialMaxVideoHeight: Int = 1080): NetworkPlaybackProfile =
        NetworkPlaybackProfile(
            initialMaxVideoHeight = initialMaxVideoHeight,
            maxAudioBitrateBps = 192_000L,
            estimatedBitrateBps = 3_000_000L,
            isMetered = false,
            isConstrained = false,
            transportLabel = "wifi"
        )

    @Test
    fun `sanitizeSeekIntervalSeconds accepts valid options and falls back to 10s`() {
        PlaybackPreferences.SEEK_INTERVAL_OPTIONS_SECONDS.forEach { option ->
            assertEquals(option, PlaybackPreferences.sanitizeSeekIntervalSeconds(option))
        }
        assertEquals(10, PlaybackPreferences.sanitizeSeekIntervalSeconds(0))
        assertEquals(10, PlaybackPreferences.sanitizeSeekIntervalSeconds(-5))
        assertEquals(10, PlaybackPreferences.sanitizeSeekIntervalSeconds(7))
        assertEquals(10, PlaybackPreferences.sanitizeSeekIntervalSeconds(120))
    }

    @Test
    fun `sanitizeControlsTimeoutSeconds accepts valid options and falls back to 3s`() {
        PlaybackPreferences.CONTROLS_TIMEOUT_OPTIONS_SECONDS.forEach { option ->
            assertEquals(option, PlaybackPreferences.sanitizeControlsTimeoutSeconds(option))
        }
        assertEquals(3, PlaybackPreferences.sanitizeControlsTimeoutSeconds(0))
        assertEquals(3, PlaybackPreferences.sanitizeControlsTimeoutSeconds(-1))
        assertEquals(3, PlaybackPreferences.sanitizeControlsTimeoutSeconds(15))
        assertEquals(3, PlaybackPreferences.sanitizeControlsTimeoutSeconds(60))
    }

    @Test
    fun `InMemoryPlaybackPreferences updates Phase 4 settings and formats labels`() {
        val prefs = InMemoryPlaybackPreferences()
        assertEquals(PlaybackPreferences.DEFAULT_SEEK_INTERVAL_SECONDS, prefs.seekIntervalSeconds.value)
        assertFalse(prefs.accessibilityPlayerEnabled.value)
        assertEquals(PlaybackPreferences.DEFAULT_CONTROLS_TIMEOUT_SECONDS, prefs.controlsTimeoutSeconds.value)
        assertFalse(prefs.dataSaverMode.value)

        prefs.setSeekIntervalSeconds(30)
        assertEquals(30, prefs.seekIntervalSeconds.value)
        assertEquals("30s", PlaybackPreferences.formatSecondsLabel(prefs.seekIntervalSeconds.value))

        prefs.setSeekIntervalSeconds(99)
        assertEquals(10, prefs.seekIntervalSeconds.value)

        prefs.setAccessibilityPlayerEnabled(true)
        assertTrue(prefs.accessibilityPlayerEnabled.value)

        prefs.setControlsTimeoutSeconds(10)
        assertEquals(10, prefs.controlsTimeoutSeconds.value)
        assertEquals("10s", PlaybackPreferences.formatSecondsLabel(prefs.controlsTimeoutSeconds.value))

        prefs.setControlsTimeoutSeconds(2)
        assertEquals(3, prefs.controlsTimeoutSeconds.value)

        prefs.setDataSaverMode(true)
        assertTrue(prefs.dataSaverMode.value)
    }

    @Test
    fun `initialAutoCeiling caps metered streaming to 480p only when data saver is enabled`() {
        val prefs = InMemoryPlaybackPreferences(initialDataSaverMode = true)
        val meteredController = PlayerTrackAndRecoveryController(
            initialNetworkProfile = meteredProfile(initialMaxVideoHeight = 720),
            playbackPreferences = prefs,
            clockMs = { 0L },
            uiState = testUiState(),
            activeLocalUriProvider = { null },
            isOfflineOnlyProvider = { false },
            latestPlaybackPosMsProvider = { 0L },
            onRetryDetails = { _, _, _ -> }
        )
        assertEquals(PlaybackPreferences.DATA_SAVER_MAX_HEIGHT, meteredController.initialAutoCeiling())

        // Lower explicit user ceiling still wins over 480p data-saver cap.
        prefs.setMaxAutoQualityHeight(360)
        assertEquals(360, meteredController.initialAutoCeiling())

        // Disabling data saver restores metered network cap.
        prefs.setMaxAutoQualityHeight(0)
        prefs.setDataSaverMode(false)
        assertEquals(720, meteredController.initialAutoCeiling())

        // Unmetered connections are never capped by data saver.
        prefs.setDataSaverMode(true)
        val wifiController = PlayerTrackAndRecoveryController(
            initialNetworkProfile = unmeteredProfile(initialMaxVideoHeight = 1080),
            playbackPreferences = prefs,
            clockMs = { 0L },
            uiState = testUiState(),
            activeLocalUriProvider = { null },
            isOfflineOnlyProvider = { false },
            latestPlaybackPosMsProvider = { 0L },
            onRetryDetails = { _, _, _ -> }
        )
        assertEquals(1080, wifiController.initialAutoCeiling())
    }
}
