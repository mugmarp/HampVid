package com.hamp.vid.ui.player

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.hamp.vid.HampVidApplication
import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.db.OfflineExtrasCodec
import com.hamp.vid.data.db.OfflineVideoExtrasEntity
import com.hamp.vid.data.download.DownloadRepository
import com.hamp.vid.data.download.OfflineDownloadItem
import com.hamp.vid.data.AppErrorMapper
import com.hamp.vid.domain.CaptionCue
import com.hamp.vid.domain.CaptionTrack
import com.hamp.vid.domain.LiveComment
import com.hamp.vid.domain.DownloadComposerLogic
import com.hamp.vid.domain.DownloadFormat
import com.hamp.vid.domain.DownloadRequestSpec
import com.hamp.vid.domain.ErrorContext
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.domain.LiveVideoDetails
import com.hamp.vid.domain.ResolutionPurpose
import com.hamp.vid.domain.UserFacingError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Lightweight UI contract for [SaveOfflineComposerSheet] so it can be presented
 * from Home, Search, or the active player without initializing ExoPlayer.
 */
internal data class SaveOfflineSheetState(
    val videoId: String,
    val title: String,
    val channel: String,
    val thumbnail: String,
    val details: LiveVideoDetails? = null,
    val captionTracks: List<CaptionTrack> = emptyList(),
    val detailsLoading: Boolean = false,
    val downloadSourcesRefreshing: Boolean = false,
    val downloadSourcesError: String? = null,
    val downloadSourcesErrorDetail: UserFacingError? = null,
    val videoSourcesError: String? = null,
    val videoSourcesErrorDetail: UserFacingError? = null,
    val audioSourcesError: String? = null,
    val audioSourcesErrorDetail: UserFacingError? = null,
    val resolvingDownload: Boolean = false,
    val offlineOnly: Boolean = false
) {
    fun errorFor(format: DownloadFormat): String? =
        if (format == DownloadFormat.AUDIO) {
            audioSourcesError ?: downloadSourcesError.takeIf { videoSourcesError == null && audioSourcesErrorDetail == null && videoSourcesErrorDetail == null }
        } else {
            videoSourcesError ?: downloadSourcesError.takeIf { audioSourcesError == null && videoSourcesErrorDetail == null && audioSourcesErrorDetail == null }
        }

    fun errorDetailFor(format: DownloadFormat): UserFacingError? =
        if (format == DownloadFormat.AUDIO) {
            audioSourcesErrorDetail ?: downloadSourcesErrorDetail.takeIf { videoSourcesErrorDetail == null && audioSourcesError == null && videoSourcesError == null }
        } else {
            videoSourcesErrorDetail ?: downloadSourcesErrorDetail.takeIf { audioSourcesErrorDetail == null && videoSourcesError == null && audioSourcesError == null }
        }
}

internal fun PlayerUiState.toSaveOfflineSheetState(): SaveOfflineSheetState = SaveOfflineSheetState(
    videoId = videoId,
    title = title,
    channel = channel,
    thumbnail = thumbnail,
    details = details,
    captionTracks = captionTracks,
    detailsLoading = detailsLoading,
    downloadSourcesRefreshing = downloadSourcesRefreshing,
    downloadSourcesError = downloadSourcesError,
    downloadSourcesErrorDetail = downloadSourcesErrorDetail,
    videoSourcesError = videoSourcesError,
    videoSourcesErrorDetail = videoSourcesErrorDetail,
    audioSourcesError = audioSourcesError,
    audioSourcesErrorDetail = audioSourcesErrorDetail,
    resolvingDownload = resolvingDownload,
    offlineOnly = offlineOnly
)

/**
 * Shared background helper for caching offline comments and caption tracks
 * alongside a queued download from either the player or global feed sheet.
 */
