package com.hamp.vid.playback

import android.content.Context
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.hamp.vid.data.cache.MediaPlaybackCache
import com.hamp.vid.domain.LiveState
import com.hamp.vid.domain.MediaSelection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import kotlin.math.abs

/**
 * Coordinates the shared [ExoPlayer] instance, background session lifecycle,
 * progress/buffer polling, stall recovery, and seeking across UI and service layers.
 *
 * All lifecycle flags are encapsulated behind intent-based methods so callers
 * (`MainActivity`, `PlayerScreen`, `HampVidPlaybackService`) cannot drift out of sync.
 */
@OptIn(UnstableApi::class)
object HampVidPlaybackHost {
    private val hostScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _runtimeState = MutableStateFlow(PlayerRuntimeSnapshot())
    val runtimeState: StateFlow<PlayerRuntimeSnapshot> = _runtimeState.asStateFlow()

    private val _playerFlow = MutableStateFlow<ExoPlayer?>(null)
    val playerFlow: StateFlow<ExoPlayer?> = _playerFlow.asStateFlow()

    private val _activeVideoIdFlow = MutableStateFlow<String?>(null)
    val activeVideoIdFlow: StateFlow<String?> = _activeVideoIdFlow.asStateFlow()

    var exoPlayer: ExoPlayer? = null
        private set
    var trackSelector: DefaultTrackSelector? = null
        private set
    var sessionPlayer: HampVidSessionPlayer? = null
        private set

    var shouldAutoPlay: Boolean = true
        private set
    var isInPipMode: Boolean = false
        private set

    private var boundViewModel: PlaybackSessionController? = null
    private var boundViewModelId: Int? = null
    private var boundAppContext: Context? = null

    private var observerJob: Job? = null
    private var sourceLoadJob: Job? = null
    private var progressTickJob: Job? = null
    private var stallWatchdogJob: Job? = null
    private var bufferCachePollJob: Job? = null

    private var useCompatibilityRenderer: Boolean = false
    private var loadedSourceSignature: String? = null
    private var loadedSessionNonce: Int = -1
    private var loadedVideoId: String? = null
    private var lastHandledSleepTimerNonce: Int = 0
    private var seekGraceUntilMs: Long = 0L
    private var pendingPostSeekTargetMs: Long = -1L
    private var pendingPostSeekUntilMs: Long = 0L
    private var wasPlayingBeforeLiveScrub: Boolean? = null
    @Volatile
    private var isUserScrubbing: Boolean = false

    private var trackSelectorMemory = PlaybackEngineController.TrackSelectorMemory()

    private var pausedByLifecycle: Boolean = false
    private var pendingRestorePositionMs: Long = 0L
    private var restorePending: Boolean = false
    private var isUiInForeground: Boolean = true
    private var isPlayerScreenVisible: Boolean = false
    private var canAutoEnterPip: Boolean = false
    private var pipDismissedPendingStop: Boolean = false
    private var keepAliveInBackground: Boolean = false

    private var onSessionPlayerUpdated: ((HampVidSessionPlayer) -> Unit)? = null
    private var onSeekBurstInvalidate: (() -> Unit)? = null
    private var onControlsReset: ((Int) -> Unit)? = null

    private var playerListener: Player.Listener? = null
    private var lastCommandFlags: Pair<Boolean, Boolean>? = null
    private var lastAppliedWakeMode: Int = -1
    private var lastCachedRangesKey: String? = null
    private var lastCachedRangesRefreshMs: Long = 0L

    internal fun setSessionPlayerCallback(callback: ((HampVidSessionPlayer) -> Unit)?) {
        onSessionPlayerUpdated = callback
    }

    fun registerUiHooks(
        onSeekBurstInvalidate: () -> Unit,
        onControlsReset: (Int) -> Unit
    ) {
        this.onSeekBurstInvalidate = onSeekBurstInvalidate
        this.onControlsReset = onControlsReset
    }

    fun clearUiHooks() {
        this.onSeekBurstInvalidate = null
        this.onControlsReset = null
    }

    fun setShouldAutoPlay(enabled: Boolean) {
        shouldAutoPlay = enabled
    }

    fun prepareForFreshPlayback(autoPlay: Boolean = true) {
        shouldAutoPlay = autoPlay
        pendingRestorePositionMs = 0L
        restorePending = false
    }

    fun requestRestoreAt(positionMs: Long) {
        pendingRestorePositionMs = positionMs.coerceAtLeast(0L)
        restorePending = true
    }

    fun setPlayerScreenVisible(visible: Boolean) {
        isPlayerScreenVisible = visible
        if (!visible) {
            canAutoEnterPip = false
        }
    }

    fun setCanAutoEnterPip(enabled: Boolean) {
        canAutoEnterPip = enabled
    }

    fun updatePipMode(entering: Boolean, updateDismissPending: Boolean = false) {
        isInPipMode = entering
        if (updateDismissPending) {
            pipDismissedPendingStop = !entering
        }
    }

    fun clearPipDismissedPendingStop() {
        pipDismissedPendingStop = false
    }

    fun onHostStart(context: Context, viewModel: PlaybackSessionController): ExoPlayer {
        isUiInForeground = true
        keepAliveInBackground = false
        return bindViewModel(context, viewModel)
    }

