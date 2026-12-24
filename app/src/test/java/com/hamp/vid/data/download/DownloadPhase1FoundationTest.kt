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

    @Test
    fun `non-original audio track request prefers adaptive mux-av over progressive MP4 at same height`() {
        val v720Prog = sampleVideo("22", 720, ContentType.PROGRESSIVE, 1_800_000L, codecs = emptyList())
        val v720Dash = sampleVideo("136", 720, ContentType.ADAPTIVE_VIDEO, 2_200_000L)
        val aEnOrig = sampleAudio("140_en", 128_000L, "en", "English (original)", isOriginal = true)
        val aEsDub = sampleAudio("140_es", 128_000L, "es", "Spanish (auto-dubbed)", isOriginal = false)
        val esKey = AudioTrackSupport.trackKey(aEsDub)
        val enKey = AudioTrackSupport.trackKey(aEnOrig)
        val sources = listOf(v720Prog, v720Dash, aEnOrig, aEsDub)

        // Requesting dubbed Spanish must choose adaptive mux-av so Spanish audio is actually used
        val selEs = MediaSelection.selectDownloadSource(
            sources = sources,
            format = DownloadFormat.MP4,
            targetHeight = 720,
            preferredAudioTrackKey = esKey
        )
        assertNotNull(selEs)
        assertTrue(selEs!!.requiresMux)
        assertEquals("136", selEs.source.formatId)
        assertEquals("140_es", selEs.audioSource?.formatId)

        val optsEs = MediaSelection.buildDownloadFormatOptions(
            sources = sources,
            format = DownloadFormat.MP4,
            preferredAudioTrackKey = esKey
        )
        assertTrue(optsEs.first { it.height == 720 }.requiresMux)
        assertEquals(esKey, optsEs.first { it.height == 720 }.audioTrackKey)

        // Requesting original English can still prefer direct progressive MP4
        val selEn = MediaSelection.selectDownloadSource(
            sources = sources,
            format = DownloadFormat.MP4,
            targetHeight = 720,
            preferredAudioTrackKey = enKey
        )
        assertNotNull(selEn)
        assertFalse(selEn!!.requiresMux)
        assertEquals("22", selEn.source.formatId)
    }

    @Test
    fun `DownloadProgressCalculator marks processing and publishing as indeterminate`() {
        val processing = DownloadProgressCalculator.compute(
            status = "processing",
            isMux = true,
            videoBytes = 1000L,
            videoTotal = 1000L,
            audioBytes = 200L,
            audioTotal = 200L
        )
        assertTrue(processing.indeterminate)
        assertEquals(1200L, processing.bytes)
        assertEquals(1200L, processing.total)

        val publishing = DownloadProgressCalculator.compute(
            status = "publishing",
            isMux = false,
            videoBytes = 1000L,
            videoTotal = 1000L,
            audioBytes = 0L,
            audioTotal = -1L
        )
        assertTrue(publishing.indeterminate)
    }

    @Test
    fun `DownloadTransferMetrics resets speed on phase change and DownloadStore advances mux-av live progress`() {
        var now = 1_000L
        val metrics = DownloadTransferMetrics(clockMs = { now })

        metrics.recordStreamBytes(
            jobId = 7,
            phase = "video",
            videoBytes = 0L,
            videoTotal = 1000L,
            audioBytes = 0L,
            audioTotal = 500L,
            combinedBytes = 0L,
            combinedTotal = 1500L
        )
        now = 2_000L
        metrics.recordStreamBytes(
            jobId = 7,
            phase = "video",
            videoBytes = 750L,
            videoTotal = 1000L,
            audioBytes = 0L,
            audioTotal = 500L,
            combinedBytes = 750L,
            combinedTotal = 1500L
        )
        val videoSnap = metrics.snapshot(7)!!
        assertEquals(750L, videoSnap.speedBytesPerSec)
        assertTrue(videoSnap.hasStreamSnapshot)

        // Switching to audio resets old video speed immediately
        now = 2_100L
        metrics.recordStreamBytes(
            jobId = 7,
            phase = "audio",
            videoBytes = 1000L,
            videoTotal = 1000L,
            audioBytes = 200L,
            audioTotal = 500L,
            combinedBytes = 1200L,
            combinedTotal = 1500L
        )
        val audioSnap = metrics.snapshot(7)!!
        assertEquals(0L, audioSnap.speedBytesPerSec)
        assertEquals("audio", audioSnap.phase)

        // Verify DownloadStore.snapshot advances mux-av progress smoothly beyond SQLite checkpoint (0.5 vs 0.8)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = DownloadStore(context)
        val row = DownloadRow(
            id = 7,
            name = "vid7_720p_en.mp4",
            data = JSONObject().apply {
                put("videoId", "vid777")
                put("processing", "mux-av")
                put("catalogue", JSONObject().put("title", "Mux Video"))
            },
            status = "downloading",
            checkpoint = TransferCheckpoint(bytes = 750L, total = 1000L),
            audioCheckpoint = TransferCheckpoint(bytes = 0L, total = 500L),
            run = "run-7",
            failures = 0,
            nextRetry = 0L,
            error = null,
            outputSize = 0L
        )
        val liveItem = store.snapshot(row, audioSnap)
        assertEquals(1200L, liveItem.bytes)
        assertEquals(1500L, liveItem.total)
        assertEquals(0.8f, liveItem.progress, 0.001f)
        store.close()
    }

    @Test
    fun `suggestQualifiedFileName disambiguates fps and formatId when provided`() {
        val f30 = DownloadRepository.suggestQualifiedFileName("abc123XYZ", "mp4", height = 1080, audioLang = "en", fps = 30, formatId = "137")
        val f60 = DownloadRepository.suggestQualifiedFileName("abc123XYZ", "mp4", height = 1080, audioLang = "en", fps = 60, formatId = "299")
        assertEquals("abc123XYZ_1080p_f137_en.mp4", f30)
        assertEquals("abc123XYZ_1080p60_f299_en.mp4", f60)
        assertNotEquals(f30, f60)
    }

    @Test
    fun `NativeDownloads pauseAll, clearQueue, renameDisplayTitle, updateHasCaptions and replaceSource respect publishing and metadata`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val native = NativeDownloads.get(context)
        native.clearAll()

        fun insertJob(videoId: String, name: String, status: String): DownloadRow {
            val row = native.store.insert(
                name,
                JSONObject().apply {
                    put("videoId", videoId)
                    put("fileName", name)
                    put("uri", "https://rr1.googlevideo.com/videoplayback?id=$videoId")
                    put("expectedMimeType", "video/mp4")
                    put("catalogue", JSONObject().apply {
                        put("title", "Title $videoId")
                        put("format", "mp4")
                        put("resolutionHeight", 1080)
                        put("audioLanguage", "es")
                    })
                }
            )
            native.store.state(row.id, status)
            return requireNotNull(native.store.row(row.id))
        }

        val queued = insertJob("vid0001", "vid0001_1080p_es.mp4", "queued")
        val publishing = insertJob("vid0002", "vid0002_720p_en.mp4", "publishing")
        val completed = insertJob("vid0003", "vid0003_720p_en.mp4", "completed").also { row ->
            val outFile = native.store.output(row)
            outFile.writeBytes(byteArrayOf(0, 0, 0, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte()))
            native.store.update(
                row.id,
                android.content.ContentValues().apply { put("outputSize", outFile.length()) }
            )
        }
        val failed = insertJob("vid0004", "vid0004_1080p_es.mp4", "needs-source")

        // pauseAll must pause queued + needs-source? (only PAUSABLE_STATUSES -> queued) and skip publishing/completed
        val pausedCount = native.pauseAll()
        assertEquals(1, pausedCount)
        assertEquals("paused", native.store.row(queued.id)?.status)
        assertEquals("publishing", native.store.row(publishing.id)?.status)
        assertEquals("completed", native.store.row(completed.id)?.status)

        // renameDisplayTitle updates effectiveTitle and rejects blank names
        assertFalse(native.renameDisplayTitle(queued.id, "   "))
        assertTrue(native.renameDisplayTitle(queued.id, "My Custom Name"))
        val renamedSnap = native.store.snapshot(requireNotNull(native.store.row(queued.id)))
        assertEquals("My Custom Name", renamedSnap.effectiveTitle)

        // updateHasCaptions sets flag for matching videoId only
        assertEquals(1, native.updateHasCaptions("vid0001", true))
        assertTrue(native.store.snapshot(requireNotNull(native.store.row(queued.id))).hasCaptions)
        assertFalse(native.store.snapshot(requireNotNull(native.store.row(completed.id))).hasCaptions)

        // replaceSource updates fallback catalogue metadata fields
        native.replaceSource(
            id = failed.id,
            source = mapOf(
                "uri" to "https://rr2.googlevideo.com/videoplayback?id=vid0004_720",
                "expectedMimeType" to "video/mp4",
                "processing" to null
            ),
            userInitiated = false,
            catalogueUpdates = mapOf(
                "resolutionHeight" to 720,
                "audioLanguage" to "en",
                "audioTrackKey" to "en:orig",
                "targetFormatId" to "22"
            )
        )
        val recoveredSnap = native.store.snapshot(requireNotNull(native.store.row(failed.id)))
        assertEquals("queued", recoveredSnap.status)
        assertEquals(720, recoveredSnap.resolutionHeight)
        assertEquals("en", recoveredSnap.audioLanguage)
        assertEquals("en:orig", recoveredSnap.audioTrackKey)
        assertEquals("22", recoveredSnap.targetFormatId)

        // clearQueue removes paused + queued(recovered) while keeping publishing + completed
        val clearedCount = native.clearQueue()
        assertEquals(2, clearedCount)
        assertNull(native.store.row(queued.id))
        assertNull(native.store.row(failed.id))
        assertNotNull(native.store.row(publishing.id))
        assertNotNull(native.store.row(completed.id))

        native.clearAll()
    }
}
