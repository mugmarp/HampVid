package com.hamp.vid.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hamp.vid.data.InMemoryPlaybackPreferences
import com.hamp.vid.data.PlaybackPreferences
import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.db.HistoryEntity
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.AppErrorMapper
import com.hamp.vid.domain.ErrorContext
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.domain.UserFacingError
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
    val suggestions: List<String> = emptyList(),
    val showSearchSuggestions: Boolean = true,
    val results: List<LiveVideo> = emptyList(),
    val resultsQuery: String = "",
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val error: String? = null,
    val errorDetail: UserFacingError? = null,
    val refreshError: String? = null,
    val refreshErrorDetail: UserFacingError? = null
)

class SearchViewModel(
    private val youTubeRepository: YouTubeRepository,
    libraryRepository: LibraryRepository,
    private val playbackPreferences: PlaybackPreferences = InMemoryPlaybackPreferences()
) : ViewModel() {

    val quickTopics = listOf("Music", "Gaming", "Technology", "Science", "Travel", "Sports", "Documentary", "News")

    val history: StateFlow<List<HistoryEntity>> = libraryRepository.history
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _uiState = MutableStateFlow(
        SearchUiState(showSearchSuggestions = playbackPreferences.showSearchSuggestions.value)
    )
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null
    private var suggestionsJob: Job? = null

    init {
        viewModelScope.launch {
            playbackPreferences.showSearchSuggestions.collect { enabled ->
                _uiState.update { cur ->
                    cur.copy(
                        showSearchSuggestions = enabled,
                        suggestions = if (enabled) cur.suggestions else emptyList()
                    )
                }
                if (!enabled) {
                    suggestionsJob?.cancel()
                }
            }
        }
    }

    fun updateQuery(newQuery: String) {
        _uiState.update { it.copy(query = newQuery) }
        val normalized = newQuery.trim()
        searchJob?.cancel()
        suggestionsJob?.cancel()
        if (normalized.length < 2) {
            _uiState.update {
                it.copy(
                    suggestions = emptyList(),
                    results = emptyList(),
                    resultsQuery = "",
                    isLoading = false,
                    isRefreshing = false,
                    error = null,
                    errorDetail = null,
                    refreshError = null,
                    refreshErrorDetail = null
                )
            }
            return
        }
        if (playbackPreferences.showSearchSuggestions.value) {
            suggestionsJob = viewModelScope.launch {
                delay(180L)
                val items = try {
                    youTubeRepository.fetchSearchSuggestions(normalized)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
                if (_uiState.value.query.trim() == normalized && playbackPreferences.showSearchSuggestions.value) {
                    _uiState.update { it.copy(suggestions = items) }
                }
            }
        }
        _uiState.update {
            it.copy(
                isLoading = true,
                isRefreshing = false,
                error = null,
                errorDetail = null,
                refreshError = null,
                refreshErrorDetail = null,
                results = emptyList()
            )
        }
        searchJob = viewModelScope.launch {
            delay(450L)
            executeSearch(normalized, forceRefresh = false, asPullToRefresh = false, recordInHistory = false)
        }
    }

    fun selectSuggestion(suggestion: String) {
        val normalized = suggestion.trim()
        if (normalized.length < 2) return
        searchJob?.cancel()
        suggestionsJob?.cancel()
        _uiState.update {
            it.copy(
                query = normalized,
                suggestions = emptyList(),
                results = emptyList(),
                resultsQuery = "",
                isLoading = true,
                isRefreshing = false,
                error = null,
                errorDetail = null,
                refreshError = null,
                refreshErrorDetail = null
            )
        }
        searchJob = viewModelScope.launch {
            executeSearch(normalized, forceRefresh = true, asPullToRefresh = false)
        }
    }

    fun fillQueryWithSuggestion(suggestion: String) {
        updateQuery(suggestion)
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
        suggestionsJob?.cancel()
        _uiState.update {
            it.copy(
                query = topic,
                suggestions = emptyList(),
                results = emptyList(),
                resultsQuery = "",
                isLoading = true,
                isRefreshing = false,
                error = null,
                errorDetail = null,
                refreshError = null,
                refreshErrorDetail = null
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
        suggestionsJob?.cancel()
        _uiState.update {
            it.copy(
                suggestions = emptyList(),
                isLoading = true,
                isRefreshing = false,
                error = null,
                errorDetail = null,
                refreshError = null,
                refreshErrorDetail = null
            )
        }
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
                errorDetail = if (keepExisting) it.errorDetail else null,
                refreshError = null,
                refreshErrorDetail = null
            )
        }
        searchJob = viewModelScope.launch {
            executeSearch(normalized, forceRefresh = true, asPullToRefresh = keepExisting)
        }
    }

    fun retrySearch() = submitSearchNow()

    fun clearRefreshError() {
        _uiState.update { it.copy(refreshError = null, refreshErrorDetail = null) }
    }

    private suspend fun executeSearch(
        normalized: String,
        forceRefresh: Boolean,
        asPullToRefresh: Boolean,
        recordInHistory: Boolean = true
    ) {
        try {
            val res = youTubeRepository.searchYouTube(normalized, forceRefresh = forceRefresh)
            if (_uiState.value.query.trim() != normalized) return
            if (recordInHistory) {
                playbackPreferences.recordSearchQuery(normalized)
            }
            _uiState.update {
                it.copy(
                    results = res.items,
                    resultsQuery = normalized,
                    isLoading = false,
                    isRefreshing = false,
                    error = null,
                    errorDetail = null,
                    refreshError = null,
                    refreshErrorDetail = null
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (err: Exception) {
            if (_uiState.value.query.trim() != normalized) return
            val mapped = AppErrorMapper.from(err, context = ErrorContext.SEARCH)
            val msg = mapped.message
            _uiState.update { current ->
                val keepItems = asPullToRefresh && current.resultsQuery == normalized && current.results.isNotEmpty()
                current.copy(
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
