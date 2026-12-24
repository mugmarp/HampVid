package com.hamp.vid.data.download

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.hamp.vid.domain.AudioTrackSupport
import com.hamp.vid.domain.ContentType
import com.hamp.vid.domain.DownloadFormat
import com.hamp.vid.domain.MediaContainer
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.domain.PlaybackSource
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DownloadPhase1FoundationTest {

    private fun sampleVideo(
        formatId: String,
        height: Int,
        contentType: ContentType,
        bitrate: Long,
        contentLength: String? = null,
        codecs: List<String> = listOf("avc1.640028")
    ) = PlaybackSource(
        uri = "https://rr1.googlevideo.com/videoplayback?itag=$formatId",
        contentType = contentType,
        qualityLabel = "${height}p",
        formatId = formatId,
        mimeType = "video/mp4",
        codecs = codecs,
        container = MediaContainer.MP4,
        bitrate = bitrate,
        height = height,
        contentLength = contentLength,
        approxDurationMs = 100_000L
    )

    private fun sampleAudio(
        formatId: String,
        bitrate: Long,
        lang: String,
        displayName: String,
        isOriginal: Boolean,
        isDescriptive: Boolean = false,
        contentLength: String? = null,
        container: MediaContainer = MediaContainer.MP4,
        mimeType: String = "audio/mp4",
        codecs: List<String> = listOf("mp4a.40.2")
    ) = PlaybackSource(
        uri = "https://rr1.googlevideo.com/videoplayback?itag=$formatId&lang=$lang",
        contentType = ContentType.AUDIO,
        qualityLabel = "${bitrate / 1000}kbps",
        formatId = formatId,
        mimeType = mimeType,
        codecs = codecs,
        container = container,
        bitrate = bitrate,
        contentLength = contentLength,
        approxDurationMs = 100_000L,
        isOriginalAudio = isOriginal,
        audioLanguage = lang,
        audioTrackDisplayName = displayName,
        isDescriptiveAudio = isDescriptive
    )

    @Test
    fun `selectDownloadSource prefers original audio over higher-bitrate dubbed track by default`() {
        val original = sampleAudio(
            formatId = "140_en",
            bitrate = 128_000L,
            lang = "en",
            displayName = "English (original)",
            isOriginal = true
        )
        val dubbed = sampleAudio(
            formatId = "140_es",
            bitrate = 256_000L,
            lang = "es",
            displayName = "Spanish (auto-dubbed)",
            isOriginal = false
        )

        val selected = MediaSelection.selectDownloadSource(
            sources = listOf(dubbed, original),
            format = DownloadFormat.AUDIO
        )

        assertNotNull(selected)
        assertEquals("140_en", selected?.source?.formatId)
    }

    @Test
    fun `selectDownloadSource honors preferredAudioTrackKey, targetHeight, preferredFormatId and targetAudioBitrateKbps`() {
        val v360Prog = sampleVideo("18", 360, ContentType.PROGRESSIVE, 500_000L, codecs = emptyList())
        val v720Prog = sampleVideo("22", 720, ContentType.PROGRESSIVE, 1_800_000L, codecs = emptyList())
        val v720Dash = sampleVideo("136", 720, ContentType.ADAPTIVE_VIDEO, 2_200_000L)
        val v1080Dash = sampleVideo("137", 1080, ContentType.ADAPTIVE_VIDEO, 4_000_000L)
        val aEn128 = sampleAudio("140_en", 128_000L, "en", "English", isOriginal = true)
        val aEs64 = sampleAudio("139_es", 64_000L, "es", "Spanish", isOriginal = false)
        val aEs128 = sampleAudio("140_es", 128_000L, "es", "Spanish", isOriginal = false)
        val sources = listOf(v360Prog, v720Prog, v720Dash, v1080Dash, aEn128, aEs64, aEs128)

        // Same height prefers direct progressive over muxed adaptive
        val sel720 = MediaSelection.selectDownloadSource(sources, DownloadFormat.MP4, targetHeight = 720)
        assertNotNull(sel720)
        assertEquals("22", sel720?.source?.formatId)
        assertFalse(sel720!!.requiresMux)

        // Explicit preferredFormatId picks adaptive 720p and honors Spanish track + ~64k bitrate
        val esKey = AudioTrackSupport.trackKey(aEs64)
        val selExact = MediaSelection.selectDownloadSource(
            sources = sources,
            format = DownloadFormat.MP4,
            preferredFormatId = "136",
            preferredAudioTrackKey = esKey,
            targetAudioBitrateKbps = 64
        )
        assertNotNull(selExact)
        assertEquals("136", selExact?.source?.formatId)
        assertTrue(selExact!!.requiresMux)
        assertEquals("139_es", selExact.audioSource?.formatId)

        // Audio-only honors explicit bitrate + track key
        val selAudio = MediaSelection.selectDownloadSource(
            sources = sources,
            format = DownloadFormat.AUDIO,
            preferredAudioTrackKey = esKey,
            targetAudioBitrateKbps = 64
        )
        assertNotNull(selAudio)
        assertEquals("139_es", selAudio?.source?.formatId)
    }

    @Test
    fun `buildDownloadFormatOptions deduplicates video heights and reports exact vs estimated sizes`() {
        val v720Prog = sampleVideo("22", 720, ContentType.PROGRESSIVE, 1_500_000L, contentLength = "10000000", codecs = emptyList())
        val v720Dash = sampleVideo("136", 720, ContentType.ADAPTIVE_VIDEO, 2_000_000L, contentLength = null)
        val v1080Dash = sampleVideo("137", 1080, ContentType.ADAPTIVE_VIDEO, 4_000_000L, contentLength = null)
        val aEn128 = sampleAudio("140_en", 128_000L, "en", "English", isOriginal = true, contentLength = "1600000")
        val aEn129 = sampleAudio("140_en2", 129_000L, "en", "English", isOriginal = true, contentLength = "1610000")
        val aEn64 = sampleAudio("139_en", 64_000L, "en", "English", isOriginal = true, contentLength = null)

        val videoOptions = MediaSelection.buildDownloadFormatOptions(
            sources = listOf(v720Prog, v720Dash, v1080Dash, aEn128),
            format = DownloadFormat.MP4,
            durationSeconds = 100
        )
        assertEquals(listOf(1080, 720), videoOptions.map { it.height })
        val opt720 = videoOptions.first { it.height == 720 }
        assertEquals(10_000_000L, opt720.estimatedBytes)
        assertFalse(opt720.isEstimatedSize)
        assertFalse(opt720.requiresMux)

        val opt1080 = videoOptions.first { it.height == 1080 }
        assertTrue(opt1080.requiresMux)
        assertTrue(opt1080.isEstimatedSize)
        assertEquals(51_600_000L, opt1080.estimatedBytes) // 4Mbps*100s/8 + 1.6MB audio

        val audioOptions = MediaSelection.buildDownloadFormatOptions(
            sources = listOf(aEn128, aEn129, aEn64),
            format = DownloadFormat.AUDIO,
            durationSeconds = 100
        )
        // 128k and 129k collapse into one bucket; 64k stays separate.
        assertEquals(2, audioOptions.size)
        assertFalse(audioOptions[0].isEstimatedSize)
        assertTrue(audioOptions[1].isEstimatedSize)
        assertEquals(800_000L, audioOptions[1].estimatedBytes)
    }

    @Test
    fun `suggestQualifiedFileName produces collision-free safe filenames`() {
        val f720En = DownloadRepository.suggestQualifiedFileName("abc123XYZ", "mp4", height = 720, audioLang = "en-US")
        val f1080En = DownloadRepository.suggestQualifiedFileName("abc123XYZ", "mp4", height = 1080, audioLang = "en-US")
        val f720Es = DownloadRepository.suggestQualifiedFileName("abc123XYZ", "mp4", height = 720, audioLang = "es")
        val a128En = DownloadRepository.suggestQualifiedFileName("abc123XYZ", "audio", audioBitrateKbps = 128, audioLang = "en")
        val dirty = DownloadRepository.suggestQualifiedFileName("bad/id:123!", "mp4", height = 480, audioLang = "fr/CA")

        assertEquals("abc123XYZ_720p_en.mp4", f720En)
        assertEquals("abc123XYZ_1080p_en.mp4", f1080En)
        assertEquals("abc123XYZ_720p_es.mp4", f720Es)
        assertEquals("abc123XYZ_a128k_en.m4a", a128En)
        assertNotEquals(f720En, f1080En)
        assertNotEquals(f720En, f720Es)
        assertTrue(dirty.matches(Regex("[A-Za-z0-9_.-]{1,180}")))
    }

    @Test
    fun `DownloadProgressCalculator handles missing Content-Length in mux-av without stalling at zero`() {
        // Video known, audio unknown
        val videoOnlyKnown = DownloadProgressCalculator.compute(
            status = "downloading",
            isMux = true,
            videoBytes = 500L,
            videoTotal = 1000L,
            audioBytes = 0L,
            audioTotal = -1L
        )
        assertFalse(videoOnlyKnown.indeterminate)
        assertTrue(videoOnlyKnown.progress > 0.4f)

        // Video done, audio unknown and still transferring
        val audioTail = DownloadProgressCalculator.compute(
            status = "downloading",
            isMux = true,
            videoBytes = 1000L,
            videoTotal = 1000L,
            audioBytes = 50L,
            audioTotal = -1L
        )
        assertTrue(audioTail.indeterminate)
        assertTrue(audioTail.progress >= 0.9f)

        // Both unknown -> indeterminate
        val bothUnknown = DownloadProgressCalculator.compute(
            status = "downloading",
            isMux = true,
            videoBytes = 1200L,
            videoTotal = -1L,
            audioBytes = 300L,
            audioTotal = -1L
        )
        assertTrue(bothUnknown.indeterminate)
        assertEquals(1500L, bothUnknown.bytes)

        // Completed -> always 1f
        val done = DownloadProgressCalculator.compute(
            status = "completed",
            isMux = true,
            videoBytes = 1000L,
            videoTotal = -1L,
            audioBytes = 200L,
            audioTotal = -1L
        )
        assertFalse(done.indeterminate)
        assertEquals(1f, done.progress, 0.0001f)
    }

    @Test
    fun `DownloadTransferMetrics computes EMA speed, ETA, non-network phase reset, stale timeout, and clear`() {
        var now = 1_000L
        val metrics = DownloadTransferMetrics(clockMs = { now })

        metrics.recordBytes(jobId = 1, phase = "video", combinedBytes = 0L, combinedTotal = 10_000L)
        now = 2_000L
        metrics.recordBytes(jobId = 1, phase = "video", combinedBytes = 2_000L, combinedTotal = 10_000L)

        val s1 = metrics.snapshot(1)
        assertNotNull(s1)
        assertEquals("video", s1?.phase)
        assertEquals(2_000L, s1?.speedBytesPerSec)
        assertEquals(4L, s1?.etaSeconds)

        // Next sample smooths via EMA (0.65 * 2000 + 0.35 * 4000 = 2700)
        now = 3_000L
        metrics.recordBytes(jobId = 1, phase = "video", combinedBytes = 6_000L, combinedTotal = 10_000L)
        val s2 = metrics.snapshot(1)
        assertEquals(2_700L, s2?.speedBytesPerSec)
        assertEquals(2L, s2?.etaSeconds)

        // Non-network phase zeroes speed and ETA
        metrics.setPhase(1, "muxing")
        val sMux = metrics.snapshot(1)
        assertEquals("muxing", sMux?.phase)
        assertEquals(0L, sMux?.speedBytesPerSec)
        assertNull(sMux?.etaSeconds)

        // Back to network phase, then go stale (> 5000ms)
        now = 4_000L
        metrics.recordBytes(jobId = 1, phase = "audio", combinedBytes = 6_000L, combinedTotal = 10_000L)
        now = 5_000L
        metrics.recordBytes(jobId = 1, phase = "audio", combinedBytes = 8_000L, combinedTotal = 10_000L)
        assertTrue((metrics.snapshot(1)?.speedBytesPerSec ?: 0L) > 0L)

        now = 11_000L
        assertEquals(0L, metrics.snapshot(1)?.speedBytesPerSec)
        assertNull(metrics.snapshot(1)?.etaSeconds)

        metrics.clear(1)
        assertNull(metrics.snapshot(1))
    }

    @Test
    fun `DownloadStore snapshot parses phase 1 catalogue fields and effectiveTitle`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = DownloadStore(context)
        val catalogue = JSONObject().apply {
            put("title", "Original Video Title")
            put("displayTitle", "Renamed Offline Title")
            put("channel", "Demo Channel")
            put("format", "mp4")
            put("mimeType", "video/mp4")
            put("downloadedAt", 1_700_000_000_000L)
            put("resolutionHeight", 1080)
            put("audioBitrateKbps", 128)
            put("audioLanguage", "es")
            put("audioTrackKey", "es:orig")
            put("audioTrackLabel", "Spanish")
            put("hasCaptions", true)
            put("targetFormatId", "137")
            put("includeCaptions", false)
            put("captionTrackIds", JSONArray(listOf("en", "es")))
            put("saveComments", false)
        }
        val row = DownloadRow(
            id = 42,
            name = "vid42_1080p_es.mp4",
            data = JSONObject().apply {
                put("videoId", "vid42")
                put("processing", "mux-av")
                put("catalogue", catalogue)
            },
            status = "downloading",
            checkpoint = TransferCheckpoint(bytes = 500L, total = 1000L),
            audioCheckpoint = TransferCheckpoint(bytes = 100L, total = 200L),
            run = "run-1",
            failures = 0,
            nextRetry = 0L,
            error = null,
            outputSize = 0L
        )
        val live = LiveTransferMetrics(
            phase = "video",
            bytes = 700L,
            total = 1200L,
            speedBytesPerSec = 512_000L,
            etaSeconds = 1L,
            updatedAtMs = 1234L
        )

        val item = store.snapshot(row, live)
        assertEquals("Original Video Title", item.title)
        assertEquals("Renamed Offline Title", item.displayTitle)
        assertEquals("Renamed Offline Title", item.effectiveTitle)
        assertEquals(1_700_000_000_000L, item.downloadedAt)
        assertEquals(1080, item.resolutionHeight)
        assertEquals(128, item.audioBitrateKbps)
        assertEquals("es", item.audioLanguage)
        assertEquals("es:orig", item.audioTrackKey)
        assertEquals("Spanish", item.audioTrackLabel)
        assertTrue(item.hasCaptions)
        assertEquals("137", item.targetFormatId)
        assertFalse(item.includeCaptions)
        assertEquals(listOf("en", "es"), item.captionTrackIds)
        assertFalse(item.saveComments)
        assertEquals("video", item.phase)
        assertEquals(512_000L, item.speedBytesPerSec)
        assertEquals(1L, item.etaSeconds)
        assertEquals(700L, item.bytes)

        // Export name prefers displayTitle
        val exportName = DownloadRepository.buildReadableExportFileName(
            title = item.effectiveTitle,
            channel = item.channel,
            fallbackId = item.videoId,
            extension = "mp4"
        )
        assertEquals("Renamed Offline Title - Demo Channel.mp4", exportName)

        // Paused snapshot hides live speed/phase/eta
        val pausedItem = store.snapshot(row.copy(status = "paused"), live)
        assertEquals(0L, pausedItem.speedBytesPerSec)
        assertNull(pausedItem.etaSeconds)
        assertNull(pausedItem.phase)
        store.close()
    }
}
