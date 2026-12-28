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
    private val _isResolvingMerge = MutableStateFlow(false)
    val isResolvingMerge: StateFlow<Boolean> = _isResolvingMerge.asStateFlow()
    private val _mergeResolutionError = MutableStateFlow<String?>(null)
    val mergeResolutionError: StateFlow<String?> = _mergeResolutionError.asStateFlow()
    private val _snapshotErrorMessage = MutableStateFlow<String?>(null)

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
        combine(userProfileState, cloudLibraryState, cloudPlaylistsState, cloudSubscriptionsState) { profile, lib, playlists, subs ->
            listOf(profile, lib, playlists, subs)
                .filterIsInstance<CloudSyncUiState.Error>()
                .firstOrNull()
                ?.message
        },
        _snapshotErrorMessage,
        libraryRepository.cloudHistorySyncError
    ) { streamErr, snapshotErr, historyErr ->
        streamErr ?: snapshotErr ?: historyErr
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = null
    )

    init {
        viewModelScope.launch {
            if (!authManager.cloudSessionActive.value) return@launch
            val authState = authManager.state.value
            val displayName = authState.displayName?.takeIf { it.isNotBlank() }
                ?: authState.email?.takeIf { it.isNotBlank() }
                ?: "HampVid User"
            val profileResult = firestoreRepository.upsertUserProfile(
                displayName = displayName,
                email = authState.email,
                avatarUrl = authState.avatarUrl,
                youtubeSyncEnabled = authState.hasYouTubeScope
            )
            profileResult.onFailure { err ->
                Log.w(TAG, "Failed to update cloud user profile", err)
                _snapshotErrorMessage.value = err.message ?: "Failed to update cloud profile."
            }
            val snapshot = libraryRepository.getSnapshotForCloudUpload()
            val lastUid = authManager.getLastSyncedUid()
            val hasLocalPersonalData = snapshot.history.isNotEmpty() ||
                snapshot.likedIds.isNotEmpty() ||
                snapshot.dislikedIds.isNotEmpty() ||
                snapshot.savedIds.isNotEmpty()

            when {
                CloudHistoryQueueLogic.shouldPromptBeforeCloudMerge(lastUid, currentUserId, hasLocalPersonalData) -> {
                    authManager.setCloudMergeGateOpenForUid(null)
                    mergeGateReady.value = false
                    _pendingAccountMerge.value = AccountMergePrompt(
                        previousUid = lastUid.orEmpty(),
                        newUid = currentUserId,
                        historyCount = snapshot.history.size,
                        likedCount = snapshot.likedIds.size,
                        dislikedCount = snapshot.dislikedIds.size,
                        savedCount = snapshot.savedIds.size
                    )
                }
                lastUid == currentUserId -> {
                    openMergeGate()
                    pushSnapshotToCloud(snapshot)
                    libraryRepository.flushPendingCloudHistoryMutations(
                        activeUid = currentUserId,
                        ignoreBackoff = true
                    )
                }
                else -> {
                    val pushResult = pushSnapshotToCloud(snapshot)
                    if (pushResult.isSuccess || !hasLocalPersonalData) {
                        authManager.setLastSyncedUid(currentUserId)
                    }
                    openMergeGate()
                    libraryRepository.flushPendingCloudHistoryMutations(
                        activeUid = currentUserId,
                        ignoreBackoff = true
                    )
                }
            }
        }
    }

    fun mergeLocalDataIntoCurrentAccount() {
        if (_isResolvingMerge.value) return
        _isResolvingMerge.value = true
        _mergeResolutionError.value = null
        viewModelScope.launch {
            try {
                val snapshot = libraryRepository.getSnapshotForCloudUpload()
                val result = pushSnapshotToCloud(snapshot)
                if (result.isSuccess) {
                    authManager.setLastSyncedUid(currentUserId)
                    _pendingAccountMerge.value = null
                    openMergeGate()
                    libraryRepository.flushPendingCloudHistoryMutations(
                        activeUid = currentUserId,
                        ignoreBackoff = true
                    )
                } else {
                    _mergeResolutionError.value = result.exceptionOrNull()?.message
                        ?: "Failed to merge local data. Check your connection and try again."
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                Log.w(TAG, "Failed to merge local data into $currentUserId", err)
                _mergeResolutionError.value = err.message ?: "Failed to merge local data."
            } finally {
                _isResolvingMerge.value = false
            }
        }
    }

    fun clearPreviousLocalAndSyncCurrentAccount() {
        if (_isResolvingMerge.value) return
        _isResolvingMerge.value = true
        _mergeResolutionError.value = null
        viewModelScope.launch {
            try {
                libraryRepository.clearLocalPersonalLibraryForAccountSwitch()
                authManager.setLastSyncedUid(currentUserId)
                _pendingAccountMerge.value = null
                openMergeGate()
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                Log.w(TAG, "Failed to clear previous local data for account switch", err)
                _mergeResolutionError.value = err.message ?: "Failed to clear local data."
            } finally {
                _isResolvingMerge.value = false
            }
        }
    }

    fun flushPendingHistory(ignoreBackoff: Boolean = true) {
        if (!mergeGateReady.value || !authManager.cloudSessionActive.value) return
        if (!authManager.isCloudMergeGateOpenFor(currentUserId)) return
        viewModelScope.launch {
            libraryRepository.flushPendingCloudHistoryMutations(
                activeUid = currentUserId,
                ignoreBackoff = ignoreBackoff
            )
        }
    }

    private fun openMergeGate() {
        authManager.setCloudMergeGateOpenForUid(currentUserId)
        mergeGateReady.value = true
    }

    private suspend fun pushSnapshotToCloud(
        snapshot: com.hamp.vid.data.db.CloudUploadSnapshot
    ): Result<Unit> {
        val result = firestoreRepository.pushLocalSnapshotToCloud(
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
        result.onSuccess {
            _snapshotErrorMessage.value = null
        }.onFailure { err ->
            Log.w(TAG, "Failed to push local snapshot to cloud", err)
            _snapshotErrorMessage.value = err.message ?: "Failed to back up local library to cloud."
        }
        return result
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
