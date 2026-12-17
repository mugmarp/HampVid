package com.hamp.vid.ui.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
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
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.hamp.vid.R
import com.hamp.vid.data.cache.MediaPlaybackCache
import com.hamp.vid.domain.ContentType
import com.hamp.vid.domain.LiveState
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.domain.NetworkPolicy
import com.hamp.vid.domain.PlaybackSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
private class PlayerBundle(
    val player: ExoPlayer,
    val trackSelector: DefaultTrackSelector
)

@Immutable
internal data class VideoContainerProps(
    val state: PlayerUiState,
    val activeSource: PlaybackSource?,
    val exoPlayer: ExoPlayer?,
    val useCompatibilityRenderer: Boolean,
    val activity: Activity?,
    val isWideLandscape: Boolean = false,
    val posterVisible: Boolean,
    val showControls: Boolean,
    val isPlaying: Boolean,
    val isEnded: Boolean = false,
    val isBuffering: Boolean,
    val isSeekable: Boolean,
    val displayedPositionMs: Long,
    val durationMs: Long,
    val brightness: Float,
    val brightnessOverrideApplied: Boolean,
    val captionText: String,
    val verticalGauge: VerticalGaugeHud?,
    val toastHud: ToastHud?,
    val seekBurst: SeekBurstState?,
    val autoAdvanceSecondsLeft: Int? = null,
    val onToggleControls: () -> Unit,
    val onBackOrExitFullscreen: () -> Unit,
    val onToggleAspectRatio: () -> Unit,
    val onToggleFullscreen: () -> Unit,
    val onOpenCaptions: () -> Unit,
    val onOpenSpeed: () -> Unit,
    val onOpenQuality: () -> Unit,
    val onOpenQueue: () -> Unit = {},
    val onToggleAutoplayNext: () -> Unit = {},
    val onPlayOnline: () -> Unit,
    val onRetryDetails: () -> Unit,
    val onPlayPause: () -> Unit,
    val onPrevious: () -> Unit = {},
    val onNext: () -> Unit = {},
    val onPlayNextNow: () -> Unit = {},
    val onCancelAutoAdvance: () -> Unit = {},
    val onSeekBy: (Long) -> Unit,
    val onScrubChange: (Long) -> Unit,
    val onScrubFinish: () -> Unit,
    val onDragStartBrightness: () -> Unit,
    val onAdjustBrightness: (Float) -> Unit,
    val onSyncVolumeStart: () -> Unit,
    val onAdjustVolume: (Float) -> Unit
)

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    viewModel: PlayerViewModel,
    onBack: () -> Unit,
    onOpenVideo: (LiveVideo) -> Unit,
    onPlayOnline: () -> Unit,
    onOpenPlaylists: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val isLiked by viewModel.isLiked.collectAsStateWithLifecycle()
    val isSaved by viewModel.isSaved.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val subscriptions by viewModel.subscriptions.collectAsStateWithLifecycle()
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val audioManager = remember(context) {
        context.applicationContext.getSystemService(AudioManager::class.java)
    }
    val snackbarHostState = remember { SnackbarHostState() }

    var useCompatibilityRenderer by remember(state.videoId, state.playbackSessionNonce) { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var isEnded by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(false) }
    var currentPositionMs by remember { mutableLongStateOf(viewModel.savedPositionMs) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var videoWidth by remember(state.videoId, state.playbackSessionNonce) { mutableIntStateOf(0) }
    var videoHeight by remember(state.videoId, state.playbackSessionNonce) { mutableIntStateOf(0) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPositionMs by remember { mutableLongStateOf(0L) }
    var posterVisible by remember { mutableStateOf(true) }
    var showControls by remember { mutableStateOf(true) }
    var controlsInteractionToken by remember { mutableIntStateOf(0) }
    var shouldAutoPlay by remember { mutableStateOf(viewModel.savedAutoPlay) }
    var pausedByLifecycle by remember { mutableStateOf(false) }
    var pendingRestorePositionMs by remember { mutableLongStateOf(viewModel.savedPositionMs) }
    var restorePending by remember { mutableStateOf(viewModel.savedPositionMs > 0L) }
    var tracksGeneration by remember { mutableIntStateOf(0) }

    val lifecycleOwner = LocalLifecycleOwner.current
    var isStarted by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }

    val playerBundle = remember(context, useCompatibilityRenderer, isStarted) {
        if (!isStarted) return@remember null
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        val renderersFactory = DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)
            .apply {
                if (useCompatibilityRenderer) {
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
        val adaptiveTrackSelectionFactory = AdaptiveTrackSelection.Factory(
            /* minDurationForQualityIncreaseMs = */ 15_000,
            /* maxDurationForQualityDecreaseMs = */ 10_000,
            /* minDurationToRetainAfterDiscardMs = */ 15_000,
            /* bandwidthFraction = */ 0.70f
        )
        val trackSelector = DefaultTrackSelector(context, adaptiveTrackSelectionFactory).apply {
            val initState = viewModel.uiState.value
            val initParams = buildUponParameters()
                .setMaxAudioBitrate(initState.maxAudioBitrateBps.toInt())
                .apply {
                    val selectedH = initState.selectedQualityHeight
                    val ceilH = initState.autoMaxHeightCeiling
                    if (selectedH != null) {
                        setMaxVideoSize(Int.MAX_VALUE, selectedH)
                    } else if (ceilH != null) {
                        setMaxVideoSize(Int.MAX_VALUE, ceilH)
                    }
                }
                .build()
            parameters = initParams
        }
        val bandwidthMeter = MediaPlaybackCache.getBandwidthMeter(
            context = context,
            initialBitrateEstimateBps = viewModel.uiState.value.initialBitrateEstimateBps
        )
        val maxBufferMs = if (!state.offlineOnly && viewModel.uiState.value.maxAudioBitrateBps <= 135_000L) {
            25_000
        } else {
            50_000
        }
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, maxBufferMs, 2_000, 4_000)
            .setBackBuffer(15_000, /* retainBackBufferFromKeyframe = */ true)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        val player = ExoPlayer.Builder(context, renderersFactory)
            .setTrackSelector(trackSelector)
            .setBandwidthMeter(bandwidthMeter)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                playWhenReady = shouldAutoPlay
            }
        PlayerBundle(player = player, trackSelector = trackSelector)
    }
    val exoPlayer = playerBundle?.player
    val trackSelector = playerBundle?.trackSelector

    val currentPlaybackSpeed by rememberUpdatedState(state.playbackSpeed)
    val currentIsScrubbing by rememberUpdatedState(isScrubbing)
    val currentActiveSource by rememberUpdatedState(state.activeSource)
    val currentOfflineOnly by rememberUpdatedState(state.offlineOnly)
    val currentShouldAutoPlay by rememberUpdatedState(shouldAutoPlay)

    var brightnessOverrideApplied by remember(activity) {
        val current = activity?.window?.attributes?.screenBrightness
        mutableStateOf(current != null && current >= 0f)
    }
    var brightness by remember(activity) {
        val current = activity?.window?.attributes?.screenBrightness
        val initial = if (current != null && current >= 0f) {
            current.coerceIn(PlayerGestureMath.MIN_BRIGHTNESS, PlayerGestureMath.MAX_BRIGHTNESS)
        } else {
            readSystemScreenBrightnessFraction(context)
        }
        mutableFloatStateOf(initial)
    }
    var dragVolumeFraction by remember(audioManager) {
        val maxVol = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
        val curVol = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: maxVol
        mutableFloatStateOf((curVol.toFloat() / maxVol.toFloat()).coerceIn(0f, 1f))
    }
    var lastAppliedVolumeStep by remember { mutableIntStateOf(-1) }
    var verticalGauge by remember { mutableStateOf<VerticalGaugeHud?>(null) }
    var toastHud by remember { mutableStateOf<ToastHud?>(null) }
    var seekBurst by remember { mutableStateOf<SeekBurstState?>(null) }
    var hudToken by remember { mutableIntStateOf(0) }
    var gaugeToken by remember { mutableIntStateOf(0) }
    var descriptionExpanded by remember { mutableStateOf(false) }

    var showDownloadSheet by remember { mutableStateOf(false) }
    var showDownloadedOptionsDialog by remember { mutableStateOf(false) }
    var showSpeedSheet by remember { mutableStateOf(false) }
    var showCaptionsSheet by remember { mutableStateOf(false) }
    var showQualitySheet by remember { mutableStateOf(false) }
    var showPlaylistSheet by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var showNativeDiagnostics by remember { mutableStateOf(false) }
    var autoAdvanceDismissedForVideo by remember(state.videoId, state.playbackSessionNonce) { mutableStateOf(false) }
    var autoAdvanceSecondsLeft by remember(state.videoId, state.playbackSessionNonce) { mutableStateOf<Int?>(null) }
    var loadedSessionKey by remember(exoPlayer) { mutableStateOf<Pair<String, Int>?>(null) }

    fun triggerToast(icon: ImageVector, label: String) {
        toastHud = ToastHud(icon = icon, label = label, token = ++hudToken)
    }

    LaunchedEffect(toastHud?.token) {
        if (toastHud != null) {
            delay(1200L)
            toastHud = null
        }
    }

    LaunchedEffect(verticalGauge?.token) {
        if (verticalGauge != null) {
            delay(950L)
            verticalGauge = null
        }
    }

    LaunchedEffect(seekBurst?.token) {
        if (seekBurst != null) {
            delay(PlayerGestureMath.DEFAULT_BURST_WINDOW_MS)
            seekBurst = null
        }
    }

    BackHandler(enabled = state.isFullscreen) {
        viewModel.setFullscreen(false)
    }

    // Restore brightness, orientation, and system bars when leaving the player screen
    DisposableEffect(activity) {
        val originalBrightness = activity?.window?.attributes?.screenBrightness
            ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        onDispose {
            activity?.window?.let { win ->
                val attrs = win.attributes
                attrs.screenBrightness = originalBrightness
                win.attributes = attrs
                WindowCompat.getInsetsController(win, win.decorView).show(WindowInsetsCompat.Type.systemBars())
            }
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // Sync fullscreen orientation (respecting portrait 9:16 vs landscape 16:9 videos) and system bars
    DisposableEffect(activity, state.isFullscreen, videoWidth, videoHeight) {
        val window = activity?.window
        val insetsController = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        if (state.isFullscreen && activity != null && insetsController != null) {
            activity.requestedOrientation = if (PlayerGestureMath.shouldLockPortraitForFullscreen(videoWidth, videoHeight)) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            } else {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
            insetsController.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
        } else if (activity != null && insetsController != null) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            insetsController.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {}
    }

    // Manage MediaSession + Player.Listener synchronously with exoPlayer lifecycle so
    // stopping/navigating away releases MediaCodec hardware decoders immediately.
    val boundSessionNonce = remember(exoPlayer) { state.playbackSessionNonce }
    DisposableEffect(exoPlayer) {
        val player = exoPlayer ?: return@DisposableEffect onDispose {}
        val mediaSession = MediaSession.Builder(context, player)
            .setId("hampvid_${System.identityHashCode(player)}_${System.nanoTime()}")
            .build()
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (playWhenReady) {
                    pausedByLifecycle = false
                    shouldAutoPlay = true
                } else if (!pausedByLifecycle) {
                    shouldAutoPlay = false
                }
            }

            override fun onRenderedFirstFrame() {
                posterVisible = false
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    videoWidth = videoSize.width
                    videoHeight = videoSize.height
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                val videoGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
                val activeFormat = videoGroups
                    .firstOrNull { it.isSelected }
                    ?.let { grp ->
                        (0 until grp.length)
                            .firstOrNull { grp.isTrackSelected(it) }
                            ?.let { idx -> grp.getTrackFormat(idx) }
                    }
                if (videoWidth <= 0 && activeFormat != null && activeFormat.width > 0 && activeFormat.height > 0) {
                    videoWidth = activeFormat.width
                    videoHeight = activeFormat.height
                }
                val activeHeight = MediaSelection.effectiveResolutionTier(
                    width = activeFormat?.width,
                    height = activeFormat?.height
                )
                val supportedHeights = videoGroups.flatMap { grp ->
                    (0 until grp.length).mapNotNull { idx ->
                        if (grp.isTrackSupported(idx)) grp.getTrackFormat(idx).height.takeIf { it > 0 } else null
                    }
                }
                viewModel.onAvailableVideoTracksChanged(supportedHeights)
                viewModel.onActiveVideoTrackChanged(activeHeight)
                tracksGeneration += 1
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                if (!currentIsScrubbing && seekBurst == null) {
                    currentPositionMs = newPosition.positionMs.coerceAtLeast(0L)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                isEnded = playbackState == Player.STATE_ENDED
                if (playbackState == Player.STATE_ENDED) {
                    seekBurst = null
                    showControls = true
                }
                if (playbackState == Player.STATE_READY) {
                    val rawDuration = player.duration
                    durationMs = if (rawDuration != C.TIME_UNSET && rawDuration > 0L) rawDuration else 0L
                    if (restorePending && !player.isCurrentMediaItemLive) {
                        val target = if (durationMs > 0) {
                            pendingRestorePositionMs.coerceIn(0L, (durationMs - 100L).coerceAtLeast(0L))
                        } else {
                            pendingRestorePositionMs
                        }
                        player.seekTo(target)
                        currentPositionMs = target
                        restorePending = false
                    } else {
                        if (restorePending) restorePending = false
                        if (!currentIsScrubbing && seekBurst == null) {
                            currentPositionMs = player.currentPosition.coerceAtLeast(0L)
                        }
                    }
                    player.setPlaybackSpeed(currentPlaybackSpeed)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val pos = player.currentPosition
                if (pos > 0L && !player.isCurrentMediaItemLive) {
                    pendingRestorePositionMs = pos
                    restorePending = true
                }
                isPlaying = false
                isBuffering = false
                if (!useCompatibilityRenderer && isVideoRendererOrCodecError(error, posterVisible)) {
                    viewModel.switchToSafeAvcFallback(alreadyUsingCompatibilityRenderer = false)
                    useCompatibilityRenderer = true
                    return
                }
                viewModel.onPlaybackFailed(error.localizedMessage ?: error.errorCodeName)
            }
        }
        player.addListener(listener)
        onDispose {
            if (boundSessionNonce == viewModel.uiState.value.playbackSessionNonce) {
                val playerPos = player.currentPosition.coerceAtLeast(0L)
                val snapshotPos = if (restorePending) {
                    maxOf(pendingRestorePositionMs.coerceAtLeast(0L), playerPos)
                } else {
                    playerPos
                }
                viewModel.savePlaybackSnapshot(
                    positionMs = snapshotPos,
                    autoPlay = currentShouldAutoPlay
                )
            }
            mediaSession.release()
            player.removeListener(listener)
            player.release()
        }
    }

    // Lifecycle observer: release ExoPlayer & MediaCodec decoders on ON_STOP (e.g. when pushing
    // another PlayerRoute on the backstack) and cleanly restore/refresh when returning on ON_START.
    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    if (!isStarted) {
                        val restorePos = viewModel.savedPositionMs
                        pendingRestorePositionMs = restorePos
                        restorePending = restorePos > 0L
                        shouldAutoPlay = viewModel.savedAutoPlay
                        pausedByLifecycle = false
                        val src = currentActiveSource
                        if (!currentOfflineOnly && src != null && !MediaSelection.isFreshRemoteSource(src)) {
                            viewModel.retryDetails(force = false)
                        }
                        isStarted = true
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (pausedByLifecycle) {
                        pausedByLifecycle = false
                        exoPlayer?.let { player ->
                            if (!player.playWhenReady && currentShouldAutoPlay) {
                                player.play()
                            }
                        }
                    }
                }
                Lifecycle.Event.ON_PAUSE -> {
                    exoPlayer?.let { player ->
                        val wasAutoPlay = currentShouldAutoPlay || player.playWhenReady
                        if (wasAutoPlay && player.playWhenReady) {
                            pausedByLifecycle = true
                        }
                        val playerPos = player.currentPosition.coerceAtLeast(0L)
                        val snapshotPos = if (restorePending) {
                            maxOf(pendingRestorePositionMs.coerceAtLeast(0L), playerPos)
                        } else {
                            playerPos
                        }
                        viewModel.savePlaybackSnapshot(
                            positionMs = snapshotPos,
                            autoPlay = wasAutoPlay
                        )
                        if (player.isPlaying || player.playWhenReady) {
                            player.pause()
                        }
                    }
                }
                Lifecycle.Event.ON_STOP -> {
                    exoPlayer?.let { player ->
                        val playerPos = player.currentPosition.coerceAtLeast(0L)
                        val snapshotPos = if (restorePending) {
                            maxOf(pendingRestorePositionMs.coerceAtLeast(0L), playerPos)
                        } else {
                            playerPos
                        }
                        viewModel.savePlaybackSnapshot(
                            positionMs = snapshotPos,
                            autoPlay = currentShouldAutoPlay
                        )
                    }
                    pausedByLifecycle = false
                    isPlaying = false
                    isBuffering = false
                    isStarted = false
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Observe live network changes during playback so ABR ceiling and audio cap adapt seamlessly
    LaunchedEffect(context, state.offlineOnly) {
        if (!state.offlineOnly) {
            NetworkPolicy.observeNetworkProfile(context).collect { profile ->
                viewModel.updateNetworkProfile(profile)
            }
        }
    }

    // Keep MediaSession metadata updated without interrupting playback
    LaunchedEffect(exoPlayer, state.title, state.channel, state.thumbnail) {
        val player = exoPlayer ?: return@LaunchedEffect
        val artwork = state.thumbnail.takeIf { it.isNotBlank() }?.let { runCatching { it.toUri() }.getOrNull() }
        player.playlistMetadata = MediaMetadata.Builder()
            .setTitle(state.title)
            .setArtist(state.channel.ifBlank { "YouTube" })
            .apply { artwork?.let(::setArtworkUri) }
            .build()
    }

    // Reset transient playback UI state cleanly when switching queue/playlist items or going online
    LaunchedEffect(state.playbackSessionNonce) {
        val snapshotPos = viewModel.savedPositionMs
        currentPositionMs = snapshotPos
        pendingRestorePositionMs = snapshotPos
        restorePending = snapshotPos > 0L
        shouldAutoPlay = viewModel.savedAutoPlay
        pausedByLifecycle = false
        durationMs = 0L
        isPlaying = false
        isEnded = false
        isBuffering = !state.offlineOnly
        posterVisible = true
        isScrubbing = false
        seekBurst = null
        descriptionExpanded = false
        showQualitySheet = false
        showCaptionsSheet = false
        autoAdvanceSecondsLeft = null
        controlsInteractionToken++
    }

    // Immediately stop stale audio when switching to an item whose streams are still resolving
    LaunchedEffect(exoPlayer, state.playbackSessionNonce, state.activeSource == null) {
        if (exoPlayer != null && state.activeSource == null) {
            exoPlayer.stop()
            exoPlayer.clearMediaItems()
            loadedSessionKey = null
        }
    }

    // Load media source whenever activeSource, playbackSessionNonce, or active exoPlayer instance changes
    val activeSource = state.activeSource
    LaunchedEffect(
        state.videoId,
        state.playbackSessionNonce,
        exoPlayer,
        activeSource?.uri,
        activeSource?.audioUri,
        activeSource?.dashManifestXml,
        activeSource?.contentType,
        state.candidateIndex
    ) {
        val player = exoPlayer ?: return@LaunchedEffect
        if (activeSource == null) return@LaunchedEffect
        if (!state.offlineOnly && !MediaSelection.isFreshRemoteSource(activeSource)) {
            viewModel.retryDetails(force = false)
            return@LaunchedEffect
        }
        val currentSessionKey = state.videoId to state.playbackSessionNonce
        val sameVideoReload = loadedSessionKey == currentSessionKey
        val hadMediaLoaded = player.mediaItemCount > 0 && sameVideoReload
        val isLiveStream = state.details?.liveState == LiveState.LIVE || state.details?.livestream == true
        val rawPlayerDuration = if (sameVideoReload) {
            player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: durationMs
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
        if (startPositionMs > 0L) {
            currentPositionMs = startPositionMs
        }
        isScrubbing = false
        isEnded = false
        posterVisible = !hadMediaLoaded || posterVisible
        isBuffering = true
        loadedSessionKey = currentSessionKey

        val okHttpFactory = OkHttpDataSource.Factory(viewModel.streamingHttpClient as okhttp3.Call.Factory)
        if (activeSource.headers.isNotEmpty()) {
            okHttpFactory.setDefaultRequestProperties(activeSource.headers)
            activeSource.headers["User-Agent"]?.let { okHttpFactory.setUserAgent(it) }
        }
        val playbackCache = if (MediaPlaybackCache.isCacheableSource(activeSource, state.offlineOnly, isLiveStream)) {
            withContext(Dispatchers.IO) { MediaPlaybackCache.getCache(context) }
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
            DefaultDataSource.Factory(context, okHttpFactory)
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
            if (dashSource != null) {
                restorePending = false
                if (startPositionMs > 0L) {
                    player.setMediaSource(dashSource, startPositionMs)
                } else {
                    player.setMediaSource(dashSource)
                }
                player.playWhenReady = shouldAutoPlay
                player.prepare()
            } else {
                viewModel.onPlaybackFailed("Adaptive DASH manifest could not be parsed.")
            }
            return@LaunchedEffect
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
                    DefaultDataSource.Factory(context, audioHttp)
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
        restorePending = false
        if (startPositionMs > 0L) {
            player.setMediaSource(finalSource, startPositionMs)
        } else {
            player.setMediaSource(finalSource)
        }
        player.playWhenReady = shouldAutoPlay
        player.prepare()
    }

    // Apply seamless DASH/HLS resolution overrides or auto ABR ceiling once tracks settle,
    // without calling seekTo(currentPosition) which flushes already-downloaded buffers.
    LaunchedEffect(
        exoPlayer,
        trackSelector,
        state.selectedQualityHeight,
        state.autoMaxHeightCeiling,
        state.maxAudioBitrateBps,
        tracksGeneration,
        activeSource?.contentType
    ) {
        val player = exoPlayer ?: return@LaunchedEffect
        val selector = trackSelector ?: return@LaunchedEffect
        val isAdaptive = activeSource?.contentType == ContentType.DASH || activeSource?.contentType == ContentType.HLS
        if (!isAdaptive) return@LaunchedEffect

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
            .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            .clearVideoSizeConstraints()
            .setMaxAudioBitrate(state.maxAudioBitrateBps.toInt())

        if (targetHeight != null) {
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
                val exact = supported.filter { idx -> grp.getTrackFormat(idx).height == targetHeight }
                val candidates = if (exact.isNotEmpty()) {
                    exact
                } else if (supported.isNotEmpty() && targetHeight !in manifestHeights) {
                    val closestHeight = supported
                        .map { grp.getTrackFormat(it).height }
                        .filter { it <= targetHeight }
                        .maxOrNull()
                        ?: supported.minOf { grp.getTrackFormat(it).height }
                    supported.filter { idx -> grp.getTrackFormat(idx).height == closestHeight }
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
            } else {
                builder.setMaxVideoSize(Int.MAX_VALUE, targetHeight)
            }
        } else if (ceiling != null) {
            if (isPortraitVideo) {
                builder.setMaxVideoSize(ceiling, Int.MAX_VALUE)
            } else {
                builder.setMaxVideoSize(Int.MAX_VALUE, ceiling)
            }
        }
        val newParams = builder.build()
        if (selector.parameters != newParams) {
            selector.setParameters(newParams)
        }
    }

    // Progress-aware buffering stall watchdog: requires meaningful buffer progress (>= 0.75x
    // real-time) to reset idle time and bounds slow-trickle stalls with an overall buffering cap.
    LaunchedEffect(
        exoPlayer,
        activeSource?.uri,
        activeSource?.audioUri,
        activeSource?.dashManifestXml,
        activeSource?.contentType,
        state.candidateIndex,
        isBuffering,
        shouldAutoPlay,
        state.offlineOnly
    ) {
        val player = exoPlayer ?: return@LaunchedEffect
        if (activeSource == null || !isBuffering || !shouldAutoPlay || state.offlineOnly) return@LaunchedEffect
        var lastPosMs = player.currentPosition.coerceAtLeast(0L)
        var lastBufferedMs = player.bufferedPosition.coerceAtLeast(lastPosMs)
        var stalledIdleMs = 0L
        var totalBufferingWaitMs = 0L
        val pollIntervalMs = 2_000L
        while (isActive && isBuffering && shouldAutoPlay) {
            delay(pollIntervalMs)
            val curPosMs = player.currentPosition.coerceAtLeast(0L)
            val curBufMs = player.bufferedPosition.coerceAtLeast(curPosMs)
            if (player.isPlaying) {
                stalledIdleMs = 0L
                totalBufferingWaitMs = 0L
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
            val stallThresholdMs = if (posterVisible) 12_000L else 16_000L
            val trickleCapMs = if (posterVisible) 24_000L else 32_000L
            if (stalledIdleMs >= stallThresholdMs || totalBufferingWaitMs >= trickleCapMs) {
                val beforeCandidateIdx = viewModel.uiState.value.candidateIndex
                val switched = viewModel.onPlaybackStalled()
                val afterCandidateIdx = viewModel.uiState.value.candidateIndex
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

    // Periodic time & caption sync ONLY while actively playing
    LaunchedEffect(exoPlayer, activeSource?.uri, isPlaying) {
        val player = exoPlayer ?: return@LaunchedEffect
        while (isActive && isPlaying) {
            val pos = player.currentPosition.coerceAtLeast(0L)
            val rawDur = player.duration
            val dur = if (rawDur != C.TIME_UNSET && rawDur > 0L) rawDur else 0L
            if (!isScrubbing && seekBurst == null) {
                currentPositionMs = pos
            }
            if (dur > 0L) {
                durationMs = dur
                if (!player.isCurrentMediaItemLive) {
                    viewModel.recordProgress(pos, dur)
                }
            }
            delay(250L)
        }
    }

    val anyModalOpen = showDownloadSheet ||
        showDownloadedOptionsDialog ||
        showSpeedSheet ||
        showCaptionsSheet ||
        showQualitySheet ||
        showPlaylistSheet ||
        showQueueSheet

    // Auto-hide controls after 3.2s of inactivity while playing, not scrubbing, and no modal sheet open
    LaunchedEffect(showControls, isPlaying, isScrubbing, anyModalOpen, controlsInteractionToken) {
        if (showControls && isPlaying && !isScrubbing && !anyModalOpen) {
            delay(3200L)
            showControls = false
        }
    }

    val autoAdvanceEligible = isEnded &&
        !isPlaying &&
        state.autoplayNextEnabled &&
        state.nextQueueItem != null &&
        !anyModalOpen &&
        !autoAdvanceDismissedForVideo

    LaunchedEffect(autoAdvanceEligible, state.videoId, state.playbackSessionNonce, state.nextQueueItem?.videoId) {
        if (!autoAdvanceEligible) {
            autoAdvanceSecondsLeft = null
            return@LaunchedEffect
        }
        for (sec in 5 downTo 1) {
            autoAdvanceSecondsLeft = sec
            delay(1000L)
        }
        autoAdvanceSecondsLeft = null
        viewModel.playNext()
    }

    LaunchedEffect(state.feedbackMessage) {
        val msg = state.feedbackMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearFeedback()
        }
    }

    val displayedPositionMs = if (isScrubbing) scrubPositionMs else currentPositionMs
    val captionText = remember(displayedPositionMs, state.captionCues, state.selectedCaptionTrackId) {
        viewModel.captionAt(displayedPositionMs / 1000.0)
    }

    val isSubscribed = remember(subscriptions, state.details?.channelId, state.channel) {
        viewModel.isChannelSubscribed()
    }

    val isDownloaded = remember(downloads, state.videoId) {
        downloads.any { it.videoId == state.videoId && it.status == "completed" }
    }

    val subscribeClick = {
        val subbed = viewModel.toggleSubscription()
        triggerToast(
            Icons.Filled.CheckCircle,
            if (subbed) "Subscribed to ${state.channel}" else "Unsubscribed"
        )
    }
    val downloadClick = {
        if (isDownloaded) showDownloadedOptionsDialog = true else showDownloadSheet = true
    }

    val isLiveStream = state.details?.liveState == LiveState.LIVE || state.details?.livestream == true
    val isSeekable = exoPlayer != null && (!isLiveStream || durationMs > 0L)
    val isPortraitVideo = PlayerGestureMath.isPortraitVideo(videoWidth, videoHeight)

    val videoProps = VideoContainerProps(
        state = state,
        activeSource = activeSource,
        exoPlayer = exoPlayer,
        useCompatibilityRenderer = useCompatibilityRenderer,
        activity = activity,
        posterVisible = posterVisible,
        showControls = showControls,
        isPlaying = isPlaying,
        isEnded = isEnded,
        isBuffering = isBuffering,
        isSeekable = isSeekable,
        displayedPositionMs = displayedPositionMs,
        durationMs = durationMs,
        brightness = brightness,
        brightnessOverrideApplied = brightnessOverrideApplied,
        captionText = captionText,
        verticalGauge = verticalGauge,
        toastHud = toastHud,
        seekBurst = seekBurst,
        autoAdvanceSecondsLeft = autoAdvanceSecondsLeft,
        onToggleControls = {
            showControls = !showControls
            if (showControls) controlsInteractionToken++
        },
        onBackOrExitFullscreen = {
            controlsInteractionToken++
            if (state.isFullscreen) viewModel.setFullscreen(false) else onBack()
        },
        onToggleAspectRatio = {
            controlsInteractionToken++
            val nextFill = viewModel.toggleFillScreen()
            triggerToast(
                Icons.Outlined.AspectRatio,
                if (nextFill) "Fill screen" else "Fit to screen"
            )
        },
        onToggleFullscreen = {
            controlsInteractionToken++
            viewModel.toggleFullscreen()
        },
        onOpenCaptions = {
            controlsInteractionToken++
            showCaptionsSheet = true
        },
        onOpenSpeed = {
            controlsInteractionToken++
            showSpeedSheet = true
        },
        onOpenQuality = {
            controlsInteractionToken++
            showQualitySheet = true
        },
        onOpenQueue = {
            controlsInteractionToken++
            showQueueSheet = true
        },
        onToggleAutoplayNext = {
            controlsInteractionToken++
            val nextEnabled = viewModel.toggleAutoplayNext()
            triggerToast(
                if (nextEnabled) Icons.Filled.PlayCircle else Icons.Outlined.PauseCircle,
                if (nextEnabled) "Autoplay next: On" else "Autoplay next: Off"
            )
        },
        onPlayOnline = {
            controlsInteractionToken++
            shouldAutoPlay = true
            pendingRestorePositionMs = 0L
            restorePending = false
            onPlayOnline()
        },
        onRetryDetails = {
            controlsInteractionToken++
            shouldAutoPlay = true
            exoPlayer?.playWhenReady = true
            viewModel.retryDetails()
        },
        onPlayPause = {
            val player = exoPlayer ?: return@VideoContainerProps
            controlsInteractionToken++
            if (player.isPlaying) {
                shouldAutoPlay = false
                player.pause()
            } else {
                if (player.playbackState == Player.STATE_ENDED) {
                    isEnded = false
                    autoAdvanceDismissedForVideo = false
                    player.seekTo(0L)
                    currentPositionMs = 0L
                }
                shouldAutoPlay = true
                player.play()
            }
        },
        onPrevious = {
            controlsInteractionToken++
            shouldAutoPlay = true
            pendingRestorePositionMs = 0L
            restorePending = false
            if (viewModel.playPrevious()) {
                autoAdvanceSecondsLeft = null
            }
        },
        onNext = {
            controlsInteractionToken++
            shouldAutoPlay = true
            pendingRestorePositionMs = 0L
            restorePending = false
            if (viewModel.playNext()) {
                autoAdvanceSecondsLeft = null
            }
        },
        onPlayNextNow = {
            controlsInteractionToken++
            shouldAutoPlay = true
            pendingRestorePositionMs = 0L
            restorePending = false
            autoAdvanceSecondsLeft = null
            viewModel.playNext()
        },
        onCancelAutoAdvance = {
            controlsInteractionToken++
            autoAdvanceDismissedForVideo = true
            autoAdvanceSecondsLeft = null
        },
        onSeekBy = { deltaMs ->
            val player = exoPlayer ?: return@VideoContainerProps
            if (isLiveStream && durationMs <= 0L) return@VideoContainerProps
            isEnded = false
            autoAdvanceDismissedForVideo = false
            if (showControls) controlsInteractionToken++
            val maxDur = player.duration.takeIf { it > 0L } ?: durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
            val nextBurst = PlayerGestureMath.accumulateSeekBurst(
                previous = seekBurst,
                deltaMs = deltaMs,
                livePlayerPosMs = player.currentPosition.coerceAtLeast(0L),
                maxDurationMs = maxDur,
                nowMs = SystemClock.uptimeMillis()
            )
            seekBurst = nextBurst
            currentPositionMs = nextBurst.targetPositionMs
            player.seekTo(nextBurst.targetPositionMs)
        },
        onScrubChange = { target ->
            isScrubbing = true
            scrubPositionMs = target
        },
        onScrubFinish = {
            controlsInteractionToken++
            isEnded = false
            autoAdvanceDismissedForVideo = false
            exoPlayer?.seekTo(scrubPositionMs)
            currentPositionMs = scrubPositionMs
            isScrubbing = false
        },
        onDragStartBrightness = {
            if (!brightnessOverrideApplied) {
                val windowCurrent = activity?.window?.attributes?.screenBrightness
                brightness = if (windowCurrent != null && windowCurrent >= 0f) {
                    windowCurrent.coerceIn(PlayerGestureMath.MIN_BRIGHTNESS, PlayerGestureMath.MAX_BRIGHTNESS)
                } else {
                    readSystemScreenBrightnessFraction(context)
                }
            }
        },
        onAdjustBrightness = { delta ->
            val next = PlayerGestureMath.applyBrightnessDelta(brightness, delta)
            brightness = next
            brightnessOverrideApplied = true
            activity?.window?.let { win ->
                val attrs = win.attributes
                attrs.screenBrightness = next
                win.attributes = attrs
            }
            val pct = (next * 100f).roundToInt().coerceIn(2, 100)
            verticalGauge = VerticalGaugeHud(
                mode = PlayerDragMode.BRIGHTNESS,
                fraction = next,
                displayPercent = pct,
                label = "${pct}%",
                token = ++gaugeToken
            )
        },
        onSyncVolumeStart = {
            audioManager?.let { am ->
                val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                val curStep = am.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, maxVol)
                lastAppliedVolumeStep = curStep
                dragVolumeFraction = curStep.toFloat() / maxVol.toFloat()
            }
        },
        onAdjustVolume = { delta ->
            val am = audioManager
            val maxVol = am?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
            val (nextFraction, targetStep) = PlayerGestureMath.stepVolumeFraction(
                currentFraction = dragVolumeFraction,
                delta = delta,
                maxSteps = maxVol
            )
            dragVolumeFraction = nextFraction
            if (am != null && targetStep != lastAppliedVolumeStep) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, targetStep, 0)
                lastAppliedVolumeStep = targetStep
            }
            val pct = PlayerGestureMath.syncedVolumePercent(targetStep, maxVol)
            verticalGauge = VerticalGaugeHud(
                mode = PlayerDragMode.VOLUME,
                fraction = targetStep.toFloat() / maxVol.toFloat(),
                displayPercent = pct,
                label = if (targetStep == 0) "Mute" else "${pct}%",
                token = ++gaugeToken
            )
        }
    )

    // Preserve AndroidView(PlayerView) surface across fullscreen and rotation transitions
    val movableVideoSurface = remember {
        movableContentOf<Modifier, VideoContainerProps> { boxMod, props ->
            PlayerVideoContainer(modifier = boxMod, props = props)
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isWideLandscape = !state.isFullscreen && maxWidth >= 600.dp && maxWidth > maxHeight
            val wideMaxHeight = maxHeight
            val isCompactLandscapeHeight = wideMaxHeight < 480.dp

            when {
                state.isFullscreen -> {
                    movableVideoSurface(
                        Modifier
                            .fillMaxSize()
                            .background(Color.Black),
                        videoProps
                    )
                }
                isWideLandscape -> {
                    Row(
                        modifier = Modifier.fillMaxSize()
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(if (isCompactLandscapeHeight) 1.15f else 1.25f)
                                .fillMaxHeight()
                        ) {
                            // Keep video pinned at top of left pane so scrolling title/actions
                            // or comments on the right never hides the active video.
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color.Black)
                                    .statusBarsPadding(),
                                contentAlignment = Alignment.Center
                            ) {
                                val videoMaxHeightFraction = if (isCompactLandscapeHeight) 0.64f else 0.68f
                                val videoModifier = if (isPortraitVideo) {
                                    Modifier
                                        .fillMaxWidth()
                                        .height((wideMaxHeight * videoMaxHeightFraction).coerceAtLeast(180.dp))
                                } else {
                                    Modifier
                                        .heightIn(max = (wideMaxHeight * videoMaxHeightFraction).coerceAtLeast(180.dp))
                                        .aspectRatio(16f / 9f, matchHeightConstraintsFirst = true)
                                }
                                movableVideoSurface(
                                    videoModifier,
                                    videoProps.copy(isWideLandscape = true)
                                )
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .windowInsetsPadding(
                                        WindowInsets.safeDrawing.only(
                                            WindowInsetsSides.Start + WindowInsetsSides.Bottom
                                        )
                                    )
                                    .verticalScroll(rememberScrollState())
                            ) {
                                VideoInfoBlock(
                                    state = state,
                                    isSubscribed = isSubscribed,
                                    onToggleSubscribe = subscribeClick
                                )
                                VideoActionsRow(
                                    state = state,
                                    context = context,
                                    isLiked = isLiked,
                                    isSaved = isSaved,
                                    isDownloaded = isDownloaded,
                                    onToggleLike = { viewModel.toggleLike() },
                                    onToggleSave = { viewModel.toggleSave() },
                                    onOpenPlaylistSheet = { showPlaylistSheet = true },
                                    onOpenDownload = downloadClick
                                )
                            }
                        }
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .statusBarsPadding()
                                .windowInsetsPadding(
                                    WindowInsets.safeDrawing.only(
                                        WindowInsetsSides.End + WindowInsetsSides.Bottom
                                    )
                                ),
                            contentPadding = PaddingValues(bottom = 36.dp)
                        ) {
                            playerFeedDetailsItems(
                                state = state,
                                showNativeDiagnostics = showNativeDiagnostics,
                                onToggleDiagnostics = { showNativeDiagnostics = !showNativeDiagnostics },
                                descriptionExpanded = descriptionExpanded,
                                onToggleDescription = { descriptionExpanded = !descriptionExpanded },
                                onRetryDetails = { viewModel.retryDetails() },
                                onRetryStreamError = {
                                    shouldAutoPlay = true
                                    exoPlayer?.playWhenReady = true
                                    viewModel.retryDetails()
                                },
                                onPlayOnline = {
                                    shouldAutoPlay = true
                                    pendingRestorePositionMs = 0L
                                    restorePending = false
                                    onPlayOnline()
                                },
                                onRetryComments = { viewModel.retryComments() },
                                onLoadMoreComments = { viewModel.loadMoreComments() },
                                onRetryRelated = { viewModel.retryRelated() },
                                onOpenVideo = { rel ->
                                    shouldAutoPlay = true
                                    pendingRestorePositionMs = 0L
                                    restorePending = false
                                    onOpenVideo(rel)
                                },
                                onPrevious = {
                                    shouldAutoPlay = true
                                    pendingRestorePositionMs = 0L
                                    restorePending = false
                                    viewModel.playPrevious()
                                },
                                onNext = {
                                    shouldAutoPlay = true
                                    pendingRestorePositionMs = 0L
                                    restorePending = false
                                    viewModel.playNext()
                                },
                                onOpenQueue = { showQueueSheet = true }
                            )
                        }
                    }
                }
                else -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = innerPadding.calculateBottomPadding()),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color.Black)
                                .statusBarsPadding(),
                            contentAlignment = Alignment.Center
                        ) {
                            val maxHeightFraction = if (isPortraitVideo) 0.44f else 0.50f
                            val videoModifier = if (isPortraitVideo) {
                                Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 920.dp)
                                    .height((wideMaxHeight * maxHeightFraction).coerceAtLeast(210.dp))
                            } else {
                                Modifier
                                    .widthIn(max = 920.dp)
                                    .heightIn(max = (wideMaxHeight * maxHeightFraction).coerceAtLeast(180.dp))
                                    .aspectRatio(16f / 9f, matchHeightConstraintsFirst = false)
                            }
                            movableVideoSurface(
                                videoModifier,
                                videoProps
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.TopCenter
                        ) {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .widthIn(max = 720.dp),
                                contentPadding = PaddingValues(bottom = 36.dp)
                            ) {
                                item(key = "video_info") {
                                    VideoInfoBlock(
                                        state = state,
                                        isSubscribed = isSubscribed,
                                        onToggleSubscribe = subscribeClick
                                    )
                                }
                                item(key = "actions_row") {
                                    VideoActionsRow(
                                        state = state,
                                        context = context,
                                        isLiked = isLiked,
                                        isSaved = isSaved,
                                        isDownloaded = isDownloaded,
                                        onToggleLike = { viewModel.toggleLike() },
                                        onToggleSave = { viewModel.toggleSave() },
                                        onOpenPlaylistSheet = { showPlaylistSheet = true },
                                        onOpenDownload = downloadClick
                                    )
                                }
                                playerFeedDetailsItems(
                                    state = state,
                                    showNativeDiagnostics = showNativeDiagnostics,
                                    onToggleDiagnostics = { showNativeDiagnostics = !showNativeDiagnostics },
                                    descriptionExpanded = descriptionExpanded,
                                    onToggleDescription = { descriptionExpanded = !descriptionExpanded },
                                    onRetryDetails = { viewModel.retryDetails() },
                                    onRetryStreamError = {
                                        shouldAutoPlay = true
                                        exoPlayer?.playWhenReady = true
                                        viewModel.retryDetails()
                                    },
                                    onPlayOnline = {
                                        shouldAutoPlay = true
                                        pendingRestorePositionMs = 0L
                                        restorePending = false
                                        onPlayOnline()
                                    },
                                    onRetryComments = { viewModel.retryComments() },
                                    onLoadMoreComments = { viewModel.loadMoreComments() },
                                    onRetryRelated = { viewModel.retryRelated() },
                                    onOpenVideo = { rel ->
                                        shouldAutoPlay = true
                                        pendingRestorePositionMs = 0L
                                        restorePending = false
                                        onOpenVideo(rel)
                                    },
                                    onPrevious = {
                                        shouldAutoPlay = true
                                        pendingRestorePositionMs = 0L
                                        restorePending = false
                                        viewModel.playPrevious()
                                    },
                                    onNext = {
                                        shouldAutoPlay = true
                                        pendingRestorePositionMs = 0L
                                        restorePending = false
                                        viewModel.playNext()
                                    },
                                    onOpenQueue = { showQueueSheet = true }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    PlayerModalSheets(
        state = state,
        playlists = playlists,
        showDownloadSheet = showDownloadSheet,
        onDismissDownloadSheet = { showDownloadSheet = false },
        showDownloadedOptionsDialog = showDownloadedOptionsDialog,
        onDismissDownloadedOptionsDialog = { showDownloadedOptionsDialog = false },
        onOpenDownloadSheetFromDialog = { showDownloadSheet = true },
        showSpeedSheet = showSpeedSheet,
        onDismissSpeedSheet = { showSpeedSheet = false },
        onSelectSpeed = { selectedSpeed ->
            controlsInteractionToken++
            viewModel.setPlaybackSpeed(selectedSpeed)
            exoPlayer?.setPlaybackSpeed(selectedSpeed)
            triggerToast(Icons.Filled.FastForward, "${selectedSpeed}× Speed")
        },
        showCaptionsSheet = showCaptionsSheet,
        onDismissCaptionsSheet = { showCaptionsSheet = false },
        showQualitySheet = showQualitySheet,
        onDismissQualitySheet = { showQualitySheet = false },
        onSelectQualityOption = { option ->
            controlsInteractionToken++
            val chosen = state.allCandidates.getOrNull(option.candidateIndex)
            val isAdaptiveStay = (activeSource?.contentType == ContentType.DASH ||
                activeSource?.contentType == ContentType.HLS) &&
                option.candidateIndex == state.candidateIndex
            val needsReload = !isAdaptiveStay ||
                (!state.offlineOnly && chosen != null && !MediaSelection.isFreshRemoteSource(chosen))
            if (needsReload) {
                val pos = if (exoPlayer?.playbackState == Player.STATE_ENDED) {
                    0L
                } else {
                    exoPlayer?.currentPosition ?: -1L
                }
                if (pos >= 0L) {
                    pendingRestorePositionMs = pos
                    restorePending = true
                }
            }
            viewModel.selectQualityOption(option)
            triggerToast(Icons.Filled.Videocam, option.label)
        },
        showPlaylistSheet = showPlaylistSheet,
        onDismissPlaylistSheet = { showPlaylistSheet = false },
        showQueueSheet = showQueueSheet,
        onDismissQueueSheet = { showQueueSheet = false },
        onSelectQueueIndex = { index ->
            shouldAutoPlay = true
            pendingRestorePositionMs = 0L
            restorePending = false
            viewModel.playQueueIndex(index)
        },
        onRemoveQueueIndex = { index -> viewModel.removeFromQueue(index) },
        onToggleAutoplayNext = { viewModel.toggleAutoplayNext() },
        onToggleLoopQueue = { viewModel.toggleLoopQueue() },
        onOpenPlaylists = onOpenPlaylists,
        viewModel = viewModel
    )
}

@OptIn(UnstableApi::class)
@Composable
private fun PlayerVideoContainer(
    modifier: Modifier,
    props: VideoContainerProps
) {
    val state = props.state
    val activeSource = props.activeSource
    val exoPlayer = props.exoPlayer
    val activity = props.activity

    BoxWithConstraints(modifier = modifier) {
        val playerWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val playerHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val isCompactWidth = maxWidth < 430.dp
        val isCompactHeight = maxHeight < 270.dp
        val showNativeVideo = exoPlayer != null && activeSource != null && state.playbackError == null
        if (exoPlayer != null && activeSource != null && state.playbackError == null) {
            androidx.compose.runtime.key(props.useCompatibilityRenderer, exoPlayer) {
                AndroidView(
                    factory = { ctx ->
                        val view = if (props.useCompatibilityRenderer) {
                            LayoutInflater.from(ctx).inflate(
                                R.layout.hampvid_texture_player_view,
                                FrameLayout(ctx),
                                false
                            ) as PlayerView
                        } else {
                            PlayerView(ctx).apply {
                                useController = false
                            }
                        }
                        view.apply {
                            useController = false
                            player = exoPlayer
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        }
                    },
                    update = { view ->
                        if (view.player !== exoPlayer) {
                            view.player = exoPlayer
                        }
                        view.resizeMode = if (state.fillScreen) {
                            AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        } else {
                            AspectRatioFrameLayout.RESIZE_MODE_FIT
                        }
                    },
                    onRelease = { view ->
                        view.player = null
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        if ((!showNativeVideo || props.posterVisible) && state.thumbnail.isNotBlank()) {
            AsyncImage(
                model = state.thumbnail,
                contentDescription = state.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        // Gradient scrim
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Black.copy(alpha = 0.65f),
                            Color.Transparent,
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.85f)
                        )
                    )
                )
        )

        // Software brightness overlay fallback when no window is attached
        if (activity == null && props.brightnessOverrideApplied && props.brightness < 1.0f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = (1.0f - props.brightness).coerceIn(0f, 0.9f)))
            )
        }

        // Unified edge-safe gesture overlay (tap / cumulative double-tap seek / brightness & volume)
        PlayerGestureSurface(
            playerWidthPx = playerWidthPx,
            playerHeightPx = playerHeightPx,
            showNativeVideo = showNativeVideo,
            isSeekable = props.isSeekable,
            isFullscreen = state.isFullscreen,
            onToggleControls = props.onToggleControls,
            onSeekBy = props.onSeekBy,
            onDragStartBrightness = props.onDragStartBrightness,
            onAdjustBrightness = props.onAdjustBrightness,
            onSyncVolumeStart = props.onSyncVolumeStart,
            onAdjustVolume = props.onAdjustVolume
        )

        // Directional seek ripple overlay on left/right zones (never overlaps center controls)
        PlayerSeekRippleOverlay(seekBurst = props.seekBurst)

        // Vertical brightness / volume gauges on left/right edges (never overlaps center controls)
        PlayerVerticalGaugeOverlay(
            gauge = props.verticalGauge,
            isCompactHeight = isCompactHeight,
            isFullscreen = state.isFullscreen
        )

        // Top-center compact toast for speed, quality, aspect ratio, or subscription changes
        PlayerToastOverlay(
            toast = props.toastHud,
            topPadding = if (props.showControls) (if (isCompactHeight) 46.dp else 56.dp) else 14.dp
        )

        // Non-overlapping captions, buffering indicator, top bar, center transport, and bottom bar
        PlayerControlsLayer(
            props = props,
            showNativeVideo = showNativeVideo,
            isCompactWidth = isCompactWidth,
            isCompactHeight = isCompactHeight,
            isSeekable = props.isSeekable
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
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
