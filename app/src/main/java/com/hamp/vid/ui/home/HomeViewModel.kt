package com.hamp.vid.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.db.HistoryEntity
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.domain.LiveVideo
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeUiState(
    val selectedCategory: String = "All",
    val videos: List<LiveVideo> = emptyList(),
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val error: String? = null,
    val isDiscoveryMix: Boolean = false
)

class HomeViewModel(
    private val youTubeRepository: YouTubeRepository,
    libraryRepository: LibraryRepository
) : ViewModel() {

    val categories = listOf("All", "Music", "Gaming", "Technology", "Science", "Sports", "News")

    val history: StateFlow<List<HistoryEntity>> = libraryRepository.history
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private var fetchJob: Job? = null
    private var refreshNonce = 0

    init {
        loadCategory("All", forceRefresh = false, asPullToRefresh = false)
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

    private fun loadCategory(
        category: String,
        forceRefresh: Boolean,
        asPullToRefresh: Boolean
    ) {
        fetchJob?.cancel()
        val seed = refreshNonce
        _uiState.update {
            it.copy(
                selectedCategory = category,
                isLoading = !asPullToRefresh,
                isRefreshing = asPullToRefresh,
                error = if (asPullToRefresh) it.error else null
            )
        }
        fetchJob = viewModelScope.launch {
            runCatching {
                if (category == "All") {
                    youTubeRepository.fetchLiveFeed(forceRefresh = forceRefresh, refreshSeed = seed)
                } else {
                    val res = youTubeRepository.searchYouTube(query = category, forceRefresh = forceRefresh)
                    val cleaned = res.items.filterNot { it.isShort }.ifEmpty { res.items }
                    val ordered = if (asPullToRefresh && cleaned.size > 1) {
                        cleaned.shuffled(kotlin.random.Random(seed * 37L + System.currentTimeMillis() / 1_000L))
                    } else {
                        cleaned
                    }
                    res.copy(items = ordered)
                }
            }.onSuccess { result ->
                _uiState.update {
                    it.copy(
                        videos = result.items,
                        isLoading = false,
                        isRefreshing = false,
                        error = null,
                        isDiscoveryMix = result.isDiscoveryMix
                    )
                }
            }.onFailure { err ->
                _uiState.update { current ->
                    current.copy(
                        videos = if (asPullToRefresh) current.videos else emptyList(),
                        isLoading = false,
                        isRefreshing = false,
                        error = if (asPullToRefresh && current.videos.isNotEmpty()) {
                            null
                        } else {
                            err.message ?: "Could not load videos."
                        }
                    )
                }
            }
        }
    }
}
