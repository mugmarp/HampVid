package com.hamp.vid.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSelectionTest {

    private val now = 1_700_000_000_000L

    private fun src(
        uri: String,
        type: ContentType,
        container: MediaContainer = MediaContainer.MP4,
        mime: String = container.mimeType,
        codecs: List<String> = emptyList(),
        height: Int? = null,
        bitrate: Long? = null,
        expiresAt: Long? = now + 600_000L,
        formatId: String = "f1"
    ) = PlaybackSource(
        uri = uri,
        contentType = type,
        qualityLabel = height?.let { "${it}p" } ?: type.name,
        formatId = formatId,
        mimeType = mime,
        codecs = codecs,
        container = container,
        expiresAt = expiresAt,
        bitrate = bitrate,
        height = height
    )

    @Test
    fun `selectDownloadSource prefers paired adaptive avc1 1080p MP4 plus m4a over progressive 360p`() {
        val progressive360 = src(
            uri = "https://cdn.example.com/prog360.mp4",
            type = ContentType.PROGRESSIVE,
            height = 360,
            bitrate = 500_000L,
            formatId = "18"
        )
        val adaptive1080Avc = src(
            uri = "https://cdn.example.com/vid1080.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            codecs = listOf("avc1.640028"),
            height = 1080,
            bitrate = 3_200_000L,
            formatId = "137"
        )
        val adaptive2160Av1 = src(
            uri = "https://cdn.example.com/vid2160.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            codecs = listOf("av01.0.12M.08"),
            height = 2160,
            bitrate = 8_000_000L,
            formatId = "401"
        )
        val audioMp4a = src(
            uri = "https://cdn.example.com/audio128.m4a",
            type = ContentType.AUDIO,
            mime = "audio/mp4",
            codecs = listOf("mp4a.40.2"),
            bitrate = 128_000L,
            formatId = "140"
        )

        val selection = MediaSelection.selectDownloadSource(
            sources = listOf(progressive360, adaptive2160Av1, adaptive1080Avc, audioMp4a),
            format = DownloadFormat.MP4,
            now = now
        )

        assertNotNull(selection)
        assertTrue(selection!!.requiresMux)
        assertEquals("mp4", selection.extension)
        assertEquals("video/mp4", selection.mimeType)
        assertEquals("137", selection.source.formatId)
        assertEquals("140", selection.audioSource?.formatId)
    }

    @Test
    fun `selectDownloadSource falls back to progressive MP4 when adaptive has no audio track`() {
        val progressive360 = src(
            uri = "https://cdn.example.com/prog360.mp4",
            type = ContentType.PROGRESSIVE,
            height = 360,
            bitrate = 500_000L,
            formatId = "18"
        )
        val adaptive720 = src(
            uri = "https://cdn.example.com/vid720.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            codecs = listOf("avc1.4d401f"),
            height = 720,
            bitrate = 1_500_000L,
            formatId = "136"
        )
        val webmAudioOnly = src(
            uri = "https://cdn.example.com/audio.webm",
            type = ContentType.AUDIO,
            container = MediaContainer.WEBM,
            mime = "audio/webm",
            codecs = listOf("opus"),
            bitrate = 160_000L,
            formatId = "251"
        )

        val selection = MediaSelection.selectDownloadSource(
            sources = listOf(progressive360, adaptive720, webmAudioOnly),
            format = DownloadFormat.MP4,
            now = now
        )

        assertNotNull(selection)
        assertFalse(selection!!.requiresMux)
        assertNull(selection.audioSource)
        assertEquals("18", selection.source.formatId)
    }

    @Test
    fun `selectDownloadSource keeps progressive MP4 when resolution matches or beats adaptive`() {
        val progressive720 = src(
            uri = "https://cdn.example.com/prog720.mp4",
            type = ContentType.PROGRESSIVE,
            height = 720,
            bitrate = 1_800_000L,
            formatId = "22"
        )
        val adaptive720 = src(
            uri = "https://cdn.example.com/vid720.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            codecs = listOf("avc1.4d401f"),
            height = 720,
            bitrate = 1_500_000L,
            formatId = "136"
        )
        val audioMp4a = src(
            uri = "https://cdn.example.com/audio128.m4a",
            type = ContentType.AUDIO,
            mime = "audio/mp4",
            codecs = listOf("mp4a.40.2"),
            bitrate = 128_000L,
            formatId = "140"
        )

        val selection = MediaSelection.selectDownloadSource(
            sources = listOf(progressive720, adaptive720, audioMp4a),
            format = DownloadFormat.MP4,
            now = now
        )

        assertNotNull(selection)
        assertFalse(selection!!.requiresMux)
        assertEquals("22", selection.source.formatId)
    }

    @Test
    fun `selectDownloadSource filters expired and non-https candidates and prefers m4a mp4a for audio`() {
        val expiredM4a = src(
            uri = "https://cdn.example.com/expired.m4a",
            type = ContentType.AUDIO,
            mime = "audio/mp4",
            codecs = listOf("mp4a.40.2"),
            bitrate = 256_000L,
            expiresAt = now - 10_000L,
            formatId = "exp"
        )
        val insecureM4a = src(
            uri = "http://cdn.example.com/insecure.m4a",
            type = ContentType.AUDIO,
            mime = "audio/mp4",
            codecs = listOf("mp4a.40.2"),
            bitrate = 256_000L,
            formatId = "http"
        )
        val lowM4a = src(
            uri = "https://cdn.example.com/low.m4a",
            type = ContentType.AUDIO,
            mime = "audio/mp4",
            codecs = listOf("mp4a.40.5"),
            bitrate = 48_000L,
            formatId = "139"
        )
        val highM4a = src(
            uri = "https://cdn.example.com/high.m4a",
            type = ContentType.AUDIO,
            mime = "audio/mp4",
            codecs = listOf("mp4a.40.2"),
            bitrate = 128_000L,
            formatId = "140"
        )
        val webmOpus = src(
            uri = "https://cdn.example.com/opus.webm",
            type = ContentType.AUDIO,
            container = MediaContainer.WEBM,
            mime = "audio/webm",
            codecs = listOf("opus"),
            bitrate = 160_000L,
            formatId = "251"
        )

        val selection = MediaSelection.selectDownloadSource(
            sources = listOf(expiredM4a, insecureM4a, lowM4a, highM4a, webmOpus),
            format = DownloadFormat.AUDIO,
            now = now
        )

        assertNotNull(selection)
        assertEquals("m4a", selection!!.extension)
        assertEquals("audio/mp4", selection.mimeType)
        assertEquals("140", selection.source.formatId)
        assertFalse(selection.requiresMux)
    }

    @Test
    fun `selectPlaybackCandidates pairs matching containers and falls back gracefully`() {
        val mp4Video = src(
            uri = "https://cdn.example.com/v1080.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            container = MediaContainer.MP4,
            height = 1080,
            bitrate = 3_000_000L
        )
        val webmVideo = src(
            uri = "https://cdn.example.com/v720.webm",
            type = ContentType.ADAPTIVE_VIDEO,
            container = MediaContainer.WEBM,
            mime = "video/webm",
            height = 720,
            bitrate = 1_800_000L
        )
        val mp4Audio = src(
            uri = "https://cdn.example.com/a.m4a",
            type = ContentType.AUDIO,
            container = MediaContainer.MP4,
            mime = "audio/mp4",
            bitrate = 128_000L
        )
        val webmAudio = src(
            uri = "https://cdn.example.com/a.webm",
            type = ContentType.AUDIO,
            container = MediaContainer.WEBM,
            mime = "audio/webm",
            bitrate = 160_000L
        )

        val paired = MediaSelection.selectPlaybackCandidates(
            sources = listOf(mp4Video, webmVideo, mp4Audio, webmAudio),
            now = now
        )
        assertEquals(2, paired.size)
        assertEquals("https://cdn.example.com/a.m4a", paired[0].audioUri)
        assertEquals("https://cdn.example.com/a.webm", paired[1].audioUri)

        val noAudioFallback = MediaSelection.selectPlaybackCandidates(
            sources = listOf(mp4Video),
            now = now
        )
        assertEquals(1, noAudioFallback.size)
        assertTrue(noAudioFallback[0].qualityLabel.endsWith("(No Audio)"))
    }

    @Test
    fun `selectPlaybackCandidates prioritizes HLS and HD paired adaptive streams over 360p progressive`() {
        val progressive360 = src(
            uri = "https://cdn.example.com/prog360.mp4",
            type = ContentType.PROGRESSIVE,
            height = 360,
            bitrate = 500_000L,
            formatId = "18"
        )
        val adaptive1080 = src(
            uri = "https://cdn.example.com/vid1080.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            height = 1080,
            bitrate = 3_000_000L,
            formatId = "137"
        )
        val hlsStream = src(
            uri = "https://cdn.example.com/master.m3u8",
            type = ContentType.HLS,
            mime = "application/x-mpegURL",
            formatId = "hls"
        )
        val mp4Audio = src(
            uri = "https://cdn.example.com/audio.m4a",
            type = ContentType.AUDIO,
            mime = "audio/mp4",
            bitrate = 128_000L,
            formatId = "140"
        )

        val rankedNoHls = MediaSelection.selectPlaybackCandidates(
            sources = listOf(progressive360, adaptive1080, mp4Audio),
            now = now
        )
        assertEquals("137", rankedNoHls[0].formatId)
        assertEquals("https://cdn.example.com/audio.m4a", rankedNoHls[0].audioUri)
        assertEquals("18", rankedNoHls[1].formatId)

        val rankedWithHls = MediaSelection.selectPlaybackCandidates(
            sources = listOf(progressive360, adaptive1080, hlsStream, mp4Audio),
            now = now
        )
        assertEquals("hls", rankedWithHls[0].formatId)
        assertEquals("137", rankedWithHls[1].formatId)
        assertEquals("18", rankedWithHls[2].formatId)
    }

    @Test
    fun `selectPlaybackCandidates prefers 1080p avc1 over 2160p av01 and 1080p av01 while keeping all options`() {
        val adaptive2160Av1 = src(
            uri = "https://cdn.example.com/v2160.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            codecs = listOf("av01.0.12M.08"),
            height = 2160,
            bitrate = 9_000_000L,
            formatId = "401"
        )
        val adaptive1080Av1 = src(
            uri = "https://cdn.example.com/v1080_av1.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            codecs = listOf("av01.0.08M.08"),
            height = 1080,
            bitrate = 4_000_000L,
            formatId = "399"
        )
        val adaptive1080Avc = src(
            uri = "https://cdn.example.com/v1080_avc.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            codecs = listOf("avc1.640028"),
            height = 1080,
            bitrate = 2_800_000L,
            formatId = "137"
        )
        val mp4Audio = src(
            uri = "https://cdn.example.com/audio.m4a",
            type = ContentType.AUDIO,
            mime = "audio/mp4",
            codecs = listOf("mp4a.40.2"),
            bitrate = 128_000L,
            formatId = "140"
        )

        val ranked = MediaSelection.selectPlaybackCandidates(
            sources = listOf(adaptive2160Av1, adaptive1080Av1, adaptive1080Avc, mp4Audio),
            now = now
        )
        assertEquals(3, ranked.size)
        assertEquals("137", ranked[0].formatId)
        assertEquals("399", ranked[1].formatId)
        assertEquals("401", ranked[2].formatId)
    }

    @Test
    fun `selectDownloadSource excludes av01 adaptive MP4 from mux-av and falls back to progressive MP4`() {
        val progressive360 = src(
            uri = "https://cdn.example.com/prog360.mp4",
            type = ContentType.PROGRESSIVE,
            height = 360,
            bitrate = 500_000L,
            formatId = "18"
        )
        val adaptive2160Av1 = src(
            uri = "https://cdn.example.com/v2160.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            codecs = listOf("av01.0.12M.08"),
            height = 2160,
            bitrate = 9_000_000L,
            formatId = "401"
        )
        val mp4Audio = src(
            uri = "https://cdn.example.com/audio.m4a",
            type = ContentType.AUDIO,
            mime = "audio/mp4",
            codecs = listOf("mp4a.40.2"),
            bitrate = 128_000L,
            formatId = "140"
        )

        val selection = MediaSelection.selectDownloadSource(
            sources = listOf(progressive360, adaptive2160Av1, mp4Audio),
            format = DownloadFormat.MP4,
            now = now
        )
        assertNotNull(selection)
        assertFalse(selection!!.requiresMux)
        assertEquals("18", selection.source.formatId)
    }

    @Test
    fun `selectDownloadSource excludes unlabelled adaptive MP4 with empty codecs from mux-av`() {
        val progressive360 = src(
            uri = "https://cdn.example.com/prog360.mp4",
            type = ContentType.PROGRESSIVE,
            height = 360,
            bitrate = 500_000L,
            formatId = "18"
        )
        val unlabelledAdaptive1080 = src(
            uri = "https://cdn.example.com/v1080_unknown.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            codecs = emptyList(),
            height = 1080,
            bitrate = 3_500_000L,
            formatId = "unknown"
        )
        val mp4Audio = src(
            uri = "https://cdn.example.com/audio.m4a",
            type = ContentType.AUDIO,
            mime = "audio/mp4",
            codecs = listOf("mp4a.40.2"),
            bitrate = 128_000L,
            formatId = "140"
        )

        val selection = MediaSelection.selectDownloadSource(
            sources = listOf(progressive360, unlabelledAdaptive1080, mp4Audio),
            format = DownloadFormat.MP4,
            now = now
        )
        assertNotNull(selection)
        assertFalse(selection!!.requiresMux)
        assertEquals("18", selection.source.formatId)
    }

    @Test
    fun `selectPlaybackCandidates with preferSafeAvc prioritizes 720p H264 over 1080p VP9 AV1 and HLS`() {
        val hls = src(
            uri = "https://cdn.example.com/master.m3u8",
            type = ContentType.HLS,
            mime = "application/x-mpegURL",
            formatId = "hls"
        )
        val adaptive1080Vp9 = src(
            uri = "https://cdn.example.com/v1080_vp9.webm",
            type = ContentType.ADAPTIVE_VIDEO,
            container = MediaContainer.WEBM,
            mime = "video/webm",
            codecs = listOf("vp9"),
            height = 1080,
            bitrate = 3_500_000L,
            formatId = "248"
        )
        val adaptive720Avc = src(
            uri = "https://cdn.example.com/v720_avc.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            codecs = listOf("avc1.4d401f"),
            height = 720,
            bitrate = 1_800_000L,
            formatId = "136"
        )
        val progressive360 = src(
            uri = "https://cdn.example.com/prog360.mp4",
            type = ContentType.PROGRESSIVE,
            codecs = listOf("avc1.42001e"),
            height = 360,
            bitrate = 500_000L,
            formatId = "18"
        )
        val mp4Audio = src(
            uri = "https://cdn.example.com/audio.m4a",
            type = ContentType.AUDIO,
            mime = "audio/mp4",
            codecs = listOf("mp4a.40.2"),
            bitrate = 128_000L,
            formatId = "140"
        )

        val safeRanked = MediaSelection.selectPlaybackCandidates(
            sources = listOf(hls, adaptive1080Vp9, progressive360, adaptive720Avc, mp4Audio),
            now = now,
            preferSafeAvc = true
        )

        assertEquals("136", safeRanked[0].formatId)
        assertEquals("18", safeRanked[1].formatId)
        assertEquals("248", safeRanked[2].formatId)
        assertEquals("hls", safeRanked[3].formatId)
    }

    @Test
    fun `buildDashAdaptiveSource produces valid Media3-parseable MPD and deduplicated quality options`() {
        val v1080Avc = src(
            uri = "https://cdn.example.com/v1080.mp4?a=1&b=2",
            type = ContentType.ADAPTIVE_VIDEO,
            codecs = listOf("avc1.640028"),
            height = 1080,
            bitrate = 2_800_000L,
            formatId = "137"
        ).copy(width = 1920, fps = 30, initRange = "0-740", indexRange = "741-1200", approxDurationMs = 199_000L)

        val v1080Vp9 = src(
            uri = "https://cdn.example.com/v1080.webm",
            type = ContentType.ADAPTIVE_VIDEO,
            container = MediaContainer.WEBM,
            mime = "video/webm",
            codecs = listOf("vp9"),
            height = 1080,
            bitrate = 2_400_000L,
            formatId = "248"
        ).copy(width = 1920, fps = 30, initRange = "0-220", indexRange = "221-600", approxDurationMs = 199_000L)

        val v720Avc = src(
            uri = "https://cdn.example.com/v720.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            codecs = listOf("avc1.4d401f"),
            height = 720,
            bitrate = 1_400_000L,
            formatId = "136"
        ).copy(width = 1280, fps = 30, initRange = "0-740", indexRange = "741-1200", approxDurationMs = 199_000L)

        val v360Avc = src(
            uri = "https://cdn.example.com/v360.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            codecs = listOf("avc1.4d401e"),
            height = 360,
            bitrate = 450_000L,
            formatId = "134"
        ).copy(width = 640, fps = 30, initRange = "0-740", indexRange = "741-1200", approxDurationMs = 199_000L)

        val aLow = src(
            uri = "https://cdn.example.com/a48.m4a",
            type = ContentType.AUDIO,
            mime = "audio/mp4",
            codecs = listOf("mp4a.40.5"),
            bitrate = 48_000L,
            formatId = "139"
        ).copy(initRange = "0-630", indexRange = "631-900", approxDurationMs = 199_000L, audioSampleRate = 22050)

        val aStd = src(
            uri = "https://cdn.example.com/a128.m4a",
            type = ContentType.AUDIO,
            mime = "audio/mp4",
            codecs = listOf("mp4a.40.2"),
            bitrate = 128_000L,
            formatId = "140"
        ).copy(initRange = "0-630", indexRange = "631-900", approxDurationMs = 199_000L, audioSampleRate = 44100)

        val rawSources = listOf(v1080Avc, v1080Vp9, v720Avc, v360Avc, aLow, aStd)
        val candidates = MediaSelection.selectPlaybackCandidates(
            sources = rawSources,
            now = now,
            durationSeconds = 199
        )

        val dash = candidates.firstOrNull()
        assertNotNull(dash)
        assertEquals(ContentType.DASH, dash!!.contentType)
        val xml = dash.dashManifestXml
        assertNotNull(xml)
        assertTrue(xml!!.contains("""contentType="video""""))
        assertTrue(xml.contains("""contentType="audio""""))
        assertTrue(xml.contains("""indexRange="741-1200""""))
        assertTrue(xml.contains("""<Initialization range="0-740"/>"""))
        assertTrue(xml.contains("https://cdn.example.com/v1080.mp4?a=1&amp;b=2"))
        assertFalse(xml.contains("vp9"))

        val options = MediaSelection.buildQualityOptions(
            candidates = candidates,
            rawSources = rawSources,
            activeSource = dash,
            activeTrackHeight = 360
        )
        assertTrue(options.first().isAuto)
        assertEquals("Auto (Recommended)", options.first().label)
        assertEquals(listOf("1080p", "720p", "360p"), options.drop(1).map { it.label })
    }

    @Test
    fun `buildQualityOptions deduplicates repeated resolutions for non-DASH candidates`() {
        val v1080a = src(
            uri = "https://cdn.example.com/v1080a.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            codecs = listOf("avc1.640028"),
            height = 1080,
            bitrate = 2_800_000L,
            formatId = "137"
        )
        val v1080b = src(
            uri = "https://cdn.example.com/v1080b.webm",
            type = ContentType.ADAPTIVE_VIDEO,
            container = MediaContainer.WEBM,
            mime = "video/webm",
            codecs = listOf("vp9"),
            height = 1080,
            bitrate = 2_400_000L,
            formatId = "248"
        )
        val v1080c = src(
            uri = "https://cdn.example.com/v1080c.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            codecs = listOf("av01.0.08M.08"),
            height = 1080,
            bitrate = 2_000_000L,
            formatId = "399"
        )
        val v720 = src(
            uri = "https://cdn.example.com/v720.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            codecs = listOf("avc1.4d401f"),
            height = 720,
            bitrate = 1_400_000L,
            formatId = "136"
        )
        val a128 = src(
            uri = "https://cdn.example.com/a128.m4a",
            type = ContentType.AUDIO,
            mime = "audio/mp4",
            codecs = listOf("mp4a.40.2"),
            bitrate = 128_000L,
            formatId = "140"
        )

        val candidates = MediaSelection.selectPlaybackCandidates(
            sources = listOf(v1080a, v1080b, v1080c, v720, a128),
            now = now
        )
        val options = MediaSelection.buildQualityOptions(
            candidates = candidates,
            rawSources = candidates,
            activeSource = candidates.first()
        )
        assertEquals(listOf("1080p", "720p"), options.map { it.label })
    }

    @Test
    fun `buildQualityOptions with preferSafeAvc excludes capped 1440p VP9 and matches MPD fps and heights`() {
        val v1440Vp9 = src(
            uri = "https://cdn.example.com/v1440.webm",
            type = ContentType.ADAPTIVE_VIDEO,
            container = MediaContainer.WEBM,
            mime = "video/webm",
            codecs = listOf("vp9"),
            height = 1440,
            bitrate = 5_000_000L,
            formatId = "271"
        ).copy(width = 2560, fps = 30, initRange = "0-220", indexRange = "221-600", approxDurationMs = 180_000L)

        val v1080Vp9_60 = src(
            uri = "https://cdn.example.com/v1080_60.webm",
            type = ContentType.ADAPTIVE_VIDEO,
            container = MediaContainer.WEBM,
            mime = "video/webm",
            codecs = listOf("vp9"),
            height = 1080,
            bitrate = 3_600_000L,
            formatId = "303"
        ).copy(width = 1920, fps = 60, initRange = "0-220", indexRange = "221-600", approxDurationMs = 180_000L)

        val v1080Vp9_30 = src(
            uri = "https://cdn.example.com/v1080_30.webm",
            type = ContentType.ADAPTIVE_VIDEO,
            container = MediaContainer.WEBM,
            mime = "video/webm",
            codecs = listOf("vp9"),
            height = 1080,
            bitrate = 2_200_000L,
            formatId = "248"
        ).copy(width = 1920, fps = 30, initRange = "0-220", indexRange = "221-600", approxDurationMs = 180_000L)

        val v360Vp9 = src(
            uri = "https://cdn.example.com/v360.webm",
            type = ContentType.ADAPTIVE_VIDEO,
            container = MediaContainer.WEBM,
            mime = "video/webm",
            codecs = listOf("vp9"),
            height = 360,
            bitrate = 400_000L,
            formatId = "243"
        ).copy(width = 640, fps = 30, initRange = "0-220", indexRange = "221-600", approxDurationMs = 180_000L)

        val opusAudio = src(
            uri = "https://cdn.example.com/a128.webm",
            type = ContentType.AUDIO,
            container = MediaContainer.WEBM,
            mime = "audio/webm",
            codecs = listOf("opus"),
            bitrate = 128_000L,
            formatId = "251"
        ).copy(initRange = "0-220", indexRange = "221-600", approxDurationMs = 180_000L, audioSampleRate = 48000)

        val rawSources = listOf(v1440Vp9, v1080Vp9_60, v1080Vp9_30, v360Vp9, opusAudio)
        val candidates = MediaSelection.selectPlaybackCandidates(
            sources = rawSources,
            now = now,
            preferSafeAvc = true,
            durationSeconds = 180
        )
        val dash = candidates.first()
        assertEquals(ContentType.DASH, dash.contentType)
        assertEquals(listOf(1080, 360), MediaSelection.dashManifestHeights(dash.dashManifestXml))

        val options = MediaSelection.buildQualityOptions(
            candidates = candidates,
            rawSources = rawSources,
            activeSource = dash,
            activeTrackHeight = 360,
            preferSafeAvc = true
        )
        assertEquals(listOf(1080, 360), options.drop(1).mapNotNull { it.targetHeight })
        val option1080 = options.first { it.targetHeight == 1080 }
        assertFalse(option1080.subtitle.contains("60fps"))
        assertTrue(option1080.id.contains("_248"))
    }

    @Test
    fun `buildQualityOptions ignores MP4-wrapped vp09 tracks when active DASH uses WebM vp9`() {
        val v1080Mp4Vp9 = src(
            uri = "https://cdn.example.com/v1080_mp4_vp9.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            container = MediaContainer.MP4,
            mime = "video/mp4",
            codecs = listOf("vp09.00.40.08"),
            height = 1080,
            bitrate = 4_500_000L,
            formatId = "399"
        ).copy(width = 1920, fps = 60, initRange = "0-220", indexRange = "221-600", approxDurationMs = 180_000L)

        val v1080WebmVp9 = src(
            uri = "https://cdn.example.com/v1080_webm.webm",
            type = ContentType.ADAPTIVE_VIDEO,
            container = MediaContainer.WEBM,
            mime = "video/webm",
            codecs = listOf("vp9"),
            height = 1080,
            bitrate = 2_200_000L,
            formatId = "248"
        ).copy(width = 1920, fps = 30, initRange = "0-220", indexRange = "221-600", approxDurationMs = 180_000L)

        val v360WebmVp9 = src(
            uri = "https://cdn.example.com/v360_webm.webm",
            type = ContentType.ADAPTIVE_VIDEO,
            container = MediaContainer.WEBM,
            mime = "video/webm",
            codecs = listOf("vp9"),
            height = 360,
            bitrate = 400_000L,
            formatId = "243"
        ).copy(width = 640, fps = 30, initRange = "0-220", indexRange = "221-600", approxDurationMs = 180_000L)

        val opusAudio = src(
            uri = "https://cdn.example.com/a128.webm",
            type = ContentType.AUDIO,
            container = MediaContainer.WEBM,
            mime = "audio/webm",
            codecs = listOf("opus"),
            bitrate = 128_000L,
            formatId = "251"
        ).copy(initRange = "0-220", indexRange = "221-600", approxDurationMs = 180_000L, audioSampleRate = 48000)

        val rawSources = listOf(v1080Mp4Vp9, v1080WebmVp9, v360WebmVp9, opusAudio)
        val candidates = MediaSelection.selectPlaybackCandidates(
            sources = rawSources,
            now = now,
            durationSeconds = 180
        )
        val dash = candidates.first()
        val options = MediaSelection.buildQualityOptions(
            candidates = candidates,
            rawSources = rawSources,
            activeSource = dash,
            activeTrackHeight = 1080
        )
        val option1080 = options.first { it.targetHeight == 1080 }
        assertTrue(option1080.id.contains("_248"))
        assertFalse(option1080.subtitle.contains("60fps"))
    }

    @Test
    fun `NetworkPolicy does not throttle unvalidated VPN or Ethernet virtual NICs to 360p`() {
        val fydeosEthernet = NetworkPolicy.resolveProfile(
            hasInternet = true,
            isCaptivePortal = false,
            isUnmeteredCapability = false,
            isActiveNetworkMetered = false,
            isCellular = false,
            isEthernet = true,
            isWifi = false,
            isVpn = false,
            downstreamKbps = 100_000,
            preferSafeAvc = false
        )
        assertEquals(1080, fydeosEthernet.initialMaxVideoHeight)
        assertEquals(192_000L, fydeosEthernet.maxAudioBitrateBps)
        assertFalse(fydeosEthernet.isConstrained)
        assertEquals("ethernet", fydeosEthernet.transportLabel)

        val vpnOverWifi = NetworkPolicy.resolveProfile(
            hasInternet = true,
            isCaptivePortal = false,
            isUnmeteredCapability = false,
            isActiveNetworkMetered = false,
            isCellular = false,
            isWifi = true,
            isEthernet = false,
            isVpn = true,
            downstreamKbps = 50_000,
            preferSafeAvc = true
        )
        assertEquals(720, vpnOverWifi.initialMaxVideoHeight)
        assertEquals("vpn_wifi", vpnOverWifi.transportLabel)
        assertFalse(vpnOverWifi.isConstrained)

        val captivePortal = NetworkPolicy.resolveProfile(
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
        assertEquals(360, captivePortal.initialMaxVideoHeight)
        assertTrue(captivePortal.isConstrained)
    }

    @Test
    fun `buildQualityOptions exposes deduplicated HLS track heights when HLS is active`() {
        val hls = src(
            uri = "https://cdn.example.com/master.m3u8",
            type = ContentType.HLS,
            mime = "application/x-mpegURL",
            formatId = "hls"
        )
        val prog360 = src(
            uri = "https://cdn.example.com/prog360.mp4",
            type = ContentType.PROGRESSIVE,
            height = 360,
            bitrate = 500_000L,
            formatId = "18"
        )
        val candidates = MediaSelection.selectPlaybackCandidates(
            sources = listOf(prog360, hls),
            now = now
        )
        val options = MediaSelection.buildQualityOptions(
            candidates = candidates,
            rawSources = listOf(prog360, hls),
            activeSource = candidates.first(),
            activeTrackHeight = 720,
            availableTrackHeights = listOf(720, 1080, 720, 480, 360)
        )
        assertEquals("auto_hls", options.first().id)
        assertTrue(options.first().subtitle.contains("720p"))
        val hlsSteps = options.filter { it.id.startsWith("hls_") }
        assertEquals(listOf(1080, 720, 480, 360), hlsSteps.mapNotNull { it.targetHeight })
        assertTrue(hlsSteps.all { it.candidateIndex == 0 })
    }

    @Test
    fun `buildQualityOptions excludes unsupported DASH heights when availableTrackHeights is reported`() {
        val v1080Avc = src(
            uri = "https://cdn.example.com/v1080.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            codecs = listOf("avc1.640028"),
            height = 1080,
            bitrate = 2_800_000L,
            formatId = "137"
        ).copy(width = 1920, fps = 30, initRange = "0-740", indexRange = "741-1200", approxDurationMs = 199_000L)
        val v720Avc = src(
            uri = "https://cdn.example.com/v720.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            codecs = listOf("avc1.4d401f"),
            height = 720,
            bitrate = 1_400_000L,
            formatId = "136"
        ).copy(width = 1280, fps = 30, initRange = "0-740", indexRange = "741-1200", approxDurationMs = 199_000L)
        val v360Avc = src(
            uri = "https://cdn.example.com/v360.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            codecs = listOf("avc1.4d401e"),
            height = 360,
            bitrate = 450_000L,
            formatId = "134"
        ).copy(width = 640, fps = 30, initRange = "0-740", indexRange = "741-1200", approxDurationMs = 199_000L)
        val a128 = src(
            uri = "https://cdn.example.com/a128.m4a",
            type = ContentType.AUDIO,
            mime = "audio/mp4",
            codecs = listOf("mp4a.40.2"),
            bitrate = 128_000L,
            formatId = "140"
        ).copy(initRange = "0-630", indexRange = "631-900", approxDurationMs = 199_000L)

        val rawSources = listOf(v1080Avc, v720Avc, v360Avc, a128)
        val candidates = MediaSelection.selectPlaybackCandidates(
            sources = rawSources,
            now = now,
            durationSeconds = 199
        )
        val dash = candidates.first()
        val options = MediaSelection.buildQualityOptions(
            candidates = candidates,
            rawSources = rawSources,
            activeSource = dash,
            activeTrackHeight = 720,
            availableTrackHeights = listOf(720, 360)
        )
        assertEquals(listOf(720, 360), options.drop(1).mapNotNull { it.targetHeight })
    }

    @Test
    fun `selectPlaybackCandidates picks smallest non-DASH height above cap rather than jumping to 1080p`() {
        val v1080 = src(
            uri = "https://cdn.example.com/v1080.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            codecs = listOf("avc1.640028"),
            height = 1080,
            bitrate = 2_800_000L,
            formatId = "137"
        )
        val v720 = src(
            uri = "https://cdn.example.com/v720.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            codecs = listOf("avc1.4d401f"),
            height = 720,
            bitrate = 1_400_000L,
            formatId = "136"
        )
        val a128 = src(
            uri = "https://cdn.example.com/a128.m4a",
            type = ContentType.AUDIO,
            mime = "audio/mp4",
            codecs = listOf("mp4a.40.2"),
            bitrate = 128_000L,
            formatId = "140"
        )

        val ranked = MediaSelection.selectPlaybackCandidates(
            sources = listOf(v1080, v720, a128),
            now = now,
            networkMaxVideoHeight = 480,
            preferSafeAvc = false
        )
        assertEquals(listOf("136", "137"), ranked.map { it.formatId })
    }

    @Test
    fun `NetworkPolicy starts unknown-bandwidth cellular conservatively at 480p and 800kbps`() {
        val unknownCellular = NetworkPolicy.resolveProfile(
            hasInternet = true,
            isCaptivePortal = false,
            isUnmeteredCapability = false,
            isActiveNetworkMetered = true,
            isCellular = true,
            isEthernet = false,
            isWifi = false,
            isVpn = false,
            downstreamKbps = 0,
            preferSafeAvc = false
        )
        assertEquals(480, unknownCellular.initialMaxVideoHeight)
        assertEquals(800_000L, unknownCellular.estimatedBitrateBps)
        assertTrue(unknownCellular.isConstrained)

        val fast5g = NetworkPolicy.resolveProfile(
            hasInternet = true,
            isCaptivePortal = false,
            isUnmeteredCapability = false,
            isActiveNetworkMetered = true,
            isCellular = true,
            isEthernet = false,
            isWifi = false,
            isVpn = false,
            downstreamKbps = 25_000,
            preferSafeAvc = false
        )
        assertEquals(720, fast5g.initialMaxVideoHeight)
        assertEquals(1_200_000L, fast5g.estimatedBitrateBps)
    }

    @Test
    fun `parseStoryboardSpec resolves sheet URLs, row, col, and sigh parameters cleanly`() {
        val spec = "https://i.ytimg.com/sb/vid123/storyboard3_L\$L/\$N.jpg?sqp=abc|48#27#100#10#10#0#default#sig0|160#90#60#5#5#2000#M\$M#sig2"
        val parsed = MediaSelection.parseStoryboardSpec(spec, durationMs = 120_000L)
        assertNotNull(parsed)
        val level = parsed!!.preferredLevel()
        assertNotNull(level)
        assertEquals(160, level!!.width)
        assertEquals(90, level.height)

        // Frame 27 (54_000ms / 2000ms = 27) -> sheet 1 (25 per sheet), inSheet = 2 -> row 0, col 2
        val frame = parsed.resolveFrameForPosition(54_000L)
        assertNotNull(frame)
        assertEquals(1, frame!!.url.substringAfter("M").substringBefore(".jpg").toInt())
        assertTrue(frame.url.contains("storyboard3_L1/M1.jpg"))
        assertTrue(frame.url.contains("sigh=sig2"))
        assertEquals(0, frame.row)
        assertEquals(2, frame.col)
    }

    @Test
    fun `parseChaptersFromDescription parses timestamps and ignores single timestamps or out-of-range lines`() {
        val desc = """
            Check out the video below:
            0:00 Intro & Setup
            02:30 - Deep Dive Architecture
            [1:05:10] Long Benchmark
            2:00:00 Past End Time
        """.trimIndent()

        val chapters = MediaSelection.parseChaptersFromDescription(desc, durationMs = 4_200_000L)
        assertEquals(3, chapters.size)
        assertEquals("Intro & Setup", chapters[0].title)
        assertEquals(0L, chapters[0].startMs)
        assertEquals("Deep Dive Architecture", chapters[1].title)
        assertEquals(150_000L, chapters[1].startMs)
        assertEquals("Long Benchmark", chapters[2].title)
        assertEquals(3_910_000L, chapters[2].startMs)

        assertEquals("Deep Dive Architecture", MediaSelection.chapterAt(chapters, 180_000L)?.title)
        assertTrue(MediaSelection.parseChaptersFromDescription("0:00 Only One Timestamp").isEmpty())
    }

    @Test
    fun `buildDashAdaptiveSource upgrades to WebM VP9 when VP9 offers higher resolution than AVC`() {
        val v1080Avc = src(
            uri = "https://cdn.example.com/v1080.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            codecs = listOf("avc1.640028"),
            height = 1080,
            bitrate = 2_800_000L,
            formatId = "137"
        ).copy(width = 1920, initRange = "0-740", indexRange = "741-1200", approxDurationMs = 199_000L)
        val v720Avc = src(
            uri = "https://cdn.example.com/v720.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            codecs = listOf("avc1.4d401f"),
            height = 720,
            bitrate = 1_400_000L,
            formatId = "136"
        ).copy(width = 1280, initRange = "0-740", indexRange = "741-1200", approxDurationMs = 199_000L)
        val v2160Vp9 = src(
            uri = "https://cdn.example.com/v2160.webm",
            type = ContentType.ADAPTIVE_VIDEO,
            container = MediaContainer.WEBM,
            mime = "video/webm",
            codecs = listOf("vp9"),
            height = 2160,
            bitrate = 12_000_000L,
            formatId = "313"
        ).copy(width = 3840, initRange = "0-220", indexRange = "221-600", approxDurationMs = 199_000L)
        val v1080Vp9 = src(
            uri = "https://cdn.example.com/v1080.webm",
            type = ContentType.ADAPTIVE_VIDEO,
            container = MediaContainer.WEBM,
            mime = "video/webm",
            codecs = listOf("vp9"),
            height = 1080,
            bitrate = 2_400_000L,
            formatId = "248"
        ).copy(width = 1920, initRange = "0-220", indexRange = "221-600", approxDurationMs = 199_000L)
        val a128 = src(
            uri = "https://cdn.example.com/a128.m4a",
            type = ContentType.AUDIO,
            mime = "audio/mp4",
            codecs = listOf("mp4a.40.2"),
            bitrate = 128_000L,
            formatId = "140"
        ).copy(initRange = "0-630", indexRange = "631-900", approxDurationMs = 199_000L)
        val aOpus = src(
            uri = "https://cdn.example.com/a160.webm",
            type = ContentType.AUDIO,
            container = MediaContainer.WEBM,
            mime = "audio/webm",
            codecs = listOf("opus"),
            bitrate = 160_000L,
            formatId = "251"
        ).copy(initRange = "0-220", indexRange = "221-600", approxDurationMs = 199_000L)

        val dash = MediaSelection.buildDashAdaptiveSource(
            sources = listOf(v1080Avc, v720Avc, v2160Vp9, v1080Vp9, a128, aOpus),
            durationSeconds = 199,
            now = now,
            preferSafeAvc = false
        )
        assertNotNull(dash)
        assertEquals(MediaContainer.WEBM, dash!!.container)
        assertEquals(listOf(2160, 1080), MediaSelection.dashManifestHeights(dash.dashManifestXml))
    }

    @Test
    fun `portrait 9x16 DASH normalizes tier widths into standard 1080p 720p heights`() {
        val p1080 = src(
            uri = "https://cdn.example.com/p1080.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            codecs = listOf("avc1.640028"),
            height = 1920,
            bitrate = 2_800_000L,
            formatId = "137"
        ).copy(width = 1080, initRange = "0-740", indexRange = "741-1200", approxDurationMs = 45_000L)
        val p720 = src(
            uri = "https://cdn.example.com/p720.mp4",
            type = ContentType.ADAPTIVE_VIDEO,
            codecs = listOf("avc1.4d401f"),
            height = 1280,
            bitrate = 1_400_000L,
            formatId = "136"
        ).copy(width = 720, initRange = "0-740", indexRange = "741-1200", approxDurationMs = 45_000L)
        val a128 = src(
            uri = "https://cdn.example.com/a128.m4a",
            type = ContentType.AUDIO,
            mime = "audio/mp4",
            codecs = listOf("mp4a.40.2"),
            bitrate = 128_000L,
            formatId = "140"
        ).copy(initRange = "0-630", indexRange = "631-900", approxDurationMs = 45_000L)

        val dash = MediaSelection.buildDashAdaptiveSource(
            sources = listOf(p1080, p720, a128),
            durationSeconds = 45,
            now = now
        )
        assertNotNull(dash)
        assertEquals(listOf(1080, 720), MediaSelection.dashManifestHeights(dash!!.dashManifestXml))
    }

    @Test
    fun `parseStoryboardSpec preserves original levelIndex and literal dollar in sigh tokens`() {
        // L0 has interval=0 and no video durationMs at first, or test skipped L0 with duration=0 when L1 has explicit interval
        val spec = "https://i.ytimg.com/sb/vid999/storyboard3_L\$L/\$N.jpg?sqp=xyz|48#27#100#10#10#0#default#rs\$AOn4CL_L0|160#90#80#5#5#0#M\$M#rs\$AOn4CL_L1|320#180#120#5#5#1000#M\$M#rs\$AOn4CL_L2"
        // With durationMs = 0L, L0 and L1 have interval 0 and are dropped, leaving L2 whose $L must still be 2!
        val parsedNoDur = MediaSelection.parseStoryboardSpec(spec, durationMs = 0L)
        assertNotNull(parsedNoDur)
        val level2 = parsedNoDur!!.preferredLevel()!!
        assertEquals(2, level2.levelIndex)
        val frame2 = parsedNoDur.resolveFrameForPosition(27_000L)!!
        assertTrue(frame2.url.contains("storyboard3_L2/M1.jpg"))
        assertTrue("Literal dollar in sigh must be preserved", frame2.url.contains("sigh=rs\$AOn4CL_L2"))

        // With durationMs = 160_000L, L1 derives proportionally without losing final frames to integer truncation
        val specDerived = "https://i.ytimg.com/sb/vid999/storyboard3_L\$L/\$N.jpg?sqp=xyz|48#27#100#10#10#0#default#rs\$AOn4CL_L0|160#90#80#5#5#0#M\$M#rs\$AOn4CL_L1"
        val parsedDerived = MediaSelection.parseStoryboardSpec(specDerived, durationMs = 160_000L)!!
        val lastFrame = parsedDerived.resolveFrameForPosition(159_500L)!!
        // Frame 79 of 80 -> 25 frames/sheet -> sheet 3 (index 3), inSheet 4 -> row 0, col 4
        assertTrue(lastFrame.url.contains("storyboard3_L1/M3.jpg"))
        assertEquals(0, lastFrame.row)
        assertEquals(4, lastFrame.col)

        val preloads = parsedDerived.initialPreloadUrls(maxSheets = 3)
        assertEquals(3, preloads.size)
        assertTrue(preloads[0].contains("M0.jpg"))
        assertTrue(preloads[2].contains("M2.jpg"))

        val adjacent = parsedDerived.resolveAdjacentSheetUrls(60_000L) // frame ~30 -> sheet 1 -> adjacent 0, 2
        assertEquals(2, adjacent.size)
        assertTrue(adjacent[0].contains("M0.jpg"))
        assertTrue(adjacent[1].contains("M2.jpg"))
    }

    @Test
    fun `formatViewCount avoids duplicate views suffix and handles blank or live labels`() {
        assertNull(MediaSelection.formatViewCount(null))
        assertNull(MediaSelection.formatViewCount("   "))
        assertEquals("816,932 views", MediaSelection.formatViewCount("816,932 views"))
        assertEquals("816,932 views", MediaSelection.formatViewCount("816932"))
        assertEquals("1,234 views", MediaSelection.formatViewCount("1 234"))
        assertEquals("1 view", MediaSelection.formatViewCount("1"))
        assertEquals("17,404,749 views", MediaSelection.formatViewCount("17404749"))
        assertEquals("17,404,749 views", MediaSelection.formatViewCount("17,404,749"))
        assertEquals("1 view", MediaSelection.formatViewCount("1 view"))
        assertEquals("4.2K watching", MediaSelection.formatViewCount("4.2K watching"))
    }

    @Test
    fun `parseLockupStats classifies views and published date regardless of order`() {
        assertEquals("42K views" to "3 days ago", MediaSelection.parseLockupStats(listOf("42K views", "•", "3 days ago")))
        assertEquals("4.2K watching" to "Live now", MediaSelection.parseLockupStats(listOf("Live now", "4.2K watching")))
        assertEquals(null to "Premiered 2 hours ago", MediaSelection.parseLockupStats(listOf("Premiered 2 hours ago")))
        assertEquals("1.2M views" to null, MediaSelection.parseLockupStats(listOf("1.2M views")))
        assertEquals(null to null, MediaSelection.parseLockupStats(emptyList()))
    }

    @Test
    fun `formatRelativeWatched formats elapsed intervals cleanly`() {
        val base = 1_700_000_000_000L
        assertEquals("", MediaSelection.formatRelativeWatched(0L, base))
        assertEquals("Just now", MediaSelection.formatRelativeWatched(base - 20_000L, base))
        assertEquals("5m ago", MediaSelection.formatRelativeWatched(base - 5 * 60_000L, base))
        assertEquals("3h ago", MediaSelection.formatRelativeWatched(base - 3 * 3_600_000L, base))
        assertEquals("Yesterday", MediaSelection.formatRelativeWatched(base - 26 * 3_600_000L, base))
        assertEquals("4d ago", MediaSelection.formatRelativeWatched(base - 4 * 86_400_000L, base))
        assertEquals("2w ago", MediaSelection.formatRelativeWatched(base - 15 * 86_400_000L, base))
    }

    @Test
    fun `isShortCandidate detects hashtag, explicit Shorts, and vertical thumbnails without false positives`() {
        assertTrue(MediaSelection.isShortCandidate("Funny moment #shorts #gaming"))
        assertTrue(MediaSelection.isShortCandidate("Quick tip #Short"))
        assertTrue(MediaSelection.isShortCandidate("Vertical clip", explicitShort = true))
        assertTrue(MediaSelection.isShortCandidate("Vertical clip", isVerticalThumbnail = true))
        assertFalse(MediaSelection.isShortCandidate("Short Film: The Lighthouse"))
        assertFalse(MediaSelection.isShortCandidate("How to build shorter bridges"))
    }

    @Test
    fun `pickBestThumbnailUrl chooses sharp resolution and normalizes protocol`() {
        val candidates = listOf(
            "http://i.ytimg.com/vi/abc/default.jpg" to 120,
            "//i.ytimg.com/vi/abc/mqdefault.jpg" to 320,
            "https://i.ytimg.com/vi/abc/hq720.jpg" to 1280,
            "https://i.ytimg.com/vi/abc/maxresdefault.jpg" to 1920
        )
        assertEquals("https://i.ytimg.com/vi/abc/hq720.jpg", MediaSelection.pickBestThumbnailUrl(candidates))

        val noWidths = listOf(
            "http://i.ytimg.com/vi/abc/small.jpg" to 0,
            "//i.ytimg.com/vi/abc/large.jpg" to 0
        )
        assertEquals("https://i.ytimg.com/vi/abc/large.jpg", MediaSelection.pickBestThumbnailUrl(noWidths))
    }
}


