package com.hamp.vid.ui.shorts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hamp.vid.data.AppErrorMapper
import com.hamp.vid.data.InMemoryPlaybackPreferences
import com.hamp.vid.data.PlaybackPreferences
import com.hamp.vid.data.ShortsMetadataStore
import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.account.YouTubeSyncRepository
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.domain.ErrorContext
import com.hamp.vid.domain.FeedPersonalizationProfile
import com.hamp.vid.domain.FeedPersonalizer
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.domain.LiveVideoDetails
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.domain.PlaybackSource
import com.hamp.vid.domain.ResolutionPurpose
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.Call

/**
 * In-memory queue holder for the active Shorts vertical-pager session so navigation
 * arguments remain tiny while preserving the full list when opening from Home or Saved Shorts.
 */
object ShortsSessionHolder {
    private val _queue = MutableStateFlow<List<LiveVideo>>(emptyList())
    val queue: StateFlow<List<LiveVideo>> = _queue.asStateFlow()

    fun setSession(videos: List<LiveVideo>) {
        _queue.value = videos.distinctBy { it.id }
    }

    fun resolveForRoute(startVideoId: String): List<LiveVideo> {
        val current = _queue.value
        if (current.any { it.id == startVideoId }) return current
        return listOf(
            LiveVideo(
                id = startVideoId,
                title = "Short",
                description = "",
                thumbnail = "https://i.ytimg.com/vi/$startVideoId/hqdefault.jpg",
                channel = "",
                channelId = "",
                publishedAt = "",
                watchUrl = "https://www.youtube.com/shorts/$startVideoId",
                isShort = true
            )
        )
    }
}

sealed interface ShortMediaState {
    data object Loading : ShortMediaState
    data class Ready(
        val source: PlaybackSource,
        val details: LiveVideoDetails,
        val candidates: List<PlaybackSource>,
        val candidateIndex: Int = 0
    ) : ShortMediaState
    data class Error(val message: String) : ShortMediaState
}

data class ShortsPlayerUiState(
    val shorts: List<LiveVideo>,
    val activeIndex: Int,
    val mediaByVideoId: Map<String, ShortMediaState> = emptyMap(),
    val isLoadingMore: Boolean = false,
    val snackbarMessage: String? = null
)