    fun onHostResume() {
        isUiInForeground = true
        pipDismissedPendingStop = false
        if (pausedByLifecycle) {
            pausedByLifecycle = false
            exoPlayer?.let { player ->
                if (!player.playWhenReady && shouldAutoPlay) {
                    player.play()
                }
            }
        }
    }

    fun onHostPause(
        isChangingConfigurations: Boolean,
        activityInPipMode: Boolean,
        backgroundEnabled: Boolean,
        viewModel: PlaybackSessionController
    ) {
        if (isChangingConfigurations) return
        isUiInForeground = false
        val player = exoPlayer ?: return
        val inPipOrTransition = activityInPipMode ||
            isInPipMode ||
            canAutoEnterPip
        val keepAudio = backgroundEnabled && (player.isPlaying || player.playWhenReady)
        val scrubbingWhilePlaying = wasPlayingBeforeLiveScrub == true
        val wasAutoPlay = shouldAutoPlay || player.playWhenReady || scrubbingWhilePlaying
        val snapPos = snapshotCurrentPosition()
        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L }
            ?: _runtimeState.value.durationMs
        if (dur > 0L && !player.isCurrentMediaItemLive) {
            viewModel.flushProgress(snapPos, dur)
        }
        viewModel.savePlaybackSnapshot(positionMs = snapPos, autoPlay = wasAutoPlay)
        if (!inPipOrTransition && !keepAudio) {
            if (wasAutoPlay && (player.playWhenReady || scrubbingWhilePlaying)) {
                pausedByLifecycle = true
            }
            if (scrubbingWhilePlaying) {
                isUserScrubbing = false
                wasPlayingBeforeLiveScrub = null
            }
            if (player.isPlaying || player.playWhenReady) {
                player.pause()
            }
        } else if (scrubbingWhilePlaying) {
            // Avoid leaving scrub state stuck paused when background audio or PiP continues.
            isUserScrubbing = false
            wasPlayingBeforeLiveScrub = null
            if (wasAutoPlay && !player.playWhenReady) {
                player.play()
            }
        }
    }

    /**
     * Handles host `ON_STOP`. Returns `true` when playback stays alive in the background.
     */
    fun onHostStop(
        isChangingConfigurations: Boolean,
        isInteractive: Boolean,
        backgroundEnabled: Boolean,
        alwaysStopServiceOnSuspend: Boolean = false,
        onStopService: () -> Unit
    ): Boolean {
        if (isChangingConfigurations) return keepAliveInBackground
        isUiInForeground = false
        val player = exoPlayer
        val dismissedFromPip = pipDismissedPendingStop && isInteractive
        val activePlayback = player != null && (player.isPlaying || player.playWhenReady)
        val stayAlive = !dismissedFromPip && backgroundEnabled && activePlayback
        if (stayAlive) {
            keepAliveInBackground = true
        } else {
            pipDismissedPendingStop = false
            pauseAndSuspendForStop(forceAutoPlayOff = dismissedFromPip)
            if (alwaysStopServiceOnSuspend || dismissedFromPip || isInteractive || !backgroundEnabled) {
                onStopService()
            }
        }
        return stayAlive
    }

    fun togglePlayPause(context: Context, viewModel: PlaybackSessionController) {
        val player = exoPlayer ?: bindViewModel(context, viewModel)
        if (player.isPlaying) {
            shouldAutoPlay = false
            player.pause()
        } else {
            if (player.playbackState == Player.STATE_ENDED) {
                player.seekTo(0L)
            }
            shouldAutoPlay = true
            player.play()
        }
    }

    fun pauseForExternalPlayer() {
        shouldAutoPlay = false
        exoPlayer?.pause()
    }

    fun retryPlayback(viewModel: PlaybackSessionController) {
        shouldAutoPlay = true
        exoPlayer?.playWhenReady = true
        viewModel.retryDetails()
    }

    fun closeSession(viewModel: PlaybackSessionController?, onStopService: () -> Unit) {
        if (viewModel != null) {
            val dur = _runtimeState.value.durationMs
            val pos = snapshotCurrentPosition()
            if (dur > 0L) {
                viewModel.flushProgress(pos, dur)
            }
        }
        releaseAll()
        onStopService()
    }

    fun bindViewModel(
        context: Context,
        viewModel: PlaybackSessionController
    ): ExoPlayer {
        val appCtx = context.applicationContext
        val vmId = System.identityHashCode(viewModel)
        boundAppContext = appCtx

        val engineWasAbsent = exoPlayer == null
        val curState = viewModel.currentPlaybackState
        if (boundViewModelId != vmId) {
            boundViewModel = viewModel
            boundViewModelId = vmId
            loadedSourceSignature = null
            loadedSessionNonce = curState.playbackSessionNonce
            loadedVideoId = curState.videoId
            lastHandledSleepTimerNonce = curState.sleepTimerExpiredNonce
            useCompatibilityRenderer = false
            shouldAutoPlay = viewModel.savedAutoPlay
            pendingRestorePositionMs = viewModel.savedPositionMs
            restorePending = viewModel.savedPositionMs > 0L
            pausedByLifecycle = false
            _runtimeState.value = PlayerRuntimeSnapshot(
                positionMs = viewModel.savedPositionMs,
                hasVideoTrack = !isLikelyAudioOnlyUri(curState.localUri),
                useCompatibilityRenderer = false
            )
        } else if (engineWasAbsent) {
            shouldAutoPlay = viewModel.savedAutoPlay
            pendingRestorePositionMs = viewModel.savedPositionMs
            restorePending = viewModel.savedPositionMs > 0L
            pausedByLifecycle = false
        }

        val player = ensureEngine(appCtx, curState, forceCompat = useCompatibilityRenderer)
        _activeVideoIdFlow.value = curState.videoId
        startStateCollection(appCtx, viewModel)
        return player
    }

    fun ensureEngineForService(context: Context): HampVidSessionPlayer {
        val appCtx = context.applicationContext
        val existingSession = sessionPlayer
        if (existingSession != null && exoPlayer != null) {
            return existingSession
        }
        val state = boundViewModel?.currentPlaybackState
        ensureEngine(appCtx, state, forceCompat = useCompatibilityRenderer)
        return requireNotNull(sessionPlayer)
    }

    private fun ensureEngine(
        appCtx: Context,
        state: PlaybackHostState?,
        forceCompat: Boolean
    ): ExoPlayer {
        val current = exoPlayer
        if (current != null && useCompatibilityRenderer == forceCompat && sessionPlayer != null) {
            return current
        }

        releaseEngineOnly()
        useCompatibilityRenderer = forceCompat

        val bundle = PlaybackEngineController.createEngine(
            appCtx = appCtx,
            state = state,
            forceCompat = forceCompat,
            shouldAutoPlay = shouldAutoPlay
        )
        val player = bundle.exoPlayer
        lastAppliedWakeMode = bundle.initialWakeMode

        val listener = createPlayerListener(player)
        player.addListener(listener)

        val wrapper = HampVidSessionPlayer(
            delegatePlayer = player,
            canSkipPrevious = { boundViewModel?.currentPlaybackState?.hasPrevious == true },
            canSkipNext = { boundViewModel?.currentPlaybackState?.hasNext == true },
            onSkipPrevious = {
                boundViewModel?.let { vm ->
                    prepareForFreshPlayback(autoPlay = true)
                    vm.playPrevious()
                }
            },
            onSkipNext = {
                boundViewModel?.let { vm ->
                    prepareForFreshPlayback(autoPlay = true)
                    vm.playNext()
                }
            }
        )

        exoPlayer = player
        trackSelector = bundle.trackSelector
        playerListener = listener
        sessionPlayer = wrapper
        loadedSourceSignature = null
        _playerFlow.value = player
        _runtimeState.update { it.copy(useCompatibilityRenderer = forceCompat) }
        onSessionPlayerUpdated?.invoke(wrapper)
        return player
    }

    private fun createPlayerListener(player: ExoPlayer): Player.Listener = object : Player.Listener {
        override fun onIsPlayingChanged(playing: Boolean) {
            _runtimeState.update { it.copy(isPlaying = playing) }
            if (playing) {
                startProgressLoop()
                stopStallWatchdog()
            } else {
                stopProgressLoop()
                maybeStartStallWatchdog()
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady) {
                pausedByLifecycle = false
                shouldAutoPlay = true
                maybeStartStallWatchdog()
            } else {
                val externalPause =
                    reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS ||
                        reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY
                // Keep shouldAutoPlay intact during temporary live-preview scrub pauses so
                // finishUserScrub resumes playback when the user releases the seekbar, unless
                // an external interruption (e.g., audio focus loss / unplug) paused playback.
                if (externalPause) {
                    wasPlayingBeforeLiveScrub = null
                    shouldAutoPlay = false
                } else if (!pausedByLifecycle && wasPlayingBeforeLiveScrub == null) {
                    shouldAutoPlay = false
                }
                stopStallWatchdog()
            }
        }

        override fun onRenderedFirstFrame() {
            val audioOnly = boundViewModel?.currentPlaybackState?.audioOnlyMode == true
            _runtimeState.update {
                it.copy(
                    posterVisible = false,
                    hasVideoTrack = if (audioOnly) it.hasVideoTrack else true
                )
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                val audioOnly = boundViewModel?.currentPlaybackState?.audioOnlyMode == true
                _runtimeState.update {
                    it.copy(
                        videoWidth = videoSize.width,
                        videoHeight = videoSize.height,
                        hasVideoTrack = if (audioOnly) it.hasVideoTrack else true
                    )
                }
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            val vm = boundViewModel ?: return
            val videoGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
            val hasAnyVideoTrack = videoGroups.any { grp -> grp.length > 0 }
            val activeFormat = videoGroups
                .firstOrNull { it.isSelected }
                ?.let { grp ->
                    (0 until grp.length)
                        .firstOrNull { grp.isTrackSelected(it) }
                        ?.let { idx -> grp.getTrackFormat(idx) }
                }
            val currentSizeMissing = _runtimeState.value.videoWidth <= 0
            if (currentSizeMissing && activeFormat != null && activeFormat.width > 0 && activeFormat.height > 0) {
                _runtimeState.update {
                    it.copy(videoWidth = activeFormat.width, videoHeight = activeFormat.height)
                }
            }
            val curState = vm.currentPlaybackState
            if (tracks.groups.isNotEmpty() && !curState.audioOnlyMode) {
                val uriAudioOnly = isLikelyAudioOnlyUri(curState.localUri)
                _runtimeState.update {
                    it.copy(hasVideoTrack = hasAnyVideoTrack && !uriAudioOnly)
                }
            }
            val activeHeight = MediaSelection.effectiveResolutionTier(
                width = activeFormat?.width,
                height = activeFormat?.height
            )
            val supportedHeights = videoGroups.flatMap { grp ->
                (0 until grp.length).mapNotNull { idx ->
                    if (grp.isTrackSupported(idx)) {
                        val fmt = grp.getTrackFormat(idx)
                        MediaSelection.effectiveResolutionTier(fmt.width, fmt.height)
                            ?: fmt.height.takeIf { it > 0 }
                    } else null
                }
            }
            vm.onAvailableVideoTracksChanged(supportedHeights)
            vm.onActiveVideoTrackChanged(activeHeight)
            applyTrackSelectorParameters(vm.currentPlaybackState)
            _runtimeState.update { it.copy(tracksGeneration = it.tracksGeneration + 1) }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            val rawPos = newPosition.positionMs.coerceAtLeast(0L)
            val pos = resolveSettledPosition(rawPos)
            val buf = player.bufferedPosition.coerceAtLeast(pos)
            _runtimeState.update { it.copy(positionMs = pos, bufferedPositionMs = buf) }
            refreshCachedRangesAsync(force = true)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val buffering = playbackState == Player.STATE_BUFFERING
            val ended = playbackState == Player.STATE_ENDED
            val curPos = player.currentPosition.coerceAtLeast(0L)
            val curBuf = player.bufferedPosition.coerceAtLeast(curPos)
            _runtimeState.update {
                it.copy(
                    isBuffering = buffering,
                    isEnded = ended,
                    bufferedPositionMs = curBuf
                )
            }

            if (buffering) {
                maybeStartStallWatchdog()
                startBufferCachePollLoop()
            } else {
                stopStallWatchdog()
                stopBufferCachePollLoop()
                if (playbackState == Player.STATE_READY) {
                    refreshCachedRangesAsync(force = true)
                }
            }

            if (ended) {
                onSeekBurstInvalidate?.invoke()
                val vm = boundViewModel
                val curState = vm?.currentPlaybackState
                val shouldAutoAdvanceDirect = isInPipMode || !isPlayerScreenVisible || (!isUiInForeground && keepAliveInBackground)
                if (shouldAutoAdvanceDirect &&
                    vm != null && curState != null &&
                    curState.autoplayNextEnabled && curState.hasNext
                ) {
                    prepareForFreshPlayback(autoPlay = true)
                    vm.playNext()
                }
            }

            if (playbackState == Player.STATE_READY) {
                val rawDuration = player.duration
                val validDuration = if (rawDuration != C.TIME_UNSET && rawDuration > 0L) rawDuration else 0L
                val restoredPos: Long? = if (restorePending && !player.isCurrentMediaItemLive) {
                    val target = if (validDuration > 0L) {
                        pendingRestorePositionMs.coerceIn(0L, (validDuration - 100L).coerceAtLeast(0L))
                    } else {
                        pendingRestorePositionMs.coerceAtLeast(0L)
                    }
                    player.seekTo(target)
                    restorePending = false
                    target
                } else {
                    if (restorePending) restorePending = false
                    val historyTarget = if (!player.isCurrentMediaItemLive && validDuration > 0L) {
                        boundViewModel?.resolveHistoryResumePositionMs(validDuration)
                    } else null
                    if (historyTarget != null && historyTarget > 0L && curPos < 2_500L) {
                        seekGraceUntilMs = SystemClock.elapsedRealtime() + 6_000L
                        player.seekTo(historyTarget)
                        boundViewModel?.markHistoryResumed(historyTarget)
                        historyTarget
                    } else {
                        null
                    }
                }
                val finalPos = resolveSettledPosition(restoredPos ?: player.currentPosition.coerceAtLeast(0L))
                _runtimeState.update { cur ->
                    cur.copy(
                        durationMs = validDuration,
                        positionMs = finalPos,
                        bufferedPositionMs = player.bufferedPosition.coerceAtLeast(finalPos)
                    )
                }
                boundViewModel?.currentPlaybackState?.playbackSpeed?.let { speed ->
                    player.setPlaybackSpeed(speed)
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            stopStallWatchdog()
            val pos = player.currentPosition
            if (pos > 0L && !player.isCurrentMediaItemLive) {
                requestRestoreAt(pos)
            }
            _runtimeState.update { it.copy(isPlaying = false, isBuffering = false) }
            val vm = boundViewModel ?: return
            val beforeFirstFrame = _runtimeState.value.posterVisible
            if (!useCompatibilityRenderer && PlaybackEngineController.isVideoRendererOrCodecError(error, beforeFirstFrame)) {
                vm.switchToSafeAvcFallback(alreadyUsingCompatibilityRenderer = false)
                val appCtx = boundAppContext
                if (appCtx != null) {
                    val latest = vm.currentPlaybackState
                    val rebuilt = ensureEngine(appCtx, latest, forceCompat = true)
                    triggerSourceLoad(appCtx, vm, rebuilt, latest)
                }
                return
            }
            val chainedDetail = generateSequence<Throwable>(error) { it.cause }
                .mapNotNull { it.message?.takeIf { m -> m.isNotBlank() } }
                .joinToString(" | ")
                .ifBlank { error.errorCodeName }
            vm.onPlaybackFailed(chainedDetail)
        }
    }

    private fun startProgressLoop() {
        if (progressTickJob?.isActive == true) return
        progressTickJob = hostScope.launch {
            while (isActive) {
                val player = exoPlayer ?: break
                if (!player.isPlaying) break
                val rawPos = player.currentPosition.coerceAtLeast(0L)
                val pos = resolveSettledPosition(rawPos)
                val buf = player.bufferedPosition.coerceAtLeast(pos)
                val rawDur = player.duration
                val dur = if (rawDur != C.TIME_UNSET && rawDur > 0L) rawDur else 0L
                _runtimeState.update { cur ->
                    cur.copy(
                        positionMs = pos,
                        bufferedPositionMs = buf,
                        durationMs = if (dur > 0L) dur else cur.durationMs
                    )
                }
                if (dur > 0L && !player.isCurrentMediaItemLive) {
                    boundViewModel?.recordProgress(pos, dur)
                    boundViewModel?.maybePrefetchNext(pos, dur)
                    val sponsorTarget = boundViewModel?.onPlaybackPositionForSponsorBlock(
                        positionMs = pos,
                        durationMs = dur,
                        isScrubbing = isUserScrubbing,
                        isPlaying = true
                    )
                    if (sponsorTarget != null) {
                        performUserSeek(sponsorTarget, fastKeyFrame = false)
                    }
                }
                refreshCachedRangesAsync(force = false)
                delay(250L)
            }
        }
    }

    private fun startBufferCachePollLoop() {
        if (bufferCachePollJob?.isActive == true) return
        bufferCachePollJob = hostScope.launch {
            while (isActive) {
                val player = exoPlayer ?: break
                if (player.playbackState != Player.STATE_BUFFERING) break
                refreshCachedRangesAsync(force = false)
                delay(1_500L)
            }
        }
    }

    private fun stopBufferCachePollLoop() {
        bufferCachePollJob?.cancel()
        bufferCachePollJob = null
    }

    private fun refreshCachedRangesAsync(force: Boolean) {
        val activeState = boundViewModel?.currentPlaybackState ?: return
        val appCtx = boundAppContext ?: return
        if (activeState.offlineOnly) {
            if (_runtimeState.value.cachedRanges.isNotEmpty()) {
                _runtimeState.update { it.copy(cachedRanges = emptyList()) }
            }
            return
        }
        val selectedVideoTrackItag = exoPlayer?.currentTracks?.groups
            ?.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
            ?.let { grp ->
                (0 until grp.length)
                    .firstOrNull { grp.isTrackSelected(it) }
                    ?.let { idx -> grp.getTrackFormat(idx).id }
            }
            ?.takeIf { it.isNotBlank() && it.all(Char::isDigit) }
        val preferredItag = selectedVideoTrackItag ?: activeState.activeSource?.let { src ->
            src.formatId?.takeIf { it.isNotBlank() && it.all(Char::isDigit) }
                ?: runCatching { src.uri.toUri().getQueryParameter("itag") }.getOrNull()
        }
        val cacheKeyTag = "${activeState.videoId}:${preferredItag.orEmpty()}"
        val nowElapsed = SystemClock.elapsedRealtime()
        if (!force && lastCachedRangesKey == cacheKeyTag && nowElapsed - lastCachedRangesRefreshMs < 2_000L) {
            return
        }
        lastCachedRangesKey = cacheKeyTag
        lastCachedRangesRefreshMs = nowElapsed
        val videoIdForQuery = activeState.videoId
        hostScope.launch {
            val ranges = withContext(Dispatchers.IO) {
                val cache = MediaPlaybackCache.getCache(appCtx)
                MediaPlaybackCache.getCachedRangesForVideo(
                    cache = cache,
                    videoId = videoIdForQuery,
                    preferredItag = preferredItag
                )
            }
            if (lastCachedRangesKey == cacheKeyTag && _runtimeState.value.cachedRanges != ranges) {
                _runtimeState.update { it.copy(cachedRanges = ranges) }
            }
        }
    }

    private fun stopProgressLoop() {
        progressTickJob?.cancel()
        progressTickJob = null
    }

    // Runs inside hostScope so stall recovery also heals frozen streams while in background or PiP
    private fun maybeStartStallWatchdog() {
        val player = exoPlayer ?: return
        val vm = boundViewModel ?: return
        val state = vm.currentPlaybackState
        val snap = _runtimeState.value
        if (state.activeSource == null || !snap.isBuffering || !shouldAutoPlay || state.offlineOnly) {
            return
        }
        if (stallWatchdogJob?.isActive == true) return

        stallWatchdogJob = hostScope.launch {
            var lastPosMs = player.currentPosition.coerceAtLeast(0L)
            var lastBufferedMs = player.bufferedPosition.coerceAtLeast(lastPosMs)
            var stalledIdleMs = 0L
            var totalBufferingWaitMs = 0L
            val pollIntervalMs = 2_000L

            while (isActive && _runtimeState.value.isBuffering && shouldAutoPlay && exoPlayer === player) {
                delay(pollIntervalMs)
                val curVm = boundViewModel ?: break
                val latestState = curVm.currentPlaybackState
                if (latestState.offlineOnly || latestState.activeSource == null) break
                val curPosMs = player.currentPosition.coerceAtLeast(0L)
                val curBufMs = player.bufferedPosition.coerceAtLeast(curPosMs)
                _runtimeState.update { it.copy(bufferedPositionMs = curBufMs) }
                if (player.isPlaying) {
                    stalledIdleMs = 0L
                    totalBufferingWaitMs = 0L
                    lastPosMs = curPosMs
                    lastBufferedMs = curBufMs
                    continue
                }
                if (SystemClock.elapsedRealtime() < seekGraceUntilMs) {
                    stalledIdleMs = 0L
                    lastPosMs = curPosMs
                    lastBufferedMs = curBufMs
                    continue
                }
                totalBufferingWaitMs += pollIntervalMs
                val meaningfulProgress = curPosMs > lastPosMs + 250L || curBufMs > lastBufferedMs + 1_500L
                if (meaningfulProgress) {
                    stalledIdleMs = 0L
                    lastPosMs = curPosMs
                    lastBufferedMs = curBufMs
                } else {
                    stalledIdleMs += pollIntervalMs
                }
                val posterStillVisible = _runtimeState.value.posterVisible
                val stallThresholdMs = if (posterStillVisible) 12_000L else 16_000L
                val trickleCapMs = if (posterStillVisible) 24_000L else 32_000L
                if (stalledIdleMs >= stallThresholdMs || totalBufferingWaitMs >= trickleCapMs) {
                    val beforeCandidateIdx = curVm.currentPlaybackState.candidateIndex
                    val switched = curVm.onPlaybackStalled()
                    val afterCandidateIdx = curVm.currentPlaybackState.candidateIndex
                    if (switched && afterCandidateIdx != beforeCandidateIdx && curPosMs > 0L && !player.isCurrentMediaItemLive) {
                        requestRestoreAt(curPosMs)
                    }
                    stalledIdleMs = 0L
                    totalBufferingWaitMs = 0L
                    lastPosMs = curPosMs
                    lastBufferedMs = curBufMs
                }
            }
        }
    }

    private fun stopStallWatchdog() {
        stallWatchdogJob?.cancel()
        stallWatchdogJob = null
    }

    private fun startStateCollection(appCtx: Context, viewModel: PlaybackSessionController) {
        observerJob?.cancel()
        observerJob = hostScope.launch {
            viewModel.playbackStateFlow.collect { state ->
                val player = exoPlayer ?: return@collect

                if (state.playbackSessionNonce != loadedSessionNonce || state.videoId != loadedVideoId) {
                    loadedSessionNonce = state.playbackSessionNonce
                    loadedVideoId = state.videoId
                    loadedSourceSignature = null
                    useCompatibilityRenderer = false
                    pendingPostSeekTargetMs = -1L
                    pendingPostSeekUntilMs = 0L
                    wasPlayingBeforeLiveScrub = null
                    isUserScrubbing = false
                    stopStallWatchdog()
                    val snapshotPos = viewModel.savedPositionMs
                    pendingRestorePositionMs = snapshotPos
                    restorePending = snapshotPos > 0L
                    shouldAutoPlay = viewModel.savedAutoPlay
                    pausedByLifecycle = false
                    _runtimeState.value = PlayerRuntimeSnapshot(
                        positionMs = snapshotPos,
                        isBuffering = !state.offlineOnly,
                        posterVisible = true,
                        hasVideoTrack = !isLikelyAudioOnlyUri(state.localUri),
                        useCompatibilityRenderer = false
                    )
                    onControlsReset?.invoke(state.playbackSessionNonce)
                }

                _activeVideoIdFlow.value = state.videoId
                player.playlistMetadata = PlaybackEngineController.buildMetadata(state)

                if (state.sleepTimerExpiredNonce > lastHandledSleepTimerNonce) {
                    lastHandledSleepTimerNonce = state.sleepTimerExpiredNonce
                    shouldAutoPlay = false
                    pausedByLifecycle = false
                    if (player.isPlaying || player.playWhenReady) {
                        player.pause()
                    }
                }

                val cmdFlags = state.hasPrevious to state.hasNext
                if (cmdFlags != lastCommandFlags) {
                    lastCommandFlags = cmdFlags
                    sessionPlayer?.notifyCommandsChanged()
                }

                val activeSource = state.activeSource
                if (activeSource == null) {
                    if (player.mediaItemCount > 0 || loadedSourceSignature != null) {
                        sourceLoadJob?.cancel()
                        stopStallWatchdog()
                        player.stop()
                        player.clearMediaItems()
                        loadedSourceSignature = null
                    }
                    return@collect
                }

                val desiredWakeMode = if (state.offlineOnly) C.WAKE_MODE_LOCAL else C.WAKE_MODE_NETWORK
                if (lastAppliedWakeMode != desiredWakeMode) {
                    player.setWakeMode(desiredWakeMode)
                    lastAppliedWakeMode = desiredWakeMode
                }

                applyTrackSelectorParameters(state)
                if (player.playbackParameters.speed != state.playbackSpeed) {
                    player.setPlaybackSpeed(state.playbackSpeed)
                }

                val sig = PlaybackEngineController.buildSourceSignature(state, activeSource, useCompatibilityRenderer)
                if (sig != loadedSourceSignature) {
                    triggerSourceLoad(appCtx, viewModel, player, state)
                }
            }
        }
    }

    private fun triggerSourceLoad(
        appCtx: Context,
        viewModel: PlaybackSessionController,
        player: ExoPlayer,
        state: PlaybackHostState
    ) {
        val activeSource = state.activeSource ?: return
        if (!state.offlineOnly && !MediaSelection.isFreshRemoteSource(activeSource)) {
            viewModel.retryDetails(force = false)
            return
        }
        val sig = PlaybackEngineController.buildSourceSignature(state, activeSource, useCompatibilityRenderer)
        val sameVideoReload = loadedVideoId == state.videoId &&
            loadedSessionNonce == state.playbackSessionNonce &&
            loadedSourceSignature != null
        loadedSourceSignature = sig

        sourceLoadJob?.cancel()
        sourceLoadJob = hostScope.launch {
            try {
                val hadMediaLoaded = player.mediaItemCount > 0 && sameVideoReload
                val isLiveStream = state.isLiveStream
                val rawPlayerDuration = if (sameVideoReload) {
                    player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: _runtimeState.value.durationMs
                } else {
                    0L
                }
                val rawStartMs = when {
                    isLiveStream -> 0L
                    restorePending -> pendingRestorePositionMs.coerceAtLeast(0L)
                    hadMediaLoaded && player.playbackState != Player.STATE_ENDED && player.currentPosition > 500L ->
                        player.currentPosition.coerceAtLeast(0L)
                    else -> 0L
                }
                val startPositionMs = if (!isLiveStream && rawPlayerDuration > 1_500L && rawStartMs >= rawPlayerDuration - 500L) {
                    (rawPlayerDuration - 1_500L).coerceAtLeast(0L)
                } else {
                    rawStartMs
                }
                _runtimeState.update { cur ->
                    cur.copy(
                        positionMs = if (startPositionMs > 0L) startPositionMs else cur.positionMs,
                        isEnded = false,
                        posterVisible = !hadMediaLoaded || cur.posterVisible,
                        hasVideoTrack = !isLikelyAudioOnlyUri(state.localUri),
                        isBuffering = true
                    )
                }

                val buildResult = PlaybackEngineController.buildMediaSource(
                    appCtx = appCtx,
                    callFactory = viewModel.streamingCallFactory,
                    state = state,
                    activeSource = activeSource,
                    isLiveStream = isLiveStream
                )
                if (exoPlayer !== player) {
                    if (loadedSourceSignature == sig) loadedSourceSignature = null
                    return@launch
                }
                when (buildResult) {
                    is PlaybackEngineController.MediaSourceBuildResult.Success -> {
                        restorePending = false
                        if (startPositionMs > 0L) {
                            player.setMediaSource(buildResult.mediaSource, startPositionMs)
                        } else {
                            player.setMediaSource(buildResult.mediaSource)
                        }
                        player.playWhenReady = shouldAutoPlay
                        player.prepare()
                        sessionPlayer?.notifyCommandsChanged()
                    }
                    is PlaybackEngineController.MediaSourceBuildResult.Failure -> {
                        if (loadedSourceSignature == sig) loadedSourceSignature = null
                        viewModel.onPlaybackFailed(buildResult.message)
                    }
                }
            } catch (ce: CancellationException) {
                if (loadedSourceSignature == sig) {
                    loadedSourceSignature = null
                }
                throw ce
            } catch (e: Exception) {
                if (loadedSourceSignature == sig) {
                    loadedSourceSignature = null
                }
                viewModel.onPlaybackFailed(e.localizedMessage ?: "Failed to prepare media source.")
            }
        }
    }

    private fun resolveSettledPosition(reportedPosMs: Long): Long {
        val target = pendingPostSeekTargetMs
        if (target < 0L) return reportedPosMs
        val now = SystemClock.elapsedRealtime()
        if (now > pendingPostSeekUntilMs || abs(reportedPosMs - target) <= 2_000L) {
            pendingPostSeekTargetMs = -1L
            pendingPostSeekUntilMs = 0L
            return reportedPosMs
        }
        return target
    }

    fun beginUserScrub(pauseForLivePreview: Boolean = false) {
        isUserScrubbing = true
        seekGraceUntilMs = SystemClock.elapsedRealtime() + 12_000L
        val player = exoPlayer ?: return
        player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
        if (pauseForLivePreview && wasPlayingBeforeLiveScrub == null) {
            val wasPlaying = player.isPlaying || player.playWhenReady
            wasPlayingBeforeLiveScrub = wasPlaying
            if (wasPlaying) {
                player.pause()
            }
        }
    }

    fun scrubPreviewSeek(targetPositionMs: Long) {
        val player = exoPlayer ?: return
        if (player.mediaItemCount == 0 || player.isCurrentMediaItemLive) return
        val rawDur = player.duration
        val dur = if (rawDur != C.TIME_UNSET && rawDur > 0L) rawDur else _runtimeState.value.durationMs
        val maxPos = if (dur > 0L) dur else Long.MAX_VALUE
        val target = targetPositionMs.coerceIn(0L, maxPos)
        seekGraceUntilMs = SystemClock.elapsedRealtime() + 12_000L
        player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
        player.seekTo(target)
    }

    fun finishUserScrub(targetPositionMs: Long) {
        isUserScrubbing = false
        val resumePlay = wasPlayingBeforeLiveScrub
        wasPlayingBeforeLiveScrub = null
        exoPlayer?.setSeekParameters(SeekParameters.DEFAULT)
        performUserSeek(targetPositionMs, fastKeyFrame = false)
        if (resumePlay == true && shouldAutoPlay) {
            exoPlayer?.play()
        }
    }

    fun performUserSeek(positionMs: Long, fastKeyFrame: Boolean = false) {
        val player = exoPlayer ?: return
        val rawDur = player.duration
        val dur = if (rawDur != C.TIME_UNSET && rawDur > 0L) rawDur else _runtimeState.value.durationMs
        val maxPos = if (dur > 0L) dur else Long.MAX_VALUE
        val target = positionMs.coerceIn(0L, maxPos)
        seekGraceUntilMs = SystemClock.elapsedRealtime() + 8_000L
        pendingPostSeekTargetMs = target
        pendingPostSeekUntilMs = SystemClock.elapsedRealtime() + 900L
        stopStallWatchdog()
        player.setSeekParameters(if (fastKeyFrame) SeekParameters.CLOSEST_SYNC else SeekParameters.DEFAULT)
        _runtimeState.update { cur ->
            cur.copy(
                positionMs = target,
                isEnded = false
            )
        }
        player.seekTo(target)
        if (!player.isCurrentMediaItemLive && dur > 0L) {
            boundViewModel?.flushProgress(target, dur)
        }
    }

    fun applyTrackSelectorParameters(state: PlaybackHostState) {
        val player = exoPlayer ?: return
        val selector = trackSelector ?: return
        val result = PlaybackEngineController.applyTrackSelectorParameters(
            player = player,
            selector = selector,
            state = state,
            memory = trackSelectorMemory
        )
        trackSelectorMemory = result.memory
        result.shouldFlushSeekAtMs?.let { flushPos ->
            seekGraceUntilMs = SystemClock.elapsedRealtime() + 8_000L
            stopStallWatchdog()
            player.seekTo(flushPos)
        }
    }

    fun snapshotCurrentPosition(): Long {
        val playerPos = exoPlayer?.currentPosition?.coerceAtLeast(0L) ?: 0L
        return if (restorePending) {
            maxOf(pendingRestorePositionMs.coerceAtLeast(0L), playerPos)
        } else {
            playerPos
        }
    }

    fun pauseAndSuspendForStop(forceAutoPlayOff: Boolean = false) {
        val vm = boundViewModel
        val player = exoPlayer
        if (forceAutoPlayOff) {
            shouldAutoPlay = false
        }
        if (vm != null && player != null) {
            val snapPos = snapshotCurrentPosition()
            val rawDur = player.duration
            val dur = if (rawDur != C.TIME_UNSET && rawDur > 0L) rawDur else _runtimeState.value.durationMs
            if (dur > 0L && !player.isCurrentMediaItemLive) {
                vm.flushProgress(snapPos, dur)
            }
            vm.savePlaybackSnapshot(
                positionMs = snapPos,
                autoPlay = if (forceAutoPlayOff) false else shouldAutoPlay
            )
            if (player.isPlaying || player.playWhenReady) {
                player.pause()
            }
        } else if (vm != null && forceAutoPlayOff) {
            vm.savePlaybackSnapshot(
                positionMs = vm.savedPositionMs,
                autoPlay = false
            )
        }
        keepAliveInBackground = false
        pausedByLifecycle = false
        releaseEngineOnly()
    }

    fun releaseIfOwner(viewModel: PlaybackSessionController) {
        val vmId = System.identityHashCode(viewModel)
        if (boundViewModelId != vmId) return
        viewModel.savePlaybackSnapshot(
            positionMs = snapshotCurrentPosition(),
            autoPlay = shouldAutoPlay
        )
        observerJob?.cancel()
        observerJob = null
        sourceLoadJob?.cancel()
        sourceLoadJob = null
        stopStallWatchdog()
        stopProgressLoop()
        boundViewModel = null
        boundViewModelId = null
        keepAliveInBackground = false
        isUiInForeground = false
        isInPipMode = false
        loadedSourceSignature = null
        releaseEngineOnly()
    }

    fun releaseAll() {
        observerJob?.cancel()
        observerJob = null
        sourceLoadJob?.cancel()
        sourceLoadJob = null
        stopStallWatchdog()
        stopProgressLoop()
        boundViewModel = null
        boundViewModelId = null
        keepAliveInBackground = false
        isPlayerScreenVisible = false
        canAutoEnterPip = false
        pipDismissedPendingStop = false
        loadedSourceSignature = null
        _activeVideoIdFlow.value = null
        releaseEngineOnly()
    }

    private fun releaseEngineOnly() {
        stopStallWatchdog()
        stopProgressLoop()
        sourceLoadJob?.cancel()
        sourceLoadJob = null
        val player = exoPlayer
        val listener = playerListener
        if (player != null && listener != null) {
            player.removeListener(listener)
        }
        player?.release()
        exoPlayer = null
        _playerFlow.value = null
        trackSelector = null
        playerListener = null
        sessionPlayer = null
        loadedSourceSignature = null
        lastAppliedWakeMode = -1
        trackSelectorMemory = PlaybackEngineController.TrackSelectorMemory()
        lastCachedRangesKey = null
        lastCachedRangesRefreshMs = 0L
        stopBufferCachePollLoop()
        _runtimeState.update { it.copy(isPlaying = false, isBuffering = false, cachedRanges = emptyList()) }
    }
}
