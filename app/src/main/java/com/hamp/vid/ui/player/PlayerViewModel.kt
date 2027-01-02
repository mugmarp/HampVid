package com.hamp.vid.ui.player

import androidx.annotation.VisibleForTesting
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hamp.vid.data.DefaultScreenOrientation
import com.hamp.vid.data.InMemoryPlaybackPreferences
import com.hamp.vid.data.PlaybackPreferences
import com.hamp.vid.data.SponsorBlockApi
import com.hamp.vid.data.SponsorBlockClient
import com.hamp.vid.data.SubscriptionBadgeTracker
import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.account.YouTubeSyncRepository
import com.hamp.vid.data.captions.CaptionsService
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.data.db.PlaylistModel
import com.hamp.vid.data.download.DownloadRepository
import com.hamp.vid.data.download.OfflineDownloadItem
import com.hamp.vid.domain.ContentType
import com.hamp.vid.domain.DownloadFormat
import com.hamp.vid.domain.DownloadRequestSpec
import com.hamp.vid.domain.LiveState
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.domain.LiveVideoDetails
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.domain.NetworkPlaybackProfile
import com.hamp.vid.domain.QualityOption
import com.hamp.vid.domain.ResolutionPurpose
import com.hamp.vid.playback.PlaybackHostState
import com.hamp.vid.playback.PlaybackSessionController
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.Call

