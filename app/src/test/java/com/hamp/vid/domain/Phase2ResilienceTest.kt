package com.hamp.vid.domain

import com.hamp.vid.data.InMemoryPlaybackPreferences
import com.hamp.vid.data.PlaybackPreferences
import com.hamp.vid.data.cache.MediaPlaybackCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase2ResilienceTest {

    private val now = 1_700_000_000L

    @Test
    fun `NetworkPolicy flags offline and captive portal distinctly`() {
        val offline = NetworkPolicy.resolveProfile(
            hasInternet = false,
            isCaptivePortal = false,
            isUnmeteredCapability = false,
            isActiveNetworkMetered = true,
            isCellular = false,
            isEthernet = false,
            isWifi = false,
            isVpn = false,
            downstreamKbps = 0,
            preferSafeAvc = false
        )
        assertTrue(offline.isOffline)
        assertFalse(offline.isCaptivePortal)
        assertTrue(offline.isConstrained)
        assertEquals(360, offline.initialMaxVideoHeight)

        val captive = NetworkPolicy.resolveProfile(
            hasInternet = true,
            isCaptivePortal = true,
            isUnmeteredCapability = true,
            isActiveNetworkMetered = false,
            isCellular = false,
            isEthernet = false,
            isWifi = true,
            isVpn = false,
            downstreamKbps = 50_000,
            preferSafeAvc = false
        )
        assertFalse(captive.isOffline)
        assertTrue(captive.isCaptivePortal)
        assertEquals(360, captive.initialMaxVideoHeight)
    }

    @Test
    fun `NetworkPolicy defaults unknown or moderate unmetered Wi-Fi conservatively to 720p`() {
        val unknownWifi = NetworkPolicy.resolveProfile(
            hasInternet = true,
            isCaptivePortal = false,
            isUnmeteredCapability = true,
            isActiveNetworkMetered = false,
            isCellular = false,
            isEthernet = false,
            isWifi = true,
            isVpn = false,
            downstreamKbps = 0,
            preferSafeAvc = false
        )
        assertEquals(720, unknownWifi.initialMaxVideoHeight)
        assertEquals(1_200_000L, unknownWifi.estimatedBitrateBps)
        assertFalse(unknownWifi.isOffline)

        val moderateWifi = NetworkPolicy.resolveProfile(
            hasInternet = true,
            isCaptivePortal = false,
            isUnmeteredCapability = true,
            isActiveNetworkMetered = false,
            isCellular = false,
            isEthernet = false,
            isWifi = true,
            isVpn = false,
            downstreamKbps = 3_000,
            preferSafeAvc = false
        )
        assertEquals(720, moderateWifi.initialMaxVideoHeight)
        assertEquals(1_500_000L, moderateWifi.estimatedBitrateBps)

        val fastWifi = NetworkPolicy.resolveProfile(
            hasInternet = true,
            isCaptivePortal = false,
            isUnmeteredCapability = true,
            isActiveNetworkMetered = false,
            isCellular = false,
            isEthernet = false,
            isWifi = true,
            isVpn = false,
            downstreamKbps = 12_000,
            preferSafeAvc = false
        )
        assertEquals(1080, fastWifi.initialMaxVideoHeight)
        assertEquals(3_000_000L, fastWifi.estimatedBitrateBps)
    }

    @Test
    fun `buildQualityOptions strictly filters unsupported DASH tracks without falling back to all reps`() {
        val v1080 = PlaybackSource(
            uri = "https://cdn.example.com/v1080.mp4",
            contentType = ContentType.ADAPTIVE_VIDEO,
            qualityLabel = "1080p",
            container = MediaContainer.MP4,
            mimeType = "video/mp4",
            codecs = listOf("avc1.640028"),
            height = 1080,
            width = 1920,
            fps = 30,
            bitrate = 2_800_000L,
            formatId = "137",
            initRange = "0-740",
            indexRange = "741-1200",
            approxDurationMs = 180_000L,
            expiresAt = now + 600_000L
        )
        val v720 = v1080.copy(
            uri = "https://cdn.example.com/v720.mp4",
            qualityLabel = "720p",
            height = 720,
            width = 1280,
            bitrate = 1_400_000L,
            formatId = "136"
        )
        val audio = PlaybackSource(
            uri = "https://cdn.example.com/a128.m4a",
            contentType = ContentType.AUDIO,
            qualityLabel = "Audio",
            container = MediaContainer.MP4,
            mimeType = "audio/mp4",
            codecs = listOf("mp4a.40.2"),
            bitrate = 128_000L,
            formatId = "140",
            initRange = "0-630",
            indexRange = "631-900",
            approxDurationMs = 180_000L,
            expiresAt = now + 600_000L
        )
        val raw = listOf(v1080, v720, audio)
        val candidates = MediaSelection.selectPlaybackCandidates(
            sources = raw,
            now = now,
            durationSeconds = 180
        )
        val dash = candidates.first()
        val options = MediaSelection.buildQualityOptions(
            candidates = candidates,
            rawSources = raw,
            activeSource = dash,
            activeTrackHeight = 360,
            availableTrackHeights = listOf(360)
        )
        // Only Auto should remain; unsupported 1080p/720p must NOT leak back into the menu
        assertEquals(1, options.size)
        assertTrue(options.first().isAuto)
    }

    @Test
    fun `MediaPlaybackCache parses clen from cache keys and merges normalized spans`() {
        assertEquals(
            12_345_678L,
            MediaPlaybackCache.parseClenFromKey("yt:abc123:itag=136:lmt=99:clen=12345678")
        )
        assertEquals(
            555L,
            MediaPlaybackCache.parseClenFromKey("yt:abc123:itag=248:lmt=99:clen=555:xtags=foo")
        )
        assertNull(MediaPlaybackCache.parseClenFromKey("yt:abc123:itag=136:lmt=99"))

        val merged = MediaPlaybackCache.mergeNormalizedRanges(
            listOf(
                0.50f to 0.70f,
                0.10f to 0.25f,
                0.251f to 0.35f, // within epsilon -> merges with 0.10..0.25
                0.95f to 1.25f, // clamped to 1.0f
                Float.NaN to 0.5f,
                0.40f to 0.4005f // too tiny -> filtered
            )
        )
        assertEquals(3, merged.size)
        assertEquals(0.10f, merged[0].first, 0.0001f)
        assertEquals(0.35f, merged[0].second, 0.0001f)
        assertEquals(0.50f, merged[1].first, 0.0001f)
        assertEquals(0.70f, merged[1].second, 0.0001f)
        assertEquals(0.95f, merged[2].first, 0.0001f)
        assertEquals(1.00f, merged[2].second, 0.0001f)
    }

    @Test
    fun `PlaybackPreferences sanitizes maxAutoQualityHeight and formats labels`() {
        val prefs = InMemoryPlaybackPreferences()
        assertEquals(0, prefs.maxAutoQualityHeight.value)
        prefs.setMaxAutoQualityHeight(720)
        assertEquals(720, prefs.maxAutoQualityHeight.value)
        assertEquals("720p max", PlaybackPreferences.maxAutoHeightLabel(720))

        prefs.setMaxAutoQualityHeight(999)
        assertEquals(0, prefs.maxAutoQualityHeight.value)
        assertEquals("Auto (up to 1080p)", PlaybackPreferences.maxAutoHeightLabel(0))
    }
}