internal fun cacheOfflineExtrasForDownload(
    details: LiveVideoDetails,
    spec: DownloadRequestSpec,
    youTubeRepository: YouTubeRepository,
    libraryRepository: LibraryRepository,
    downloadRepository: DownloadRepository,
    existingStateComments: List<LiveComment> = emptyList(),
    existingStateCommentCount: Long? = null,
    existingStateDisabled: Boolean = false,
    extraCaptionTracks: List<CaptionTrack> = emptyList(),
    clockMs: () -> Long = System::currentTimeMillis,
    onCaptionsWarning: ((String) -> Unit)? = null
) {
    val availableCaptionTracks = (extraCaptionTracks + details.captionTracks).distinctBy { it.id }
    downloadRepository.launchBackgroundTask {
        val existingRow = runCatching { libraryRepository.getOfflineExtras(details.id) }.getOrNull()

        var commentsToSave = existingStateComments
        var commentCount = existingStateCommentCount
        var commentsDisabled = existingStateDisabled
        if (spec.saveComments && commentsToSave.isEmpty() && !commentsDisabled && YOUTUBE_VIDEO_ID_REGEX.matches(details.id)) {
            runCatching { youTubeRepository.fetchYouTubeComments(details.id) }.onSuccess { resp ->
                commentsToSave = resp.items
                commentCount = resp.commentCount
                commentsDisabled = resp.disabled
            }
        }

        val tracksToFetch = if (spec.includeCaptions) {
            val selectedIds = spec.captionTrackIds.toSet()
            val explicit = if (selectedIds.isNotEmpty()) {
                availableCaptionTracks.filter { it.id in selectedIds }
                    .take(DownloadComposerLogic.MAX_SELECTED_CAPTION_TRACKS)
            } else {
                emptyList()
            }
            explicit.ifEmpty {
                listOfNotNull(OfflineExtrasCodec.selectPreferredOfflineCaptionTrack(availableCaptionTracks))
            }
        } else {
            emptyList()
        }

        val cuesMap = mutableMapOf<String, List<CaptionCue>>()
        tracksToFetch.forEach { track ->
            val cues = runCatching { youTubeRepository.loadCaptions(track) }.getOrNull()
            if (!cues.isNullOrEmpty()) {
                cuesMap[track.id] = cues
            }
        }
        if (spec.includeCaptions && tracksToFetch.isNotEmpty() && cuesMap.size < tracksToFetch.size) {
            val warning = if (cuesMap.isEmpty()) {
                "Video queued, but captions could not be cached offline."
            } else {
                "Video queued (${cuesMap.size}/${tracksToFetch.size} caption tracks cached)."
            }
            onCaptionsWarning?.invoke(warning)
        }

        val merged = DownloadComposerLogic.mergeOfflineExtras(
            existingCommentsJson = existingRow?.commentsJson,
            existingCommentCount = existingRow?.commentCount,
            existingCommentsDisabled = existingRow?.commentsDisabled ?: false,
            existingCaptionsJson = existingRow?.captionsJson,
            existingCaptionsLang = existingRow?.captionsLang,
            newComments = commentsToSave,
            newCommentCount = commentCount,
            newCommentsDisabled = commentsDisabled,
            saveComments = spec.saveComments,
            newCaptionTracks = tracksToFetch,
            newCaptionCues = cuesMap,
            includeCaptions = spec.includeCaptions
        )

        runCatching {
            libraryRepository.saveOfflineExtras(
                OfflineVideoExtrasEntity(
                    videoId = details.id,
                    title = details.title,
                    channel = details.channel,
                    channelId = details.channelId,
                    thumbnail = details.thumbnail,
                    description = details.description,
                    publishedAt = details.publishedAt,
                    views = details.views,
                    likes = details.likes,
                    duration = details.duration,
                    durationSeconds = details.durationSeconds,
                    commentsJson = merged.commentsJson,
                    commentCount = merged.commentCount,
                    commentsDisabled = merged.commentsDisabled,
                    captionsJson = merged.captionsJson,
                    captionsLang = merged.captionsLang,
                    updatedAt = clockMs()
                )
            )
        }
        if (merged.captions.tracks.isNotEmpty()) {
            runCatching { downloadRepository.markHasCaptions(details.id, true) }
        }
    }
}

internal data class DownloadFeedbackEvent(
    val message: String,
    val queuedDownload: Boolean = false,
    val errorDetail: UserFacingError? = null
)

