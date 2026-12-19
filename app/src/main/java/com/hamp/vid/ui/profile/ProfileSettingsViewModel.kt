package com.hamp.vid.ui.profile

import android.app.Activity
import android.content.Intent
import androidx.activity.result.IntentSenderRequest
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hamp.vid.data.InMemoryPlaybackPreferences
import com.hamp.vid.data.PlaybackPreferences
import com.hamp.vid.data.account.GoogleAuthState
import com.hamp.vid.data.account.YouTubeSyncRepository
import com.hamp.vid.data.db.HistoryEntity
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.db.PlaylistModel
import com.hamp.vid.data.db.SubscriptionEntity
import com.hamp.vid.data.download.DownloadRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed class ClearAllDataState {
    data object Idle : ClearAllDataState()
    data object InProgress : ClearAllDataState()
    data class CloudDeleteFailed(val message: String) : ClearAllDataState()
}

class ProfileSettingsViewModel(
    private val libraryRepository: LibraryRepository,
    private val downloadRepository: DownloadRepository,
    private val youTubeSyncRepository: YouTubeSyncRepository,
    private val playbackPreferences: PlaybackPreferences = InMemoryPlaybackPreferences()
) : ViewModel() {

    val authState: StateFlow<GoogleAuthState> = youTubeSyncRepository.authManager.state
    val autoplayNextEnabled: StateFlow<Boolean> = playbackPreferences.autoplayNext
    val backgroundPlaybackEnabled: StateFlow<Boolean> = playbackPreferences.backgroundPlayback
    val autoEnterPipEnabled: StateFlow<Boolean> = playbackPreferences.autoEnterPip
    val maxAutoQualityHeight: StateFlow<Int> = playbackPreferences.maxAutoQualityHeight

    fun setAutoplayNext(enabled: Boolean) {
        playbackPreferences.setAutoplayNext(enabled)
    }

    fun setBackgroundPlayback(enabled: Boolean) {
        playbackPreferences.setBackgroundPlayback(enabled)
    }

    fun setAutoEnterPip(enabled: Boolean) {
        playbackPreferences.setAutoEnterPip(enabled)
    }

    fun setMaxAutoQualityHeight(height: Int) {
        playbackPreferences.setMaxAutoQualityHeight(height)
    }

    private val _clearAllState = MutableStateFlow<ClearAllDataState>(ClearAllDataState.Idle)
    val clearAllState: StateFlow<ClearAllDataState> = _clearAllState.asStateFlow()

    val history: StateFlow<List<HistoryEntity>> = libraryRepository.history
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val likedVideoIds: StateFlow<List<String>> = libraryRepository.likedVideoIds
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val savedVideoIds: StateFlow<List<String>> = libraryRepository.savedVideoIds
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val playlists: StateFlow<List<PlaylistModel>> = libraryRepository.playlists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val subscriptions: StateFlow<List<SubscriptionEntity>> = libraryRepository.subscriptions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val storageUsedMB: StateFlow<Double?> = downloadRepository.storageUsedMB
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun signInAndAuthorize(
        activity: Activity,
        onResolutionNeeded: (IntentSenderRequest) -> Unit,
        onLegacySignInNeeded: ((Intent) -> Unit)? = null
    ) {
        viewModelScope.launch {
            val authorized = youTubeSyncRepository.authManager.signInAndAuthorize(
                activity = activity,
                onResolutionNeeded = onResolutionNeeded,
                onLegacySignInNeeded = onLegacySignInNeeded
            )
            if (authorized) {
                youTubeSyncRepository.syncAll()
            }
        }
    }

    fun handleLegacyGoogleSignInResult(
        activity: Activity?,
        resultCode: Int,
        data: Intent?,
        onResolutionNeeded: (IntentSenderRequest) -> Unit
    ) {
        viewModelScope.launch {
            val authorized = youTubeSyncRepository.authManager.handleLegacyGoogleSignInResult(
                activity = activity,
                resultCode = resultCode,
                data = data,
                onResolutionNeeded = onResolutionNeeded
            )
            if (authorized) {
                youTubeSyncRepository.syncAll()
            }
        }
    }

    fun authorizeYouTube(
        activity: Activity,
        onResolutionNeeded: (IntentSenderRequest) -> Unit
    ) {
        viewModelScope.launch {
            val authorized = youTubeSyncRepository.authManager.authorizeYouTubeScopes(activity, onResolutionNeeded)
            if (authorized) {
                youTubeSyncRepository.syncAll()
            }
        }
    }

    fun handleAuthorizationResult(data: Intent?, resultCode: Int = Activity.RESULT_OK) {
        viewModelScope.launch {
            val authorized = youTubeSyncRepository.authManager.handleAuthorizationIntentResult(data, resultCode)
            if (authorized) {
                youTubeSyncRepository.syncAll()
            }
        }
    }

    fun dismissAuthNotice() {
        youTubeSyncRepository.authManager.dismissNotice()
    }

    fun syncNow() {
        viewModelScope.launch {
            youTubeSyncRepository.syncAll()
        }
    }

    fun signOut() {
        viewModelScope.launch {
            youTubeSyncRepository.signOutAndClearRemoteCache()
        }
    }

    fun unsubscribe(channelId: String, name: String) {
        viewModelScope.launch {
            youTubeSyncRepository.toggleSubscriptionWithSync(
                channelId = channelId,
                name = name,
                thumbnail = "",
                currentlySubscribed = true
            )
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            libraryRepository.clearHistory()
        }
    }

    fun clearAllLocalData(localOnlyFallback: Boolean = false) {
        if (_clearAllState.value is ClearAllDataState.InProgress) return
        viewModelScope.launch {
            _clearAllState.value = ClearAllDataState.InProgress
            if (localOnlyFallback) {
                youTubeSyncRepository.signOutAndClearRemoteCache()
                downloadRepository.clearAllDownloads()
                libraryRepository.resetAllLocalData()
                _clearAllState.value = ClearAllDataState.Idle
                return@launch
            }
            val result = youTubeSyncRepository.clearAllCloudAndLocalData()
            result.onSuccess {
                downloadRepository.clearAllDownloads()
                libraryRepository.resetAllLocalData()
                _clearAllState.value = ClearAllDataState.Idle
            }.onFailure { err ->
                _clearAllState.value = ClearAllDataState.CloudDeleteFailed(
                    err.message ?: "Could not reach Cloud Backup to remove remote data."
                )
            }
        }
    }

    fun dismissClearAllFailure() {
        _clearAllState.value = ClearAllDataState.Idle
    }
}
