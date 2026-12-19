package com.hamp.vid.ui.explore

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.db.HistoryEntity
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.domain.LiveVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ExploreUiState(
    val query: String = "",
    val results: List<LiveVideo> = emptyList(),
    val resultsQuery: String = "",
    val searchLoading: Boolean = false,
    val searchRefreshing: Boolean = false,
    val searchError: String? = null,
    val searchRefreshError: String? = null,
    val trendingVideos: List<LiveVideo> = emptyList(),
    val trendingLoading: Boolean = true,
    val trendingRefreshing: Boolean = false,
    val trendingError: String? = null,
    val trendingRefreshError: String? = null
)

class ExploreViewModel(
    private val youTubeRepository: YouTubeRepository,
    libraryRepository: LibraryRepository
) : ViewModel() {

    val categories = listOf("Music", "Gaming", "Technology", "Science", "Travel", "Sports", "News", "Comedy")

    val history: StateFlow<List<HistoryEntity>> = libraryRepository.history
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _uiState = MutableStateFlow(ExploreUiState())
    val uiState: StateFlow<ExploreUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null
    private var trendingJob: Job? = null
    private var refreshNonce = 0

    init {
        loadExploreFeed(forceRefresh = false, asPullToRefresh = false)
    }

    fun updateQuery(newQuery: String) {
        _uiState.update { it.copy(query = newQuery) }
        val normalized = newQuery.trim()
        searchJob?.cancel()
        if (normalized.length < 2) {
            _uiState.update {
                it.copy(
                    results = emptyList(),
                    resultsQuery = "",
                    searchLoading = false,
                    searchRefreshing = false,
                    searchError = null,
                    searchRefreshError = null
                )
            }
            return
        }
        _uiState.update {
            it.copy(
                searchLoading = true,
                searchRefreshing = false,
                searchError = null,
                searchRefreshError = null,
                results = emptyList()
            )
        }
        searchJob = viewModelScope.launch {
            delay(450L)
            executeSearch(normalized, forceRefresh = false, asPullToRefresh = false)
        }
    }

    fun searchCategoryNow(category: String) {
        val normalized = category.trim()
        if (normalized.length < 2) return
        val current = _uiState.value
        if (current.resultsQuery.equals(normalized, ignoreCase = true) &&
            current.results.isNotEmpty() &&
            current.searchError == null &&
            !current.searchLoading
        ) {
            return
        }
        searchJob?.cancel()
        _uiState.update {
            it.copy(
                query = category,
                results = emptyList(),
                resultsQuery = "",
                searchLoading = true,
                searchRefreshing = false,
                searchError = null,
                searchRefreshError = null
            )
        }
        searchJob = viewModelScope.launch {
            executeSearch(normalized, forceRefresh = false, asPullToRefresh = false)
        }
    }

    fun submitSearchNow() {
        val normalized = _uiState.value.query.trim()
        if (normalized.length < 2) return
        searchJob?.cancel()
        _uiState.update { it.copy(searchLoading = true, searchRefreshing = false, searchError = null, searchRefreshError = null) }
        searchJob = viewModelScope.launch {
            executeSearch(normalized, forceRefresh = true, asPullToRefresh = false)
        }
    }

    fun refreshSearch() {
        val normalized = _uiState.value.query.trim()
        if (normalized.length < 2) return
        searchJob?.cancel()
        val keepExisting = _uiState.value.resultsQuery == normalized && _uiState.value.results.isNotEmpty()
        _uiState.update {
            it.copy(
                searchLoading = !keepExisting,
                searchRefreshing = keepExisting,
                searchError = if (keepExisting) it.searchError else null,
                searchRefreshError = null
            )
        }
        searchJob = viewModelScope.launch {
            executeSearch(normalized, forceRefresh = true, asPullToRefresh = keepExisting)
        }
    }

    fun retrySearch() {
        submitSearchNow()
    }

    fun refreshTrending() {
        refreshNonce += 1
        loadExploreFeed(
            forceRefresh = true,
            asPullToRefresh = _uiState.value.trendingVideos.isNotEmpty()
        )
    }

    fun retryTrending() {
        refreshNonce += 1
        loadExploreFeed(forceRefresh = true, asPullToRefresh = false)
    }

    fun clearTrendingRefreshError() {
        _uiState.update { it.copy(trendingRefreshError = null) }
    }

    fun clearSearchRefreshError() {
        _uiState.update { it.copy(searchRefreshError = null) }
    }

    private suspend fun executeSearch(normalized: String, forceRefresh: Boolean, asPullToRefresh: Boolean) {
        try {
            val res = youTubeRepository.searchYouTube(normalized, forceRefresh = forceRefresh)
            if (_uiState.value.query.trim() != normalized) return
            _uiState.update {
                it.copy(
                    results = res.items,
                    resultsQuery = normalized,
                    searchLoading = false,
                    searchRefreshing = false,
                    searchError = null,
                    searchRefreshError = null
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (err: Throwable) {
            if (_uiState.value.query.trim() != normalized) return
            val msg = err.message ?: "Could not search YouTube."
            _uiState.update { current ->
                val keepItems = asPullToRefresh && current.resultsQuery == normalized && current.results.isNotEmpty()
                current.copy(
                    searchLoading = false,
                    searchRefreshing = false,
                    searchError = if (keepItems) null else msg,
                    searchRefreshError = if (keepItems) msg else null
                )
            }
        }
    }

    private fun loadExploreFeed(forceRefresh: Boolean, asPullToRefresh: Boolean) {
        trendingJob?.cancel()
        val seed = refreshNonce
        _uiState.update {
            it.copy(
                trendingLoading = !asPullToRefresh,
                trendingRefreshing = asPullToRefresh,
                trendingError = if (asPullToRefresh) it.trendingError else null,
                trendingRefreshError = null
            )
        }
        trendingJob = viewModelScope.launch {
            try {
                val res = youTubeRepository.fetchExploreFeed(forceRefresh = forceRefresh, refreshSeed = seed)
                _uiState.update {
                    it.copy(
                        trendingVideos = res.items,
                        trendingLoading = false,
                        trendingRefreshing = false,
                        trendingError = null,
                        trendingRefreshError = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (err: Throwable) {
                val msg = err.message ?: "Could not load recommendations."
                _uiState.update { current ->
                    val keepItems = asPullToRefresh && current.trendingVideos.isNotEmpty()
                    current.copy(
                        trendingLoading = false,
                        trendingRefreshing = false,
                        trendingError = if (keepItems) null else msg,
                        trendingRefreshError = if (keepItems) msg else null
                    )
                }
            }
        }
    }
}
