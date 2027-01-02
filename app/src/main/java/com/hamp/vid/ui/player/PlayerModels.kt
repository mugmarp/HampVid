package com.hamp.vid.ui.player

import com.hamp.vid.data.DefaultScreenOrientation
import com.hamp.vid.domain.AudioTrackOption
import com.hamp.vid.domain.CaptionCue
import com.hamp.vid.domain.CaptionTrack
import com.hamp.vid.domain.CommentSort
import com.hamp.vid.domain.ContentType
import com.hamp.vid.domain.LiveComment
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.domain.LiveVideoDetails
import com.hamp.vid.domain.PlaybackSource
import com.hamp.vid.domain.QualityOption
import com.hamp.vid.domain.SponsorCategory
import com.hamp.vid.domain.SponsorSegment
import com.hamp.vid.domain.SponsorSkipBehavior
import com.hamp.vid.domain.SponsorSkipUndoState
import com.hamp.vid.domain.UserFacingError

internal val YOUTUBE_VIDEO_ID_REGEX = Regex("^[\\w-]{6,20}$")

internal fun offlineCandidatesFor(uri: String?): List<PlaybackSource> =
    if (!uri.isNullOrBlank() && uri.startsWith("file:///")) {
        listOf(
            PlaybackSource(
                uri = uri,
                contentType = ContentType.PROGRESSIVE,
                qualityLabel = "Offline"
            )
        )
    } else {
        emptyList()
    }

internal fun isResolvedVideoTitle(title: String): Boolean =
    title.isNotBlank() &&
        title != "Loading video…" &&
        title != "Offline Video" &&
        !title.startsWith("Video ")

data class QueuedVideoItem(
    val videoId: String,
    val title: String,
    val channel: String,
    val thumbnail: String,
    val localUri: String? = null,
    val durationLabel: String? = null
)

