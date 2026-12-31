package com.hamp.vid.ui.profile

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.IntentSenderRequest
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hamp.vid.BuildConfig
import com.hamp.vid.data.AppThemeMode
import com.hamp.vid.data.DefaultScreenOrientation
import com.hamp.vid.data.FeedMode
import com.hamp.vid.data.GitHubReleaseApi
import com.hamp.vid.data.GitHubReleaseClient
import com.hamp.vid.data.GitHubReleaseFetchResult
import com.hamp.vid.data.InMemoryPlaybackPreferences
import com.hamp.vid.data.InMemorySubscriptionBadgeTracker
import com.hamp.vid.data.PlaybackPreferences
import com.hamp.vid.data.SubscriptionBadgeTracker
import com.hamp.vid.data.SubscriptionChannelStatus
import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.account.GoogleAuthState
import com.hamp.vid.data.account.YouTubeSyncRepository
import com.hamp.vid.data.db.HampVidBackupPayload
import com.hamp.vid.data.db.HistoryEntity
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.db.LocalBackupCodec
import com.hamp.vid.data.db.PlaylistModel
import com.hamp.vid.data.db.SubscriptionEntity
import com.hamp.vid.data.download.DownloadRepository
import com.hamp.vid.data.AppErrorMapper
import com.hamp.vid.domain.AppUpdateLogic
import com.hamp.vid.domain.AppUpdateState
import com.hamp.vid.domain.ErrorContext
import com.hamp.vid.domain.SponsorCategory
import com.hamp.vid.domain.SponsorSkipBehavior
import com.hamp.vid.domain.UserFacingError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

sealed class ClearAllDataState {
    data object Idle : ClearAllDataState()
    data object InProgress : ClearAllDataState()
    data class CloudDeleteFailed(
        val message: String,
        val errorDetail: UserFacingError? = null
    ) : ClearAllDataState()
}

