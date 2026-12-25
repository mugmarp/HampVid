package com.hamp.vid.domain

import com.hamp.vid.data.download.NativeDownloads
import com.hamp.vid.data.download.OfflineDownloadItem
import com.hamp.vid.ui.library.LibraryTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DownloadsHubLogicTest {

    private fun item(
        id: Int,
        title: String,
        displayTitle: String? = null,
        channel: String = "Hamp Channel",
        fileName: String = "v${id}_720p_f22_en.mp4",
        format: String = DownloadFormat.MP4.key,
        status: String = "completed",
        progress: Float = if (status == "completed") 1f else 0.5f,
        bytes: Long = 10_000_000L,
        total: Long = 20_000_000L,
        sizeBytes: Long? = if (status == "completed") 20_000_000L else null,
        downloadedAt: Long = id * 1000L,
        resolutionHeight: Int? = if (format == DownloadFormat.MP4.key) 720 else null,
        audioBitrateKbps: Int? = if (format == DownloadFormat.AUDIO.key) 128 else null,
        audioLanguage: String? = "en",
        audioTrackKey: String? = "en:orig",
        hasCaptions: Boolean = false,
        phase: String? = null,
        speedBytesPerSec: Long = 0L,
        etaSeconds: Long? = null,
        isIndeterminateProgress: Boolean = false
    ) = OfflineDownloadItem(
        id = id,
        fileName = fileName,
        videoId = "vid_$id",
        title = title,
        channel = channel,
        thumbnail = "",
        duration = "3:00",
        format = format,
        mimeType = if (format == DownloadFormat.AUDIO.key) "audio/mp4" else "video/mp4",
        status = status,
        progress = progress,
        bytes = bytes,
        total = total,
        sizeBytes = sizeBytes,
        uri = if (status == "completed") "file:///tmp/$fileName" else null,
        error = null,
        nextRetryAt = 0L,
        processing = status == "processing",
        downloadedAt = downloadedAt,
        resolutionHeight = resolutionHeight,
        audioBitrateKbps = audioBitrateKbps,
        audioLanguage = audioLanguage,
        audioTrackKey = audioTrackKey,
        hasCaptions = hasCaptions,
        displayTitle = displayTitle,
        phase = phase,
        speedBytesPerSec = speedBytesPerSec,
        etaSeconds = etaSeconds,
        isIndeterminateProgress = isIndeterminateProgress
    )

    @Test
    fun `filterAndSort filters by status kind and search query including renamed title`() {
        val videoReady = item(id = 1, title = "Original Title", displayTitle = "Jazz Concert", status = "completed", sizeBytes = 50_000_000L)
        val audioActive = item(
            id = 2, title = "Lo-Fi Beats", fileName = "v2_a128k_f140_en.m4a",
            format = DownloadFormat.AUDIO.key, status = "downloading", speedBytesPerSec = 1_500_000L, etaSeconds = 10L
        )
        val videoPaused = item(id = 3, title = "Kotlin Tutorial", status = "paused", sizeBytes = null, progress = 0.2f)
        val videoFailed = item(id = 4, title = "Archive Stream", status = "needs-source", progress = 0.8f)
        val publishing = item(id = 5, title = "Finalizing Video", status = "publishing", progress = 0.99f)

        val all = listOf(videoReady, audioActive, videoPaused, videoFailed, publishing)

        assertEquals(listOf(2, 5), DownloadsHubLogic.filterAndSort(all, DownloadHubFilter.ACTIVE, DownloadHubSort.NEWEST, "").map { it.id }.sorted())
        assertEquals(listOf(3, 4), DownloadsHubLogic.filterAndSort(all, DownloadHubFilter.PAUSED, DownloadHubSort.NEWEST, "").map { it.id }.sorted())
        assertEquals(listOf(1), DownloadsHubLogic.filterAndSort(all, DownloadHubFilter.READY, DownloadHubSort.NEWEST, "").map { it.id })
        assertEquals(listOf(2), DownloadsHubLogic.filterAndSort(all, DownloadHubFilter.AUDIO, DownloadHubSort.NEWEST, "").map { it.id })

        // Search matches custom displayTitle
        assertEquals(listOf(1), DownloadsHubLogic.filterAndSort(all, DownloadHubFilter.ALL, DownloadHubSort.NEWEST, "jazz").map { it.id })
        // Sort by largest puts 50 MB video first
        assertEquals(1, DownloadsHubLogic.filterAndSort(all, DownloadHubFilter.ALL, DownloadHubSort.LARGEST, "").first().id)
        // Sort by title uses effectiveTitle ("Archive Stream" -> "Finalizing Video" -> "Jazz Concert" -> ...)
        assertEquals(
            listOf(4, 5, 1, 3, 2),
            DownloadsHubLogic.filterAndSort(all, DownloadHubFilter.ALL, DownloadHubSort.TITLE, "").map { it.id }
        )
        // Sort by progress puts active/publishing ahead of queued/paused/completed
        val byProgress = DownloadsHubLogic.filterAndSort(all, DownloadHubFilter.ALL, DownloadHubSort.PROGRESS, "").map { it.id }
        assertEquals(5, byProgress[0])
        assertEquals(2, byProgress[1])
        assertEquals(1, byProgress.last())
    }

    @Test
    fun `summarize computes accurate counts, storage breakdown, speed and excludes publishing from pause and clearQueue`() {
        val items = listOf(
            item(id = 1, title = "V1", status = "completed", sizeBytes = 40_000_000L),
            item(id = 2, title = "A1", format = DownloadFormat.AUDIO.key, fileName = "a.m4a", status = "completed", sizeBytes = 10_000_000L),
            item(id = 3, title = "V2", status = "downloading", bytes = 5_000_000L, speedBytesPerSec = 2_000_000L),
            item(id = 4, title = "V3", status = "publishing", bytes = 8_000_000L),
            item(id = 5, title = "V4", status = "paused", bytes = 2_000_000L),
            item(id = 6, title = "V5", status = "needs-source", bytes = 1_000_000L)
        )

        val summary = DownloadsHubLogic.summarize(items)
        assertEquals(6, summary.totalCount)
        assertEquals(2, summary.activeCount) // downloading + publishing
        assertEquals(1, summary.pausedCount)
        assertEquals(1, summary.failedCount)
        assertEquals(2, summary.readyCount)
        assertEquals(5, summary.videoCount)
        assertEquals(1, summary.audioCount)
        assertEquals(1, summary.readyVideoCount)
        assertEquals(1, summary.readyAudioCount)
        assertEquals(4, summary.pendingCount) // downloading + publishing + paused + needs-source
        assertEquals(1, summary.pausableCount) // downloading only (matches NativeDownloads.PAUSABLE_STATUSES)
        assertEquals(2, summary.resumableCount) // paused + needs-source
        assertEquals(3, summary.clearableQueueCount) // downloading + paused + needs-source (excludes completed & publishing)
        assertEquals(2_000_000L, summary.totalSpeedBytesPerSec)
        assertEquals(40_000_000L, summary.videoBytes)
        assertEquals(10_000_000L, summary.audioBytes)
        assertEquals(16_000_000L, summary.pendingBytes)
        assertFalse(DownloadsHubLogic.isPausable("publishing"))
        assertFalse(DownloadsHubLogic.isPausable("needs-source"))
        assertFalse(DownloadsHubLogic.isClearableQueueItem("publishing"))
        assertTrue(DownloadsHubLogic.isClearableQueueItem("paused"))
    }

    @Test
    fun `status predicates stay in exact parity with NativeDownloads constants`() {
        val allStatuses = setOf(
            "queued", "downloading", "retrying", "processing", "waiting-network",
            "publishing", "paused", "failed", "needs-source", "completed", "cancelled"
        )
        allStatuses.forEach { status ->
            assertEquals(
                "ACTIVE_STATUSES mismatch for $status",
                status in NativeDownloads.ACTIVE_STATUSES,
                DownloadsHubLogic.isActiveTransfer(status)
            )
            assertEquals(
                "PAUSABLE_STATUSES mismatch for $status",
                status in NativeDownloads.PAUSABLE_STATUSES,
                DownloadsHubLogic.isPausable(status)
            )
        }
    }

    @Test
    fun `formatting helpers render speed, ETA, stage labels, meta line and tags cleanly`() {
        assertNull(DownloadsHubLogic.formatSpeed(0L))
        assertEquals("512 KB/s", DownloadsHubLogic.formatSpeed(512L * 1024L))
        assertEquals("2.5 MB/s", DownloadsHubLogic.formatSpeed((2.5 * 1024 * 1024).toLong()))

        assertNull(DownloadsHubLogic.formatEta(null))
        assertNull(DownloadsHubLogic.formatEta(0L))
        assertEquals("45s", DownloadsHubLogic.formatEta(45L))
        assertEquals("2m 5s", DownloadsHubLogic.formatEta(125L))
        assertEquals("1h 10m", DownloadsHubLogic.formatEta(4200L))

        val muxItem = item(id = 1, title = "Movie", status = "processing", phase = "muxing", isIndeterminateProgress = true)
        assertEquals("Muxing MP4", DownloadsHubLogic.formatStageLabel(muxItem))

        val extractItem = item(id = 2, title = "Song", format = DownloadFormat.AUDIO.key, fileName = "s.m4a", status = "processing", phase = "muxing")
        assertEquals("Extracting audio", DownloadsHubLogic.formatStageLabel(extractItem))

        val dlItem = item(
            id = 3, title = "Talk", status = "downloading", phase = "video",
            bytes = 10L * 1024L * 1024L, total = 20L * 1024L * 1024L,
            speedBytesPerSec = 2L * 1024L * 1024L, etaSeconds = 5L,
            audioLanguage = "en", audioTrackKey = "en:desc", hasCaptions = true
        )
        assertEquals(
            "Downloading video · 10.0 MB / 20.0 MB · 2.0 MB/s · 5s left",
            DownloadsHubLogic.buildTransferMetaLine(dlItem)
        )
        assertEquals(listOf("720p", "MP4", "EN AD", "CC"), DownloadsHubLogic.formatFormatTags(dlItem))
        assertEquals("Calculating…", DownloadsHubLogic.formatStorageUsed(null))
        assertEquals("Calculating…", DownloadsHubLogic.formatStorageUsed(null, includeSuffix = false))
        assertEquals("42.5 MB used", DownloadsHubLogic.formatStorageUsed(42.5))
        assertEquals("42.5 MB", DownloadsHubLogic.formatStorageUsed(42.5, includeSuffix = false))
        assertEquals("0.0 MB", DownloadsHubLogic.formatStorageUsed(0.0, includeSuffix = false))
        assertEquals("1.50 GB used", DownloadsHubLogic.formatStorageUsed(1536.0))

        assertEquals(
            "42% downloaded",
            DownloadsHubLogic.formatNotificationProgress(42, 0L, 0L, null)
        )
        assertEquals(
            "0% downloaded",
            DownloadsHubLogic.formatNotificationProgress(-5, 0L, 0L, null)
        )
        assertEquals(
            "100% downloaded",
            DownloadsHubLogic.formatNotificationProgress(120, 0L, 0L, null)
        )
        assertEquals(
            "42% · 2.0 MB/s · 18s left",
            DownloadsHubLogic.formatNotificationProgress(42, 10L * 1024L * 1024L, 2L * 1024L * 1024L, 18L)
        )
        assertEquals(
            "42% · 2.0 MB/s",
            DownloadsHubLogic.formatNotificationProgress(42, 10L * 1024L * 1024L, 2L * 1024L * 1024L, 0L)
        )
        assertEquals(
            "42% · 2.0 MB/s",
            DownloadsHubLogic.formatNotificationProgress(42, 10L * 1024L * 1024L, 2L * 1024L * 1024L, null)
        )
        assertEquals(
            "0 B downloaded",
            DownloadsHubLogic.formatNotificationProgress(null, -10L, 0L, null)
        )
        assertEquals(
            "5.0 MB · 1.0 MB/s",
            DownloadsHubLogic.formatNotificationProgress(null, 5L * 1024L * 1024L, 1L * 1024L * 1024L, 12L)
        )
    }

    @Test
    fun `library tab keys resolve expected destinations`() {
        assertEquals(LibraryTab.HISTORY, LibraryTab.fromKey("history"))
        assertEquals(LibraryTab.SAVED, LibraryTab.fromKey("saved"))
        assertEquals(LibraryTab.LIKED, LibraryTab.fromKey("liked"))
        assertEquals(LibraryTab.PLAYLISTS, LibraryTab.fromKey("playlists"))
        assertEquals(LibraryTab.OFFLINE, LibraryTab.fromKey("offline"))
        assertEquals(LibraryTab.HISTORY, LibraryTab.fromKey("unknown"))
        assertEquals(LibraryTab.HISTORY, LibraryTab.fromKey(null))
    }
}