class ShortsPlayerViewModel(
    initialShorts: List<LiveVideo>,
    initialIndex: Int,
    private val youTubeRepository: YouTubeRepository,
    private val libraryRepository: LibraryRepository,
    private val shortsMetadataStore: ShortsMetadataStore,
    private val playbackPreferences: PlaybackPreferences = InMemoryPlaybackPreferences(),
    private val youTubeSyncRepository: YouTubeSyncRepository? = null
) : ViewModel() {

    val streamingCallFactory: Call.Factory
        get() = youTubeRepository.innerTube.streamingHttpClient

    val maxAutoQualityHeight: StateFlow<Int> = playbackPreferences.maxAutoQualityHeight
    val dataSaverMode: StateFlow<Boolean> = playbackPreferences.dataSaverMode
    val shortsAutoAdvance: StateFlow<Boolean> = playbackPreferences.shortsAutoAdvance

    fun toggleShortsAutoAdvance(): Boolean {
        val next = !playbackPreferences.shortsAutoAdvance.value
        playbackPreferences.setShortsAutoAdvance(next)
        _uiState.update {
            it.copy(
                snackbarMessage = if (next) "Auto-play next Short: On (3s)" else "Auto-play next Short: Off"
            )
        }
        return next
    }

    private val safeInitialIndex = if (initialShorts.isEmpty()) 0 else initialIndex.coerceIn(0, initialShorts.lastIndex)

    private val _uiState = MutableStateFlow(
        ShortsPlayerUiState(
            shorts = initialShorts,
            activeIndex = safeInitialIndex
        )
    )
    val uiState: StateFlow<ShortsPlayerUiState> = _uiState.asStateFlow()

    val likedVideoIds: StateFlow<List<String>> = libraryRepository.likedVideoIds
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val dislikedVideoIds: StateFlow<Set<String>> = libraryRepository.dislikedVideoIds
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val savedVideoIds: StateFlow<List<String>> = libraryRepository.savedVideoIds
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private var resolveJob: Job? = null
    private var prefetchJob: Job? = null
    private var loadMoreJob: Job? = null
    private var hasAttemptedLoadMore = false
    private var paginationSeed = 1
    private var emptyPaginationStreak = 0
    private var activeResolvingVideoId: String? = null
    private val recordedHistoryIds = HashSet<String>()

    init {
        shortsMetadataStore.markShorts(initialShorts.map { it.id })
        if (initialShorts.isNotEmpty()) {
            onPageSelected(safeInitialIndex)
        }
    }

    fun onPageSelected(index: Int) {
        val shorts = _uiState.value.shorts
        if (index !in shorts.indices) return
        val video = shorts[index]

        if (index >= shorts.lastIndex - 2) {
            maybeLoadMoreShorts()
        }

        val currentMedia = _uiState.value.mediaByVideoId[video.id]
        // Dedupe repeated callbacks from init + VerticalPager initial settledPage emission
        if (_uiState.value.activeIndex == index &&
            (activeResolvingVideoId == video.id && currentMedia is ShortMediaState.Loading ||
                currentMedia is ShortMediaState.Ready)
        ) {
            if (currentMedia is ShortMediaState.Ready && video.id !in recordedHistoryIds) {
                recordedHistoryIds.add(video.id)
                recordWatched(video, currentMedia.details)
            }
            return
        }

        _uiState.update { it.copy(activeIndex = index) }
        shortsMetadataStore.markShort(video.id)

        if (currentMedia is ShortMediaState.Ready) {
            if (video.id !in recordedHistoryIds) {
                recordedHistoryIds.add(video.id)
                recordWatched(video, currentMedia.details)
            }
            prefetchNext(index)
            return
        }

        resolveShort(video = video, forceRefresh = false)
        prefetchNext(index)
    }

    fun retryPage(videoId: String) {
        val video = _uiState.value.shorts.firstOrNull { it.id == videoId } ?: return
        resolveShort(video = video, forceRefresh = true)
    }

    fun resolvedDetailsFor(videoId: String): LiveVideoDetails? =
        (_uiState.value.mediaByVideoId[videoId] as? ShortMediaState.Ready)?.details

    fun onPlaybackError(videoId: String, errorMessage: String?) {
        val current = _uiState.value.mediaByVideoId[videoId]
        if (current is ShortMediaState.Ready) {
            val nextIdx = current.candidateIndex + 1
            if (nextIdx in current.candidates.indices) {
                val updated = current.copy(
                    source = current.candidates[nextIdx],
                    candidateIndex = nextIdx
                )
                _uiState.update {
                    it.copy(mediaByVideoId = it.mediaByVideoId + (videoId to updated))
                }
                return
            }
        }
        val mapped = AppErrorMapper.fromMessage(
            rawMessage = errorMessage ?: "Unable to play this Short.",
            context = ErrorContext.PLAYBACK
        )
        _uiState.update {
            it.copy(
                mediaByVideoId = it.mediaByVideoId + (videoId to ShortMediaState.Error(mapped.message))
            )
        }
    }

    fun toggleLike(video: LiveVideo) {
        val isLiked = video.id in likedVideoIds.value
        val wasDisliked = video.id in dislikedVideoIds.value
        val meta = buildMetadata(video)
        viewModelScope.launch {
            runCatching {
                libraryRepository.toggleLike(video.id, meta, currentlyLiked = isLiked)
            }.onFailure { err ->
                if (err is CancellationException) throw err
                _uiState.update { it.copy(snackbarMessage = "Could not update like right now.") }
                return@launch
            }
            val syncRepo = youTubeSyncRepository
            if (syncRepo != null && syncRepo.authManager.state.value.hasYouTubeScope) {
                val rating = if (isLiked) "none" else "like"
                syncRepo.rateVideoWithSync(video.id, rating, meta = meta)
                    .onSuccess { msg -> _uiState.update { it.copy(snackbarMessage = msg) } }
                    .onFailure { err ->
                        if (err is CancellationException) throw err
                        runCatching {
                            if (wasDisliked) {
                                libraryRepository.setDisliked(video.id, disliked = true, meta = meta)
                            } else {
                                libraryRepository.toggleLike(video.id, meta, currentlyLiked = !isLiked)
                            }
                        }
                        val mapped = AppErrorMapper.from(err, context = ErrorContext.RATING)
                        _uiState.update { it.copy(snackbarMessage = mapped.message) }
                    }
            } else {
                _uiState.update { it.copy(snackbarMessage = if (isLiked) "Like removed" else "Liked") }
            }
        }
    }

    fun ensureLiked(video: LiveVideo) {
        if (video.id in likedVideoIds.value) return
        toggleLike(video)
    }

    fun toggleDislike(video: LiveVideo) {
        val isDisliked = video.id in dislikedVideoIds.value
        val wasLiked = video.id in likedVideoIds.value
        val meta = buildMetadata(video)
        viewModelScope.launch {
            runCatching {
                libraryRepository.setDisliked(video.id, disliked = !isDisliked, meta = meta)
            }.onFailure { err ->
                if (err is CancellationException) throw err
                _uiState.update { it.copy(snackbarMessage = "Could not update reaction right now.") }
                return@launch
            }
            val syncRepo = youTubeSyncRepository
            if (syncRepo != null && syncRepo.authManager.state.value.hasYouTubeScope) {
                val rating = if (isDisliked) "none" else "dislike"
                syncRepo.rateVideoWithSync(video.id, rating, meta = meta)
                    .onSuccess { msg -> _uiState.update { it.copy(snackbarMessage = msg) } }
                    .onFailure { err ->
                        if (err is CancellationException) throw err
                        runCatching {
                            if (!isDisliked && wasLiked) {
                                libraryRepository.toggleLike(video.id, meta, currentlyLiked = false)
                            } else {
                                libraryRepository.setDisliked(video.id, disliked = isDisliked, meta = meta)
                            }
                        }
                        val mapped = AppErrorMapper.from(err, context = ErrorContext.RATING)
                        _uiState.update { it.copy(snackbarMessage = mapped.message) }
                    }
            } else {
                _uiState.update { it.copy(snackbarMessage = if (isDisliked) "Dislike removed" else "Disliked") }
            }
        }
    }

    fun toggleSave(video: LiveVideo) {
        val isSaved = video.id in savedVideoIds.value
        val meta = buildMetadata(video)
        viewModelScope.launch {
            runCatching {
                libraryRepository.toggleSave(video.id, meta, currentlySaved = isSaved)
                _uiState.update {
                    it.copy(snackbarMessage = if (isSaved) "Removed from Saved" else "Saved to Shorts")
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                _uiState.update { it.copy(snackbarMessage = "Could not update save right now.") }
            }
        }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    private fun resolveShort(video: LiveVideo, forceRefresh: Boolean) {
        resolveJob?.cancel()
        activeResolvingVideoId = video.id
        _uiState.update {
            it.copy(mediaByVideoId = it.mediaByVideoId + (video.id to ShortMediaState.Loading))
        }
        resolveJob = viewModelScope.launch {
            try {
                val details = youTubeRepository.fetchYouTubeVideo(
                    id = video.id,
                    purpose = ResolutionPurpose.PLAYBACK,
                    forceRefresh = forceRefresh
                )
                val maxHeight = effectiveMaxVideoHeight()
                val candidates = MediaSelection.selectPlaybackCandidates(
                    sources = details.nativePlaybackCandidates,
                    now = System.currentTimeMillis(),
                    preferSafeAvc = false,
                    durationSeconds = details.durationSeconds ?: 0,
                    networkMaxVideoHeight = maxHeight
                )
                val first = candidates.firstOrNull()
                if (first == null) {
                    activeResolvingVideoId = null
                    _uiState.update {
                        it.copy(
                            mediaByVideoId = it.mediaByVideoId + (
                                video.id to ShortMediaState.Error("No playable stream found for this Short.")
                            )
                        )
                    }
                    return@launch
                }
                activeResolvingVideoId = null
                _uiState.update { state ->
                    val updatedList = state.shorts.map { item ->
                        if (item.id == video.id) {
                            item.copy(
                                title = details.title.takeIf { t -> t.isNotBlank() } ?: item.title,
                                channel = details.channel.takeIf { c -> c.isNotBlank() } ?: item.channel,
                                channelId = details.channelId.takeIf { id -> id.isNotBlank() } ?: item.channelId,
                                thumbnail = details.thumbnail.takeIf { th -> th.isNotBlank() } ?: item.thumbnail,
                                views = details.views?.takeIf { v -> v.isNotBlank() } ?: item.views
                            )
                        } else {
                            item
                        }
                    }
                    state.copy(
                        shorts = updatedList,
                        mediaByVideoId = state.mediaByVideoId + (
                            video.id to ShortMediaState.Ready(
                                source = first,
                                details = details,
                                candidates = candidates,
                                candidateIndex = 0
                            )
                        )
                    )
                }
                if (recordedHistoryIds.add(video.id)) {
                    recordWatched(video, details)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                activeResolvingVideoId = null
                val mapped = AppErrorMapper.from(e, context = ErrorContext.PLAYBACK)
                _uiState.update {
                    it.copy(
                        mediaByVideoId = it.mediaByVideoId + (video.id to ShortMediaState.Error(mapped.message))
                    )
                }
            }
        }
    }

    private suspend fun buildCurrentProfile(): FeedPersonalizationProfile {
        val hist = runCatching { libraryRepository.history.first() }.getOrDefault(emptyList())
        val likes = runCatching { libraryRepository.likedVideoIds.first() }.getOrDefault(emptyList())
        val saves = runCatching { libraryRepository.savedVideoIds.first() }.getOrDefault(emptyList())
        val subs = runCatching { libraryRepository.subscriptions.first() }.getOrDefault(emptyList())
        val dislikes = runCatching { libraryRepository.dislikedVideoIds.first() }.getOrDefault(emptySet())
        val catalog = runCatching { libraryRepository.videoCatalog.first() }.getOrDefault(emptyMap())
        return FeedPersonalizer.buildProfile(
            history = hist,
            likedIds = likes,
            savedIds = saves,
            subscriptions = subs,
            dislikedIds = dislikes,
            catalog = catalog,
            recentSearches = playbackPreferences.recentSearchQueries.value,
            resetEpochMs = playbackPreferences.feedResetEpochMs.value
        )
    }

    private fun maybeLoadMoreShorts() {
        if (hasAttemptedLoadMore || loadMoreJob?.isActive == true) return
        if (_uiState.value.shorts.isEmpty()) return
        hasAttemptedLoadMore = true
        val seed = paginationSeed++
        _uiState.update { it.copy(isLoadingMore = true) }
        loadMoreJob = viewModelScope.launch {
            try {
                val activeMode = playbackPreferences.feedMode.value
                val profile = buildCurrentProfile()
                val more = youTubeRepository.fetchShortsFeed(
                    forceRefresh = true,
                    feedMode = activeMode,
                    personalizationProfile = profile,
                    refreshSeed = seed
                )
                val existingIds = _uiState.value.shorts.mapTo(HashSet()) { it.id }
                val fresh = more.filterNot { it.id in existingIds }
                if (fresh.isNotEmpty()) {
                    emptyPaginationStreak = 0
                    shortsMetadataStore.markShorts(fresh.map { it.id })
                    _uiState.update { it.copy(shorts = it.shorts + fresh, isLoadingMore = false) }
                    ShortsSessionHolder.setSession(_uiState.value.shorts)
                    hasAttemptedLoadMore = false
                } else {
                    emptyPaginationStreak += 1
                    _uiState.update { it.copy(isLoadingMore = false) }
                    // Allow a few rotating query seeds before giving up on pagination.
                    if (emptyPaginationStreak < 3) {
                        hasAttemptedLoadMore = false
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { it.copy(isLoadingMore = false) }
                // Allow retry on subsequent swipe after a transient failure.
                hasAttemptedLoadMore = false
            }
        }
    }

    private fun effectiveMaxVideoHeight(): Int {
        val pref = playbackPreferences.maxAutoQualityHeight.value
        if (playbackPreferences.dataSaverMode.value) {
            return if (pref in 1..PlaybackPreferences.DATA_SAVER_MAX_HEIGHT) {
                pref
            } else {
                PlaybackPreferences.DATA_SAVER_MAX_HEIGHT
            }
        }
        return if (pref > 0) pref else 720
    }

    private fun prefetchNext(currentIndex: Int) {
        val next = _uiState.value.shorts.getOrNull(currentIndex + 1) ?: return
        if (_uiState.value.mediaByVideoId[next.id] is ShortMediaState.Ready) return
        prefetchJob?.cancel()
        prefetchJob = viewModelScope.launch {
            try {
                youTubeRepository.prefetchYouTubeVideo(next.id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best-effort prefetch
            }
        }
    }

    private fun recordWatched(video: LiveVideo, details: LiveVideoDetails?) {
        val meta = buildMetadata(video, details)
        viewModelScope.launch {
            runCatching {
                libraryRepository.recordHistory(video.id, meta, progress = null)
            }
        }
    }

    private fun buildMetadata(video: LiveVideo, details: LiveVideoDetails? = null): LocalVideoMetadata {
        val resolvedTitle = details?.title?.takeIf { it.isNotBlank() } ?: video.title
        val resolvedChannel = details?.channel?.takeIf { it.isNotBlank() } ?: video.channel
        val resolvedThumb = details?.thumbnail?.takeIf { it.isNotBlank() } ?: video.thumbnail
        return LocalVideoMetadata(
            title = resolvedTitle,
            channel = resolvedChannel,
            thumbnail = resolvedThumb
        )
    }

    companion object {
        fun cleanDisplayTitle(raw: String): String {
            val stripped = raw
                .replace(Regex("(?i)\\s*#shorts?\\b"), "")
                .replace(Regex("\\s{2,}"), " ")
                .trim()
                .trimEnd('|', '-', '·')
                .trim()
            return stripped.ifBlank { raw.trim() }
        }
    }
}
