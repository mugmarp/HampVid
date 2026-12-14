package com.hamp.vid.ui.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.BrightnessHigh
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.FullscreenExit
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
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
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.session.MediaSession
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.hamp.vid.R
import com.hamp.vid.domain.LiveState
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.domain.PlaybackSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Immutable
private data class VideoContainerProps(
    val state: PlayerUiState,
    val activeSource: PlaybackSource?,
    val exoPlayer: ExoPlayer,
    val useCompatibilityRenderer: Boolean,
    val activity: Activity?,
    val audioManager: AudioManager?,
    val posterVisible: Boolean,
    val showControls: Boolean,
    val isPlaying: Boolean,
    val isBuffering: Boolean,
    val displayedPositionMs: Long,
    val durationMs: Long,
    val brightness: Float,
    val captionText: String,
    val hudOverlay: Pair<ImageVector, String>?,
    val onToggleControls: () -> Unit,
    val onBackOrExitFullscreen: () -> Unit,
    val onToggleAspectRatio: () -> Unit,
    val onToggleFullscreen: () -> Unit,
    val onOpenCaptions: () -> Unit,
    val onOpenSpeed: () -> Unit,
    val onOpenQuality: () -> Unit,
    val onPlayOnline: () -> Unit,
    val onRetryDetails: () -> Unit,
    val onPlayPause: () -> Unit,
    val onSeekBy: (Long) -> Unit,
    val onScrubChange: (Long) -> Unit,
    val onScrubFinish: () -> Unit,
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
    val scope = rememberCoroutineScope()

    var useCompatibilityRenderer by remember(state.videoId) { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(false) }
    var currentPositionMs by remember { mutableLongStateOf(viewModel.savedPositionMs) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPositionMs by remember { mutableLongStateOf(0L) }
    var posterVisible by remember { mutableStateOf(true) }
    var showControls by remember { mutableStateOf(true) }
    var shouldAutoPlay by remember { mutableStateOf(viewModel.savedAutoPlay) }
    var pendingRestorePositionMs by remember { mutableLongStateOf(viewModel.savedPositionMs) }
    var restorePending by remember { mutableStateOf(viewModel.savedPositionMs > 0L) }

    val exoPlayer = remember(context, useCompatibilityRenderer) {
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
        ExoPlayer.Builder(context, renderersFactory)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                playWhenReady = shouldAutoPlay
            }
    }

    val currentPlaybackSpeed by rememberUpdatedState(state.playbackSpeed)
    val currentIsScrubbing by rememberUpdatedState(isScrubbing)

    var brightness by remember(activity) {
        val current = activity?.window?.attributes?.screenBrightness
        mutableFloatStateOf(if (current != null && current >= 0f) current.coerceIn(0.05f, 1.0f) else 0.7f)
    }
    var volume by remember(audioManager) {
        val maxVol = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
        val curVol = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: maxVol
        mutableFloatStateOf((curVol.toFloat() / maxVol.toFloat()).coerceIn(0f, 1f))
    }
    var hudOverlay by remember { mutableStateOf<Pair<ImageVector, String>?>(null) }
    var hudToken by remember { mutableIntStateOf(0) }
    var descriptionExpanded by remember { mutableStateOf(false) }

    var showDownloadSheet by remember { mutableStateOf(false) }
    var showDownloadedOptionsDialog by remember { mutableStateOf(false) }
    var showSpeedSheet by remember { mutableStateOf(false) }
    var showCaptionsSheet by remember { mutableStateOf(false) }
    var showQualitySheet by remember { mutableStateOf(false) }
    var showPlaylistSheet by remember { mutableStateOf(false) }
    var showNativeDiagnostics by remember { mutableStateOf(false) }

    fun triggerHud(icon: ImageVector, label: String) {
        val token = ++hudToken
        hudOverlay = icon to label
        scope.launch {
            delay(1100L)
            if (hudToken == token) hudOverlay = null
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

    // Sync fullscreen orientation and system bars
    DisposableEffect(activity, state.isFullscreen) {
        val window = activity?.window
        val insetsController = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        if (state.isFullscreen && activity != null && insetsController != null) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            insetsController.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
        } else if (activity != null && insetsController != null) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            insetsController.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {}
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                shouldAutoPlay = playWhenReady
            }

            override fun onRenderedFirstFrame() {
                posterVisible = false
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                if (!currentIsScrubbing) {
                    currentPositionMs = newPosition.positionMs.coerceAtLeast(0L)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    val rawDuration = exoPlayer.duration
                    durationMs = if (rawDuration != C.TIME_UNSET && rawDuration > 0L) rawDuration else 0L
                    if (restorePending && !exoPlayer.isCurrentMediaItemLive) {
                        val target = if (durationMs > 0) {
                            pendingRestorePositionMs.coerceIn(0L, (durationMs - 100L).coerceAtLeast(0L))
                        } else {
                            pendingRestorePositionMs
                        }
                        exoPlayer.seekTo(target)
                        currentPositionMs = target
                        restorePending = false
                    } else {
                        if (restorePending) restorePending = false
                        if (!currentIsScrubbing) {
                            currentPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                        }
                    }
                    exoPlayer.setPlaybackSpeed(currentPlaybackSpeed)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val pos = exoPlayer.currentPosition
                if (pos > 0L && !exoPlayer.isCurrentMediaItemLive) {
                    pendingRestorePositionMs = pos
                    restorePending = true
                }
                isPlaying = false
                isBuffering = false
                if (!useCompatibilityRenderer && isVideoRendererOrCodecError(error, posterVisible)) {
                    viewModel.switchToSafeAvcFallback()
                    useCompatibilityRenderer = true
                    return
                }
                viewModel.onPlaybackFailed(error.localizedMessage ?: error.errorCodeName)
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            viewModel.savePlaybackSnapshot(
                positionMs = exoPlayer.currentPosition.coerceAtLeast(0L),
                autoPlay = shouldAutoPlay
            )
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    // Foreground MediaSession (tied to STARTED lifecycle for lockscreen/Bluetooth transport controls)
    // and foreground-only playback pause on ON_PAUSE.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, exoPlayer, context) {
        var mediaSession: MediaSession? = null
        fun ensureSession() {
            if (mediaSession == null) {
                mediaSession = MediaSession.Builder(context, exoPlayer)
                    .setId("hampvid_${System.identityHashCode(exoPlayer)}_${System.nanoTime()}")
                    .build()
            }
        }
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            ensureSession()
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> ensureSession()
                Lifecycle.Event.ON_PAUSE -> {
                    viewModel.savePlaybackSnapshot(
                        positionMs = exoPlayer.currentPosition.coerceAtLeast(0L),
                        autoPlay = shouldAutoPlay
                    )
                    if (exoPlayer.isPlaying) {
                        exoPlayer.pause()
                    }
                }
                Lifecycle.Event.ON_STOP -> {
                    mediaSession?.release()
                    mediaSession = null
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mediaSession?.release()
            mediaSession = null
        }
    }

    // Keep MediaSession metadata updated without interrupting playback
    LaunchedEffect(exoPlayer, state.title, state.channel, state.thumbnail) {
        val artwork = state.thumbnail.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() }
        exoPlayer.playlistMetadata = MediaMetadata.Builder()
            .setTitle(state.title)
            .setArtist(state.channel.ifBlank { "YouTube" })
            .apply { artwork?.let(::setArtworkUri) }
            .build()
    }

    // Load media source whenever activeSource or active exoPlayer instance changes
    val activeSource = state.activeSource
    LaunchedEffect(exoPlayer, activeSource?.uri, activeSource?.audioUri) {
        if (activeSource == null) return@LaunchedEffect
        isScrubbing = false
        posterVisible = true
        isBuffering = true
        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)
        if (activeSource.headers.isNotEmpty()) {
            httpFactory.setDefaultRequestProperties(activeSource.headers)
            activeSource.headers["User-Agent"]?.let { httpFactory.setUserAgent(it) }
        }
        val artwork = state.thumbnail.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() }
        val metadata = MediaMetadata.Builder()
            .setTitle(state.title)
            .setArtist(state.channel.ifBlank { "YouTube" })
            .apply { artwork?.let(::setArtworkUri) }
            .build()
        val videoItem = MediaItem.Builder()
            .setUri(activeSource.uri)
            .setMediaMetadata(metadata)
            .build()
        val dataSourceFactory = DefaultDataSource.Factory(context, httpFactory)
        val videoSource = DefaultMediaSourceFactory(dataSourceFactory)
            .createMediaSource(videoItem)
        val pairedAudioUri = activeSource.audioUri
        val finalSource = if (!pairedAudioUri.isNullOrBlank()) {
            val audioFactory = if (activeSource.audioHeaders.isNotEmpty() && activeSource.audioHeaders != activeSource.headers) {
                val audioHttp = DefaultHttpDataSource.Factory()
                    .setAllowCrossProtocolRedirects(true)
                    .setConnectTimeoutMs(15_000)
                    .setReadTimeoutMs(20_000)
                    .setDefaultRequestProperties(activeSource.audioHeaders)
                activeSource.audioHeaders["User-Agent"]?.let { audioHttp.setUserAgent(it) }
                DefaultDataSource.Factory(context, audioHttp)
            } else {
                dataSourceFactory
            }
            val audioSource = DefaultMediaSourceFactory(audioFactory)
                .createMediaSource(MediaItem.fromUri(pairedAudioUri))
            MergingMediaSource(true, videoSource, audioSource)
        } else {
            videoSource
        }
        exoPlayer.setMediaSource(finalSource)
        exoPlayer.playWhenReady = shouldAutoPlay
        exoPlayer.prepare()
    }

    // Periodic time & caption sync ONLY while actively playing
    LaunchedEffect(exoPlayer, activeSource?.uri, isPlaying) {
        while (isActive && isPlaying) {
            val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
            val rawDur = exoPlayer.duration
            val dur = if (rawDur != C.TIME_UNSET && rawDur > 0L) rawDur else 0L
            if (!isScrubbing) {
                currentPositionMs = pos
            }
            if (dur > 0L) {
                durationMs = dur
                if (!exoPlayer.isCurrentMediaItemLive) {
                    viewModel.recordProgress(pos, dur)
                }
            }
            delay(250L)
        }
    }

    // Auto-hide controls after 3s while playing and not scrubbing
    LaunchedEffect(showControls, isPlaying, isScrubbing) {
        if (showControls && isPlaying && !isScrubbing) {
            delay(3000L)
            showControls = false
        }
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
        triggerHud(
            Icons.Filled.CheckCircle,
            if (subbed) "Subscribed to ${state.channel}" else "Unsubscribed"
        )
    }
    val downloadClick = {
        if (isDownloaded) showDownloadedOptionsDialog = true else showDownloadSheet = true
    }

    val videoProps = VideoContainerProps(
        state = state,
        activeSource = activeSource,
        exoPlayer = exoPlayer,
        useCompatibilityRenderer = useCompatibilityRenderer,
        activity = activity,
        audioManager = audioManager,
        posterVisible = posterVisible,
        showControls = showControls,
        isPlaying = isPlaying,
        isBuffering = isBuffering,
        displayedPositionMs = displayedPositionMs,
        durationMs = durationMs,
        brightness = brightness,
        captionText = captionText,
        hudOverlay = hudOverlay,
        onToggleControls = { showControls = !showControls },
        onBackOrExitFullscreen = {
            if (state.isFullscreen) viewModel.setFullscreen(false) else onBack()
        },
        onToggleAspectRatio = {
            val nextFill = viewModel.toggleFillScreen()
            triggerHud(
                Icons.Outlined.AspectRatio,
                if (nextFill) "Fill screen" else "Fit to screen"
            )
        },
        onToggleFullscreen = { viewModel.toggleFullscreen() },
        onOpenCaptions = { showCaptionsSheet = true },
        onOpenSpeed = { showSpeedSheet = true },
        onOpenQuality = { showQualitySheet = true },
        onPlayOnline = onPlayOnline,
        onRetryDetails = {
            shouldAutoPlay = true
            exoPlayer.playWhenReady = true
            viewModel.retryDetails()
        },
        onPlayPause = {
            if (exoPlayer.isPlaying) {
                shouldAutoPlay = false
                exoPlayer.pause()
            } else {
                shouldAutoPlay = true
                exoPlayer.play()
            }
        },
        onSeekBy = { deltaMs ->
            val cur = exoPlayer.currentPosition.coerceAtLeast(0L)
            val maxDur = exoPlayer.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
            val nextPos = (cur + deltaMs).coerceIn(0L, maxDur)
            exoPlayer.seekTo(nextPos)
            currentPositionMs = nextPos
            if (deltaMs < 0) {
                triggerHud(Icons.Filled.FastRewind, "-10s")
            } else {
                triggerHud(Icons.Filled.FastForward, "+10s")
            }
        },
        onScrubChange = { target ->
            isScrubbing = true
            scrubPositionMs = target
        },
        onScrubFinish = {
            exoPlayer.seekTo(scrubPositionMs)
            currentPositionMs = scrubPositionMs
            isScrubbing = false
        },
        onAdjustBrightness = { delta ->
            brightness = (brightness + delta).coerceIn(0.05f, 1.0f)
            activity?.window?.let { win ->
                val attrs = win.attributes
                attrs.screenBrightness = brightness
                win.attributes = attrs
            }
            triggerHud(
                Icons.Outlined.BrightnessHigh,
                "Brightness: ${Math.round(brightness * 100)}%"
            )
        },
        onSyncVolumeStart = {
            audioManager?.let { am ->
                val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                volume = (am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVol.toFloat()).coerceIn(0f, 1f)
            }
        },
        onAdjustVolume = { delta ->
            volume = (volume + delta).coerceIn(0f, 1f)
            audioManager?.let { am ->
                val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                val targetVol = Math.round(volume * maxVol).coerceIn(0, maxVol)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
            }
            triggerHud(
                Icons.AutoMirrored.Filled.VolumeUp,
                "Volume: ${Math.round(volume * 100)}%"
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
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(
                                WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
                            )
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1.25f)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState())
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color.Black)
                                    .statusBarsPadding(),
                                contentAlignment = Alignment.Center
                            ) {
                                movableVideoSurface(
                                    Modifier
                                        .heightIn(max = (wideMaxHeight * 0.72f).coerceAtLeast(180.dp))
                                        .aspectRatio(16f / 9f, matchHeightConstraintsFirst = true),
                                    videoProps
                                )
                            }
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
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .statusBarsPadding(),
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
                                    exoPlayer.playWhenReady = true
                                    viewModel.retryDetails()
                                },
                                onPlayOnline = onPlayOnline,
                                onRetryComments = { viewModel.retryComments() },
                                onLoadMoreComments = { viewModel.loadMoreComments() },
                                onRetryRelated = { viewModel.retryRelated() },
                                onOpenVideo = onOpenVideo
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
                            movableVideoSurface(
                                Modifier
                                    .widthIn(max = 920.dp)
                                    .heightIn(max = (wideMaxHeight * 0.52f).coerceAtLeast(160.dp))
                                    .aspectRatio(16f / 9f, matchHeightConstraintsFirst = false),
                                videoProps
                            )
                        }
                        Box(
                            modifier = Modifier.fillMaxSize(),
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
                                        exoPlayer.playWhenReady = true
                                        viewModel.retryDetails()
                                    },
                                    onPlayOnline = onPlayOnline,
                                    onRetryComments = { viewModel.retryComments() },
                                    onLoadMoreComments = { viewModel.loadMoreComments() },
                                    onRetryRelated = { viewModel.retryRelated() },
                                    onOpenVideo = onOpenVideo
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
            viewModel.setPlaybackSpeed(selectedSpeed)
            exoPlayer.setPlaybackSpeed(selectedSpeed)
            triggerHud(Icons.Filled.FastForward, "${selectedSpeed}× Speed")
        },
        showCaptionsSheet = showCaptionsSheet,
        onDismissCaptionsSheet = { showCaptionsSheet = false },
        showQualitySheet = showQualitySheet,
        onDismissQualitySheet = { showQualitySheet = false },
        onSelectQuality = { idx, label ->
            val chosen = state.allCandidates.getOrNull(idx)
            val needsReload = idx != state.candidateIndex ||
                (!state.offlineOnly && chosen != null && !MediaSelection.isFreshRemoteSource(chosen))
            if (needsReload) {
                val pos = exoPlayer.currentPosition
                if (pos >= 0L) {
                    pendingRestorePositionMs = pos
                    restorePending = true
                }
            }
            viewModel.selectCandidate(idx)
            triggerHud(Icons.Filled.Videocam, label)
        },
        showPlaylistSheet = showPlaylistSheet,
        onDismissPlaylistSheet = { showPlaylistSheet = false },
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
    val audioManager = props.audioManager
    val controlsCutoutPadding = if (state.isFullscreen) Modifier.displayCutoutPadding() else Modifier

    BoxWithConstraints(modifier = modifier) {
        val playerWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val playerHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val showNativeVideo = activeSource != null && state.playbackError == null

        if (showNativeVideo) {
            androidx.compose.runtime.key(props.useCompatibilityRenderer, exoPlayer) {
                AndroidView(
                    factory = { ctx ->
                        val view = if (props.useCompatibilityRenderer) {
                            LayoutInflater.from(ctx).inflate(
                                R.layout.hampvid_texture_player_view,
                                null,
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
        if (activity == null && props.brightness < 1.0f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = (1.0f - props.brightness).coerceIn(0f, 0.9f)))
            )
        }

        // Gesture overlay (double-tap seek + vertical swipe brightness/volume)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(playerWidthPx, showNativeVideo) {
                    detectTapGestures(
                        onTap = { props.onToggleControls() },
                        onDoubleTap = { offset ->
                            if (!showNativeVideo) return@detectTapGestures
                            if (offset.x < playerWidthPx * 0.4f) {
                                props.onSeekBy(-10_000L)
                            } else if (offset.x > playerWidthPx * 0.6f) {
                                props.onSeekBy(10_000L)
                            }
                        }
                    )
                }
                .pointerInput(playerWidthPx, playerHeightPx, activity, audioManager) {
                    var startX = 0f
                    detectVerticalDragGestures(
                        onDragStart = { startOffset ->
                            startX = startOffset.x
                            props.onSyncVolumeStart()
                        },
                        onVerticalDrag = { _, dragAmount ->
                            val delta = -dragAmount / playerHeightPx
                            if (startX < playerWidthPx * 0.45f) {
                                props.onAdjustBrightness(delta)
                            } else if (startX > playerWidthPx * 0.55f) {
                                props.onAdjustVolume(delta)
                            }
                        }
                    )
                }
        )

        // WebVTT Caption Overlay
        if (props.captionText.isNotBlank() && showNativeVideo) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        start = 16.dp,
                        end = 16.dp,
                        bottom = if (props.showControls) 64.dp else 18.dp
                    )
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.Black.copy(alpha = 0.8f))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    text = props.captionText,
                    color = Color.White,
                    fontSize = 15.sp,
                    textAlign = TextAlign.Center
                )
            }
        }

        // HUD Pill (seek, brightness, volume, speed, quality)
        AnimatedVisibility(
            visible = props.hudOverlay != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            props.hudOverlay?.let { (icon, label) ->
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color.Black.copy(alpha = 0.82f))
                        .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(24.dp))
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(imageVector = icon, contentDescription = null, tint = Color.White)
                    Text(
                        text = label,
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall
                    )
                }
            }
        }

        // Top Player Bar
        AnimatedVisibility(
            visible = props.showControls,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(controlsCutoutPadding)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = props.onBackOrExitFullscreen,
                    modifier = Modifier.testTag("player_back_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.KeyboardArrowDown,
                        contentDescription = if (state.isFullscreen) "Exit fullscreen" else "Close player",
                        tint = Color.White,
                        modifier = Modifier.size(28.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f).padding(horizontal = 6.dp)) {
                    Text(
                        text = state.title,
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (state.channel.isNotBlank()) {
                        Text(
                            text = state.channel,
                            color = Color.White.copy(alpha = 0.72f),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (showNativeVideo) {
                    PlayerControlPill(
                        onClick = props.onToggleAspectRatio,
                        testTag = "player_aspect_button"
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AspectRatio,
                            contentDescription = "Toggle aspect ratio",
                            tint = if (state.fillScreen) MaterialTheme.colorScheme.primary else Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                if (!state.offlineOnly) {
                    PlayerControlPill(
                        onClick = props.onOpenCaptions,
                        testTag = "player_captions_button"
                    ) {
                        Text(
                            text = "CC",
                            color = if (state.selectedCaptionTrack != null) MaterialTheme.colorScheme.primary else Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (showNativeVideo) {
                    PlayerControlPill(
                        onClick = props.onOpenSpeed,
                        testTag = "player_speed_button"
                    ) {
                        Text(
                            text = if (state.playbackSpeed == 1.0f) "1×" else "${state.playbackSpeed}×",
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (activeSource != null) {
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(role = Role.Button, onClick = props.onOpenQuality)
                            .testTag("player_quality_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
                                .border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = activeSource.qualityLabel,
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }

        // Center Play / Pause / Retry
        AnimatedVisibility(
            visible = props.showControls,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            if (!showNativeVideo) {
                if (state.detailsLoading) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(color = Color.White)
                        Text(
                            text = "Loading video…",
                            color = Color.White,
                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                } else {
                    Button(
                        onClick = {
                            if (state.offlineOnly) props.onPlayOnline() else props.onRetryDetails()
                        },
                        shape = RoundedCornerShape(24.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        modifier = Modifier.testTag("player_retry_playback_button")
                    ) {
                        Icon(imageVector = Icons.Filled.Refresh, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (state.offlineOnly) "Play online" else "Retry playback")
                    }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(28.dp)
                ) {
                    IconButton(
                        onClick = { props.onSeekBy(-10_000L) },
                        modifier = Modifier.testTag("player_rewind_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.FastRewind,
                            contentDescription = "Rewind 10 seconds",
                            tint = Color.White,
                            modifier = Modifier.size(34.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(58.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.16f))
                            .border(1.5.dp, Color.White.copy(alpha = 0.35f), CircleShape)
                            .clickable(role = Role.Button, onClick = props.onPlayPause)
                            .testTag("player_play_pause_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        if (props.isBuffering) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(28.dp),
                                strokeWidth = 2.5.dp,
                                color = Color.White
                            )
                        } else {
                            Icon(
                                imageVector = if (props.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (props.isPlaying) "Pause" else "Play",
                                tint = Color.White,
                                modifier = Modifier.size(34.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = { props.onSeekBy(10_000L) },
                        modifier = Modifier.testTag("player_forward_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.FastForward,
                            contentDescription = "Forward 10 seconds",
                            tint = Color.White,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }
            }
        }

        // Bottom Seek Bar / Live Indicator & Fullscreen Toggle
        AnimatedVisibility(
            visible = props.showControls && showNativeVideo,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            val isLive = state.details?.liveState == LiveState.LIVE || state.details?.livestream == true
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(controlsCutoutPadding)
                    .padding(horizontal = 10.dp, vertical = 2.dp)
            ) {
                if (!isLive || props.durationMs > 0L) {
                    val sliderMax = props.durationMs.takeIf { it > 0 }?.toFloat() ?: 1f
                    Slider(
                        value = props.displayedPositionMs.coerceIn(0L, props.durationMs.coerceAtLeast(1L)).toFloat(),
                        onValueChange = { newVal -> props.onScrubChange(newVal.toLong()) },
                        onValueChangeFinished = props.onScrubFinish,
                        enabled = props.durationMs > 0L,
                        valueRange = 0f..sliderMax,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                            inactiveTrackColor = Color.White.copy(alpha = 0.28f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("player_seek_slider")
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isLive) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(MaterialTheme.colorScheme.primary)
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "LIVE",
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = if (props.durationMs > 0L) formatPlayerTime(props.durationMs) else "Streaming",
                                color = Color.White.copy(alpha = 0.85f),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    } else {
                        Text(
                            text = "${formatPlayerTime(props.displayedPositionMs)} / ${
                                if (props.durationMs > 0L) formatPlayerTime(props.durationMs) else state.details?.duration ?: "--:--"
                            }",
                            color = Color.White.copy(alpha = 0.85f),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                    IconButton(
                        onClick = props.onToggleFullscreen,
                        modifier = Modifier.testTag("player_fullscreen_button")
                    ) {
                        Icon(
                            imageVector = if (state.isFullscreen) {
                                Icons.Outlined.FullscreenExit
                            } else {
                                Icons.Outlined.Fullscreen
                            },
                            contentDescription = if (state.isFullscreen) "Exit fullscreen" else "Enter fullscreen",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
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
