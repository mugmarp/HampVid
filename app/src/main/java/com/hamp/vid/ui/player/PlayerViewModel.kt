package com.hamp.vid.ui.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.account.YouTubeAccountApi
import com.hamp.vid.data.account.YouTubeSyncRepository
import com.hamp.vid.data.captions.CaptionsService
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.data.db.PlaylistModel
import com.hamp.vid.data.download.DownloadRepository
import com.hamp.vid.data.download.OfflineDownloadItem
import com.hamp.vid.domain.CaptionCue
import com.hamp.vid.domain.CaptionTrack
import com.hamp.vid.domain.ContentType
import com.hamp.vid.domain.DownloadFormat
import com.hamp.vid.domain.LiveComment
import com.hamp.vid.domain.LiveState
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.domain.LiveVideoDetails
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.domain.PlaybackSource
import com.hamp.vid.domain.ResolutionPurpose
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlayerUiState(
    val videoId: String,
    val title: String,
    val channel: String,
    val thumbnail: String,
    val offlineOnly: Boolean,
    val details: LiveVideoDetails? = null,
    val detailsLoading: Boolean = true,
    val detailsError: String? = null,
    val allCandidates: List<PlaybackSource> = emptyList(),
    val candidateIndex: Int = 0,
    val playbackError: String? = null,
    val captionTracks: List<CaptionTrack> = emptyList(),
    val selectedCaptionTrackId: String? = null,
    val captionCues: List<CaptionCue> = emptyList(),
    val captionLoading: Boolean = false,
    val captionRefreshing: Boolean = false,
    val captionError: String? = null,
    val relatedVideos: List<LiveVideo> = emptyList(),
    val relatedLoading: Boolean = false,
    val relatedError: String? = null,
    val comments: List<LiveComment> = emptyList(),
    val commentCount: Long? = null,
    val commentsLoading: Boolean = false,
    val commentsError: String? = null,
    val commentsNextPage: String? = null,
    val commentsDisabled: Boolean = false,
    val commentsLoadingMore: Boolean = false,
    val commentsPageError: String? = null,
    val resolvingDownload: Boolean = false,
    val feedbackMessage: String? = null,
    val playbackSpeed: Float = 1.0f,
    val isFullscreen: Boolean = false,
    val fillScreen: Boolean = false
) {
    val activeSource: PlaybackSource? get() = allCandidates.getOrNull(candidateIndex)
    val selectedCaptionTrack: CaptionTrack?
        get() = captionTracks.firstOrNull { it.id == selectedCaptionTrackId }
    val watchUrl: String
        get() = details?.watchUrl
            ?: if (Regex("^[\\w-]{6,20}$").matches(videoId)) {
                "https://www.youtube.com/watch?v=$videoId"
            } else {
                "https://www.youtube.com"
            }
}

