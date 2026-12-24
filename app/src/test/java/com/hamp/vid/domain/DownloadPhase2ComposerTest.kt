package com.hamp.vid.domain

import com.hamp.vid.data.db.OfflineExtrasCodec
import com.hamp.vid.data.download.DownloadRepository
import com.hamp.vid.data.download.OfflineDownloadItem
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
class DownloadPhase2ComposerTest {

    private fun sampleAudio(
        formatId: String,
        bitrate: Long,
        lang: String,
        displayName: String,
        isOriginal: Boolean,
        container: MediaContainer = MediaContainer.MP4,
        mimeType: String = "audio/mp4",
        codecs: List<String> = listOf("mp4a.40.2"),
        expiresAt: Long? = null
    ) = PlaybackSource(
        uri = "https://rr1.googlevideo.com/videoplayback?itag=$formatId&lang=$lang",
        contentType = ContentType.AUDIO,
        qualityLabel = "${bitrate / 1000}kbps",
        formatId = formatId,
        mimeType = mimeType,
        codecs = codecs,
        container = container,
        bitrate = bitrate,
        approxDurationMs = 120_000L,
        expiresAt = expiresAt,
        isOriginalAudio = isOriginal,
        audioLanguage = lang,
        audioTrackDisplayName = displayName
    )

    private fun sampleProgressiveMp4(
        formatId: String = "18",
        height: Int = 360,
        contentLength: String? = "5242880",
        bitrate: Long = 500_000L,
        expiresAt: Long? = null
    ) = PlaybackSource(
        uri = "https://rr1.googlevideo.com/videoplayback?itag=$formatId",
        contentType = ContentType.PROGRESSIVE,
        qualityLabel = "${height}p",
        formatId = formatId,
        mimeType = "video/mp4",
        codecs = listOf("avc1.42001E", "mp4a.40.2"),
        container = MediaContainer.MP4,
        bitrate = bitrate,
        height = height,
        contentLength = contentLength,
        approxDurationMs = 120_000L,
        expiresAt = expiresAt
    )

    private fun sampleDownloadItem(
        id: Int = 1,
        fileName: String = "video_720p_en.mp4",
        format: String = DownloadFormat.MP4.key,
        status: String = "completed",
        resolutionHeight: Int? = 720,
        audioBitrateKbps: Int? = null,
        audioLanguage: String? = "en",
        audioTrackKey: String? = "en:orig"
    ) = OfflineDownloadItem(
        id = id,
        fileName = fileName,
        videoId = "vid123",
        title = "Sample Video",
        channel = "Hamp Channel",
        thumbnail = "https://example.com/thumb.jpg",
        duration = "2:00",
        format = format,
        mimeType = if (format == DownloadFormat.AUDIO.key) "audio/mp4" else "video/mp4",
        status = status,
        progress = if (status == "completed") 1f else 0.4f,
        bytes = 1024L,
        total = 2048L,
        sizeBytes = 2048L,
        uri = "file:///tmp/$fileName",
        error = null,
        nextRetryAt = 0L,
        processing = false,
        resolutionHeight = resolutionHeight,
        audioBitrateKbps = audioBitrateKbps,
        audioLanguage = audioLanguage,
        audioTrackKey = audioTrackKey
    )

