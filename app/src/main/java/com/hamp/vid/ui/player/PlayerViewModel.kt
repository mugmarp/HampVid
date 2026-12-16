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
import com.hamp.vid.domain.NetworkPlaybackProfile
import com.hamp.vid.domain.PlaybackSource
import com.hamp.vid.domain.QualityOption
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
import okhttp3.OkHttpClient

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
    val selectedQualityHeight: Int? = null,
    val autoMaxHeightCeiling: Int? = null,
    val activeTrackHeight: Int? = null,
    val availableAdaptiveHeights: List<Int> = emptyList(),
    val maxAudioBitrateBps: Long = 192_000L,
    val initialBitrateEstimateBps: Long = 1_800_000L,
    val qualityOptions: List<QualityOption> = emptyList(),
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
    private val youTubeSyncRepository: YouTubeSyncRepository,
    initialNetworkProfile: NetworkPlaybackProfile = NetworkPlaybackProfile.UNCONSTRAINED_DEFAULT,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) : ViewModel() {

    companion object {
        private const val AUTO_STEP_COOLDOWN_MS = 12_000L
    }

    val httpClient: OkHttpClient
        get() = youTubeRepository.innerTube.httpClient

    val streamingHttpClient: OkHttpClient
        get() = youTubeRepository.innerTube.streamingHttpClient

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
    private var networkProfile: NetworkPlaybackProfile = initialNetworkProfile
    private var preferSafeAvc: Boolean = MediaSelection.isRiskyVideoDecoder()

    private fun initialAutoCeiling(): Int? {
        val decoderCap = if (preferSafeAvc) 720 else 1080
        val netCap = networkProfile.initialMaxVideoHeight
        return minOf(decoderCap, netCap)
    }

    private fun effectiveAutoCeiling(): Int? {
        val baseCap = initialAutoCeiling()
        return when {
            stallLoweredCeiling != null && baseCap != null -> minOf(stallLoweredCeiling!!, baseCap)
            else -> baseCap ?: stallLoweredCeiling
        }
    }

    private val _uiState = MutableStateFlow(
        PlayerUiState(
            videoId = videoId,
            title = initialTitle ?: if (offlineOnly) "Offline Video" else "Loading video…",
            channel = initialChannel ?: "",
            thumbnail = initialThumbnail ?: "",
            offlineOnly = offlineOnly,
            detailsLoading = !offlineOnly,
            allCandidates = offlineCandidate,
            autoMaxHeightCeiling = initialAutoCeiling(),
            maxAudioBitrateBps = networkProfile.maxAudioBitrateBps,
            initialBitrateEstimateBps = networkProfile.estimatedBitrateBps,
            qualityOptions = MediaSelection.buildQualityOptions(
                candidates = offlineCandidate,
                rawSources = offlineCandidate,
                activeSource = offlineCandidate.firstOrNull(),
                preferSafeAvc = preferSafeAvc
            ),
            relatedLoading = !offlineOnly,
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
    private var watchNextJob: Job? = null
    private var captionJob: Job? = null
    private var lastExpiryRecoveryAt = 0L
    private var lastHistorySavedPositionMs = -1L
    private var stallLoweredCeiling: Int? = null
    private var stalledOffAdaptive: Boolean = false
    private var pendingManualQualityHeight: Int? = null
    private var manualCandidatePinActive: Boolean = false
    private var manualQualityLockStallCount: Int = 0
    private var lastStallStepAtMs: Long = Long.MIN_VALUE
    private val triedCandidateIndices = mutableSetOf<Int>()

    var savedPositionMs: Long = 0L
        private set

    var savedAutoPlay: Boolean = true
        private set

    fun savePlaybackSnapshot(positionMs: Long, autoPlay: Boolean) {
        savedPositionMs = positionMs.coerceAtLeast(0L)
        savedAutoPlay = autoPlay
    }

    @androidx.annotation.VisibleForTesting
    internal fun seedDetailsForTest(details: LiveVideoDetails) {
        val candidates = MediaSelection.selectPlaybackCandidates(
            sources = details.nativePlaybackCandidates,
            preferSafeAvc = preferSafeAvc,
            durationSeconds = details.durationSeconds,
            networkMaxVideoHeight = networkProfile.initialMaxVideoHeight,
            maxAudioBitrateBps = networkProfile.maxAudioBitrateBps
        )
        val combined = offlineCandidate + candidates
        val active = combined.firstOrNull()
        stallLoweredCeiling = null
        stalledOffAdaptive = false
        pendingManualQualityHeight = null
        manualCandidatePinActive = false
        manualQualityLockStallCount = 0
        lastStallStepAtMs = Long.MIN_VALUE
        triedCandidateIndices.clear()
        _uiState.update { cur ->
            cur.copy(
                details = details,
                title = details.title,
                channel = details.channel,
                thumbnail = details.thumbnail,
                detailsLoading = false,
                detailsError = null,
                allCandidates = combined,
                candidateIndex = 0,
                selectedQualityHeight = null,
                autoMaxHeightCeiling = initialAutoCeiling(),
                activeTrackHeight = active?.height,
                availableAdaptiveHeights = emptyList(),
                qualityOptions = MediaSelection.buildQualityOptions(
                    candidates = combined,
                    rawSources = details.nativePlaybackCandidates,
                    activeSource = active,
                    activeTrackHeight = active?.height,
                    preferSafeAvc = preferSafeAvc
                ),
                captionTracks = details.captionTracks,
                playbackError = null
            )
        }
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
            detailsJob = viewModelScope.launch {
                loadDetailsInternal()
            }
            watchNextJob = viewModelScope.launch {
                loadWatchNextInternal()
            }
        }
    }

    fun updateNetworkProfile(profile: NetworkPlaybackProfile) {
        val prevProfile = networkProfile
        if (profile == prevProfile) return
        networkProfile = profile

        // Ignore noisy linkDownstreamBandwidthKbps oscillations on the same transport.
        // Only adapt ceiling / restore adaptive playback on genuine transport-tier transitions.
        val transportUpgraded = (prevProfile.isMetered && !profile.isMetered) ||
            (prevProfile.isConstrained && !profile.isConstrained && prevProfile.transportLabel != profile.transportLabel) ||
            (!profile.isMetered && profile.initialMaxVideoHeight >= 720 && prevProfile.initialMaxVideoHeight <= 360)

        val transportDegraded = (!prevProfile.isMetered && profile.isMetered) ||
            (profile.isConstrained && profile.initialMaxVideoHeight <= 360 && prevProfile.initialMaxVideoHeight > 360) ||
            (!prevProfile.isConstrained && profile.isConstrained && profile.initialMaxVideoHeight < prevProfile.initialMaxVideoHeight && prevProfile.transportLabel != profile.transportLabel)

        if (transportUpgraded) {
            stallLoweredCeiling = null
            lastStallStepAtMs = Long.MIN_VALUE
            triedCandidateIndices.clear()
        }

        val effectiveCap = effectiveAutoCeiling()
        val shouldRestoreAdaptive = transportUpgraded && stalledOffAdaptive
        _uiState.update { cur ->
            val adaptiveIdx = if (shouldRestoreAdaptive && cur.selectedQualityHeight == null) {
                cur.allCandidates.indexOfFirst { cand ->
                    (cand.contentType == ContentType.DASH || cand.contentType == ContentType.HLS) &&
                        (cur.offlineOnly || MediaSelection.isFreshRemoteSource(cand))
                }.takeIf { it >= 0 && it != cur.candidateIndex }
            } else {
                null
            }
            if (adaptiveIdx != null) {
                stalledOffAdaptive = false
                val restoredSource = cur.allCandidates[adaptiveIdx]
                cur.copy(
                    candidateIndex = adaptiveIdx,
                    selectedQualityHeight = null,
                    autoMaxHeightCeiling = effectiveCap,
                    maxAudioBitrateBps = profile.maxAudioBitrateBps,
                    initialBitrateEstimateBps = profile.estimatedBitrateBps,
                    availableAdaptiveHeights = emptyList(),
                    playbackError = null,
                    feedbackMessage = "Connection improved: restoring adaptive quality",
                    qualityOptions = MediaSelection.buildQualityOptions(
                        candidates = cur.allCandidates,
                        rawSources = cur.details?.nativePlaybackCandidates ?: cur.allCandidates,
                        activeSource = restoredSource,
                        activeTrackHeight = restoredSource.height,
                        preferSafeAvc = preferSafeAvc
                    )
                )
            } else {
                val updatedCeiling = when {
                    cur.selectedQualityHeight != null -> cur.autoMaxHeightCeiling
                    transportUpgraded -> effectiveCap
                    transportDegraded -> listOfNotNull(cur.autoMaxHeightCeiling, profile.initialMaxVideoHeight).minOrNull()
                    else -> cur.autoMaxHeightCeiling
                }
                val updatedAudioCap = when {
                    transportUpgraded -> profile.maxAudioBitrateBps
                    transportDegraded && profile.initialMaxVideoHeight <= 360 -> profile.maxAudioBitrateBps
                    else -> cur.maxAudioBitrateBps
                }
                cur.copy(
                    maxAudioBitrateBps = updatedAudioCap,
                    initialBitrateEstimateBps = profile.estimatedBitrateBps,
                    autoMaxHeightCeiling = updatedCeiling
                )
            }
        }
    }

    fun retryDetails(force: Boolean = true) {
        if (offlineOnly) return
        if (!force && detailsJob?.isActive == true) return
        stallLoweredCeiling = null
        stalledOffAdaptive = false
        if (force) {
            pendingManualQualityHeight = null
        }
        manualCandidatePinActive = false
        manualQualityLockStallCount = 0
        lastStallStepAtMs = Long.MIN_VALUE
        triedCandidateIndices.clear()
        _uiState.update {
            it.copy(
                candidateIndex = 0,
                selectedQualityHeight = null,
                autoMaxHeightCeiling = initialAutoCeiling(),
                maxAudioBitrateBps = networkProfile.maxAudioBitrateBps,
                activeTrackHeight = null,
                availableAdaptiveHeights = emptyList(),
                playbackError = null
            )
        }
        detailsJob?.cancel()
        detailsJob = viewModelScope.launch {
            loadDetailsInternal()
        }
        val curState = _uiState.value
        val shouldRetryRelated = curState.relatedVideos.isEmpty() && curState.relatedError != null
        val shouldRetryComments = curState.comments.isEmpty() && !curState.commentsDisabled && curState.commentsError != null
        if (watchNextJob?.isActive != true) {
            when {
                shouldRetryRelated && shouldRetryComments -> {
                    watchNextJob = viewModelScope.launch {
                        loadWatchNextInternal()
                    }
                }
                shouldRetryRelated && relatedJob?.isActive != true -> loadRelated()
                shouldRetryComments && commentsJob?.isActive != true -> loadComments()
            }
        }
    }

    fun retryRelated() {
        if (!offlineOnly) loadRelated()
    }

    fun retryComments() {
        if (!offlineOnly) loadComments()
    }

    fun selectQualityOption(option: QualityOption) {
        val state = _uiState.value
        val chosen = state.allCandidates.getOrNull(option.candidateIndex) ?: return
        if (!state.offlineOnly && !MediaSelection.isFreshRemoteSource(chosen)) {
            pendingManualQualityHeight = if (option.isAuto) null else option.targetHeight
            _uiState.update {
                it.copy(feedbackMessage = "Refreshing stream URL for ${option.label}…")
            }
            retryDetails(force = false)
            return
        }
        if (option.isAuto) {
            stallLoweredCeiling = null
            pendingManualQualityHeight = null
            manualCandidatePinActive = false
        } else {
            pendingManualQualityHeight = option.targetHeight
        }
        stalledOffAdaptive = false
        manualQualityLockStallCount = 0
        lastStallStepAtMs = Long.MIN_VALUE
        triedCandidateIndices.clear()

        val active = state.activeSource
        val stayOnAdaptiveContainer = (active?.contentType == ContentType.DASH || active?.contentType == ContentType.HLS) &&
            option.candidateIndex == state.candidateIndex
        if (!option.isAuto) {
            val nextActiveSource = state.allCandidates.getOrNull(option.candidateIndex)
            val isNextAdaptive = nextActiveSource?.contentType == ContentType.DASH || nextActiveSource?.contentType == ContentType.HLS
            manualCandidatePinActive = !stayOnAdaptiveContainer && !isNextAdaptive
        }
        _uiState.update { cur ->
            val nextCandidates = cur.allCandidates
            val nextActive = nextCandidates.getOrNull(option.candidateIndex)
            val nextCeiling = if (option.isAuto) initialAutoCeiling() else null
            val nextAvailableHeights = if (stayOnAdaptiveContainer) cur.availableAdaptiveHeights else emptyList()
            cur.copy(
                candidateIndex = option.candidateIndex,
                selectedQualityHeight = if (stayOnAdaptiveContainer) option.targetHeight else null,
                autoMaxHeightCeiling = nextCeiling,
                maxAudioBitrateBps = networkProfile.maxAudioBitrateBps,
                availableAdaptiveHeights = nextAvailableHeights,
                playbackError = null,
                qualityOptions = MediaSelection.buildQualityOptions(
                    candidates = nextCandidates,
                    rawSources = cur.details?.nativePlaybackCandidates ?: nextCandidates,
                    activeSource = nextActive,
                    activeTrackHeight = if (stayOnAdaptiveContainer) cur.activeTrackHeight else nextActive?.height,
                    preferSafeAvc = preferSafeAvc,
                    availableTrackHeights = nextAvailableHeights
                )
            )
        }
    }

    fun selectCandidate(index: Int) {
        val candidates = _uiState.value.allCandidates
        val chosen = candidates.getOrNull(index) ?: return
        if (!_uiState.value.offlineOnly && !MediaSelection.isFreshRemoteSource(chosen)) {
            retryDetails(force = false)
            return
        }
        stallLoweredCeiling = null
        stalledOffAdaptive = false
        pendingManualQualityHeight = null
        manualCandidatePinActive = false
        manualQualityLockStallCount = 0
        lastStallStepAtMs = Long.MIN_VALUE
        triedCandidateIndices.clear()
        _uiState.update { cur ->
            val stay = index == cur.candidateIndex &&
                (chosen.contentType == ContentType.DASH || chosen.contentType == ContentType.HLS)
            val nextAvailable = if (stay) cur.availableAdaptiveHeights else emptyList()
            cur.copy(
                candidateIndex = index,
                selectedQualityHeight = null,
                autoMaxHeightCeiling = if (chosen.contentType == ContentType.DASH || chosen.contentType == ContentType.HLS) initialAutoCeiling() else cur.autoMaxHeightCeiling,
                maxAudioBitrateBps = networkProfile.maxAudioBitrateBps,
                availableAdaptiveHeights = nextAvailable,
                playbackError = null,
                qualityOptions = MediaSelection.buildQualityOptions(
                    candidates = candidates,
                    rawSources = cur.details?.nativePlaybackCandidates ?: candidates,
                    activeSource = chosen,
                    activeTrackHeight = chosen.height,
                    preferSafeAvc = preferSafeAvc,
                    availableTrackHeights = nextAvailable
                )
            )
        }
    }

    fun onActiveVideoTrackChanged(height: Int?) {
        val validHeight = height?.takeIf { it > 0 }
        _uiState.update { cur ->
            if (cur.activeTrackHeight == validHeight) return@update cur
            cur.copy(
                activeTrackHeight = validHeight,
                qualityOptions = MediaSelection.buildQualityOptions(
                    candidates = cur.allCandidates,
                    rawSources = cur.details?.nativePlaybackCandidates ?: cur.allCandidates,
                    activeSource = cur.activeSource,
                    activeTrackHeight = validHeight,
                    preferSafeAvc = preferSafeAvc,
                    availableTrackHeights = cur.availableAdaptiveHeights
                )
            )
        }
    }

    fun onAvailableVideoTracksChanged(heights: List<Int>) {
        val sorted = heights.filter { it > 0 }.distinct().sortedDescending()
        _uiState.update { cur ->
            val selected = cur.selectedQualityHeight
            val wasAlreadyKnownSupported = selected != null && selected in cur.availableAdaptiveHeights
            val unsupportedSelected = selected != null &&
                sorted.isNotEmpty() &&
                selected !in sorted &&
                !wasAlreadyKnownSupported
            if (cur.availableAdaptiveHeights == sorted && !unsupportedSelected) return@update cur
            val nextSelected = if (unsupportedSelected) null else selected
            val nextCeiling = if (unsupportedSelected) effectiveAutoCeiling() else cur.autoMaxHeightCeiling
            val nextFeedback = if (unsupportedSelected) {
                "${selected}p unsupported on this stream; switched to Auto"
            } else {
                cur.feedbackMessage
            }
            if (unsupportedSelected) {
                pendingManualQualityHeight = null
                manualQualityLockStallCount = 0
            }
            cur.copy(
                availableAdaptiveHeights = sorted,
                selectedQualityHeight = nextSelected,
                autoMaxHeightCeiling = nextCeiling,
                feedbackMessage = nextFeedback,
                qualityOptions = MediaSelection.buildQualityOptions(
                    candidates = cur.allCandidates,
                    rawSources = cur.details?.nativePlaybackCandidates ?: cur.allCandidates,
                    activeSource = cur.activeSource,
                    activeTrackHeight = cur.activeTrackHeight,
                    preferSafeAvc = preferSafeAvc,
                    availableTrackHeights = sorted
                )
            )
        }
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

    fun switchToSafeAvcFallback(alreadyUsingCompatibilityRenderer: Boolean = false): Boolean {
        val state = _uiState.value
        val active = state.activeSource
        val alreadySafeAvc = active != null &&
            active.contentType != ContentType.DASH &&
            (active.height ?: 0) in 1..720 &&
            (active.codecs.any { it.startsWith("avc1", ignoreCase = true) } ||
                (active.contentType == ContentType.PROGRESSIVE && active.codecs.isEmpty()))
        preferSafeAvc = true
        if (alreadySafeAvc) return false
        val details = state.details ?: return false
        val reranked = MediaSelection.selectPlaybackCandidates(
            sources = details.nativePlaybackCandidates,
            preferSafeAvc = true,
            durationSeconds = details.durationSeconds,
            networkMaxVideoHeight = minOf(720, networkProfile.initialMaxVideoHeight),
            maxAudioBitrateBps = networkProfile.maxAudioBitrateBps
        )
        val firstReranked = reranked.firstOrNull() ?: return false
        val sameDash = active?.contentType == ContentType.DASH &&
            firstReranked.contentType == ContentType.DASH &&
            firstReranked.dashManifestXml == active.dashManifestXml
        val targetList = if (sameDash && alreadyUsingCompatibilityRenderer) {
            reranked.filterNot { it.contentType == ContentType.DASH }.ifEmpty { reranked }
        } else {
            reranked
        }
        val firstCandidate = targetList.firstOrNull() ?: return false
        val unchangedSource = active != null &&
            firstCandidate.uri == active.uri &&
            firstCandidate.audioUri == active.audioUri &&
            firstCandidate.dashManifestXml == active.dashManifestXml
        if (unchangedSource && (alreadyUsingCompatibilityRenderer || firstCandidate.contentType != ContentType.DASH)) {
            return false
        }
        val combined = offlineCandidate + targetList
        stallLoweredCeiling = null
        stalledOffAdaptive = false
        pendingManualQualityHeight = null
        manualCandidatePinActive = false
        manualQualityLockStallCount = 0
        lastStallStepAtMs = Long.MIN_VALUE
        triedCandidateIndices.clear()
        _uiState.update {
            it.copy(
                allCandidates = combined,
                candidateIndex = 0,
                selectedQualityHeight = null,
                autoMaxHeightCeiling = minOf(720, networkProfile.initialMaxVideoHeight),
                maxAudioBitrateBps = networkProfile.maxAudioBitrateBps,
                availableAdaptiveHeights = emptyList(),
                playbackError = null,
                qualityOptions = MediaSelection.buildQualityOptions(
                    candidates = combined,
                    rawSources = details.nativePlaybackCandidates,
                    activeSource = combined.firstOrNull(),
                    activeTrackHeight = combined.firstOrNull()?.height,
                    preferSafeAvc = preferSafeAvc
                )
            )
        }
        return true
    }

    fun onPlaybackStalled(): Boolean {
        val state = _uiState.value
        val active = state.activeSource ?: return false
        val now = clockMs()

        // Honor explicit user quality selection (adaptive lock or manual fixed candidate) on the
        // first stall rather than silently wiping it away.
        val manualHeight = state.selectedQualityHeight ?: if (manualCandidatePinActive) active.height else null
        val isManualLocked = state.selectedQualityHeight != null || manualCandidatePinActive
        if (isManualLocked && manualQualityLockStallCount == 0) {
            manualQualityLockStallCount = 1
            lastStallStepAtMs = now
            val qualityText = manualHeight?.let { "${it}p" } ?: active.qualityLabel.ifBlank { "Selected quality" }
            _uiState.update { cur ->
                cur.copy(
                    feedbackMessage = "$qualityText is buffering slowly — tap Quality to switch to Auto"
                )
            }
            return false
        }

        // Prevent rapid-fire step-downs from cascading down every resolution inside a few seconds.
        if (lastStallStepAtMs != Long.MIN_VALUE && now - lastStallStepAtMs < AUTO_STEP_COOLDOWN_MS) {
            return false
        }

        // Adaptive DASH/HLS path: step down through supported heights (normalized to short edge for portrait video)
        if (active.contentType == ContentType.DASH || active.contentType == ContentType.HLS) {
            val manifestHeights = if (active.contentType == ContentType.DASH) {
                MediaSelection.dashManifestHeights(active.dashManifestXml)
            } else {
                emptyList()
            }
            val optionHeights = state.qualityOptions
                .mapNotNull { it.targetHeight }
                .filter { it > 0 }
                .distinct()
                .sortedDescending()
            val dashExplicitlyHasNoSupportedMatch = active.contentType == ContentType.DASH &&
                manifestHeights.isNotEmpty() &&
                state.availableAdaptiveHeights.isNotEmpty() &&
                manifestHeights.none { it in state.availableAdaptiveHeights }
            val rawHeights = if (active.contentType == ContentType.DASH && manifestHeights.isNotEmpty()) {
                if (state.availableAdaptiveHeights.isNotEmpty()) {
                    manifestHeights.filter { it in state.availableAdaptiveHeights }
                } else {
                    manifestHeights
                }
            } else {
                state.availableAdaptiveHeights.ifEmpty { optionHeights }
            }
            val rawSources = state.details?.nativePlaybackCandidates.orEmpty()
            val availableHeights = if (rawSources.isNotEmpty() && rawHeights.isNotEmpty()) {
                rawHeights.map { h ->
                    val matched = rawSources.firstOrNull {
                        it.height == h && it.width != null && it.width > 0
                    }
                    MediaSelection.effectiveResolutionTier(matched?.width, h) ?: h
                }.distinct().sortedDescending()
            } else {
                rawHeights
            }
            val manualTier = manualHeight?.let { mh ->
                val matched = rawSources.firstOrNull {
                    it.height == mh && it.width != null && it.width > 0
                } ?: active.takeIf { it.height == mh }
                MediaSelection.effectiveResolutionTier(matched?.width, mh) ?: mh
            }
            val currentCeil = manualTier
                ?: listOfNotNull(state.activeTrackHeight, state.autoMaxHeightCeiling).minOrNull()
                ?: availableHeights.firstOrNull()
                ?: 1080
            val nextCeil = when {
                dashExplicitlyHasNoSupportedMatch -> null
                availableHeights.isNotEmpty() -> {
                    val below = availableHeights.filter { it < currentCeil }
                    if (currentCeil > 480) {
                        below.firstOrNull { it in 361..480 } ?: below.firstOrNull()
                    } else {
                        below.firstOrNull()
                    }
                }
                else -> when {
                    currentCeil > 480 -> 480
                    currentCeil > 360 -> 360
                    currentCeil > 240 -> 240
                    else -> null
                }
            }
            if (nextCeil != null) {
                lastStallStepAtMs = now
                stallLoweredCeiling = nextCeil
                manualQualityLockStallCount = 0
                pendingManualQualityHeight = null
                _uiState.update { cur ->
                    cur.copy(
                        selectedQualityHeight = null,
                        autoMaxHeightCeiling = nextCeil,
                        feedbackMessage = if (manualTier != null) {
                            "${manualTier}p stalled repeatedly — adapting to ${nextCeil}p"
                        } else {
                            "Slow connection: adapting quality to ${nextCeil}p"
                        }
                    )
                }
                return true
            }
        }

        // Fallback to a lower-bitrate / progressive candidate if available (never retry failed candidates)
        triedCandidateIndices.add(state.candidateIndex)
        val currentHeight = active.height ?: Int.MAX_VALUE
        val lowerIdx = state.allCandidates.withIndex()
            .filter { (idx, cand) ->
                idx != state.candidateIndex &&
                    idx !in triedCandidateIndices &&
                    (cand.uri.startsWith("file:///") || MediaSelection.isFreshRemoteSource(cand)) &&
                    cand.contentType != ContentType.DASH &&
                    ((cand.height ?: 0) in 1 until currentHeight || cand.contentType == ContentType.PROGRESSIVE)
            }
            .sortedWith(
                compareByDescending<IndexedValue<PlaybackSource>> {
                    it.value.contentType == ContentType.PROGRESSIVE && (it.value.height ?: 0) <= 360
                }.thenBy { it.value.height ?: Int.MAX_VALUE }
            )
            .firstOrNull()?.index

        if (lowerIdx != null) {
            val nextSource = state.allCandidates[lowerIdx]
            lastStallStepAtMs = now
            manualCandidatePinActive = false
            manualQualityLockStallCount = 0
            pendingManualQualityHeight = null
            if (active.contentType == ContentType.DASH || active.contentType == ContentType.HLS) {
                stalledOffAdaptive = true
            }
            stallLoweredCeiling = null
            _uiState.update { cur ->
                cur.copy(
                    candidateIndex = lowerIdx,
                    selectedQualityHeight = null,
                    playbackError = null,
                    feedbackMessage = "Slow connection: switching to ${nextSource.qualityLabel}",
                    qualityOptions = MediaSelection.buildQualityOptions(
                        candidates = cur.allCandidates,
                        rawSources = cur.details?.nativePlaybackCandidates ?: cur.allCandidates,
                        activeSource = nextSource,
                        activeTrackHeight = nextSource.height,
                        preferSafeAvc = preferSafeAvc
                    )
                )
            }
            return true
        }
        return onPlaybackFailed("Stream stalled while buffering.")
    }

    fun onPlaybackFailed(errorMessage: String?): Boolean {
        val state = _uiState.value
        triedCandidateIndices.add(state.candidateIndex)
        val failingHeight = state.activeSource?.height
        val nextIndex = state.allCandidates.withIndex()
            .filter { (idx, candidate) ->
                val freshOrLocal = candidate.uri.startsWith("file:///") || MediaSelection.isFreshRemoteSource(candidate)
                if (idx in triedCandidateIndices || !freshOrLocal) return@filter false
                if (failingHeight != null && failingHeight <= 480) {
                    val h = candidate.height
                    candidate.contentType == ContentType.PROGRESSIVE ||
                        candidate.contentType == ContentType.HLS ||
                        (h != null && h <= failingHeight)
                } else {
                    true
                }
            }
            .sortedWith(
                compareByDescending<IndexedValue<PlaybackSource>> { (_, cand) ->
                    cand.contentType == ContentType.PROGRESSIVE
                }
                    .thenByDescending { (_, cand) ->
                        cand.contentType == ContentType.HLS
                    }
                    .thenByDescending { (_, cand) ->
                        val maxH = failingHeight ?: Int.MAX_VALUE
                        (cand.height ?: 0) in 1..maxH
                    }
                    .thenBy { it.index }
            )
            .firstOrNull()?.index
        if (nextIndex != null) {
            val nextSource = state.allCandidates[nextIndex]
            manualCandidatePinActive = false
            manualQualityLockStallCount = 0
            lastStallStepAtMs = Long.MIN_VALUE
            _uiState.update { cur ->
                cur.copy(
                    candidateIndex = nextIndex,
                    selectedQualityHeight = null,
                    playbackError = null,
                    qualityOptions = MediaSelection.buildQualityOptions(
                        candidates = cur.allCandidates,
                        rawSources = cur.details?.nativePlaybackCandidates ?: cur.allCandidates,
                        activeSource = nextSource,
                        activeTrackHeight = nextSource.height,
                        preferSafeAvc = preferSafeAvc
                    )
                )
            }
            return true
        }
        val current = state.activeSource
        val now = clockMs()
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
                                preferSafeAvc = preferSafeAvc,
                                durationSeconds = details.durationSeconds,
                                networkMaxVideoHeight = networkProfile.initialMaxVideoHeight,
                                maxAudioBitrateBps = networkProfile.maxAudioBitrateBps
                            )
                            val updatedCandidates = if (refreshedCandidates.isNotEmpty()) {
                                offlineCandidate + refreshedCandidates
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
                                    preferSafeAvc = preferSafeAvc
                                ),
                                captionTracks = details.captionTracks,
                                captionRefreshing = false
                            )
                        }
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

    private suspend fun loadDetailsInternal() {
        if (!Regex("^[\\w-]{6,20}$").matches(videoId)) {
            _uiState.update { it.copy(detailsLoading = false, detailsError = "This video link is invalid.") }
            return
        }
        _uiState.update { it.copy(detailsLoading = true, detailsError = null) }
        runCatching {
            val details = youTubeRepository.fetchYouTubeVideo(videoId, ResolutionPurpose.PLAYBACK)
            val candidates = MediaSelection.selectPlaybackCandidates(
                sources = details.nativePlaybackCandidates,
                preferSafeAvc = preferSafeAvc,
                durationSeconds = details.durationSeconds,
                networkMaxVideoHeight = networkProfile.initialMaxVideoHeight,
                maxAudioBitrateBps = networkProfile.maxAudioBitrateBps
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
            val combined = offlineCandidate + candidates
            val desiredHeight = pendingManualQualityHeight
            pendingManualQualityHeight = null
            val targetIdx = if (desiredHeight != null) {
                val adaptiveIdx = combined.indexOfFirst {
                    it.contentType == ContentType.DASH || it.contentType == ContentType.HLS
                }
                if (adaptiveIdx >= 0) {
                    adaptiveIdx
                } else {
                    combined.indexOfFirst { it.height == desiredHeight }.takeIf { it >= 0 } ?: 0
                }
            } else {
                0
            }
            val active = combined.getOrNull(targetIdx) ?: combined.firstOrNull()
            val restoredSelectedHeight = if (
                desiredHeight != null &&
                (active?.contentType == ContentType.DASH || active?.contentType == ContentType.HLS)
            ) {
                desiredHeight
            } else {
                null
            }
            stallLoweredCeiling = null
            stalledOffAdaptive = false
            manualCandidatePinActive = desiredHeight != null && restoredSelectedHeight == null
            manualQualityLockStallCount = 0
            lastStallStepAtMs = Long.MIN_VALUE
            triedCandidateIndices.clear()
            _uiState.update { cur ->
                cur.copy(
                    details = details,
                    title = details.title,
                    channel = details.channel,
                    thumbnail = details.thumbnail,
                    detailsLoading = false,
                    detailsError = null,
                    allCandidates = combined,
                    candidateIndex = targetIdx,
                    selectedQualityHeight = restoredSelectedHeight,
                    autoMaxHeightCeiling = if (restoredSelectedHeight == null) initialAutoCeiling() else null,
                    activeTrackHeight = active?.height,
                    availableAdaptiveHeights = emptyList(),
                    qualityOptions = MediaSelection.buildQualityOptions(
                        candidates = combined,
                        rawSources = details.nativePlaybackCandidates,
                        activeSource = active,
                        activeTrackHeight = active?.height,
                        preferSafeAvc = preferSafeAvc
                    ),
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

    private suspend fun loadWatchNextInternal() {
        if (!Regex("^[\\w-]{6,20}$").matches(videoId)) return
        _uiState.update { cur ->
            cur.copy(
                relatedLoading = cur.relatedVideos.isEmpty(),
                relatedError = if (cur.relatedVideos.isEmpty()) null else cur.relatedError,
                commentsLoading = cur.comments.isEmpty() && !cur.commentsDisabled,
                commentsError = if (cur.comments.isEmpty() && !cur.commentsDisabled) null else cur.commentsError
            )
        }
        runCatching { youTubeRepository.fetchYouTubeWatchNext(videoId) }
            .onSuccess { result ->
                _uiState.update { cur ->
                    val commentsResp = result.comments
                    val keepRelated = cur.relatedVideos.isNotEmpty() && result.relatedVideos.isEmpty()
                    val resolvedRelated = if (keepRelated) cur.relatedVideos else result.relatedVideos
                    val resolvedRelatedError = if (resolvedRelated.isEmpty()) "Related videos could not be loaded." else null

                    val keepExistingComments = cur.comments.isNotEmpty()
                    val resolvedComments = if (keepExistingComments) cur.comments else (commentsResp?.items ?: cur.comments)
                    val resolvedCommentCount = if (keepExistingComments) cur.commentCount else (commentsResp?.commentCount ?: cur.commentCount)
                    val resolvedCommentsNext = if (keepExistingComments) cur.commentsNextPage else commentsResp?.nextPage
                    val resolvedCommentsDisabled = if (keepExistingComments) cur.commentsDisabled else (commentsResp?.disabled ?: false)
                    val resolvedCommentsError = if (keepExistingComments || commentsResp != null) null else result.commentsError
                    cur.copy(
                        relatedVideos = resolvedRelated,
                        relatedLoading = false,
                        relatedError = resolvedRelatedError,
                        comments = resolvedComments,
                        commentCount = resolvedCommentCount,
                        commentsNextPage = resolvedCommentsNext,
                        commentsDisabled = resolvedCommentsDisabled,
                        commentsLoading = false,
                        commentsError = resolvedCommentsError
                    )
                }
            }
            .onFailure { err ->
                val msg = err.message ?: "Related items could not be loaded."
                _uiState.update { cur ->
                    cur.copy(
                        relatedLoading = false,
                        relatedError = if (cur.relatedVideos.isEmpty()) msg else null,
                        commentsLoading = false,
                        commentsError = if (cur.comments.isEmpty() && !cur.commentsDisabled) msg else null
                    )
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
