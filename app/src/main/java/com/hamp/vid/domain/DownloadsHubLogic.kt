package com.hamp.vid.domain

import com.hamp.vid.data.download.OfflineDownloadItem
import java.util.Locale

enum class DownloadHubFilter(val label: String) {
    ALL("All"),
    ACTIVE("Active"),
    PAUSED("Paused"),
    READY("Ready"),
    VIDEO("Video"),
    AUDIO("Audio")
}

enum class DownloadHubSort(val label: String) {
    NEWEST("Newest"),
    TITLE("Title A–Z"),
    LARGEST("Largest"),
    PROGRESS("Progress")
}

data class DownloadHubSummary(
    val totalCount: Int,
    val activeCount: Int,
    val queuedCount: Int,
    val pausedCount: Int,
    val failedCount: Int,
    val readyCount: Int,
    val videoCount: Int,
    val audioCount: Int,
    val readyVideoCount: Int,
    val readyAudioCount: Int,
    val pendingCount: Int,
    val pausableCount: Int,
    val resumableCount: Int,
    val clearableQueueCount: Int,
    val totalSpeedBytesPerSec: Long,
    val videoBytes: Long,
    val audioBytes: Long,
    val pendingBytes: Long
) {
    val totalBreakdownBytes: Long
        get() = (videoBytes + audioBytes + pendingBytes).coerceAtLeast(0L)
}

/**
 * Pure filtering, sorting, aggregation, and formatting helpers for the Phase 3 Downloads Hub.
 */
object DownloadsHubLogic {
    // Keep in exact parity with NativeDownloads.ACTIVE_STATUSES / PAUSABLE_STATUSES.
    private val ACTIVE_STATUSES = setOf(
        "queued", "downloading", "retrying", "processing", "waiting-network", "publishing"
    )
    private val PAUSABLE_STATUSES = ACTIVE_STATUSES - "publishing"
    private val RESUMABLE_STATUSES = setOf("paused", "failed", "needs-source", "waiting-network")
    private val LIVE_TRANSFER_STATUSES = setOf("downloading", "processing", "publishing")

    fun isActiveTransfer(status: String): Boolean = status in ACTIVE_STATUSES
    fun isPausable(status: String): Boolean = status in PAUSABLE_STATUSES
    fun isResumable(status: String): Boolean = status in RESUMABLE_STATUSES
    fun isClearableQueueItem(status: String): Boolean = status != "completed" && status != "publishing"

    fun filterCount(items: List<OfflineDownloadItem>, filter: DownloadHubFilter): Int = when (filter) {
        DownloadHubFilter.ALL -> items.size
        DownloadHubFilter.ACTIVE -> items.count { it.status in LIVE_TRANSFER_STATUSES || it.status == "queued" || it.status == "retrying" || it.status == "waiting-network" }
        DownloadHubFilter.PAUSED -> items.count { it.status == "paused" || it.status == "failed" || it.status == "needs-source" }
        DownloadHubFilter.READY -> items.count { it.status == "completed" }
        DownloadHubFilter.VIDEO -> items.count { DownloadFormat.fromKey(it.format) == DownloadFormat.MP4 }
        DownloadHubFilter.AUDIO -> items.count { DownloadFormat.fromKey(it.format) == DownloadFormat.AUDIO }
    }

    fun filterAndSort(
        items: List<OfflineDownloadItem>,
        filter: DownloadHubFilter,
        sort: DownloadHubSort,
        query: String
    ): List<OfflineDownloadItem> {
        val needle = query.trim().lowercase(Locale.US)
        val filtered = items.filter { item ->
            val matchesFilter = when (filter) {
                DownloadHubFilter.ALL -> true
                DownloadHubFilter.ACTIVE -> item.status in LIVE_TRANSFER_STATUSES || item.status == "queued" || item.status == "retrying" || item.status == "waiting-network"
                DownloadHubFilter.PAUSED -> item.status == "paused" || item.status == "failed" || item.status == "needs-source"
                DownloadHubFilter.READY -> item.status == "completed"
                DownloadHubFilter.VIDEO -> DownloadFormat.fromKey(item.format) == DownloadFormat.MP4
                DownloadHubFilter.AUDIO -> DownloadFormat.fromKey(item.format) == DownloadFormat.AUDIO
            }
            if (!matchesFilter) return@filter false
            if (needle.isEmpty()) return@filter true
            val badge = DownloadComposerLogic.formatDownloadBadge(item).lowercase(Locale.US)
            item.effectiveTitle.lowercase(Locale.US).contains(needle) ||
                item.channel.lowercase(Locale.US).contains(needle) ||
                item.fileName.lowercase(Locale.US).contains(needle) ||
                badge.contains(needle)
        }

        return when (sort) {
            DownloadHubSort.NEWEST -> filtered.sortedWith(
                compareByDescending<OfflineDownloadItem> { it.downloadedAt }
                    .thenByDescending { it.id }
            )
            DownloadHubSort.TITLE -> filtered.sortedWith(
                compareBy<OfflineDownloadItem> { it.effectiveTitle.lowercase(Locale.US) }
                    .thenByDescending { it.id }
            )
            DownloadHubSort.LARGEST -> filtered.sortedWith(
                compareByDescending<OfflineDownloadItem> { effectiveBytes(it) }
                    .thenByDescending { it.downloadedAt }
            )
            DownloadHubSort.PROGRESS -> filtered.sortedWith(
                compareBy<OfflineDownloadItem> { statusPriority(it.status) }
                    .thenByDescending { it.progress }
                    .thenByDescending { it.downloadedAt }
            )
        }
    }