    @Test
    fun `buildDownloadAudioTrackOptions filters to fresh muxable MP4 tracks for MP4 and retains WebM Opus for AUDIO`() {
        val now = 1_000_000L
        val enM4a = sampleAudio("140_en", 128_000L, "en", "English", isOriginal = true, expiresAt = now + 60_000L)
        val esWebm = sampleAudio(
            "251_es", 160_000L, "es", "Spanish", isOriginal = false,
            container = MediaContainer.WEBM, mimeType = "audio/webm", codecs = listOf("opus"),
            expiresAt = now + 60_000L
        )
        val frExpiredM4a = sampleAudio("140_fr", 128_000L, "fr", "French", isOriginal = false, expiresAt = now - 1_000L)
        val deOpusInMp4 = sampleAudio(
            "140_de", 128_000L, "de", "German", isOriginal = false,
            container = MediaContainer.MP4, mimeType = "audio/mp4", codecs = listOf("opus"),
            expiresAt = now + 60_000L
        )

        val sources = listOf(enM4a, esWebm, frExpiredM4a, deOpusInMp4)

        val mp4Tracks = MediaSelection.buildDownloadAudioTrackOptions(sources, DownloadFormat.MP4, now = now)
        assertEquals(1, mp4Tracks.size)
        assertEquals("en", mp4Tracks.first().languageCode)

        val audioTracks = MediaSelection.buildDownloadAudioTrackOptions(sources, DownloadFormat.AUDIO, now = now)
        assertEquals(3, audioTracks.size)
        val langs = audioTracks.map { it.languageCode }.toSet()
        assertEquals(setOf("en", "es", "de"), langs)
    }

    @Test
    fun `buildAudioExtractFallbackOption returns null when direct audio exists and fallback when only progressive MP4 exists`() {
        val now = 1_000_000L
        val prog = sampleProgressiveMp4(contentLength = "8388608", expiresAt = now + 60_000L)
        val directAudio = sampleAudio("140_en", 128_000L, "en", "English", isOriginal = true, expiresAt = now + 60_000L)

        assertNull(DownloadComposerLogic.buildAudioExtractFallbackOption(listOf(prog, directAudio), 120, now))

        val fallback = DownloadComposerLogic.buildAudioExtractFallbackOption(listOf(prog), 120, now)
        assertNotNull(fallback)
        assertEquals(DownloadComposerLogic.EXTRACT_FALLBACK_OPTION_ID, fallback!!.id)
        assertEquals(DownloadFormat.AUDIO, fallback.format)
        assertEquals("m4a", fallback.extension)
        assertEquals("AAC", fallback.codecBadge)
        assertEquals("18", fallback.formatId)
        assertNull(fallback.estimatedBytes)
        assertFalse(fallback.isEstimatedSize)
    }

    @Test
    fun `findMatchingDownload matches format tier extension and audio track while ignoring cancelled items`() {
        val mp4Option = DownloadFormatOption(
            id = "mp4_720",
            format = DownloadFormat.MP4,
            label = "720p",
            detail = "H.264 · MP4",
            codecBadge = "H.264",
            extension = "mp4",
            mimeType = "video/mp4",
            height = 720,
            requiresMux = true,
            audioTrackKey = "es:dub"
        )
        val cancelledMatch = sampleDownloadItem(
            id = 1, fileName = "v_720p_es.mp4", status = "cancelled",
            resolutionHeight = 720, audioLanguage = "es", audioTrackKey = "es:dub"
        )
        val englishMatch = sampleDownloadItem(
            id = 2, fileName = "v_720p_en.mp4", status = "completed",
            resolutionHeight = 720, audioLanguage = "en", audioTrackKey = "en:orig"
        )
        val spanishMatch = sampleDownloadItem(
            id = 3, fileName = "v_720p_es.mp4", status = "paused",
            resolutionHeight = 720, audioLanguage = "es", audioTrackKey = "es:dub"
        )

        val matched = DownloadComposerLogic.findMatchingDownload(
            option = mp4Option,
            downloadsForVideo = listOf(cancelledMatch, englishMatch, spanishMatch),
            selectedAudioTrackKey = "es:dub"
        )
        assertNotNull(matched)
        assertEquals(3, matched!!.id)

        val audioOption = DownloadFormatOption(
            id = "aud_128",
            format = DownloadFormat.AUDIO,
            label = "128 kbps",
            detail = "AAC · M4A",
            codecBadge = "AAC",
            extension = "m4a",
            mimeType = "audio/mp4",
            audioBitrateKbps = 128,
            audioTrackKey = "en:orig"
        )
        val webmItem = sampleDownloadItem(
            id = 4, fileName = "a_128k_en.webm", format = DownloadFormat.AUDIO.key,
            resolutionHeight = null, audioBitrateKbps = 128, audioLanguage = "en", audioTrackKey = "en:orig"
        )
        val m4aItem = sampleDownloadItem(
            id = 5, fileName = "a_128k_en.m4a", format = DownloadFormat.AUDIO.key,
            resolutionHeight = null, audioBitrateKbps = 132, audioLanguage = "en", audioTrackKey = "en:orig"
        )

        val matchedAudio = DownloadComposerLogic.findMatchingDownload(
            option = audioOption,
            downloadsForVideo = listOf(webmItem, m4aItem),
            selectedAudioTrackKey = "en:orig"
        )
        assertNotNull(matchedAudio)
        assertEquals(5, matchedAudio!!.id)
    }