class PlayerViewModel(
    private val videoId: String,
    initialTitle: String?,
    initialChannel: String?,
    initialThumbnail: String?,
    private val localUri: String?,
    private val youTubeRepository: YouTubeRepository,
    private val libraryRepository: LibraryRepository,
    private val downloadRepository: DownloadRepository,
    private val youTubeSyncRepository: YouTubeSyncRepository
) : ViewModel() {

    private val offlineCandidate: List<PlaybackSource> =
        if (!localUri.isNullOrBlank() && localUri.startsWith("file:///")) {
            listOf(
                PlaybackSource(
                    uri = localUri,
                    contentType = ContentType.PROGRESSIVE,
                    qualityLabel = "Offline"
                )
            )
        } else {
            emptyList()
        }

    private val offlineOnly = !localUri.isNullOrBlank()

    private val _uiState = MutableStateFlow(
        PlayerUiState(
            videoId = videoId,
            title = initialTitle ?: if (offlineOnly) "Offline Video" else "Loading video…",
            channel = initialChannel ?: "",
            thumbnail = initialThumbnail ?: "",
            offlineOnly = offlineOnly,
            detailsLoading = !offlineOnly,
            allCandidates = offlineCandidate,
            commentsLoading = !offlineOnly
        )
    )
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    val isLiked: StateFlow<Boolean> = libraryRepository.likedVideoIds
        .map { videoId in it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val isSaved: StateFlow<Boolean> = libraryRepository.savedVideoIds
        .map { videoId in it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val playlists: StateFlow<List<PlaylistModel>> = libraryRepository.playlists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val subscriptions = libraryRepository.subscriptions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val downloads: StateFlow<List<OfflineDownloadItem>> = downloadRepository.downloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private var detailsJob: Job? = null
    private var relatedJob: Job? = null
    private var commentsJob: Job? = null
    private var captionJob: Job? = null
    private var lastExpiryRecoveryAt = 0L
    private var lastHistorySavedPositionMs = -1L
    private var preferSafeAvc: Boolean = MediaSelection.isRiskyVideoDecoder()

    var savedPositionMs: Long = 0L
        private set

    var savedAutoPlay: Boolean = true
        private set

    fun savePlaybackSnapshot(positionMs: Long, autoPlay: Boolean) {
        savedPositionMs = positionMs.coerceAtLeast(0L)
        savedAutoPlay = autoPlay
    }

    init {
        if (!initialTitle.isNullOrBlank()) {
            viewModelScope.launch {
                libraryRepository.recordHistory(
                    videoId,
                    LocalVideoMetadata(initialTitle, initialChannel.orEmpty(), initialThumbnail.orEmpty()),
                    progress = null
                )
            }
        }
        if (!offlineOnly) {
            loadDetails()
            loadRelated()
            loadComments()
        }
    }

    fun retryDetails() {
        if (offlineOnly) return
        _uiState.update { it.copy(candidateIndex = 0, playbackError = null) }
        loadDetails()
    }

    fun retryRelated() {
        if (!offlineOnly) loadRelated()
    }

    fun retryComments() {
        if (!offlineOnly) loadComments()
    }

    fun selectCandidate(index: Int) {
        val candidates = _uiState.value.allCandidates
        val chosen = candidates.getOrNull(index) ?: return
        if (!_uiState.value.offlineOnly && !MediaSelection.isFreshRemoteSource(chosen)) {
            retryDetails()
            return
        }
        _uiState.update { it.copy(candidateIndex = index, playbackError = null) }
    }

    fun setPlaybackSpeed(speed: Float) {
        _uiState.update { it.copy(playbackSpeed = speed.coerceIn(0.25f, 2.0f)) }
    }

    fun setFullscreen(fullscreen: Boolean) {
        _uiState.update { it.copy(isFullscreen = fullscreen) }
    }

    fun toggleFullscreen() {
        _uiState.update { it.copy(isFullscreen = !it.isFullscreen) }
    }

    fun toggleFillScreen(): Boolean {
        var next = false
        _uiState.update {
            next = !it.fillScreen
            it.copy(fillScreen = next)
        }
        return next
    }

    fun switchToSafeAvcFallback(): Boolean {
        val state = _uiState.value
        val active = state.activeSource
        val alreadySafeAvc = active != null &&
            (active.height ?: 0) in 1..720 &&
            (active.codecs.any { it.startsWith("avc1", ignoreCase = true) } ||
                (active.contentType == ContentType.PROGRESSIVE && active.codecs.isEmpty()))
        preferSafeAvc = true
        if (alreadySafeAvc) return false
        val details = state.details ?: return false
        val reranked = MediaSelection.selectPlaybackCandidates(
            sources = details.nativePlaybackCandidates,
            preferSafeAvc = true
        )
        val firstReranked = reranked.firstOrNull() ?: return false
        if (active != null && firstReranked.uri == active.uri && firstReranked.audioUri == active.audioUri) {
            return false
        }
        _uiState.update {
            it.copy(
                allCandidates = offlineCandidate + reranked,
                candidateIndex = 0,
                playbackError = null
            )
        }
        return true
    }

    fun onPlaybackFailed(errorMessage: String?): Boolean {
        val state = _uiState.value
        val nextIndex = state.allCandidates.withIndex()
            .firstOrNull { (idx, candidate) ->
                idx > state.candidateIndex &&
                    (candidate.uri.startsWith("file:///") || MediaSelection.isFreshRemoteSource(candidate))
            }?.index
        if (nextIndex != null) {
            _uiState.update { it.copy(candidateIndex = nextIndex, playbackError = null) }
            return true
        }
        val current = state.activeSource
        val now = System.currentTimeMillis()
        if (!state.offlineOnly && current != null && now - lastExpiryRecoveryAt >= 30_000L) {
            lastExpiryRecoveryAt = now
            retryDetails()
            return true
        }
        _uiState.update {
            val label = current?.qualityLabel?.takeIf { q -> q.isNotBlank() } ?: "stream"
            val detail = errorMessage?.takeIf { msg -> msg.isNotBlank() } ?: "Stream refused or unreachable."
            it.copy(playbackError = "Native playback failed ($label): $detail")
        }
        return false
    }

    fun selectCaptionTrack(trackId: String?) {
        captionJob?.cancel()
        if (trackId == null) {
            _uiState.update {
                it.copy(
                    selectedCaptionTrackId = null,
                    captionCues = emptyList(),
                    captionLoading = false,
                    captionError = null
                )
            }
            return
        }
        val track = _uiState.value.captionTracks.firstOrNull { it.id == trackId } ?: return
        _uiState.update {
            it.copy(
                selectedCaptionTrackId = trackId,
                captionCues = emptyList(),
                captionLoading = true,
                captionError = null
            )
        }
        captionJob = viewModelScope.launch {
            runCatching { youTubeRepository.loadCaptions(track) }
                .onSuccess { cues ->
                    _uiState.update {
                        if (it.selectedCaptionTrackId == trackId) {
                            it.copy(captionCues = cues, captionLoading = false, captionError = null)
                        } else it
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        if (it.selectedCaptionTrackId == trackId) {
                            it.copy(
                                captionLoading = false,
                                captionError = err.message ?: "Captions could not be loaded."
                            )
                        } else it
                    }
                }
        }
    }

    fun retryCaptions() {
        selectCaptionTrack(_uiState.value.selectedCaptionTrackId)
    }

    fun refreshCaptionTracks() {
        if (offlineOnly) return
        viewModelScope.launch {
            _uiState.update { it.copy(captionRefreshing = true, captionError = null) }
            runCatching { youTubeRepository.fetchYouTubeVideo(videoId, ResolutionPurpose.PLAYBACK) }
                .onSuccess { details ->
                    val refreshedCandidates = MediaSelection.selectPlaybackCandidates(
                        sources = details.nativePlaybackCandidates,
                        preferSafeAvc = preferSafeAvc
                    )
                    _uiState.update { cur ->
                        val updatedCandidates = if (refreshedCandidates.isNotEmpty()) {
                            offlineCandidate + refreshedCandidates
                        } else {
                            cur.allCandidates
                        }
                        val nextIdx = if (refreshedCandidates.isNotEmpty()) 0 else cur.candidateIndex
                        cur.copy(
                            details = details,
                            title = details.title,
                            channel = details.channel,
                            thumbnail = details.thumbnail,
                            allCandidates = updatedCandidates,
                            candidateIndex = nextIdx,
                            captionTracks = details.captionTracks,
                            captionRefreshing = false
                        )
                    }
                    val selectedId = _uiState.value.selectedCaptionTrackId
                    if (selectedId != null) {
                        selectCaptionTrack(selectedId)
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            captionRefreshing = false,
                            captionError = err.message ?: "Caption tracks could not be refreshed."
                        )
                    }
                }
        }
    }

    fun captionAt(seconds: Double): String {
        val cues = _uiState.value.captionCues
        if (cues.isEmpty()) return ""
        return CaptionsService.captionAt(cues, seconds)
    }

    fun loadMoreComments() {
        val state = _uiState.value
        val next = state.commentsNextPage ?: return
        if (offlineOnly || state.commentsLoadingMore) return
        viewModelScope.launch {
            _uiState.update { it.copy(commentsLoadingMore = true, commentsPageError = null) }
            runCatching { youTubeRepository.fetchYouTubeComments(videoId, next) }
                .onSuccess { resp ->
                    _uiState.update { cur ->
                        val merged = (cur.comments + resp.items).distinctBy { it.id }
                        cur.copy(
                            comments = merged,
                            commentsNextPage = resp.nextPage,
                            commentsLoadingMore = false,
                            commentsPageError = null
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            commentsLoadingMore = false,
                            commentsPageError = err.message ?: "More comments could not be loaded."
                        )
                    }
                }
        }
    }

    fun recordProgress(positionMs: Long, durationMs: Long) {
        if (durationMs <= 0L) return
        if (lastHistorySavedPositionMs >= 0L && kotlin.math.abs(positionMs - lastHistorySavedPositionMs) < 10_000L) {
            return
        }
        lastHistorySavedPositionMs = positionMs
        val state = _uiState.value
        val meta = LocalVideoMetadata(state.title, state.channel, state.thumbnail)
        val fraction = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        viewModelScope.launch {
            libraryRepository.recordHistory(videoId, meta, fraction)
        }
    }

    fun toggleLike() {
        val state = _uiState.value
        val meta = LocalVideoMetadata(state.title, state.channel, state.thumbnail)
        viewModelScope.launch {
            libraryRepository.toggleLike(videoId, meta, currentlyLiked = isLiked.value)
        }
    }

    fun toggleSave() {
        val state = _uiState.value
        val meta = LocalVideoMetadata(state.title, state.channel, state.thumbnail)
        viewModelScope.launch {
            libraryRepository.toggleSave(videoId, meta, currentlySaved = isSaved.value)
        }
    }

    fun toggleSubscription(): Boolean {
        val state = _uiState.value
        val raw = (state.details?.channelId?.takeIf { it.isNotBlank() } ?: state.channel).trim()
        val channelId = YouTubeAccountApi.extractCanonicalChannelIdOrNull(raw) ?: raw
        if (channelId.isBlank()) return false
        val currentlySubscribed = subscriptions.value.any { sub ->
            sub.channelId == channelId || sub.channelId == raw
        }
        viewModelScope.launch {
            youTubeSyncRepository.toggleSubscriptionWithSync(
                channelId = channelId,
                name = state.channel.ifBlank { channelId },
                thumbnail = state.thumbnail,
                currentlySubscribed = currentlySubscribed
            ).onSuccess { msg ->
                _uiState.update { it.copy(feedbackMessage = msg) }
            }.onFailure { err ->
                _uiState.update { it.copy(feedbackMessage = err.message ?: "Saved locally; YouTube sync failed.") }
            }
        }
        return !currentlySubscribed
    }

    fun isChannelSubscribed(): Boolean {
        val state = _uiState.value
        val raw = (state.details?.channelId?.takeIf { it.isNotBlank() } ?: state.channel).trim()
        val canonical = YouTubeAccountApi.extractCanonicalChannelIdOrNull(raw) ?: raw
        return canonical.isNotBlank() && subscriptions.value.any { sub ->
            sub.channelId == canonical || sub.channelId == raw
        }
    }

    fun togglePlaylistMembership(playlistId: String, playlistName: String, currentlyAdded: Boolean) {
        val state = _uiState.value
        val meta = LocalVideoMetadata(state.title, state.channel, state.thumbnail)
        viewModelScope.launch {
            if (currentlyAdded) {
                youTubeSyncRepository.removeVideoFromPlaylistWithSync(playlistId, videoId)
                    .onSuccess { msg ->
                        _uiState.update { it.copy(feedbackMessage = "$msg ($playlistName)") }
                    }
                    .onFailure { err ->
                        _uiState.update { it.copy(feedbackMessage = err.message ?: "Could not update playlist.") }
                    }
            } else {
                youTubeSyncRepository.addVideoToPlaylistWithSync(playlistId, videoId, meta)
                    .onSuccess { msg ->
                        _uiState.update { it.copy(feedbackMessage = "$msg ($playlistName)") }
                    }
                    .onFailure { err ->
                        _uiState.update { it.copy(feedbackMessage = err.message ?: "Could not add to playlist.") }
                    }
            }
        }
    }

    fun startDownload(format: DownloadFormat) {
        val currentState = _uiState.value
        if (currentState.detailsLoading) {
            _uiState.update {
                it.copy(feedbackMessage = "Video information is still loading. Please wait.")
            }
            return
        }
        if (currentState.resolvingDownload) return
        viewModelScope.launch {
            _uiState.update { it.copy(resolvingDownload = true) }
            val detailsResult = if (currentState.details != null) {
                Result.success(currentState.details)
            } else {
                runCatching {
                    val purpose = if (format == DownloadFormat.AUDIO) {
                        ResolutionPurpose.DOWNLOAD_AUDIO
                    } else {
                        ResolutionPurpose.DOWNLOAD_VIDEO
                    }
                    youTubeRepository.fetchYouTubeVideo(videoId, purpose)
                }
            }
            val resolvedDetails = detailsResult.getOrElse { err ->
                _uiState.update {
                    it.copy(
                        resolvingDownload = false,
                        feedbackMessage = err.message ?: "Stream extraction failed."
                    )
                }
                return@launch
            }
            if (currentState.details == null) {
                _uiState.update { it.copy(details = resolvedDetails) }
            }
            downloadRepository.startDownload(resolvedDetails, format)
                .onSuccess { item ->
                    _uiState.update {
                        it.copy(
                            resolvingDownload = false,
                            feedbackMessage = "Download queued: ${item.fileName}"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            resolvingDownload = false,
                            feedbackMessage = err.message ?: "Download source could not be resolved."
                        )
                    }
                }
        }
    }

    fun deleteDownloadsForVideo() {
        viewModelScope.launch {
            downloadRepository.removeDownloadsByVideoId(videoId)
            _uiState.update { it.copy(feedbackMessage = "Removed saved formats for this video.") }
        }
    }

    fun clearFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    private fun loadDetails() {
        detailsJob?.cancel()
        if (!Regex("^[\\w-]{6,20}$").matches(videoId)) {
            _uiState.update { it.copy(detailsLoading = false, detailsError = "This video link is invalid.") }
            return
        }
        _uiState.update { it.copy(detailsLoading = true, detailsError = null) }
        detailsJob = viewModelScope.launch {
            runCatching {
                val details = youTubeRepository.fetchYouTubeVideo(videoId, ResolutionPurpose.PLAYBACK)
                val candidates = MediaSelection.selectPlaybackCandidates(
                    sources = details.nativePlaybackCandidates,
                    preferSafeAvc = preferSafeAvc
                )
                if (candidates.isEmpty()) {
                    val msg = if (details.liveState == LiveState.UPCOMING) {
                        "This livestream has not started yet (Upcoming)."
                    } else {
                        "No unexpired playback source is available. Retry to resolve fresh media."
                    }
                    throw IllegalStateException(msg)
                }
                details to candidates
            }.onSuccess { (details, candidates) ->
                _uiState.update { cur ->
                    cur.copy(
                        details = details,
                        title = details.title,
                        channel = details.channel,
                        thumbnail = details.thumbnail,
                        detailsLoading = false,
                        detailsError = null,
                        allCandidates = offlineCandidate + candidates,
                        captionTracks = details.captionTracks,
                        playbackError = null
                    )
                }
                libraryRepository.recordHistory(
                    videoId,
                    LocalVideoMetadata(details.title, details.channel, details.thumbnail),
                    progress = null
                )
            }.onFailure { err ->
                val message = err.message ?: "Video details could not be loaded."
                _uiState.update {
                    it.copy(
                        detailsLoading = false,
                        detailsError = message
                    )
                }
            }
        }
    }

    private fun loadRelated() {
        relatedJob?.cancel()
        if (!Regex("^[\\w-]{6,20}$").matches(videoId)) return
        _uiState.update { it.copy(relatedLoading = true, relatedError = null) }
        relatedJob = viewModelScope.launch {
            runCatching { youTubeRepository.fetchYouTubeRelated(videoId) }
                .onSuccess { items ->
                    _uiState.update { it.copy(relatedVideos = items, relatedLoading = false) }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            relatedLoading = false,
                            relatedError = err.message ?: "Related videos could not be loaded."
                        )
                    }
                }
        }
    }

    private fun loadComments() {
        commentsJob?.cancel()
        if (!Regex("^[\\w-]{6,20}$").matches(videoId)) return
        _uiState.update { it.copy(commentsLoading = true, commentsError = null) }
        commentsJob = viewModelScope.launch {
            runCatching { youTubeRepository.fetchYouTubeComments(videoId) }
                .onSuccess { resp ->
                    _uiState.update {
                        it.copy(
                            comments = resp.items,
                            commentCount = resp.commentCount,
                            commentsNextPage = resp.nextPage,
                            commentsDisabled = resp.disabled,
                            commentsLoading = false,
                            commentsError = null
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            commentsLoading = false,
                            commentsError = err.message ?: "Comments could not be loaded."
                        )
                    }
                }
        }
    }
}
