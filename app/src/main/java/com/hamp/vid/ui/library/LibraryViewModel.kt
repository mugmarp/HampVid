package com.hamp.vid.ui.library

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hamp.vid.data.db.HistoryEntity
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.data.db.PlaylistModel
import com.hamp.vid.data.download.DownloadRepository
import com.hamp.vid.data.download.OfflineDownloadItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class LibraryTab(val key: String, val label: String) {
    HISTORY("history", "History"),
    SAVED("saved", "Saved"),
    LIKED("liked", "Liked"),
    PLAYLISTS("playlists", "Playlists"),
    OFFLINE("offline", "Offline");

    companion object {
        fun fromKey(key: String?): LibraryTab = entries.firstOrNull { it.key == key } ?: SAVED
    }
}

data class LibraryUiState(
    val activeTab: LibraryTab = LibraryTab.SAVED,
    val selectedPlaylistId: String? = null,
    val createDialogOpen: Boolean = false,
    val playlistNameInput: String = "",
    val snackbarMessage: String? = null
)

class LibraryViewModel(
    private val libraryRepository: LibraryRepository,
    private val downloadRepository: DownloadRepository,
    initialTab: String?
) : ViewModel() {

    private val _uiState = MutableStateFlow(LibraryUiState(activeTab = LibraryTab.fromKey(initialTab)))
    val uiState: StateFlow<LibraryUiState> = _uiState.asStateFlow()

    val history: StateFlow<List<HistoryEntity>> = libraryRepository.history
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val likedVideoIds: StateFlow<List<String>> = libraryRepository.likedVideoIds
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val savedVideoIds: StateFlow<List<String>> = libraryRepository.savedVideoIds
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val playlists: StateFlow<List<PlaylistModel>> = libraryRepository.playlists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val videoCatalog: StateFlow<Map<String, LocalVideoMetadata>> = libraryRepository.videoCatalog
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val downloads: StateFlow<List<OfflineDownloadItem>> = downloadRepository.downloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val storageUsedMB: StateFlow<Double?> = downloadRepository.storageUsedMB
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val selectedPlaylist: StateFlow<PlaylistModel?> = combine(playlists, _uiState) { list, state ->
        list.firstOrNull { it.id == state.selectedPlaylistId }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun selectTab(tab: LibraryTab) {
        _uiState.update { it.copy(activeTab = tab, selectedPlaylistId = null) }
        if (tab == LibraryTab.OFFLINE) {
            viewModelScope.launch { downloadRepository.refresh() }
        }
    }

    fun applyInitialTab(tabKey: String?) {
        if (tabKey != null) {
            selectTab(LibraryTab.fromKey(tabKey))
        }
    }

    fun selectPlaylist(playlistId: String?) {
        _uiState.update { it.copy(selectedPlaylistId = playlistId) }
    }

    fun openCreatePlaylist() {
        _uiState.update {
            it.copy(
                activeTab = LibraryTab.PLAYLISTS,
                selectedPlaylistId = null,
                createDialogOpen = true,
                playlistNameInput = ""
            )
        }
    }

    fun closeCreatePlaylist() {
        _uiState.update { it.copy(createDialogOpen = false, playlistNameInput = "") }
    }

    fun updatePlaylistNameInput(name: String) {
        _uiState.update { it.copy(playlistNameInput = name) }
    }

    fun submitCreatePlaylist() {
        val name = _uiState.value.playlistNameInput.trim()
        if (name.isEmpty()) return
        viewModelScope.launch {
            val newId = libraryRepository.createPlaylist(name)
            if (newId != null) {
                _uiState.update {
                    it.copy(
                        createDialogOpen = false,
                        playlistNameInput = "",
                        selectedPlaylistId = newId
                    )
                }
            } else {
                _uiState.update {
                    it.copy(snackbarMessage = "Your playlist could not be saved on this device.")
                }
            }
        }
    }

    fun deletePlaylist(playlistId: String) {
        viewModelScope.launch {
            libraryRepository.deletePlaylist(playlistId)
            _uiState.update { it.copy(selectedPlaylistId = null) }
        }
    }

    fun removeVideoFromPlaylist(playlistId: String, videoId: String) {
        viewModelScope.launch {
            libraryRepository.removeVideoFromPlaylist(playlistId, videoId)
        }
    }

    fun removeLike(videoId: String) {
        viewModelScope.launch {
            libraryRepository.toggleLike(videoId, null, currentlyLiked = true)
        }
    }

    fun removeSave(videoId: String) {
        viewModelScope.launch {
            libraryRepository.toggleSave(videoId, null, currentlySaved = true)
        }
    }

    fun pauseDownload(item: OfflineDownloadItem) {
        viewModelScope.launch {
            runCatching { downloadRepository.pauseDownload(item.id) }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = err.message ?: "Could not pause download.") }
                }
        }
    }

    fun resumeOrRetryDownload(item: OfflineDownloadItem) {
        viewModelScope.launch {
            runCatching { downloadRepository.resumeOrRetryDownload(item) }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = err.message ?: "Open the video and retry downloading.") }
                }
        }
    }

    fun removeDownload(item: OfflineDownloadItem) {
        viewModelScope.launch {
            runCatching { downloadRepository.removeDownload(item.fileName) }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = err.message ?: "Could not delete download.") }
                }
        }
    }

    fun clearAllDownloads() {
        viewModelScope.launch {
            downloadRepository.clearAllDownloads()
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = err.message ?: "Some offline media could not be removed.") }
                }
        }
    }

    fun exportDownload(context: Context, item: OfflineDownloadItem) {
        downloadRepository.exportCompletedDownload(context, item)
            .onFailure { err ->
                _uiState.update { it.copy(snackbarMessage = err.message ?: "Could not export file.") }
            }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }
}