    @Test
    fun `formatBytesHuman handles exact estimated units and empty values`() {
        assertNull(DownloadComposerLogic.formatBytesHuman(null))
        assertNull(DownloadComposerLogic.formatBytesHuman(0L))
        assertNull(DownloadComposerLogic.formatBytesHuman(-10L))
        assertEquals("512 B", DownloadComposerLogic.formatBytesHuman(512L))
        assertEquals("~2 KB", DownloadComposerLogic.formatBytesHuman(2048L, isEstimated = true))
        assertEquals("1.5 MB", DownloadComposerLogic.formatBytesHuman((1.5 * 1024 * 1024).toLong()))
        assertEquals("~2.25 GB", DownloadComposerLogic.formatBytesHuman((2.25 * 1024 * 1024 * 1024).toLong(), isEstimated = true))
    }

    @Test
    fun `formatDownloadBadge and formatMatchBadgeLabel format concise user labels`() {
        val videoItem = sampleDownloadItem(fileName = "v.mp4", resolutionHeight = 1080, audioLanguage = "en-US")
        assertEquals("1080p · MP4 · EN", DownloadComposerLogic.formatDownloadBadge(videoItem))

        val audioItem = sampleDownloadItem(
            fileName = "a.webm", format = DownloadFormat.AUDIO.key,
            resolutionHeight = null, audioBitrateKbps = 160, audioLanguage = "es"
        )
        assertEquals("160 kbps · WEBM · ES", DownloadComposerLogic.formatDownloadBadge(audioItem))

        assertEquals("Saved", DownloadComposerLogic.formatMatchBadgeLabel("completed"))
        assertEquals("Saving", DownloadComposerLogic.formatMatchBadgeLabel("downloading"))
        assertEquals("Saving", DownloadComposerLogic.formatMatchBadgeLabel("processing"))
        assertEquals("Saving", DownloadComposerLogic.formatMatchBadgeLabel("publishing"))
        assertEquals("Queued", DownloadComposerLogic.formatMatchBadgeLabel("queued"))
        assertEquals("Queued", DownloadComposerLogic.formatMatchBadgeLabel("retrying"))
        assertEquals("Waiting", DownloadComposerLogic.formatMatchBadgeLabel("waiting-network"))
        assertEquals("Paused", DownloadComposerLogic.formatMatchBadgeLabel("paused"))
        assertEquals("Retry", DownloadComposerLogic.formatMatchBadgeLabel("failed"))
        assertEquals("Retry", DownloadComposerLogic.formatMatchBadgeLabel("needs-source"))
    }

