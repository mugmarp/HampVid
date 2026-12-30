package com.hamp.vid.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hamp.vid.data.SubscriptionBadgeTracker
import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.db.HistoryEntity
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.download.DownloadRepository
import com.hamp.vid.data.AppErrorMapper
import com.hamp.vid.data.FeedMode
import com.hamp.vid.data.InMemoryPlaybackPreferences
import com.hamp.vid.data.PlaybackPreferences
import com.hamp.vid.domain.ErrorContext
import com.hamp.vid.domain.FeedPersonalizationProfile
import com.hamp.vid.domain.FeedPersonalizer
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.domain.UserFacingError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeUiState(
    val selectedCategory: String = "All",
    val videos: List<LiveVideo> = emptyList(),
    val shorts: List<LiveVideo> = emptyList(),
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val error: String? = null,
    val errorDetail: UserFacingError? = null,
    val refreshError: String? = null,
    val refreshErrorDetail: UserFacingError? = null,
    val isDiscoveryMix: Boolean = false,
    val feedMode: FeedMode = FeedMode.BALANCED,
    val isPersonalized: Boolean = false
)

class HomeViewModel(
    private val youTubeRepository: YouTubeRepository,
    private val libraryRepository: LibraryRepository,
    private val subscriptionBadgeTracker: SubscriptionBadgeTracker? = null,
    private val shortsMetadataStore: com.hamp.vid.data.ShortsMetadataStore? = null,
    private val playbackPreferences: PlaybackPreferences = InMemoryPlaybackPreferences(),
    private val downloadRepository: DownloadRepository? = null
) : ViewModel() {

    val categories = listOf("All", "Subscriptions", "Shorts", "Music", "Gaming", "Technology", "Science", "Sports", "News")

    val history: StateFlow<List<HistoryEntity>> = libraryRepository.history
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val downloadedVideoIds: StateFlow<Set<String>> = (downloadRepository?.downloads
        ?.map { items ->
            items.filter { it.status == "completed" }.mapTo(HashSet()) { it.videoId }
        } ?: flowOf(emptySet<String>()))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val feedMode: StateFlow<FeedMode> = playbackPreferences.feedMode

    private val _uiState = MutableStateFlow(HomeUiState(feedMode = playbackPreferences.feedMode.value))
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private var fetchJob: Job? = null
    private var refreshNonce = kotlin.random.Random.nextInt(1, 10_000)

    init {
        loadCategory("All", forceRefresh = false, asPullToRefresh = false)
        viewModelScope.launch {
            combine(playbackPreferences.feedMode, playbackPreferences.feedResetEpochMs) { mode, epoch ->
                mode to epoch
            }
                .drop(1)
                .collect { (mode, _) ->
                    _uiState.update { it.copy(feedMode = mode) }
                    val currentCategory = _uiState.value.selectedCategory
                    if (currentCategory == "All" || currentCategory == "Shorts") {
                        refreshNonce += 1
                        loadCategory(currentCategory, forceRefresh = true, asPullToRefresh = false)
                    }
                }
        }
    }

    fun selectCategory(category: String) {
        if (_uiState.value.selectedCategory == category && _uiState.value.error == null) return
        loadCategory(category, forceRefresh = false, asPullToRefresh = false)
    }

    fun refresh() {
        refreshNonce += 1
        loadCategory(
            category = _uiState.value.selectedCategory,
            forceRefresh = true,
            asPullToRefresh = _uiState.value.videos.isNotEmpty()
        )
    }

    fun retry() {
        refreshNonce += 1
        loadCategory(_uiState.value.selectedCategory, forceRefresh = true, asPullToRefresh = false)
    }

    fun clearRefreshError() {
        _uiState.update { it.copy(refreshError = null, refreshErrorDetail = null) }
    }

    fun setFeedMode(mode: FeedMode) {
        if (playbackPreferences.feedMode.value == mode) return
        playbackPreferences.setFeedMode(mode)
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

    private fun loadCategory(
        category: String,
        forceRefresh: Boolean,
        asPullToRefresh: Boolean
    ) {
        fetchJob?.cancel()
        val seed = refreshNonce
        val activeFeedMode = playbackPreferences.feedMode.value
        _uiState.update {
            it.copy(
                selectedCategory = category,
                feedMode = activeFeedMode,
                isLoading = !asPullToRefresh,
                isRefreshing = asPullToRefresh,
                error = if (asPullToRefresh) it.error else null,
                errorDetail = if (asPullToRefresh) it.errorDetail else null,
                refreshError = null,
                refreshErrorDetail = null
            )
        }
        fetchJob = viewModelScope.launch {
            try {
                val profile = if (category == "All" || category == "Shorts") {
                    buildCurrentProfile()
                } else {
                    null
                }
                val personalizedActive = profile != null && profile.hasSignals && activeFeedMode != FeedMode.EXPLORE
                val result = when (category) {
                    "All" -> youTubeRepository.fetchLiveFeed(
                        forceRefresh = forceRefresh,
                        refreshSeed = seed,
                        feedMode = activeFeedMode,
                        personalizationProfile = profile
                    )
                    "Subscriptions" -> {
                        val subs = runCatching { libraryRepository.subscriptions.first() }.getOrDefault(emptyList())
                        if (subs.isEmpty()) {
                            com.hamp.vid.domain.DiscoveryResult(
                                items = emptyList(),
                                provider = "subscriptions",
                                isDiscoveryMix = false,
                                shorts = emptyList()
                            )
                        } else {
                            youTubeRepository.fetchSubscriptionsFeed(subscriptions = subs)
                        }
                    }
                    "Shorts" -> {
                        val shortsItems = youTubeRepository.fetchShortsFeed(
                            forceRefresh = forceRefresh,
                            feedMode = activeFeedMode,
                            personalizationProfile = profile,
                            refreshSeed = seed
                        )
                        val ordered = if (asPullToRefresh && !personalizedActive && shortsItems.size > 1) {
                            shortsItems.shuffled(kotlin.random.Random(seed * 37L + System.currentTimeMillis() / 1_000L))
                        } else {
                            shortsItems
                        }
                        com.hamp.vid.domain.DiscoveryResult(
                            items = emptyList(),
                            provider = "innertube-direct",
                            isDiscoveryMix = !personalizedActive,
                            shorts = ordered
                        )
                    }
                    else -> {
                        val res = youTubeRepository.searchYouTube(query = category, forceRefresh = forceRefresh)
                        val cleaned = res.items.filterNot { it.isShort }.ifEmpty { res.items }
                        val ordered = if (asPullToRefresh && cleaned.size > 1) {
                            cleaned.shuffled(kotlin.random.Random(seed * 37L + System.currentTimeMillis() / 1_000L))
                        } else {
                            cleaned
                        }
                        res.copy(items = ordered, shorts = res.items.filter { it.isShort })
                    }
                }
                if (result.shorts.isNotEmpty()) {
                    shortsMetadataStore?.markShorts(result.shorts.map { it.id })
                }
                val isResultPersonalized = personalizedActive && !result.isDiscoveryMix
                _uiState.update {
                    it.copy(
                        videos = result.items,
                        shorts = result.shorts,
                        isLoading = false,
                        isRefreshing = false,
                        error = null,
                        errorDetail = null,
                        refreshError = null,
                        refreshErrorDetail = null,
                        isDiscoveryMix = result.isDiscoveryMix,
                        feedMode = activeFeedMode,
                        isPersonalized = isResultPersonalized
                    )
                }
                val tracker = subscriptionBadgeTracker
                if (tracker != null && result.items.isNotEmpty()) {
                    val subscribedIds = runCatching {
                        libraryRepository.subscriptions.first().mapTo(HashSet()) { it.channelId }
                    }.getOrDefault(emptySet())
                    if (subscribedIds.isNotEmpty()) {
                        val observedChannels = HashSet<String>()
                        result.items.forEach { video ->
                            val cid = video.channelId.trim()
                            if (cid.isNotEmpty() && cid in subscribedIds && observedChannels.add(cid)) {
                                tracker.recordObservedVideo(cid, video.id, video.title)
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (err: Exception) {
                val mapped = AppErrorMapper.from(err, context = ErrorContext.HOME_FEED)
                val msg = mapped.message
                _uiState.update { current ->
                    val keepItems = asPullToRefresh && (current.videos.isNotEmpty() || current.shorts.isNotEmpty())
                    current.copy(
                        videos = if (keepItems) current.videos else emptyList(),
                        shorts = if (keepItems) current.shorts else emptyList(),
                        isLoading = false,
                        isRefreshing = false,
                        error = if (keepItems) null else msg,
                        errorDetail = if (keepItems) null else mapped,
                        refreshError = if (keepItems) msg else null,
                        refreshErrorDetail = if (keepItems) mapped else null
                    )
                }
            }
        }
    }
}