class ProfileSettingsViewModel(
    private val libraryRepository: LibraryRepository,
    private val downloadRepository: DownloadRepository,
    private val youTubeSyncRepository: YouTubeSyncRepository,
    private val playbackPreferences: PlaybackPreferences = InMemoryPlaybackPreferences(),
    private val subscriptionBadgeTracker: SubscriptionBadgeTracker = InMemorySubscriptionBadgeTracker(),
    private val youTubeRepository: YouTubeRepository? = null,
    private val releaseApi: GitHubReleaseApi = GitHubReleaseClient.shared,
    private val currentVersionProvider: () -> String = { BuildConfig.VERSION_NAME },
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) : ViewModel() {

    val authState: StateFlow<GoogleAuthState> = youTubeSyncRepository.authManager.state
    val pendingMutationCount: StateFlow<Int> = libraryRepository.pendingMutationCount.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = 0
    )
    val pendingCloudHistoryCount: StateFlow<Int> = libraryRepository.pendingCloudHistoryCount.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = 0
    )
    val pendingYouTubeMutationCount: StateFlow<Int> = libraryRepository.pendingYouTubeMutationCount.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = 0
    )
    val autoplayNextEnabled: StateFlow<Boolean> = playbackPreferences.autoplayNext
    val backgroundPlaybackEnabled: StateFlow<Boolean> = playbackPreferences.backgroundPlayback
    val autoEnterPipEnabled: StateFlow<Boolean> = playbackPreferences.autoEnterPip
    val maxAutoQualityHeight: StateFlow<Int> = playbackPreferences.maxAutoQualityHeight
    val allowMobileDataDownloads: StateFlow<Boolean> = playbackPreferences.allowMobileDataDownloads
    val maxWifiDownloads: StateFlow<Int> = playbackPreferences.maxWifiDownloads
    val maxCellularDownloads: StateFlow<Int> = playbackPreferences.maxCellularDownloads
    val downloadSpeedLimitKbps: StateFlow<Int> = playbackPreferences.downloadSpeedLimitKbps
    val dataSaverMode: StateFlow<Boolean> = playbackPreferences.dataSaverMode
    val themeMode: StateFlow<AppThemeMode> = playbackPreferences.themeMode
    val defaultOrientation: StateFlow<DefaultScreenOrientation> = playbackPreferences.defaultOrientation
    val autoFullscreen: StateFlow<Boolean> = playbackPreferences.autoFullscreen
    val holdSpeed: StateFlow<Float> = playbackPreferences.holdSpeed
    val seekIntervalSeconds: StateFlow<Int> = playbackPreferences.seekIntervalSeconds
    val accessibilityPlayerEnabled: StateFlow<Boolean> = playbackPreferences.accessibilityPlayerEnabled
    val controlsTimeoutSeconds: StateFlow<Int> = playbackPreferences.controlsTimeoutSeconds
    val showSearchSuggestions: StateFlow<Boolean> = playbackPreferences.showSearchSuggestions
    val showRelatedContent: StateFlow<Boolean> = playbackPreferences.showRelatedContent
    val showSubscriptionBadges: StateFlow<Boolean> = playbackPreferences.showSubscriptionBadges
    val sponsorBlockEnabled: StateFlow<Boolean> = playbackPreferences.sponsorBlockEnabled
    val sponsorBlockBehavior: StateFlow<SponsorSkipBehavior> = playbackPreferences.sponsorBlockBehavior
    val sponsorBlockCategories: StateFlow<Set<SponsorCategory>> = playbackPreferences.sponsorBlockCategories
    val autoCheckUpdates: StateFlow<Boolean> = playbackPreferences.autoCheckUpdates
    val lastUpdateCheckAtMs: StateFlow<Long> = playbackPreferences.lastUpdateCheckAtMs
    val lastKnownLatestVersion: StateFlow<String?> = playbackPreferences.lastKnownLatestVersion
    val feedMode: StateFlow<FeedMode> = playbackPreferences.feedMode
    val currentAppVersion: String get() = currentVersionProvider()
    val subscriptionStatuses: StateFlow<Map<String, SubscriptionChannelStatus>> = subscriptionBadgeTracker.statuses

    private val _updateState = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val updateState: StateFlow<AppUpdateState> = _updateState.asStateFlow()
    private var updateCheckJob: Job? = null

    private val _checkingSubscriptionUpdates = MutableStateFlow(false)
    val checkingSubscriptionUpdates: StateFlow<Boolean> = _checkingSubscriptionUpdates.asStateFlow()

    private val _subscriptionCheckMessage = MutableStateFlow<String?>(null)
    val subscriptionCheckMessage: StateFlow<String?> = _subscriptionCheckMessage.asStateFlow()

    private val _backupBusy = MutableStateFlow(false)
    val backupBusy: StateFlow<Boolean> = _backupBusy.asStateFlow()

    private val _backupStatusMessage = MutableStateFlow<String?>(null)
    val backupStatusMessage: StateFlow<String?> = _backupStatusMessage.asStateFlow()

    private val _backupErrorMessage = MutableStateFlow<String?>(null)
    val backupErrorMessage: StateFlow<String?> = _backupErrorMessage.asStateFlow()

    private val _backupErrorDetail = MutableStateFlow<UserFacingError?>(null)
    val backupErrorDetail: StateFlow<UserFacingError?> = _backupErrorDetail.asStateFlow()

    private val _pendingBackupImport = MutableStateFlow<HampVidBackupPayload?>(null)
    val pendingBackupImport: StateFlow<HampVidBackupPayload?> = _pendingBackupImport.asStateFlow()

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

    fun setAllowMobileDataDownloads(enabled: Boolean) {
        playbackPreferences.setAllowMobileDataDownloads(enabled)
        viewModelScope.launch {
            runCatching { downloadRepository.applyNetworkPolicyChange() }
        }
    }

    fun setMaxWifiDownloads(count: Int) {
        val prev = playbackPreferences.maxWifiDownloads.value
        playbackPreferences.setMaxWifiDownloads(count)
        if (playbackPreferences.maxWifiDownloads.value > prev) {
            viewModelScope.launch {
                runCatching { downloadRepository.applyNetworkPolicyChange() }
            }
        }
    }

    fun setMaxCellularDownloads(count: Int) {
        val prev = playbackPreferences.maxCellularDownloads.value
        playbackPreferences.setMaxCellularDownloads(count)
        if (playbackPreferences.maxCellularDownloads.value > prev) {
            viewModelScope.launch {
                runCatching { downloadRepository.applyNetworkPolicyChange() }
            }
        }
    }

    fun setDownloadSpeedLimitKbps(kbps: Int) {
        playbackPreferences.setDownloadSpeedLimitKbps(kbps)
    }

    fun setDataSaverMode(enabled: Boolean) {
        playbackPreferences.setDataSaverMode(enabled)
    }

    fun setThemeMode(mode: AppThemeMode) {
        playbackPreferences.setThemeMode(mode)
    }

    fun setDefaultOrientation(orientation: DefaultScreenOrientation) {
        playbackPreferences.setDefaultOrientation(orientation)
    }

    fun setAutoFullscreen(enabled: Boolean) {
        playbackPreferences.setAutoFullscreen(enabled)
    }

    fun setHoldSpeed(speed: Float) {
        playbackPreferences.setHoldSpeed(speed)
    }

    fun setSeekIntervalSeconds(seconds: Int) {
        playbackPreferences.setSeekIntervalSeconds(seconds)
    }

    fun setAccessibilityPlayerEnabled(enabled: Boolean) {
        playbackPreferences.setAccessibilityPlayerEnabled(enabled)
    }

    fun setControlsTimeoutSeconds(seconds: Int) {
        playbackPreferences.setControlsTimeoutSeconds(seconds)
    }

    fun setShowSearchSuggestions(enabled: Boolean) {
        playbackPreferences.setShowSearchSuggestions(enabled)
    }

    fun setShowRelatedContent(enabled: Boolean) {
        playbackPreferences.setShowRelatedContent(enabled)
    }

    fun setShowSubscriptionBadges(enabled: Boolean) {
        playbackPreferences.setShowSubscriptionBadges(enabled)
    }

    fun setSponsorBlockEnabled(enabled: Boolean) {
        playbackPreferences.setSponsorBlockEnabled(enabled)
    }

    fun setSponsorBlockBehavior(behavior: SponsorSkipBehavior) {
        playbackPreferences.setSponsorBlockBehavior(behavior)
    }

    fun setSponsorBlockCategoryEnabled(category: SponsorCategory, enabled: Boolean) {
        playbackPreferences.setSponsorBlockCategoryEnabled(category, enabled)
    }

    fun setAutoCheckUpdates(enabled: Boolean) {
        playbackPreferences.setAutoCheckUpdates(enabled)
    }

    fun setFeedMode(mode: FeedMode) {
        playbackPreferences.setFeedMode(mode)
    }

    fun resetFeedRecommendations() {
        playbackPreferences.resetFeedRecommendations()
    }

    fun checkForUpdates(force: Boolean = true) {
        if (!force && updateCheckJob?.isActive == true) return
        val now = clockMs()
        if (!force) {
            if (!playbackPreferences.autoCheckUpdates.value) return
            if (!AppUpdateLogic.canCheckAutomatically(playbackPreferences.lastUpdateCheckAtMs.value, now)) {
                return
            }
        }
        updateCheckJob?.cancel()
        _updateState.value = AppUpdateState.Checking
        updateCheckJob = viewModelScope.launch {
            val currentVer = currentVersionProvider()
            try {
                when (val result = releaseApi.fetchLatestRelease()) {
                    is GitHubReleaseFetchResult.Found -> {
                        val checkedAt = clockMs()
                        val rel = result.release
                        playbackPreferences.setLastUpdateCheck(checkedAt, rel.versionName)
                        _updateState.value = if (AppUpdateLogic.isNewerVersion(rel.versionName, currentVer)) {
                            AppUpdateState.UpdateAvailable(currentVer, rel, checkedAt)
                        } else {
                            AppUpdateState.UpToDate(currentVer, checkedAt)
                        }
                    }
                    is GitHubReleaseFetchResult.NoReleases -> {
                        val checkedAt = clockMs()
                        playbackPreferences.setLastUpdateCheck(checkedAt, currentVer)
                        _updateState.value = AppUpdateState.UpToDate(currentVer, checkedAt)
                    }
                    is GitHubReleaseFetchResult.Failed -> {
                        // Do not advance the 24h cooldown on transient errors so the user can retry.
                        _updateState.value = AppUpdateState.Error(
                            message = result.message,
                            errorDetail = result.errorDetail
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (err: Exception) {
                val mapped = AppErrorMapper.from(err, context = ErrorContext.APP_UPDATE)
                _updateState.value = AppUpdateState.Error(
                    message = mapped.message,
                    errorDetail = mapped
                )
            }
        }
    }

    fun markChannelSeen(channelId: String) {
        subscriptionBadgeTracker.markChannelSeen(channelId)
    }

    fun markAllSubscriptionsSeen() {
        subscriptionBadgeTracker.markAllSeen()
        _subscriptionCheckMessage.value = "All subscriptions marked seen."
    }

    fun checkSubscriptionsForNewVideos() {
        val repo = youTubeRepository ?: return
        if (_checkingSubscriptionUpdates.value) return
        val currentSubs = subscriptions.value
        if (currentSubs.isEmpty()) return
        viewModelScope.launch {
            _checkingSubscriptionUpdates.value = true
            _subscriptionCheckMessage.value = null
            try {
                val semaphore = Semaphore(4)
                val newCount = AtomicInteger(0)
                val failedCount = AtomicInteger(0)
                coroutineScope {
                    currentSubs.map { sub ->
                        async {
                            semaphore.withPermit {
                                val latest = try {
                                    repo.fetchLatestChannelVideo(sub.channelId)
                                } catch (e: CancellationException) {
                                    if (e is kotlinx.coroutines.TimeoutCancellationException) {
                                        failedCount.incrementAndGet()
                                        return@withPermit
                                    }
                                    throw e
                                } catch (_: Exception) {
                                    failedCount.incrementAndGet()
                                    return@withPermit
                                }
                                if (latest != null && subscriptions.value.any { it.channelId == sub.channelId }) {
                                    val beforeNew = subscriptionBadgeTracker.statuses.value[sub.channelId]?.hasNewVideo == true
                                    subscriptionBadgeTracker.recordObservedVideo(sub.channelId, latest.id, latest.title)
                                    val afterNew = subscriptionBadgeTracker.statuses.value[sub.channelId]?.hasNewVideo == true
                                    if (!beforeNew && afterNew) newCount.incrementAndGet()
                                }
                            }
                        }
                    }.awaitAll()
                }
                val found = newCount.get()
                val failed = failedCount.get()
                val totalUnread = subscriptionBadgeTracker.statuses.value.values.count { it.hasNewVideo }
                _subscriptionCheckMessage.value = when {
                    failed == currentSubs.size -> "Could not reach YouTube to check uploads."
                    found > 0 && failed > 0 -> "$found new upload${if (found == 1) "" else "s"} found ($failed channel${if (failed == 1) "" else "s"} failed)."
                    found > 0 -> "$found new upload${if (found == 1) "" else "s"} found."
                    failed > 0 -> "Checked ${currentSubs.size - failed} of ${currentSubs.size} channels ($failed failed)."
                    totalUnread > 0 -> "$totalUnread channel${if (totalUnread == 1) "" else "s"} with new uploads."
                    else -> "All subscribed channels checked — no new uploads."
                }
            } finally {
                _checkingSubscriptionUpdates.value = false
            }
        }
    }

    fun exportBackupToUri(context: Context, targetUri: Uri) {
        if (_backupBusy.value) return
        val appContext = context.applicationContext
        viewModelScope.launch {
            _backupBusy.value = true
            _backupStatusMessage.value = null
            _backupErrorMessage.value = null
            _backupErrorDetail.value = null
            runCatching {
                val payload = libraryRepository.buildBackupSnapshot()
                withContext(Dispatchers.IO) {
                    val encoded = LocalBackupCodec.encodeBackup(payload)
                    val out = appContext.contentResolver.openOutputStream(targetUri)
                        ?: error("Could not open destination file for writing.")
                    out.bufferedWriter(Charsets.UTF_8).use { it.write(encoded) }
                }
                payload
            }.onSuccess { payload ->
                _backupStatusMessage.value = "Exported ${payload.totalItemCount} items to backup."
            }.onFailure { err ->
                val mapped = AppErrorMapper.from(err, context = ErrorContext.BACKUP_EXPORT)
                _backupErrorMessage.value = mapped.message
                _backupErrorDetail.value = mapped
            }
            _backupBusy.value = false
        }
    }

    fun previewBackupImportFromUri(context: Context, sourceUri: Uri) {
        if (_backupBusy.value) return
        val appContext = context.applicationContext
        viewModelScope.launch {
            _backupBusy.value = true
            _backupStatusMessage.value = null
            _backupErrorMessage.value = null
            _backupErrorDetail.value = null
            runCatching {
                withContext(Dispatchers.IO) {
                    val input = appContext.contentResolver.openInputStream(sourceUri)
                        ?: error("Could not open selected backup file.")
                    val raw = input.use { stream ->
                        readBoundedUtf8(stream, LocalBackupCodec.MAX_BACKUP_BYTES)
                    }
                    LocalBackupCodec.decodeBackup(raw).getOrThrow()
                }
            }.onSuccess { payload ->
                _pendingBackupImport.value = payload
            }.onFailure { err ->
                val mapped = AppErrorMapper.from(err, context = ErrorContext.BACKUP_IMPORT)
                _backupErrorMessage.value = mapped.message
                _backupErrorDetail.value = mapped
            }
            _backupBusy.value = false
        }
    }

    private fun readBoundedUtf8(stream: java.io.InputStream, maxBytes: Int): String {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = stream.read(buf)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                error("Backup file is too large (max ${maxBytes / (1024 * 1024)} MB).")
            }
            out.write(buf, 0, read)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    fun confirmBackupImport() {
        val payload = _pendingBackupImport.value ?: return
        _pendingBackupImport.value = null
        if (_backupBusy.value) return
        viewModelScope.launch {
            _backupBusy.value = true
            _backupStatusMessage.value = null
            _backupErrorMessage.value = null
            _backupErrorDetail.value = null
            runCatching {
                libraryRepository.importBackupMerge(payload)
            }.onSuccess { summary ->
                val added = summary.playlistsMerged + summary.subscriptionsMerged +
                    summary.likesMerged + summary.dislikesMerged + summary.savesMerged + summary.historyMerged
                _backupStatusMessage.value = "Backup merged ($added new or updated entries)."
            }.onFailure { err ->
                val mapped = AppErrorMapper.from(err, context = ErrorContext.BACKUP_IMPORT)
                _backupErrorMessage.value = mapped.message
                _backupErrorDetail.value = mapped
            }
            _backupBusy.value = false
        }
    }

    fun dismissPendingBackupImport() {
        _pendingBackupImport.value = null
    }

    fun clearBackupMessages() {
        _backupStatusMessage.value = null
        _backupErrorMessage.value = null
        _backupErrorDetail.value = null
    }

    private val _clearAllState = MutableStateFlow<ClearAllDataState>(ClearAllDataState.Idle)
    val clearAllState: StateFlow<ClearAllDataState> = _clearAllState.asStateFlow()

    val history: StateFlow<List<HistoryEntity>> = libraryRepository.history
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val likedVideoIds: StateFlow<List<String>> = libraryRepository.likedVideoIds
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val dislikedVideoIds: StateFlow<Set<String>> = libraryRepository.dislikedVideoIds
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val savedVideoIds: StateFlow<List<String>> = libraryRepository.savedVideoIds
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val playlists: StateFlow<List<PlaylistModel>> = libraryRepository.playlists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val subscriptions: StateFlow<List<SubscriptionEntity>> = libraryRepository.subscriptions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val storageUsedMB: StateFlow<Double?> = downloadRepository.storageUsedMB
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val completedDownloadCount: StateFlow<Int> = downloadRepository.downloads
        .map { items -> items.count { it.status == "completed" } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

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

    fun flushPendingCloudHistory() {
        viewModelScope.launch {
            val uid = youTubeSyncRepository.authManager.currentFirebaseUid()?.takeIf { it.isNotBlank() }
                ?: return@launch
            if (!youTubeSyncRepository.authManager.isCloudMergeGateOpenFor(uid)) return@launch
            libraryRepository.flushPendingCloudHistoryMutations(
                activeUid = uid,
                ignoreBackoff = true
            )
        }
    }

    fun syncPendingUpdates() {
        viewModelScope.launch {
            val uid = youTubeSyncRepository.authManager.currentFirebaseUid()?.takeIf { it.isNotBlank() }
            if (uid != null && youTubeSyncRepository.authManager.isCloudMergeGateOpenFor(uid)) {
                libraryRepository.flushPendingCloudHistoryMutations(
                    activeUid = uid,
                    ignoreBackoff = true
                )
            }
            if (authState.value.hasYouTubeScope) {
                youTubeSyncRepository.syncAll()
            }
        }
    }

    fun signOut(
        clearSyncedLikes: Boolean = false,
        clearHistory: Boolean = false,
        clearDislikes: Boolean = false
    ) {
        viewModelScope.launch {
            youTubeSyncRepository.signOutAndClearRemoteCache(
                clearSyncedLikes = clearSyncedLikes,
                clearHistory = clearHistory,
                clearDislikes = clearDislikes
            )
        }
    }

    fun unsubscribe(channelId: String, name: String) {
        subscriptionBadgeTracker.removeChannel(channelId)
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
                youTubeSyncRepository.authManager.clearLastSyncedUid()
                downloadRepository.clearAllDownloads()
                libraryRepository.resetAllLocalData()
                subscriptionBadgeTracker.clearAll()
                _clearAllState.value = ClearAllDataState.Idle
                return@launch
            }
            val result = youTubeSyncRepository.clearAllCloudAndLocalData()
            result.onSuccess {
                youTubeSyncRepository.authManager.clearLastSyncedUid()
                downloadRepository.clearAllDownloads()
                libraryRepository.resetAllLocalData()
                subscriptionBadgeTracker.clearAll()
                _clearAllState.value = ClearAllDataState.Idle
            }.onFailure { err ->
                val mapped = AppErrorMapper.from(err, context = ErrorContext.CLOUD_SYNC)
                _clearAllState.value = ClearAllDataState.CloudDeleteFailed(
                    message = mapped.message,
                    errorDetail = mapped
                )
            }
        }
    }

    fun dismissClearAllFailure() {
        _clearAllState.value = ClearAllDataState.Idle
    }
}
