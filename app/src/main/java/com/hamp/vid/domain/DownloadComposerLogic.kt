package com.hamp.vid.domain

import com.hamp.vid.data.db.CachedOfflineCaptions
import com.hamp.vid.data.db.OfflineExtrasCodec
import com.hamp.vid.data.download.OfflineDownloadItem
import java.util.Locale

/**
 * Pure helpers powering the unified Save Offline Composer:
 * - Matching existing saved/active formats against candidate DownloadFormatOptions
 * - Building an honest "Extract AAC (M4A)" fallback when only progressive MP4 exists
 * - Merging captions & comments across multiple formats saved for the same video
 * - Formatting exact vs estimated byte sizes
 */
object DownloadComposerLogic {
    const val MAX_SELECTED_CAPTION_TRACKS = 5
    const val EXTRACT_FALLBACK_OPTION_ID = "audio_extract_m4a_fallback"

    fun buildAudioExtractFallbackOption(
        sources: List<PlaybackSource>,
        durationSeconds: Int = 0,
        now: Long = System.currentTimeMillis()
    ): DownloadFormatOption? {
        val hasDirectAudio = sources.any {
            it.contentType == ContentType.AUDIO &&
                it.uri.startsWith("https://") &&
                (it.expiresAt == null || it.expiresAt > now)
        }
        if (hasDirectAudio) return null
        val mp4 = MediaSelection.selectDownloadSource(sources, DownloadFormat.MP4, now = now) ?: return null
        // Do not surface the full progressive MP4 video+audio byte size as the extracted audio size.
        return DownloadFormatOption(
            id = EXTRACT_FALLBACK_OPTION_ID,
            format = DownloadFormat.AUDIO,
            label = "AAC Audio",
            detail = "Extracts AAC · M4A (from MP4)",
            codecBadge = "AAC",
            extension = "m4a",
            mimeType = "audio/mp4",
            formatId = mp4.source.formatId,
            estimatedBytes = null,
            isEstimatedSize = false,
            requiresMux = false
        )
    }

    fun findMatchingDownload(
        option: DownloadFormatOption,
        downloadsForVideo: List<OfflineDownloadItem>,
        selectedAudioTrackKey: String?
    ): OfflineDownloadItem? {
        if (downloadsForVideo.isEmpty()) return null
        val effectiveTrackKey = when {
            option.format == DownloadFormat.AUDIO -> option.audioTrackKey ?: selectedAudioTrackKey
            option.requiresMux -> option.audioTrackKey ?: selectedAudioTrackKey
            else -> option.audioTrackKey
        }
        val effectiveBaseLang = effectiveTrackKey
            ?.substringBefore(':')
            ?.let { AudioTrackSupport.baseLanguage(it) }
        return downloadsForVideo.firstOrNull { item ->
            if (item.status == "cancelled") return@firstOrNull false
            if (DownloadFormat.fromKey(item.format) != option.format) return@firstOrNull false
            val itemExt = item.fileName.substringAfterLast('.', "").lowercase(Locale.US)
            if (itemExt.isNotBlank() && itemExt != option.extension.lowercase(Locale.US)) {
                return@firstOrNull false
            }
            val tierMatch = when (option.format) {
                DownloadFormat.MP4 -> option.height != null && item.resolutionHeight == option.height
                DownloadFormat.AUDIO -> {
                    when {
                        option.audioBitrateKbps != null && item.audioBitrateKbps != null ->
                            kotlin.math.abs(item.audioBitrateKbps - option.audioBitrateKbps) <= 12
                        option.id == EXTRACT_FALLBACK_OPTION_ID ->
                            item.audioBitrateKbps == null ||
                                (!option.formatId.isNullOrBlank() && item.targetFormatId == option.formatId)
                        else -> item.audioBitrateKbps == null
                    }
                }
            }
            if (!tierMatch) return@firstOrNull false
            if (!effectiveTrackKey.isNullOrBlank() && !item.audioTrackKey.isNullOrBlank()) {
                return@firstOrNull item.audioTrackKey == effectiveTrackKey
            }
            if (!effectiveBaseLang.isNullOrBlank() && !item.audioLanguage.isNullOrBlank()) {
                return@firstOrNull AudioTrackSupport.baseLanguage(item.audioLanguage) == effectiveBaseLang
            }
            true
        }
    }

    fun isLowStorage(estimatedBytes: Long?, availableBytes: Long?): Boolean {
        val needed = estimatedBytes?.takeIf { it > 0L } ?: return false
        val free = availableBytes?.takeIf { it >= 0L } ?: return false
        return needed > free
    }

    fun formatNativeAudioNote(options: List<DownloadFormatOption>): String {
        val exts = options
            .filter { it.format == DownloadFormat.AUDIO && it.extension != "mp3" }
            .map {
                when (val ext = it.extension.lowercase(Locale.US)) {
                    "webm" -> "WebM"
                    else -> ext.uppercase(Locale.US)
                }
            }
            .distinct()
        val label = when {
            exts.isEmpty() -> "M4A/WebM"
            exts.size == 1 -> exts.first()
            else -> exts.joinToString("/")
        }
        return "Saves native $label audio directly without lossy MP3 re-encoding."
    }

