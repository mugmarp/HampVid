package com.hamp.vid.ui.library

import com.hamp.vid.data.db.HistoryEntity
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.data.db.OfflineExtrasCodec
import com.hamp.vid.data.download.OfflineDownloadItem
import com.hamp.vid.domain.LiveComment
import com.hamp.vid.ui.player.estimatePublishedMinutesAgo
import com.hamp.vid.ui.player.formatCompactCount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Phase3CommentsAndLibraryTest {

    @Test
    fun `filterHistory filters by progress chip and title or channel query`() {
        val now = 1_700_000_000_000L
        val history = listOf(
            HistoryEntity("v1", "Kotlin Flows Deep Dive", "Android Dev", "", progress = 0.35f, lastWatchedAt = now),
            HistoryEntity("v2", "Compose Layouts", "UI Masters", "", progress = 0.95f, lastWatchedAt = now - 10_000L),
            HistoryEntity("v3", "Quick Tip", "Android Dev", "", progress = 0.01f, lastWatchedAt = now - 20_000L)
        )
        val catalog = mapOf(
            "v2" to LocalVideoMetadata("Jetpack Compose Layouts", "UI Masters", "")
        )

        assertEquals(listOf("v1", "v2", "v3"), LibraryFilterHelpers.filterHistory(history, catalog, "", HistoryFilterChip.ALL).map { it.videoId })
        assertEquals(listOf("v1"), LibraryFilterHelpers.filterHistory(history, catalog, "", HistoryFilterChip.IN_PROGRESS).map { it.videoId })
        assertEquals(listOf("v2"), LibraryFilterHelpers.filterHistory(history, catalog, "", HistoryFilterChip.WATCHED).map { it.videoId })
        assertEquals(listOf("v1", "v3"), LibraryFilterHelpers.filterHistory(history, catalog, "android", HistoryFilterChip.ALL).map { it.videoId })
        assertEquals(listOf("v2"), LibraryFilterHelpers.filterHistory(history, catalog, "jetpack", HistoryFilterChip.ALL).map { it.videoId })
    }

    @Test
    fun `groupByDateBucket splits timestamps into Today, Yesterday, This week, and Earlier`() {
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 27, 15, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val now = cal.timeInMillis
        val todayItem = "today" to (now - 3_600_000L)
        val yesterdayItem = "yesterday" to (now - 24L * 3_600_000L)
        val thisWeekItem = "week" to (now - 4L * 24L * 3_600_000L)
        val earlierItem = "earlier" to (now - 20L * 24L * 3_600_000L)

        val sections = LibraryFilterHelpers.groupByDateBucket(
            items = listOf(todayItem, yesterdayItem, thisWeekItem, earlierItem),
            timestampSelector = { it.second },
            nowMs = now
        )
        assertEquals(listOf("Today", "Yesterday", "This week", "Earlier"), sections.map { it.label })
        assertEquals(listOf("today"), sections[0].items.map { it.first })
        assertEquals(listOf("yesterday"), sections[1].items.map { it.first })
        assertEquals(listOf("week"), sections[2].items.map { it.first })
        assertEquals(listOf("earlier"), sections[3].items.map { it.first })
    }

    @Test
    fun `offline date summary formats count, total size, and parsed total duration`() {
        val items = listOf(
            OfflineDownloadItem(
                id = 1,
                fileName = "a.mp4",
                videoId = "a",
                title = "A",
                channel = "Ch",
                thumbnail = "",
                duration = "5:30",
                format = "mp4",
                mimeType = "video/mp4",
                status = "completed",
                progress = 1f,
                bytes = 10L * 1024L * 1024L,
                total = 10L * 1024L * 1024L,
                sizeBytes = 10L * 1024L * 1024L,
                uri = "file:///a.mp4",
                error = null,
                nextRetryAt = 0L,
                processing = false
            ),
            OfflineDownloadItem(
                id = 2,
                fileName = "b.mp4",
                videoId = "b",
                title = "B",
                channel = "Ch",
                thumbnail = "",
                duration = "1:02:15",
                format = "mp4",
                mimeType = "video/mp4",
                status = "completed",
                progress = 1f,
                bytes = 5L * 1024L * 1024L,
                total = 5L * 1024L * 1024L,
                sizeBytes = 5L * 1024L * 1024L,
                uri = "file:///b.mp4",
                error = null,
                nextRetryAt = 0L,
                processing = false
            )
        )
        assertEquals(330L, LibraryFilterHelpers.parseDurationToSeconds("5:30"))
        assertEquals(3735L, LibraryFilterHelpers.parseDurationToSeconds("1:02:15"))
        assertEquals("1:07:45", LibraryFilterHelpers.formatTotalDuration(4065L))
        val summary = LibraryFilterHelpers.formatOfflineDateSummary(items)
        assertTrue(summary.contains("2 items"))
        assertTrue(summary.contains("15.0 MB"))
        assertTrue(summary.contains("1:07:45"))
    }

    @Test
    fun `OfflineExtrasCodec round-trips replyCount, isCreator, and isPinned`() {
        val original = listOf(
            LiveComment(
                id = "c1",
                author = "@Creator",
                authorUrl = "https://youtube.com/channel/UC1",
                text = "Pinned creator update",
                published = "2 hours ago",
                likes = 420L,
                thumbnail = "https://img.example.com/a.jpg",
                replyCount = 12L,
                repliesContinuation = "ephemeral_token",
                isCreator = true,
                isPinned = true
            )
        )
        val encoded = OfflineExtrasCodec.encodeComments(original)
        val decoded = OfflineExtrasCodec.decodeComments(encoded)
        assertEquals(1, decoded.size)
        assertEquals(12L, decoded[0].replyCount)
        assertTrue(decoded[0].isCreator)
        assertTrue(decoded[0].isPinned)
        assertEquals(null, decoded[0].repliesContinuation)
    }

    @Test
    fun `formatCompactCount and estimatePublishedMinutesAgo format cleanly`() {
        assertEquals("42", formatCompactCount(42L))
        assertEquals("1K", formatCompactCount(1_000L))
        assertEquals("1.5K", formatCompactCount(1_500L))
        assertEquals("2M", formatCompactCount(2_000_000L))
        assertEquals("1B", formatCompactCount(1_000_000_000L))
        assertEquals("1B", formatCompactCount(1_020_000_000L))
        assertTrue(estimatePublishedMinutesAgo("30 minutes ago") < estimatePublishedMinutesAgo("2 hours ago"))
        assertTrue(estimatePublishedMinutesAgo("3 days ago") < estimatePublishedMinutesAgo("2 weeks ago"))
    }
}
