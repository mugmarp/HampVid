package com.hamp.vid.ui.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.media.AudioManager
import android.view.ViewGroup
import android.view.WindowManager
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.BrightnessHigh
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.FullscreenExit
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.hamp.vid.domain.DownloadFormat
import com.hamp.vid.domain.LiveState
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.ui.theme.HampVidColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@kotlin.OptIn(ExperimentalMaterial3Api::class)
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

    val exoPlayer = remember(context) {
        ExoPlayer.Builder(context).build().apply {
            playWhenReady = viewModel.savedAutoPlay
        }
    }

    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(false) }
    var currentPositionMs by remember { mutableLongStateOf(viewModel.savedPositionMs) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var posterVisible by remember { mutableStateOf(true) }
    var showControls by remember { mutableStateOf(true) }
    var shouldAutoPlay by remember { mutableStateOf(viewModel.savedAutoPlay) }
    var pendingRestorePositionMs by remember { mutableLongStateOf(viewModel.savedPositionMs) }
    var restorePending by remember { mutableStateOf(viewModel.savedPositionMs > 0L) }

    var speed by remember { mutableFloatStateOf(1.0f) }
    var brightness by remember(activity) {
        val current = activity?.window?.attributes?.screenBrightness
        mutableFloatStateOf(if (current != null && current >= 0f) current.coerceIn(0.05f, 1.0f) else 0.7f)
    }
    var volume by remember(audioManager) {
        val maxVol = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
        val curVol = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: maxVol
        mutableFloatStateOf((curVol.toFloat() / maxVol.toFloat()).coerceIn(0f, 1f))
    }
    var fillScreen by remember { mutableStateOf(false) }
    var hudOverlay by remember { mutableStateOf<Pair<ImageVector, String>?>(null) }
    var descriptionExpanded by remember { mutableStateOf(false) }

    var showDownloadSheet by remember { mutableStateOf(false) }
    var showDownloadedOptionsDialog by remember { mutableStateOf(false) }
    var showSpeedSheet by remember { mutableStateOf(false) }
    var showCaptionsSheet by remember { mutableStateOf(false) }
    var showQualitySheet by remember { mutableStateOf(false) }
    var showPlaylistSheet by remember { mutableStateOf(false) }
    var showNativeDiagnostics by remember { mutableStateOf(false) }

    fun triggerHud(icon: ImageVector, label: String) {
        hudOverlay = icon to label
        scope.launch {
            delay(1100L)
            if (hudOverlay?.second == label) hudOverlay = null
        }
    }

    DisposableEffect(activity) {
        val originalBrightness = activity?.window?.attributes?.screenBrightness
            ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        onDispose {
            activity?.window?.let { win ->
                val attrs = win.attributes
                attrs.screenBrightness = originalBrightness
                win.attributes = attrs
            }
        }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onRenderedFirstFrame() {
                posterVisible = false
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
                        restorePending = false
                    } else if (restorePending) {
                        restorePending = false
                    }
                    exoPlayer.setPlaybackSpeed(speed)
                    exoPlayer.volume = 1.0f
                    if (shouldAutoPlay) {
                        exoPlayer.play()
                    }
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

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                viewModel.savePlaybackSnapshot(
                    positionMs = exoPlayer.currentPosition.coerceAtLeast(0L),
                    autoPlay = shouldAutoPlay
                )
                if (exoPlayer.isPlaying) {
                    exoPlayer.pause()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Load media source whenever activeSource changes
    val activeSource = state.activeSource
    LaunchedEffect(activeSource?.uri, activeSource?.audioUri) {
        if (activeSource == null) return@LaunchedEffect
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
        val dataSourceFactory = DefaultDataSource.Factory(context, httpFactory)
        val videoSource = DefaultMediaSourceFactory(dataSourceFactory)
            .createMediaSource(MediaItem.fromUri(activeSource.uri))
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

    // Periodic time & caption sync
    LaunchedEffect(exoPlayer, activeSource?.uri) {
        while (isActive) {
            if (exoPlayer.playbackState == Player.STATE_READY || exoPlayer.isPlaying) {
                val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                val rawDur = exoPlayer.duration
                val dur = if (rawDur != C.TIME_UNSET && rawDur > 0L) rawDur else 0L
                currentPositionMs = pos
                if (dur > 0L) {
                    durationMs = dur
                    if (!exoPlayer.isCurrentMediaItemLive) {
                        viewModel.recordProgress(pos, dur)
                    }
                }
            }
            delay(250L)
        }
    }

    // Auto-hide controls after 3s while playing
    LaunchedEffect(showControls, isPlaying) {
        if (showControls && isPlaying) {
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

    val captionText = remember(currentPositionMs, state.captionCues, state.selectedCaptionTrackId) {
        viewModel.captionAt(currentPositionMs / 1000.0)
    }

    val isSubscribed = remember(subscriptions, state.details?.channelId, state.channel) {
        viewModel.isChannelSubscribed()
    }

    val isDownloaded = remember(downloads, state.videoId) {
        downloads.any { it.videoId == state.videoId && it.status == "completed" }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = innerPadding.calculateBottomPadding())
        ) {
            // ── Video Player Container ───────────────────────────────────────
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black)
                    .statusBarsPadding()
                    .aspectRatio(16f / 9f)
            ) {
                val playerWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                val playerHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
                val showNativeVideo = activeSource != null && state.playbackError == null

                if (showNativeVideo) {
                    AndroidView(
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                useController = false
                                player = exoPlayer
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            }
                        },
                        update = { view ->
                            view.resizeMode = if (fillScreen) {
                                AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                            } else {
                                AspectRatioFrameLayout.RESIZE_MODE_FIT
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }

                if ((!showNativeVideo || posterVisible) && state.thumbnail.isNotBlank()) {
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
                    if (activity == null && brightness < 1.0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = (1.0f - brightness).coerceIn(0f, 0.9f)))
                        )
                    }

                    // Gesture overlay (double-tap seek + vertical swipe brightness/volume)
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(playerWidthPx, showNativeVideo) {
                                detectTapGestures(
                                    onTap = { showControls = !showControls },
                                    onDoubleTap = { offset ->
                                        if (!showNativeVideo) return@detectTapGestures
                                        if (offset.x < playerWidthPx * 0.4f) {
                                            val nextPos = (exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)
                                            exoPlayer.seekTo(nextPos)
                                            currentPositionMs = nextPos
                                            triggerHud(Icons.Filled.FastRewind, "-10s")
                                        } else if (offset.x > playerWidthPx * 0.6f) {
                                            val maxDur = exoPlayer.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
                                            val nextPos = (exoPlayer.currentPosition + 10_000L).coerceAtMost(maxDur)
                                            exoPlayer.seekTo(nextPos)
                                            currentPositionMs = nextPos
                                            triggerHud(Icons.Filled.FastForward, "+10s")
                                        }
                                    }
                                )
                            }
                            .pointerInput(playerWidthPx, playerHeightPx, activity, audioManager) {
                                var startX = 0f
                                detectVerticalDragGestures(
                                    onDragStart = { startOffset ->
                                        startX = startOffset.x
                                        audioManager?.let { am ->
                                            val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                            volume = (am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVol.toFloat()).coerceIn(0f, 1f)
                                        }
                                    },
                                    onVerticalDrag = { _, dragAmount ->
                                        val delta = -dragAmount / playerHeightPx
                                        if (startX < playerWidthPx * 0.45f) {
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
                                        } else if (startX > playerWidthPx * 0.55f) {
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
                                    }
                                )
                            }
                    )

                // WebVTT Caption Overlay
                if (captionText.isNotBlank() && showNativeVideo) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(
                                start = 16.dp,
                                end = 16.dp,
                                bottom = if (showControls) 58.dp else 18.dp
                            )
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color.Black.copy(alpha = 0.8f))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = captionText,
                            color = Color.White,
                            fontSize = 15.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                // HUD Pill (seek, brightness, volume, speed, quality)
                androidx.compose.animation.AnimatedVisibility(
                    visible = hudOverlay != null,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.Center)
                ) {
                    hudOverlay?.let { (icon, label) ->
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
                androidx.compose.animation.AnimatedVisibility(
                    visible = showControls,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.TopCenter)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("player_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.KeyboardArrowDown,
                                contentDescription = "Close player",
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
                                onClick = {
                                    fillScreen = !fillScreen
                                    triggerHud(
                                        if (fillScreen) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen,
                                        if (fillScreen) "Fill screen" else "Fit to screen"
                                    )
                                },
                                testTag = "player_aspect_button"
                            ) {
                                Icon(
                                    imageVector = if (fillScreen) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen,
                                    contentDescription = "Toggle aspect ratio",
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }

                        if (!state.offlineOnly) {
                            PlayerControlPill(
                                onClick = { showCaptionsSheet = true },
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
                                onClick = { showSpeedSheet = true },
                                testTag = "player_speed_button"
                            ) {
                                Text(
                                    text = if (speed == 1.0f) "1×" else "${speed}×",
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
                                    .clickable(role = Role.Button) { showQualitySheet = true }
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
                androidx.compose.animation.AnimatedVisibility(
                    visible = showControls,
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
                                    if (state.offlineOnly) {
                                        onPlayOnline()
                                    } else {
                                        shouldAutoPlay = true
                                        viewModel.retryDetails()
                                    }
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
                                onClick = {
                                    val nextPos = (exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)
                                    exoPlayer.seekTo(nextPos)
                                    currentPositionMs = nextPos
                                    triggerHud(Icons.Filled.FastRewind, "-10s")
                                },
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
                                    .clickable(role = Role.Button) {
                                        if (exoPlayer.isPlaying) {
                                            shouldAutoPlay = false
                                            exoPlayer.pause()
                                        } else {
                                            shouldAutoPlay = true
                                            exoPlayer.play()
                                        }
                                    }
                                    .testTag("player_play_pause_button"),
                                contentAlignment = Alignment.Center
                            ) {
                                if (isBuffering) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(28.dp),
                                        strokeWidth = 2.5.dp,
                                        color = Color.White
                                    )
                                } else {
                                    Icon(
                                        imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                        contentDescription = if (isPlaying) "Pause" else "Play",
                                        tint = Color.White,
                                        modifier = Modifier.size(34.dp)
                                    )
                                }
                            }

                            IconButton(
                                onClick = {
                                    val maxDur = exoPlayer.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
                                    val nextPos = (exoPlayer.currentPosition + 10_000L).coerceAtMost(maxDur)
                                    exoPlayer.seekTo(nextPos)
                                    currentPositionMs = nextPos
                                    triggerHud(Icons.Filled.FastForward, "+10s")
                                },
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

                // Bottom Seek Bar / Live Indicator
                androidx.compose.animation.AnimatedVisibility(
                    visible = showControls && showNativeVideo,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    val isLive = state.details?.liveState == LiveState.LIVE || state.details?.livestream == true
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 2.dp)
                    ) {
                        if (!isLive || durationMs > 0L) {
                            val sliderMax = durationMs.takeIf { it > 0 }?.toFloat() ?: 1f
                            Slider(
                                value = currentPositionMs.coerceIn(0L, durationMs.coerceAtLeast(1L)).toFloat(),
                                onValueChange = { newVal ->
                                    val target = newVal.toLong()
                                    currentPositionMs = target
                                    exoPlayer.seekTo(target)
                                },
                                enabled = durationMs > 0L,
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
                                    text = if (durationMs > 0L) formatPlayerTime(durationMs) else "Streaming",
                                    color = Color.White.copy(alpha = 0.85f),
                                    style = MaterialTheme.typography.labelMedium
                                )
                            } else {
                                Text(
                                    text = formatPlayerTime(currentPositionMs),
                                    color = Color.White.copy(alpha = 0.85f),
                                    style = MaterialTheme.typography.labelMedium
                                )
                                Text(
                                    text = if (durationMs > 0L) formatPlayerTime(durationMs) else state.details?.duration ?: "--:--",
                                    color = Color.White.copy(alpha = 0.85f),
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }
                }
            }

            // ── Scrollable Details, Actions, Comments & Up Next ──────────────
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
                    // Video metadata & Subscribe row
                    item(key = "video_info") {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                text = state.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                val initials = state.channel.trim().take(2).uppercase().ifEmpty { "YT" }
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = initials,
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = state.channel.ifBlank { "YouTube" },
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onBackground,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val subtitle = when {
                                        state.details != null -> {
                                            val d = state.details!!
                                            "${d.views} views · ${if (d.livestream) "Live" else d.publishedAt}"
                                        }
                                        state.detailsLoading -> "Loading video details…"
                                        else -> "Video details unavailable"
                                    }
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = HampVidColors.ForegroundMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (state.channel.isNotBlank() || !state.details?.channelId.isNullOrBlank()) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(20.dp))
                                            .background(
                                                if (isSubscribed) MaterialTheme.colorScheme.surface
                                                else MaterialTheme.colorScheme.primary
                                            )
                                            .border(
                                                1.dp,
                                                if (isSubscribed) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary,
                                                RoundedCornerShape(20.dp)
                                            )
                                            .clickable(role = Role.Button) {
                                                val subbed = viewModel.toggleSubscription()
                                                triggerHud(
                                                    Icons.Filled.CheckCircle,
                                                    if (subbed) "Subscribed to ${state.channel}" else "Unsubscribed"
                                                )
                                            }
                                            .padding(horizontal = 16.dp, vertical = 8.dp)
                                            .testTag("player_subscribe_button")
                                    ) {
                                        Text(
                                            text = if (isSubscribed) "Subscribed" else "Subscribe",
                                            color = if (isSubscribed) MaterialTheme.colorScheme.onSurfaceVariant else Color.White,
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Action Row
                    item(key = "actions_row") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            item {
                                PlayerActionButton(
                                    icon = if (isLiked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                                    label = state.details?.likes?.takeIf { it.isNotBlank() && it != "0" } ?: "Like",
                                    active = isLiked,
                                    onClick = { viewModel.toggleLike() },
                                    testTag = "player_like_button"
                                )
                            }
                            item {
                                PlayerActionButton(
                                    icon = Icons.Outlined.Share,
                                    label = "Share",
                                    active = false,
                                    onClick = {
                                        val share = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_TEXT, state.watchUrl)
                                        }
                                        context.startActivity(Intent.createChooser(share, state.title))
                                    },
                                    testTag = "player_share_button"
                                )
                            }
                            item {
                                PlayerActionButton(
                                    icon = if (isSaved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                                    label = "Save",
                                    active = isSaved,
                                    onClick = { viewModel.toggleSave() },
                                    testTag = "player_save_button"
                                )
                            }
                            item {
                                PlayerActionButton(
                                    icon = Icons.AutoMirrored.Outlined.List,
                                    label = "Playlist",
                                    active = false,
                                    onClick = { showPlaylistSheet = true },
                                    testTag = "player_playlist_button"
                                )
                            }
                            item {
                                PlayerActionButton(
                                    icon = if (isDownloaded) Icons.Filled.CheckCircle else Icons.Outlined.CloudDownload,
                                    label = when {
                                        state.resolvingDownload -> "Resolving…"
                                        isDownloaded -> "Downloaded"
                                        else -> "Download"
                                    },
                                    active = isDownloaded,
                                    enabled = !state.resolvingDownload,
                                    onClick = {
                                        if (isDownloaded) showDownloadedOptionsDialog = true
                                        else showDownloadSheet = true
                                    },
                                    testTag = "player_download_button"
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                    }

                    // Errors / Stream diagnostics / Play Online
                    if (state.detailsError != null || state.playbackError != null || state.offlineOnly) {
                        item(key = "error_controls") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                state.detailsError?.let { msg ->
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(MaterialTheme.colorScheme.surface)
                                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = "Native stream extraction failed",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onBackground
                                        )
                                        Button(
                                            onClick = { viewModel.retryDetails() },
                                            shape = RoundedCornerShape(18.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                            modifier = Modifier.testTag("player_retry_details_button")
                                        ) {
                                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Retry extraction")
                                        }
                                        TextButton(
                                            onClick = { showNativeDiagnostics = !showNativeDiagnostics },
                                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                                            modifier = Modifier.testTag("player_toggle_diagnostics_button")
                                        ) {
                                            Text(
                                                text = if (showNativeDiagnostics) "Hide stream diagnostics" else "Show stream diagnostics",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = HampVidColors.ForegroundMuted
                                            )
                                        }
                                        if (showNativeDiagnostics) {
                                            Text(
                                                text = msg,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = HampVidColors.ForegroundMuted
                                            )
                                        }
                                    }
                                }
                                state.playbackError?.let { msg ->
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(MaterialTheme.colorScheme.surface)
                                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = msg,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (!state.offlineOnly) {
                                            Button(
                                                onClick = {
                                                    shouldAutoPlay = true
                                                    viewModel.retryDetails()
                                                },
                                                shape = RoundedCornerShape(18.dp),
                                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                                modifier = Modifier.testTag("player_retry_playback_error_button")
                                            ) {
                                                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("Retry stream")
                                            }
                                        }
                                    }
                                }
                                if (state.offlineOnly) {
                                    Button(
                                        onClick = onPlayOnline,
                                        shape = RoundedCornerShape(18.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                        modifier = Modifier.testTag("player_play_online_button")
                                    ) {
                                        Text("Play online")
                                    }
                                }
                            }
                        }
                    }

                    // Description
                    val desc = state.details?.description.orEmpty()
                    if (desc.isNotBlank()) {
                        item(key = "description") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { descriptionExpanded = !descriptionExpanded }
                                    .padding(horizontal = 14.dp, vertical = 12.dp)
                            ) {
                                Text(
                                    text = desc,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = if (descriptionExpanded) Int.MAX_VALUE else 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                        }
                    }

                    // Comments Section
                    item(key = "comments_header") {
                        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 16.dp)) {
                            val countSuffix = state.commentCount?.let { " · $it" }.orEmpty()
                            Text(
                                text = "Comments$countSuffix",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            when {
                                state.offlineOnly -> {
                                    Text(
                                        text = "Comments are available when you play online.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                state.commentsError != null -> {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            text = state.commentsError.orEmpty(),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Button(
                                            onClick = { viewModel.retryComments() },
                                            shape = RoundedCornerShape(18.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                                        ) {
                                            Text("Retry comments")
                                        }
                                    }
                                }
                                state.commentsLoading -> {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(20.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            text = "Loading comments…",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                state.comments.isEmpty() -> {
                                    Text(
                                        text = if (state.commentsDisabled) {
                                            "Comments are turned off for this video."
                                        } else {
                                            "No comments were returned."
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    if (!state.offlineOnly && state.comments.isNotEmpty()) {
                        items(state.comments, key = { "c_${it.id}" }) { comment ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                if (comment.thumbnail.isNotBlank()) {
                                    AsyncImage(
                                        model = comment.thumbnail,
                                        contentDescription = comment.author,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.surface)
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.surface),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = comment.author.trim().take(1).uppercase().ifEmpty { "?" },
                                            style = MaterialTheme.typography.labelLarge,
                                            color = Color.White
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = comment.author,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onBackground
                                        )
                                        if (comment.published.isNotBlank()) {
                                            Text(
                                                text = comment.published,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = HampVidColors.ForegroundMuted
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = comment.text,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (comment.likes > 0) {
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(
                                            text = "${comment.likes} likes",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = HampVidColors.ForegroundMuted
                                        )
                                    }
                                }
                            }
                        }

                        if (state.commentsNextPage != null && !state.commentsDisabled) {
                            item(key = "load_more_comments") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    state.commentsPageError?.let { err ->
                                        Text(
                                            text = err,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    Button(
                                        onClick = { viewModel.loadMoreComments() },
                                        enabled = !state.commentsLoadingMore,
                                        shape = RoundedCornerShape(18.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                        modifier = Modifier.testTag("player_load_more_comments_button")
                                    ) {
                                        if (state.commentsLoadingMore) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                                color = Color.White
                                            )
                                        } else {
                                            Text(
                                                if (state.commentsPageError != null) "Retry more comments" else "Load more comments"
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Up Next Section
                    if (!state.offlineOnly) {
                        item(key = "up_next_header") {
                            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp)) {
                                Text(
                                    text = "Up Next",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                                if (state.relatedLoading) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        text = "Loading related videos…",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                state.relatedError?.let { err ->
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        text = err,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Button(
                                        onClick = { viewModel.retryRelated() },
                                        shape = RoundedCornerShape(18.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                                    ) {
                                        Text("Retry related videos")
                                    }
                                }
                            }
                        }

                        items(state.relatedVideos, key = { "rel_${it.id}" }) { rel ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(role = Role.Button) { onOpenVideo(rel) }
                                    .padding(horizontal = 14.dp, vertical = 7.dp)
                                    .testTag("player_up_next_${rel.id}"),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(140.dp)
                                        .height(79.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(MaterialTheme.colorScheme.surface)
                                ) {
                                    if (rel.thumbnail.isNotBlank()) {
                                        AsyncImage(
                                            model = rel.thumbnail,
                                            contentDescription = rel.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(4.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(Color.Black.copy(alpha = 0.8f))
                                            .padding(horizontal = 4.dp, vertical = 1.dp)
                                    ) {
                                        Text(
                                            text = rel.duration ?: "Video",
                                            color = Color.White,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = rel.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onBackground,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = buildString {
                                            append(rel.channel)
                                            if (!rel.views.isNullOrBlank()) append(" · ${rel.views} views")
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = HampVidColors.ForegroundMuted,
                                        maxLines = 2
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // ── Bottom Sheets & Dialogs ──────────────────────────────────────────────
    if (showDownloadSheet) {
        ModalBottomSheet(
            onDismissRequest = { showDownloadSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 8.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SheetHeader("Download Media") { showDownloadSheet = false }
                DownloadOptionCard(
                    icon = Icons.Filled.Videocam,
                    iconTint = MaterialTheme.colorScheme.primary,
                    title = "Video + Audio (MP4)",
                    subtitle = "Downloads MP4 video (muxes HD video + audio on device)",
                    onClick = {
                        showDownloadSheet = false
                        viewModel.startDownload(DownloadFormat.MP4)
                    },
                    testTag = "download_option_mp4"
                )
                DownloadOptionCard(
                    icon = Icons.Filled.MusicNote,
                    iconTint = HampVidColors.SuccessAlt,
                    title = "Audio Only",
                    subtitle = "Direct audio first. Extracts AAC into an M4A file when needed.",
                    onClick = {
                        showDownloadSheet = false
                        viewModel.startDownload(DownloadFormat.AUDIO)
                    },
                    testTag = "download_option_audio"
                )
            }
        }
    }

    if (showDownloadedOptionsDialog) {
        AlertDialog(
            onDismissRequest = { showDownloadedOptionsDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Offline Media") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("\"${state.title}\" has saved formats in your Library. Save a format again to repair a missing file.")
                    TextButton(
                        onClick = {
                            showDownloadedOptionsDialog = false
                            viewModel.deleteDownloadsForVideo()
                        },
                        modifier = Modifier.testTag("offline_options_delete_button")
                    ) {
                        Text("Delete saved formats", color = HampVidColors.Destructive)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDownloadedOptionsDialog = false
                        showDownloadSheet = true
                    },
                    modifier = Modifier.testTag("offline_options_save_another_button")
                ) {
                    Text("Save another format")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDownloadedOptionsDialog = false },
                    modifier = Modifier.testTag("offline_options_cancel_button")
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showSpeedSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSpeedSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 8.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SheetHeader("Playback Speed") { showSpeedSheet = false }
                listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f).forEach { s ->
                    val selected = speed == s
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                else Color.Transparent
                            )
                            .clickable(role = Role.Button) {
                                speed = s
                                exoPlayer.setPlaybackSpeed(s)
                                showSpeedSheet = false
                                triggerHud(Icons.Filled.FastForward, "${s}× Speed")
                            }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (s == 1.0f) "Normal (1×)" else "${s}×",
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
                            style = MaterialTheme.typography.titleSmall
                        )
                        if (selected) {
                            Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }

    if (showCaptionsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showCaptionsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 8.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SheetHeader("Captions") { showCaptionsSheet = false }
                if (state.captionLoading) {
                    Text("Loading captions…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                state.captionError?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                }
                if (state.captionTracks.isEmpty()) {
                    Text(
                        text = if (state.detailsLoading) "Loading caption tracks…" else "No caption tracks were returned for this video.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            viewModel.selectCaptionTrack(null)
                            showCaptionsSheet = false
                        }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Off", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
                    if (state.selectedCaptionTrackId == null) {
                        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
                state.captionTracks.forEach { track ->
                    val selected = state.selectedCaptionTrackId == track.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent)
                            .clickable {
                                viewModel.selectCaptionTrack(track.id)
                                showCaptionsSheet = false
                            }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = track.label + if (track.autoGenerated) " (auto-generated)" else "",
                            style = MaterialTheme.typography.titleSmall,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground
                        )
                        if (selected) {
                            Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.captionError != null && state.selectedCaptionTrackId != null) {
                        Button(onClick = { viewModel.retryCaptions() }) {
                            Text("Retry captions")
                        }
                    }
                    Button(
                        onClick = { viewModel.refreshCaptionTracks() },
                        enabled = !state.captionRefreshing && !state.detailsLoading,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                    ) {
                        Text(if (state.captionRefreshing) "Refreshing…" else "Refresh caption tracks")
                    }
                }
            }
        }
    }

    if (showQualitySheet) {
        ModalBottomSheet(
            onDismissRequest = { showQualitySheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 8.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SheetHeader("Stream Quality") { showQualitySheet = false }
                state.allCandidates.forEachIndexed { idx, candidate ->
                    val selected = idx == state.candidateIndex
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent)
                            .clickable {
                                val pos = exoPlayer.currentPosition
                                if (pos >= 0L) {
                                    pendingRestorePositionMs = pos
                                    restorePending = true
                                }
                                viewModel.selectCandidate(idx)
                                showQualitySheet = false
                                triggerHud(Icons.Filled.Videocam, candidate.qualityLabel)
                            }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = candidate.qualityLabel,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = buildString {
                                    append(candidate.contentType.name)
                                    candidate.height?.let { append(" · ${it}p") }
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = HampVidColors.ForegroundMuted
                            )
                        }
                        if (selected) {
                            Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }

    if (showPlaylistSheet) {
        ModalBottomSheet(
            onDismissRequest = { showPlaylistSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 8.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SheetHeader("Add to playlist") { showPlaylistSheet = false }
                if (playlists.isEmpty()) {
                    Text(
                        text = "Create a playlist in Library to organize this video.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = {
                            showPlaylistSheet = false
                            onOpenPlaylists()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Open playlists")
                    }
                } else {
                    playlists.forEach { playlist ->
                        val added = state.videoId in playlist.videoIds
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    viewModel.togglePlaylistMembership(playlist.id, playlist.name, added)
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.background),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (playlist.isSyncedWithYouTube) Icons.Filled.CloudDone else Icons.Filled.Lock,
                                    contentDescription = if (playlist.isSyncedWithYouTube) "Synced with YouTube" else "Local playlist",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(playlist.name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
                                val syncLabel = if (playlist.isSyncedWithYouTube) "Synced with YouTube" else "Private to this device"
                                Text(
                                    "${playlist.videoIds.size} videos · $syncLabel",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = HampVidColors.ForegroundMuted
                                )
                            }
                            Icon(
                                imageVector = if (added) Icons.Filled.CheckCircle else Icons.Outlined.AddCircleOutline,
                                contentDescription = if (added) "Remove from playlist" else "Add to playlist",
                                tint = if (added) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerControlPill(
    onClick: () -> Unit,
    testTag: String,
    content: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .padding(end = 2.dp)
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(Color.White.copy(alpha = 0.14f))
                .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            content()
        }
    }
}

@Composable
private fun PlayerActionButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
    testTag: String
) {
    val tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier = Modifier
            .widthIn(min = 64.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 4.dp, horizontal = 4.dp)
            .testTag(testTag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(imageVector = icon, contentDescription = label, tint = tint, modifier = Modifier.size(20.dp))
        }
        Text(text = label, style = MaterialTheme.typography.labelMedium, color = tint, maxLines = 1)
    }
}

@Composable
private fun SheetHeader(title: String, onClose: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
        IconButton(onClick = onClose) {
            Icon(Icons.Filled.Close, contentDescription = "Close", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DownloadOptionCard(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.background)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(14.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(iconTint.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = iconTint)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = HampVidColors.ForegroundMuted)
        }
        Icon(Icons.Outlined.CloudDownload, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun formatPlayerTime(ms: Long): String {
    val totalSecs = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSecs / 60L
    val secs = totalSecs % 60L
    return "%d:%02d".format(mins, secs)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
