package com.hamp.vid.ui.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hamp.vid.data.DefaultScreenOrientation
import com.hamp.vid.data.InMemoryPlaybackPreferences
import com.hamp.vid.data.PlaybackPreferences
import com.hamp.vid.data.SponsorBlockApi
import com.hamp.vid.data.SponsorBlockClient
import com.hamp.vid.data.SubscriptionBadgeTracker
import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.account.YouTubeAccountApi
import com.hamp.vid.data.account.YouTubeSyncRepository
import com.hamp.vid.data.captions.CaptionsService
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.data.db.OfflineExtrasCodec
import com.hamp.vid.data.db.OfflineVideoExtrasEntity
import com.hamp.vid.data.db.PlaylistModel
import com.hamp.vid.data.download.DownloadRepository
import com.hamp.vid.data.download.OfflineDownloadItem
import com.hamp.vid.domain.AudioTrackOption
import com.hamp.vid.domain.AudioTrackSupport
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
import com.hamp.vid.domain.SponsorBlockLogic
import com.hamp.vid.domain.SponsorCategory
import com.hamp.vid.domain.SponsorSegment
import com.hamp.vid.domain.SponsorSkipBehavior
import com.hamp.vid.domain.SponsorSkipUndoState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToLong
import okhttp3.OkHttpClient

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
    val audioTracks: List<AudioTrackOption> = emptyList(),
    val selectedAudioTrackId: String? = null,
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
    val fillScreen: Boolean = false,
    val audioOnlyMode: Boolean = false,
    val localUri: String? = null,
    val playlistId: String? = null,
    val playlistName: String? = null,
    val queue: List<QueuedVideoItem> = emptyList(),
    val queueIndex: Int = 0,
    val autoplayNextEnabled: Boolean = true,
    val backgroundPlaybackEnabled: Boolean = true,
    val autoEnterPipEnabled: Boolean = true,
    val defaultOrientation: DefaultScreenOrientation = DefaultScreenOrientation.AUTO,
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
    val historyResumedFromMs: Long? = null
) {
    val activeSource: PlaybackSource? get() = allCandidates.getOrNull(candidateIndex)
    val audioOnlySavesData: Boolean
        get() {
            val src = activeSource ?: return false
            return src.contentType == ContentType.DASH ||
                src.contentType == ContentType.HLS ||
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
            ?: if (Regex("^[\\w-]{6,20}$").matches(videoId)) {
                "https://www.youtube.com/watch?v=$videoId"
            } else {
                "https://www.youtube.com"
            }
}

class PlayerViewModel(
    videoId: String,
    initialTitle: String?,
    initialChannel: String?,
    initialThumbnail: String?,
    localUri: String?,
    private val youTubeRepository: YouTubeRepository,
    private val libraryRepository: LibraryRepository,
    private val downloadRepository: DownloadRepository,
    private val youTubeSyncRepository: YouTubeSyncRepository,
    initialNetworkProfile: NetworkPlaybackProfile = NetworkPlaybackProfile.UNCONSTRAINED_DEFAULT,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val initialPlaylistId: String? = null,
    private val initialQueueIndex: Int = 0,
    private val queueOfflineDownloads: Boolean = false,
    private val playbackPreferences: PlaybackPreferences = InMemoryPlaybackPreferences(),
    private val subscriptionBadgeTracker: SubscriptionBadgeTracker? = null,
    private val sponsorBlockApi: SponsorBlockApi = SponsorBlockClient.shared
) : ViewModel() {

    companion object {
        private const val AUTO_STEP_COOLDOWN_MS = 12_000L
    }

    val httpClient: OkHttpClient
        get() = youTubeRepository.innerTube.httpClient

    val streamingHttpClient: OkHttpClient
        get() = youTubeRepository.innerTube.streamingHttpClient

    private var activeVideoId: String = videoId
    private var activeLocalUri: String? = localUri

    private fun offlineCandidatesFor(uri: String?): List<PlaybackSource> =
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

    private val activeOfflineOnly: Boolean
        get() = !activeLocalUri.isNullOrBlank()

    private var networkProfile: NetworkPlaybackProfile = initialNetworkProfile
    private var preferSafeAvc: Boolean = MediaSelection.isRiskyVideoDecoder()

    private fun initialAutoCeiling(): Int? {
        val decoderCap = if (preferSafeAvc) 720 else 1080
        val netCap = networkProfile.initialMaxVideoHeight
        val userMaxCap = playbackPreferences.maxAutoQualityHeight.value.takeIf { it > 0 }
        return listOfNotNull(decoderCap, netCap, userMaxCap).minOrNull()
    }

    private fun effectiveAutoCeiling(): Int? {
        val baseCap = initialAutoCeiling()
        return when {
            stallLoweredCeiling != null && baseCap != null -> minOf(stallLoweredCeiling!!, baseCap)
            else -> baseCap ?: stallLoweredCeiling
        }
    }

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

    private val _uiState = MutableStateFlow(
        PlayerUiState(
            videoId = videoId,
            title = initialTitleResolved,
            channel = initialChannel ?: "",
            thumbnail = initialThumbnail ?: "",
            offlineOnly = initialOfflineOnly,
            detailsLoading = !initialOfflineOnly,
            allCandidates = initialOfflineCandidates,
            autoMaxHeightCeiling = initialAutoCeiling(),
            maxAudioBitrateBps = networkProfile.maxAudioBitrateBps,
            initialBitrateEstimateBps = networkProfile.estimatedBitrateBps,
            qualityOptions = MediaSelection.buildQualityOptions(
                candidates = initialOfflineCandidates,
                rawSources = initialOfflineCandidates,
                activeSource = initialOfflineCandidates.firstOrNull(),
                preferSafeAvc = preferSafeAvc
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
            showRelatedContent = playbackPreferences.showRelatedContent.value,
            sponsorBlockEnabled = playbackPreferences.sponsorBlockEnabled.value,
            sponsorBlockBehavior = playbackPreferences.sponsorBlockBehavior.value,
            sponsorBlockCategories = playbackPreferences.sponsorBlockCategories.value,
            playedSessionVideoIds = setOf(videoId)
        )
    )
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    private val _dislikedVideoIds = MutableStateFlow<Set<String>>(emptySet())

    val isLiked: StateFlow<Boolean> = combine(
        _uiState.map { it.videoId }.distinctUntilChanged(),
        libraryRepository.likedVideoIds
    ) { vid, ids -> vid in ids }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val isDisliked: StateFlow<Boolean> = combine(
        _uiState.map { it.videoId }.distinctUntilChanged(),
        _dislikedVideoIds
    ) { vid, ids -> vid in ids }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val isSaved: StateFlow<Boolean> = combine(
        _uiState.map { it.videoId }.distinctUntilChanged(),
        libraryRepository.savedVideoIds
    ) { vid, ids -> vid in ids }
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
    private var commentsLoadMoreJob: Job? = null
    private var watchNextJob: Job? = null
    private var captionJob: Job? = null
    private var historyLookupJob: Job? = null
    private var offlineExtrasJob: Job? = null
    private var sponsorBlockJob: Job? = null
    private var sponsorBlockInitialDetailsPending: Boolean = !activeOfflineOnly
    private val skippedSponsorUuids = HashSet<String>()
    private val dismissedSponsorUuids = HashSet<String>()
    private var sponsorUndoToken = 0
    private var offlineCaptionCuesByTrackId: Map<String, List<CaptionCue>> = emptyMap()
    private var lastExpiryRecoveryAt = 0L
    private var lastHistorySavedPositionMs = -1L
    private var latestPlaybackPosMs: Long = 0L
    private var latestPlaybackDurMs: Long = 0L
    private var pendingHistoryProgress: Float? = null
    private var skipHistoryResumeForSession: Boolean = false
    private val prefetchedVideoIds = HashSet<String>()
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
        val combined = offlineCandidatesFor(activeLocalUri) + candidates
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

    @androidx.annotation.VisibleForTesting
    internal fun seedRelatedVideosForTest(items: List<LiveVideo>) {
        _uiState.update {
            it.copy(
                relatedVideos = items,
                relatedLoading = false,
                relatedError = null
            )
        }
    }

    @androidx.annotation.VisibleForTesting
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
                val effectiveCap = effectiveAutoCeiling()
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
                _uiState.update { cur ->
                    if (!enabled) {
                        cur.copy(
                            sponsorBlockEnabled = false,
                            sponsorSegments = emptyList(),
                            activeSponsorSegment = null,
                            sponsorSkipUndo = null
                        )
                    } else {
                        cur.copy(sponsorBlockEnabled = true)
                    }
                }
                if (!enabled) {
                    sponsorBlockJob?.cancel()
                } else if (!activeOfflineOnly && !(initial && sponsorBlockInitialDetailsPending)) {
                    loadSponsorSegments(activeVideoId)
                }
            }
        }
        viewModelScope.launch {
            playbackPreferences.sponsorBlockBehavior.collect { behavior ->
                _uiState.update { cur ->
                    if (cur.sponsorBlockBehavior == behavior) {
                        cur
                    } else if (behavior == SponsorSkipBehavior.MARKERS_ONLY) {
                        cur.copy(
                            sponsorBlockBehavior = behavior,
                            activeSponsorSegment = null,
                            sponsorSkipUndo = null
                        )
                    } else {
                        cur.copy(sponsorBlockBehavior = behavior)
                    }
                }
            }
        }
        viewModelScope.launch {
            playbackPreferences.sponsorBlockCategories.collect { categories ->
                val changed = _uiState.value.sponsorBlockCategories != categories
                _uiState.update { cur ->
                    cur.copy(
                        sponsorBlockCategories = categories,
                        activeSponsorSegment = cur.activeSponsorSegment?.takeIf { it.category in categories }
                    )
                }
                if (changed && playbackPreferences.sponsorBlockEnabled.value && !activeOfflineOnly) {
                    loadSponsorSegments(activeVideoId)
                }
            }
        }
        startHistoryLookup(activeVideoId)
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
                hydratePlaylistQueue(initialPlaylistId, initialQueueIndex, videoId)
            }
        } else if (queueOfflineDownloads) {
            viewModelScope.launch {
                hydrateOfflineQueue(videoId)
            }
        }
        if (!activeOfflineOnly) {
            val targetId = activeVideoId
            detailsJob = viewModelScope.launch {
                loadDetailsInternal(targetId)
            }
            watchNextJob = viewModelScope.launch {
                loadWatchNextInternal(targetId)
            }
        } else {
            startOfflineExtrasLookup(activeVideoId)
        }
    }

    private fun startOfflineExtrasLookup(targetId: String) {
        offlineExtrasJob?.cancel()
        offlineCaptionCuesByTrackId = emptyMap()
        if (targetId.isBlank()) return
        offlineExtrasJob = viewModelScope.launch {
            val entity = runCatching { libraryRepository.getOfflineExtras(targetId) }.getOrNull() ?: return@launch
            if (targetId != activeVideoId || !activeOfflineOnly) return@launch
            val decodedComments = OfflineExtrasCodec.decodeComments(entity.commentsJson)
            val decodedCaptions = OfflineExtrasCodec.decodeCaptions(entity.captionsJson)
            val cachedTracks = decodedCaptions.tracks.filter { !decodedCaptions.cuesByTrackId[it.id].isNullOrEmpty() }
            offlineCaptionCuesByTrackId = decodedCaptions.cuesByTrackId
            _uiState.update { cur ->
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
                val nextTitle = if (cur.title.isBlank() || cur.title == "Offline Video" || cur.title == "Loading video…") {
                    entity.title.ifBlank { cur.title }
                } else cur.title
                val nextChannel = cur.channel.ifBlank { entity.channel }
                val nextThumb = cur.thumbnail.ifBlank { entity.thumbnail }
                cur.copy(
                    title = nextTitle,
                    channel = nextChannel,
                    thumbnail = nextThumb,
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

    private fun startHistoryLookup(targetId: String) {
        historyLookupJob?.cancel()
        pendingHistoryProgress = null
        skipHistoryResumeForSession = false
        if (targetId.isBlank()) return
        historyLookupJob = viewModelScope.launch {
            val entry = runCatching { libraryRepository.getHistoryEntry(targetId) }.getOrNull()
            if (targetId == activeVideoId) {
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
        _uiState.update { it.copy(historyResumedFromMs = positionMs.takeIf { p -> p > 0L }) }
    }

    fun clearHistoryResumedBanner() {
        _uiState.update { if (it.historyResumedFromMs == null) it else it.copy(historyResumedFromMs = null) }
    }

    fun prepareExplicitRestart() {
        pendingHistoryProgress = null
        skipHistoryResumeForSession = true
        _uiState.update { if (it.historyResumedFromMs == null) it else it.copy(historyResumedFromMs = null) }
    }

    private suspend fun hydratePlaylistQueue(
        targetPlaylistId: String,
        requestedIndex: Int,
        initialId: String
    ) {
        val playlist = libraryRepository.getPlaylist(targetPlaylistId) ?: return
        val items = libraryRepository.getPlaylistItems(targetPlaylistId)
        if (items.isEmpty()) return
        val catalog = libraryRepository.videoCatalog.first()
        val historyById = libraryRepository.history.first().associateBy { it.videoId }
        val cur = _uiState.value
        val hydrated = items.map { entry ->
            val vid = entry.videoId
            val meta = catalog[vid] ?: historyById[vid]?.let {
                LocalVideoMetadata(it.title, it.channel, it.thumbnail)
            }
            val existing = cur.queue.firstOrNull { it.videoId == vid }
            QueuedVideoItem(
                videoId = vid,
                title = meta?.title?.takeIf { it.isNotBlank() }
                    ?: existing?.title?.takeIf { it.isNotBlank() && it != "Loading video…" }
                    ?: "Video $vid",
                channel = meta?.channel?.takeIf { it.isNotBlank() } ?: existing?.channel.orEmpty(),
                thumbnail = meta?.thumbnail?.takeIf { it.isNotBlank() } ?: existing?.thumbnail.orEmpty(),
                localUri = existing?.localUri,
                durationLabel = existing?.durationLabel
            )
        }
        val currentId = _uiState.value.videoId
        val idx = when {
            requestedIndex in hydrated.indices && hydrated[requestedIndex].videoId == initialId -> requestedIndex
            else -> hydrated.indexOfFirst { it.videoId == currentId }.takeIf { it >= 0 }
                ?: hydrated.indexOfFirst { it.videoId == initialId }.takeIf { it >= 0 }
                ?: 0
        }
        _uiState.update { stateNow ->
            stateNow.copy(
                playlistId = playlist.id,
                playlistName = playlist.name,
                queue = hydrated,
                queueIndex = idx
            )
        }
    }

    private suspend fun hydrateOfflineQueue(initialId: String) {
        val downloadsList = downloadRepository.downloads.value.ifEmpty {
            withTimeoutOrNull(1500L) {
                downloadRepository.downloads.first { it.isNotEmpty() }
            }.orEmpty()
        }
        val completed = downloadsList.filter { it.status == "completed" && !it.uri.isNullOrBlank() }
        if (completed.size <= 1) return
        val hydrated = completed.map { item ->
            QueuedVideoItem(
                videoId = item.videoId,
                title = item.title.ifBlank { "Offline Video" },
                channel = item.channel,
                thumbnail = item.thumbnail,
                localUri = item.uri
            )
        }
        val currentId = _uiState.value.videoId
        val idx = hydrated.indexOfFirst {
            it.videoId == currentId && (activeLocalUri == null || it.localUri == activeLocalUri)
        }.takeIf { it >= 0 }
            ?: hydrated.indexOfFirst { it.videoId == initialId }.takeIf { it >= 0 }
            ?: 0
        _uiState.update { stateNow ->
            stateNow.copy(
                playlistName = stateNow.playlistName ?: "Offline Downloads",
                queue = hydrated,
                queueIndex = idx
            )
        }
    }

    fun playNext(): Boolean {
        val cur = _uiState.value
        val target = cur.nextQueueItem ?: return false
        return when {
            cur.hasExplicitNext -> {
                switchToQueueItem(target, cur.queue, cur.queueIndex + 1)
                true
            }
            cur.loopQueue && cur.queue.size > 1 -> {
                switchToQueueItem(target, cur.queue, 0)
                true
            }
            else -> {
                val baseQueue = cur.queue.ifEmpty {
                    listOf(
                        QueuedVideoItem(
                            videoId = cur.videoId,
                            title = cur.title,
                            channel = cur.channel,
                            thumbnail = cur.thumbnail,
                            localUri = cur.localUri
                        )
                    )
                }
                val safeEnd = (cur.queueIndex + 1).coerceAtMost(baseQueue.size)
                val updatedQueue = baseQueue.take(safeEnd) + target
                switchToQueueItem(target, updatedQueue, safeEnd)
                true
            }
        }
    }

    fun playPrevious(): Boolean {
        val cur = _uiState.value
        val prevIdx = cur.queueIndex - 1
        val target = cur.queue.getOrNull(prevIdx) ?: return false
        switchToQueueItem(target, cur.queue, prevIdx)
        return true
    }

    fun playQueueIndex(index: Int): Boolean {
        val cur = _uiState.value
        if (index == cur.queueIndex) return false
        val target = cur.queue.getOrNull(index) ?: return false
        switchToQueueItem(target, cur.queue, index)
        return true
    }

    fun playRelatedVideo(video: LiveVideo) {
        val cur = _uiState.value
        if (video.id == cur.videoId) return
        val existingIdx = cur.queue.indexOfFirst { it.videoId == video.id }
        if (existingIdx >= 0) {
            switchToQueueItem(
                target = cur.queue[existingIdx],
                nextQueue = cur.queue,
                nextIndex = existingIdx,
                clearPlaylist = false
            )
            return
        }
        val item = QueuedVideoItem(
            videoId = video.id,
            title = video.title,
            channel = video.channel,
            thumbnail = video.thumbnail,
            durationLabel = video.duration
        )
        val baseQueue = cur.queue.ifEmpty {
            listOf(
                QueuedVideoItem(
                    videoId = cur.videoId,
                    title = cur.title,
                    channel = cur.channel,
                    thumbnail = cur.thumbnail,
                    localUri = cur.localUri
                )
            )
        }
        val safeEnd = (cur.queueIndex + 1).coerceAtMost(baseQueue.size)
        val updatedQueue = baseQueue.take(safeEnd) + item + baseQueue.drop(safeEnd)
        switchToQueueItem(
            target = item,
            nextQueue = updatedQueue,
            nextIndex = safeEnd,
            clearPlaylist = false
        )
    }

    fun removeFromQueue(index: Int) {
        _uiState.update { cur ->
            if (index !in cur.queue.indices || index == cur.queueIndex || cur.queue.size <= 1) {
                return@update cur
            }
            val updated = cur.queue.toMutableList().apply { removeAt(index) }
            val nextIdx = if (index < cur.queueIndex) (cur.queueIndex - 1).coerceAtLeast(0) else cur.queueIndex
            cur.copy(queue = updated, queueIndex = nextIdx.coerceIn(0, updated.lastIndex))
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
            cur.copy(
                audioOnlyMode = next,
                feedbackMessage = when {
                    !next -> "Switched back to video"
                    cur.audioOnlySavesData -> "Audio only · video data paused"
                    else -> "Audio only · same data for this format"
                }
            )
        }
        return next
    }

    fun setAudioOnlyMode(enabled: Boolean) {
        _uiState.update { cur ->
            if (cur.audioOnlyMode == enabled) cur else cur.copy(audioOnlyMode = enabled)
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
        _uiState.update { it.copy(audioOnlyMode = false, isFullscreen = false) }
        switchToQueueItem(
            target = item,
            nextQueue = listOf(item),
            nextIndex = 0,
            clearPlaylist = newPlaylistId.isNullOrBlank()
        )
        if (!newPlaylistId.isNullOrBlank()) {
            viewModelScope.launch {
                hydratePlaylistQueue(newPlaylistId, newStartIndex, newVideoId)
            }
        } else if (newQueueOfflineDownloads) {
            viewModelScope.launch {
                hydrateOfflineQueue(newVideoId)
            }
        }
    }

    fun playCurrentOnline() {
        val cur = _uiState.value
        if (!cur.offlineOnly) return
        if (latestPlaybackDurMs > 0L && latestPlaybackPosMs >= 1_000L) {
            flushProgress(latestPlaybackPosMs, latestPlaybackDurMs)
        }
        detailsJob?.cancel()
        relatedJob?.cancel()
        commentsJob?.cancel()
        commentsLoadMoreJob?.cancel()
        watchNextJob?.cancel()
        captionJob?.cancel()
        sponsorBlockJob?.cancel()
        sponsorBlockInitialDetailsPending = true
        skippedSponsorUuids.clear()
        dismissedSponsorUuids.clear()

        val targetId = cur.videoId
        activeVideoId = targetId
        activeLocalUri = null
        savedPositionMs = 0L
        savedAutoPlay = true
        lastHistorySavedPositionMs = -1L
        latestPlaybackPosMs = 0L
        latestPlaybackDurMs = 0L
        lastExpiryRecoveryAt = 0L
        stallLoweredCeiling = null
        stalledOffAdaptive = false
        pendingManualQualityHeight = null
        manualCandidatePinActive = false
        manualQualityLockStallCount = 0
        lastStallStepAtMs = Long.MIN_VALUE
        triedCandidateIndices.clear()
        startHistoryLookup(targetId)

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
                allCandidates = emptyList(),
                candidateIndex = 0,
                playbackError = null,
                selectedQualityHeight = null,
                autoMaxHeightCeiling = initialAutoCeiling(),
                activeTrackHeight = null,
                availableAdaptiveHeights = emptyList(),
                qualityOptions = emptyList(),
                captionTracks = emptyList(),
                selectedCaptionTrackId = null,
                captionCues = emptyList(),
                captionLoading = false,
                captionRefreshing = false,
                captionError = null,
                audioTracks = emptyList(),
                selectedAudioTrackId = null,
                sponsorSegments = emptyList(),
                activeSponsorSegment = null,
                sponsorSkipUndo = null,
                relatedVideos = emptyList(),
                relatedLoading = playbackPreferences.showRelatedContent.value,
                relatedError = null,
                comments = emptyList(),
                commentCount = null,
                commentsLoading = true,
                commentsError = null,
                commentsNextPage = null,
                commentsDisabled = false,
                commentsLoadingMore = false,
                commentsPageError = null,
                queue = updatedQueue,
                playbackSessionNonce = stateNow.playbackSessionNonce + 1,
                historyResumedFromMs = null
            )
        }
        detailsJob = viewModelScope.launch {
            loadDetailsInternal(targetId)
        }
        watchNextJob = viewModelScope.launch {
            loadWatchNextInternal(targetId)
        }
    }

    private fun switchToQueueItem(
        target: QueuedVideoItem,
        nextQueue: List<QueuedVideoItem>,
        nextIndex: Int,
        clearPlaylist: Boolean = false
    ) {
        if (latestPlaybackDurMs > 0L && latestPlaybackPosMs >= 1_000L) {
            flushProgress(latestPlaybackPosMs, latestPlaybackDurMs)
        }
        detailsJob?.cancel()
        relatedJob?.cancel()
        commentsJob?.cancel()
        commentsLoadMoreJob?.cancel()
        watchNextJob?.cancel()
        captionJob?.cancel()
        offlineExtrasJob?.cancel()
        sponsorBlockJob?.cancel()
        sponsorBlockInitialDetailsPending = target.localUri.isNullOrBlank()
        skippedSponsorUuids.clear()
        dismissedSponsorUuids.clear()
        offlineCaptionCuesByTrackId = emptyMap()

        val targetId = target.videoId
        val nextUri = target.localUri
        val nextOfflineCandidates = offlineCandidatesFor(nextUri)
        val nextOfflineOnly = !nextUri.isNullOrBlank()

        activeVideoId = targetId
        activeLocalUri = nextUri
        savedPositionMs = 0L
        savedAutoPlay = true
        lastHistorySavedPositionMs = -1L
        latestPlaybackPosMs = 0L
        latestPlaybackDurMs = 0L
        lastExpiryRecoveryAt = 0L
        stallLoweredCeiling = null
        stalledOffAdaptive = false
        pendingManualQualityHeight = null
        manualCandidatePinActive = false
        manualQualityLockStallCount = 0
        lastStallStepAtMs = Long.MIN_VALUE
        triedCandidateIndices.clear()
        startHistoryLookup(targetId)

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
                allCandidates = nextOfflineCandidates,
                candidateIndex = 0,
                playbackError = null,
                selectedQualityHeight = null,
                autoMaxHeightCeiling = initialAutoCeiling(),
                activeTrackHeight = nextOfflineCandidates.firstOrNull()?.height,
                availableAdaptiveHeights = emptyList(),
                maxAudioBitrateBps = networkProfile.maxAudioBitrateBps,
                initialBitrateEstimateBps = networkProfile.estimatedBitrateBps,
                qualityOptions = MediaSelection.buildQualityOptions(
                    candidates = nextOfflineCandidates,
                    rawSources = nextOfflineCandidates,
                    activeSource = nextOfflineCandidates.firstOrNull(),
                    preferSafeAvc = preferSafeAvc
                ),
                captionTracks = emptyList(),
                selectedCaptionTrackId = null,
                captionCues = emptyList(),
                captionLoading = false,
                captionRefreshing = false,
                captionError = null,
                audioTracks = emptyList(),
                selectedAudioTrackId = null,
                sponsorSegments = emptyList(),
                activeSponsorSegment = null,
                sponsorSkipUndo = null,
                relatedVideos = emptyList(),
                relatedLoading = !nextOfflineOnly && playbackPreferences.showRelatedContent.value,
                relatedError = null,
                comments = emptyList(),
                commentCount = null,
                commentsLoading = !nextOfflineOnly,
                commentsError = null,
                commentsNextPage = null,
                commentsDisabled = false,
                commentsLoadingMore = false,
                commentsPageError = null,
                resolvingDownload = false,
                playlistId = if (clearPlaylist) null else cur.playlistId,
                playlistName = if (clearPlaylist) null else cur.playlistName,
                queue = nextQueue,
                queueIndex = nextIndex,
                playedSessionVideoIds = cur.playedSessionVideoIds + targetId,
                playbackSessionNonce = cur.playbackSessionNonce + 1,
                historyResumedFromMs = null
            )
        }

        val hasResolvedTitle = target.title.isNotBlank() &&
            target.title != "Loading video…" &&
            target.title != "Offline Video" &&
            !target.title.startsWith("Video ")
        if (nextOfflineOnly && hasResolvedTitle) {
            viewModelScope.launch {
                libraryRepository.recordHistory(
                    targetId,
                    LocalVideoMetadata(target.title, target.channel, target.thumbnail),
                    progress = null
                )
            }
        }
        if (!nextOfflineOnly) {
            detailsJob = viewModelScope.launch {
                loadDetailsInternal(targetId)
            }
            watchNextJob = viewModelScope.launch {
                loadWatchNextInternal(targetId)
            }
        } else {
            startOfflineExtrasLookup(targetId)
        }
    }

    fun updateNetworkProfile(profile: NetworkPlaybackProfile) {
        val prevProfile = networkProfile
        if (profile == prevProfile) return
        networkProfile = profile

        // Ignore noisy linkDownstreamBandwidthKbps oscillations on the same transport.
        // Only adapt ceiling / restore adaptive playback on genuine tier or connectivity transitions.
        val reconnectedFromOffline = prevProfile.isOffline && !profile.isOffline
        val transportUpgraded = (reconnectedFromOffline && !profile.isConstrained) ||
            (prevProfile.isMetered && !profile.isMetered) ||
            (prevProfile.isConstrained && !profile.isConstrained && prevProfile.transportLabel != profile.transportLabel) ||
            (!profile.isMetered && profile.initialMaxVideoHeight >= 720 && prevProfile.initialMaxVideoHeight <= 360)

        val transportDegraded = (!prevProfile.isMetered && profile.isMetered) ||
            (profile.initialMaxVideoHeight < prevProfile.initialMaxVideoHeight)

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
                    transportDegraded -> listOfNotNull(cur.autoMaxHeightCeiling, effectiveCap, profile.initialMaxVideoHeight).minOrNull()
                    else -> cur.autoMaxHeightCeiling
                }
                val updatedAudioCap = when {
                    transportUpgraded -> profile.maxAudioBitrateBps
                    transportDegraded && profile.initialMaxVideoHeight < prevProfile.initialMaxVideoHeight -> profile.maxAudioBitrateBps
                    else -> cur.maxAudioBitrateBps
                }
                cur.copy(
                    maxAudioBitrateBps = updatedAudioCap,
                    initialBitrateEstimateBps = profile.estimatedBitrateBps,
                    autoMaxHeightCeiling = updatedCeiling
                )
            }
        }
        if (reconnectedFromOffline && !activeOfflineOnly) {
            val curState = _uiState.value
            if (curState.playbackError != null || curState.detailsError != null) {
                retryDetails(force = true, preserveQuality = true)
            }
        }
    }

    fun retryDetails(force: Boolean = true, preserveQuality: Boolean = false) {
        if (activeOfflineOnly) return
        if (!force && detailsJob?.isActive == true) return
        val targetId = activeVideoId
        val preservedHeight = if (preserveQuality) {
            _uiState.value.selectedQualityHeight ?: pendingManualQualityHeight
        } else {
            null
        }
        stallLoweredCeiling = null
        stalledOffAdaptive = false
        if (preserveQuality) {
            pendingManualQualityHeight = preservedHeight
        } else if (force) {
            pendingManualQualityHeight = null
        }
        manualCandidatePinActive = false
        manualQualityLockStallCount = 0
        lastStallStepAtMs = Long.MIN_VALUE
        triedCandidateIndices.clear()
        _uiState.update {
            it.copy(
                candidateIndex = 0,
                selectedQualityHeight = preservedHeight,
                autoMaxHeightCeiling = if (preservedHeight == null) initialAutoCeiling() else null,
                maxAudioBitrateBps = networkProfile.maxAudioBitrateBps,
                activeTrackHeight = null,
                availableAdaptiveHeights = emptyList(),
                playbackError = null
            )
        }
        detailsJob?.cancel()
        detailsJob = viewModelScope.launch {
            loadDetailsInternal(targetId, forceRefresh = force)
        }
        val curState = _uiState.value
        val shouldRetryRelated = curState.relatedVideos.isEmpty() && curState.relatedError != null
        val shouldRetryComments = curState.comments.isEmpty() && !curState.commentsDisabled && curState.commentsError != null
        if (watchNextJob?.isActive != true) {
            when {
                shouldRetryRelated && shouldRetryComments -> {
                    watchNextJob = viewModelScope.launch {
                        loadWatchNextInternal(targetId)
                    }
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
        val rawSources = _uiState.value.details?.nativePlaybackCandidates.orEmpty()
        val sorted = heights.filter { it > 0 }.map { h ->
            val matched = rawSources.firstOrNull {
                it.height == h && it.width != null && it.width in 1 until h
            }
            MediaSelection.effectiveResolutionTier(matched?.width, h) ?: h
        }.distinct().sortedDescending()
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

    fun selectAudioTrack(trackId: String) {
        val current = _uiState.value
        val rawSources = current.details?.nativePlaybackCandidates ?: return
        val matched = current.audioTracks.firstOrNull { it.id == trackId } ?: return
        if (current.selectedAudioTrackId == matched.id) return
        val rebuilt = MediaSelection.selectPlaybackCandidates(
            sources = rawSources,
            preferSafeAvc = preferSafeAvc,
            durationSeconds = current.details.durationSeconds,
            networkMaxVideoHeight = networkProfile.initialMaxVideoHeight,
            maxAudioBitrateBps = networkProfile.maxAudioBitrateBps,
            preferredAudioTrackKey = matched.id
        )
        if (rebuilt.isEmpty()) return
        val combined = offlineCandidatesFor(activeLocalUri) + rebuilt
        val preferredIdx = combined.indexOfFirst { it.contentType == ContentType.DASH }
            .takeIf { it >= 0 }
            ?: combined.indexOfFirst { it.contentType == ContentType.ADAPTIVE_VIDEO && !it.audioUri.isNullOrBlank() }
                .takeIf { it >= 0 }
            ?: combined.indexOfFirst { it.contentType == ContentType.PROGRESSIVE }
                .takeIf { it >= 0 }
            ?: 0
        val active = combined.getOrNull(preferredIdx)
        triedCandidateIndices.clear()
        manualCandidatePinActive = false
        _uiState.update { cur ->
            cur.copy(
                allCandidates = combined,
                candidateIndex = preferredIdx,
                selectedAudioTrackId = matched.id,
                feedbackMessage = "Audio: ${matched.label}",
                qualityOptions = MediaSelection.buildQualityOptions(
                    candidates = combined,
                    rawSources = rawSources,
                    activeSource = active,
                    activeTrackHeight = cur.activeTrackHeight,
                    preferSafeAvc = preferSafeAvc,
                    availableTrackHeights = cur.availableAdaptiveHeights
                )
            )
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        _uiState.update { it.copy(playbackSpeed = speed.coerceIn(0.25f, 3.0f)) }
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
            networkMaxVideoHeight = minOf(720, initialAutoCeiling() ?: 720),
            maxAudioBitrateBps = networkProfile.maxAudioBitrateBps,
            preferredAudioTrackKey = state.selectedAudioTrackId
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
        val combined = offlineCandidatesFor(activeLocalUri) + targetList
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
                autoMaxHeightCeiling = initialAutoCeiling(),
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
            val rawSources = state.details?.nativePlaybackCandidates.orEmpty()
            val normalizedAvailableAdaptive = if (rawSources.isNotEmpty() && state.availableAdaptiveHeights.isNotEmpty()) {
                state.availableAdaptiveHeights.map { h ->
                    val matched = rawSources.firstOrNull {
                        it.height == h && it.width != null && it.width in 1 until h
                    }
                    MediaSelection.effectiveResolutionTier(matched?.width, h) ?: h
                }.distinct().sortedDescending()
            } else {
                state.availableAdaptiveHeights
            }
            val dashExplicitlyHasNoSupportedMatch = active.contentType == ContentType.DASH &&
                manifestHeights.isNotEmpty() &&
                normalizedAvailableAdaptive.isNotEmpty() &&
                manifestHeights.none { it in normalizedAvailableAdaptive }
            val rawHeights = if (active.contentType == ContentType.DASH && manifestHeights.isNotEmpty()) {
                if (normalizedAvailableAdaptive.isNotEmpty()) {
                    manifestHeights.filter { it in normalizedAvailableAdaptive }
                } else {
                    manifestHeights
                }
            } else {
                normalizedAvailableAdaptive.ifEmpty { optionHeights }
            }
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
        val current = state.activeSource
        val now = clockMs()
        val looksExpiredError = errorMessage?.contains("403") == true ||
            errorMessage?.contains("410") == true ||
            errorMessage?.contains("expired", ignoreCase = true) == true
        val shouldRefreshBeforeFallback = !state.offlineOnly &&
            current != null &&
            now - lastExpiryRecoveryAt >= 30_000L &&
            (!MediaSelection.isFreshRemoteSource(current, now) || (latestPlaybackPosMs > 15_000L && looksExpiredError))
        if (shouldRefreshBeforeFallback) {
            lastExpiryRecoveryAt = now
            retryDetails(force = true, preserveQuality = true)
            return true
        }
        triedCandidateIndices.add(state.candidateIndex)
        val failingHeight = state.activeSource?.height
        val nextIndex = state.allCandidates.withIndex()
            .filter { (idx, candidate) ->
                val freshOrLocal = candidate.uri.startsWith("file:///") || MediaSelection.isFreshRemoteSource(candidate, now)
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
        if (!state.offlineOnly && current != null && now - lastExpiryRecoveryAt >= 30_000L) {
            lastExpiryRecoveryAt = now
            retryDetails(force = true)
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
        val cachedCues = offlineCaptionCuesByTrackId[trackId]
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
                    val errMsg = err.message ?: "Captions could not be loaded."
                    _uiState.update {
                        if (it.selectedCaptionTrackId == trackId) {
                            it.copy(
                                captionLoading = false,
                                captionError = errMsg,
                                feedbackMessage = errMsg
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
            _uiState.update { it.copy(captionRefreshing = true, captionError = null) }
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
                                preferSafeAvc = preferSafeAvc,
                                durationSeconds = details.durationSeconds,
                                networkMaxVideoHeight = networkProfile.initialMaxVideoHeight,
                                maxAudioBitrateBps = networkProfile.maxAudioBitrateBps,
                                preferredAudioTrackKey = cur.selectedAudioTrackId
                            )
                            val baseOffline = offlineCandidatesFor(cur.localUri)
                            val updatedCandidates = if (refreshedCandidates.isNotEmpty()) {
                                baseOffline + refreshedCandidates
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
                    if (targetId != activeVideoId) return@onFailure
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
        if (state.offlineOnly || state.commentsLoadingMore) return
        val targetId = state.videoId
        commentsLoadMoreJob?.cancel()
        commentsLoadMoreJob = viewModelScope.launch {
            _uiState.update { it.copy(commentsLoadingMore = true, commentsPageError = null) }
            runCatching { youTubeRepository.fetchYouTubeComments(targetId, next) }
                .onSuccess { resp ->
                    if (targetId != activeVideoId) return@onSuccess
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
                    if (targetId != activeVideoId) return@onFailure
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
        val clampedPos = positionMs.coerceIn(0L, durationMs)
        latestPlaybackPosMs = clampedPos
        latestPlaybackDurMs = durationMs
        if (lastHistorySavedPositionMs >= 0L && kotlin.math.abs(clampedPos - lastHistorySavedPositionMs) < 10_000L) {
            return
        }
        lastHistorySavedPositionMs = clampedPos
        val state = _uiState.value
        val targetId = state.videoId
        val meta = LocalVideoMetadata(state.title, state.channel, state.thumbnail)
        val fraction = (clampedPos.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        viewModelScope.launch {
            libraryRepository.recordHistory(targetId, meta, fraction)
        }
    }

    fun flushProgress(positionMs: Long, durationMs: Long) {
        if (durationMs <= 0L) return
        val clampedPos = positionMs.coerceIn(0L, durationMs)
        latestPlaybackPosMs = clampedPos
        latestPlaybackDurMs = durationMs
        val state = _uiState.value
        if (state.title.isBlank() ||
            state.title == "Loading video…" ||
            state.title == "Offline Video" ||
            state.title.startsWith("Video ")
        ) {
            return
        }
        if (lastHistorySavedPositionMs >= 0L && kotlin.math.abs(clampedPos - lastHistorySavedPositionMs) < 1_000L) {
            return
        }
        lastHistorySavedPositionMs = clampedPos
        val targetId = state.videoId
        val meta = LocalVideoMetadata(state.title, state.channel, state.thumbnail)
        val fraction = (clampedPos.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        viewModelScope.launch {
            libraryRepository.recordHistory(targetId, meta, fraction)
        }
    }

    fun maybePrefetchNext(positionMs: Long, durationMs: Long) {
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

    fun toggleLike() {
        val state = _uiState.value
        val targetId = state.videoId
        val wasLiked = isLiked.value
        val wasDisliked = targetId in _dislikedVideoIds.value
        val meta = LocalVideoMetadata(state.title, state.channel, state.thumbnail)
        if (!wasLiked) {
            _dislikedVideoIds.update { it - targetId }
        }
        viewModelScope.launch {
            libraryRepository.toggleLike(targetId, meta, currentlyLiked = wasLiked)
            if (youTubeSyncRepository.authManager.state.value.hasYouTubeScope) {
                val rating = if (wasLiked) "none" else "like"
                youTubeSyncRepository.rateVideoWithSync(targetId, rating)
                    .onSuccess { msg -> _uiState.update { it.copy(feedbackMessage = msg) } }
                    .onFailure { err ->
                        libraryRepository.toggleLike(targetId, meta, currentlyLiked = !wasLiked)
                        if (wasDisliked) {
                            _dislikedVideoIds.update { it + targetId }
                        }
                        _uiState.update {
                            it.copy(feedbackMessage = err.message ?: "YouTube rating sync failed.")
                        }
                    }
            }
        }
    }

    fun toggleDislike() {
        val state = _uiState.value
        val targetId = state.videoId
        val wasDisliked = targetId in _dislikedVideoIds.value
        val wasLiked = isLiked.value
        val meta = LocalVideoMetadata(state.title, state.channel, state.thumbnail)
        _dislikedVideoIds.update { current ->
            if (wasDisliked) current - targetId else current + targetId
        }
        viewModelScope.launch {
            if (!wasDisliked && wasLiked) {
                libraryRepository.toggleLike(targetId, meta, currentlyLiked = true)
            }
            if (youTubeSyncRepository.authManager.state.value.hasYouTubeScope) {
                val rating = if (wasDisliked) "none" else "dislike"
                youTubeSyncRepository.rateVideoWithSync(targetId, rating)
                    .onSuccess { msg -> _uiState.update { it.copy(feedbackMessage = msg) } }
                    .onFailure { err ->
                        _dislikedVideoIds.update { current ->
                            if (wasDisliked) current + targetId else current - targetId
                        }
                        if (!wasDisliked && wasLiked) {
                            libraryRepository.toggleLike(targetId, meta, currentlyLiked = false)
                        }
                        _uiState.update {
                            it.copy(feedbackMessage = err.message ?: "YouTube rating sync failed.")
                        }
                    }
            } else {
                _uiState.update {
                    it.copy(feedbackMessage = if (wasDisliked) "Dislike removed" else "Disliked")
                }
            }
        }
    }

    fun toggleSave() {
        val state = _uiState.value
        val targetId = state.videoId
        val meta = LocalVideoMetadata(state.title, state.channel, state.thumbnail)
        viewModelScope.launch {
            libraryRepository.toggleSave(targetId, meta, currentlySaved = isSaved.value)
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
        val targetId = state.videoId
        val meta = LocalVideoMetadata(state.title, state.channel, state.thumbnail)
        viewModelScope.launch {
            if (currentlyAdded) {
                youTubeSyncRepository.removeVideoFromPlaylistWithSync(playlistId, targetId)
                    .onSuccess { msg ->
                        _uiState.update { it.copy(feedbackMessage = "$msg ($playlistName)") }
                    }
                    .onFailure { err ->
                        _uiState.update { it.copy(feedbackMessage = err.message ?: "Could not update playlist.") }
                    }
            } else {
                youTubeSyncRepository.addVideoToPlaylistWithSync(playlistId, targetId, meta)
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
        val targetId = currentState.videoId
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
                    youTubeRepository.fetchYouTubeVideo(targetId, purpose)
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
            if (_uiState.value.videoId == targetId && _uiState.value.details == null) {
                _uiState.update { it.copy(details = resolvedDetails) }
            }
            downloadRepository.startDownload(resolvedDetails, format)
                .onSuccess {
                    cacheOfflineExtrasForDownload(resolvedDetails)
                    _uiState.update {
                        it.copy(
                            resolvingDownload = false,
                            feedbackMessage = "Download queued: ${resolvedDetails.title.ifBlank { targetId }}"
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

    private fun cacheOfflineExtrasForDownload(details: LiveVideoDetails) {
        val currentState = _uiState.value
        val existingComments = if (currentState.videoId == details.id) currentState.comments else emptyList()
        val existingCommentCount = if (currentState.videoId == details.id) currentState.commentCount else null
        val existingDisabled = if (currentState.videoId == details.id) currentState.commentsDisabled else false
        viewModelScope.launch {
            var commentsToSave = existingComments
            var commentCount = existingCommentCount
            var commentsDisabled = existingDisabled
            if (commentsToSave.isEmpty() && !commentsDisabled && Regex("^[\\w-]{6,20}$").matches(details.id)) {
                runCatching { youTubeRepository.fetchYouTubeComments(details.id) }.onSuccess { resp ->
                    commentsToSave = resp.items
                    commentCount = resp.commentCount
                    commentsDisabled = resp.disabled
                }
            }
            val preferredTrack = OfflineExtrasCodec.selectPreferredOfflineCaptionTrack(details.captionTracks)
            val cuesMap = mutableMapOf<String, List<CaptionCue>>()
            var cachedLang: String? = null
            if (preferredTrack != null) {
                val cues = runCatching { youTubeRepository.loadCaptions(preferredTrack) }.getOrNull()
                if (!cues.isNullOrEmpty()) {
                    cuesMap[preferredTrack.id] = cues
                    cachedLang = preferredTrack.languageCode.takeIf { it.isNotBlank() }
                }
            }
            val tracksToSave = if (preferredTrack != null && cuesMap.containsKey(preferredTrack.id)) {
                listOf(preferredTrack)
            } else {
                emptyList()
            }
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
                        commentsJson = OfflineExtrasCodec.encodeComments(commentsToSave),
                        commentCount = commentCount,
                        commentsDisabled = commentsDisabled,
                        captionsJson = OfflineExtrasCodec.encodeCaptions(tracksToSave, cuesMap),
                        captionsLang = cachedLang,
                        updatedAt = clockMs()
                    )
                )
            }
        }
    }

    fun deleteDownloadsForVideo() {
        val targetId = activeVideoId
        viewModelScope.launch {
            downloadRepository.removeDownloadsByVideoId(targetId)
            runCatching { libraryRepository.deleteOfflineExtras(targetId) }
            _uiState.update { it.copy(feedbackMessage = "Removed saved formats for this video.") }
        }
    }

    fun clearFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    private suspend fun loadDetailsInternal(targetVideoId: String, forceRefresh: Boolean = false) {
        if (!Regex("^[\\w-]{6,20}$").matches(targetVideoId)) {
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
                forceRefresh = forceRefresh
            )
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
            if (targetVideoId != activeVideoId) return@onSuccess
            withTimeoutOrNull(150L) { historyLookupJob?.join() }
            if (targetVideoId != activeVideoId) return@onSuccess
            val combined = offlineCandidatesFor(activeLocalUri) + candidates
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
            val extractedAudioTracks = AudioTrackSupport.extractAudioTrackOptions(details.nativePlaybackCandidates)
            val initialAudioTrackId = extractedAudioTracks.firstOrNull { it.isOriginal }?.id
                ?: extractedAudioTracks.firstOrNull()?.id
            _uiState.update { cur ->
                val updatedQueue = cur.queue.map { q ->
                    if (q.videoId == targetVideoId) {
                        q.copy(
                            title = details.title.ifBlank { q.title },
                            channel = details.channel.ifBlank { q.channel },
                            thumbnail = details.thumbnail.ifBlank { q.thumbnail }
                        )
                    } else q
                }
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
                    audioTracks = extractedAudioTracks,
                    selectedAudioTrackId = initialAudioTrackId,
                    captionTracks = details.captionTracks,
                    playbackError = null,
                    queue = updatedQueue
                )
            }
            if (details.channelId.isNotBlank()) {
                subscriptionBadgeTracker?.markVideoWatched(details.channelId, targetVideoId)
            }
            sponsorBlockInitialDetailsPending = false
            if (details.livestream) {
                sponsorBlockJob?.cancel()
                _uiState.update { cur ->
                    if (cur.videoId != targetVideoId) cur else cur.copy(
                        sponsorSegments = emptyList(),
                        activeSponsorSegment = null,
                        sponsorSkipUndo = null
                    )
                }
            } else if (!activeOfflineOnly && playbackPreferences.sponsorBlockEnabled.value) {
                loadSponsorSegments(targetVideoId)
            }
            libraryRepository.recordHistory(
                targetVideoId,
                LocalVideoMetadata(details.title, details.channel, details.thumbnail),
                progress = null
            )
        }.onFailure { err ->
            if (targetVideoId != activeVideoId) return@onFailure
            sponsorBlockInitialDetailsPending = false
            val message = err.message ?: "Video details could not be loaded."
            _uiState.update {
                it.copy(
                    detailsLoading = false,
                    detailsError = message
                )
            }
        }
    }

    private suspend fun loadWatchNextInternal(targetVideoId: String) {
        if (!Regex("^[\\w-]{6,20}$").matches(targetVideoId)) return
        val showRelated = playbackPreferences.showRelatedContent.value
        _uiState.update { cur ->
            if (cur.videoId != targetVideoId) return@update cur
            cur.copy(
                relatedLoading = showRelated && cur.relatedVideos.isEmpty(),
                relatedError = if (showRelated && cur.relatedVideos.isEmpty()) null else if (!showRelated) null else cur.relatedError,
                commentsLoading = cur.comments.isEmpty() && !cur.commentsDisabled,
                commentsError = if (cur.comments.isEmpty() && !cur.commentsDisabled) null else cur.commentsError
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
                if (targetVideoId != activeVideoId) return@onFailure
                val msg = err.message ?: "Related items could not be loaded."
                _uiState.update { cur ->
                    cur.copy(
                        relatedLoading = false,
                        relatedError = if (cur.showRelatedContent && cur.relatedVideos.isEmpty()) msg else null,
                        commentsLoading = false,
                        commentsError = if (cur.comments.isEmpty() && !cur.commentsDisabled) msg else null
                    )
                }
            }
    }

    private fun loadRelated(targetVideoId: String) {
        relatedJob?.cancel()
        if (!playbackPreferences.showRelatedContent.value) {
            _uiState.update { it.copy(relatedLoading = false, relatedError = null) }
            return
        }
        if (!Regex("^[\\w-]{6,20}$").matches(targetVideoId)) return
        _uiState.update { cur ->
            if (cur.videoId != targetVideoId) cur else cur.copy(relatedLoading = true, relatedError = null)
        }
        relatedJob = viewModelScope.launch {
            runCatching { youTubeRepository.fetchYouTubeRelated(targetVideoId) }
                .onSuccess { items ->
                    if (targetVideoId != activeVideoId) return@onSuccess
                    _uiState.update { it.copy(relatedVideos = items, relatedLoading = false) }
                }
                .onFailure { err ->
                    if (targetVideoId != activeVideoId) return@onFailure
                    _uiState.update {
                        it.copy(
                            relatedLoading = false,
                            relatedError = err.message ?: "Related videos could not be loaded."
                        )
                    }
                }
        }
    }

    private fun loadComments(targetVideoId: String) {
        commentsJob?.cancel()
        if (!Regex("^[\\w-]{6,20}$").matches(targetVideoId)) return
        _uiState.update { cur ->
            if (cur.videoId != targetVideoId) cur else cur.copy(commentsLoading = true, commentsError = null)
        }
        commentsJob = viewModelScope.launch {
            runCatching { youTubeRepository.fetchYouTubeComments(targetVideoId) }
                .onSuccess { resp ->
                    if (targetVideoId != activeVideoId) return@onSuccess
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
                    if (targetVideoId != activeVideoId) return@onFailure
                    _uiState.update {
                        it.copy(
                            commentsLoading = false,
                            commentsError = err.message ?: "Comments could not be loaded."
                        )
                    }
                }
        }
    }

    private fun loadSponsorSegments(targetVideoId: String) {
        sponsorBlockJob?.cancel()
        if (activeOfflineOnly || !playbackPreferences.sponsorBlockEnabled.value) return
        if (!Regex("^[\\w-]{6,20}$").matches(targetVideoId)) return
        if (_uiState.value.details?.livestream == true) return
        val categories = playbackPreferences.sponsorBlockCategories.value
        if (categories.isEmpty()) {
            _uiState.update { cur ->
                if (cur.videoId != targetVideoId) cur else cur.copy(
                    sponsorSegments = emptyList(),
                    activeSponsorSegment = null
                )
            }
            return
        }
        sponsorBlockJob = viewModelScope.launch {
            try {
                val segments = sponsorBlockApi.fetchSegments(targetVideoId, categories)
                if (targetVideoId != activeVideoId || !playbackPreferences.sponsorBlockEnabled.value) return@launch
                _uiState.update { cur ->
                    if (cur.videoId != targetVideoId) cur else cur.copy(
                        sponsorSegments = segments,
                        activeSponsorSegment = cur.activeSponsorSegment
                            ?.takeIf { active -> segments.any { it.uuid == active.uuid } && active.category in cur.sponsorBlockCategories }
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // SponsorBlock is optional; ignore transient lookup failures silently.
            }
        }
    }

    fun onPlaybackPositionForSponsorBlock(
        positionMs: Long,
        durationMs: Long,
        isScrubbing: Boolean,
        isPlaying: Boolean = true
    ): Long? {
        val cur = _uiState.value
        if (!cur.sponsorBlockEnabled ||
            cur.sponsorSegments.isEmpty() ||
            cur.details?.livestream == true ||
            cur.sponsorBlockBehavior == SponsorSkipBehavior.MARKERS_ONLY
        ) {
            if (cur.activeSponsorSegment != null) {
                _uiState.update { it.copy(activeSponsorSegment = null) }
            }
            return null
        }
        val active = SponsorBlockLogic.activeSegmentAt(
            segments = cur.sponsorSegments,
            positionMs = positionMs,
            enabledCategories = cur.sponsorBlockCategories,
            dismissedUuids = dismissedSponsorUuids
        )
        if (active == null) {
            if (cur.activeSponsorSegment != null) {
                _uiState.update { it.copy(activeSponsorSegment = null) }
            }
            return null
        }
        if (SponsorBlockLogic.shouldAutoSkip(active, cur.sponsorBlockBehavior, isScrubbing, skippedSponsorUuids, isPlaying = isPlaying)) {
            val cluster = SponsorBlockLogic.resolveSkipCluster(
                segments = cur.sponsorSegments,
                seed = active,
                enabledCategories = cur.sponsorBlockCategories,
                dismissedUuids = dismissedSponsorUuids,
                durationMs = durationMs
            )
            skippedSponsorUuids.addAll(cluster.uuids)
            val nextToken = ++sponsorUndoToken
            _uiState.update {
                it.copy(
                    activeSponsorSegment = null,
                    sponsorSkipUndo = SponsorSkipUndoState(
                        segment = active,
                        resumePositionMs = positionMs.coerceAtLeast(0L),
                        token = nextToken,
                        skippedUuids = cluster.uuids
                    )
                )
            }
            return cluster.endMs
        }
        if (cur.sponsorBlockBehavior == SponsorSkipBehavior.MANUAL && active.uuid !in skippedSponsorUuids) {
            if (cur.activeSponsorSegment?.uuid != active.uuid) {
                _uiState.update { it.copy(activeSponsorSegment = active) }
            }
        } else if (cur.activeSponsorSegment != null) {
            _uiState.update { it.copy(activeSponsorSegment = null) }
        }
        return null
    }

    fun skipActiveSponsorSegment(currentPosMs: Long, durationMs: Long): Long? {
        val cur = _uiState.value
        val active = cur.activeSponsorSegment ?: return null
        val cluster = SponsorBlockLogic.resolveSkipCluster(
            segments = cur.sponsorSegments,
            seed = active,
            enabledCategories = cur.sponsorBlockCategories,
            dismissedUuids = dismissedSponsorUuids,
            durationMs = durationMs
        )
        skippedSponsorUuids.addAll(cluster.uuids)
        val nextToken = ++sponsorUndoToken
        _uiState.update {
            it.copy(
                activeSponsorSegment = null,
                sponsorSkipUndo = SponsorSkipUndoState(
                    segment = active,
                    resumePositionMs = currentPosMs.coerceAtLeast(0L),
                    token = nextToken,
                    skippedUuids = cluster.uuids
                )
            )
        }
        return cluster.endMs
    }

    fun undoLastSponsorSkip(): Long? {
        val undo = _uiState.value.sponsorSkipUndo ?: return null
        dismissedSponsorUuids.addAll(undo.skippedUuids)
        skippedSponsorUuids.addAll(undo.skippedUuids)
        _uiState.update {
            it.copy(
                activeSponsorSegment = null,
                sponsorSkipUndo = null
            )
        }
        return undo.resumePositionMs
    }

    fun dismissSponsorSkipUndo() {
        if (_uiState.value.sponsorSkipUndo != null) {
            _uiState.update { it.copy(sponsorSkipUndo = null) }
        }
    }
}
