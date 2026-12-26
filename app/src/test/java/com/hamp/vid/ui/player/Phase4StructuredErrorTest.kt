package com.hamp.vid.ui.player

import com.hamp.vid.data.AppErrorMapper
import com.hamp.vid.data.account.YouTubeApiException
import com.hamp.vid.data.innertube.InnerTubeAttemptFailure
import com.hamp.vid.data.innertube.InnerTubeCascadeException
import com.hamp.vid.domain.DownloadFormat
import com.hamp.vid.domain.ErrorCategory
import com.hamp.vid.domain.ErrorContext
import com.hamp.vid.domain.UserFacingError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase4StructuredErrorTest {

    @Test
    fun `video and audio download errors stay isolated per tab`() {
        val videoErr = UserFacingError(
            title = "Couldn’t load video formats",
            message = "Video formats failed.",
            category = ErrorCategory.VERIFICATION,
            rawCode = "UNPLAYABLE",
            technicalDetails = "VISIONOS: bot check"
        )
        val audioErr = UserFacingError(
            title = "Couldn’t load audio formats",
            message = "Audio formats timed out.",
            category = ErrorCategory.NETWORK,
            rawCode = "TIMEOUT",
            technicalDetails = "SocketTimeoutException"
        )

        val videoOnlyFailure = SaveOfflineSheetState(
            videoId = "vid12345",
            title = "Sample",
            channel = "Chan",
            thumbnail = "",
            downloadSourcesError = videoErr.message,
            downloadSourcesErrorDetail = videoErr,
            videoSourcesError = videoErr.message,
            videoSourcesErrorDetail = videoErr
        )
        assertEquals("Video formats failed.", videoOnlyFailure.errorFor(DownloadFormat.MP4))
        assertEquals(videoErr, videoOnlyFailure.errorDetailFor(DownloadFormat.MP4))
        assertNull(videoOnlyFailure.errorFor(DownloadFormat.AUDIO))
        assertNull(videoOnlyFailure.errorDetailFor(DownloadFormat.AUDIO))

        val bothFailed = videoOnlyFailure.copy(
            downloadSourcesError = audioErr.message,
            downloadSourcesErrorDetail = audioErr,
            audioSourcesError = audioErr.message,
            audioSourcesErrorDetail = audioErr
        )
        assertEquals(videoErr, bothFailed.errorDetailFor(DownloadFormat.MP4))
        assertEquals(audioErr, bothFailed.errorDetailFor(DownloadFormat.AUDIO))

        val audioRecovered = bothFailed.copy(
            audioSourcesError = null,
            audioSourcesErrorDetail = null
        )
        assertEquals(videoErr, audioRecovered.errorDetailFor(DownloadFormat.MP4))
        assertNull(audioRecovered.errorDetailFor(DownloadFormat.AUDIO))
    }

    @Test
    fun `legacy downloadSourcesError still falls back when per-tab fields are unset`() {
        val legacy = SaveOfflineSheetState(
            videoId = "vid12345",
            title = "Sample",
            channel = "Chan",
            thumbnail = "",
            downloadSourcesError = "Temporary failure"
        )
        assertEquals("Temporary failure", legacy.errorFor(DownloadFormat.MP4))
        assertEquals("Temporary failure", legacy.errorFor(DownloadFormat.AUDIO))
    }

    @Test
    fun `toSaveOfflineSheetState preserves structured per-tab errors and details`() {
        val cascade = InnerTubeCascadeException(
            endpoint = "player",
            attempts = listOf(
                InnerTubeAttemptFailure("VISIONOS", "Sign in to confirm you're not a bot", playabilityStatus = "UNPLAYABLE"),
                InnerTubeAttemptFailure("MWEB", "HTTP 403", playabilityStatus = "ERROR")
            )
        )
        val mapped = AppErrorMapper.from(cascade, context = ErrorContext.DOWNLOAD_FORMATS, isDebug = false)

        val playerState = PlayerUiState(
            videoId = "vid12345",
            title = "Demo",
            channel = "Channel",
            thumbnail = "",
            offlineOnly = false,
            downloadSourcesError = mapped.message,
            downloadSourcesErrorDetail = mapped,
            videoSourcesError = mapped.message,
            videoSourcesErrorDetail = mapped
        )

        val sheetState = playerState.toSaveOfflineSheetState()
        assertEquals(mapped, sheetState.errorDetailFor(DownloadFormat.MP4))
        assertNull(sheetState.errorDetailFor(DownloadFormat.AUDIO))
        assertTrue(sheetState.errorDetailFor(DownloadFormat.MP4)?.technicalDetails.orEmpty().contains("VISIONOS"))
        assertTrue(sheetState.errorDetailFor(DownloadFormat.MP4)?.technicalDetails.orEmpty().contains("MWEB"))
    }

    @Test
    fun `feedback event and YouTubeApiException preserve structured details`() {
        val apiError = YouTubeApiException(
            code = 403,
            reason = "quotaExceeded",
            message = "Daily quota exceeded",
            rawBody = """{"error":{"code":403,"message":"Daily quota exceeded"}}"""
        )
        val mapped = AppErrorMapper.from(apiError, context = ErrorContext.RATING, isDebug = false)
        val event = DownloadFeedbackEvent(message = mapped.message, errorDetail = mapped)

        assertNotNull(event.errorDetail)
        assertEquals(ErrorCategory.QUOTA, event.errorDetail?.category)
        assertEquals("HTTP 403 · quotaExceeded", event.errorDetail?.rawCode)
        assertTrue(event.errorDetail?.technicalDetails.orEmpty().contains("Daily quota exceeded"))
    }
}
