package com.hamp.vid.ui.library

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hamp.vid.data.account.GoogleAuthState
import com.hamp.vid.data.account.YouTubeSyncRepository
import com.hamp.vid.data.db.HistoryEntity
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.data.db.PlaylistModel
import com.hamp.vid.data.download.DownloadRepository
import com.hamp.vid.data.download.OfflineDownloadItem
import com.hamp.vid.data.AppErrorMapper
import com.hamp.vid.data.ShortsMetadataStore
import com.hamp.vid.domain.DownloadHubFilter
import com.hamp.vid.domain.DownloadHubSort
import com.hamp.vid.domain.ErrorCategory
import com.hamp.vid.domain.ErrorContext
import com.hamp.vid.domain.UserFacingError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class LibraryTab(val key: String, val label: String) {
    HISTORY("history", "History"),
    SAVED("saved", "Saved"),
    LIKED("liked", "Liked"),
    PLAYLISTS("playlists", "Playlists"),
    OFFLINE("offline", "Offline");

    companion object {
        fun fromKey(key: String?): LibraryTab = entries.firstOrNull { it.key == key } ?: HISTORY
    }
}

data class LibraryUiState(
    val activeTab: LibraryTab = LibraryTab.HISTORY,
    val selectedPlaylistId: String? = null,
    val createDialogOpen: Boolean = false,
    val playlistNameInput: String = "",
    val syncToYouTube: Boolean = false,
    val promotingPlaylistId: String? = null,
    val editingPlaylist: PlaylistModel? = null,
    val editPlaylistNameInput: String = "",
    val editPlaylistIsPrivate: Boolean = true,
    val isSavingPlaylistEdit: Boolean = false,
    val isRefreshingOffline: Boolean = false,
    val downloadsFilter: DownloadHubFilter = DownloadHubFilter.ALL,
    val downloadsSort: DownloadHubSort = DownloadHubSort.NEWEST,
    val downloadsSearchQuery: String = "",
    val historySearchQuery: String = "",
    val historyFilter: HistoryFilterChip = HistoryFilterChip.ALL,
    val playlistsSubTab: PlaylistsSubTab = PlaylistsSubTab.PLAYLISTS,
    val snackbarMessage: String? = null,
    val snackbarError: UserFacingError? = null
)

