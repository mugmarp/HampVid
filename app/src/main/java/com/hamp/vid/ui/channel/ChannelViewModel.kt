package com.hamp.vid.ui.channel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hamp.vid.data.AppErrorMapper
import com.hamp.vid.data.ShortsMetadataStore
import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.account.YouTubeSyncRepository
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.download.DownloadRepository
import com.hamp.vid.domain.ChannelProfile
import com.hamp.vid.domain.ChannelTab
import com.hamp.vid.domain.ErrorContext
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.domain.UserFacingError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChannelUiState(
    val profile: ChannelProfile,
    val selectedTab: ChannelTab = ChannelTab.VIDEOS,
    val videos: List<LiveVideo> = emptyList(),
    val shorts: List<LiveVideo> = emptyList(),
    val isLoading: Boolean = true,
    val isShortsLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val videosLoaded: Boolean = false,
    val shortsLoaded: Boolean = false,
    val error: String? = null,
    val errorDetail: UserFacingError? = null,
    val shortsError: String? = null,
    val actionError: String? = null
)

class ChannelViewModel(
    private val initialChannelId: String,
    private val initialChannelName: String,
    private val initialChannelAvatar: String,
    private val youTubeRepository: YouTubeRepository,
    private val libraryRepository: LibraryRepository,
    private val downloadRepository: DownloadRepository? = null,
    private val shortsMetadataStore: ShortsMetadataStore? = null,
    private val youTubeSyncRepository: YouTubeSyncRepository? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        ChannelUiState(
            profile = ChannelProfile(
                channelId = initialChannelId,
                title = initialChannelName.ifBlank { "Channel" },
                avatarUrl = initialChannelAvatar
            )
        )
    )
    val uiState: StateFlow<ChannelUiState> = _uiState.asStateFlow()

    val isSubscribed: StateFlow<Boolean> = combine(
        libraryRepository.subscriptions,
        _uiState.map { it.profile }
    ) { subs, profile ->
        val cid = profile.channelId.trim()
        val name = profile.title.trim()
        subs.any { sub ->
            (cid.isNotEmpty() && sub.channelId.equals(cid, ignoreCase = true)) ||
                (name.isNotEmpty() && name != "Channel" && sub.name.equals(name, ignoreCase = true))
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val downloadedVideoIds: StateFlow<Set<String>> = (downloadRepository?.downloads
        ?.map { items ->
            items.filter { it.status == "completed" }.mapTo(HashSet()) { it.videoId }
        } ?: flowOf(emptySet<String>()))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    private var loadJob: Job? = null

    init {
        loadTab(ChannelTab.VIDEOS, forceRefresh = false, asPullToRefresh = false)
    }

    fun selectTab(tab: ChannelTab) {
        if (_uiState.value.selectedTab == tab) return
        _uiState.update { it.copy(selectedTab = tab) }
        val current = _uiState.value
        val needsLoad = when (tab) {
            ChannelTab.VIDEOS -> !current.videosLoaded && current.videos.isEmpty()
            ChannelTab.SHORTS -> !current.shortsLoaded
        }
        if (needsLoad) {
            loadTab(tab, forceRefresh = false, asPullToRefresh = false)
        }
    }

    fun refresh() {
        loadTab(_uiState.value.selectedTab, forceRefresh = true, asPullToRefresh = true)
    }

    fun retry() {
        loadTab(_uiState.value.selectedTab, forceRefresh = true, asPullToRefresh = false)
    }

    fun clearActionError() {
        _uiState.update { it.copy(actionError = null) }
    }

    fun toggleSubscribe(): Boolean {
        val currentlySubscribed = isSubscribed.value
        val profile = _uiState.value.profile
        val effectiveId = profile.channelId.trim().ifBlank { initialChannelId.trim() }
            .ifBlank { profile.title.trim() }
        if (effectiveId.isEmpty()) return currentlySubscribed
        val effectiveName = profile.title.trim().ifBlank { initialChannelName.trim() }.ifBlank { effectiveId }
        val effectiveAvatar = profile.avatarUrl.ifBlank { initialChannelAvatar }
        viewModelScope.launch {
            val syncRepo = youTubeSyncRepository
            if (syncRepo != null) {
                syncRepo.toggleSubscriptionWithSync(
                    channelId = effectiveId,
                    name = effectiveName,
                    thumbnail = effectiveAvatar,
                    currentlySubscribed = currentlySubscribed
                ).onFailure { err ->
                    if (err is CancellationException) throw err
                    val mapped = AppErrorMapper.from(err, context = ErrorContext.SUBSCRIPTION)
                    _uiState.update { it.copy(actionError = mapped.message) }
                }
            } else {
                runCatching {
                    libraryRepository.toggleSubscription(
                        channelId = effectiveId,
                        name = effectiveName,
                        thumbnail = effectiveAvatar,
                        currentlySubscribed = currentlySubscribed
                    )
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    _uiState.update {
                        it.copy(actionError = "Could not update subscription right now.")
                    }
                }
            }
        }
        return !currentlySubscribed
    }

    private fun loadTab(
        tab: ChannelTab,
        forceRefresh: Boolean,
        asPullToRefresh: Boolean
    ) {
        loadJob?.cancel()
        _uiState.update { current ->
            when (tab) {
                ChannelTab.VIDEOS -> current.copy(
                    isLoading = !asPullToRefresh && !current.videosLoaded,
                    isRefreshing = asPullToRefresh,
                    error = if (asPullToRefresh) current.error else null,
                    errorDetail = if (asPullToRefresh) current.errorDetail else null
                )
                ChannelTab.SHORTS -> current.copy(
                    isShortsLoading = !asPullToRefresh,
                    isRefreshing = asPullToRefresh,
                    shortsError = if (asPullToRefresh) current.shortsError else null
                )
            }
        }
        loadJob = viewModelScope.launch {
            try {
                val activeProfile = _uiState.value.profile
                val result = youTubeRepository.fetchChannelFeed(
                    channelId = activeProfile.channelId.ifBlank { initialChannelId },
                    channelNameHint = activeProfile.title.takeUnless { it == "Channel" }.orEmpty()
                        .ifBlank { initialChannelName },
                    channelAvatarHint = activeProfile.avatarUrl.ifBlank { initialChannelAvatar },
                    tab = tab,
                    forceRefresh = forceRefresh
                )
                if (result.shorts.isNotEmpty()) {
                    shortsMetadataStore?.markShorts(result.shorts.map { it.id })
                }
                _uiState.update { current ->
                    val mergedProfile = ChannelProfile(
                        channelId = result.profile.channelId.ifBlank { current.profile.channelId },
                        title = result.profile.title.takeIf { it.isNotBlank() && it != "Channel" }
                            ?: current.profile.title,
                        avatarUrl = result.profile.avatarUrl.ifBlank { current.profile.avatarUrl },
                        bannerUrl = result.profile.bannerUrl.ifBlank { current.profile.bannerUrl },
                        subscriberText = result.profile.subscriberText.ifBlank { current.profile.subscriberText },
                        description = result.profile.description.ifBlank { current.profile.description }
                    )
                    when (tab) {
                        ChannelTab.VIDEOS -> current.copy(
                            profile = mergedProfile,
                            videos = result.videos,
                            shorts = if (current.shortsLoaded) current.shorts else result.shorts.ifEmpty { current.shorts },
                            isLoading = false,
                            isRefreshing = false,
                            videosLoaded = true,
                            error = null,
                            errorDetail = null
                        )
                        ChannelTab.SHORTS -> current.copy(
                            profile = mergedProfile,
                            shorts = result.shorts,
                            isShortsLoading = false,
                            isRefreshing = false,
                            shortsLoaded = true,
                            shortsError = null
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (err: Exception) {
                val mapped = AppErrorMapper.from(err, context = ErrorContext.HOME_FEED)
                _uiState.update { current ->
                    when (tab) {
                        ChannelTab.VIDEOS -> current.copy(
                            isLoading = false,
                            isRefreshing = false,
                            error = if (current.videos.isNotEmpty() && asPullToRefresh) null else mapped.message,
                            errorDetail = if (current.videos.isNotEmpty() && asPullToRefresh) null else mapped
                        )
                        ChannelTab.SHORTS -> current.copy(
                            isShortsLoading = false,
                            isRefreshing = false,
                            shortsError = mapped.message
                        )
                    }
                }
            }
        }
    }
}