    @Test
    fun `mergeOfflineExtras preserves existing comments and captions when second format opts out and deduplicates added tracks`() {
        val existingComment = LiveComment("c1", "Alice", "https://example.com/a", "Nice!", "1d ago", 5L, "")
        val enTrack = CaptionTrack("tr_en", "en", "English", false, "https://example.com/en")
        val esTrack = CaptionTrack("tr_es", "es", "Spanish", false, "https://example.com/es")
        val enCues = listOf(CaptionCue(0.0, 2.0, "Hello"))
        val esCues = listOf(CaptionCue(0.0, 2.0, "Hola"))

        val existingCommentsJson = OfflineExtrasCodec.encodeComments(listOf(existingComment))
        val existingCaptionsJson = OfflineExtrasCodec.encodeCaptions(listOf(enTrack), mapOf("tr_en" to enCues))

        // Second format disables both comments and captions -> must preserve first format's extras
        val preserved = DownloadComposerLogic.mergeOfflineExtras(
            existingCommentsJson = existingCommentsJson,
            existingCommentCount = 42L,
            existingCommentsDisabled = false,
            existingCaptionsJson = existingCaptionsJson,
            existingCaptionsLang = "en",
            newComments = emptyList(),
            newCommentCount = null,
            newCommentsDisabled = false,
            saveComments = false,
            newCaptionTracks = emptyList(),
            newCaptionCues = emptyMap(),
            includeCaptions = false
        )
        assertEquals(1, OfflineExtrasCodec.decodeComments(preserved.commentsJson).size)
        assertEquals(42L, preserved.commentCount)
        assertEquals(listOf("tr_en"), preserved.captions.tracks.map { it.id })
        assertEquals("en", preserved.captionsLang)

        // Third format adds Spanish while also listing English -> must keep both without duplicating English
        val added = DownloadComposerLogic.mergeOfflineExtras(
            existingCommentsJson = preserved.commentsJson,
            existingCommentCount = preserved.commentCount,
            existingCommentsDisabled = preserved.commentsDisabled,
            existingCaptionsJson = preserved.captionsJson,
            existingCaptionsLang = preserved.captionsLang,
            newComments = emptyList(),
            newCommentCount = null,
            newCommentsDisabled = false,
            saveComments = false,
            newCaptionTracks = listOf(enTrack, esTrack),
            newCaptionCues = mapOf("tr_en" to enCues, "tr_es" to esCues),
            includeCaptions = true
        )
        assertEquals(listOf("tr_en", "tr_es"), added.captions.tracks.map { it.id })
        assertEquals(2, added.captions.cuesByTrackId.size)
        assertEquals("en", added.captionsLang)
    }

    @Test
    fun `findMatchingDownload keeps orig and desc distinct and ignores track selector for progressive MP4`() {
        val enDescOption = DownloadFormatOption(
            id = "mp4_720_desc",
            format = DownloadFormat.MP4,
            label = "720p",
            detail = "H.264 · Muxed",
            codecBadge = "H.264",
            extension = "mp4",
            mimeType = "video/mp4",
            height = 720,
            requiresMux = true,
            audioTrackKey = "en:desc"
        )
        val enOrigSaved = sampleDownloadItem(
            id = 10, fileName = "v_720p_f136_en.mp4", status = "completed",
            resolutionHeight = 720, audioLanguage = "en", audioTrackKey = "en:orig"
        )
        assertNull(DownloadComposerLogic.findMatchingDownload(enDescOption, listOf(enOrigSaved), "en:desc"))

        val progOption = DownloadFormatOption(
            id = "mp4_360_prog",
            format = DownloadFormat.MP4,
            label = "360p",
            detail = "H.264 · Direct",
            codecBadge = "H.264",
            extension = "mp4",
            mimeType = "video/mp4",
            height = 360,
            requiresMux = false,
            audioTrackKey = null
        )
        val progSaved = sampleDownloadItem(
            id = 11, fileName = "v_360p_f18_en.mp4", status = "completed",
            resolutionHeight = 360, audioLanguage = "en", audioTrackKey = "en:orig"
        )
        assertEquals(11, DownloadComposerLogic.findMatchingDownload(progOption, listOf(progSaved), "es:dub")?.id)
    }