data class PlayerUiState(
    val videoId: String,
    val title: String,
    val channel: String,
    val thumbnail: String,
    val offlineOnly: Boolean,
    val details: LiveVideoDetails? = null,
    val detailsLoading: Boolean = true,
    val detailsError: String? = null,
    val detailsErrorDetail: UserFacingError? = null,
    val watchNextDescription: String = "",
    val watchNextLikes: String = "",
    val watchNextRelativeDate: String = "",
    val watchNextDateText: String = "",
    val watchNextViews: String = "",
    val allCandidates: List<PlaybackSource> = emptyList(),
    val candidateIndex: Int = 0,
    val playbackError: String? = null,
    val playbackErrorDetail: UserFacingError? = null,
    val selectedQualityHeight: Int? = null,
    val autoMaxHeightCeiling: Int? = null,
    val activeTrackHeight: Int? = null,
    val availableAdaptiveHeights: List<Int> = emptyList(),
    val maxAudioBitrateBps: Long = 192_000L,
    val initialBitrateEstimateBps: Long = 1_800_000L,
    val qualityOptions: List<QualityOption> = emptyList(),
    val audioTracks: List<AudioTrackOption> = emptyList(),
    val selectedAudioTrackId: String? = null,
    val captionTracks: List<CaptionTrack> = emptyList(),
    val selectedCaptionTrackId: String? = null,
    val captionCues: List<CaptionCue> = emptyList(),
    val captionLoading: Boolean = false,
    val captionRefreshing: Boolean = false,
    val captionError: String? = null,
    val captionErrorDetail: UserFacingError? = null,
    val relatedVideos: List<LiveVideo> = emptyList(),
    val relatedLoading: Boolean = false,
    val relatedError: String? = null,
    val relatedErrorDetail: UserFacingError? = null,
    val comments: List<LiveComment> = emptyList(),
    val commentCount: Long? = null,
    val commentsLoading: Boolean = false,
    val commentsError: String? = null,
    val commentsErrorDetail: UserFacingError? = null,
    val commentsNextPage: String? = null,
    val commentsDisabled: Boolean = false,
    val commentsLoadingMore: Boolean = false,
    val commentsPageError: String? = null,
    val commentsPageErrorDetail: UserFacingError? = null,
    val commentSort: CommentSort = CommentSort.TOP,
    val commentSortTokens: Map<CommentSort, String> = emptyMap(),
    val commentRepliesByParentId: Map<String, List<LiveComment>> = emptyMap(),
    val commentRepliesNextPage: Map<String, String?> = emptyMap(),
    val loadingRepliesCommentIds: Set<String> = emptySet(),
    val expandedReplyCommentIds: Set<String> = emptySet(),
    val commentRepliesErrors: Map<String, String> = emptyMap(),
    val resolvingDownload: Boolean = false,
    val downloadSourcesRefreshing: Boolean = false,
    val downloadSourcesError: String? = null,
    val downloadSourcesErrorDetail: UserFacingError? = null,
    val videoSourcesError: String? = null,
    val videoSourcesErrorDetail: UserFacingError? = null,
    val audioSourcesError: String? = null,
    val audioSourcesErrorDetail: UserFacingError? = null,
    val feedbackMessage: String? = null,
    val feedbackError: UserFacingError? = null,
    val playbackSpeed: Float = 1.0f,
    val holdSpeed: Float = com.hamp.vid.data.PlaybackPreferences.DEFAULT_HOLD_SPEED,
    val seekIntervalSeconds: Int = com.hamp.vid.data.PlaybackPreferences.DEFAULT_SEEK_INTERVAL_SECONDS,
    val accessibilityPlayerEnabled: Boolean = false,
    val controlsTimeoutSeconds: Int = com.hamp.vid.data.PlaybackPreferences.DEFAULT_CONTROLS_TIMEOUT_SECONDS,
    val isFullscreen: Boolean = false,
    val fillScreen: Boolean = false,
    val audioOnlyMode: Boolean = false,
    val audioOnlyOverrideSource: PlaybackSource? = null,
    val localUri: String? = null,
    val playlistId: String? = null,
    val playlistName: String? = null,
    val queue: List<QueuedVideoItem> = emptyList(),
    val queueIndex: Int = 0,
    val autoplayNextEnabled: Boolean = true,
    val backgroundPlaybackEnabled: Boolean = true,
    val autoEnterPipEnabled: Boolean = true,
    val defaultOrientation: DefaultScreenOrientation = DefaultScreenOrientation.AUTO,
    val fullscreenOrientationOverride: DefaultScreenOrientation? = null,
    val transientFullscreenOrientation: DefaultScreenOrientation? = null,
    val autoFullscreenEnabled: Boolean = false,
    val showRelatedContent: Boolean = true,
    val sponsorBlockEnabled: Boolean = false,
    val sponsorBlockBehavior: SponsorSkipBehavior = SponsorSkipBehavior.AUTO_SKIP,
    val sponsorBlockCategories: Set<SponsorCategory> = SponsorCategory.defaultCategories,
    val sponsorSegments: List<SponsorSegment> = emptyList(),
    val activeSponsorSegment: SponsorSegment? = null,
    val sponsorSkipUndo: SponsorSkipUndoState? = null,
    val loopQueue: Boolean = false,
    val playedSessionVideoIds: Set<String> = emptySet(),
    val playbackSessionNonce: Int = 0,
    val historyResumedFromMs: Long? = null,
    val sleepTimerRemainingSeconds: Int? = null,
    val sleepTimerSelectedMinutes: Int? = null,
    val sleepTimerExpiredNonce: Int = 0
) {
    val activeSource: PlaybackSource?
        get() = if (audioOnlyMode && audioOnlyOverrideSource != null) {
            audioOnlyOverrideSource
        } else {
            allCandidates.getOrNull(candidateIndex)
        }
    val audioOnlySavesData: Boolean
        get() {
            val src = activeSource ?: return false
            return src.contentType == ContentType.DASH ||
                src.contentType == ContentType.HLS ||
                src.contentType == ContentType.AUDIO ||
                !src.audioUri.isNullOrBlank()
        }
    val hasPrevious: Boolean
        get() = queueIndex > 0 && queue.isNotEmpty()
    val hasExplicitNext: Boolean
        get() = queueIndex in 0 until (queue.size - 1)
    val nextQueueItem: QueuedVideoItem?
        get() {
            if (hasExplicitNext) {
                return queue.getOrNull(queueIndex + 1)
            }
            if (loopQueue && queue.size > 1) {
                return queue.firstOrNull()
            }
            if (playlistId != null || offlineOnly || !showRelatedContent) {
                return null
            }
            val candidate = relatedVideos.firstOrNull {
                it.id != videoId && it.id !in playedSessionVideoIds
            } ?: relatedVideos.firstOrNull { it.id != videoId }
            return candidate?.let {
                QueuedVideoItem(
                    videoId = it.id,
                    title = it.title,
                    channel = it.channel,
                    thumbnail = it.thumbnail,
                    durationLabel = it.duration
                )
            }
        }
    val hasAnyAdjacentTrack: Boolean
        get() = hasPrevious || nextQueueItem != null || queue.size > 1
    val qualityBadgeLabel: String
        get() {
            val active = activeSource ?: return ""
            return if (active.contentType == ContentType.DASH || active.contentType == ContentType.HLS) {
                val matchedLabel = selectedQualityHeight?.let { target ->
                    qualityOptions.firstOrNull { !it.isAuto && it.targetHeight == target }?.label
                        ?: "${target}p"
                }
                when {
                    matchedLabel != null -> matchedLabel
                    activeTrackHeight != null && activeTrackHeight > 0 -> "Auto · ${activeTrackHeight}p"
                    else -> "Auto"
                }
            } else {
                active.qualityLabel
            }
        }
    val selectedCaptionTrack: CaptionTrack?
        get() = captionTracks.firstOrNull { it.id == selectedCaptionTrackId }
    val watchUrl: String
        get() = details?.watchUrl
            ?: if (YOUTUBE_VIDEO_ID_REGEX.matches(videoId)) {
                "https://www.youtube.com/watch?v=$videoId"
            } else {
                "https://www.youtube.com"
            }
}
