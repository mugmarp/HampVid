package com.hamp.vid.ui.library

import com.hamp.vid.data.ShortsSupport
import com.hamp.vid.data.db.HistoryEntity
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.data.download.OfflineDownloadItem
import com.hamp.vid.domain.DownloadComposerLogic
import com.hamp.vid.domain.DownloadsHubLogic
import java.util.Calendar
import java.util.Locale

enum class HistoryFilterChip(val key: String, val label: String) {
    ALL("all", "All"),
    SHORTS("shorts", "Shorts"),
    IN_PROGRESS("in_progress", "In progress"),
    WATCHED("watched", "Watched")
}

enum class PlaylistsSubTab(val key: String, val label: String) {
    PLAYLISTS("playlists", "Playlists"),
    RECENTS("recents", "Recents")
}

data class DateGroupedSection<T>(
    val key: String,
    val label: String,
    val items: List<T>
)

/**
 * Pure filtering, date-grouping, and size/duration summary helpers for Library, History, and Offline tabs.
 */
object LibraryFilterHelpers {

    fun filterHistory(
        history: List<HistoryEntity>,
        catalog: Map<String, LocalVideoMetadata>,
        query: String,
        filter: HistoryFilterChip,
        knownShortIds: Set<String> = emptySet()
    ): List<HistoryEntity> {
        val needle = query.trim().lowercase(Locale.US)
        return history.filter { item ->
            val meta = catalog[item.videoId]
            val title = meta?.title?.takeIf { it.isNotBlank() } ?: item.title
            val channel = meta?.channel?.takeIf { it.isNotBlank() } ?: item.channel
            val progress = item.progress.coerceIn(0f, 1f)
            val matchesFilter = when (filter) {
                HistoryFilterChip.ALL -> true
                HistoryFilterChip.SHORTS -> ShortsSupport.isShortEntry(
                    videoId = item.videoId,
                    title = title,
                    knownShortIds = knownShortIds
                )
                HistoryFilterChip.IN_PROGRESS -> progress >= 0.05f && progress < 0.90f
                HistoryFilterChip.WATCHED -> progress >= 0.90f
            }
            if (!matchesFilter) return@filter false
            if (needle.isEmpty()) return@filter true
            title.lowercase(Locale.US).contains(needle) ||
                channel.lowercase(Locale.US).contains(needle)
        }
    }

    fun <T> groupByDateBucket(
        items: List<T>,
        timestampSelector: (T) -> Long,
        nowMs: Long = System.currentTimeMillis()
    ): List<DateGroupedSection<T>> {
        if (items.isEmpty()) return emptyList()
        val cal = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val startOfToday = cal.timeInMillis
        val startOfYesterday = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }.timeInMillis
        val startOfWeek = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -6) }.timeInMillis

        val buckets = linkedMapOf<String, Pair<String, MutableList<T>>>(
            "today" to ("Today" to mutableListOf()),
            "yesterday" to ("Yesterday" to mutableListOf()),
            "this_week" to ("This week" to mutableListOf()),
            "earlier" to ("Earlier" to mutableListOf())
        )
        for (item in items) {
            val ts = timestampSelector(item)
            val key = when {
                ts >= startOfToday -> "today"
                ts >= startOfYesterday -> "yesterday"
                ts >= startOfWeek -> "this_week"
                else -> "earlier"
            }
            buckets.getValue(key).second.add(item)
        }
        return buckets.entries
            .filter { it.value.second.isNotEmpty() }
            .map { (key, pair) ->
                DateGroupedSection(
                    key = key,
                    label = pair.first,
                    items = pair.second
                )
            }
    }

    /**
     * Groups offline downloads so active/queued/paused/failed items appear first under "In progress"
     * instead of sinking into "Earlier" when their downloadedAt timestamp is 0.
     */
    fun groupOfflineDownloadsByDate(
        items: List<OfflineDownloadItem>,
        nowMs: Long = System.currentTimeMillis()
    ): List<DateGroupedSection<OfflineDownloadItem>> {
        if (items.isEmpty()) return emptyList()
        val (inProgress, completed) = items.partition { it.status != "completed" }
        val result = mutableListOf<DateGroupedSection<OfflineDownloadItem>>()
        if (inProgress.isNotEmpty()) {
            result.add(DateGroupedSection(key = "in_progress", label = "In progress", items = inProgress))
        }
        if (completed.isNotEmpty()) {
            result.addAll(groupByDateBucket(completed, timestampSelector = { it.downloadedAt }, nowMs = nowMs))
        }
        return result
    }

    fun parseDurationToSeconds(duration: String?): Long {
        val raw = duration?.trim()?.takeIf { it.isNotEmpty() } ?: return 0L
        val parts = raw.split(":").map { it.toLongOrNull() ?: return 0L }
        return when (parts.size) {
            2 -> parts[0] * 60L + parts[1]
            3 -> parts[0] * 3600L + parts[1] * 60L + parts[2]
            else -> 0L
        }
    }

    fun formatTotalDuration(totalSeconds: Long): String? {
        if (totalSeconds <= 0L) return null
        val h = totalSeconds / 3600L
        val m = (totalSeconds % 3600L) / 60L
        val s = totalSeconds % 60L
        return if (h > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%d:%02d", m, s)
        }
    }

    fun formatOfflineDateSummary(items: List<OfflineDownloadItem>): String {
        val countLabel = if (items.size == 1) "1 item" else "${items.size} items"
        val totalBytes = items.sumOf { DownloadsHubLogic.effectiveBytes(it) }
        val sizeLabel = totalBytes.takeIf { it > 0L }?.let { DownloadComposerLogic.formatBytesHuman(it) }
        val totalSec = items.sumOf { parseDurationToSeconds(it.duration) }
        val durationLabel = formatTotalDuration(totalSec)
        return listOfNotNull(countLabel, sizeLabel, durationLabel).joinToString(" · ")
    }
}