    @Test
    fun `findMatchingDownload does not match direct bitrate M4A against extract fallback option`() {
        val fallbackOption = DownloadFormatOption(
            id = DownloadComposerLogic.EXTRACT_FALLBACK_OPTION_ID,
            format = DownloadFormat.AUDIO,
            label = "AAC Audio",
            detail = "Extracts AAC · M4A (from MP4)",
            codecBadge = "AAC",
            extension = "m4a",
            mimeType = "audio/mp4",
            formatId = "18",
            audioBitrateKbps = null
        )
        val direct128 = sampleDownloadItem(
            id = 20, fileName = "a_128k_f140_en.m4a", format = DownloadFormat.AUDIO.key,
            resolutionHeight = null, audioBitrateKbps = 128, audioLanguage = "en", audioTrackKey = "en:orig"
        ).copy(targetFormatId = "140")
        assertNull(DownloadComposerLogic.findMatchingDownload(fallbackOption, listOf(direct128), null))

        val extracted = sampleDownloadItem(
            id = 21, fileName = "a_f18_en.m4a", format = DownloadFormat.AUDIO.key,
            resolutionHeight = null, audioBitrateKbps = null, audioLanguage = "en", audioTrackKey = "en:orig"
        ).copy(targetFormatId = "18")
        assertEquals(21, DownloadComposerLogic.findMatchingDownload(fallbackOption, listOf(direct128, extracted), null)?.id)
    }

    @Test
    fun `isLowStorage, formatNativeAudioNote, badge suffixes and qualified filenames behave accurately`() {
        assertFalse(DownloadComposerLogic.isLowStorage(null, 100L))
        assertFalse(DownloadComposerLogic.isLowStorage(500L, null))
        assertFalse(DownloadComposerLogic.isLowStorage(500L, 1_000L))
        assertTrue(DownloadComposerLogic.isLowStorage(2_000L, 1_000L))

        val m4aOnly = DownloadFormatOption(
            id = "a1", format = DownloadFormat.AUDIO, label = "128 kbps",
            detail = "AAC · M4A", codecBadge = "AAC", extension = "m4a", mimeType = "audio/mp4"
        )
        val webmOnly = DownloadFormatOption(
            id = "a2", format = DownloadFormat.AUDIO, label = "160 kbps",
            detail = "Opus · WebM", codecBadge = "Opus", extension = "webm", mimeType = "audio/webm"
        )
        assertEquals(
            "Saves native M4A audio directly without lossy MP3 re-encoding.",
            DownloadComposerLogic.formatNativeAudioNote(listOf(m4aOnly))
        )
        assertEquals(
            "Saves native M4A/WebM audio directly without lossy MP3 re-encoding.",
            DownloadComposerLogic.formatNativeAudioNote(listOf(m4aOnly, webmOnly))
        )

        val descItem = sampleDownloadItem(
            fileName = "v.mp4", resolutionHeight = 720, audioLanguage = "en", audioTrackKey = "en:desc"
        )
        val dubItem = sampleDownloadItem(
            fileName = "v.mp4", resolutionHeight = 720, audioLanguage = "es", audioTrackKey = "es:dub"
        )
        assertEquals("720p · MP4 · EN (AD)", DownloadComposerLogic.formatDownloadBadge(descItem))
        assertEquals("720p · MP4 · ES (Dub)", DownloadComposerLogic.formatDownloadBadge(dubItem))

        val f30 = DownloadRepository.suggestQualifiedFileName("vid123", "mp4", height = 1080, fps = 30, formatId = "137", audioLang = "en")
        val f60 = DownloadRepository.suggestQualifiedFileName("vid123", "mp4", height = 1080, fps = 60, formatId = "299", audioLang = "en")
        assertNotEquals(f30, f60)

        val origAudio = DownloadRepository.suggestQualifiedFileName("vid123", "m4a", audioBitrateKbps = 128, formatId = "140_en", audioLang = "en")
        val descAudio = DownloadRepository.suggestQualifiedFileName("vid123", "m4a", audioBitrateKbps = 128, formatId = "140_desc", audioLang = "en")
        assertNotEquals(origAudio, descAudio)
    }
}