class LibraryViewModel(
    private val libraryRepository: LibraryRepository,
    private val downloadRepository: DownloadRepository,
    private val youTubeSyncRepository: YouTubeSyncRepository,
    initialTab: String?,
    private val shortsMetadataStore: ShortsMetadataStore? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(LibraryUiState(activeTab = LibraryTab.fromKey(initialTab)))
    val uiState: StateFlow<LibraryUiState> = _uiState.asStateFlow()

    val authState: StateFlow<GoogleAuthState> = youTubeSyncRepository.authManager.state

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

    val knownShortIds: StateFlow<Set<String>> = shortsMetadataStore?.knownShortIds
        ?: MutableStateFlow(emptySet())

    val downloads: StateFlow<List<OfflineDownloadItem>> = downloadRepository.downloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val storageUsedMB: StateFlow<Double?> = downloadRepository.storageUsedMB
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val selectedPlaylist: StateFlow<PlaylistModel?> = combine(playlists, _uiState) { list, state ->
        list.firstOrNull { it.id == state.selectedPlaylistId }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private var lastHandledTabRequestId: Long = 0L

    fun selectTab(tab: LibraryTab) {
        _uiState.update { it.copy(activeTab = tab, selectedPlaylistId = null) }
        if (tab == LibraryTab.OFFLINE) {
            viewModelScope.launch { downloadRepository.refresh() }
        }
    }

    fun applyInitialTab(tabKey: String?, requestId: Long = 0L) {
        if (tabKey != null && requestId > 0L && requestId != lastHandledTabRequestId) {
            lastHandledTabRequestId = requestId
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
                playlistNameInput = "",
                syncToYouTube = authState.value.hasYouTubeScope
            )
        }
    }

    fun closeCreatePlaylist() {
        _uiState.update { it.copy(createDialogOpen = false, playlistNameInput = "", syncToYouTube = false) }
    }

    fun updatePlaylistNameInput(name: String) {
        _uiState.update { it.copy(playlistNameInput = name) }
    }

    fun updateSyncToYouTube(enabled: Boolean) {
        _uiState.update { it.copy(syncToYouTube = enabled) }
    }

    fun submitCreatePlaylist() {
        val current = _uiState.value
        val name = current.playlistNameInput.trim()
        if (name.isEmpty()) return
        val wantsSync = current.syncToYouTube && authState.value.hasYouTubeScope
        viewModelScope.launch {
            youTubeSyncRepository.createPlaylist(name = name, syncToYouTube = wantsSync)
                .onSuccess { newId ->
                    _uiState.update {
                        it.copy(
                            createDialogOpen = false,
                            playlistNameInput = "",
                            syncToYouTube = false,
                            selectedPlaylistId = newId,
                            snackbarMessage = if (wantsSync) "Created playlist on YouTube & device" else null,
                            snackbarError = null
                        )
                    }
                }
                .onFailure { err ->
                    val mapped = AppErrorMapper.from(err, context = ErrorContext.PLAYLIST)
                    _uiState.update {
                        it.copy(snackbarMessage = mapped.message, snackbarError = mapped)
                    }
                }
        }
    }

    fun syncYouTubeLibrary() {
        if (authState.value.isSyncing) return
        viewModelScope.launch {
            youTubeSyncRepository.syncAll()
                .onSuccess { summary ->
                    val statusMsg = buildString {
                        append("Synced ${summary.playlistCount} playlists & ${summary.subscriptionCount} subscriptions")
                        if (summary.replayedMutationCount > 0) {
                            val label = if (summary.replayedMutationCount == 1) "queued change" else "queued changes"
                            append(" · sent ${summary.replayedMutationCount} $label")
                        }
                    }
                    val warningError = if (summary.warnings.isNotEmpty()) {
                        val title = if (summary.replayedMutationCount > 0) {
                            val label = if (summary.replayedMutationCount == 1) "queued change" else "queued changes"
                            "Synced (${summary.replayedMutationCount} $label sent) with issues"
                        } else {
                            "Synced with a few issues"
                        }
                        UserFacingError(
                            title = title,
                            message = summary.warnings.first(),
                            category = ErrorCategory.SYNC,
                            technicalDetails = (listOf(statusMsg) + summary.warnings).joinToString("\n"),
                            isRetryable = true,
                            actionLabel = "Retry"
                        )
                    } else {
                        null
                    }
                    _uiState.update {
                        it.copy(
                            snackbarMessage = if (warningError != null) warningError.message else statusMsg,
                            snackbarError = warningError
                        )
                    }
                }
                .onFailure { err ->
                    val mapped = AppErrorMapper.from(err, context = ErrorContext.YOUTUBE_SYNC)
                    _uiState.update {
                        it.copy(snackbarMessage = mapped.message, snackbarError = mapped)
                    }
                }
        }
    }

    fun refreshOfflineDownloads() {
        if (_uiState.value.isRefreshingOffline) return
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshingOffline = true) }
            try {
                downloadRepository.refresh()
            } finally {
                _uiState.update { it.copy(isRefreshingOffline = false) }
            }
        }
    }

    fun pushPlaylistToYouTube(playlistId: String) {
        if (_uiState.value.promotingPlaylistId != null) return
        viewModelScope.launch {
            _uiState.update { it.copy(promotingPlaylistId = playlistId) }
            youTubeSyncRepository.pushLocalPlaylistToYouTube(playlistId)
                .onSuccess { newId ->
                    _uiState.update {
                        it.copy(
                            promotingPlaylistId = null,
                            selectedPlaylistId = newId,
                            snackbarMessage = "Uploaded playlist to your YouTube account",
                            snackbarError = null
                        )
                    }
                }
                .onFailure { err ->
                    val mapped = AppErrorMapper.from(err, context = ErrorContext.PLAYLIST)
                    _uiState.update {
                        it.copy(
                            promotingPlaylistId = null,
                            snackbarMessage = mapped.message,
                            snackbarError = mapped
                        )
                    }
                }
        }
    }

    fun deletePlaylist(playlistId: String) {
        viewModelScope.launch {
            youTubeSyncRepository.deletePlaylistWithSync(playlistId)
                .onSuccess { msg ->
                    _uiState.update { it.copy(selectedPlaylistId = null, snackbarMessage = msg, snackbarError = null) }
                }
                .onFailure { err ->
                    val mapped = AppErrorMapper.from(err, context = ErrorContext.PLAYLIST)
                    _uiState.update { it.copy(snackbarMessage = mapped.message, snackbarError = mapped) }
                }
        }
    }

    fun openEditPlaylist(playlist: PlaylistModel) {
        _uiState.update {
            it.copy(
                editingPlaylist = playlist,
                editPlaylistNameInput = playlist.name,
                editPlaylistIsPrivate = playlist.isPrivate,
                isSavingPlaylistEdit = false
            )
        }
    }

    fun closeEditPlaylist() {
        _uiState.update {
            it.copy(
                editingPlaylist = null,
                editPlaylistNameInput = "",
                isSavingPlaylistEdit = false
            )
        }
    }

    fun updateEditPlaylistNameInput(name: String) {
        _uiState.update { it.copy(editPlaylistNameInput = name) }
    }

    fun updateEditPlaylistIsPrivate(isPrivate: Boolean) {
        _uiState.update { it.copy(editPlaylistIsPrivate = isPrivate) }
    }

    fun submitEditPlaylist() {
        val current = _uiState.value
        val target = current.editingPlaylist ?: return
        val cleanName = current.editPlaylistNameInput.trim()
        if (cleanName.isEmpty() || current.isSavingPlaylistEdit) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSavingPlaylistEdit = true) }
            youTubeSyncRepository.updatePlaylistWithSync(
                playlistId = target.id,
                newName = cleanName,
                isPrivate = current.editPlaylistIsPrivate
            ).onSuccess { msg ->
                _uiState.update {
                    it.copy(
                        editingPlaylist = null,
                        editPlaylistNameInput = "",
                        isSavingPlaylistEdit = false,
                        snackbarMessage = msg,
                        snackbarError = null
                    )
                }
            }.onFailure { err ->
                val mapped = AppErrorMapper.from(err, context = ErrorContext.PLAYLIST)
                _uiState.update {
                    it.copy(
                        isSavingPlaylistEdit = false,
                        snackbarMessage = mapped.message,
                        snackbarError = mapped
                    )
                }
            }
        }
    }

    fun removeVideoFromPlaylist(playlistId: String, videoId: String) {
        viewModelScope.launch {
            youTubeSyncRepository.removeVideoFromPlaylistWithSync(playlistId, videoId)
                .onSuccess {
                    if (playlistId == com.hamp.vid.data.db.PlaylistModel.LIKED_VIDEOS_LOCAL_ID &&
                        libraryRepository.isVideoLiked(videoId)
                    ) {
                        libraryRepository.toggleLike(videoId, null, currentlyLiked = true)
                    }
                }
                .onFailure { err ->
                    val mapped = AppErrorMapper.from(err, context = ErrorContext.PLAYLIST)
                    _uiState.update { it.copy(snackbarMessage = mapped.message, snackbarError = mapped) }
                }
        }
    }

    fun removeSave(videoId: String) {
        viewModelScope.launch {
            libraryRepository.toggleSave(videoId, null, currentlySaved = true)
        }
    }

    fun setHistorySearchQuery(query: String) {
        _uiState.update { it.copy(historySearchQuery = query) }
    }

    fun setHistoryFilter(filter: HistoryFilterChip) {
        _uiState.update { it.copy(historyFilter = filter) }
    }

    fun setPlaylistsSubTab(subTab: PlaylistsSubTab) {
        _uiState.update { it.copy(playlistsSubTab = subTab) }
    }

    fun removeHistoryItem(videoId: String) {
        viewModelScope.launch {
            runCatching { libraryRepository.removeHistoryItem(videoId) }
                .onSuccess { removed ->
                    if (removed) {
                        _uiState.update { it.copy(snackbarMessage = "Removed from history", snackbarError = null) }
                    }
                }
                .onFailure { err ->
                    val mapped = AppErrorMapper.from(err, context = ErrorContext.PLAYLIST)
                    _uiState.update { it.copy(snackbarMessage = mapped.message, snackbarError = mapped) }
                }
        }
    }

    fun toggleSaveVideo(videoId: String, meta: LocalVideoMetadata?) {
        val currentlySaved = videoId in savedVideoIds.value
        viewModelScope.launch {
            runCatching { libraryRepository.toggleSave(videoId, meta, currentlySaved) }
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            snackbarMessage = if (currentlySaved) "Removed from Watch later" else "Saved to Watch later",
                            snackbarError = null
                        )
                    }
                }
                .onFailure { err ->
                    android.util.Log.w("LibraryViewModel", "Failed toggling Watch later", err)
                    val mapped = AppErrorMapper.from(err, context = ErrorContext.PLAYLIST)
                    _uiState.update {
                        it.copy(snackbarMessage = mapped.message, snackbarError = mapped)
                    }
                }
        }
    }

    fun toggleVideoInPlaylist(
        playlistId: String,
        playlistName: String,
        videoId: String,
        meta: LocalVideoMetadata?,
        currentlyAdded: Boolean
    ) {
        viewModelScope.launch {
            runCatching {
                if (currentlyAdded) {
                    youTubeSyncRepository.removeVideoFromPlaylistWithSync(playlistId, videoId)
                } else {
                    youTubeSyncRepository.addVideoToPlaylistWithSync(playlistId, videoId, meta)
                }
            }.onSuccess { result ->
                result.onSuccess {
                    _uiState.update {
                        it.copy(
                            snackbarMessage = if (currentlyAdded) "Removed from $playlistName" else "Added to $playlistName",
                            snackbarError = null
                        )
                    }
                }.onFailure { err ->
                    val mapped = AppErrorMapper.from(err, context = ErrorContext.PLAYLIST)
                    _uiState.update { it.copy(snackbarMessage = mapped.message, snackbarError = mapped) }
                }
            }.onFailure { err ->
                val mapped = AppErrorMapper.from(err, context = ErrorContext.PLAYLIST)
                _uiState.update { it.copy(snackbarMessage = mapped.message, snackbarError = mapped) }
            }
        }
    }

    fun pauseDownload(item: OfflineDownloadItem) {
        viewModelScope.launch {
            runCatching { downloadRepository.pauseDownload(item.id) }
                .onFailure { err ->
                    val mapped = AppErrorMapper.from(err, context = ErrorContext.DOWNLOAD_ACTION)
                    _uiState.update { it.copy(snackbarMessage = mapped.message, snackbarError = mapped) }
                }
        }
    }

    fun resumeOrRetryDownload(item: OfflineDownloadItem) {
        viewModelScope.launch {
            runCatching { downloadRepository.resumeOrRetryDownload(item) }
                .onFailure { err ->
                    val mapped = AppErrorMapper.from(err, context = ErrorContext.DOWNLOAD_ACTION)
                    _uiState.update { it.copy(snackbarMessage = mapped.message, snackbarError = mapped) }
                }
        }
    }

    fun resumeAllDownloads() {
        viewModelScope.launch {
            runCatching { downloadRepository.resumeAllDownloads() }
                .onSuccess { summary ->
                    val message = when {
                        summary.queuedCount == 0 && summary.refreshingCount == 0 ->
                            "No paused or failed downloads to resume."
                        summary.queuedCount > 0 && summary.refreshingCount > 0 ->
                            "Resumed ${summary.queuedCount} download(s); refreshing ${summary.refreshingCount} expired link(s)…"
                        summary.queuedCount > 0 ->
                            if (summary.queuedCount == 1) "Resumed 1 download." else "Resumed ${summary.queuedCount} downloads."
                        else ->
                            if (summary.refreshingCount == 1) "Refreshing 1 expired link…" else "Refreshing ${summary.refreshingCount} expired links…"
                    }
                    _uiState.update { it.copy(snackbarMessage = message, snackbarError = null) }
                }
                .onFailure { err ->
                    val mapped = AppErrorMapper.from(err, context = ErrorContext.DOWNLOAD_ACTION)
                    _uiState.update { it.copy(snackbarMessage = mapped.message, snackbarError = mapped) }
                }
        }
    }

    fun setDownloadsFilter(filter: DownloadHubFilter) {
        _uiState.update { it.copy(downloadsFilter = filter) }
    }

    fun setDownloadsSort(sort: DownloadHubSort) {
        _uiState.update { it.copy(downloadsSort = sort) }
    }

    fun setDownloadsSearchQuery(query: String) {
        _uiState.update { it.copy(downloadsSearchQuery = query) }
    }

    fun pauseAllDownloads() {
        viewModelScope.launch {
            runCatching { downloadRepository.pauseAllDownloads() }
                .onSuccess { count ->
                    val message = when (count) {
                        0 -> "No active or queued downloads to pause."
                        1 -> "Paused 1 download."
                        else -> "Paused $count downloads."
                    }
                    _uiState.update { it.copy(snackbarMessage = message, snackbarError = null) }
                }
                .onFailure { err ->
                    val mapped = AppErrorMapper.from(err, context = ErrorContext.DOWNLOAD_ACTION)
                    _uiState.update { it.copy(snackbarMessage = mapped.message, snackbarError = mapped) }
                }
        }
    }

    fun clearQueueDownloads() {
        viewModelScope.launch {
            val previousVideoIds = downloadRepository.downloads.value.map { it.videoId }.toSet()
            runCatching { downloadRepository.clearQueueDownloads() }
                .onSuccess { count ->
                    val remainingVideoIds = downloadRepository.downloads.value.map { it.videoId }.toSet()
                    val orphaned = previousVideoIds - remainingVideoIds
                    orphaned.forEach { vid ->
                        runCatching { libraryRepository.deleteOfflineExtras(vid) }
                    }
                    val message = when (count) {
                        0 -> "Queue is already empty."
                        1 -> "Cleared 1 queued item."
                        else -> "Cleared $count queued items."
                    }
                    _uiState.update { it.copy(snackbarMessage = message, snackbarError = null) }
                }
                .onFailure { err ->
                    val mapped = AppErrorMapper.from(err, context = ErrorContext.DOWNLOAD_ACTION)
                    _uiState.update { it.copy(snackbarMessage = mapped.message, snackbarError = mapped) }
                }
        }
    }

    fun renameDownloadTitle(item: OfflineDownloadItem, newTitle: String) {
        val trimmed = newTitle.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            runCatching { downloadRepository.renameDownloadTitle(item.id, trimmed) }
                .onSuccess { updated ->
                    val renameError = if (updated) null else UserFacingError(
                        title = "Couldn’t rename download",
                        message = "That download item could not be updated.",
                        category = ErrorCategory.NOT_FOUND,
                        isRetryable = false
                    )
                    _uiState.update {
                        it.copy(
                            snackbarMessage = if (updated) "Renamed download." else renameError?.message,
                            snackbarError = renameError
                        )
                    }
                }
                .onFailure { err ->
                    val mapped = AppErrorMapper.from(err, context = ErrorContext.DOWNLOAD_ACTION)
                    _uiState.update { it.copy(snackbarMessage = mapped.message, snackbarError = mapped) }
                }
        }
    }

    fun removeDownload(item: OfflineDownloadItem) {
        viewModelScope.launch {
            runCatching {
                downloadRepository.removeDownload(item.fileName)
                val stillHasVideo = downloadRepository.downloads.value.any { it.videoId == item.videoId }
                if (!stillHasVideo) {
                    libraryRepository.deleteOfflineExtras(item.videoId)
                }
            }.onFailure { err ->
                val mapped = AppErrorMapper.from(err, context = ErrorContext.DOWNLOAD_ACTION)
                _uiState.update { it.copy(snackbarMessage = mapped.message, snackbarError = mapped) }
            }
        }
    }

    fun clearAllDownloads() {
        viewModelScope.launch {
            downloadRepository.clearAllDownloads()
                .onSuccess {
                    runCatching { libraryRepository.clearOfflineExtras() }
                }
                .onFailure { err ->
                    val mapped = AppErrorMapper.from(err, context = ErrorContext.DOWNLOAD_ACTION)
                    _uiState.update { it.copy(snackbarMessage = mapped.message, snackbarError = mapped) }
                }
        }
    }

    fun suggestedExportName(item: OfflineDownloadItem): String =
        downloadRepository.suggestedExportName(item)

    fun exportDownload(context: Context, item: OfflineDownloadItem) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            val prepared = withContext(Dispatchers.IO) {
                downloadRepository.prepareReadableExportFile(appContext, item)
            }
            prepared
                .onSuccess { (exportFile, exportName) ->
                    runCatching {
                        downloadRepository.launchExportChooser(appContext, item, exportFile, exportName)
                    }.onFailure { err ->
                        val mapped = AppErrorMapper.from(err, context = ErrorContext.DOWNLOAD_ACTION)
                        _uiState.update { it.copy(snackbarMessage = mapped.message, snackbarError = mapped) }
                    }
                }
                .onFailure { err ->
                    val mapped = AppErrorMapper.from(err, context = ErrorContext.DOWNLOAD_ACTION)
                    _uiState.update { it.copy(snackbarMessage = mapped.message, snackbarError = mapped) }
                }
        }
    }

    fun saveDownloadToUri(context: Context, item: OfflineDownloadItem, targetUri: Uri) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            downloadRepository.copyCompletedDownloadToUri(appContext, item, targetUri)
                .onSuccess { savedName ->
                    _uiState.update { it.copy(snackbarMessage = "Saved \"$savedName\"", snackbarError = null) }
                }
                .onFailure { err ->
                    val mapped = AppErrorMapper.from(err, context = ErrorContext.DOWNLOAD_ACTION)
                    _uiState.update { it.copy(snackbarMessage = mapped.message, snackbarError = mapped) }
                }
        }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null, snackbarError = null) }
    }
}
