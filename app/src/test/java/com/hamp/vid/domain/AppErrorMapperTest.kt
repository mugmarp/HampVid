package com.hamp.vid.domain

import com.hamp.vid.data.AppErrorMapper
import com.hamp.vid.data.account.YouTubeApiException
import com.hamp.vid.data.account.YouTubeAuthExpiredException
import com.hamp.vid.data.cloud.FirestoreFailureException
import com.hamp.vid.data.cloud.OperationType
import com.hamp.vid.data.innertube.InnerTubeAttemptFailure
import com.hamp.vid.data.innertube.InnerTubeCascadeException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class AppErrorMapperTest {

    @Test
    fun `innerTube bot verification cascade maps to friendly download message and keeps details`() {
        val cascade = InnerTubeCascadeException(
            endpoint = "player",
            attempts = listOf(
                InnerTubeAttemptFailure("VISIONOS", "(UNPLAYABLE): Sign in to confirm you're not a bot", playabilityStatus = "UNPLAYABLE"),
                InnerTubeAttemptFailure("MWEB", "(LOGIN_REQUIRED): Sign in to confirm you're not a bot", playabilityStatus = "LOGIN_REQUIRED"),
                InnerTubeAttemptFailure("BOTGUARD", "webview: Skipped headless WebView on virtual/emulator environment. | rhino: TypeError: Cannot find function call in object 123.")
            )
        )

        val mapped = AppErrorMapper.from(cascade, context = ErrorContext.DOWNLOAD_FORMATS, isDebug = false)

        assertEquals(ErrorCategory.VERIFICATION, mapped.category)
        assertEquals("YouTube asked to verify this request", mapped.title)
        assertFalse(mapped.message.contains("VISIONOS"))
        assertFalse(mapped.message.contains("rhino"))
        assertTrue(mapped.hasTechnicalDetails)
        assertTrue(mapped.technicalDetails.orEmpty().contains("VISIONOS"))
        assertTrue(mapped.technicalDetails.orEmpty().contains("TypeError"))
    }

    @Test
    fun `youtube api quota and permission errors map cleanly`() {
        val quota = YouTubeApiException(403, "quotaExceeded", "Quota exceeded")
        val quotaMapped = AppErrorMapper.from(quota, context = ErrorContext.YOUTUBE_SYNC, isDebug = false)
        assertEquals(ErrorCategory.QUOTA, quotaMapped.category)
        assertEquals("HTTP 403 · quotaExceeded", quotaMapped.rawCode)

        val perms = YouTubeApiException(403, "insufficientPermissions", "Insufficient perms")
        val permsMapped = AppErrorMapper.from(perms, context = ErrorContext.YOUTUBE_SYNC, isDebug = false)
        assertEquals(ErrorCategory.PERMISSION, permsMapped.category)
        assertEquals("Authorize", permsMapped.actionLabel)

        val expired = YouTubeAuthExpiredException("Session expired")
        val expiredMapped = AppErrorMapper.from(expired, context = ErrorContext.YOUTUBE_SYNC, isDebug = false)
        assertEquals(ErrorCategory.AUTH, expiredMapped.category)
    }

    @Test
    fun `raw firestore json string never leaks json syntax into user message`() {
        val rawJson = """{"error":"PERMISSION_DENIED: Missing or insufficient permissions.","operationType":"write","path":"users/abc123","authInfo":{"userId":"abc123","email":"mark@example.com"}}"""

        val mapped = AppErrorMapper.fromMessage(rawJson, context = ErrorContext.CLOUD_SYNC, isDebug = false)

        assertEquals(ErrorCategory.PERMISSION, mapped.category)
        assertFalse(mapped.title.contains("{"))
        assertFalse(mapped.message.contains("{"))
        assertFalse(mapped.message.contains("PERMISSION_DENIED"))
        val details = mapped.technicalDetails.orEmpty()
        assertFalse(details.contains("mark@example.com"))
        assertFalse(details.contains("abc123"))
        assertTrue(details.contains("[redacted]"))
    }

    @Test
    fun `firestore failure exception preserves friendly copy and redacts in release`() {
        val failure = FirestoreFailureException(
            userMessage = "Couldn’t reach Cloud Backup right now.",
            errorCode = "UNAVAILABLE",
            operation = OperationType.WRITE,
            path = "users/u1/playlists/p1",
            technicalJson = """{"error":"UNAVAILABLE","authInfo":{"email":"user@example.com","userId":"u1"}}"""
        )

        val mapped = AppErrorMapper.from(failure, context = ErrorContext.CLOUD_SYNC, isDebug = false)
        assertEquals(ErrorCategory.NETWORK, mapped.category)
        assertEquals("UNAVAILABLE", mapped.rawCode)
        assertFalse(mapped.technicalDetails.orEmpty().contains("user@example.com"))
    }

    @Test
    fun `network exceptions map to clear network messages`() {
        val offline = AppErrorMapper.from(UnknownHostException("youtubei.googleapis.com"), isDebug = false)
        assertEquals(ErrorCategory.NETWORK, offline.category)
        assertEquals("No internet connection", offline.title)

        val timeout = AppErrorMapper.from(SocketTimeoutException("timeout"), isDebug = false)
        assertEquals(ErrorCategory.NETWORK, timeout.category)
        assertEquals("Request timed out", timeout.title)
    }

    @Test
    fun `redactor strips tokens and query secrets even in debug mode`() {
        val raw = "GET https://example.com/api?key=SECRET123&po_token=TOK456&uid=USER789 Authorization: Bearer abcdefghijklmnop"
        val debugSafe = AppErrorRedactor.sanitize(raw, redactSensitive = false)
        assertFalse(debugSafe.contains("SECRET123"))
        assertFalse(debugSafe.contains("TOK456"))
        assertFalse(debugSafe.contains("USER789"))
        assertFalse(debugSafe.contains("abcdefghijklmnop"))
        assertNotNull(debugSafe)
    }

    @Test
    fun `cascade exception deduplicates status tag and maps http 400 and cancelled sign-in`() {
        val cascade = InnerTubeCascadeException(
            endpoint = "player",
            attempts = listOf(
                InnerTubeAttemptFailure("VISIONOS", "(UNPLAYABLE): Sign in to confirm you're not a bot", playabilityStatus = "UNPLAYABLE")
            )
        )
        assertTrue(cascade.message.orEmpty().contains("VISIONOS [UNPLAYABLE]: Sign in"))
        assertFalse(cascade.message.orEmpty().contains("[UNPLAYABLE] (UNPLAYABLE)"))

        val http400 = AppErrorMapper.fromMessage("VISIONOS [HTTP 400] YouTube player request failed", context = ErrorContext.DOWNLOAD_FORMATS, isDebug = false)
        assertEquals("HTTP 400", http400.rawCode)

        val cancelled = AppErrorMapper.fromMessage("Sign-in cancelled by user", context = ErrorContext.AUTH, isDebug = false)
        assertEquals("Sign-in cancelled", cancelled.title)
        assertFalse(cancelled.hasTechnicalDetails)
    }
}
