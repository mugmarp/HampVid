package com.hamp.vid.ui.shorts

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.view.LayoutInflater
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import androidx.compose.ui.semantics.contentDescription as semanticsContentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.hamp.vid.R
import com.hamp.vid.data.PlaybackPreferences
import com.hamp.vid.data.ShortsSupport
import com.hamp.vid.data.cache.MediaPlaybackCache
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.domain.LiveVideoDetails
import com.hamp.vid.playback.PlaybackEngineController
import com.hamp.vid.playback.PlaybackHostState
import com.hamp.vid.ui.theme.HampVidColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private const val SHORTS_AUTO_ADVANCE_SECONDS = 3

@OptIn(UnstableApi::class)
@Composable
fun ShortsPlayerScreen(
    viewModel: ShortsPlayerViewModel,
    onBack: () -> Unit,
    onOpenInFullPlayer: (LiveVideo, positionMs: Long) -> Unit,
    onSaveOfflineShort: ((LiveVideo, LiveVideoDetails?) -> Unit)? = null,
    onOpenChannel: (String, String, String) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val likedIds by viewModel.likedVideoIds.collectAsStateWithLifecycle()
    val dislikedIds by viewModel.dislikedVideoIds.collectAsStateWithLifecycle()
    val savedIds by viewModel.savedVideoIds.collectAsStateWithLifecycle()
    val maxQualityPref by viewModel.maxAutoQualityHeight.collectAsStateWithLifecycle()
    val dataSaverEnabled by viewModel.dataSaverMode.collectAsStateWithLifecycle()
    val autoAdvanceEnabled by viewModel.shortsAutoAdvance.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    BackHandler(onBack = onBack)

    // Keep Shorts in portrait fullscreen with transient system bars, restoring on exit.
    DisposableEffect(activity) {
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        val prevOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        controller?.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
            activity?.requestedOrientation = prevOrientation
        }
    }

    LaunchedEffect(state.snackbarMessage) {
        val msg = state.snackbarMessage ?: return@LaunchedEffect
        viewModel.clearSnackbar()
        snackbarHostState.showSnackbar(msg)
    }

    val effectiveMaxHeight = remember(maxQualityPref, dataSaverEnabled) {
        when {
            dataSaverEnabled && maxQualityPref in 1..PlaybackPreferences.DATA_SAVER_MAX_HEIGHT -> maxQualityPref
            dataSaverEnabled -> PlaybackPreferences.DATA_SAVER_MAX_HEIGHT
            maxQualityPref > 0 -> maxQualityPref
            else -> 720
        }
    }

    val trackSelector = remember(context) {
        DefaultTrackSelector(
            context.applicationContext,
            AdaptiveTrackSelection.Factory(8_000, 8_000, 8_000, 0.72f)
        )
    }

    LaunchedEffect(trackSelector, effectiveMaxHeight, dataSaverEnabled) {
        trackSelector.parameters = trackSelector.buildUponParameters()
            .setMaxVideoSize(Int.MAX_VALUE, effectiveMaxHeight)
            .setMaxAudioBitrate(if (dataSaverEnabled) 128_000 else 192_000)
            .build()
    }

    val exoPlayer = remember(context, trackSelector) {
        val appCtx = context.applicationContext
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        val renderersFactory = DefaultRenderersFactory(appCtx)
            .setEnableDecoderFallback(true)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(8_000, 25_000, 900, 2_000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        val bandwidthMeter = MediaPlaybackCache.getBandwidthMeter(appCtx, 1_500_000L)
        ExoPlayer.Builder(appCtx, renderersFactory)
            .setTrackSelector(trackSelector)
            .setLoadControl(loadControl)
            .setBandwidthMeter(bandwidthMeter)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_OFF
                playWhenReady = true
            }
    }

    var isPlaying by remember { mutableStateOf(false) }
    var isEnded by remember { mutableStateOf(false) }
    var isMuted by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(true) }
    var renderedFirstFrameForId by remember { mutableStateOf<String?>(null) }
    var loadedSignature by remember { mutableStateOf<String?>(null) }
    var progressFraction by remember { mutableFloatStateOf(0f) }
    var isUserScrubbing by remember { mutableStateOf(false) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var showTapIndicator by remember { mutableStateOf(false) }
    var pausedByUserOrLifecycle by remember { mutableStateOf(false) }
    var showLikeBurst by remember { mutableStateOf(false) }
    var videoAspectRatio by remember { mutableFloatStateOf(9f / 16f) }
    var hasVideoSize by remember { mutableStateOf(false) }
    var autoAdvanceSecondsLeft by remember { mutableStateOf<Int?>(null) }
    var autoAdvanceDismissedForId by remember { mutableStateOf<String?>(null) }
    var autoAdvanceToken by remember { mutableIntStateOf(0) }

    val activeVideo = state.shorts.getOrNull(state.activeIndex)
    val latestActiveVideo by rememberUpdatedState(activeVideo)
    val latestShorts by rememberUpdatedState(state.shorts)

    DisposableEffect(exoPlayer, lifecycleOwner) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (playing) {
                    isEnded = false
                    pausedByUserOrLifecycle = false
                    autoAdvanceSecondsLeft = null
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (exoPlayer.duration > 0L) {
                    durationMs = exoPlayer.duration
                }
                if (playbackState == Player.STATE_ENDED) {
                    isEnded = true
                    isPlaying = false
                    progressFraction = 1f
                    pausedByUserOrLifecycle = false
                } else if (playbackState == Player.STATE_READY) {
                    isEnded = false
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val ratio = (videoSize.width.toFloat() * videoSize.pixelWidthHeightRatio) / videoSize.height.toFloat()
                    if (ratio.isFinite() && ratio > 0f) {
                        videoAspectRatio = ratio
                        hasVideoSize = true
                    }
                }
            }

            override fun onRenderedFirstFrame() {
                renderedFirstFrameForId = latestActiveVideo?.id
                isBuffering = false
            }

            override fun onPlayerError(error: PlaybackException) {
                latestActiveVideo?.let { video ->
                    viewModel.onPlaybackError(video.id, error.message)
                }
            }
        }
        exoPlayer.addListener(listener)

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    pausedByUserOrLifecycle = true
                    exoPlayer.pause()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    LaunchedEffect(exoPlayer, isMuted) {
        exoPlayer.volume = if (isMuted) 0f else 1f
    }

    val pagerState = rememberPagerState(
        initialPage = state.activeIndex.coerceIn(0, (state.shorts.size - 1).coerceAtLeast(0)),
        pageCount = { state.shorts.size }
    )

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                if (page in latestShorts.indices) {
                    viewModel.onPageSelected(page)
                }
            }
    }

    val activeMediaState = activeVideo?.let { state.mediaByVideoId[it.id] }
    LaunchedEffect(activeVideo?.id, activeMediaState) {
        val video = activeVideo ?: return@LaunchedEffect
        if (activeMediaState !is ShortMediaState.Ready) {
            exoPlayer.stop()
            exoPlayer.clearMediaItems()
            loadedSignature = null
            renderedFirstFrameForId = null
            progressFraction = 0f
            durationMs = 0L
            videoAspectRatio = 9f / 16f
            hasVideoSize = false
            isEnded = false
            autoAdvanceSecondsLeft = null
            autoAdvanceDismissedForId = null
            pausedByUserOrLifecycle = false
            isBuffering = activeMediaState is ShortMediaState.Loading || activeMediaState == null
            return@LaunchedEffect
        }
        val sig = "${video.id}#${activeMediaState.candidateIndex}#${activeMediaState.source.uri}#${activeMediaState.source.audioUri.orEmpty()}"
        if (sig == loadedSignature) return@LaunchedEffect

        loadedSignature = sig
        renderedFirstFrameForId = null
        progressFraction = 0f
        durationMs = 0L
        videoAspectRatio = 9f / 16f
        hasVideoSize = false
        isEnded = false
        autoAdvanceSecondsLeft = null
        autoAdvanceDismissedForId = null
        pausedByUserOrLifecycle = false
        isBuffering = true

        val hostState = PlaybackHostState(
            videoId = video.id,
            title = video.title,
            channel = video.channel,
            thumbnail = video.thumbnail,
            localUri = null,
            offlineOnly = false,
            playbackSessionNonce = activeMediaState.candidateIndex,
            candidateIndex = activeMediaState.candidateIndex,
            activeSource = activeMediaState.source,
            isLiveStream = false,
            hasPrevious = false,
            hasNext = false,
            autoplayNextEnabled = autoAdvanceEnabled,
            audioOnlyMode = false,
            selectedQualityHeight = null,
            autoMaxHeightCeiling = effectiveMaxHeight,
            maxAudioBitrateBps = if (dataSaverEnabled) 128_000L else 192_000L,
            initialBitrateEstimateBps = 1_500_000L,
            playbackSpeed = 1f
        )
        val buildResult = PlaybackEngineController.buildMediaSource(
            appCtx = context.applicationContext,
            callFactory = viewModel.streamingCallFactory,
            state = hostState,
            activeSource = activeMediaState.source,
            isLiveStream = false
        )
        if (latestActiveVideo?.id != video.id) return@LaunchedEffect
        when (buildResult) {
            is PlaybackEngineController.MediaSourceBuildResult.Success -> {
                exoPlayer.setMediaSource(buildResult.mediaSource)
                exoPlayer.playWhenReady = true
                exoPlayer.prepare()
            }
            is PlaybackEngineController.MediaSourceBuildResult.Failure -> {
                loadedSignature = null
                viewModel.onPlaybackError(video.id, buildResult.message)
            }
        }
    }

    // Buffering watchdog covers both initial-frame stalls and mid-stream freezes.
    LaunchedEffect(activeVideo?.id, activeMediaState, isBuffering, pausedByUserOrLifecycle) {
        val video = activeVideo ?: return@LaunchedEffect
        if (activeMediaState is ShortMediaState.Ready &&
            isBuffering &&
            !pausedByUserOrLifecycle
        ) {
            delay(12_000L)
            if (latestActiveVideo?.id == video.id &&
                !pausedByUserOrLifecycle &&
                exoPlayer.playbackState == Player.STATE_BUFFERING
            ) {
                viewModel.onPlaybackError(video.id, "Stream took too long to buffer. Tap Retry.")
            }
        }
    }

    LaunchedEffect(exoPlayer, activeVideo?.id, isUserScrubbing) {
        while (true) {
            if (!isUserScrubbing) {
                val dur = exoPlayer.duration
                val pos = exoPlayer.currentPosition
                if (dur > 0L) {
                    durationMs = dur
                    progressFraction = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                }
            }
            delay(150L)
        }
    }

    LaunchedEffect(showTapIndicator) {
        if (showTapIndicator) {
            delay(650L)
            showTapIndicator = false
        }
    }

    LaunchedEffect(showLikeBurst) {
        if (showLikeBurst) {
            delay(750L)
            showLikeBurst = false
        }
    }

    // Timed auto-advance countdown when a Short ends and auto-play is toggled ON.
    val hasNextShort = state.activeIndex + 1 in state.shorts.indices
    val autoAdvanceEligible = isEnded &&
        autoAdvanceEnabled &&
        hasNextShort &&
        !isUserScrubbing &&
        activeVideo != null &&
        autoAdvanceDismissedForId != activeVideo.id
    LaunchedEffect(autoAdvanceEligible, activeVideo?.id, state.activeIndex, autoAdvanceToken) {
        if (!autoAdvanceEligible) {
            autoAdvanceSecondsLeft = null
            return@LaunchedEffect
        }
        val currentId = activeVideo?.id
        val targetPage = state.activeIndex + 1
        for (sec in SHORTS_AUTO_ADVANCE_SECONDS downTo 1) {
            autoAdvanceSecondsLeft = sec
            delay(1000L)
        }
        autoAdvanceSecondsLeft = null
        if (latestActiveVideo?.id == currentId && targetPage in latestShorts.indices) {
            pagerState.animateScrollToPage(targetPage)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(HampVidColors.Background)
            .testTag("shorts_player_screen")
    ) {
        if (state.shorts.isEmpty()) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "No Shorts to play",
                    style = MaterialTheme.typography.titleMedium,
                    color = HampVidColors.PlayerOverlayForeground
                )
                Button(onClick = onBack, modifier = Modifier.testTag("shorts_empty_back_button")) {
                    Text("Go back")
                }
            }
        } else {
            VerticalPager(
                state = pagerState,
                beyondViewportPageCount = 1,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("shorts_vertical_pager")
            ) { page ->
                val short = state.shorts[page]
                val isCurrentPage = page == pagerState.settledPage && short.id == activeVideo?.id
                val pageMedia = state.mediaByVideoId[short.id]
                val isLiked = short.id in likedIds
                val isDisliked = short.id in dislikedIds
                val isSaved = short.id in savedIds
                val displayTitle = remember(short.title) { ShortsPlayerViewModel.cleanDisplayTitle(short.title) }
                // Wait for real video dimensions before zooming so square/landscape Shorts never flash cropped.
                val useZoom = isCurrentPage && hasVideoSize && videoAspectRatio in 0.42f..0.68f

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(HampVidColors.Background)
                        .pointerInput(isCurrentPage, short.id) {
                            detectTapGestures(
                                onTap = {
                                    if (isCurrentPage) {
                                        if (isEnded || exoPlayer.playbackState == Player.STATE_ENDED) {
                                            isEnded = false
                                            autoAdvanceSecondsLeft = null
                                            autoAdvanceDismissedForId = null
                                            autoAdvanceToken++
                                            pausedByUserOrLifecycle = false
                                            exoPlayer.seekTo(0L)
                                            exoPlayer.play()
                                            isPlaying = true
                                        } else if (exoPlayer.isPlaying) {
                                            pausedByUserOrLifecycle = true
                                            exoPlayer.pause()
                                            isPlaying = false
                                        } else {
                                            pausedByUserOrLifecycle = false
                                            exoPlayer.play()
                                            isPlaying = true
                                        }
                                        showTapIndicator = true
                                    }
                                },
                                onDoubleTap = {
                                    if (isCurrentPage) {
                                        viewModel.ensureLiked(short)
                                        showLikeBurst = true
                                    }
                                }
                            )
                        }
                ) {
                    if (isCurrentPage && pageMedia is ShortMediaState.Ready) {
                        AndroidView(
                            factory = { ctx ->
                                (LayoutInflater.from(ctx).inflate(R.layout.hampvid_texture_player_view, null) as PlayerView).apply {
                                    useController = false
                                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                    player = exoPlayer
                                }
                            },
                            update = { playerView ->
                                if (playerView.player !== exoPlayer) {
                                    playerView.player = exoPlayer
                                }
                                val targetResize = if (useZoom) {
                                    AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                } else {
                                    AspectRatioFrameLayout.RESIZE_MODE_FIT
                                }
                                if (playerView.resizeMode != targetResize) {
                                    playerView.resizeMode = targetResize
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    // Keep thumbnail visible until first frame renders; Fit preserves text inside burned-in frames.
                    val showThumbnail = !isCurrentPage || renderedFirstFrameForId != short.id
                    if (showThumbnail && short.thumbnail.isNotBlank()) {
                        AsyncImage(
                            model = short.thumbnail,
                            contentDescription = displayTitle,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .background(HampVidColors.Background)
                        )
                    }

                    // Stronger top and bottom scrims prevent collisions with bright/text-heavy frames.
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .height(132.dp)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        HampVidColors.Background.copy(alpha = 0.84f),
                                        HampVidColors.Background.copy(alpha = 0.42f),
                                        Color.Transparent
                                    )
                                )
                            )
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(276.dp)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        HampVidColors.Background.copy(alpha = 0.50f),
                                        HampVidColors.Background.copy(alpha = 0.90f)
                                    )
                                )
                            )
                    )

                    if (isCurrentPage && (pageMedia is ShortMediaState.Loading ||
                            (pageMedia is ShortMediaState.Ready && isBuffering && !pausedByUserOrLifecycle))
                    ) {
                        Surface(
                            color = HampVidColors.Background.copy(alpha = 0.52f),
                            shape = CircleShape,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(56.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(
                                    color = HampVidColors.PlayerOverlayForeground,
                                    strokeWidth = 3.dp,
                                    modifier = Modifier
                                        .size(30.dp)
                                        .testTag("shorts_loading_spinner")
                                )
                            }
                        }
                    }

                    if (isCurrentPage && pageMedia is ShortMediaState.Error) {
                        Surface(
                            color = HampVidColors.Background.copy(alpha = 0.86f),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(horizontal = 28.dp)
                                .testTag("shorts_error_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = pageMedia.message,
                                    color = HampVidColors.PlayerOverlayForeground,
                                    style = MaterialTheme.typography.bodyMedium,
                                    textAlign = TextAlign.Center
                                )
                                Button(
                                    onClick = { viewModel.retryPage(short.id) },
                                    modifier = Modifier.testTag("shorts_retry_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.size(6.dp))
                                    Text("Retry")
                                }
                            }
                        }
                    }

                    val showPersistentPaused = isCurrentPage &&
                        !isPlaying &&
                        !isEnded &&
                        pausedByUserOrLifecycle &&
                        pageMedia is ShortMediaState.Ready &&
                        renderedFirstFrameForId == short.id
                    val showEndedReplay = isCurrentPage &&
                        isEnded &&
                        autoAdvanceSecondsLeft == null &&
                        pageMedia is ShortMediaState.Ready
                    AnimatedVisibility(
                        visible = (isCurrentPage && showTapIndicator || showPersistentPaused || showEndedReplay) && !showLikeBurst,
                        enter = fadeIn(tween(120)),
                        exit = fadeOut(tween(180)),
                        modifier = Modifier.align(Alignment.Center)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(68.dp)
                                .clip(CircleShape)
                                .background(HampVidColors.Background.copy(alpha = 0.6f))
                                .then(
                                    if (showEndedReplay) {
                                        Modifier
                                            .clickable(role = Role.Button) {
                                                isEnded = false
                                                autoAdvanceSecondsLeft = null
                                                autoAdvanceDismissedForId = null
                                                autoAdvanceToken++
                                                pausedByUserOrLifecycle = false
                                                exoPlayer.seekTo(0L)
                                                exoPlayer.play()
                                                isPlaying = true
                                            }
                                            .testTag("shorts_replay_button")
                                    } else {
                                        Modifier
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = when {
                                    showEndedReplay -> Icons.Filled.Replay
                                    showPersistentPaused || !isPlaying -> Icons.Filled.PlayArrow
                                    else -> Icons.Filled.Pause
                                },
                                contentDescription = when {
                                    showEndedReplay -> "Replay Short"
                                    showPersistentPaused || !isPlaying -> "Paused, tap to play"
                                    else -> "Playing, tap to pause"
                                },
                                tint = HampVidColors.PlayerOverlayForeground,
                                modifier = Modifier.size(34.dp)
                            )
                        }
                    }

                    // Timed auto-advance countdown pill when a Short ends and auto-play is ON
                    val secondsLeft = autoAdvanceSecondsLeft
                    AnimatedVisibility(
                        visible = isCurrentPage && secondsLeft != null && hasNextShort,
                        enter = fadeIn(tween(160)),
                        exit = fadeOut(tween(140)),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .testTag("shorts_auto_advance_pill")
                    ) {
                        Surface(
                            color = HampVidColors.Background.copy(alpha = 0.86f),
                            shape = RoundedCornerShape(24.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)
                            ) {
                                Text(
                                    text = "Next in ${secondsLeft ?: 0}s",
                                    color = HampVidColors.PlayerOverlayForeground,
                                    style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.SemiBold
                                )
                                IconButton(
                                    onClick = {
                                        val nextIdx = state.activeIndex + 1
                                        autoAdvanceSecondsLeft = null
                                        if (nextIdx in state.shorts.indices) {
                                            coroutineScope.launch {
                                                pagerState.animateScrollToPage(nextIdx)
                                            }
                                        }
                                    },
                                    modifier = Modifier.testTag("shorts_auto_advance_next_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.SkipNext,
                                        contentDescription = "Play next Short now",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        autoAdvanceDismissedForId = short.id
                                        autoAdvanceSecondsLeft = null
                                    },
                                    modifier = Modifier.testTag("shorts_auto_advance_cancel_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = "Cancel auto-play",
                                        tint = HampVidColors.PlayerOverlayForeground
                                    )
                                }
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = isCurrentPage && showLikeBurst,
                        enter = scaleIn(tween(160)) + fadeIn(tween(120)),
                        exit = fadeOut(tween(240)),
                        modifier = Modifier.align(Alignment.Center)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Favorite,
                            contentDescription = "Liked",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(84.dp)
                        )
                    }

                    // Right-side action rail with Download included
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .navigationBarsPadding()
                            .padding(end = 10.dp, bottom = 36.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        ShortActionRailButton(
                            icon = if (isLiked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
                            label = "Like",
                            tint = if (isLiked) MaterialTheme.colorScheme.primary else HampVidColors.PlayerOverlayForeground,
                            contentDescription = if (isLiked) "Unlike Short" else "Like Short",
                            testTag = "shorts_like_button",
                            onClick = { viewModel.toggleLike(short) }
                        )
                        ShortActionRailButton(
                            icon = if (isDisliked) Icons.Filled.ThumbDown else Icons.Outlined.ThumbDown,
                            label = "Dislike",
                            tint = if (isDisliked) MaterialTheme.colorScheme.primary else HampVidColors.PlayerOverlayForeground,
                            contentDescription = if (isDisliked) "Remove dislike" else "Dislike Short",
                            testTag = "shorts_dislike_button",
                            onClick = { viewModel.toggleDislike(short) }
                        )
                        ShortActionRailButton(
                            icon = if (isSaved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                            label = if (isSaved) "Saved" else "Save",
                            tint = if (isSaved) MaterialTheme.colorScheme.primary else HampVidColors.PlayerOverlayForeground,
                            contentDescription = if (isSaved) "Remove from Saved" else "Save Short",
                            testTag = "shorts_save_button",
                            onClick = { viewModel.toggleSave(short) }
                        )
                        if (onSaveOfflineShort != null) {
                            ShortActionRailButton(
                                icon = Icons.Outlined.Download,
                                label = "Download",
                                tint = HampVidColors.PlayerOverlayForeground,
                                contentDescription = "Download Short",
                                testTag = "shorts_download_button",
                                onClick = {
                                    onSaveOfflineShort(short, viewModel.resolvedDetailsFor(short.id))
                                }
                            )
                        }
                        ShortActionRailButton(
                            icon = Icons.Outlined.Share,
                            label = "Share",
                            tint = HampVidColors.PlayerOverlayForeground,
                            contentDescription = "Share Short",
                            testTag = "shorts_share_button",
                            onClick = {
                                val url = ShortsSupport.shortsUrl(short.id)
                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, displayTitle)
                                    putExtra(Intent.EXTRA_TEXT, "$displayTitle\n$url")
                                }
                                runCatching {
                                    context.startActivity(Intent.createChooser(shareIntent, "Share Short"))
                                }.onFailure {
                                    android.widget.Toast.makeText(
                                        context,
                                        "No app available to share",
                                        android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        )
                        ShortActionRailButton(
                            icon = Icons.Outlined.OpenInFull,
                            label = "Full",
                            tint = HampVidColors.PlayerOverlayForeground,
                            contentDescription = "Open in full player",
                            testTag = "shorts_open_full_player_button",
                            onClick = {
                                val pos = if (isCurrentPage) exoPlayer.currentPosition.coerceAtLeast(0L) else 0L
                                exoPlayer.pause()
                                onOpenInFullPlayer(short, pos)
                            }
                        )
                    }

                    // Bottom-left metadata overlay
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .navigationBarsPadding()
                            .padding(start = 16.dp, end = 88.dp, bottom = 38.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (short.channel.isNotBlank()) {
                            Text(
                                text = short.channel,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = HampVidColors.PlayerOverlayForeground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable(role = Role.Button) {
                                        onOpenChannel(short.channelId, short.channel, short.channelAvatar)
                                    }
                                    .padding(vertical = 4.dp)
                                    .testTag("shorts_channel_button")
                            )
                        }
                        if (displayTitle.isNotBlank()) {
                            Text(
                                text = displayTitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = HampVidColors.PlayerOverlayForeground,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        val viewsText = short.views
                        if (!viewsText.isNullOrBlank()) {
                            Text(
                                text = viewsText,
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = HampVidColors.PlayerOverlayForeground.copy(alpha = 0.84f),
                                maxLines = 1
                            )
                        }
                    }

                    // Scrubbable bottom progress bar on active page
                    if (isCurrentPage && durationMs > 0L) {
                        Slider(
                            value = progressFraction,
                            onValueChange = { fraction ->
                                isUserScrubbing = true
                                progressFraction = fraction.coerceIn(0f, 1f)
                            },
                            onValueChangeFinished = {
                                val target = (progressFraction * durationMs).toLong().coerceIn(0L, durationMs)
                                isEnded = false
                                autoAdvanceSecondsLeft = null
                                autoAdvanceDismissedForId = short.id
                                exoPlayer.seekTo(target)
                                isUserScrubbing = false
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = MaterialTheme.colorScheme.primary,
                                activeTrackColor = MaterialTheme.colorScheme.primary,
                                inactiveTrackColor = HampVidColors.PlayerOverlayForeground.copy(alpha = 0.28f)
                            ),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp)
                                .minimumInteractiveComponentSize()
                                .height(26.dp)
                                .testTag("shorts_seek_slider")
                        )
                    }
                }
            }
        }

        // Top bar with subtle pill backing so bright/text-heavy frames never obscure navigation
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Surface(
                color = HampVidColors.Background.copy(alpha = 0.62f),
                shape = RoundedCornerShape(24.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(end = 14.dp)
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("shorts_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = HampVidColors.PlayerOverlayForeground
                        )
                    }
                    Text(
                        text = "Shorts",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = HampVidColors.PlayerOverlayForeground
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = if (autoAdvanceEnabled) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.88f)
                    } else {
                        HampVidColors.Background.copy(alpha = 0.62f)
                    },
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(24.dp))
                        .semantics {
                            semanticsContentDescription = if (autoAdvanceEnabled) {
                                "Timed auto-play on"
                            } else {
                                "Timed auto-play off"
                            }
                            stateDescription = if (autoAdvanceEnabled) "On" else "Off"
                        }
                        .clickable(role = Role.Switch) {
                            autoAdvanceDismissedForId = null
                            viewModel.toggleShortsAutoAdvance()
                        }
                        .testTag("shorts_autoplay_toggle")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            imageVector = if (autoAdvanceEnabled) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                            contentDescription = null,
                            tint = if (autoAdvanceEnabled) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                HampVidColors.PlayerOverlayForeground
                            },
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Auto",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (autoAdvanceEnabled) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                HampVidColors.PlayerOverlayForeground
                            }
                        )
                    }
                }

                Surface(
                    color = HampVidColors.Background.copy(alpha = 0.62f),
                    shape = CircleShape
                ) {
                    IconButton(
                        onClick = { isMuted = !isMuted },
                        modifier = Modifier.testTag("shorts_mute_button")
                    ) {
                        Icon(
                            imageVector = if (isMuted) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp,
                            contentDescription = if (isMuted) "Unmute Short" else "Mute Short",
                            tint = HampVidColors.PlayerOverlayForeground
                        )
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 30.dp)
        )
    }
}

@Composable
private fun ShortActionRailButton(
    icon: ImageVector,
    label: String,
    tint: Color,
    contentDescription: String,
    testTag: String,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .semantics(mergeDescendants = true) {
                semanticsContentDescription = contentDescription
            }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 2.dp)
            .testTag(testTag)
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(HampVidColors.Background.copy(alpha = 0.48f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(23.dp)
            )
        }
        Spacer(modifier = Modifier.height(1.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = HampVidColors.PlayerOverlayForeground,
            fontWeight = FontWeight.Medium
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
