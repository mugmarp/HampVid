package com.hamp.vid.ui.search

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

data class SearchUiState(
    val query: String = "",
    val results: List<LiveVideo> = emptyList(),
    val resultsQuery: String = "",
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val error: String? = null,
    val refreshError: String? = null
)

class SearchViewModel(
    private val youTubeRepository: YouTubeRepository,
    libraryRepository: LibraryRepository
) : ViewModel() {

    val quickTopics = listOf("Music", "Gaming", "Technology", "Science", "Travel", "Sports", "Documentary", "News")

    val history: StateFlow<List<HistoryEntity>> = libraryRepository.history
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null

    fun updateQuery(newQuery: String) {
        _uiState.update { it.copy(query = newQuery) }
        val normalized = newQuery.trim()
        searchJob?.cancel()
        if (normalized.length < 2) {
            _uiState.update {
                it.copy(
                    results = emptyList(),
                    resultsQuery = "",
                    isLoading = false,
                    isRefreshing = false,
                    error = null,
                    refreshError = null
                )
            }
            return
        }
        _uiState.update {
            it.copy(
                isLoading = true,
                isRefreshing = false,
                error = null,
                refreshError = null,
                results = emptyList()
            )
        }
        searchJob = viewModelScope.launch {
            delay(450L)
            executeSearch(normalized, forceRefresh = false, asPullToRefresh = false)
        }
    }

    fun searchTopicNow(topic: String) {
        val normalized = topic.trim()
        if (normalized.length < 2) return
        val current = _uiState.value
        if (current.resultsQuery.equals(normalized, ignoreCase = true) &&
            current.results.isNotEmpty() &&
            current.error == null &&
            !current.isLoading
        ) {
            return
        }
        searchJob?.cancel()
        _uiState.update {
            it.copy(
                query = topic,
                results = emptyList(),
                resultsQuery = "",
                isLoading = true,
                isRefreshing = false,
                error = null,
                refreshError = null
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
        _uiState.update { it.copy(isLoading = true, isRefreshing = false, error = null, refreshError = null) }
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
                isLoading = !keepExisting,
                isRefreshing = keepExisting,
                error = if (keepExisting) it.error else null,
                refreshError = null
            )
        }
        searchJob = viewModelScope.launch {
            executeSearch(normalized, forceRefresh = true, asPullToRefresh = keepExisting)
        }
    }

    fun retrySearch() = submitSearchNow()

    fun clearRefreshError() {
        _uiState.update { it.copy(refreshError = null) }
    }

    private suspend fun executeSearch(normalized: String, forceRefresh: Boolean, asPullToRefresh: Boolean) {
        try {
            val res = youTubeRepository.searchYouTube(normalized, forceRefresh = forceRefresh)
            if (_uiState.value.query.trim() != normalized) return
            _uiState.update {
                it.copy(
                    results = res.items,
                    resultsQuery = normalized,
                    isLoading = false,
                    isRefreshing = false,
                    error = null,
                    refreshError = null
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
                    isLoading = false,
                    isRefreshing = false,
                    error = if (keepItems) null else msg,
                    refreshError = if (keepItems) msg else null
                )
            }
        }
    }
}
