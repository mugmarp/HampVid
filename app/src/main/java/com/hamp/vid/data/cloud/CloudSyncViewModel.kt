package com.hamp.vid.data.cloud

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestoreException
import com.hamp.vid.data.account.GoogleAuthManager
import com.hamp.vid.data.db.LibraryRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal fun FirebaseAuth.authStateFlow(): Flow<FirebaseUser?> = callbackFlow {
    val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
        trySend(firebaseAuth.currentUser)
    }
    addAuthStateListener(listener)
    awaitClose { removeAuthStateListener(listener) }
}

@OptIn(ExperimentalCoroutinesApi::class)
class CloudSyncViewModel(
    private val firestoreRepository: FirestoreLibraryRepository,
    private val libraryRepository: LibraryRepository,
    private val authManager: GoogleAuthManager,
    private val currentUserId: String
) : ViewModel() {

    private val mergeGateReady = MutableStateFlow(false)
    private val _pendingAccountMerge = MutableStateFlow<AccountMergePrompt?>(null)
    val pendingAccountMerge: StateFlow<AccountMergePrompt?> = _pendingAccountMerge.asStateFlow()

    private val activeForSync: Flow<Boolean> = combine(
        authManager.cloudSessionActive,
        mergeGateReady
    ) { sessionActive, gateReady -> sessionActive && gateReady }

    val userProfileState: StateFlow<CloudSyncUiState<CloudUserProfile?>> =
        activeForSync
            .flatMapLatest { active ->
                if (!active) emptyFlow()
                else firestoreRepository.observeUserProfile(currentUserId)
                    .map<CloudUserProfile?, CloudSyncUiState<CloudUserProfile?>> { CloudSyncUiState.Success(it) }
                    .catch { error -> emit(unwrapToUiError(error, "profile")) }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = CloudSyncUiState.Loading
            )

    val cloudLibraryState: StateFlow<CloudSyncUiState<List<CloudLibraryItem>>> =
        activeForSync
            .flatMapLatest { active ->
                if (!active) emptyFlow()
                else firestoreRepository.observeLibraryItems(currentUserId)
                    .map<List<CloudLibraryItem>, CloudSyncUiState<List<CloudLibraryItem>>> { items ->
                        libraryRepository.mergeLibraryItemsFromCloud(items)
                        CloudSyncUiState.Success(items)
                    }
                    .catch { error -> emit(unwrapToUiError(error, "libraryItems")) }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = CloudSyncUiState.Loading
            )

    val cloudPlaylistsState: StateFlow<CloudSyncUiState<List<CloudPlaylistRecord>>> =
        activeForSync
            .flatMapLatest { active ->
                if (!active) emptyFlow()
                else firestoreRepository.observePlaylists(currentUserId)
                    .map<List<CloudPlaylistRecord>, CloudSyncUiState<List<CloudPlaylistRecord>>> { pls ->
                        libraryRepository.mergePlaylistsFromCloud(pls)
                        CloudSyncUiState.Success(pls)
                    }
                    .catch { error -> emit(unwrapToUiError(error, "playlists")) }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = CloudSyncUiState.Loading
            )

    val cloudSubscriptionsState: StateFlow<CloudSyncUiState<List<CloudSubscriptionRecord>>> =
        activeForSync
            .flatMapLatest { active ->
                if (!active) emptyFlow()
                else firestoreRepository.observeSubscriptions(currentUserId)
                    .map<List<CloudSubscriptionRecord>, CloudSyncUiState<List<CloudSubscriptionRecord>>> { subs ->
                        libraryRepository.mergeSubscriptionsFromCloud(subs)
                        CloudSyncUiState.Success(subs)
                    }
                    .catch { error -> emit(unwrapToUiError(error, "subscriptions")) }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = CloudSyncUiState.Loading
            )

    val syncErrorMessage: StateFlow<String?> = combine(
        userProfileState,
        cloudLibraryState,
        cloudPlaylistsState,
        cloudSubscriptionsState
    ) { profile, lib, playlists, subs ->
        listOf(profile, lib, playlists, subs)
            .filterIsInstance<CloudSyncUiState.Error>()
            .firstOrNull()
            ?.message
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = null
    )

    init {
        viewModelScope.launch {
            val authState = authManager.state.value
            val displayName = authState.displayName?.takeIf { it.isNotBlank() }
                ?: authState.email?.takeIf { it.isNotBlank() }
                ?: "HampVid User"
            firestoreRepository.upsertUserProfile(
                displayName = displayName,
                email = authState.email,
                avatarUrl = authState.avatarUrl,
                youtubeSyncEnabled = authState.hasYouTubeScope
            )
            val snapshot = libraryRepository.getSnapshotForCloudUpload()
            val lastUid = authManager.getLastSyncedUid()
            val hasLocalPersonalData = snapshot.history.isNotEmpty() ||
                snapshot.likedIds.isNotEmpty() ||
                snapshot.dislikedIds.isNotEmpty() ||
                snapshot.savedIds.isNotEmpty()

            if (CloudHistoryQueueLogic.shouldPromptBeforeCloudMerge(lastUid, currentUserId, hasLocalPersonalData)) {
                _pendingAccountMerge.value = AccountMergePrompt(
                    previousUid = lastUid.orEmpty(),
                    newUid = currentUserId,
                    historyCount = snapshot.history.size,
                    likedCount = snapshot.likedIds.size,
                    dislikedCount = snapshot.dislikedIds.size,
                    savedCount = snapshot.savedIds.size
                )
            } else {
                pushSnapshotAndActivate(snapshot)
            }
        }
    }

    fun mergeLocalDataIntoCurrentAccount() {
        _pendingAccountMerge.value = null
        viewModelScope.launch {
            val snapshot = libraryRepository.getSnapshotForCloudUpload()
            pushSnapshotAndActivate(snapshot)
        }
    }

    fun clearPreviousLocalAndSyncCurrentAccount() {
        _pendingAccountMerge.value = null
        viewModelScope.launch {
            libraryRepository.clearLocalPersonalLibraryForAccountSwitch()
            authManager.setLastSyncedUid(currentUserId)
            mergeGateReady.value = true
            libraryRepository.flushPendingCloudHistoryMutations(
                activeUid = currentUserId,
                ignoreBackoff = true
            )
        }
    }

    fun flushPendingHistory(ignoreBackoff: Boolean = true) {
        if (!mergeGateReady.value || !authManager.cloudSessionActive.value) return
        viewModelScope.launch {
            libraryRepository.flushPendingCloudHistoryMutations(
                activeUid = currentUserId,
                ignoreBackoff = ignoreBackoff
            )
        }
    }

    private suspend fun pushSnapshotAndActivate(snapshot: com.hamp.vid.data.db.CloudUploadSnapshot) {
        firestoreRepository.pushLocalSnapshotToCloud(
            history = snapshot.history,
            likedIds = snapshot.likedIds,
            savedIds = snapshot.savedIds,
            playlists = snapshot.playlists,
            subscriptions = snapshot.subscriptions,
            catalog = snapshot.catalog,
            dislikedIds = snapshot.dislikedIds,
            likedAtById = snapshot.likedAtById,
            dislikedAtById = snapshot.dislikedAtById
        )
        authManager.setLastSyncedUid(currentUserId)
        mergeGateReady.value = true
        libraryRepository.flushPendingCloudHistoryMutations(
            activeUid = currentUserId,
            ignoreBackoff = true
        )
    }

    private fun unwrapToUiError(error: Throwable, streamName: String): CloudSyncUiState.Error {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val rootError = firestoreError ?: error
        Log.w(TAG, "Error observing cloud $streamName", rootError)
        return CloudSyncUiState.Error(rootError.message ?: "Failed to sync $streamName")
    }

    private companion object {
        const val TAG = "CloudSyncVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