    private fun statusPriority(status: String): Int = when (status) {
        "downloading", "processing", "publishing" -> 0
        "queued", "retrying" -> 1
        "waiting-network" -> 2
        "paused" -> 3
        "needs-source", "failed" -> 4
        "completed" -> 5
        else -> 6
    }

    fun effectiveBytes(item: OfflineDownloadItem): Long {
        return item.sizeBytes?.takeIf { it > 0L }
            ?: item.total.takeIf { it > 0L }
            ?: item.bytes.coerceAtLeast(0L)
    }

    fun summarize(items: List<OfflineDownloadItem>): DownloadHubSummary {
        var active = 0
        var queued = 0
        var paused = 0
        var failed = 0
        var ready = 0
        var video = 0
        var audio = 0
        var readyVideo = 0
        var readyAudio = 0
        var pending = 0
        var pausable = 0
        var resumable = 0
        var clearableQueue = 0
        var totalSpeed = 0L
        var videoBytes = 0L
        var audioBytes = 0L
        var pendingBytes = 0L

        for (item in items) {
            val isAudio = DownloadFormat.fromKey(item.format) == DownloadFormat.AUDIO
            if (isAudio) audio++ else video++

            if (item.status in LIVE_TRANSFER_STATUSES) {
                active++
                totalSpeed += item.speedBytesPerSec.coerceAtLeast(0L)
            } else if (item.status == "queued" || item.status == "retrying" || item.status == "waiting-network") {
                queued++
            }
            if (item.status == "paused") paused++
            if (item.status == "failed" || item.status == "needs-source") failed++
            if (item.status == "completed") {
                ready++
                val sz = item.sizeBytes?.takeIf { it > 0L } ?: item.total.coerceAtLeast(0L)
                if (isAudio) {
                    readyAudio++
                    audioBytes += sz
                } else {
                    readyVideo++
                    videoBytes += sz
                }
            } else {
                pending++
                pendingBytes += item.bytes.coerceAtLeast(0L)
            }
            if (isPausable(item.status)) pausable++
            if (isResumable(item.status)) resumable++
            if (isClearableQueueItem(item.status)) clearableQueue++
        }

        return DownloadHubSummary(
            totalCount = items.size,
            activeCount = active,
            queuedCount = queued,
            pausedCount = paused,
            failedCount = failed,
            readyCount = ready,
            videoCount = video,
            audioCount = audio,
            readyVideoCount = readyVideo,
            readyAudioCount = readyAudio,
            pendingCount = pending,
            pausableCount = pausable,
            resumableCount = resumable,
            clearableQueueCount = clearableQueue,
            totalSpeedBytesPerSec = totalSpeed,
            videoBytes = videoBytes,
            audioBytes = audioBytes,
            pendingBytes = pendingBytes
        )
    }

    fun formatStorageUsed(storageUsedMB: Double?, includeSuffix: Boolean = true): String {
        val mb = storageUsedMB ?: return "Calculating…"
        val bytes = (mb.coerceAtLeast(0.0) * 1024.0 * 1024.0).toLong()
        val label = DownloadComposerLogic.formatBytesHuman(bytes) ?: "0.0 MB"
        return if (includeSuffix) "$label used" else label
    }

    fun formatSpeed(bytesPerSec: Long): String? {
        if (bytesPerSec <= 0L) return null
        val mb = 1024.0 * 1024.0
        return when {
            bytesPerSec >= mb -> String.format(Locale.US, "%.1f MB/s", bytesPerSec / mb)
            bytesPerSec >= 1024L -> "${(bytesPerSec / 1024L).coerceAtLeast(1L)} KB/s"
            else -> "$bytesPerSec B/s"
        }
    }

