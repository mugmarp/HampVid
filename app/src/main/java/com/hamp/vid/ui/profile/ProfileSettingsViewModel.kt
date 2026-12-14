package com.hamp.vid.ui.profile

import android.app.Activity
import android.content.Intent
import androidx.activity.result.IntentSenderRequest
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hamp.vid.data.account.GoogleAuthState
import com.hamp.vid.data.account.YouTubeSyncRepository
import com.hamp.vid.data.db.HistoryEntity
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.db.PlaylistModel
import com.hamp.vid.data.db.SubscriptionEntity
import com.hamp.vid.data.download.DownloadRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ProfileSettingsViewModel(
    private val libraryRepository: LibraryRepository,
    private val downloadRepository: DownloadRepository,
    private val youTubeSyncRepository: YouTubeSyncRepository
) : ViewModel() {

    val authState: StateFlow<GoogleAuthState> = youTubeSyncRepository.authManager.state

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
        activity: Activity,
        data: Intent?,
        onResolutionNeeded: (IntentSenderRequest) -> Unit
    ) {
        viewModelScope.launch {
            val authorized = youTubeSyncRepository.authManager.handleLegacyGoogleSignInResult(
                activity = activity,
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

    fun handleAuthorizationResult(data: Intent?) {
        viewModelScope.launch {
            val authorized = youTubeSyncRepository.authManager.handleAuthorizationIntentResult(data)
            if (authorized) {
                youTubeSyncRepository.syncAll()
            }
        }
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

    fun clearAllLocalData() {
        viewModelScope.launch {
            youTubeSyncRepository.clearAllCloudAndLocalData()
            downloadRepository.clearAllDownloads()
            libraryRepository.resetAllLocalData()
        }
    }
}
