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

    init {
        loadCategory("All", forceRefresh = false)
    }

    fun selectCategory(category: String) {
        if (_uiState.value.selectedCategory == category && _uiState.value.error == null) return
        loadCategory(category, forceRefresh = false)
    }

    fun retry() {
        loadCategory(_uiState.value.selectedCategory, forceRefresh = true)
    }

    private fun loadCategory(category: String, forceRefresh: Boolean) {
        fetchJob?.cancel()
        _uiState.update {
            it.copy(
                selectedCategory = category,
                isLoading = true,
                error = null
            )
        }
        fetchJob = viewModelScope.launch {
            runCatching {
                if (category == "All") {
                    youTubeRepository.fetchLiveFeed(region = "US", forceRefresh = forceRefresh)
                } else {
                    youTubeRepository.searchYouTube(query = category, region = "US", forceRefresh = forceRefresh)
                }
            }.onSuccess { result ->
                _uiState.update {
                    it.copy(
                        videos = result.items,
                        isLoading = false,
                        error = null,
                        isDiscoveryMix = result.isDiscoveryMix
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        videos = emptyList(),
                        isLoading = false,
                        error = err.message ?: "Could not load videos."
                    )
                }
            }
        }
    }
}
