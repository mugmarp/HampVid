package com.hamp.vid.ui.shorts

import android.content.Intent
import android.view.LayoutInflater
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.hamp.vid.R
import com.hamp.vid.data.ShortsSupport
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.playback.PlaybackEngineController
import com.hamp.vid.playback.PlaybackHostState
import com.hamp.vid.ui.theme.HampVidColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged

@OptIn(UnstableApi::class)
@Composable
fun ShortsPlayerScreen(
    viewModel: ShortsPlayerViewModel,
    onBack: () -> Unit,
    onOpenInFullPlayer: (LiveVideo) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val likedIds by viewModel.likedVideoIds.collectAsStateWithLifecycle()
    val dislikedIds by viewModel.dislikedVideoIds.collectAsStateWithLifecycle()
    val savedIds by viewModel.savedVideoIds.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }

    BackHandler(onBack = onBack)

    LaunchedEffect(state.snackbarMessage) {
        val msg = state.snackbarMessage ?: return@LaunchedEffect
        viewModel.clearSnackbar()
        snackbarHostState.showSnackbar(msg)
    }

    val exoPlayer = remember(context) {
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        ExoPlayer.Builder(context.applicationContext)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_ONE
                playWhenReady = true
            }
    }

    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var renderedFirstFrameForId by remember { mutableStateOf<String?>(null) }
    var loadedSignature by remember { mutableStateOf<String?>(null) }
    var progressFraction by remember { mutableFloatStateOf(0f) }
    var showTapIndicator by remember { mutableStateOf(false) }

    val activeVideo = state.shorts.getOrNull(state.activeIndex)
    val latestActiveVideo by rememberUpdatedState(activeVideo)

    DisposableEffect(exoPlayer, lifecycleOwner) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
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

    val pagerState = rememberPagerState(
        initialPage = state.activeIndex.coerceIn(0, (state.shorts.size - 1).coerceAtLeast(0)),
        pageCount = { state.shorts.size }
    )

    LaunchedEffect(pagerState, state.shorts.size) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                if (page in state.shorts.indices) {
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
            isBuffering = activeMediaState is ShortMediaState.Loading || activeMediaState == null
            return@LaunchedEffect
        }
        val sig = "${video.id}#${activeMediaState.candidateIndex}#${activeMediaState.source.uri}#${activeMediaState.source.audioUri.orEmpty()}"
        if (sig == loadedSignature) return@LaunchedEffect

        loadedSignature = sig
        renderedFirstFrameForId = null
        progressFraction = 0f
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
            autoplayNextEnabled = false,
            audioOnlyMode = false,
            selectedQualityHeight = null,
            autoMaxHeightCeiling = 720,
            maxAudioBitrateBps = 192_000L,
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

    LaunchedEffect(exoPlayer, activeVideo?.id) {
        while (true) {
            val dur = exoPlayer.duration
            val pos = exoPlayer.currentPosition
            if (dur > 0L) {
                progressFraction = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            }
            delay(180L)
        }
    }

    LaunchedEffect(showTapIndicator) {
        if (showTapIndicator) {
            delay(650L)
            showTapIndicator = false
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

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(HampVidColors.Background)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            if (isCurrentPage) {
                                if (exoPlayer.isPlaying) {
                                    exoPlayer.pause()
                                    isPlaying = false
                                } else {
                                    exoPlayer.play()
                                    isPlaying = true
                                }
                                showTapIndicator = true
                            }
                        }
                ) {
                    if (isCurrentPage && pageMedia is ShortMediaState.Ready) {
                        AndroidView(
                            factory = { ctx ->
                                (LayoutInflater.from(ctx).inflate(R.layout.hampvid_texture_player_view, null) as PlayerView).apply {
                                    useController = false
                                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                    player = exoPlayer
                                }
                            },
                            update = { playerView ->
                                if (playerView.player !== exoPlayer) {
                                    playerView.player = exoPlayer
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    // Thumbnail backdrop until first frame renders on the active page
                    val showThumbnail = !isCurrentPage || renderedFirstFrameForId != short.id
                    if (showThumbnail && short.thumbnail.isNotBlank()) {
                        AsyncImage(
                            model = short.thumbnail,
                            contentDescription = short.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    // Top and bottom scrim gradients for legible controls
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .height(104.dp)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        HampVidColors.Background.copy(alpha = 0.65f),
                                        Color.Transparent
                                    )
                                )
                            )
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(260.dp)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        HampVidColors.Background.copy(alpha = 0.86f)
                                    )
                                )
                            )
                    )

                    if (isCurrentPage && (pageMedia is ShortMediaState.Loading || (pageMedia is ShortMediaState.Ready && isBuffering && renderedFirstFrameForId != short.id))) {
                        CircularProgressIndicator(
                            color = HampVidColors.PlayerOverlayForeground,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(38.dp)
                                .testTag("shorts_loading_spinner")
                        )
                    }

                    if (isCurrentPage && pageMedia is ShortMediaState.Error) {
                        Surface(
                            color = HampVidColors.Background.copy(alpha = 0.82f),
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

                    // Transient play/pause feedback badge
                    AnimatedVisibility(
                        visible = isCurrentPage && showTapIndicator,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier.align(Alignment.Center)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(68.dp)
                                .clip(CircleShape)
                                .background(HampVidColors.Background.copy(alpha = 0.55f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                                contentDescription = if (isPlaying) "Playing" else "Paused",
                                tint = HampVidColors.PlayerOverlayForeground,
                                modifier = Modifier.size(34.dp)
                            )
                        }
                    }

                    // Right-side action rail
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .navigationBarsPadding()
                            .padding(end = 10.dp, bottom = 26.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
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
                                    putExtra(Intent.EXTRA_SUBJECT, short.title)
                                    putExtra(Intent.EXTRA_TEXT, "${short.title}\n$url")
                                }
                                runCatching {
                                    context.startActivity(Intent.createChooser(shareIntent, "Share Short"))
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
                                exoPlayer.pause()
                                onOpenInFullPlayer(short)
                            }
                        )
                    }

                    // Bottom-left metadata overlay
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .navigationBarsPadding()
                            .padding(start = 16.dp, end = 86.dp, bottom = 26.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (short.channel.isNotBlank()) {
                            Text(
                                text = short.channel,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = HampVidColors.PlayerOverlayForeground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (short.title.isNotBlank()) {
                            Text(
                                text = short.title,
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
                                style = MaterialTheme.typography.labelSmall,
                                color = HampVidColors.PlayerOverlayForeground.copy(alpha = 0.8f),
                                maxLines = 1
                            )
                        }
                    }

                    // Thin bottom progress bar on active page
                    if (isCurrentPage) {
                        LinearProgressIndicator(
                            progress = { progressFraction },
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = HampVidColors.PlayerOverlayForeground.copy(alpha = 0.25f),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .fillMaxWidth()
                                .height(2.dp)
                        )
                    }
                }
            }
        }

        // Top overlay bar with back button and Shorts label
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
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

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 18.dp)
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
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp)
            .testTag(testTag)
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(HampVidColors.Background.copy(alpha = 0.35f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(24.dp)
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = HampVidColors.PlayerOverlayForeground,
            fontWeight = FontWeight.Medium
        )
    }
}