class PlayerViewModel(
    videoId: String,
    initialTitle: String?,
    initialChannel: String?,
    initialThumbnail: String?,
    localUri: String?,
    private val youTubeRepository: YouTubeRepository,
    private val libraryRepository: LibraryRepository,
    private val downloadRepository: DownloadRepository,
    youTubeSyncRepository: YouTubeSyncRepository,
    initialNetworkProfile: NetworkPlaybackProfile = NetworkPlaybackProfile.UNCONSTRAINED_DEFAULT,
    clockMs: () -> Long = { System.currentTimeMillis() },
    initialPlaylistId: String? = null,
    initialQueueIndex: Int = 0,
    queueOfflineDownloads: Boolean = false,
    private val playbackPreferences: PlaybackPreferences = InMemoryPlaybackPreferences(),
    private val subscriptionBadgeTracker: SubscriptionBadgeTracker? = null,
    sponsorBlockApi: SponsorBlockApi = SponsorBlockClient.shared
) : ViewModel(), PlaybackSessionController {

    /** Minimal HTTP call-factory contract for ExoPlayer media streaming without exposing raw OkHttpClient. */
    override val streamingCallFactory: Call.Factory
        get() = youTubeRepository.innerTube.streamingHttpClient

    private var activeVideoId: String = videoId
    private var activeLocalUri: String? = localUri

    private val activeOfflineOnly: Boolean
        get() = !activeLocalUri.isNullOrBlank()

    private val initialOfflineCandidates = offlineCandidatesFor(localUri)
    private val initialOfflineOnly = !localUri.isNullOrBlank()
    private val initialTitleResolved = initialTitle ?: if (initialOfflineOnly) "Offline Video" else "Loading video…"
    private val initialQueueItem = QueuedVideoItem(
        videoId = videoId,
        title = initialTitleResolved,
        channel = initialChannel ?: "",
        thumbnail = initialThumbnail ?: "",
        localUri = localUri
    )

    private val initialAutoCeilingValue: Int? = run {
        val decoderCap = if (MediaSelection.isRiskyVideoDecoder()) 720 else 1080
        val netCap = initialNetworkProfile.initialMaxVideoHeight
        val userMaxCap = playbackPreferences.maxAutoQualityHeight.value.takeIf { it > 0 }
        val dataSaverCap = if (playbackPreferences.dataSaverMode.value && initialNetworkProfile.isMetered) {
            PlaybackPreferences.DATA_SAVER_MAX_HEIGHT
        } else {
            null
        }
        listOfNotNull(decoderCap, netCap, userMaxCap, dataSaverCap).minOrNull()
    }

    private val _uiState = MutableStateFlow(
        PlayerUiState(
            videoId = videoId,
            title = initialTitleResolved,
            channel = initialChannel ?: "",
            thumbnail = initialThumbnail ?: "",
            offlineOnly = initialOfflineOnly,
            detailsLoading = !initialOfflineOnly,
            allCandidates = initialOfflineCandidates,
            autoMaxHeightCeiling = initialAutoCeilingValue,
            maxAudioBitrateBps = initialNetworkProfile.maxAudioBitrateBps,
            initialBitrateEstimateBps = initialNetworkProfile.estimatedBitrateBps,
            qualityOptions = MediaSelection.buildQualityOptions(
                candidates = initialOfflineCandidates,
                rawSources = initialOfflineCandidates,
                activeSource = initialOfflineCandidates.firstOrNull(),
                preferSafeAvc = MediaSelection.isRiskyVideoDecoder()
            ),
            relatedLoading = !initialOfflineOnly && playbackPreferences.showRelatedContent.value,
            commentsLoading = !initialOfflineOnly,
            isFullscreen = playbackPreferences.autoFullscreen.value,
            localUri = localUri,
            playlistId = initialPlaylistId,
            queue = listOf(initialQueueItem),
            queueIndex = 0,
            autoplayNextEnabled = playbackPreferences.autoplayNext.value,
            backgroundPlaybackEnabled = playbackPreferences.backgroundPlayback.value,
            autoEnterPipEnabled = playbackPreferences.autoEnterPip.value,
            defaultOrientation = playbackPreferences.defaultOrientation.value,
            autoFullscreenEnabled = playbackPreferences.autoFullscreen.value,
            holdSpeed = playbackPreferences.holdSpeed.value,
            seekIntervalSeconds = playbackPreferences.seekIntervalSeconds.value,
            accessibilityPlayerEnabled = playbackPreferences.accessibilityPlayerEnabled.value,
            controlsTimeoutSeconds = playbackPreferences.controlsTimeoutSeconds.value,
            showRelatedContent = playbackPreferences.showRelatedContent.value,
            sponsorBlockEnabled = playbackPreferences.sponsorBlockEnabled.value,
            sponsorBlockBehavior = playbackPreferences.sponsorBlockBehavior.value,
            sponsorBlockCategories = playbackPreferences.sponsorBlockCategories.value,
            playedSessionVideoIds = setOf(videoId)
        )
    )
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    override val currentPlaybackState: PlaybackHostState
        get() = _uiState.value.toPlaybackHostState()

    override val playbackStateFlow: Flow<PlaybackHostState> =
        _uiState.map { it.toPlaybackHostState() }.distinctUntilChanged()

    val isLiked: StateFlow<Boolean> = combine(
        _uiState.map { it.videoId }.distinctUntilChanged(),
        libraryRepository.likedVideoIds
    ) { vid, ids -> vid in ids }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val isDisliked: StateFlow<Boolean> = combine(
        _uiState.map { it.videoId }.distinctUntilChanged(),
        libraryRepository.dislikedVideoIds
    ) { vid, ids -> vid in ids }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val isSaved: StateFlow<Boolean> = combine(
        _uiState.map { it.videoId }.distinctUntilChanged(),
        libraryRepository.savedVideoIds
    ) { vid, ids -> vid in ids }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val savedVideoIds: StateFlow<Set<String>> = libraryRepository.savedVideoIds
        .map { it.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val playlists: StateFlow<List<PlaylistModel>> = libraryRepository.playlists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val subscriptions = libraryRepository.subscriptions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val downloads: StateFlow<List<OfflineDownloadItem>> = downloadRepository.downloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val allowMobileDataDownloads: StateFlow<Boolean> = playbackPreferences.allowMobileDataDownloads
    val downloadSpeedLimitKbps: StateFlow<Int> = playbackPreferences.downloadSpeedLimitKbps

    private var pendingDownloadSpec: DownloadRequestSpec? = null

    private val queueController = PlayerQueueController(
        libraryRepository = libraryRepository,
        downloadRepository = downloadRepository,
        uiState = _uiState,
        activeLocalUriProvider = { activeLocalUri }
    )

    private val socialCoordinator = PlayerSocialAndOfflineCoordinator(
        scope = viewModelScope,
        youTubeRepository = youTubeRepository,
        libraryRepository = libraryRepository,
        downloadRepository = downloadRepository,
        youTubeSyncRepository = youTubeSyncRepository,
        clockMs = clockMs,
        uiState = _uiState,
        activeVideoIdProvider = { activeVideoId },
        isOfflineOnlyProvider = { activeOfflineOnly },
        subscriptionsProvider = { subscriptions.value }
    )

    private val trackController = PlayerTrackAndRecoveryController(
        initialNetworkProfile = initialNetworkProfile,
        playbackPreferences = playbackPreferences,
        clockMs = clockMs,
        uiState = _uiState,
        activeLocalUriProvider = { activeLocalUri },
        isOfflineOnlyProvider = { activeOfflineOnly },
        latestPlaybackPosMsProvider = { socialCoordinator.latestPlaybackPosMs },
        onRetryDetails = { force, preserveQuality, excludedClients ->
            retryDetailsWithExclusions(
                force = force,
                preserveQuality = preserveQuality,
                excludeClients = excludedClients
            )
        }
    )

    private val sponsorBlockCoordinator = PlayerSponsorBlockCoordinator(
        scope = viewModelScope,
        sponsorBlockApi = sponsorBlockApi,
        playbackPreferences = playbackPreferences,
        uiState = _uiState,
        activeVideoIdProvider = { activeVideoId },
        isOfflineOnlyProvider = { activeOfflineOnly },
        initialDetailsPending = !activeOfflineOnly
    )

    private var detailsJob: Job? = null
    private var relatedJob: Job? = null
    private var commentsJob: Job? = null
    private var commentsLoadMoreJob: Job? = null
    private val commentReplyJobs = mutableMapOf<String, Job>()
    private var commentSortGeneration: Long = 0L
    private var watchNextJob: Job? = null
    private var captionJob: Job? = null
    private var sleepTimerJob: Job? = null
    private val prefetchedVideoIds = HashSet<String>()

    override var savedPositionMs: Long = 0L
        private set

    override var savedAutoPlay: Boolean = true
        private set

    override fun savePlaybackSnapshot(positionMs: Long, autoPlay: Boolean) {
        savedPositionMs = positionMs.coerceAtLeast(0L)
        savedAutoPlay = autoPlay
    }

    @VisibleForTesting
    internal fun seedDetailsForTest(details: LiveVideoDetails) {
        val candidates = MediaSelection.selectPlaybackCandidates(
            sources = details.nativePlaybackCandidates,
            preferSafeAvc = trackController.preferSafeAvc,
            durationSeconds = details.durationSeconds,
            networkMaxVideoHeight = trackController.networkProfile.initialMaxVideoHeight,
            maxAudioBitrateBps = trackController.networkProfile.maxAudioBitrateBps
        )
        val combined = offlineCandidatesFor(activeLocalUri) + candidates
        val active = combined.firstOrNull()
        trackController.resetSessionState(resetExpiryCooldown = false)
        _uiState.update { cur ->
            cur.copy(
                details = details,
                title = details.title,
                channel = details.channel,
                thumbnail = details.thumbnail,
                detailsLoading = false,
                detailsError = null,
                detailsErrorDetail = null,
                allCandidates = combined,
                candidateIndex = 0,
                selectedQualityHeight = null,
                autoMaxHeightCeiling = trackController.initialAutoCeiling(),
                activeTrackHeight = active?.height,
                availableAdaptiveHeights = emptyList(),
                qualityOptions = MediaSelection.buildQualityOptions(
                    candidates = combined,
                    rawSources = details.nativePlaybackCandidates,
                    activeSource = active,
                    activeTrackHeight = active?.height,
                    preferSafeAvc = trackController.preferSafeAvc
                ),
                captionTracks = details.captionTracks,
                playbackError = null,
                playbackErrorDetail = null
            )
        }
    }

    @VisibleForTesting
    internal fun seedRelatedVideosForTest(items: List<LiveVideo>) {
        _uiState.update {
            it.copy(
                relatedVideos = items,
                relatedLoading = false,
                relatedError = null,
                relatedErrorDetail = null
            )
        }
    }

    @VisibleForTesting
    internal fun seedQueueForTest(
        items: List<QueuedVideoItem>,
        index: Int = 0,
        playlistId: String? = null,
        playlistName: String? = null
    ) {
        if (items.isEmpty()) return
        val safeIdx = index.coerceIn(0, items.lastIndex)
        val active = items[safeIdx]
        val nextOffline = offlineCandidatesFor(active.localUri)
        val nextOfflineOnly = !active.localUri.isNullOrBlank()
        activeVideoId = active.videoId
        activeLocalUri = active.localUri
        _uiState.update { cur ->
            cur.copy(
                videoId = active.videoId,
                title = active.title,
                channel = active.channel,
                thumbnail = active.thumbnail,
                localUri = active.localUri,
                offlineOnly = nextOfflineOnly,
                allCandidates = nextOffline,
                candidateIndex = 0,
                playlistId = playlistId,
                playlistName = playlistName,
                queue = items,
                queueIndex = safeIdx,
                playedSessionVideoIds = cur.playedSessionVideoIds + active.videoId,
                playbackSessionNonce = cur.playbackSessionNonce + 1
            )
        }
    }

    init {
        observePreferences()
        socialCoordinator.startHistoryLookup(activeVideoId)
        if (activeOfflineOnly && !initialTitle.isNullOrBlank()) {
            viewModelScope.launch {
                libraryRepository.recordHistory(
                    activeVideoId,
                    LocalVideoMetadata(initialTitle, initialChannel.orEmpty(), initialThumbnail.orEmpty()),
                    progress = null
                )
            }
        }
        if (!initialPlaylistId.isNullOrBlank()) {
            viewModelScope.launch {
                queueController.hydratePlaylistQueue(initialPlaylistId, initialQueueIndex, videoId)
            }
        } else if (queueOfflineDownloads) {
            viewModelScope.launch {
                queueController.hydrateOfflineQueue(videoId)
            }
        }
        if (!activeOfflineOnly) {
            startOnlineLoads(activeVideoId)
        } else {
            socialCoordinator.startOfflineExtrasLookup(activeVideoId)
        }
    }

    private fun observePreferences() {
        viewModelScope.launch {
            playbackPreferences.autoplayNext.collect { enabled ->
                _uiState.update { cur ->
                    if (cur.autoplayNextEnabled == enabled) cur else cur.copy(autoplayNextEnabled = enabled)
                }
            }
        }
        viewModelScope.launch {
            playbackPreferences.backgroundPlayback.collect { enabled ->
                _uiState.update { cur ->
                    if (cur.backgroundPlaybackEnabled == enabled) cur else cur.copy(backgroundPlaybackEnabled = enabled)
                }
            }
        }
        viewModelScope.launch {
            playbackPreferences.autoEnterPip.collect { enabled ->
                _uiState.update { cur ->
                    if (cur.autoEnterPipEnabled == enabled) cur else cur.copy(autoEnterPipEnabled = enabled)
                }
            }
        }
        viewModelScope.launch {
            playbackPreferences.maxAutoQualityHeight.collect {
                val effectiveCap = trackController.effectiveAutoCeiling()
                _uiState.update { cur ->
                    if (cur.selectedQualityHeight != null || cur.autoMaxHeightCeiling == effectiveCap) {
                        cur
                    } else {
                        cur.copy(autoMaxHeightCeiling = effectiveCap)
                    }
                }
            }
        }
        viewModelScope.launch {
            playbackPreferences.defaultOrientation.collect { orientation ->
                _uiState.update { cur ->
                    if (cur.defaultOrientation == orientation) cur else cur.copy(defaultOrientation = orientation)
                }
            }
        }
        viewModelScope.launch {
            playbackPreferences.autoFullscreen.collect { enabled ->
                _uiState.update { cur ->
                    if (cur.autoFullscreenEnabled == enabled && (!enabled || cur.isFullscreen)) cur
                    else cur.copy(
                        autoFullscreenEnabled = enabled,
                        isFullscreen = if (enabled) true else cur.isFullscreen
                    )
                }
            }
        }
        viewModelScope.launch {
            playbackPreferences.dataSaverMode.collect {
                val effectiveCap = trackController.effectiveAutoCeiling()
                _uiState.update { cur ->
                    if (cur.selectedQualityHeight != null || cur.autoMaxHeightCeiling == effectiveCap) {
                        cur
                    } else {
                        cur.copy(autoMaxHeightCeiling = effectiveCap)
                    }
                }
            }
        }
        viewModelScope.launch {
            playbackPreferences.holdSpeed.collect { speed ->
                _uiState.update { cur ->
                    if (cur.holdSpeed == speed) cur else cur.copy(holdSpeed = speed)
                }
            }
        }
        viewModelScope.launch {
            playbackPreferences.seekIntervalSeconds.collect { seconds ->
                _uiState.update { cur ->
                    if (cur.seekIntervalSeconds == seconds) cur else cur.copy(seekIntervalSeconds = seconds)
                }
            }
        }
        viewModelScope.launch {
            playbackPreferences.accessibilityPlayerEnabled.collect { enabled ->
                _uiState.update { cur ->
                    if (cur.accessibilityPlayerEnabled == enabled) cur else cur.copy(accessibilityPlayerEnabled = enabled)
                }
            }
        }
        viewModelScope.launch {
            playbackPreferences.controlsTimeoutSeconds.collect { seconds ->
                _uiState.update { cur ->
                    if (cur.controlsTimeoutSeconds == seconds) cur else cur.copy(controlsTimeoutSeconds = seconds)
                }
            }
        }
        viewModelScope.launch {
            playbackPreferences.showRelatedContent.collect { show ->
                _uiState.update { cur ->
                    if (cur.showRelatedContent == show) cur
                    else cur.copy(
                        showRelatedContent = show,
                        relatedLoading = if (show) cur.relatedLoading else false
                    )
                }
            }
        }
        viewModelScope.launch {
            var isFirstEmission = true
            playbackPreferences.sponsorBlockEnabled.collect { enabled ->
                val initial = isFirstEmission
                isFirstEmission = false
                sponsorBlockCoordinator.onEnabledPreferenceChanged(enabled, initial)
            }
        }
        viewModelScope.launch {
            playbackPreferences.sponsorBlockBehavior.collect { behavior ->
                sponsorBlockCoordinator.onBehaviorPreferenceChanged(behavior)
            }
        }
        viewModelScope.launch {
            playbackPreferences.sponsorBlockCategories.collect { categories ->
                sponsorBlockCoordinator.onCategoriesPreferenceChanged(categories)
            }
        }
    }

    private fun startOnlineLoads(targetId: String) {
        detailsJob = viewModelScope.launch { loadDetailsInternal(targetId) }
        watchNextJob = viewModelScope.launch { loadWatchNextInternal(targetId) }
    }

    private fun cancelContentJobs() {
        detailsJob?.cancel()
        relatedJob?.cancel()
        commentsJob?.cancel()
        commentsLoadMoreJob?.cancel()
        commentReplyJobs.values.forEach { it.cancel() }
        commentReplyJobs.clear()
        commentSortGeneration++
        watchNextJob?.cancel()
        captionJob?.cancel()
        socialCoordinator.cancelDownloadSourcesRefresh()
    }

    // --- History & progress ---
    override fun resolveHistoryResumePositionMs(durationMs: Long): Long? =
        socialCoordinator.resolveHistoryResumePositionMs(durationMs)

    override fun markHistoryResumed(positionMs: Long) = socialCoordinator.markHistoryResumed(positionMs)

    fun clearHistoryResumedBanner() = socialCoordinator.clearHistoryResumedBanner()

    fun prepareExplicitRestart() = socialCoordinator.prepareExplicitRestart()

    override fun recordProgress(positionMs: Long, durationMs: Long) =
        socialCoordinator.recordProgress(positionMs, durationMs)

    override fun flushProgress(positionMs: Long, durationMs: Long) =
        socialCoordinator.flushProgress(positionMs, durationMs)

    // --- Queue navigation ---
    override fun playNext(): Boolean {
        val transition = queueController.computeNext(_uiState.value) ?: return false
        switchToQueueItem(transition.target, transition.nextQueue, transition.nextIndex)
        return true
    }

    override fun playPrevious(): Boolean {
        val transition = queueController.computePrevious(_uiState.value) ?: return false
        switchToQueueItem(transition.target, transition.nextQueue, transition.nextIndex)
        return true
    }

    fun playQueueIndex(index: Int): Boolean {
        val transition = queueController.computeQueueIndex(_uiState.value, index) ?: return false
        switchToQueueItem(transition.target, transition.nextQueue, transition.nextIndex)
        return true
    }

    fun playRelatedVideo(video: LiveVideo) {
        val transition = queueController.computeRelated(_uiState.value, video) ?: return
        switchToQueueItem(
            target = transition.target,
            nextQueue = transition.nextQueue,
            nextIndex = transition.nextIndex,
            clearPlaylist = false
        )
    }

    fun removeFromQueue(index: Int) = queueController.removeAt(index)

    fun moveQueueItem(fromIndex: Int, toIndex: Int): Boolean =
        queueController.moveItem(fromIndex, toIndex)

    fun clearUpcomingQueue(): Boolean {
        val cleared = queueController.clearUpcoming()
        if (cleared) {
            _uiState.update { it.copy(feedbackMessage = "Cleared upcoming queue", feedbackError = null) }
        }
        return cleared
    }

    fun appendVideosToQueue(videos: List<LiveVideo>): Int =
        queueController.appendAll(videos)

    fun saveQueueAsPlaylist(rawName: String) {
        val name = rawName.trim().take(60)
        val queueSnapshot = _uiState.value.queue
        if (name.isBlank() || queueSnapshot.isEmpty()) return
        viewModelScope.launch {
            var createdId: String? = null
            var addedCount = 0
            runCatching {
                val id = libraryRepository.createPlaylist(name)
                    ?: error("Playlist could not be created")
                createdId = id
                queueSnapshot.forEach { item ->
                    val meta = com.hamp.vid.data.db.LocalVideoMetadata(
                        title = item.title,
                        channel = item.channel,
                        thumbnail = item.thumbnail
                    )
                    val ok = runCatching {
                        libraryRepository.addVideoToPlaylist(id, item.videoId, meta)
                    }.isSuccess
                    if (ok) addedCount += 1
                }
                if (addedCount == 0) {
                    runCatching { libraryRepository.deletePlaylist(id) }
                    error("No videos could be added to playlist")
                }
            }.onSuccess {
                val total = queueSnapshot.size
                val message = if (addedCount == total) {
                    "Saved $addedCount videos to \"$name\""
                } else {
                    "Saved $addedCount of $total videos to \"$name\""
                }
                _uiState.update {
                    it.copy(
                        feedbackMessage = message,
                        feedbackError = null
                    )
                }
            }.onFailure { err ->
                android.util.Log.w("PlayerViewModel", "Failed saving queue as playlist (id=$createdId, added=$addedCount)", err)
                _uiState.update {
                    it.copy(
                        feedbackMessage = "Could not save queue as playlist",
                        feedbackError = null
                    )
                }
            }
        }
    }

    fun playNextInQueue(video: LiveVideo): Boolean {
        val inserted = queueController.insertNext(video)
        if (inserted) {
            _uiState.update { it.copy(feedbackMessage = "Playing next: ${video.title}", feedbackError = null) }
        }
        return inserted
    }

    fun playLastInQueue(video: LiveVideo): Boolean {
        val appended = queueController.appendLast(video)
        if (appended) {
            _uiState.update { it.copy(feedbackMessage = "Added to end of queue", feedbackError = null) }
        }
        return appended
    }

    fun toggleSaveVideo(video: LiveVideo) {
        val currentlySaved = video.id in savedVideoIds.value
        val meta = com.hamp.vid.data.db.LocalVideoMetadata(
            title = video.title,
            channel = video.channel,
            thumbnail = video.thumbnail
        )
        viewModelScope.launch {
            runCatching { libraryRepository.toggleSave(video.id, meta, currentlySaved) }
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            feedbackMessage = if (currentlySaved) "Removed from Watch later" else "Saved to Watch later",
                            feedbackError = null
                        )
                    }
                }
                .onFailure { err ->
                    android.util.Log.w("PlayerViewModel", "Failed updating Watch later", err)
                    _uiState.update {
                        it.copy(
                            feedbackMessage = "Could not update saved list",
                            feedbackError = null
                        )
                    }
                }
        }
    }

    fun toggleVideoInPlaylist(video: LiveVideo, playlistId: String, playlistName: String, currentlyAdded: Boolean) {
        val meta = com.hamp.vid.data.db.LocalVideoMetadata(
            title = video.title,
            channel = video.channel,
            thumbnail = video.thumbnail
        )
        viewModelScope.launch {
            runCatching {
                if (currentlyAdded) {
                    libraryRepository.removeVideoFromPlaylist(playlistId, video.id)
                } else {
                    libraryRepository.addVideoToPlaylist(playlistId, video.id, meta)
                }
            }.onSuccess {
                _uiState.update {
                    it.copy(
                        feedbackMessage = if (currentlyAdded) "Removed from $playlistName" else "Added to $playlistName",
                        feedbackError = null
                    )
                }
            }.onFailure { err ->
                android.util.Log.w("PlayerViewModel", "Failed updating playlist", err)
                _uiState.update {
                    it.copy(
                        feedbackMessage = "Could not update saved list",
                        feedbackError = null
                    )
                }
            }
        }
    }

    fun toggleAutoplayNext(): Boolean {
        val next = !playbackPreferences.autoplayNext.value
        playbackPreferences.setAutoplayNext(next)
        _uiState.update { it.copy(autoplayNextEnabled = next) }
        return next
    }

    fun toggleLoopQueue(): Boolean {
        var next = false
        _uiState.update { cur ->
            next = !cur.loopQueue
            cur.copy(loopQueue = next)
        }
        return next
    }

    fun toggleAudioOnlyMode(): Boolean {
        var next = false
        _uiState.update { cur ->
            next = !cur.audioOnlyMode
            if (!next) {
                return@update cur.copy(
                    audioOnlyMode = false,
                    audioOnlyOverrideSource = null,
                    feedbackMessage = "Switched back to video",
                    feedbackError = null
                )
            }
            val currentSrc = cur.allCandidates.getOrNull(cur.candidateIndex)
            val currentAlreadySavesData = currentSrc != null && (
                currentSrc.contentType == ContentType.DASH ||
                    currentSrc.contentType == ContentType.HLS ||
                    currentSrc.contentType == ContentType.AUDIO ||
                    !currentSrc.audioUri.isNullOrBlank()
                )
            val audioOverride = if (!cur.offlineOnly && !currentAlreadySavesData) {
                val freshAudio = cur.details?.nativePlaybackCandidates.orEmpty().filter {
                    it.contentType == ContentType.AUDIO && MediaSelection.isFreshRemoteSource(it)
                }
                val matchingTrack = cur.selectedAudioTrackId?.let { targetKey ->
                    freshAudio.filter { cand ->
                        com.hamp.vid.domain.AudioTrackSupport.trackKey(cand) == targetKey
                    }.ifEmpty { freshAudio }
                } ?: freshAudio
                val maxBps = cur.maxAudioBitrateBps
                matchingTrack
                    .filter { (it.bitrate ?: Long.MAX_VALUE) <= maxBps }
                    .maxByOrNull { it.bitrate ?: 0L }
                    ?: matchingTrack.minByOrNull { it.bitrate ?: Long.MAX_VALUE }
            } else {
                null
            }
            val savesData = currentAlreadySavesData || audioOverride != null
            cur.copy(
                audioOnlyMode = true,
                audioOnlyOverrideSource = audioOverride,
                feedbackMessage = if (savesData) {
                    "Audio only · video data paused"
                } else {
                    "Audio only · same data for this format"
                },
                feedbackError = null
            )
        }
        return next
    }

    fun setAudioOnlyMode(enabled: Boolean) {
        _uiState.update { cur ->
            if (cur.audioOnlyMode == enabled && (enabled || cur.audioOnlyOverrideSource == null)) cur
            else cur.copy(
                audioOnlyMode = enabled,
                audioOnlyOverrideSource = if (enabled) cur.audioOnlyOverrideSource else null
            )
        }
    }

    /**
     * Reuses this ViewModel when the user navigates to a video from Home, Search, or Library
     * while an in-app mini-player session is active. If the requested item matches the currently
     * loaded video, playback continues seamlessly with zero reload.
     */
    fun openExternalVideo(
        newVideoId: String,
        newTitle: String?,
        newChannel: String?,
        newThumbnail: String?,
        newLocalUri: String?,
        newPlaylistId: String? = null,
        newStartIndex: Int = 0,
        newQueueOfflineDownloads: Boolean = false
    ) {
        val cur = _uiState.value
        val sameVideo = cur.videoId == newVideoId && cur.localUri == newLocalUri
        val samePlaylist = newPlaylistId.isNullOrBlank() || cur.playlistId == newPlaylistId
        if (sameVideo && samePlaylist && !newQueueOfflineDownloads) {
            return
        }
        val item = QueuedVideoItem(
            videoId = newVideoId,
            title = newTitle.orEmpty(),
            channel = newChannel.orEmpty(),
            thumbnail = newThumbnail.orEmpty(),
            localUri = newLocalUri
        )
        _uiState.update {
            it.copy(
                audioOnlyMode = false,
                audioOnlyOverrideSource = null,
                isFullscreen = false,
                fullscreenOrientationOverride = null,
                transientFullscreenOrientation = null
            )
        }
        switchToQueueItem(
            target = item,
            nextQueue = listOf(item),
            nextIndex = 0,
            clearPlaylist = newPlaylistId.isNullOrBlank()
        )
        if (!newPlaylistId.isNullOrBlank()) {
            viewModelScope.launch {
                queueController.hydratePlaylistQueue(newPlaylistId, newStartIndex, newVideoId)
            }
        } else if (newQueueOfflineDownloads) {
            viewModelScope.launch {
                queueController.hydrateOfflineQueue(newVideoId)
            }
        }
    }

    fun playCurrentOnline() {
        val cur = _uiState.value
        if (!cur.offlineOnly) return
        socialCoordinator.flushPendingProgressIfMeaningful()
        cancelContentJobs()
        sponsorBlockCoordinator.resetForSession(offlineOnly = false)

        val targetId = cur.videoId
        activeVideoId = targetId
        activeLocalUri = null
        savedPositionMs = 0L
        savedAutoPlay = true
        socialCoordinator.resetProgressForSession()
        trackController.resetSessionState(resetExpiryCooldown = true)
        socialCoordinator.startHistoryLookup(targetId)

        val updatedQueue = cur.queue.mapIndexed { idx, item ->
            if (idx == cur.queueIndex && item.videoId == targetId) item.copy(localUri = null) else item
        }
        _uiState.update { stateNow ->
            stateNow.copy(
                localUri = null,
                offlineOnly = false,
                details = null,
                detailsLoading = true,
                detailsError = null,
                detailsErrorDetail = null,
                watchNextDescription = "",
                watchNextLikes = "",
                watchNextRelativeDate = "",
                watchNextDateText = "",
                watchNextViews = "",
                allCandidates = emptyList(),
                candidateIndex = 0,
                audioOnlyOverrideSource = null,
                playbackError = null,
                playbackErrorDetail = null,
                selectedQualityHeight = null,
                autoMaxHeightCeiling = trackController.initialAutoCeiling(),
                activeTrackHeight = null,
                availableAdaptiveHeights = emptyList(),
                qualityOptions = emptyList(),
                captionTracks = emptyList(),
                selectedCaptionTrackId = null,
                captionCues = emptyList(),
                captionLoading = false,
                captionRefreshing = false,
                captionError = null,
                captionErrorDetail = null,
                audioTracks = emptyList(),
                selectedAudioTrackId = null,
                sponsorSegments = emptyList(),
                activeSponsorSegment = null,
                sponsorSkipUndo = null,
                relatedVideos = emptyList(),
                relatedLoading = playbackPreferences.showRelatedContent.value,
                relatedError = null,
                relatedErrorDetail = null,
                comments = emptyList(),
                commentCount = null,
                commentsLoading = true,
                commentsError = null,
                commentsErrorDetail = null,
                commentsNextPage = null,
                commentsDisabled = false,
                commentsLoadingMore = false,
                commentsPageError = null,
                commentsPageErrorDetail = null,
                commentSort = com.hamp.vid.domain.CommentSort.TOP,
                commentSortTokens = emptyMap(),
                commentRepliesByParentId = emptyMap(),
                commentRepliesNextPage = emptyMap(),
                loadingRepliesCommentIds = emptySet(),
                expandedReplyCommentIds = emptySet(),
                commentRepliesErrors = emptyMap(),
                resolvingDownload = false,
                downloadSourcesRefreshing = false,
                downloadSourcesError = null,
                downloadSourcesErrorDetail = null,
                videoSourcesError = null,
                videoSourcesErrorDetail = null,
                audioSourcesError = null,
                audioSourcesErrorDetail = null,
                feedbackMessage = null,
                feedbackError = null,
                queue = updatedQueue,
                playbackSessionNonce = stateNow.playbackSessionNonce + 1,
                historyResumedFromMs = null
            )
        }
        startOnlineLoads(targetId)
    }

    private fun switchToQueueItem(
        target: QueuedVideoItem,
        nextQueue: List<QueuedVideoItem>,
        nextIndex: Int,
        clearPlaylist: Boolean = false
    ) {
        socialCoordinator.flushPendingProgressIfMeaningful()
        cancelContentJobs()
        socialCoordinator.cancelOfflineExtras()
        val targetId = target.videoId
        val nextUri = target.localUri
        val nextOfflineCandidates = offlineCandidatesFor(nextUri)
        val nextOfflineOnly = !nextUri.isNullOrBlank()
        sponsorBlockCoordinator.resetForSession(offlineOnly = nextOfflineOnly)

        activeVideoId = targetId
        activeLocalUri = nextUri
        savedPositionMs = 0L
        savedAutoPlay = true
        socialCoordinator.resetProgressForSession()
        trackController.resetSessionState(resetExpiryCooldown = true)
        socialCoordinator.startHistoryLookup(targetId)

        val displayTitle = target.title.takeIf { it.isNotBlank() }
            ?: if (nextOfflineOnly) "Offline Video" else "Loading video…"

        _uiState.update { cur ->
            cur.copy(
                videoId = targetId,
                title = displayTitle,
                channel = target.channel,
                thumbnail = target.thumbnail,
                offlineOnly = nextOfflineOnly,
                localUri = nextUri,
                details = null,
                detailsLoading = !nextOfflineOnly,
                detailsError = null,
                detailsErrorDetail = null,
                watchNextDescription = "",
                watchNextLikes = "",
                watchNextRelativeDate = "",
                watchNextDateText = "",
                watchNextViews = "",
                allCandidates = nextOfflineCandidates,
                candidateIndex = 0,
                audioOnlyOverrideSource = null,
                playbackError = null,
                playbackErrorDetail = null,
                selectedQualityHeight = null,
                autoMaxHeightCeiling = trackController.initialAutoCeiling(),
                activeTrackHeight = nextOfflineCandidates.firstOrNull()?.height,
                availableAdaptiveHeights = emptyList(),
                maxAudioBitrateBps = trackController.networkProfile.maxAudioBitrateBps,
                initialBitrateEstimateBps = trackController.networkProfile.estimatedBitrateBps,
                qualityOptions = MediaSelection.buildQualityOptions(
                    candidates = nextOfflineCandidates,
                    rawSources = nextOfflineCandidates,
                    activeSource = nextOfflineCandidates.firstOrNull(),
                    preferSafeAvc = trackController.preferSafeAvc
                ),
                captionTracks = emptyList(),
                selectedCaptionTrackId = null,
                captionCues = emptyList(),
                captionLoading = false,
                captionRefreshing = false,
                captionError = null,
                captionErrorDetail = null,
                audioTracks = emptyList(),
                selectedAudioTrackId = null,
                sponsorSegments = emptyList(),
                activeSponsorSegment = null,
                sponsorSkipUndo = null,
                relatedVideos = emptyList(),
                relatedLoading = !nextOfflineOnly && playbackPreferences.showRelatedContent.value,
                relatedError = null,
                relatedErrorDetail = null,
                comments = emptyList(),
                commentCount = null,
                commentsLoading = !nextOfflineOnly,
                commentsError = null,
                commentsErrorDetail = null,
                commentsNextPage = null,
                commentsDisabled = false,
                commentsLoadingMore = false,
                commentsPageError = null,
                commentsPageErrorDetail = null,
                commentSort = com.hamp.vid.domain.CommentSort.TOP,
                commentSortTokens = emptyMap(),
                commentRepliesByParentId = emptyMap(),
                commentRepliesNextPage = emptyMap(),
                loadingRepliesCommentIds = emptySet(),
                expandedReplyCommentIds = emptySet(),
                commentRepliesErrors = emptyMap(),
                resolvingDownload = false,
                downloadSourcesRefreshing = false,
                downloadSourcesError = null,
                downloadSourcesErrorDetail = null,
                videoSourcesError = null,
                videoSourcesErrorDetail = null,
                audioSourcesError = null,
                audioSourcesErrorDetail = null,
                feedbackMessage = null,
                feedbackError = null,
                playlistId = if (clearPlaylist) null else cur.playlistId,
                playlistName = if (clearPlaylist) null else cur.playlistName,
                queue = nextQueue,
                queueIndex = nextIndex,
                playedSessionVideoIds = cur.playedSessionVideoIds + targetId,
                playbackSessionNonce = cur.playbackSessionNonce + 1,
                historyResumedFromMs = null
            )
        }

        if (nextOfflineOnly && isResolvedVideoTitle(target.title)) {
            viewModelScope.launch {
                libraryRepository.recordHistory(
                    targetId,
                    LocalVideoMetadata(target.title, target.channel, target.thumbnail),
                    progress = null
                )
            }
        }
        if (!nextOfflineOnly) {
            startOnlineLoads(targetId)
        } else {
            socialCoordinator.startOfflineExtrasLookup(targetId)
        }
    }

    // --- Quality, tracks, network adaptation & recovery ---
    fun updateNetworkProfile(profile: NetworkPlaybackProfile) =
        trackController.updateNetworkProfile(profile)

    fun selectQualityOption(option: QualityOption) =
        trackController.selectQualityOption(option)

    fun selectCandidate(index: Int) =
        trackController.selectCandidate(index)

    override fun onActiveVideoTrackChanged(height: Int?) =
        trackController.onActiveVideoTrackChanged(height)

    override fun onAvailableVideoTracksChanged(heights: List<Int>) =
        trackController.onAvailableVideoTracksChanged(heights)

    fun selectAudioTrack(trackId: String) =
        trackController.selectAudioTrack(trackId)

    override fun switchToSafeAvcFallback(alreadyUsingCompatibilityRenderer: Boolean): Boolean =
        trackController.switchToSafeAvcFallback(alreadyUsingCompatibilityRenderer)

    override fun onPlaybackStalled(): Boolean =
        trackController.onPlaybackStalled()

    override fun onPlaybackFailed(errorMessage: String?): Boolean =
        trackController.onPlaybackFailed(errorMessage)

    fun setPlaybackSpeed(speed: Float) {
        _uiState.update { it.copy(playbackSpeed = speed.coerceIn(0.25f, 3.0f)) }
    }

    fun setFullscreen(fullscreen: Boolean) {
        _uiState.update {
            it.copy(
                isFullscreen = fullscreen,
                transientFullscreenOrientation = if (fullscreen) it.transientFullscreenOrientation else null
            )
        }
    }

    fun toggleFullscreen() {
        _uiState.update { cur ->
            val next = !cur.isFullscreen
            cur.copy(
                isFullscreen = next,
                transientFullscreenOrientation = if (next) cur.transientFullscreenOrientation else null
            )
        }
    }

    fun enterPortraitFullscreen() {
        _uiState.update {
            it.copy(
                isFullscreen = true,
                transientFullscreenOrientation = DefaultScreenOrientation.PORTRAIT
            )
        }
    }

    fun enterLandscapeFullscreen() {
        _uiState.update {
            it.copy(
                isFullscreen = true,
                transientFullscreenOrientation = DefaultScreenOrientation.LANDSCAPE
            )
        }
    }

    fun resetFullscreenForMinimize() {
        _uiState.update { cur ->
            if (cur.autoFullscreenEnabled || (!cur.isFullscreen && cur.transientFullscreenOrientation == null)) {
                cur
            } else {
                cur.copy(
                    isFullscreen = false,
                    transientFullscreenOrientation = null
                )
            }
        }
    }

    fun setFullscreenOrientationOverride(orientation: DefaultScreenOrientation?) {
        _uiState.update {
            it.copy(
                fullscreenOrientationOverride = orientation,
                transientFullscreenOrientation = null
            )
        }
    }

    fun toggleFullscreenOrientation(currentlyPortrait: Boolean): Boolean {
        val nextPortrait = !currentlyPortrait
        val target = if (nextPortrait) {
            DefaultScreenOrientation.PORTRAIT
        } else {
            DefaultScreenOrientation.LANDSCAPE
        }
        _uiState.update {
            it.copy(
                fullscreenOrientationOverride = target,
                transientFullscreenOrientation = null
            )
        }
        return nextPortrait
    }

    fun toggleFillScreen(): Boolean {
        var next = false
        _uiState.update {
            next = !it.fillScreen
            it.copy(fillScreen = next)
        }
        return next
    }

    fun setFillScreen(fill: Boolean): Boolean {
        var changed = false
        _uiState.update { cur ->
            if (cur.fillScreen == fill) {
                cur
            } else {
                changed = true
                cur.copy(fillScreen = fill)
            }
        }
        return changed
    }

    override fun retryDetails(force: Boolean, preserveQuality: Boolean) {
        retryDetailsWithExclusions(force = force, preserveQuality = preserveQuality, excludeClients = emptySet())
    }

    private fun retryDetailsWithExclusions(
        force: Boolean,
        preserveQuality: Boolean,
        excludeClients: Set<String>
    ) {
        if (activeOfflineOnly) return
        if (!force && detailsJob?.isActive == true) return
        val targetId = activeVideoId
        val preservedHeight = trackController.prepareForRetry(force = force, preserveQuality = preserveQuality)
        _uiState.update {
            it.copy(
                candidateIndex = 0,
                selectedQualityHeight = preservedHeight,
                autoMaxHeightCeiling = if (preservedHeight == null) trackController.initialAutoCeiling() else null,
                maxAudioBitrateBps = trackController.networkProfile.maxAudioBitrateBps,
                activeTrackHeight = null,
                availableAdaptiveHeights = emptyList(),
                playbackError = null,
                playbackErrorDetail = null
            )
        }
        detailsJob?.cancel()
        detailsJob = viewModelScope.launch {
            loadDetailsInternal(targetId, forceRefresh = force, excludeClients = excludeClients)
        }
        val curState = _uiState.value
        val shouldRetryRelated = curState.relatedVideos.isEmpty() && curState.relatedError != null
        val shouldRetryComments = curState.comments.isEmpty() && !curState.commentsDisabled && curState.commentsError != null
        if (watchNextJob?.isActive != true) {
            when {
                shouldRetryRelated && shouldRetryComments -> {
                    watchNextJob = viewModelScope.launch { loadWatchNextInternal(targetId) }
                }
                shouldRetryRelated && relatedJob?.isActive != true -> loadRelated(targetId)
                shouldRetryComments && commentsJob?.isActive != true -> loadComments(targetId)
            }
        }
    }

    fun retryRelated() {
        if (!activeOfflineOnly) loadRelated(activeVideoId)
    }

    fun retryComments() {
        if (!activeOfflineOnly) loadComments(activeVideoId)
    }

    // --- Captions ---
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
        val cachedCues = socialCoordinator.offlineCaptionCuesByTrackId[trackId]
        if (!cachedCues.isNullOrEmpty()) {
            _uiState.update {
                it.copy(
                    selectedCaptionTrackId = trackId,
                    captionCues = cachedCues,
                    captionLoading = false,
                    captionError = null
                )
            }
            return
        }
        if (activeOfflineOnly) {
            _uiState.update {
                it.copy(
                    selectedCaptionTrackId = trackId,
                    captionCues = emptyList(),
                    captionLoading = false,
                    captionError = "This caption track was not cached for offline playback."
                )
            }
            return
        }
        _uiState.update {
            it.copy(
                selectedCaptionTrackId = trackId,
                captionCues = emptyList(),
                captionLoading = true,
                captionError = null,
                captionErrorDetail = null
            )
        }
        captionJob = viewModelScope.launch {
            runCatching { youTubeRepository.loadCaptions(track) }
                .onSuccess { cues ->
                    _uiState.update {
                        if (it.selectedCaptionTrackId == trackId) {
                            it.copy(
                                captionCues = cues,
                                captionLoading = false,
                                captionError = null,
                                captionErrorDetail = null
                            )
                        } else it
                    }
                }
                .onFailure { err ->
                    val mapped = com.hamp.vid.data.AppErrorMapper.from(
                        err,
                        context = com.hamp.vid.domain.ErrorContext.PLAYBACK
                    )
                    _uiState.update {
                        if (it.selectedCaptionTrackId == trackId) {
                            it.copy(
                                captionLoading = false,
                                captionError = mapped.message,
                                captionErrorDetail = mapped,
                                feedbackMessage = mapped.message,
                                feedbackError = mapped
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
        if (activeOfflineOnly) return
        val targetId = activeVideoId
        viewModelScope.launch {
            _uiState.update { it.copy(captionRefreshing = true, captionError = null, captionErrorDetail = null) }
            runCatching { youTubeRepository.fetchYouTubeVideo(targetId, ResolutionPurpose.PLAYBACK) }
                .onSuccess { details ->
                    if (targetId != activeVideoId) return@onSuccess
                    _uiState.update { cur ->
                        val active = cur.activeSource
                        val keepActivePlayback = cur.allCandidates.isNotEmpty() &&
                            active != null &&
                            (cur.offlineOnly || MediaSelection.isFreshRemoteSource(active))
                        if (keepActivePlayback) {
                            cur.copy(
                                details = details,
                                title = details.title,
                                channel = details.channel,
                                thumbnail = details.thumbnail,
                                captionTracks = details.captionTracks,
                                captionRefreshing = false
                            )
                        } else {
                            val refreshedCandidates = MediaSelection.selectPlaybackCandidates(
                                sources = details.nativePlaybackCandidates,
                                preferSafeAvc = trackController.preferSafeAvc,
                                durationSeconds = details.durationSeconds,
                                networkMaxVideoHeight = trackController.networkProfile.initialMaxVideoHeight,
                                maxAudioBitrateBps = trackController.networkProfile.maxAudioBitrateBps,
                                preferredAudioTrackKey = cur.selectedAudioTrackId
                            )
                            val updatedCandidates = if (refreshedCandidates.isNotEmpty()) {
                                offlineCandidatesFor(cur.localUri) + refreshedCandidates
                            } else {
                                cur.allCandidates
                            }
                            val nextIdx = if (refreshedCandidates.isNotEmpty()) 0 else cur.candidateIndex
                            val nextActive = updatedCandidates.getOrNull(nextIdx)
                            cur.copy(
                                details = details,
                                title = details.title,
                                channel = details.channel,
                                thumbnail = details.thumbnail,
                                allCandidates = updatedCandidates,
                                candidateIndex = nextIdx,
                                selectedQualityHeight = null,
                                qualityOptions = MediaSelection.buildQualityOptions(
                                    candidates = updatedCandidates,
                                    rawSources = details.nativePlaybackCandidates,
                                    activeSource = nextActive,
                                    activeTrackHeight = nextActive?.height,
                                    preferSafeAvc = trackController.preferSafeAvc
                                ),
                                captionTracks = details.captionTracks,
                                captionRefreshing = false
                            )
                        }
                    }
                    _uiState.value.selectedCaptionTrackId?.let(::selectCaptionTrack)
                }
                .onFailure { err ->
                    if (targetId != activeVideoId) return@onFailure
                    val mapped = com.hamp.vid.data.AppErrorMapper.from(
                        err,
                        context = com.hamp.vid.domain.ErrorContext.PLAYBACK
                    )
                    _uiState.update {
                        it.copy(
                            captionRefreshing = false,
                            captionError = mapped.message,
                            captionErrorDetail = mapped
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

    // --- Social, playlists, downloads & prefetch ---
    fun toggleLike() = socialCoordinator.toggleLike()

    fun toggleDislike() = socialCoordinator.toggleDislike()

    fun toggleSave() = socialCoordinator.toggleSave()

    fun toggleSubscription(): Boolean = socialCoordinator.toggleSubscription()

    fun isChannelSubscribed(): Boolean = socialCoordinator.isChannelSubscribed()

    fun togglePlaylistMembership(playlistId: String, playlistName: String, currentlyAdded: Boolean) =
        socialCoordinator.togglePlaylistMembership(playlistId, playlistName, currentlyAdded)

    fun startDownload(format: DownloadFormat) = socialCoordinator.startDownload(format)

    fun startDownload(spec: DownloadRequestSpec) = socialCoordinator.startDownload(spec)

    fun stagePendingDownloadSpec(spec: DownloadRequestSpec) {
        pendingDownloadSpec = spec
    }

    fun consumePendingDownloadSpec(): DownloadRequestSpec? {
        val spec = pendingDownloadSpec
        pendingDownloadSpec = null
        return spec
    }

    fun refreshDownloadSources(format: DownloadFormat) =
        socialCoordinator.refreshDownloadSources(activeVideoId, format)

    fun retryDownload(item: OfflineDownloadItem) =
        socialCoordinator.retryDownload(item)

    fun removeDownloadFormat(item: OfflineDownloadItem) =
        socialCoordinator.removeDownloadFormat(item)

    fun deleteDownloadsForVideo() = socialCoordinator.deleteDownloadsForVideo(activeVideoId)

    fun clearFeedback() {
        _uiState.update { it.copy(feedbackMessage = null, feedbackError = null) }
    }

    fun setSleepTimerMinutes(minutes: Int?) {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        if (minutes == null || minutes <= 0) {
            _uiState.update {
                it.copy(
                    sleepTimerRemainingSeconds = null,
                    sleepTimerSelectedMinutes = null
                )
            }
            return
        }
        var remaining = minutes * 60
        _uiState.update {
            it.copy(
                sleepTimerRemainingSeconds = remaining,
                sleepTimerSelectedMinutes = minutes
            )
        }
        sleepTimerJob = viewModelScope.launch {
            while (remaining > 0) {
                kotlinx.coroutines.delay(1_000L)
                remaining -= 1
                if (remaining <= 0) {
                    _uiState.update { cur ->
                        cur.copy(
                            sleepTimerRemainingSeconds = null,
                            sleepTimerSelectedMinutes = null,
                            sleepTimerExpiredNonce = cur.sleepTimerExpiredNonce + 1
                        )
                    }
                } else {
                    _uiState.update { it.copy(sleepTimerRemainingSeconds = remaining) }
                }
            }
        }
    }

    override fun onCleared() {
        sleepTimerJob?.cancel()
        super.onCleared()
    }

    override fun maybePrefetchNext(positionMs: Long, durationMs: Long) {
        if (durationMs <= 0L) return
        val state = _uiState.value
        if (state.offlineOnly) return
        val nextItem = state.nextQueueItem ?: return
        if (!nextItem.localUri.isNullOrBlank()) return
        val remainingMs = durationMs - positionMs
        val fraction = positionMs.toFloat() / durationMs.toFloat()
        if (fraction < 0.75f && remainingMs > 25_000L) return
        if (!prefetchedVideoIds.add(nextItem.videoId)) return
        viewModelScope.launch {
            youTubeRepository.prefetchYouTubeVideo(nextItem.videoId)
        }
    }

    // --- Details, related & comments loading ---
    private suspend fun loadDetailsInternal(
        targetVideoId: String,
        forceRefresh: Boolean = false,
        excludeClients: Set<String> = emptySet()
    ) {
        if (!YOUTUBE_VIDEO_ID_REGEX.matches(targetVideoId)) {
            if (targetVideoId == activeVideoId) {
                _uiState.update { it.copy(detailsLoading = false, detailsError = "This video link is invalid.") }
            }
            return
        }
        _uiState.update { cur ->
            if (cur.videoId != targetVideoId) cur else cur.copy(detailsLoading = true, detailsError = null)
        }
        runCatching {
            val details = youTubeRepository.fetchYouTubeVideo(
                id = targetVideoId,
                purpose = ResolutionPurpose.PLAYBACK,
                forceRefresh = forceRefresh,
                excludeClients = excludeClients
            )
            val candidates = MediaSelection.selectPlaybackCandidates(
                sources = details.nativePlaybackCandidates,
                preferSafeAvc = trackController.preferSafeAvc,
                durationSeconds = details.durationSeconds,
                networkMaxVideoHeight = trackController.networkProfile.initialMaxVideoHeight,
                maxAudioBitrateBps = trackController.networkProfile.maxAudioBitrateBps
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
            if (targetVideoId != activeVideoId) return@onSuccess
            socialCoordinator.awaitHistoryLookup()
            if (targetVideoId != activeVideoId) return@onSuccess
            trackController.applyLoadedDetails(targetVideoId, details, candidates)
            if (details.channelId.isNotBlank()) {
                subscriptionBadgeTracker?.markVideoWatched(details.channelId, targetVideoId)
            }
            sponsorBlockCoordinator.onDetailsResolved(targetVideoId, isLivestream = details.livestream)
            libraryRepository.recordHistory(
                targetVideoId,
                LocalVideoMetadata(details.title, details.channel, details.thumbnail),
                progress = null
            )
        }.onFailure { err ->
            if (targetVideoId != activeVideoId) return@onFailure
            sponsorBlockCoordinator.onDetailsFailed()
            val mapped = com.hamp.vid.data.AppErrorMapper.from(
                err,
                context = com.hamp.vid.domain.ErrorContext.VIDEO_DETAILS
            )
            _uiState.update {
                it.copy(
                    detailsLoading = false,
                    detailsError = mapped.message,
                    detailsErrorDetail = mapped
                )
            }
        }
    }

    private suspend fun loadWatchNextInternal(targetVideoId: String) {
        if (!YOUTUBE_VIDEO_ID_REGEX.matches(targetVideoId)) return
        val showRelated = playbackPreferences.showRelatedContent.value
        _uiState.update { cur ->
            if (cur.videoId != targetVideoId) return@update cur
            cur.copy(
                relatedLoading = showRelated && cur.relatedVideos.isEmpty(),
                relatedError = if (showRelated && cur.relatedVideos.isEmpty()) null else if (!showRelated) null else cur.relatedError,
                relatedErrorDetail = if (showRelated && cur.relatedVideos.isEmpty()) null else if (!showRelated) null else cur.relatedErrorDetail,
                commentsLoading = cur.comments.isEmpty() && !cur.commentsDisabled,
                commentsError = if (cur.comments.isEmpty() && !cur.commentsDisabled) null else cur.commentsError,
                commentsErrorDetail = if (cur.comments.isEmpty() && !cur.commentsDisabled) null else cur.commentsErrorDetail
            )
        }
        runCatching { youTubeRepository.fetchYouTubeWatchNext(targetVideoId) }
            .onSuccess { result ->
                if (targetVideoId != activeVideoId) return@onSuccess
                _uiState.update { cur ->
                    val commentsResp = result.comments
                    val keepRelated = cur.relatedVideos.isNotEmpty() && result.relatedVideos.isEmpty()
                    val resolvedRelated = if (!cur.showRelatedContent) {
                        cur.relatedVideos
                    } else if (keepRelated) cur.relatedVideos else result.relatedVideos
                    val resolvedRelatedError = if (!cur.showRelatedContent) {
                        null
                    } else if (resolvedRelated.isEmpty()) "Related videos could not be loaded." else null

                    val keepExistingComments = cur.comments.isNotEmpty()
                    val resolvedComments = if (keepExistingComments) cur.comments else (commentsResp?.items ?: cur.comments)
                    val resolvedCommentCount = if (keepExistingComments) cur.commentCount else (commentsResp?.commentCount ?: cur.commentCount)
                    val resolvedCommentsNext = if (keepExistingComments) cur.commentsNextPage else commentsResp?.nextPage
                    val resolvedCommentsDisabled = if (keepExistingComments) cur.commentsDisabled else (commentsResp?.disabled ?: false)
                    val resolvedCommentsError = if (keepExistingComments || commentsResp != null) null else result.commentsError
                    val resolvedCommentsErrorDetail = resolvedCommentsError?.let {
                        com.hamp.vid.data.AppErrorMapper.fromMessage(
                            rawMessage = it,
                            context = com.hamp.vid.domain.ErrorContext.COMMENTS
                        )
                    }
                    val meta = result.metadata
                    val mergedDetails = if (cur.details != null && meta != null) {
                        cur.details.copy(
                            description = cur.details.description.ifBlank { meta.description },
                            likes = cur.details.likes.ifBlank { meta.likes },
                            publishedAt = cur.details.publishedAt.ifBlank {
                                meta.relativeDateText.ifBlank { meta.dateText }
                            },
                            views = if (cur.details.views.isBlank() || cur.details.views == "0") {
                                meta.viewCountText.ifBlank { cur.details.views }
                            } else {
                                cur.details.views
                            }
                        )
                    } else {
                        cur.details
                    }
                    cur.copy(
                        details = mergedDetails,
                        watchNextDescription = meta?.description?.takeIf { it.isNotBlank() } ?: cur.watchNextDescription,
                        watchNextLikes = meta?.likes?.takeIf { it.isNotBlank() } ?: cur.watchNextLikes,
                        watchNextRelativeDate = meta?.relativeDateText?.takeIf { it.isNotBlank() } ?: cur.watchNextRelativeDate,
                        watchNextDateText = meta?.dateText?.takeIf { it.isNotBlank() } ?: cur.watchNextDateText,
                        watchNextViews = meta?.viewCountText?.takeIf { it.isNotBlank() } ?: cur.watchNextViews,
                        relatedVideos = resolvedRelated,
                        relatedLoading = false,
                        relatedError = resolvedRelatedError,
                        relatedErrorDetail = resolvedRelatedError?.let {
                            com.hamp.vid.data.AppErrorMapper.fromMessage(
                                rawMessage = it,
                                context = com.hamp.vid.domain.ErrorContext.RELATED
                            )
                        },
                        comments = resolvedComments,
                        commentCount = resolvedCommentCount,
                        commentsNextPage = resolvedCommentsNext,
                        commentsDisabled = resolvedCommentsDisabled,
                        commentsLoading = false,
                        commentsError = resolvedCommentsError,
                        commentsErrorDetail = resolvedCommentsErrorDetail,
                        commentSortTokens = if (keepExistingComments) {
                            cur.commentSortTokens
                        } else {
                            commentsResp?.sortOptions?.takeIf { it.isNotEmpty() } ?: cur.commentSortTokens
                        }
                    )
                }
            }
            .onFailure { err ->
                if (targetVideoId != activeVideoId) return@onFailure
                val mappedRelated = com.hamp.vid.data.AppErrorMapper.from(
                    err,
                    context = com.hamp.vid.domain.ErrorContext.RELATED
                )
                val mappedComments = com.hamp.vid.data.AppErrorMapper.from(
                    err,
                    context = com.hamp.vid.domain.ErrorContext.COMMENTS
                )
                _uiState.update { cur ->
                    val showRelErr = cur.showRelatedContent && cur.relatedVideos.isEmpty()
                    val showComErr = cur.comments.isEmpty() && !cur.commentsDisabled
                    cur.copy(
                        relatedLoading = false,
                        relatedError = if (showRelErr) mappedRelated.message else null,
                        relatedErrorDetail = if (showRelErr) mappedRelated else null,
                        commentsLoading = false,
                        commentsError = if (showComErr) mappedComments.message else null,
                        commentsErrorDetail = if (showComErr) mappedComments else null
                    )
                }
            }
    }

    private fun loadRelated(targetVideoId: String) {
        relatedJob?.cancel()
        if (!playbackPreferences.showRelatedContent.value) {
            _uiState.update { it.copy(relatedLoading = false, relatedError = null, relatedErrorDetail = null) }
            return
        }
        if (!YOUTUBE_VIDEO_ID_REGEX.matches(targetVideoId)) return
        _uiState.update { cur ->
            if (cur.videoId != targetVideoId) cur else cur.copy(relatedLoading = true, relatedError = null, relatedErrorDetail = null)
        }
        relatedJob = viewModelScope.launch {
            runCatching { youTubeRepository.fetchYouTubeRelated(targetVideoId) }
                .onSuccess { items ->
                    if (targetVideoId != activeVideoId) return@onSuccess
                    _uiState.update { it.copy(relatedVideos = items, relatedLoading = false, relatedError = null, relatedErrorDetail = null) }
                }
                .onFailure { err ->
                    if (targetVideoId != activeVideoId) return@onFailure
                    val mapped = com.hamp.vid.data.AppErrorMapper.from(
                        err,
                        context = com.hamp.vid.domain.ErrorContext.RELATED
                    )
                    _uiState.update {
                        it.copy(
                            relatedLoading = false,
                            relatedError = mapped.message,
                            relatedErrorDetail = mapped
                        )
                    }
                }
        }
    }

    private fun loadComments(targetVideoId: String) {
        commentsJob?.cancel()
        if (!YOUTUBE_VIDEO_ID_REGEX.matches(targetVideoId)) return
        _uiState.update { cur ->
            if (cur.videoId != targetVideoId) cur else cur.copy(commentsLoading = true, commentsError = null, commentsErrorDetail = null)
        }
        val targetSortGeneration = commentSortGeneration
        commentsJob = viewModelScope.launch {
            runCatching { youTubeRepository.fetchYouTubeComments(targetVideoId) }
                .onSuccess { resp ->
                    if (targetVideoId != activeVideoId || targetSortGeneration != commentSortGeneration) return@onSuccess
                    var pendingSortResync: com.hamp.vid.domain.CommentSort? = null
                    _uiState.update { cur ->
                        val mergedTokens = resp.sortOptions.ifEmpty { cur.commentSortTokens }
                        if (cur.commentSort != com.hamp.vid.domain.CommentSort.TOP &&
                            !cur.commentSortTokens.containsKey(cur.commentSort) &&
                            mergedTokens.containsKey(cur.commentSort)
                        ) {
                            pendingSortResync = cur.commentSort
                        }
                        cur.copy(
                            comments = resp.items,
                            commentCount = resp.commentCount,
                            commentsNextPage = resp.nextPage,
                            commentsDisabled = resp.disabled,
                            commentsLoading = false,
                            commentsError = null,
                            commentsErrorDetail = null,
                            commentSortTokens = mergedTokens
                        )
                    }
                    pendingSortResync?.let { selectCommentSort(it, force = true) }
                }
                .onFailure { err ->
                    if (targetVideoId != activeVideoId) return@onFailure
                    val mapped = com.hamp.vid.data.AppErrorMapper.from(
                        err,
                        context = com.hamp.vid.domain.ErrorContext.COMMENTS
                    )
                    _uiState.update {
                        it.copy(
                            commentsLoading = false,
                            commentsError = mapped.message,
                            commentsErrorDetail = mapped
                        )
                    }
                }
        }
    }

    fun loadMoreComments() {
        val state = _uiState.value
        val next = state.commentsNextPage ?: return
        if (state.offlineOnly || state.commentsLoadingMore) return
        val targetId = state.videoId
        commentsLoadMoreJob?.cancel()
        val targetSortGeneration = commentSortGeneration
        commentsLoadMoreJob = viewModelScope.launch {
            _uiState.update { it.copy(commentsLoadingMore = true, commentsPageError = null, commentsPageErrorDetail = null) }
            runCatching { youTubeRepository.fetchYouTubeComments(targetId, next) }
                .onSuccess { resp ->
                    if (targetId != activeVideoId || targetSortGeneration != commentSortGeneration) return@onSuccess
                    _uiState.update { cur ->
                        val merged = (cur.comments + resp.items).distinctBy { it.id }
                        cur.copy(
                            comments = merged,
                            commentsNextPage = resp.nextPage,
                            commentsLoadingMore = false,
                            commentsPageError = null,
                            commentsPageErrorDetail = null
                        )
                    }
                }
                .onFailure { err ->
                    if (targetId != activeVideoId || targetSortGeneration != commentSortGeneration) return@onFailure
                    val mapped = com.hamp.vid.data.AppErrorMapper.from(
                        err,
                        context = com.hamp.vid.domain.ErrorContext.COMMENTS
                    )
                    _uiState.update {
                        it.copy(
                            commentsLoadingMore = false,
                            commentsPageError = mapped.message,
                            commentsPageErrorDetail = mapped
                        )
                    }
                }
        }
    }

    fun selectCommentSort(sort: com.hamp.vid.domain.CommentSort, force: Boolean = false) {
        val state = _uiState.value
        if ((!force && state.commentSort == sort) || state.offlineOnly) return
        val sortToken = state.commentSortTokens[sort]
        if (sortToken.isNullOrBlank()) {
            _uiState.update { it.copy(commentSort = sort) }
            return
        }
        val targetId = state.videoId
        commentsJob?.cancel()
        commentsLoadMoreJob?.cancel()
        commentReplyJobs.values.forEach { it.cancel() }
        commentReplyJobs.clear()
        val targetSortGeneration = ++commentSortGeneration
        _uiState.update {
            it.copy(
                commentSort = sort,
                comments = emptyList(),
                commentsNextPage = null,
                commentsLoading = true,
                commentsLoadingMore = false,
                commentsError = null,
                commentsErrorDetail = null,
                commentsPageError = null,
                commentsPageErrorDetail = null,
                commentRepliesByParentId = emptyMap(),
                commentRepliesNextPage = emptyMap(),
                loadingRepliesCommentIds = emptySet(),
                expandedReplyCommentIds = emptySet(),
                commentRepliesErrors = emptyMap()
            )
        }
        commentsJob = viewModelScope.launch {
            runCatching { youTubeRepository.fetchYouTubeComments(targetId, sortToken) }
                .onSuccess { resp ->
                    if (targetId != activeVideoId || targetSortGeneration != commentSortGeneration) return@onSuccess
                    _uiState.update { cur ->
                        cur.copy(
                            comments = resp.items,
                            commentCount = resp.commentCount ?: cur.commentCount,
                            commentsNextPage = resp.nextPage,
                            commentsDisabled = resp.disabled,
                            commentsLoading = false,
                            commentsError = null,
                            commentsErrorDetail = null,
                            commentSortTokens = resp.sortOptions.ifEmpty { cur.commentSortTokens }
                        )
                    }
                }
                .onFailure { err ->
                    if (targetId != activeVideoId || targetSortGeneration != commentSortGeneration) return@onFailure
                    val mapped = com.hamp.vid.data.AppErrorMapper.from(
                        err,
                        context = com.hamp.vid.domain.ErrorContext.COMMENTS
                    )
                    _uiState.update {
                        it.copy(
                            commentsLoading = false,
                            commentsError = mapped.message,
                            commentsErrorDetail = mapped
                        )
                    }
                }
        }
    }

    fun toggleCommentReplies(comment: com.hamp.vid.domain.LiveComment) {
        val id = comment.id
        val state = _uiState.value
        if (id in state.expandedReplyCommentIds) {
            _uiState.update { it.copy(expandedReplyCommentIds = it.expandedReplyCommentIds - id) }
            return
        }
        _uiState.update { it.copy(expandedReplyCommentIds = it.expandedReplyCommentIds + id) }
        val alreadyLoaded = !state.commentRepliesByParentId[id].isNullOrEmpty()
        val token = comment.repliesContinuation
        if (alreadyLoaded || state.offlineOnly || token.isNullOrBlank() || id in state.loadingRepliesCommentIds) {
            return
        }
        fetchRepliesForComment(id, token, append = false)
    }

    fun loadMoreCommentReplies(commentId: String) {
        val state = _uiState.value
        if (state.offlineOnly || commentId in state.loadingRepliesCommentIds) return
        val nextToken = if (state.commentRepliesNextPage.containsKey(commentId)) {
            state.commentRepliesNextPage[commentId]
        } else {
            state.comments.firstOrNull { it.id == commentId }?.repliesContinuation
        } ?: return
        val hasExisting = !state.commentRepliesByParentId[commentId].isNullOrEmpty()
        fetchRepliesForComment(commentId, nextToken, append = hasExisting)
    }

    private fun fetchRepliesForComment(commentId: String, token: String, append: Boolean) {
        val targetVideoId = activeVideoId
        val targetSortGeneration = commentSortGeneration
        commentReplyJobs[commentId]?.cancel()
        _uiState.update {
            it.copy(
                loadingRepliesCommentIds = it.loadingRepliesCommentIds + commentId,
                commentRepliesErrors = it.commentRepliesErrors - commentId
            )
        }
        commentReplyJobs[commentId] = viewModelScope.launch {
            runCatching { youTubeRepository.fetchYouTubeCommentReplies(token) }
                .onSuccess { resp ->
                    if (targetVideoId != activeVideoId || targetSortGeneration != commentSortGeneration) return@onSuccess
                    commentReplyJobs.remove(commentId)
                    _uiState.update { cur ->
                        val existing = if (append) cur.commentRepliesByParentId[commentId].orEmpty() else emptyList()
                        val merged = (existing + resp.items).distinctBy { it.id }
                        cur.copy(
                            commentRepliesByParentId = cur.commentRepliesByParentId + (commentId to merged),
                            commentRepliesNextPage = cur.commentRepliesNextPage + (commentId to resp.nextPage),
                            loadingRepliesCommentIds = cur.loadingRepliesCommentIds - commentId,
                            commentRepliesErrors = cur.commentRepliesErrors - commentId
                        )
                    }
                }
                .onFailure { err ->
                    if (targetVideoId != activeVideoId || targetSortGeneration != commentSortGeneration) return@onFailure
                    commentReplyJobs.remove(commentId)
                    val mapped = com.hamp.vid.data.AppErrorMapper.from(
                        err,
                        context = com.hamp.vid.domain.ErrorContext.COMMENTS
                    )
                    _uiState.update {
                        it.copy(
                            loadingRepliesCommentIds = it.loadingRepliesCommentIds - commentId,
                            commentRepliesErrors = it.commentRepliesErrors + (commentId to mapped.message)
                        )
                    }
                }
        }
    }

    // --- SponsorBlock ---
    override fun onPlaybackPositionForSponsorBlock(
        positionMs: Long,
        durationMs: Long,
        isScrubbing: Boolean,
        isPlaying: Boolean
    ): Long? = sponsorBlockCoordinator.onPlaybackPosition(positionMs, durationMs, isScrubbing, isPlaying)

    fun skipActiveSponsorSegment(currentPosMs: Long, durationMs: Long): Long? =
        sponsorBlockCoordinator.skipActiveSegment(currentPosMs, durationMs)

    fun undoLastSponsorSkip(): Long? = sponsorBlockCoordinator.undoLastSkip()

    fun dismissSponsorSkipUndo() = sponsorBlockCoordinator.dismissUndo()
}

private fun PlayerUiState.toPlaybackHostState(): PlaybackHostState = PlaybackHostState(
    videoId = videoId,
    title = title,
    channel = channel,
    thumbnail = thumbnail,
    localUri = localUri,
    offlineOnly = offlineOnly,
    playbackSessionNonce = playbackSessionNonce,
    candidateIndex = candidateIndex,
    activeSource = activeSource,
    isLiveStream = details?.liveState == LiveState.LIVE || details?.livestream == true,
    hasPrevious = hasPrevious,
    hasNext = nextQueueItem != null,
    autoplayNextEnabled = autoplayNextEnabled,
    audioOnlyMode = audioOnlyMode,
    selectedQualityHeight = selectedQualityHeight,
    autoMaxHeightCeiling = autoMaxHeightCeiling,
    maxAudioBitrateBps = maxAudioBitrateBps,
    initialBitrateEstimateBps = initialBitrateEstimateBps,
    playbackSpeed = playbackSpeed,
    sleepTimerExpiredNonce = sleepTimerExpiredNonce
)
