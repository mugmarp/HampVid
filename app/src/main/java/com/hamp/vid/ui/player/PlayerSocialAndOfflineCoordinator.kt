package com.hamp.vid.ui.player

import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.account.YouTubeAccountApi
import com.hamp.vid.data.account.YouTubeSyncRepository
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.data.db.OfflineExtrasCodec
import com.hamp.vid.data.db.OfflineVideoExtrasEntity
import com.hamp.vid.data.db.SubscriptionEntity
import com.hamp.vid.data.download.DownloadRepository
import com.hamp.vid.data.download.OfflineDownloadItem
import com.hamp.vid.domain.CaptionCue
import com.hamp.vid.domain.DownloadComposerLogic
import com.hamp.vid.domain.DownloadFormat
import com.hamp.vid.domain.DownloadRequestSpec
import com.hamp.vid.domain.LiveState
import com.hamp.vid.domain.LiveVideoDetails
import com.hamp.vid.domain.ResolutionPurpose
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Coordinates social mutations (like/dislike/save/subscribe/playlist),
 * history lookup/resume/progress persistence, downloads, and offline extras caching.
 */
internal class PlayerSocialAndOfflineCoordinator(
    private val scope: CoroutineScope,
    private val youTubeRepository: YouTubeRepository,
    private val libraryRepository: LibraryRepository,
    private val downloadRepository: DownloadRepository,
    private val youTubeSyncRepository: YouTubeSyncRepository,
    private val clockMs: () -> Long,
    private val uiState: MutableStateFlow<PlayerUiState>,
    private val activeVideoIdProvider: () -> String,
    private val isOfflineOnlyProvider: () -> Boolean,
    private val subscriptionsProvider: () -> List<SubscriptionEntity>
) {
    private var historyLookupJob: Job? = null
    private var offlineExtrasJob: Job? = null
    private var refreshDownloadSourcesJob: Job? = null
    private var activeRefreshFormat: DownloadFormat? = null

    var offlineCaptionCuesByTrackId: Map<String, List<CaptionCue>> = emptyMap()
        private set
    private var lastHistorySavedPositionMs = -1L
    var latestPlaybackPosMs: Long = 0L
        private set
    private var latestPlaybackDurMs: Long = 0L
    private var pendingHistoryProgress: Float? = null
    private var skipHistoryResumeForSession: Boolean = false

    fun resetProgressForSession() {
        lastHistorySavedPositionMs = -1L
        latestPlaybackPosMs = 0L
        latestPlaybackDurMs = 0L
    }

    fun flushPendingProgressIfMeaningful() {
        if (latestPlaybackDurMs > 0L && latestPlaybackPosMs >= 1_000L) {
            flushProgress(latestPlaybackPosMs, latestPlaybackDurMs)
        }
    }

    fun cancelOfflineExtras() {
        offlineExtrasJob?.cancel()
        offlineCaptionCuesByTrackId = emptyMap()
    }

    suspend fun awaitHistoryLookup(timeoutMs: Long = 150L) {
        kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { historyLookupJob?.join() }
    }

    fun startOfflineExtrasLookup(targetId: String) {
        offlineExtrasJob?.cancel()
        offlineCaptionCuesByTrackId = emptyMap()
        if (targetId.isBlank()) return
        offlineExtrasJob = scope.launch {
            val entity = runCatching { libraryRepository.getOfflineExtras(targetId) }.getOrNull() ?: return@launch
            if (targetId != activeVideoIdProvider() || !isOfflineOnlyProvider()) return@launch
            val decodedComments = OfflineExtrasCodec.decodeComments(entity.commentsJson)
            val decodedCaptions = OfflineExtrasCodec.decodeCaptions(entity.captionsJson)
            val cachedTracks = decodedCaptions.tracks.filter { !decodedCaptions.cuesByTrackId[it.id].isNullOrEmpty() }
            offlineCaptionCuesByTrackId = decodedCaptions.cuesByTrackId
            uiState.update { cur ->
                if (cur.videoId != targetId || !cur.offlineOnly) return@update cur
                val hydratedDetails = LiveVideoDetails(
                    id = entity.videoId,
                    title = entity.title.ifBlank { cur.title },
                    description = entity.description,
                    channel = entity.channel.ifBlank { cur.channel },
                    channelId = entity.channelId,
                    publishedAt = entity.publishedAt,
                    thumbnail = entity.thumbnail.ifBlank { cur.thumbnail },
                    watchUrl = "https://www.youtube.com/watch?v=${entity.videoId}",
                    views = entity.views,
                    likes = entity.likes,
                    duration = entity.duration,
                    durationSeconds = entity.durationSeconds,
                    nativePlaybackCandidates = cur.allCandidates,
                    captionTracks = cachedTracks,
                    livestream = false,
                    liveState = LiveState.VOD,
                    provider = "offline-cache"
                )
                val nextTitle = if (!isResolvedVideoTitle(cur.title)) {
                    entity.title.ifBlank { cur.title }
                } else cur.title
                cur.copy(
                    title = nextTitle,
                    channel = cur.channel.ifBlank { entity.channel },
                    thumbnail = cur.thumbnail.ifBlank { entity.thumbnail },
                    details = hydratedDetails,
                    detailsLoading = false,
                    comments = decodedComments,
                    commentCount = entity.commentCount,
                    commentsDisabled = entity.commentsDisabled,
                    commentsLoading = false,
                    commentsError = null,
                    captionTracks = cachedTracks
                )
            }
        }
    }

    fun startHistoryLookup(targetId: String) {
        historyLookupJob?.cancel()
        pendingHistoryProgress = null
        skipHistoryResumeForSession = false
        if (targetId.isBlank()) return
        historyLookupJob = scope.launch {
            val entry = runCatching { libraryRepository.getHistoryEntry(targetId) }.getOrNull()
            if (targetId == activeVideoIdProvider()) {
                pendingHistoryProgress = entry?.progress
            }
        }
    }

    fun resolveHistoryResumePositionMs(durationMs: Long): Long? {
        if (skipHistoryResumeForSession || durationMs < 20_000L) return null
        val progress = pendingHistoryProgress?.takeIf { it.isFinite() } ?: return null
        if (progress < 0.03f || progress >= 0.92f) return null
        val targetMs = (durationMs.toDouble() * progress.toDouble()).roundToLong()
        if (targetMs < 8_000L || (durationMs - targetMs) < 10_000L) return null
        return targetMs
    }

    fun markHistoryResumed(positionMs: Long) {
        pendingHistoryProgress = null
        skipHistoryResumeForSession = true
        uiState.update { it.copy(historyResumedFromMs = positionMs.takeIf { p -> p > 0L }) }
    }

    fun clearHistoryResumedBanner() {
        uiState.update { if (it.historyResumedFromMs == null) it else it.copy(historyResumedFromMs = null) }
    }

    fun prepareExplicitRestart() {
        pendingHistoryProgress = null
        skipHistoryResumeForSession = true
        uiState.update { if (it.historyResumedFromMs == null) it else it.copy(historyResumedFromMs = null) }
    }

    fun recordProgress(positionMs: Long, durationMs: Long) {
        if (durationMs <= 0L) return
        val clampedPos = positionMs.coerceIn(0L, durationMs)
        latestPlaybackPosMs = clampedPos
        latestPlaybackDurMs = durationMs
        if (lastHistorySavedPositionMs >= 0L && abs(clampedPos - lastHistorySavedPositionMs) < 10_000L) {
            return
        }
        lastHistorySavedPositionMs = clampedPos
        val state = uiState.value
        val targetId = state.videoId
        val meta = LocalVideoMetadata(state.title, state.channel, state.thumbnail)
        val fraction = (clampedPos.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        scope.launch {
            libraryRepository.recordHistory(targetId, meta, fraction)
        }
    }

    fun flushProgress(positionMs: Long, durationMs: Long) {
        if (durationMs <= 0L) return
        val clampedPos = positionMs.coerceIn(0L, durationMs)
        latestPlaybackPosMs = clampedPos
        latestPlaybackDurMs = durationMs
        val state = uiState.value
        if (!isResolvedVideoTitle(state.title)) {
            return
        }
        if (lastHistorySavedPositionMs >= 0L && abs(clampedPos - lastHistorySavedPositionMs) < 1_000L) {
            return
        }
        lastHistorySavedPositionMs = clampedPos
        val targetId = state.videoId
        val meta = LocalVideoMetadata(state.title, state.channel, state.thumbnail)
        val fraction = (clampedPos.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        scope.launch {
            libraryRepository.recordHistory(targetId, meta, fraction)
        }
    }

    fun toggleLike() {
        val state = uiState.value
        val targetId = state.videoId
        val meta = LocalVideoMetadata(state.title, state.channel, state.thumbnail)
        scope.launch {
            val wasLiked = libraryRepository.isVideoLiked(targetId)
            val wasDisliked = libraryRepository.isVideoDisliked(targetId)
            libraryRepository.toggleLike(targetId, meta, currentlyLiked = wasLiked)
            if (youTubeSyncRepository.authManager.state.value.hasYouTubeScope) {
                val rating = if (wasLiked) "none" else "like"
                youTubeSyncRepository.rateVideoWithSync(targetId, rating)
                    .onSuccess { msg -> uiState.update { it.copy(feedbackMessage = msg) } }
                    .onFailure { err ->
                        if (wasDisliked) {
                            libraryRepository.setDisliked(targetId, disliked = true, meta = meta)
                        } else {
                            libraryRepository.toggleLike(targetId, meta, currentlyLiked = !wasLiked)
                        }
                        uiState.update {
                            it.copy(feedbackMessage = err.message ?: "YouTube rating sync failed.")
                        }
                    }
            }
        }
    }

    fun toggleDislike() {
        val state = uiState.value
        val targetId = state.videoId
        val meta = LocalVideoMetadata(state.title, state.channel, state.thumbnail)
        scope.launch {
            val wasDisliked = libraryRepository.isVideoDisliked(targetId)
            val wasLiked = libraryRepository.isVideoLiked(targetId)
            libraryRepository.setDisliked(targetId, disliked = !wasDisliked, meta = meta)
            if (youTubeSyncRepository.authManager.state.value.hasYouTubeScope) {
                val rating = if (wasDisliked) "none" else "dislike"
                youTubeSyncRepository.rateVideoWithSync(targetId, rating)
                    .onSuccess { msg -> uiState.update { it.copy(feedbackMessage = msg) } }
                    .onFailure { err ->
                        if (!wasDisliked && wasLiked) {
                            libraryRepository.toggleLike(targetId, meta, currentlyLiked = false)
                        } else {
                            libraryRepository.setDisliked(targetId, disliked = wasDisliked, meta = meta)
                        }
                        uiState.update {
                            it.copy(feedbackMessage = err.message ?: "YouTube rating sync failed.")
                        }
                    }
            } else {
                uiState.update {
                    it.copy(feedbackMessage = if (wasDisliked) "Dislike removed" else "Disliked")
                }
            }
        }
    }

    fun toggleSave() {
        val state = uiState.value
        val targetId = state.videoId
        val meta = LocalVideoMetadata(state.title, state.channel, state.thumbnail)
        scope.launch {
            val wasSaved = libraryRepository.isVideoSaved(targetId)
            libraryRepository.toggleSave(targetId, meta, currentlySaved = wasSaved)
        }
    }

    fun toggleSubscription(): Boolean {
        val state = uiState.value
        val raw = (state.details?.channelId?.takeIf { it.isNotBlank() } ?: state.channel).trim()
        val channelId = YouTubeAccountApi.extractCanonicalChannelIdOrNull(raw) ?: raw
        if (channelId.isBlank()) return false
        val currentlySubscribed = subscriptionsProvider().any { sub ->
            sub.channelId == channelId || sub.channelId == raw
        }
        scope.launch {
            youTubeSyncRepository.toggleSubscriptionWithSync(
                channelId = channelId,
                name = state.channel.ifBlank { channelId },
                thumbnail = state.thumbnail,
                currentlySubscribed = currentlySubscribed
            ).onSuccess { msg ->
                uiState.update { it.copy(feedbackMessage = msg) }
            }.onFailure { err ->
                uiState.update { it.copy(feedbackMessage = err.message ?: "Saved locally; YouTube sync failed.") }
            }
        }
        return !currentlySubscribed
    }

    fun isChannelSubscribed(): Boolean {
        val state = uiState.value
        val raw = (state.details?.channelId?.takeIf { it.isNotBlank() } ?: state.channel).trim()
        val canonical = YouTubeAccountApi.extractCanonicalChannelIdOrNull(raw) ?: raw
        return canonical.isNotBlank() && subscriptionsProvider().any { sub ->
            sub.channelId == canonical || sub.channelId == raw
        }
    }

    fun togglePlaylistMembership(playlistId: String, playlistName: String, currentlyAdded: Boolean) {
        val state = uiState.value
        val targetId = state.videoId
        val meta = LocalVideoMetadata(state.title, state.channel, state.thumbnail)
        scope.launch {
            if (currentlyAdded) {
                youTubeSyncRepository.removeVideoFromPlaylistWithSync(playlistId, targetId)
                    .onSuccess { msg ->
                        uiState.update { it.copy(feedbackMessage = "$msg ($playlistName)") }
                    }
                    .onFailure { err ->
                        uiState.update { it.copy(feedbackMessage = err.message ?: "Could not update playlist.") }
                    }
            } else {
                youTubeSyncRepository.addVideoToPlaylistWithSync(playlistId, targetId, meta)
                    .onSuccess { msg ->
                        uiState.update { it.copy(feedbackMessage = "$msg ($playlistName)") }
                    }
                    .onFailure { err ->
                        uiState.update { it.copy(feedbackMessage = err.message ?: "Could not add to playlist.") }
                    }
            }
        }
    }

    fun startDownload(format: DownloadFormat) = startDownload(DownloadRequestSpec(format = format))

    fun startDownload(spec: DownloadRequestSpec) {
        val currentState = uiState.value
        val targetId = currentState.videoId
        val format = spec.format
        if (currentState.detailsLoading) {
            uiState.update {
                it.copy(feedbackMessage = "Video information is still loading. Please wait.")
            }
            return
        }
        if (currentState.resolvingDownload) return
        scope.launch {
            uiState.update { it.copy(resolvingDownload = true) }
            val detailsResult = if (currentState.details != null) {
                Result.success(currentState.details)
            } else {
                runCatching {
                    val purpose = if (format == DownloadFormat.AUDIO) {
                        ResolutionPurpose.DOWNLOAD_AUDIO
                    } else {
                        ResolutionPurpose.DOWNLOAD_VIDEO
                    }
                    youTubeRepository.fetchYouTubeVideo(targetId, purpose)
                }
            }
            val resolvedDetails = detailsResult.getOrElse { err ->
                uiState.update {
                    it.copy(
                        resolvingDownload = false,
                        feedbackMessage = err.message ?: "Stream extraction failed."
                    )
                }
                return@launch
            }
            if (uiState.value.videoId == targetId && uiState.value.details == null) {
                uiState.update { it.copy(details = resolvedDetails) }
            }
            downloadRepository.startDownload(resolvedDetails, spec)
                .onSuccess {
                    cacheOfflineExtrasForDownload(resolvedDetails, spec)
                    uiState.update {
                        it.copy(
                            resolvingDownload = false,
                            feedbackMessage = "Download queued: ${resolvedDetails.title.ifBlank { targetId }}"
                        )
                    }
                }
                .onFailure { err ->
                    uiState.update {
                        it.copy(
                            resolvingDownload = false,
                            feedbackMessage = err.message ?: "Download source could not be resolved."
                        )
                    }
                }
        }
    }

    fun retryDownload(item: OfflineDownloadItem) {
        scope.launch {
            runCatching {
                downloadRepository.resumeOrRetryDownload(item)
                uiState.update { it.copy(feedbackMessage = "Retrying ${DownloadComposerLogic.formatDownloadBadge(item)}…") }
            }.onFailure { err ->
                uiState.update { it.copy(feedbackMessage = err.message ?: "Could not retry download.") }
            }
        }
    }

    fun refreshDownloadSources(targetId: String, format: DownloadFormat) {
        if (isOfflineOnlyProvider()) return
        if (refreshDownloadSourcesJob?.isActive == true && activeRefreshFormat == format) return
        refreshDownloadSourcesJob?.cancel()
        activeRefreshFormat = format
        refreshDownloadSourcesJob = scope.launch {
            uiState.update { it.copy(downloadSourcesRefreshing = true, downloadSourcesError = null) }
            val purpose = if (format == DownloadFormat.AUDIO) {
                ResolutionPurpose.DOWNLOAD_AUDIO
            } else {
                ResolutionPurpose.DOWNLOAD_VIDEO
            }
            try {
                val refreshed = youTubeRepository.fetchYouTubeVideo(targetId, purpose, forceRefresh = true)
                if (activeVideoIdProvider() != targetId) return@launch
                uiState.update { state ->
                    val existing = state.details
                    val mergedCandidates = if (existing != null) {
                        (refreshed.nativePlaybackCandidates + existing.nativePlaybackCandidates)
                            .distinctBy { "${it.contentType}:${it.formatId}:${it.uri}" }
                    } else {
                        refreshed.nativePlaybackCandidates
                    }
                    val mergedDetails = (existing ?: refreshed).copy(
                        nativePlaybackCandidates = mergedCandidates,
                        captionTracks = refreshed.captionTracks.ifEmpty { existing?.captionTracks.orEmpty() }
                    )
                    state.copy(
                        details = mergedDetails,
                        captionTracks = state.captionTracks.ifEmpty { mergedDetails.captionTracks },
                        downloadSourcesRefreshing = false,
                        downloadSourcesError = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (err: Exception) {
                if (activeVideoIdProvider() != targetId) return@launch
                uiState.update {
                    it.copy(
                        downloadSourcesRefreshing = false,
                        downloadSourcesError = err.message ?: "Could not refresh download formats."
                    )
                }
            } finally {
                if (activeRefreshFormat == format) {
                    activeRefreshFormat = null
                }
            }
        }
    }

    private fun cacheOfflineExtrasForDownload(details: LiveVideoDetails, spec: DownloadRequestSpec) {
        val currentState = uiState.value
        val existingStateComments = if (currentState.videoId == details.id) currentState.comments else emptyList()
        val existingStateCommentCount = if (currentState.videoId == details.id) currentState.commentCount else null
        val existingStateDisabled = if (currentState.videoId == details.id) currentState.commentsDisabled else false
        val availableCaptionTracks = if (currentState.videoId == details.id) {
            (currentState.captionTracks + details.captionTracks).distinctBy { it.id }
        } else {
            details.captionTracks
        }
        downloadRepository.launchBackgroundTask {
            val existingRow = runCatching { libraryRepository.getOfflineExtras(details.id) }.getOrNull()

            var commentsToSave = existingStateComments
            var commentCount = existingStateCommentCount
            var commentsDisabled = existingStateDisabled
            if (spec.saveComments && commentsToSave.isEmpty() && !commentsDisabled && YOUTUBE_VIDEO_ID_REGEX.matches(details.id)) {
                runCatching { youTubeRepository.fetchYouTubeComments(details.id) }.onSuccess { resp ->
                    commentsToSave = resp.items
                    commentCount = resp.commentCount
                    commentsDisabled = resp.disabled
                }
            }

            val tracksToFetch = if (spec.includeCaptions) {
                val selectedIds = spec.captionTrackIds.toSet()
                val explicit = if (selectedIds.isNotEmpty()) {
                    availableCaptionTracks.filter { it.id in selectedIds }
                        .take(DownloadComposerLogic.MAX_SELECTED_CAPTION_TRACKS)
                } else {
                    emptyList()
                }
                explicit.ifEmpty {
                    listOfNotNull(OfflineExtrasCodec.selectPreferredOfflineCaptionTrack(availableCaptionTracks))
                }
            } else {
                emptyList()
            }

            val cuesMap = mutableMapOf<String, List<CaptionCue>>()
            tracksToFetch.forEach { track ->
                val cues = runCatching { youTubeRepository.loadCaptions(track) }.getOrNull()
                if (!cues.isNullOrEmpty()) {
                    cuesMap[track.id] = cues
                }
            }

            val merged = DownloadComposerLogic.mergeOfflineExtras(
                existingCommentsJson = existingRow?.commentsJson,
                existingCommentCount = existingRow?.commentCount,
                existingCommentsDisabled = existingRow?.commentsDisabled ?: false,
                existingCaptionsJson = existingRow?.captionsJson,
                existingCaptionsLang = existingRow?.captionsLang,
                newComments = commentsToSave,
                newCommentCount = commentCount,
                newCommentsDisabled = commentsDisabled,
                saveComments = spec.saveComments,
                newCaptionTracks = tracksToFetch,
                newCaptionCues = cuesMap,
                includeCaptions = spec.includeCaptions
            )

            runCatching {
                libraryRepository.saveOfflineExtras(
                    OfflineVideoExtrasEntity(
                        videoId = details.id,
                        title = details.title,
                        channel = details.channel,
                        channelId = details.channelId,
                        thumbnail = details.thumbnail,
                        description = details.description,
                        publishedAt = details.publishedAt,
                        views = details.views,
                        likes = details.likes,
                        duration = details.duration,
                        durationSeconds = details.durationSeconds,
                        commentsJson = merged.commentsJson,
                        commentCount = merged.commentCount,
                        commentsDisabled = merged.commentsDisabled,
                        captionsJson = merged.captionsJson,
                        captionsLang = merged.captionsLang,
                        updatedAt = clockMs()
                    )
                )
            }
            if (merged.captions.tracks.isNotEmpty()) {
                runCatching { downloadRepository.markHasCaptions(details.id, true) }
            }
        }
    }

    fun removeDownloadFormat(item: OfflineDownloadItem) {
        scope.launch {
            runCatching {
                downloadRepository.removeDownload(item.fileName)
                val stillHasVideo = downloadRepository.downloads.value.any { it.videoId == item.videoId }
                if (!stillHasVideo) {
                    libraryRepository.deleteOfflineExtras(item.videoId)
                }
                uiState.update { it.copy(feedbackMessage = "Removed ${DownloadComposerLogic.formatDownloadBadge(item)}.") }
            }.onFailure { err ->
                uiState.update { it.copy(feedbackMessage = err.message ?: "Could not remove saved format.") }
            }
        }
    }

    fun deleteDownloadsForVideo(targetId: String) {
        scope.launch {
            downloadRepository.removeDownloadsByVideoId(targetId)
            runCatching { libraryRepository.deleteOfflineExtras(targetId) }
            uiState.update { it.copy(feedbackMessage = "Removed saved formats for this video.") }
        }
    }
}