    fun formatEta(etaSeconds: Long?): String? {
        val sec = etaSeconds?.takeIf { it > 0L } ?: return null
        val hours = sec / 3600L
        val mins = (sec % 3600L) / 60L
        val remSec = sec % 60L
        return when {
            hours > 0L -> if (mins > 0L) "${hours}h ${mins}m" else "${hours}h"
            mins > 0L -> if (remSec > 0L) "${mins}m ${remSec}s" else "${mins}m"
            else -> "${remSec}s"
        }
    }

    fun formatStageLabel(item: OfflineDownloadItem): String = when (item.status) {
        "completed" -> "Ready offline"
        "paused" -> "Paused"
        "waiting-network" -> item.error?.takeIf { it.isNotBlank() } ?: "Waiting for Wi-Fi"
        "queued" -> "Queued"
        "retrying" -> "Retrying shortly"
        "needs-source" -> "Link expired · retry"
        "failed" -> "Failed"
        "publishing" -> "Publishing"
        "processing" -> when (item.phase) {
            "validating" -> "Validating file"
            "muxing" -> if (DownloadFormat.fromKey(item.format) == DownloadFormat.AUDIO) {
                "Extracting audio"
            } else {
                "Muxing MP4"
            }
            else -> if (DownloadFormat.fromKey(item.format) == DownloadFormat.AUDIO) {
                "Processing audio"
            } else {
                "Processing video"
            }
        }
        "downloading" -> when (item.phase) {
            "audio" -> "Downloading audio"
            "video" -> "Downloading video"
            "validating" -> "Validating file"
            "publishing" -> "Publishing"
            else -> "Downloading"
        }
        else -> item.status.replaceFirstChar { it.uppercaseChar() }
    }

    fun buildByteProgressText(item: OfflineDownloadItem): String? {
        val down = DownloadComposerLogic.formatBytesHuman(item.bytes)
        val total = DownloadComposerLogic.formatBytesHuman(item.total.takeIf { it > 0L })
        return when {
            down != null && total != null -> "$down / $total"
            down != null -> down
            total != null -> total
            else -> null
        }
    }

    fun buildTransferMetaLine(item: OfflineDownloadItem): String {
        val parts = mutableListOf(formatStageLabel(item))
        if (item.status != "completed") {
            buildByteProgressText(item)?.let { parts.add(it) }
            if (item.status == "downloading") {
                formatSpeed(item.speedBytesPerSec)?.let { parts.add(it) }
                formatEta(item.etaSeconds)?.let { parts.add("$it left") }
            }
        }
        return parts.joinToString(" · ")
    }

    fun formatNotificationProgress(
        percent: Int?,
        bytesDownloaded: Long,
        speedBytesPerSec: Long,
        etaSeconds: Long?
    ): String {
        val parts = mutableListOf<String>()
        if (percent != null) {
            parts.add("${percent.coerceIn(0, 100)}%")
        } else {
            val down = DownloadComposerLogic.formatBytesHuman(bytesDownloaded.coerceAtLeast(0L))
                ?: "0 B"
            parts.add(down)
        }
        formatSpeed(speedBytesPerSec)?.let { parts.add(it) }
        if (percent != null) {
            formatEta(etaSeconds)?.let { parts.add("$it left") }
        }
        return if (parts.size == 1) "${parts[0]} downloaded" else parts.joinToString(" · ")
    }

    fun formatFormatTags(item: OfflineDownloadItem): List<String> = buildList {
        val isAudio = DownloadFormat.fromKey(item.format) == DownloadFormat.AUDIO
        if (isAudio) {
            item.audioBitrateKbps?.takeIf { it > 0 }?.let { add("${it} kbps") }
            val ext = item.fileName.substringAfterLast('.', "m4a").uppercase(Locale.US)
            add(ext)
        } else {
            item.resolutionHeight?.takeIf { it > 0 }?.let { add("${it}p") }
            add("MP4")
        }
        item.audioLanguage?.takeIf { it.isNotBlank() }?.let { lang ->
            val base = AudioTrackSupport.baseLanguage(lang)?.uppercase(Locale.US) ?: lang.uppercase(Locale.US)
            val suffix = when {
                item.audioTrackKey?.endsWith(":desc") == true -> " AD"
                item.audioTrackKey?.endsWith(":dub") == true -> " Dub"
                else -> ""
            }
            add("$base$suffix")
        }
        if (item.hasCaptions) {
            add("CC")
        }
    }
}
