package com.hamp.vid.data.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadPhase1Test {

    @Test
    fun `buildRequestHeaders does not inject Web Origin or Referer on native client URLs`() {
        val nativeClients = listOf("ANDROID_VR", "IOS", "ANDROID", "ANDROID_EMBEDDED_PLAYER")
        for (client in nativeClients) {
            val url = "https://rr1---sn-test.googlevideo.com/videoplayback?expire=1999999999&c=$client&itag=18"
            val headers = NativeDownloadService.buildRequestHeaders(
                url = url,
                storedHeaders = mapOf("User-Agent" to "com.google.android.youtube/19.0")
            )
            assertEquals("com.google.android.youtube/19.0", headers["User-Agent"])
            assertFalse("Origin must not be injected for $client", headers.containsKey("Origin"))
            assertFalse("Referer must not be injected for $client", headers.containsKey("Referer"))
        }
    }

    @Test
    fun `buildRequestHeaders supplies default Origin and Referer only for legacy web-like URLs`() {
        val webUrl = "https://rr1---sn-test.googlevideo.com/videoplayback?c=WEB&itag=18"
        val webHeaders = NativeDownloadService.buildRequestHeaders(webUrl, emptyMap())
        assertEquals("https://www.youtube.com", webHeaders["Origin"])
        assertEquals("https://www.youtube.com/", webHeaders["Referer"])

        val mwebUrl = "https://rr1---sn-test.googlevideo.com/videoplayback?c=MWEB&itag=18"
        val mwebHeaders = NativeDownloadService.buildRequestHeaders(mwebUrl, emptyMap())
        assertEquals("https://m.youtube.com", mwebHeaders["Origin"])
        assertEquals("https://m.youtube.com/", mwebHeaders["Referer"])

        val tvUrl = "https://rr1---sn-test.googlevideo.com/videoplayback?c=TVHTML5&itag=18"
        val tvHeaders = NativeDownloadService.buildRequestHeaders(tvUrl, emptyMap())
        assertEquals("https://www.youtube.com", tvHeaders["Origin"])
        assertEquals("https://www.youtube.com/", tvHeaders["Referer"])
    }

    @Test
    fun `buildRequestHeaders preserves explicit stored headers without overwriting case-insensitively`() {
        val webUrl = "https://rr1---sn-test.googlevideo.com/videoplayback?c=WEB&itag=18"
        val headers = NativeDownloadService.buildRequestHeaders(
            url = webUrl,
            storedHeaders = mapOf(
                "origin" to "https://custom.example",
                "referer" to "https://custom.example/watch"
            )
        )
        assertEquals("https://custom.example", headers["origin"])
        assertEquals("https://custom.example/watch", headers["referer"])
        assertFalse(headers.containsKey("Origin"))
        assertFalse(headers.containsKey("Referer"))
    }

    @Test
    fun `extractClientTag extracts sanitized client name without leaking secrets`() {
        val url = "https://rr1---sn-test.googlevideo.com/videoplayback?sig=SECRET_SIG&c=android_vr&lsig=SECRET"
        assertEquals("ANDROID_VR", NativeDownloadService.extractClientTag(url))
        assertNull(NativeDownloadService.extractClientTag("https://example.com/file.mp4"))
        assertNull(NativeDownloadService.extractClientTag("https://example.com/file.mp4?c=bad;value"))
        assertNull(NativeDownloadService.extractClientTag(null))
    }

    @Test
    fun `computeProgressPercent handles known, unknown, and boundary totals`() {
        assertNull(NativeDownloadService.computeProgressPercent(1024L, -1L))
        assertNull(NativeDownloadService.computeProgressPercent(0L, 0L))
        assertEquals(0, NativeDownloadService.computeProgressPercent(0L, 1000L))
        assertEquals(42, NativeDownloadService.computeProgressPercent(420L, 1000L))
        assertEquals(100, NativeDownloadService.computeProgressPercent(1500L, 1000L))
    }

    @Test
    fun `isCompatibleMime allows equivalent container variants and rejects mismatched types`() {
        assertTrue(TransferEngine.isCompatibleMime("video/mp4", "video/mp4"))
        assertTrue(TransferEngine.isCompatibleMime("audio/mp4", "video/mp4; codecs=\"mp4a.40.2\""))
        assertTrue(TransferEngine.isCompatibleMime("video/mp4", "audio/mp4"))
        assertTrue(TransferEngine.isCompatibleMime("video/webm", "audio/webm"))
        assertTrue(TransferEngine.isCompatibleMime("video/mp4", "application/octet-stream"))
        assertFalse(TransferEngine.isCompatibleMime("video/mp4", "video/webm"))
        assertFalse(TransferEngine.isCompatibleMime("audio/mp4", "text/html"))
        assertFalse(TransferEngine.isCompatibleMime("video/mp4", "application/json"))
    }

    @Test
    fun `trackedRetryJobIds keeps budget across queued and downloading and prunes completed or cancelled`() {
        fun item(id: Int, status: String) = OfflineDownloadItem(
            id = id,
            fileName = "v$id.mp4",
            videoId = "vid_$id",
            title = "Title",
            channel = "Chan",
            thumbnail = "",
            duration = null,
            format = "mp4",
            mimeType = "video/mp4",
            status = status,
            progress = 0f,
            bytes = 0L,
            total = -1L,
            sizeBytes = null,
            uri = null,
            error = null,
            nextRetryAt = 0L,
            processing = false
        )
        val tracked = DownloadRepository.trackedRetryJobIds(
            listOf(
                item(1, "needs-source"),
                item(2, "queued"),
                item(3, "downloading"),
                item(4, "failed"),
                item(5, "completed"),
                item(6, "cancelled")
            )
        )
        assertEquals(setOf(1, 2, 3, 4), tracked)
    }

    @Test
    fun `parseFailedClientFromError extracts YouTube client tag cleanly`() {
        assertEquals(
            "ANDROID_VR",
            DownloadRepository.parseFailedClientFromError(
                "Media link refused or expired (HTTP 403, video, client ANDROID_VR). Tap Retry to refresh."
            )
        )
        assertEquals(
            "MWEB",
            DownloadRepository.parseFailedClientFromError(
                "Media link refused or expired (HTTP 403, audio, client MWEB). Tap Retry to refresh."
            )
        )
        assertNull(DownloadRepository.parseFailedClientFromError("Connection interrupted."))
        assertNull(DownloadRepository.parseFailedClientFromError(null))
    }

    @Test
    fun `PlayerExtractor selectClientOrder rotates past excluded clients and falls back when all excluded`() {
        val excludedOne = com.hamp.vid.data.innertube.PlayerExtractor.selectClientOrder(setOf("android_vr"))
        assertFalse(excludedOne.any { it.clientName == "ANDROID_VR" })
        assertEquals("VISIONOS", excludedOne.first().clientName)

        val excludedAll = com.hamp.vid.data.innertube.PlayerExtractor.selectClientOrder(
            com.hamp.vid.data.innertube.PlayerExtractor.defaultPlayerClientOrder.map { it.diagnosticName }.toSet()
        )
        assertEquals(
            com.hamp.vid.data.innertube.PlayerExtractor.defaultPlayerClientOrder.map { it.diagnosticName },
            excludedAll.map { it.diagnosticName }
        )
    }
}
