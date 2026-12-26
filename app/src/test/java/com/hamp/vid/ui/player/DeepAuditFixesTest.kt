package com.hamp.vid.ui.player

import com.hamp.vid.data.AppErrorMapper
import com.hamp.vid.data.GitHubReleaseClient
import com.hamp.vid.data.GitHubReleaseFetchResult
import com.hamp.vid.data.account.GoogleAuthState
import com.hamp.vid.data.account.YouTubeApiException
import com.hamp.vid.domain.AppUpdateState
import com.hamp.vid.domain.ErrorCategory
import com.hamp.vid.domain.ErrorContext
import com.hamp.vid.domain.UserFacingError
import com.hamp.vid.ui.profile.ClearAllDataState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DeepAuditFixesTest {

    @Test
    fun `player ui state exposes structured error detail fields defaulting to null`() {
        val state = PlayerUiState(
            videoId = "vid12345678",
            title = "Demo",
            channel = "Channel",
            thumbnail = "",
            offlineOnly = false
        )
        assertNull(state.detailsErrorDetail)
        assertNull(state.playbackErrorDetail)
        assertNull(state.captionErrorDetail)
        assertNull(state.relatedErrorDetail)
        assertNull(state.commentsErrorDetail)
        assertNull(state.commentsPageErrorDetail)

        val detail = UserFacingError(
            title = "Couldn’t load comments",
            message = "Temporary error.",
            category = ErrorCategory.NETWORK,
            technicalDetails = "SocketTimeoutException"
        )
        val populated = state.copy(
            detailsError = detail.message,
            detailsErrorDetail = detail,
            playbackError = detail.message,
            playbackErrorDetail = detail,
            captionError = detail.message,
            captionErrorDetail = detail,
            relatedError = detail.message,
            relatedErrorDetail = detail,
            commentsError = detail.message,
            commentsErrorDetail = detail,
            commentsPageError = detail.message,
            commentsPageErrorDetail = detail
        )
        assertEquals(detail, populated.detailsErrorDetail)
        assertEquals(detail, populated.playbackErrorDetail)
        assertEquals(detail, populated.captionErrorDetail)
        assertEquals(detail, populated.relatedErrorDetail)
        assertEquals(detail, populated.commentsErrorDetail)
        assertEquals(detail, populated.commentsPageErrorDetail)
    }

    @Test
    fun `github release parse failures attach structured user facing errors`() {
        val notJson = GitHubReleaseClient.parseLatestReleaseJson("<html>502</html>")
        assertTrue(notJson is GitHubReleaseFetchResult.Failed)
        val notJsonFailed = notJson as GitHubReleaseFetchResult.Failed
        assertNotNull(notJsonFailed.errorDetail)
        assertTrue(notJsonFailed.errorDetail?.isRetryable == true)

        val nonSemVer = GitHubReleaseClient.parseLatestReleaseJson("""{"tag_name":"nightly-build"}""")
        assertTrue(nonSemVer is GitHubReleaseFetchResult.Failed)
        val nonSemVerFailed = nonSemVer as GitHubReleaseFetchResult.Failed
        assertNotNull(nonSemVerFailed.errorDetail)
        assertEquals("nightly-build", nonSemVerFailed.errorDetail?.rawCode)
        assertFalse(nonSemVerFailed.errorDetail?.isRetryable == true)

        val malformed = GitHubReleaseClient.parseLatestReleaseJson("{not valid json")
        assertTrue(malformed is GitHubReleaseFetchResult.Failed)
        val malformedFailed = malformed as GitHubReleaseFetchResult.Failed
        assertNotNull(malformedFailed.errorDetail)
    }

    @Test
    fun `app update, cloud delete, and google auth states preserve optional structured error detail`() {
        val detail = UserFacingError(
            title = "Couldn’t reach Cloud Backup",
            message = "Try again when you’re online.",
            category = ErrorCategory.NETWORK,
            rawCode = "UNAVAILABLE",
            technicalDetails = "Firestore status UNAVAILABLE"
        )

        val legacyUpdateErr = AppUpdateState.Error("Offline")
        assertNull(legacyUpdateErr.errorDetail)
        val richUpdateErr = AppUpdateState.Error(detail.message, detail)
        assertEquals(detail, richUpdateErr.errorDetail)

        val legacyCloudDelete = ClearAllDataState.CloudDeleteFailed("Failed")
        assertNull(legacyCloudDelete.errorDetail)
        val richCloudDelete = ClearAllDataState.CloudDeleteFailed(detail.message, detail)
        assertEquals(detail, richCloudDelete.errorDetail)

        val defaultAuth = GoogleAuthState()
        assertNull(defaultAuth.errorDetail)
        val richAuth = defaultAuth.copy(errorMessage = detail.message, errorDetail = detail)
        assertEquals(detail, richAuth.errorDetail)
    }

    @Test
    fun `liked videos quota failure maps to quota category without leaking raw reason in message`() {
        val apiError = YouTubeApiException(
            code = 403,
            reason = "quotaExceeded",
            message = "The request cannot be completed because you have exceeded your quota."
        )
        val mapped = AppErrorMapper.from(apiError, context = ErrorContext.YOUTUBE_SYNC, isDebug = false)
        assertEquals(ErrorCategory.QUOTA, mapped.category)
        assertFalse(mapped.message.contains("quotaExceeded"))
    }
}