    fun formatMatchBadgeLabel(status: String): String = when (status) {
        "completed" -> "Saved"
        "downloading", "processing", "publishing" -> "Saving"
        "queued", "retrying" -> "Queued"
        "waiting-network" -> "Waiting"
        "paused" -> "Paused"
        "failed", "needs-source" -> "Retry"
        else -> "Saved"
    }

    fun formatBytesHuman(bytes: Long?, isEstimated: Boolean = false): String? {
        val safe = bytes?.takeIf { it > 0L } ?: return null
        val prefix = if (isEstimated) "~" else ""
        val mb = 1024.0 * 1024.0
        val gb = mb * 1024.0
        return when {
            safe >= gb -> "$prefix${String.format(Locale.US, "%.2f GB", safe / gb)}"
            safe >= mb -> "$prefix${String.format(Locale.US, "%.1f MB", safe / mb)}"
            safe >= 1024L -> "$prefix${safe / 1024L} KB"
            else -> "$prefix$safe B"
        }
    }

    fun formatDownloadBadge(item: OfflineDownloadItem): String {
        val parts = mutableListOf<String>()
        if (item.format == DownloadFormat.AUDIO.key) {
            item.audioBitrateKbps?.let { parts.add("${it} kbps") }
            val ext = item.fileName.substringAfterLast('.', "m4a").uppercase(Locale.US)
            parts.add(ext)
        } else {
            item.resolutionHeight?.let { parts.add("${it}p") }
            parts.add("MP4")
        }
        item.audioLanguage?.takeIf { it.isNotBlank() }?.let { lang ->
            val base = AudioTrackSupport.baseLanguage(lang)?.uppercase(Locale.US) ?: lang.uppercase(Locale.US)
            val kindSuffix = when {
                item.audioTrackKey?.endsWith(":desc") == true -> " (AD)"
                item.audioTrackKey?.endsWith(":dub") == true -> " (Dub)"
                else -> ""
            }
            parts.add("$base$kindSuffix")
        }
        return parts.joinToString(" · ")
    }

    data class MergedOfflineExtras(
        val commentsJson: String,
        val commentCount: Long?,
        val commentsDisabled: Boolean,
        val captions: CachedOfflineCaptions,
        val captionsJson: String,
        val captionsLang: String?
    )

    /**
     * Merges newly fetched captions and comments with any previously stored offline extras
     * for the same video so saving a second format never wipes the first format's extras.
     */
    fun mergeOfflineExtras(
        existingCommentsJson: String?,
        existingCommentCount: Long?,
        existingCommentsDisabled: Boolean,
        existingCaptionsJson: String?,
        existingCaptionsLang: String?,
        newComments: List<LiveComment>,
        newCommentCount: Long?,
        newCommentsDisabled: Boolean,
        saveComments: Boolean,
        newCaptionTracks: List<CaptionTrack>,
        newCaptionCues: Map<String, List<CaptionCue>>,
        includeCaptions: Boolean
    ): MergedOfflineExtras {
        val existingComments = OfflineExtrasCodec.decodeComments(existingCommentsJson)
        val mergedComments = if (saveComments && newComments.isNotEmpty()) {
            newComments
        } else {
            existingComments
        }
        val mergedCount = if (saveComments && (newCommentCount != null || newComments.isNotEmpty())) {
            newCommentCount ?: existingCommentCount
        } else {
            existingCommentCount
        }
        val mergedDisabled = if (saveComments) {
            newCommentsDisabled || existingCommentsDisabled
        } else {
            existingCommentsDisabled
        }

        val existingCaptions = OfflineExtrasCodec.decodeCaptions(existingCaptionsJson)
        val tracksById = linkedMapOf<String, CaptionTrack>()
        existingCaptions.tracks.forEach { tracksById[it.id] = it }
        val cuesById = linkedMapOf<String, List<CaptionCue>>()
        cuesById.putAll(existingCaptions.cuesByTrackId)

        var resolvedLang = existingCaptionsLang
        if (includeCaptions) {
            newCaptionTracks.forEach { track ->
                val cues = newCaptionCues[track.id]
                if (!cues.isNullOrEmpty()) {
                    tracksById[track.id] = track
                    cuesById[track.id] = cues
                    if (resolvedLang.isNullOrBlank()) {
                        resolvedLang = track.languageCode.takeIf { it.isNotBlank() }
                    }
                }
            }
        }
        val mergedCaptions = CachedOfflineCaptions(
            tracks = tracksById.values.toList(),
            cuesByTrackId = cuesById
        )
        return MergedOfflineExtras(
            commentsJson = OfflineExtrasCodec.encodeComments(mergedComments),
            commentCount = mergedCount,
            commentsDisabled = mergedDisabled,
            captions = mergedCaptions,
            captionsJson = OfflineExtrasCodec.encodeCaptions(mergedCaptions.tracks, mergedCaptions.cuesByTrackId),
            captionsLang = resolvedLang
        )
    }
}
