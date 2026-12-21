package com.hamp.vid.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.hamp.vid.HampVidApplication
import com.hamp.vid.MainActivity
import com.hamp.vid.data.cache.MediaPlaybackCache
import com.hamp.vid.domain.ContentType
import com.hamp.vid.domain.LiveState
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.domain.PlaybackSource
import com.hamp.vid.ui.player.PlayerUiState
import com.hamp.vid.ui.player.PlayerViewModel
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
import java.util.IdentityHashMap
import java.util.concurrent.CopyOnWriteArraySet

import android.os.SystemClock
import androidx.media3.exoplayer.SeekParameters

@OptIn(UnstableApi::class)
data class PlayerRuntimeSnapshot(
    val isPlaying: Boolean = false,
    val isEnded: Boolean = false,
    val isBuffering: Boolean = false,
    val posterVisible: Boolean = true,
    val hasVideoTrack: Boolean = true,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val cachedRanges: List<Pair<Float, Float>> = emptyList(),
    val tracksGeneration: Int = 0,
    val useCompatibilityRenderer: Boolean = false
)

@OptIn(UnstableApi::class)
class HampVidSessionPlayer(
    private val delegatePlayer: Player,
    private val canSkipPrevious: () -> Boolean,
    private val canSkipNext: () -> Boolean,
    private val onSkipPrevious: () -> Unit,
    private val onSkipNext: () -> Unit
) : ForwardingPlayer(delegatePlayer) {

    private val registeredListeners = CopyOnWriteArraySet<Player.Listener>()
    private val listenerWrappers = IdentityHashMap<Player.Listener, Player.Listener>()

    override fun addListener(listener: Player.Listener) {
        if (registeredListeners.add(listener)) {
            val wrapped = object : Player.Listener by listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    listener.onEvents(this@HampVidSessionPlayer, events)
                }

                override fun onAvailableCommandsChanged(availableCommands: Player.Commands) {
                    // Always advertise queue Next/Previous commands instead of raw single-item ExoPlayer commands
                    listener.onAvailableCommandsChanged(this@HampVidSessionPlayer.availableCommands)
                }
            }
            synchronized(listenerWrappers) {
                listenerWrappers[listener] = wrapped
            }
            delegatePlayer.addListener(wrapped)
        }
    }

    override fun removeListener(listener: Player.Listener) {
        registeredListeners.remove(listener)
        val wrapped = synchronized(listenerWrappers) { listenerWrappers.remove(listener) }
        if (wrapped != null) {
            delegatePlayer.removeListener(wrapped)
        } else {
            delegatePlayer.removeListener(listener)
        }
    }

    fun notifyCommandsChanged() {
        val cmds = availableCommands
        registeredListeners.forEach { listener ->
            listener.onAvailableCommandsChanged(cmds)
        }
    }

    override fun isCommandAvailable(command: Int): Boolean = when (command) {
        COMMAND_SEEK_TO_NEXT,
        COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> canSkipNext()
        COMMAND_SEEK_TO_PREVIOUS,
        COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> canSkipPrevious() || super.isCommandAvailable(command)
        else -> super.isCommandAvailable(command)
    }

    override fun getAvailableCommands(): Player.Commands {
        val builder = super.getAvailableCommands().buildUpon()
        if (canSkipNext()) {
            builder.add(COMMAND_SEEK_TO_NEXT)
            builder.add(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
        } else {
            builder.remove(COMMAND_SEEK_TO_NEXT)
            builder.remove(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
        }
        if (canSkipPrevious() || currentPosition > 0L) {
            builder.add(COMMAND_SEEK_TO_PREVIOUS)
            builder.add(COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
        }
        return builder.build()
    }

    override fun hasNextMediaItem(): Boolean = canSkipNext()

    override fun hasPreviousMediaItem(): Boolean = canSkipPrevious()

    override fun seekToNext() {
        if (canSkipNext()) onSkipNext()
    }

    override fun seekToNextMediaItem() {
        if (canSkipNext()) onSkipNext()
    }

    override fun seekToPrevious() {
        if (currentPosition > 5_000L || !canSkipPrevious()) {
            seekTo(0L)
        } else {
            onSkipPrevious()
        }
    }

    override fun seekToPreviousMediaItem() {
        if (canSkipPrevious()) {
            onSkipPrevious()
        } else {
            seekTo(0L)
        }
    }
}

@OptIn(UnstableApi::class)
object HampVidPlaybackHost {
    private val hostScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _runtimeState = MutableStateFlow(PlayerRuntimeSnapshot())
    val runtimeState: StateFlow<PlayerRuntimeSnapshot> = _runtimeState.asStateFlow()

    private val _playerFlow = MutableStateFlow<ExoPlayer?>(null)
    val playerFlow: StateFlow<ExoPlayer?> = _playerFlow.asStateFlow()

    var exoPlayer: ExoPlayer? = null
        private set
    var trackSelector: DefaultTrackSelector? = null
        private set
    var sessionPlayer: HampVidSessionPlayer? = null
        private set

    private var boundViewModel: PlayerViewModel? = null
    private var boundViewModelId: Int? = null
    private var boundAppContext: Context? = null

    private var observerJob: Job? = null
    private var sourceLoadJob: Job? = null
    private var progressTickJob: Job? = null
    private var stallWatchdogJob: Job? = null

    private var useCompatibilityRenderer: Boolean = false
    private var loadedSourceSignature: String? = null
    private var loadedSessionNonce: Int = -1
    private var loadedVideoId: String? = null
    private var seekGraceUntilMs: Long = 0L
    private var pendingPostSeekTargetMs: Long = -1L
    private var pendingPostSeekUntilMs: Long = 0L
    private var wasPlayingBeforeLiveScrub: Boolean? = null
    @Volatile
    private var isUserScrubbing: Boolean = false
    private val _activeVideoIdFlow = MutableStateFlow<String?>(null)
    val activeVideoIdFlow: StateFlow<String?> = _activeVideoIdFlow.asStateFlow()

    private var lastAppliedQualityNonce: Int = -1
    private var lastAppliedManualHeight: Int? = null
    private var lastAppliedAutoCeiling: Int? = null
    private var lastAppliedAudioOnly: Boolean = false
    private var hasAppliedQualityParamsOnce: Boolean = false

    var shouldAutoPlay: Boolean = true
    var pausedByLifecycle: Boolean = false
    var pendingRestorePositionMs: Long = 0L
    var restorePending: Boolean = false
    var isUiInForeground: Boolean = true
    var isPlayerScreenVisible: Boolean = false
    var isInPipMode: Boolean = false
    var canAutoEnterPip: Boolean = false
    var pipDismissedPendingStop: Boolean = false
    var keepAliveInBackground: Boolean = false

    private var onSessionPlayerUpdated: ((HampVidSessionPlayer) -> Unit)? = null
    private var onSeekBurstInvalidate: (() -> Unit)? = null
    private var onControlsReset: ((Int) -> Unit)? = null

    private var playerListener: Player.Listener? = null
    private var lastCommandFlags: Pair<Boolean, Boolean>? = null
    private var lastAppliedWakeMode: Int = -1
    private var lastCachedRangesKey: String? = null
    private var lastCachedRangesRefreshMs: Long = 0L
    private var bufferCachePollJob: Job? = null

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

    fun bindViewModel(
        context: Context,
        viewModel: PlayerViewModel
    ): ExoPlayer {
        val appCtx = context.applicationContext
        val vmId = System.identityHashCode(viewModel)
        boundAppContext = appCtx

        val engineWasAbsent = exoPlayer == null
        if (boundViewModelId != vmId) {
            boundViewModel = viewModel
            boundViewModelId = vmId
            loadedSourceSignature = null
            loadedSessionNonce = viewModel.uiState.value.playbackSessionNonce
            loadedVideoId = viewModel.uiState.value.videoId
            useCompatibilityRenderer = false
            shouldAutoPlay = viewModel.savedAutoPlay
            pendingRestorePositionMs = viewModel.savedPositionMs
            restorePending = viewModel.savedPositionMs > 0L
            pausedByLifecycle = false
            _runtimeState.value = PlayerRuntimeSnapshot(
                positionMs = viewModel.savedPositionMs,
                hasVideoTrack = !isLikelyAudioOnlyUri(viewModel.uiState.value.localUri),
                useCompatibilityRenderer = false
            )
        } else if (engineWasAbsent) {
            shouldAutoPlay = viewModel.savedAutoPlay
            pendingRestorePositionMs = viewModel.savedPositionMs
            restorePending = viewModel.savedPositionMs > 0L
            pausedByLifecycle = false
        }

        val player = ensureEngine(appCtx, viewModel.uiState.value, forceCompat = useCompatibilityRenderer)
        _activeVideoIdFlow.value = viewModel.uiState.value.videoId
        startStateCollection(appCtx, viewModel)
        return player
    }

    fun ensureEngineForService(context: Context): HampVidSessionPlayer {
        val appCtx = context.applicationContext
        val existingSession = sessionPlayer
        if (existingSession != null && exoPlayer != null) {
            return existingSession
        }
        val state = boundViewModel?.uiState?.value
        ensureEngine(appCtx, state, forceCompat = useCompatibilityRenderer)
        return requireNotNull(sessionPlayer)
    }

    private fun ensureEngine(
        appCtx: Context,
        state: PlayerUiState?,
        forceCompat: Boolean
    ): ExoPlayer {
        val current = exoPlayer
        if (current != null && useCompatibilityRenderer == forceCompat && sessionPlayer != null) {
            return current
        }

        releaseEngineOnly()
        useCompatibilityRenderer = forceCompat

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        val renderersFactory = DefaultRenderersFactory(appCtx)
            .setEnableDecoderFallback(true)
            .apply {
                if (forceCompat) {
                    setMediaCodecSelector(
                        MediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
                            val infos = MediaCodecSelector.DEFAULT.getDecoderInfos(
                                mimeType,
                                requiresSecureDecoder,
                                requiresTunnelingDecoder
                            )
                            if (mimeType.startsWith("video/")) {
                                val software = infos.filter { it.softwareOnly }
                                val others = infos.filterNot { it.softwareOnly }
                                software + others
                            } else {
                                infos
                            }
                        }
                    )
                }
            }

        val adaptiveFactory = AdaptiveTrackSelection.Factory(
            /* minDurationForQualityIncreaseMs = */ 15_000,
            /* maxDurationForQualityDecreaseMs = */ 10_000,
            /* minDurationToRetainAfterDiscardMs = */ 12_000,
            /* bandwidthFraction = */ 0.70f
        )

        val selector = DefaultTrackSelector(appCtx, adaptiveFactory).apply {
            if (state != null) {
                val initParams = buildUponParameters()
                    .setMaxAudioBitrate(state.maxAudioBitrateBps.toInt())
                    .apply {
                        val selectedH = state.selectedQualityHeight
                        val ceilH = state.autoMaxHeightCeiling
                        if (selectedH != null) {
                            setMaxVideoSize(Int.MAX_VALUE, selectedH)
                        } else if (ceilH != null) {
                            setMaxVideoSize(Int.MAX_VALUE, ceilH)
                        }
                    }
                    .build()
                parameters = initParams
            }
        }

        val bandwidthMeter = MediaPlaybackCache.getBandwidthMeter(
            context = appCtx,
            initialBitrateEstimateBps = state?.initialBitrateEstimateBps ?: 1_200_000L
        )
        val maxBufferMs = if (state != null && !state.offlineOnly && state.maxAudioBitrateBps <= 135_000L) {
            30_000
        } else {
            60_000
        }
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, maxBufferMs, 1_500, 3_500)
            .setBackBuffer(15_000, /* retainBackBufferFromKeyframe = */ true)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val initialWakeMode = if (state?.offlineOnly == true) C.WAKE_MODE_LOCAL else C.WAKE_MODE_NETWORK
        val player = ExoPlayer.Builder(appCtx, renderersFactory)
            .setTrackSelector(selector)
            .setBandwidthMeter(bandwidthMeter)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(initialWakeMode)
            .build()
            .apply {
                setSeekParameters(SeekParameters.DEFAULT)
                playWhenReady = shouldAutoPlay
            }
        lastAppliedWakeMode = initialWakeMode

        val listener = createPlayerListener(player)
        player.addListener(listener)

        val wrapper = HampVidSessionPlayer(
            delegatePlayer = player,
            canSkipPrevious = { boundViewModel?.uiState?.value?.hasPrevious == true },
            canSkipNext = { boundViewModel?.uiState?.value?.nextQueueItem != null },
            onSkipPrevious = {
                boundViewModel?.let { vm ->
                    shouldAutoPlay = true
                    pendingRestorePositionMs = 0L
                    restorePending = false
                    vm.playPrevious()
                }
            },
            onSkipNext = {
                boundViewModel?.let { vm ->
                    shouldAutoPlay = true
                    pendingRestorePositionMs = 0L
                    restorePending = false
                    vm.playNext()
                }
            }
        )

        exoPlayer = player
        trackSelector = selector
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
                if (!pausedByLifecycle) {
                    shouldAutoPlay = false
                }
                stopStallWatchdog()
            }
        }

        override fun onRenderedFirstFrame() {
            val audioOnly = boundViewModel?.uiState?.value?.audioOnlyMode == true
            _runtimeState.update {
                it.copy(
                    posterVisible = false,
                    hasVideoTrack = if (audioOnly) it.hasVideoTrack else true
                )
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                val audioOnly = boundViewModel?.uiState?.value?.audioOnlyMode == true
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
            if (tracks.groups.isNotEmpty() && !vm.uiState.value.audioOnlyMode) {
                val uriAudioOnly = isLikelyAudioOnlyUri(vm.uiState.value.localUri)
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
            applyTrackSelectorParameters(vm.uiState.value)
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
                val curState = vm?.uiState?.value
                val shouldAutoAdvanceDirect = isInPipMode || !isPlayerScreenVisible || (!isUiInForeground && keepAliveInBackground)
                if (shouldAutoAdvanceDirect &&
                    vm != null && curState != null &&
                    curState.autoplayNextEnabled && curState.nextQueueItem != null
                ) {
                    shouldAutoPlay = true
                    pendingRestorePositionMs = 0L
                    restorePending = false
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
                boundViewModel?.uiState?.value?.playbackSpeed?.let { speed ->
                    player.setPlaybackSpeed(speed)
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            stopStallWatchdog()
            val pos = player.currentPosition
            if (pos > 0L && !player.isCurrentMediaItemLive) {
                pendingRestorePositionMs = pos
                restorePending = true
            }
            _runtimeState.update { it.copy(isPlaying = false, isBuffering = false) }
            val vm = boundViewModel ?: return
            val beforeFirstFrame = _runtimeState.value.posterVisible
            if (!useCompatibilityRenderer && isVideoRendererOrCodecError(error, beforeFirstFrame)) {
                vm.switchToSafeAvcFallback(alreadyUsingCompatibilityRenderer = false)
                val appCtx = boundAppContext
                if (appCtx != null) {
                    val rebuilt = ensureEngine(appCtx, vm.uiState.value, forceCompat = true)
                    triggerSourceLoad(appCtx, vm, rebuilt, vm.uiState.value)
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
        val activeState = boundViewModel?.uiState?.value ?: return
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
        val state = vm.uiState.value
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
                if (curVm.uiState.value.offlineOnly || curVm.uiState.value.activeSource == null) break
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
                // Respect grace period after user seek or quality switch so byte-range seeks aren't aborted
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
                    val beforeCandidateIdx = curVm.uiState.value.candidateIndex
                    val switched = curVm.onPlaybackStalled()
                    val afterCandidateIdx = curVm.uiState.value.candidateIndex
                    if (switched && afterCandidateIdx != beforeCandidateIdx && curPosMs > 0L && !player.isCurrentMediaItemLive) {
                        pendingRestorePositionMs = curPosMs
                        restorePending = true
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

    private fun startStateCollection(appCtx: Context, viewModel: PlayerViewModel) {
        observerJob?.cancel()
        observerJob = hostScope.launch {
            viewModel.uiState.collect { state ->
                val player = exoPlayer ?: return@collect

                // Handle session transition cleanly (even in background)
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
                // Update MediaSession notification metadata immediately
                val artwork = state.thumbnail.takeIf { it.isNotBlank() }?.let { runCatching { it.toUri() }.getOrNull() }
                player.playlistMetadata = MediaMetadata.Builder()
                    .setTitle(state.title)
                    .setArtist(state.channel.ifBlank { "YouTube" })
                    .apply { artwork?.let(::setArtworkUri) }
                    .build()

                // Update Previous / Next notification commands when queue availability changes
                val cmdFlags = state.hasPrevious to (state.nextQueueItem != null)
                if (cmdFlags != lastCommandFlags) {
                    lastCommandFlags = cmdFlags
                    sessionPlayer?.notifyCommandsChanged()
                }

                // Stop stale audio immediately if switching to a loading item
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

                // Keep CPU/Wi-Fi wake lock matched to online vs. offline playback (only on change)
                val desiredWakeMode = if (state.offlineOnly) C.WAKE_MODE_LOCAL else C.WAKE_MODE_NETWORK
                if (lastAppliedWakeMode != desiredWakeMode) {
                    player.setWakeMode(desiredWakeMode)
                    lastAppliedWakeMode = desiredWakeMode
                }

                // Apply adaptive track parameters dynamically
                applyTrackSelectorParameters(state)
                if (player.playbackParameters.speed != state.playbackSpeed) {
                    player.setPlaybackSpeed(state.playbackSpeed)
                }

                val sig = buildSourceSignature(state, activeSource, useCompatibilityRenderer)
                if (sig != loadedSourceSignature) {
                    triggerSourceLoad(appCtx, viewModel, player, state)
                }
            }
        }
    }

    private fun buildSourceSignature(
        state: PlayerUiState,
        source: PlaybackSource,
        compat: Boolean
    ): String {
        val manifestHash = source.dashManifestXml?.hashCode() ?: 0
        return "${state.videoId}#${state.playbackSessionNonce}#${state.candidateIndex}#${source.uri}#${source.audioUri.orEmpty()}#$manifestHash#${source.contentType}#$compat"
    }

    private fun triggerSourceLoad(
        appCtx: Context,
        viewModel: PlayerViewModel,
        player: ExoPlayer,
        state: PlayerUiState
    ) {
        val activeSource = state.activeSource ?: return
        if (!state.offlineOnly && !MediaSelection.isFreshRemoteSource(activeSource)) {
            viewModel.retryDetails(force = false)
            return
        }
        val sig = buildSourceSignature(state, activeSource, useCompatibilityRenderer)
        val sameVideoReload = loadedVideoId == state.videoId &&
            loadedSessionNonce == state.playbackSessionNonce &&
            loadedSourceSignature != null
        loadedSourceSignature = sig

        sourceLoadJob?.cancel()
        sourceLoadJob = hostScope.launch {
            try {
                val hadMediaLoaded = player.mediaItemCount > 0 && sameVideoReload
                val isLiveStream = state.details?.liveState == LiveState.LIVE || state.details?.livestream == true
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

                val okHttpFactory = OkHttpDataSource.Factory(viewModel.streamingHttpClient as okhttp3.Call.Factory)
                if (activeSource.headers.isNotEmpty()) {
                    okHttpFactory.setDefaultRequestProperties(activeSource.headers)
                    activeSource.headers["User-Agent"]?.let { okHttpFactory.setUserAgent(it) }
                }
                val playbackCache = if (MediaPlaybackCache.isCacheableSource(activeSource, state.offlineOnly, isLiveStream)) {
                    withContext(Dispatchers.IO) { MediaPlaybackCache.getCache(appCtx) }
                } else {
                    null
                }
                val dataSourceFactory = if (playbackCache != null) {
                    MediaPlaybackCache.wrapDataSourceFactory(
                        upstreamFactory = okHttpFactory,
                        videoId = state.videoId,
                        cache = playbackCache
                    )
                } else {
                    DefaultDataSource.Factory(appCtx, okHttpFactory)
                }

                val artwork = state.thumbnail.takeIf { it.isNotBlank() }?.let { runCatching { it.toUri() }.getOrNull() }
                val metadata = MediaMetadata.Builder()
                    .setTitle(state.title)
                    .setArtist(state.channel.ifBlank { "YouTube" })
                    .apply { artwork?.let(::setArtworkUri) }
                    .build()

                if (activeSource.contentType == ContentType.DASH) {
                    val xml = activeSource.dashManifestXml
                    val dashSource = if (!xml.isNullOrBlank()) {
                        val manifestUri = "https://www.youtube.com/manifest.mpd".toUri()
                        val manifest = withContext(Dispatchers.Default) {
                            runCatching {
                                DashManifestParser().parse(
                                    manifestUri,
                                    xml.byteInputStream()
                                )
                            }.getOrNull()
                        }
                        manifest?.let { parsed ->
                            val dashMediaItem = MediaItem.Builder()
                                .setUri(manifestUri)
                                .setMediaMetadata(metadata)
                                .build()
                            DashMediaSource.Factory(dataSourceFactory).createMediaSource(parsed, dashMediaItem)
                        }
                    } else {
                        null
                    }
                    if (exoPlayer !== player) {
                        if (loadedSourceSignature == sig) loadedSourceSignature = null
                        return@launch
                    }
                    if (dashSource != null) {
                        restorePending = false
                        if (startPositionMs > 0L) {
                            player.setMediaSource(dashSource, startPositionMs)
                        } else {
                            player.setMediaSource(dashSource)
                        }
                        player.playWhenReady = shouldAutoPlay
                        player.prepare()
                        sessionPlayer?.notifyCommandsChanged()
                    } else {
                        if (loadedSourceSignature == sig) loadedSourceSignature = null
                        viewModel.onPlaybackFailed("Adaptive DASH manifest could not be parsed.")
                    }
                    return@launch
                }

                val videoItem = MediaItem.Builder()
                    .setUri(activeSource.uri)
                    .setMediaMetadata(metadata)
                    .build()
                val videoSource = DefaultMediaSourceFactory(dataSourceFactory)
                    .createMediaSource(videoItem)
                val pairedAudioUri = activeSource.audioUri
                val finalSource = if (!pairedAudioUri.isNullOrBlank()) {
                    val audioFactory = if (activeSource.audioHeaders.isNotEmpty() && activeSource.audioHeaders != activeSource.headers) {
                        val audioHttp = OkHttpDataSource.Factory(viewModel.streamingHttpClient as okhttp3.Call.Factory)
                            .setDefaultRequestProperties(activeSource.audioHeaders)
                        activeSource.audioHeaders["User-Agent"]?.let { audioHttp.setUserAgent(it) }
                        if (playbackCache != null) {
                            MediaPlaybackCache.wrapDataSourceFactory(
                                upstreamFactory = audioHttp,
                                videoId = state.videoId,
                                cache = playbackCache
                            )
                        } else {
                            DefaultDataSource.Factory(appCtx, audioHttp)
                        }
                    } else {
                        dataSourceFactory
                    }
                    val audioSource = DefaultMediaSourceFactory(audioFactory)
                        .createMediaSource(MediaItem.fromUri(pairedAudioUri))
                    MergingMediaSource(true, videoSource, audioSource)
                } else {
                    videoSource
                }

                if (exoPlayer !== player) {
                    if (loadedSourceSignature == sig) loadedSourceSignature = null
                    return@launch
                }
                restorePending = false
                if (startPositionMs > 0L) {
                    player.setMediaSource(finalSource, startPositionMs)
                } else {
                    player.setMediaSource(finalSource)
                }
                player.playWhenReady = shouldAutoPlay
                player.prepare()
                sessionPlayer?.notifyCommandsChanged()
            } catch (ce: CancellationException) {
                if (loadedSourceSignature == sig) {
                    loadedSourceSignature = null
                }
                throw ce
            } catch (t: Throwable) {
                if (loadedSourceSignature == sig) {
                    loadedSourceSignature = null
                }
                viewModel.onPlaybackFailed(t.localizedMessage ?: "Failed to prepare media source.")
            }
        }
    }

    private fun resolveSettledPosition(reportedPosMs: Long): Long {
        val target = pendingPostSeekTargetMs
        if (target < 0L) return reportedPosMs
        val now = SystemClock.elapsedRealtime()
        if (now > pendingPostSeekUntilMs || kotlin.math.abs(reportedPosMs - target) <= 2_000L) {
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

    fun applyTrackSelectorParameters(state: PlayerUiState) {
        val player = exoPlayer ?: return
        val selector = trackSelector ?: return
        val activeSource = state.activeSource
        val isAdaptive = activeSource?.contentType == ContentType.DASH || activeSource?.contentType == ContentType.HLS
        val hasSeparateAudioTrack = isAdaptive || !activeSource?.audioUri.isNullOrBlank()
        val audioOnly = state.audioOnlyMode

        if (!isAdaptive && !hasSeparateAudioTrack && !audioOnly && !lastAppliedAudioOnly) {
            return
        }

        val targetHeight = state.selectedQualityHeight
        val ceiling = state.autoMaxHeightCeiling
        val videoGroups = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
        val isPortraitVideo = videoGroups.any { grp ->
            (0 until grp.length).any { idx ->
                val fmt = grp.getTrackFormat(idx)
                fmt.width > 0 && fmt.height > fmt.width
            }
        }
        val builder = selector.buildUponParameters()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, audioOnly)
            .setMaxAudioBitrate(state.maxAudioBitrateBps.toInt())

        if (isAdaptive) {
            builder
                .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                .clearVideoSizeConstraints()
            if (!audioOnly && targetHeight != null) {
                val preferAvc = MediaSelection.isRiskyVideoDecoder()
                val manifestHeights = if (activeSource.contentType == ContentType.DASH) {
                    MediaSelection.dashManifestHeights(activeSource.dashManifestXml).toSet()
                } else {
                    emptySet()
                }
                var matchedGroup: Tracks.Group? = null
                var matchedIndices: List<Int> = emptyList()
                for (grp in videoGroups) {
                    val supported = (0 until grp.length).filter { idx ->
                        grp.isTrackSupported(idx) && grp.getTrackFormat(idx).height > 0
                    }
                    val exact = supported.filter { idx ->
                        val fmt = grp.getTrackFormat(idx)
                        val tier = MediaSelection.effectiveResolutionTier(fmt.width, fmt.height) ?: fmt.height
                        tier == targetHeight || fmt.height == targetHeight
                    }
                    val candidates = if (exact.isNotEmpty()) {
                        exact
                    } else if (supported.isNotEmpty() && targetHeight !in manifestHeights) {
                        val closestHeight = supported
                            .map { idx ->
                                val fmt = grp.getTrackFormat(idx)
                                MediaSelection.effectiveResolutionTier(fmt.width, fmt.height) ?: fmt.height
                            }
                            .filter { it <= targetHeight }
                            .maxOrNull()
                            ?: supported.minOf { idx ->
                                val fmt = grp.getTrackFormat(idx)
                                MediaSelection.effectiveResolutionTier(fmt.width, fmt.height) ?: fmt.height
                            }
                        supported.filter { idx ->
                            val fmt = grp.getTrackFormat(idx)
                            val tier = MediaSelection.effectiveResolutionTier(fmt.width, fmt.height) ?: fmt.height
                            tier == closestHeight || fmt.height == closestHeight
                        }
                    } else {
                        emptyList()
                    }
                    if (candidates.isNotEmpty()) {
                        val sorted = candidates.sortedWith(
                            compareByDescending<Int> { idx ->
                                preferAvc && grp.getTrackFormat(idx).codecs?.contains("avc", ignoreCase = true) == true
                            }.thenByDescending { idx ->
                                grp.getTrackFormat(idx).bitrate
                            }
                        )
                        val chosenMime = grp.getTrackFormat(sorted.first()).sampleMimeType
                        val sameMimeIndices = sorted.filter { idx ->
                            chosenMime == null || grp.getTrackFormat(idx).sampleMimeType == chosenMime
                        }.ifEmpty { listOf(sorted.first()) }
                        matchedGroup = grp
                        matchedIndices = sameMimeIndices
                        break
                    }
                }
                if (matchedGroup != null && matchedIndices.isNotEmpty()) {
                    builder.addOverride(TrackSelectionOverride(matchedGroup.mediaTrackGroup, matchedIndices))
                } else if (isPortraitVideo) {
                    builder.setMaxVideoSize(targetHeight, Int.MAX_VALUE)
                } else {
                    builder.setMaxVideoSize(Int.MAX_VALUE, targetHeight)
                }
            } else if (!audioOnly && ceiling != null) {
                if (isPortraitVideo) {
                    builder.setMaxVideoSize(ceiling, Int.MAX_VALUE)
                } else {
                    builder.setMaxVideoSize(Int.MAX_VALUE, ceiling)
                }
            }
        }
        val newParams = builder.build()
        val sameSession = hasAppliedQualityParamsOnce && lastAppliedQualityNonce == state.playbackSessionNonce
        val prevManualHeight = lastAppliedManualHeight
        val prevCeiling = lastAppliedAutoCeiling
        val prevAudioOnly = lastAppliedAudioOnly
        val qualitySelectionChanged = isAdaptive && sameSession && targetHeight != prevManualHeight
        val ceilingLowered = isAdaptive && sameSession &&
            targetHeight == null &&
            ceiling != null &&
            (prevCeiling == null || ceiling < prevCeiling)
        val audioOnlyTurnedOn = hasSeparateAudioTrack && sameSession && audioOnly && !prevAudioOnly
        lastAppliedQualityNonce = state.playbackSessionNonce
        lastAppliedManualHeight = targetHeight
        lastAppliedAutoCeiling = ceiling
        lastAppliedAudioOnly = audioOnly
        hasAppliedQualityParamsOnce = true

        if (selector.parameters != newParams) {
            selector.setParameters(newParams)
            // Flush forward buffer when stepping downward, lowering Auto ceiling with deep buffer,
            // or switching into Audio-Only on adaptive/paired streams so video segments stop downloading immediately.
            if ((qualitySelectionChanged || ceilingLowered || audioOnlyTurnedOn) &&
                player.mediaItemCount > 0 &&
                !player.isCurrentMediaItemLive &&
                (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING)
            ) {
                val curPos = player.currentPosition.coerceAtLeast(0L)
                val bufferedAheadMs = (player.bufferedPosition - curPos).coerceAtLeast(0L)
                val switchingDownward = qualitySelectionChanged &&
                    targetHeight != null &&
                    (prevManualHeight == null || targetHeight < prevManualHeight)
                if (switchingDownward || (audioOnlyTurnedOn && bufferedAheadMs > 4_000L) || bufferedAheadMs > 8_000L) {
                    seekGraceUntilMs = SystemClock.elapsedRealtime() + 8_000L
                    stopStallWatchdog()
                    player.seekTo(curPos)
                }
            }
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

    fun releaseIfOwner(viewModel: PlayerViewModel) {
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
        hasAppliedQualityParamsOnce = false
        lastAppliedQualityNonce = -1
        lastAppliedManualHeight = null
        lastAppliedAutoCeiling = null
        lastAppliedAudioOnly = false
        lastCachedRangesKey = null
        lastCachedRangesRefreshMs = 0L
        stopBufferCachePollLoop()
        _runtimeState.update { it.copy(isPlaying = false, isBuffering = false, cachedRanges = emptyList()) }
    }
}

internal fun isLikelyAudioOnlyUri(uri: String?): Boolean {
    if (uri.isNullOrBlank()) return false
    val clean = uri.substringBefore('?').substringBefore('#').lowercase()
    return clean.endsWith(".m4a") ||
        clean.endsWith(".mp3") ||
        clean.endsWith(".aac") ||
        clean.endsWith(".ogg") ||
        clean.endsWith(".opus") ||
        clean.endsWith(".flac") ||
        clean.endsWith(".wav")
}

@OptIn(UnstableApi::class)
private fun isVideoRendererOrCodecError(
    error: PlaybackException,
    beforeFirstFrame: Boolean
): Boolean {
    val exoErr = error as? ExoPlaybackException
    if (exoErr?.type == ExoPlaybackException.TYPE_RENDERER) {
        val isAudioRenderer = exoErr.rendererName?.contains("Audio", ignoreCase = true) == true ||
            exoErr.rendererFormat?.sampleMimeType?.startsWith("audio/", ignoreCase = true) == true
        if (!isAudioRenderer) return true
    }
    if (error.errorCode in setOf(
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSOR_INIT_FAILED,
            PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED
        )
    ) {
        return true
    }
    val msg = generateSequence<Throwable>(error) { it.cause }
        .mapNotNull { it.message }
        .joinToString(" ")
    val hasCodecHints = msg.contains("MediaCodec", ignoreCase = true) ||
        msg.contains("VideoRenderer", ignoreCase = true) ||
        msg.contains("OMX", ignoreCase = true) ||
        msg.contains("decoder", ignoreCase = true) ||
        msg.contains("codec", ignoreCase = true) ||
        msg.contains("surface", ignoreCase = true) ||
        msg.contains("egl", ignoreCase = true)
    if (hasCodecHints) return true
    if (beforeFirstFrame && (error.errorCode == PlaybackException.ERROR_CODE_TIMEOUT ||
            error.errorCode == PlaybackException.ERROR_CODE_UNSPECIFIED)
    ) {
        return true
    }
    return false
}

@OptIn(UnstableApi::class)
class HampVidPlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val sessionPlayer = HampVidPlaybackHost.ensureEngineForService(this)
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionPendingIntent = PendingIntent.getActivity(
            this,
            1001,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        mediaSession = MediaSession.Builder(this, sessionPlayer)
            .setId("hampvid_background_session")
            .setSessionActivity(sessionPendingIntent)
            .build()

        HampVidPlaybackHost.setSessionPlayerCallback { updatedPlayer ->
            mediaSession?.player = updatedPlayer
            updatedPlayer.notifyCommandsChanged()
        }
        sessionPlayer.notifyCommandsChanged()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        val app = applicationContext as? HampVidApplication
        val bgEnabled = app?.playbackPreferences?.backgroundPlayback?.value == true
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0 || !bgEnabled) {
            HampVidPlaybackHost.releaseAll()
            stopSelf()
        }
    }

    override fun onDestroy() {
        HampVidPlaybackHost.setSessionPlayerCallback(null)
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }
}