/**
 * Standalone ViewModel for presenting [SaveOfflineComposerSheet] from Home/Search
 * without navigating to PlayerRoute or initializing ExoPlayer.
 */
internal const val PREFS_UI_PROMPTS = "hampvid_ui_prompts"
internal const val KEY_ASKED_POST_NOTIFICATIONS = "asked_post_notifications"

internal fun hasAskedNotificationPermission(context: Context): Boolean =
    context.applicationContext
        .getSharedPreferences(PREFS_UI_PROMPTS, Context.MODE_PRIVATE)
        .getBoolean(KEY_ASKED_POST_NOTIFICATIONS, false)

internal fun markNotificationPermissionAsked(context: Context) {
    context.applicationContext
        .getSharedPreferences(PREFS_UI_PROMPTS, Context.MODE_PRIVATE)
        .edit()
        .putBoolean(KEY_ASKED_POST_NOTIFICATIONS, true)
        .apply()
}

internal class SaveOfflineSheetViewModel(
    private val youTubeRepository: YouTubeRepository,
    private val libraryRepository: LibraryRepository,
    private val downloadRepository: DownloadRepository
) : ViewModel() {
    private val _sheetState = MutableStateFlow<SaveOfflineSheetState?>(null)
    val sheetState: StateFlow<SaveOfflineSheetState?> = _sheetState.asStateFlow()

    private val _feedbackEvent = MutableStateFlow<DownloadFeedbackEvent?>(null)
    val feedbackEvent: StateFlow<DownloadFeedbackEvent?> = _feedbackEvent.asStateFlow()

    val downloads: StateFlow<List<OfflineDownloadItem>> = downloadRepository.downloads

    private var fetchDetailsJob: Job? = null
    private var refreshJob: Job? = null
    private var activeRefreshFormat: DownloadFormat? = null
    private var pendingDownload: Pair<SaveOfflineSheetState, DownloadRequestSpec>? = null
    private var lastSubmittedSnapshot: SaveOfflineSheetState? = null
    private var preloadedCommentsVideoId: String? = null
    private var preloadedComments: List<LiveComment> = emptyList()
    private var preloadedCommentCount: Long? = null
    private var preloadedCommentsDisabled: Boolean = false

    fun open(
        video: LiveVideo,
        preloadedDetails: LiveVideoDetails? = null,
        preloadedCaptionTracks: List<CaptionTrack> = emptyList(),
        preloadedComments: List<LiveComment> = emptyList(),
        preloadedCommentCount: Long? = null,
        preloadedCommentsDisabled: Boolean = false
    ) {
        fetchDetailsJob?.cancel()
        refreshJob?.cancel()
        activeRefreshFormat = null
        val reusable = preloadedDetails?.takeIf {
            it.id == video.id && it.nativePlaybackCandidates.isNotEmpty()
        }
        val reusedCaptions = if (preloadedCaptionTracks.isNotEmpty()) {
            (preloadedCaptionTracks + reusable?.captionTracks.orEmpty()).distinctBy { it.id }
        } else {
            reusable?.captionTracks.orEmpty()
        }
        this.preloadedCommentsVideoId = video.id.takeIf { preloadedComments.isNotEmpty() || preloadedCommentsDisabled }
        this.preloadedComments = preloadedComments
        this.preloadedCommentCount = preloadedCommentCount
        this.preloadedCommentsDisabled = preloadedCommentsDisabled
        _sheetState.value = SaveOfflineSheetState(
            videoId = video.id,
            title = video.title,
            channel = video.channel,
            thumbnail = video.thumbnail,
            details = reusable,
            captionTracks = reusedCaptions,
            detailsLoading = reusable == null,
            downloadSourcesRefreshing = false,
            downloadSourcesError = null,
            downloadSourcesErrorDetail = null,
            videoSourcesError = null,
            videoSourcesErrorDetail = null,
            audioSourcesError = null,
            audioSourcesErrorDetail = null,
            resolvingDownload = false,
            offlineOnly = false
        )
        if (reusable == null) {
            fetchDetails(video.id, ResolutionPurpose.DOWNLOAD_VIDEO)
        }
    }

    private fun fetchDetails(videoId: String, purpose: ResolutionPurpose) {
        fetchDetailsJob?.cancel()
        val isAudio = purpose == ResolutionPurpose.DOWNLOAD_AUDIO
        fetchDetailsJob = viewModelScope.launch {
            try {
                val resolved = youTubeRepository.fetchYouTubeVideo(videoId, purpose)
                _sheetState.update { current ->
                    if (current?.videoId != videoId) return@update current
                    current.copy(
                        title = current.title.ifBlank { resolved.title },
                        channel = current.channel.ifBlank { resolved.channel },
                        thumbnail = current.thumbnail.ifBlank { resolved.thumbnail },
                        details = resolved,
                        captionTracks = resolved.captionTracks,
                        detailsLoading = false,
                        downloadSourcesError = null,
                        downloadSourcesErrorDetail = null,
                        videoSourcesError = if (isAudio) current.videoSourcesError else null,
                        videoSourcesErrorDetail = if (isAudio) current.videoSourcesErrorDetail else null,
                        audioSourcesError = if (isAudio) null else current.audioSourcesError,
                        audioSourcesErrorDetail = if (isAudio) null else current.audioSourcesErrorDetail
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (err: Exception) {
                val mapped = AppErrorMapper.from(err, context = ErrorContext.DOWNLOAD_FORMATS)
                _sheetState.update { current ->
                    if (current?.videoId != videoId) return@update current
                    current.copy(
                        detailsLoading = false,
                        downloadSourcesError = mapped.message,
                        downloadSourcesErrorDetail = mapped,
                        videoSourcesError = if (isAudio) current.videoSourcesError else mapped.message,
                        videoSourcesErrorDetail = if (isAudio) current.videoSourcesErrorDetail else mapped,
                        audioSourcesError = if (isAudio) mapped.message else current.audioSourcesError,
                        audioSourcesErrorDetail = if (isAudio) mapped else current.audioSourcesErrorDetail
                    )
                }
            }
        }
    }

    fun refreshSources(format: DownloadFormat) {
        val current = _sheetState.value ?: return
        val targetId = current.videoId
        if (refreshJob?.isActive == true && activeRefreshFormat == format) return
        refreshJob?.cancel()
        activeRefreshFormat = format
        val isAudio = format == DownloadFormat.AUDIO
        refreshJob = viewModelScope.launch {
            _sheetState.update { state ->
                if (state?.videoId != targetId) return@update state
                state.copy(
                    downloadSourcesRefreshing = true,
                    downloadSourcesError = null,
                    downloadSourcesErrorDetail = null,
                    videoSourcesError = if (isAudio) state.videoSourcesError else null,
                    videoSourcesErrorDetail = if (isAudio) state.videoSourcesErrorDetail else null,
                    audioSourcesError = if (isAudio) null else state.audioSourcesError,
                    audioSourcesErrorDetail = if (isAudio) null else state.audioSourcesErrorDetail
                )
            }
            val purpose = if (isAudio) {
                ResolutionPurpose.DOWNLOAD_AUDIO
            } else {
                ResolutionPurpose.DOWNLOAD_VIDEO
            }
            try {
                val refreshed = youTubeRepository.fetchYouTubeVideo(targetId, purpose, forceRefresh = true)
                _sheetState.update { state ->
                    if (state?.videoId != targetId) return@update state
                    val existing = state.details
                    val mergedCandidates = if (existing != null) {
                        (refreshed.nativePlaybackCandidates + existing.nativePlaybackCandidates)
                            .distinctBy { "${it.contentType}:${it.formatId}:${it.uri}" }
                    } else {
                        refreshed.nativePlaybackCandidates
                    }
                    val mergedDetails = (existing ?: refreshed).copy(
                        nativePlaybackCandidates = mergedCandidates,
                        captionTracks = refreshed.captionTracks.ifEmpty { existing?.captionTracks.orEmpty() }
                    )
                    state.copy(
                        title = state.title.ifBlank { mergedDetails.title },
                        channel = state.channel.ifBlank { mergedDetails.channel },
                        thumbnail = state.thumbnail.ifBlank { mergedDetails.thumbnail },
                        details = mergedDetails,
                        captionTracks = state.captionTracks.ifEmpty { mergedDetails.captionTracks },
                        detailsLoading = false,
                        downloadSourcesRefreshing = false,
                        downloadSourcesError = null,
                        downloadSourcesErrorDetail = null,
                        videoSourcesError = if (isAudio) state.videoSourcesError else null,
                        videoSourcesErrorDetail = if (isAudio) state.videoSourcesErrorDetail else null,
                        audioSourcesError = if (isAudio) null else state.audioSourcesError,
                        audioSourcesErrorDetail = if (isAudio) null else state.audioSourcesErrorDetail
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (err: Exception) {
                val mapped = AppErrorMapper.from(err, context = ErrorContext.DOWNLOAD_FORMATS)
                _sheetState.update { state ->
                    if (state?.videoId != targetId) return@update state
                    state.copy(
                        detailsLoading = false,
                        downloadSourcesRefreshing = false,
                        downloadSourcesError = mapped.message,
                        downloadSourcesErrorDetail = mapped,
                        videoSourcesError = if (isAudio) state.videoSourcesError else mapped.message,
                        videoSourcesErrorDetail = if (isAudio) state.videoSourcesErrorDetail else mapped,
                        audioSourcesError = if (isAudio) mapped.message else state.audioSourcesError,
                        audioSourcesErrorDetail = if (isAudio) mapped else state.audioSourcesErrorDetail
                    )
                }
            } finally {
                if (activeRefreshFormat == format) {
                    activeRefreshFormat = null
                }
            }
        }
    }

    fun snapshotAndDismiss() {
        lastSubmittedSnapshot = _sheetState.value
        dismiss()
    }

    fun dismiss() {
        fetchDetailsJob?.cancel()
        fetchDetailsJob = null
        refreshJob?.cancel()
        refreshJob = null
        activeRefreshFormat = null
        _sheetState.value = null
    }

    fun stagePendingDownloadSpec(spec: DownloadRequestSpec) {
        val snapshot = _sheetState.value ?: lastSubmittedSnapshot ?: return
        pendingDownload = snapshot to spec
    }

    fun consumePendingDownload(): Pair<SaveOfflineSheetState, DownloadRequestSpec>? {
        val item = pendingDownload
        pendingDownload = null
        return item
    }

    fun startDownload(spec: DownloadRequestSpec, explicitSnapshot: SaveOfflineSheetState? = null) {
        val snapshot = explicitSnapshot ?: _sheetState.value ?: lastSubmittedSnapshot ?: return
        if (explicitSnapshot == null) {
            lastSubmittedSnapshot = null
        }
        val targetId = snapshot.videoId
        viewModelScope.launch {
            val detailsResult = if (snapshot.details != null) {
                Result.success(snapshot.details)
            } else {
                runCatching {
                    val purpose = if (spec.format == DownloadFormat.AUDIO) {
                        ResolutionPurpose.DOWNLOAD_AUDIO
                    } else {
                        ResolutionPurpose.DOWNLOAD_VIDEO
                    }
                    youTubeRepository.fetchYouTubeVideo(targetId, purpose)
                }
            }
            val resolvedDetails = detailsResult.getOrElse { err ->
                val mapped = AppErrorMapper.from(err, context = ErrorContext.DOWNLOAD_ACTION)
                _feedbackEvent.value = DownloadFeedbackEvent(
                    message = mapped.message,
                    errorDetail = mapped
                )
                return@launch
            }
            downloadRepository.startDownload(resolvedDetails, spec)
                .onSuccess {
                    val reuseComments = preloadedCommentsVideoId == targetId
                    cacheOfflineExtrasForDownload(
                        details = resolvedDetails,
                        spec = spec,
                        youTubeRepository = youTubeRepository,
                        libraryRepository = libraryRepository,
                        downloadRepository = downloadRepository,
                        existingStateComments = if (reuseComments) preloadedComments else emptyList(),
                        existingStateCommentCount = if (reuseComments) preloadedCommentCount else null,
                        existingStateDisabled = if (reuseComments) preloadedCommentsDisabled else false,
                        extraCaptionTracks = snapshot.captionTracks,
                        onCaptionsWarning = { warning ->
                            _feedbackEvent.value = DownloadFeedbackEvent(message = warning)
                        }
                    )
                    _feedbackEvent.value = DownloadFeedbackEvent(
                        message = "Download queued: ${resolvedDetails.title.ifBlank { targetId }}",
                        queuedDownload = true
                    )
                }
                .onFailure { err ->
                    val mapped = AppErrorMapper.from(err, context = ErrorContext.DOWNLOAD_ACTION)
                    _feedbackEvent.value = DownloadFeedbackEvent(
                        message = mapped.message,
                        errorDetail = mapped
                    )
                }
        }
    }

    fun retryDownload(item: OfflineDownloadItem) {
        viewModelScope.launch {
            runCatching {
                downloadRepository.resumeOrRetryDownload(item)
                _feedbackEvent.value = DownloadFeedbackEvent(
                    message = "Retrying ${DownloadComposerLogic.formatDownloadBadge(item)}…"
                )
            }.onFailure { err ->
                val mapped = AppErrorMapper.from(err, context = ErrorContext.DOWNLOAD_ACTION)
                _feedbackEvent.value = DownloadFeedbackEvent(
                    message = mapped.message,
                    errorDetail = mapped
                )
            }
        }
    }

    fun removeDownloadFormat(item: OfflineDownloadItem) {
        viewModelScope.launch {
            runCatching {
                downloadRepository.removeDownload(item.fileName)
                val stillHasVideo = downloadRepository.downloads.value.any { it.videoId == item.videoId }
                if (!stillHasVideo) {
                    libraryRepository.deleteOfflineExtras(item.videoId)
                }
                _feedbackEvent.value = DownloadFeedbackEvent(
                    message = "Removed ${DownloadComposerLogic.formatDownloadBadge(item)}."
                )
            }.onFailure { err ->
                val mapped = AppErrorMapper.from(err, context = ErrorContext.DOWNLOAD_ACTION)
                _feedbackEvent.value = DownloadFeedbackEvent(
                    message = mapped.message,
                    errorDetail = mapped
                )
            }
        }
    }

    fun consumeFeedback() {
        _feedbackEvent.value = null
    }

    override fun onCleared() {
        fetchDetailsJob?.cancel()
        refreshJob?.cancel()
        super.onCleared()
    }
}

@Composable
internal fun GlobalSaveOfflineSheetHost(
    viewModel: SaveOfflineSheetViewModel,
    app: HampVidApplication
) {
    val sheetState by viewModel.sheetState.collectAsStateWithLifecycle()
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val allowMobileData by app.playbackPreferences.allowMobileDataDownloads.collectAsStateWithLifecycle()
    val speedLimitKbps by app.playbackPreferences.downloadSpeedLimitKbps.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        viewModel.consumePendingDownload()?.let { (snapshot, spec) ->
            viewModel.startDownload(spec, explicitSnapshot = snapshot)
        }
    }

    fun startDownloadWithNotificationCheck(spec: DownloadRequestSpec) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasAskedNotificationPermission(context) &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            markNotificationPermissionAsked(context)
            viewModel.stagePendingDownloadSpec(spec)
            viewModel.snapshotAndDismiss()
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.snapshotAndDismiss()
            viewModel.startDownload(spec)
        }
    }

    val activeState = sheetState ?: return
    val downloadsForVideo = remember(downloads, activeState.videoId) {
        downloads.filter { it.videoId == activeState.videoId }
    }
    SaveOfflineComposerSheet(
        state = activeState,
        downloadsForVideo = downloadsForVideo,
        allowMobileData = allowMobileData,
        speedLimitKbps = speedLimitKbps,
        onDismiss = { viewModel.dismiss() },
        onRefreshSources = { format -> viewModel.refreshSources(format) },
        onRetryFormat = { item ->
            viewModel.dismiss()
            viewModel.retryDownload(item)
        },
        onRemoveFormat = { item -> viewModel.removeDownloadFormat(item) },
        onSubmit = { spec -> startDownloadWithNotificationCheck(spec) }
    )
}
