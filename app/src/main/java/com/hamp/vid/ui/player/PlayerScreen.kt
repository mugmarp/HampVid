package com.hamp.vid.ui.player

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Rect
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAndroidRectF
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.toRect
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.hamp.vid.R
import com.hamp.vid.domain.ContentType
import com.hamp.vid.domain.LiveState
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.domain.NetworkPolicy
import com.hamp.vid.domain.PlaybackSource
import com.hamp.vid.playback.HampVidPlaybackHost
import com.hamp.vid.playback.HampVidPlaybackService
import com.hamp.vid.playback.isLikelyAudioOnlyUri
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@Immutable
internal data class VideoContainerProps(
    val state: PlayerUiState,
    val activeSource: PlaybackSource?,
    val exoPlayer: ExoPlayer?,
    val useCompatibilityRenderer: Boolean,
    val activity: Activity?,
    val isWideLandscape: Boolean = false,
    val isInPipMode: Boolean = false,
    val pipSupported: Boolean = false,
    val canEnterPipManually: Boolean = false,
    val attachVideoSurface: Boolean = true,
    val posterVisible: Boolean,
    val showControls: Boolean,
    val isPlaying: Boolean,
    val isEnded: Boolean = false,
    val isBuffering: Boolean,
    val isSeekable: Boolean,
    val displayedPositionMs: Long,
    val bufferedPositionMs: Long = 0L,
    val cachedRanges: List<Pair<Float, Float>> = emptyList(),
    val durationMs: Long,
    val isScrubbing: Boolean = false,
    val scrubOriginPositionMs: Long = 0L,
    val fineScrubScale: Float = 1f,
    val isHorizontalGestureScrubbing: Boolean = false,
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
    val onEnterPip: () -> Unit = {},
    val onVideoBoundsChanged: (Rect) -> Unit = {},
    val onToggleFullscreen: () -> Unit,
    val onOpenCaptions: () -> Unit,
    val onOpenAudioTracks: () -> Unit = {},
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
    val onScrubChange: (Long, Float) -> Unit,
    val onScrubFinish: () -> Unit,
    val onScrubCancel: () -> Unit = {},
    val onHorizontalScrubStart: () -> Unit = {},
    val onHorizontalScrubBy: (Float) -> Unit = {},
    val onHorizontalScrubFinish: () -> Unit = {},
    val onHorizontalScrubCancel: () -> Unit = {},
    val onRestartFromBeginning: () -> Unit = {},
    val onSkipSponsor: () -> Unit = {},
    val onUndoSponsorSkip: () -> Unit = {},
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
    manageLifecycleInternally: Boolean = true,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val runtime by HampVidPlaybackHost.runtimeState.collectAsStateWithLifecycle()
    val isLiked by viewModel.isLiked.collectAsStateWithLifecycle()
    val isDisliked by viewModel.isDisliked.collectAsStateWithLifecycle()
    val isSaved by viewModel.isSaved.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val subscriptions by viewModel.subscriptions.collectAsStateWithLifecycle()
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val componentActivity = activity as? ComponentActivity
    val pipSupported = remember(context) { context.isPipSupported() }
    val audioManager = remember(context) {
        context.applicationContext.getSystemService(AudioManager::class.java)
    }
    val powerManager = remember(context) {
        context.applicationContext.getSystemService(PowerManager::class.java)
    }
    val snackbarHostState = remember { SnackbarHostState() }

    val lifecycleOwner = LocalLifecycleOwner.current
    var serviceSessionActive by remember { mutableStateOf(true) }
    var attachVideoSurface by remember { mutableStateOf(true) }
    var pipDismissedPendingStop by remember { mutableStateOf(false) }

    // Observe the single shared ExoPlayer owned by HampVidPlaybackHost
    val exoPlayer by HampVidPlaybackHost.playerFlow.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        HampVidPlaybackHost.bindViewModel(context, viewModel)
    }

    // Bind MediaController only when PlayerScreen owns playback lifecycle (standalone mode).
    // In MainActivity, HampVidAppShell owns MediaController so minimizing keeps notifications alive.
    DisposableEffect(context, serviceSessionActive, manageLifecycleInternally) {
        if (!manageLifecycleInternally || !serviceSessionActive) return@DisposableEffect onDispose {}
        val sessionToken = SessionToken(context, ComponentName(context, HampVidPlaybackService::class.java))
        val future = MediaController.Builder(context, sessionToken).buildAsync()
        onDispose {
            runCatching { MediaController.releaseFuture(future) }
        }
    }

    // Track visibility & disable auto-PiP when leaving PlayerScreen.
    // Release shared engine ONLY when manageLifecycleInternally is true (standalone mode).
    DisposableEffect(viewModel, manageLifecycleInternally) {
        HampVidPlaybackHost.isPlayerScreenVisible = true
        onDispose {
            HampVidPlaybackHost.isPlayerScreenVisible = false
            HampVidPlaybackHost.canAutoEnterPip = false
            HampVidPlaybackHost.clearUiHooks()
            if (activity?.isChangingConfigurations != true) {
                if (componentActivity != null && pipSupported && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching {
                        componentActivity.setPictureInPictureParams(
                            PictureInPictureParams.Builder()
                                .setAutoEnterEnabled(false)
                                .build()
                        )
                    }
                }
                if (manageLifecycleInternally) {
                    HampVidPlaybackHost.releaseIfOwner(viewModel)
                    runCatching {
                        context.stopService(Intent(context, HampVidPlaybackService::class.java))
                    }
                }
            }
        }
    }

    var isScrubbing by remember { mutableStateOf(false) }
    var isHorizontalGestureScrubbing by remember { mutableStateOf(false) }
    var scrubOriginPositionMs by remember { mutableLongStateOf(0L) }
    var scrubPositionMs by remember { mutableLongStateOf(0L) }
    var fineScrubScale by remember { mutableFloatStateOf(1f) }
    var lastLivePreviewSeekAtMs by remember { mutableLongStateOf(0L) }
    var horizontalScrubAccumFloatMs by remember { mutableFloatStateOf(0f) }
    var showControls by remember { mutableStateOf(true) }
    var controlsInteractionToken by remember { mutableIntStateOf(0) }
    var videoBoundsHint by remember { mutableStateOf<Rect?>(null) }
    var lastFullscreenPortraitLock by remember { mutableStateOf<Boolean?>(null) }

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
    var showAudioTracksSheet by remember { mutableStateOf(false) }
    var showQualitySheet by remember { mutableStateOf(false) }
    var showPlaylistSheet by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var showNativeDiagnostics by remember { mutableStateOf(false) }
    var autoAdvanceDismissedForVideo by remember(state.videoId, state.playbackSessionNonce) { mutableStateOf(false) }
    var autoAdvanceSecondsLeft by remember(state.videoId, state.playbackSessionNonce) { mutableStateOf<Int?>(null) }

    val isInPipMode = rememberPipModeState(componentActivity) { entering ->
        HampVidPlaybackHost.isInPipMode = entering
        if (entering) {
            pipDismissedPendingStop = false
            HampVidPlaybackHost.pipDismissedPendingStop = false
            showControls = false
            verticalGauge = null
            seekBurst = null
            toastHud = null
        } else {
            pipDismissedPendingStop = true
            HampVidPlaybackHost.pipDismissedPendingStop = true
        }
    }

    LaunchedEffect(isInPipMode) {
        HampVidPlaybackHost.isInPipMode = isInPipMode
    }

    DisposableEffect(viewModel) {
        HampVidPlaybackHost.registerUiHooks(
            onSeekBurstInvalidate = {
                seekBurst = null
                if (!HampVidPlaybackHost.isInPipMode) {
                    showControls = true
                }
            },
            onControlsReset = {
                isScrubbing = false
                isHorizontalGestureScrubbing = false
                scrubOriginPositionMs = 0L
                scrubPositionMs = 0L
                fineScrubScale = 1f
                lastLivePreviewSeekAtMs = 0L
                horizontalScrubAccumFloatMs = 0f
                seekBurst = null
                descriptionExpanded = false
                showQualitySheet = false
                showCaptionsSheet = false
                showAudioTracksSheet = false
                autoAdvanceSecondsLeft = null
                controlsInteractionToken++
            }
        )
        onDispose {
            HampVidPlaybackHost.clearUiHooks()
        }
    }

    LaunchedEffect(state.historyResumedFromMs) {
        if (state.historyResumedFromMs != null) {
            delay(4500L)
            viewModel.clearHistoryResumedBanner()
        }
    }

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

    BackHandler(enabled = state.isFullscreen && !state.autoFullscreenEnabled && !isInPipMode) {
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

    // Sync fullscreen & default screen orientation and system bars
    DisposableEffect(
        activity,
        state.isFullscreen,
        state.defaultOrientation,
        isInPipMode,
        runtime.videoWidth,
        runtime.videoHeight
    ) {
        if (isInPipMode) return@DisposableEffect onDispose {}
        val window = activity?.window
        val insetsController = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        if (state.isFullscreen && activity != null && insetsController != null) {
            val lockPortrait = when (state.defaultOrientation) {
                com.hamp.vid.data.DefaultScreenOrientation.PORTRAIT -> true
                com.hamp.vid.data.DefaultScreenOrientation.LANDSCAPE -> false
                com.hamp.vid.data.DefaultScreenOrientation.AUTO -> {
                    val hasKnownSize = runtime.videoWidth > 0 && runtime.videoHeight > 0
                    if (hasKnownSize) {
                        PlayerGestureMath.shouldLockPortraitForFullscreen(runtime.videoWidth, runtime.videoHeight).also {
                            lastFullscreenPortraitLock = it
                        }
                    } else {
                        lastFullscreenPortraitLock ?: false
                    }
                }
            }
            activity.requestedOrientation = if (lockPortrait) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            } else {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
            insetsController.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
        } else if (activity != null && insetsController != null) {
            lastFullscreenPortraitLock = null
            activity.requestedOrientation = when (state.defaultOrientation) {
                com.hamp.vid.data.DefaultScreenOrientation.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                com.hamp.vid.data.DefaultScreenOrientation.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                com.hamp.vid.data.DefaultScreenOrientation.AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            insetsController.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {}
    }

    val anyModalOpen = showDownloadSheet ||
        showDownloadedOptionsDialog ||
        showSpeedSheet ||
        showCaptionsSheet ||
        showAudioTracksSheet ||
        showQualitySheet ||
        showPlaylistSheet ||
        showQueueSheet

    val activeSource = state.activeSource
    val isLiveStream = state.details?.liveState == LiveState.LIVE || state.details?.livestream == true
    val isSeekable = exoPlayer != null && (!isLiveStream || runtime.durationMs > 0L)

    val hasVideoTrack = runtime.hasVideoTrack && !isLikelyAudioOnlyUri(state.localUri) && !state.audioOnlyMode
    val canEnterPipManually = PlayerPipMath.canEnterPipManually(
        pipSupported = pipSupported,
        hasActivePlayer = exoPlayer != null,
        hasActiveSource = activeSource != null,
        hasVideoTrack = hasVideoTrack,
        hasPlaybackError = state.playbackError != null
    )
    val canAutoEnterPip = PlayerPipMath.canAutoEnterPip(
        pipSupported = pipSupported,
        autoEnterPipEnabled = state.autoEnterPipEnabled,
        isPlaying = runtime.isPlaying,
        hasActivePlayer = exoPlayer != null,
        hasActiveSource = activeSource != null,
        hasVideoTrack = hasVideoTrack,
        hasPlaybackError = state.playbackError != null,
        anyModalOpen = anyModalOpen
    )

    LaunchedEffect(canAutoEnterPip) {
        HampVidPlaybackHost.canAutoEnterPip = canAutoEnterPip
    }

    val currentActiveSource by rememberUpdatedState(activeSource)
    val currentOfflineOnly by rememberUpdatedState(state.offlineOnly)
    val currentBackgroundEnabled by rememberUpdatedState(state.backgroundPlaybackEnabled)
    val currentCanAutoEnterPip by rememberUpdatedState(canAutoEnterPip)
    val currentIsInPipMode by rememberUpdatedState(isInPipMode)
    val currentPipDismissedPendingStop by rememberUpdatedState(pipDismissedPendingStop)

    val currentPipParams = remember(
        context,
        runtime.videoWidth,
        runtime.videoHeight,
        videoBoundsHint,
        canAutoEnterPip,
        runtime.isPlaying,
        state.hasAnyAdjacentTrack,
        state.hasPrevious,
        state.nextQueueItem,
        isSeekable
    ) {
        buildPipParams(
            context = context,
            videoWidth = runtime.videoWidth,
            videoHeight = runtime.videoHeight,
            sourceRectHint = videoBoundsHint,
            autoEnterEnabled = canAutoEnterPip,
            isPlaying = runtime.isPlaying,
            hasQueueNavigation = state.hasAnyAdjacentTrack,
            hasPrevious = state.hasPrevious,
            hasNext = state.nextQueueItem != null,
            isSeekable = isSeekable
        )
    }
    val updatedPipParams by rememberUpdatedState(currentPipParams)

    // Keep system Picture-in-Picture parameters updated for API 31+ seamless/auto PiP
    LaunchedEffect(componentActivity, pipSupported, currentPipParams) {
        if (componentActivity != null && pipSupported) {
            runCatching {
                componentActivity.setPictureInPictureParams(currentPipParams)
            }
        }
    }

    // Pre-Android 12 (API 26..30) auto-PiP on user leave hint
    DisposableEffect(componentActivity, pipSupported) {
        if (componentActivity == null || !pipSupported || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return@DisposableEffect onDispose {}
        }
        val leaveListener = Runnable {
            if (currentCanAutoEnterPip && !componentActivity.isInPictureInPictureMode) {
                runCatching {
                    componentActivity.enterPictureInPictureMode(updatedPipParams)
                }
            }
        }
        componentActivity.addOnUserLeaveHintListener(leaveListener)
        onDispose {
            componentActivity.removeOnUserLeaveHintListener(leaveListener)
        }
    }

    val performPlayPause = {
        val player = exoPlayer
        if (player != null) {
            controlsInteractionToken++
            if (player.isPlaying) {
                HampVidPlaybackHost.shouldAutoPlay = false
                player.pause()
            } else {
                if (player.playbackState == Player.STATE_ENDED) {
                    autoAdvanceDismissedForVideo = false
                    player.seekTo(0L)
                }
                HampVidPlaybackHost.shouldAutoPlay = true
                player.play()
            }
        }
    }

    val performSeekBy = { deltaMs: Long ->
        val player = exoPlayer
        if (player != null && (!isLiveStream || runtime.durationMs <= 0L)) {
            autoAdvanceDismissedForVideo = false
            if (showControls) controlsInteractionToken++
            val maxDur = player.duration.takeIf { it > 0L }
                ?: runtime.durationMs.takeIf { it > 0L }
                ?: Long.MAX_VALUE
            val nextBurst = PlayerGestureMath.accumulateSeekBurst(
                previous = seekBurst,
                deltaMs = deltaMs,
                livePlayerPosMs = player.currentPosition.coerceAtLeast(0L),
                maxDurationMs = maxDur,
                nowMs = SystemClock.uptimeMillis()
            )
            seekBurst = nextBurst
            HampVidPlaybackHost.performUserSeek(nextBurst.targetPositionMs, fastKeyFrame = false)
        }
    }

    val performNext = {
        controlsInteractionToken++
        HampVidPlaybackHost.shouldAutoPlay = true
        HampVidPlaybackHost.pendingRestorePositionMs = 0L
        HampVidPlaybackHost.restorePending = false
        if (viewModel.playNext()) {
            autoAdvanceSecondsLeft = null
        }
    }

    val performPrevious = {
        controlsInteractionToken++
        autoAdvanceDismissedForVideo = false
        val player = exoPlayer
        val pos = player?.currentPosition?.coerceAtLeast(0L) ?: runtime.positionMs
        if (pos > 5_000L && isSeekable) {
            viewModel.prepareExplicitRestart()
            HampVidPlaybackHost.performUserSeek(0L, fastKeyFrame = false)
        } else {
            HampVidPlaybackHost.shouldAutoPlay = true
            HampVidPlaybackHost.pendingRestorePositionMs = 0L
            HampVidPlaybackHost.restorePending = false
            if (viewModel.playPrevious()) {
                autoAdvanceSecondsLeft = null
            } else if (isSeekable) {
                viewModel.prepareExplicitRestart()
                HampVidPlaybackHost.performUserSeek(0L, fastKeyFrame = false)
            }
        }
    }

    PipControlBroadcastEffect(
        enabled = isInPipMode,
        context = context,
        onPlayPause = performPlayPause,
        onNext = { performNext() },
        onPrevious = { performPrevious() },
        onRewind = { performSeekBy(-PlayerGestureMath.DEFAULT_SEEK_STEP_MS) },
        onForward = { performSeekBy(PlayerGestureMath.DEFAULT_SEEK_STEP_MS) }
    )

    LaunchedEffect(
        runtime.positionMs,
        runtime.durationMs,
        runtime.isPlaying,
        state.sponsorSegments,
        state.sponsorBlockEnabled,
        state.sponsorBlockBehavior,
        state.sponsorBlockCategories,
        isScrubbing,
        isHorizontalGestureScrubbing
    ) {
        if (isLiveStream || runtime.durationMs <= 0L) return@LaunchedEffect
        val targetMs = viewModel.onPlaybackPositionForSponsorBlock(
            positionMs = runtime.positionMs,
            durationMs = runtime.durationMs,
            isScrubbing = isScrubbing || isHorizontalGestureScrubbing,
            isPlaying = runtime.isPlaying
        )
        if (targetMs != null) {
            HampVidPlaybackHost.performUserSeek(targetMs, fastKeyFrame = false)
        }
    }

    LaunchedEffect(state.sponsorSkipUndo?.token) {
        if (state.sponsorSkipUndo != null) {
            delay(5_000L)
            viewModel.dismissSponsorSkipUndo()
        }
    }

    // Lifecycle observer coordinating Foreground, PiP, and Media3 Background Audio Playback
    // (Skipped when MainActivity coordinates playback lifecycle globally for mini-player support.)
    DisposableEffect(lifecycleOwner, viewModel, manageLifecycleInternally) {
        if (!manageLifecycleInternally) return@DisposableEffect onDispose {}
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    HampVidPlaybackHost.isUiInForeground = true
                    HampVidPlaybackHost.keepAliveInBackground = false
                    attachVideoSurface = true
                    serviceSessionActive = true
                    val src = currentActiveSource
                    if (!currentOfflineOnly && src != null && !MediaSelection.isFreshRemoteSource(src)) {
                        viewModel.retryDetails(force = false)
                    }
                    HampVidPlaybackHost.bindViewModel(context, viewModel)
                }
                Lifecycle.Event.ON_RESUME -> {
                    HampVidPlaybackHost.isUiInForeground = true
                    pipDismissedPendingStop = false
                    attachVideoSurface = true
                    if (HampVidPlaybackHost.pausedByLifecycle) {
                        HampVidPlaybackHost.pausedByLifecycle = false
                        HampVidPlaybackHost.exoPlayer?.let { player ->
                            if (!player.playWhenReady && HampVidPlaybackHost.shouldAutoPlay) {
                                player.play()
                            }
                        }
                    }
                }
                Lifecycle.Event.ON_PAUSE -> {
                    HampVidPlaybackHost.isUiInForeground = false
                    val player = HampVidPlaybackHost.exoPlayer
                    val inPipOrTransition = (activity?.isInPictureInPictureMode == true) ||
                        currentIsInPipMode ||
                        currentCanAutoEnterPip
                    val keepAudioOnBackground = currentBackgroundEnabled &&
                        player != null &&
                        (player.isPlaying || player.playWhenReady)

                    if (player != null) {
                        val wasAutoPlay = HampVidPlaybackHost.shouldAutoPlay || player.playWhenReady
                        val snapPos = HampVidPlaybackHost.snapshotCurrentPosition()
                        val dur = player.duration.takeIf { it != androidx.media3.common.C.TIME_UNSET && it > 0L }
                            ?: runtime.durationMs
                        if (dur > 0L && !player.isCurrentMediaItemLive) {
                            viewModel.flushProgress(snapPos, dur)
                        }
                        viewModel.savePlaybackSnapshot(
                            positionMs = snapPos,
                            autoPlay = wasAutoPlay
                        )
                        if (!inPipOrTransition && !keepAudioOnBackground) {
                            if (wasAutoPlay && player.playWhenReady) {
                                HampVidPlaybackHost.pausedByLifecycle = true
                            }
                            if (player.isPlaying || player.playWhenReady) {
                                player.pause()
                            }
                        }
                    }
                }
                Lifecycle.Event.ON_STOP -> {
                    HampVidPlaybackHost.isUiInForeground = false
                    val player = HampVidPlaybackHost.exoPlayer
                    val isScreenInteractive = powerManager?.isInteractive != false
                    val dismissedFromPip = currentPipDismissedPendingStop && isScreenInteractive
                    val activePlayback = player != null && (player.isPlaying || player.playWhenReady)
                    val stayAliveInBackground = !dismissedFromPip && currentBackgroundEnabled && activePlayback

                    if (stayAliveInBackground) {
                        HampVidPlaybackHost.keepAliveInBackground = true
                        attachVideoSurface = false
                        serviceSessionActive = true
                    } else {
                        pipDismissedPendingStop = false
                        attachVideoSurface = false
                        serviceSessionActive = false
                        HampVidPlaybackHost.pauseAndSuspendForStop(forceAutoPlayOff = dismissedFromPip)
                        runCatching {
                            context.stopService(Intent(context, HampVidPlaybackService::class.java))
                        }
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Observe app-wide network changes during playback so ABR ceiling and audio cap adapt seamlessly
    LaunchedEffect(context, state.offlineOnly) {
        if (!state.offlineOnly) {
            val app = context.applicationContext as? com.hamp.vid.HampVidApplication
            val profileFlow = app?.networkMonitor?.profile ?: NetworkPolicy.observeNetworkProfile(context)
            profileFlow.collect { profile ->
                viewModel.updateNetworkProfile(profile)
            }
        }
    }

    // Auto-hide controls after 3.2s of inactivity while playing, not scrubbing, and no modal sheet open
    LaunchedEffect(
        showControls,
        runtime.isPlaying,
        isScrubbing,
        isHorizontalGestureScrubbing,
        anyModalOpen,
        isInPipMode,
        controlsInteractionToken
    ) {
        if (showControls && runtime.isPlaying && !isScrubbing && !isHorizontalGestureScrubbing && !anyModalOpen && !isInPipMode) {
            delay(3200L)
            showControls = false
        }
    }

    val autoAdvanceEligible = runtime.isEnded &&
        !runtime.isPlaying &&
        state.autoplayNextEnabled &&
        state.nextQueueItem != null &&
        !anyModalOpen &&
        !autoAdvanceDismissedForVideo &&
        !isInPipMode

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
        HampVidPlaybackHost.shouldAutoPlay = true
        HampVidPlaybackHost.pendingRestorePositionMs = 0L
        HampVidPlaybackHost.restorePending = false
        viewModel.playNext()
    }

    LaunchedEffect(state.feedbackMessage) {
        val msg = state.feedbackMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearFeedback()
        }
    }

    val displayedPositionMs = when {
        isScrubbing || isHorizontalGestureScrubbing -> scrubPositionMs
        seekBurst != null -> seekBurst!!.targetPositionMs
        else -> runtime.positionMs
    }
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

    val isPortraitVideo = PlayerGestureMath.isPortraitVideo(runtime.videoWidth, runtime.videoHeight)

    val videoProps = VideoContainerProps(
        state = state,
        activeSource = activeSource,
        exoPlayer = exoPlayer,
        useCompatibilityRenderer = runtime.useCompatibilityRenderer,
        activity = activity,
        isInPipMode = isInPipMode,
        pipSupported = pipSupported,
        canEnterPipManually = canEnterPipManually,
        attachVideoSurface = attachVideoSurface,
        posterVisible = runtime.posterVisible,
        showControls = showControls && !isInPipMode,
        isPlaying = runtime.isPlaying,
        isEnded = runtime.isEnded,
        isBuffering = runtime.isBuffering,
        isSeekable = isSeekable,
        displayedPositionMs = displayedPositionMs,
        bufferedPositionMs = runtime.bufferedPositionMs,
        cachedRanges = runtime.cachedRanges,
        durationMs = runtime.durationMs,
        isScrubbing = isScrubbing,
        scrubOriginPositionMs = scrubOriginPositionMs,
        fineScrubScale = fineScrubScale,
        isHorizontalGestureScrubbing = isHorizontalGestureScrubbing,
        brightness = brightness,
        brightnessOverrideApplied = brightnessOverrideApplied,
        captionText = captionText,
        verticalGauge = verticalGauge,
        toastHud = toastHud,
        seekBurst = seekBurst,
        autoAdvanceSecondsLeft = autoAdvanceSecondsLeft,
        onToggleControls = {
            if (!isInPipMode) {
                showControls = !showControls
                if (showControls) controlsInteractionToken++
            }
        },
        onBackOrExitFullscreen = {
            controlsInteractionToken++
            if (state.isFullscreen && !state.autoFullscreenEnabled) viewModel.setFullscreen(false) else onBack()
        },
        onToggleAspectRatio = {
            controlsInteractionToken++
            val nextFill = viewModel.toggleFillScreen()
            triggerToast(
                Icons.Outlined.AspectRatio,
                if (nextFill) "Fill screen" else "Fit to screen"
            )
        },
        onEnterPip = {
            if (componentActivity != null && canEnterPipManually) {
                controlsInteractionToken++
                runCatching {
                    componentActivity.enterPictureInPictureMode(currentPipParams)
                }
            }
        },
        onVideoBoundsChanged = { bounds ->
            if (bounds.width() > 0 && bounds.height() > 0 && bounds != videoBoundsHint) {
                videoBoundsHint = bounds
            }
        },
        onToggleFullscreen = {
            controlsInteractionToken++
            viewModel.toggleFullscreen()
        },
        onOpenCaptions = {
            controlsInteractionToken++
            showCaptionsSheet = true
        },
        onOpenAudioTracks = {
            controlsInteractionToken++
            showAudioTracksSheet = true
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
            HampVidPlaybackHost.shouldAutoPlay = true
            HampVidPlaybackHost.pendingRestorePositionMs = 0L
            HampVidPlaybackHost.restorePending = false
            onPlayOnline()
        },
        onRetryDetails = {
            controlsInteractionToken++
            HampVidPlaybackHost.shouldAutoPlay = true
            exoPlayer?.playWhenReady = true
            viewModel.retryDetails()
        },
        onPlayPause = { performPlayPause() },
        onPrevious = { performPrevious() },
        onNext = { performNext() },
        onPlayNextNow = { performNext() },
        onCancelAutoAdvance = {
            controlsInteractionToken++
            autoAdvanceDismissedForVideo = true
            autoAdvanceSecondsLeft = null
        },
        onSkipSponsor = {
            controlsInteractionToken++
            val currentPos = exoPlayer?.currentPosition?.coerceAtLeast(0L) ?: runtime.positionMs
            val targetMs = viewModel.skipActiveSponsorSegment(currentPos, runtime.durationMs)
            if (targetMs != null) {
                HampVidPlaybackHost.performUserSeek(targetMs, fastKeyFrame = false)
            }
        },
        onUndoSponsorSkip = {
            controlsInteractionToken++
            val resumeMs = viewModel.undoLastSponsorSkip()
            if (resumeMs != null) {
                HampVidPlaybackHost.performUserSeek(resumeMs, fastKeyFrame = false)
            }
        },
        onSeekBy = { deltaMs -> performSeekBy(deltaMs) },
        onScrubChange = { target, precisionScale ->
            val hasStoryboard = state.details?.storyboardSpec != null
            if (!isScrubbing) {
                scrubOriginPositionMs = exoPlayer?.currentPosition?.coerceAtLeast(0L) ?: runtime.positionMs
                HampVidPlaybackHost.beginUserScrub(pauseForLivePreview = !hasStoryboard)
            }
            isScrubbing = true
            scrubPositionMs = target
            fineScrubScale = precisionScale
            if (!hasStoryboard && isSeekable) {
                val now = SystemClock.uptimeMillis()
                val interval = if (state.offlineOnly) 180L else 360L
                if (now - lastLivePreviewSeekAtMs >= interval) {
                    lastLivePreviewSeekAtMs = now
                    HampVidPlaybackHost.scrubPreviewSeek(target)
                }
            }
        },
        onScrubFinish = {
            controlsInteractionToken++
            autoAdvanceDismissedForVideo = false
            fineScrubScale = 1f
            if (isScrubbing) {
                HampVidPlaybackHost.finishUserScrub(scrubPositionMs)
            }
            isScrubbing = false
        },
        onScrubCancel = {
            fineScrubScale = 1f
            if (isScrubbing) {
                HampVidPlaybackHost.finishUserScrub(scrubOriginPositionMs)
            }
            isScrubbing = false
        },
        onHorizontalScrubStart = {
            val hasStoryboard = state.details?.storyboardSpec != null
            val curPos = exoPlayer?.currentPosition?.coerceAtLeast(0L) ?: runtime.positionMs
            scrubOriginPositionMs = curPos
            scrubPositionMs = curPos
            fineScrubScale = 1f
            horizontalScrubAccumFloatMs = curPos.toFloat()
            isHorizontalGestureScrubbing = true
            HampVidPlaybackHost.beginUserScrub(pauseForLivePreview = !hasStoryboard)
        },
        onHorizontalScrubBy = { deltaMs ->
            val maxDur = exoPlayer?.duration?.takeIf { it > 0L } ?: runtime.durationMs
            if (maxDur > 0L) {
                val nextFloat = (horizontalScrubAccumFloatMs + deltaMs).coerceIn(0f, maxDur.toFloat())
                horizontalScrubAccumFloatMs = nextFloat
                val nextTarget = nextFloat.roundToLong().coerceIn(0L, maxDur)
                scrubPositionMs = nextTarget
                if (state.details?.storyboardSpec == null && isSeekable) {
                    val now = SystemClock.uptimeMillis()
                    val interval = if (state.offlineOnly) 180L else 360L
                    if (now - lastLivePreviewSeekAtMs >= interval) {
                        lastLivePreviewSeekAtMs = now
                        HampVidPlaybackHost.scrubPreviewSeek(nextTarget)
                    }
                }
            }
        },
        onHorizontalScrubFinish = {
            controlsInteractionToken++
            autoAdvanceDismissedForVideo = false
            fineScrubScale = 1f
            if (isHorizontalGestureScrubbing) {
                HampVidPlaybackHost.finishUserScrub(scrubPositionMs)
            }
            isHorizontalGestureScrubbing = false
        },
        onHorizontalScrubCancel = {
            fineScrubScale = 1f
            isHorizontalGestureScrubbing = false
            HampVidPlaybackHost.finishUserScrub(scrubOriginPositionMs)
        },
        onRestartFromBeginning = {
            controlsInteractionToken++
            viewModel.prepareExplicitRestart()
            HampVidPlaybackHost.performUserSeek(0L, fastKeyFrame = false)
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

    // Preserve AndroidView(PlayerView) surface across fullscreen, PiP, and rotation transitions
    val movableVideoSurface = remember {
        movableContentOf<Modifier, VideoContainerProps> { boxMod, props ->
            PlayerVideoContainer(modifier = boxMod, props = props)
        }
    }

    if (isInPipMode) {
        movableVideoSurface(
            Modifier
                .fillMaxSize()
                .background(Color.Black),
            videoProps
        )
        return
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
                                    isDisliked = isDisliked,
                                    isSaved = isSaved,
                                    isDownloaded = isDownloaded,
                                    onToggleLike = { viewModel.toggleLike() },
                                    onToggleDislike = { viewModel.toggleDislike() },
                                    onToggleSave = { viewModel.toggleSave() },
                                    onOpenPlaylistSheet = { showPlaylistSheet = true },
                                    onOpenDownload = downloadClick,
                                    onToggleAudioOnly = { viewModel.toggleAudioOnlyMode() }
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
                                    HampVidPlaybackHost.shouldAutoPlay = true
                                    exoPlayer?.playWhenReady = true
                                    viewModel.retryDetails()
                                },
                                onPlayOnline = {
                                    HampVidPlaybackHost.shouldAutoPlay = true
                                    HampVidPlaybackHost.pendingRestorePositionMs = 0L
                                    HampVidPlaybackHost.restorePending = false
                                    onPlayOnline()
                                },
                                onRetryComments = { viewModel.retryComments() },
                                onLoadMoreComments = { viewModel.loadMoreComments() },
                                onRetryRelated = { viewModel.retryRelated() },
                                onOpenVideo = { rel ->
                                    HampVidPlaybackHost.shouldAutoPlay = true
                                    HampVidPlaybackHost.pendingRestorePositionMs = 0L
                                    HampVidPlaybackHost.restorePending = false
                                    onOpenVideo(rel)
                                },
                                onPrevious = { performPrevious() },
                                onNext = { performNext() },
                                onOpenQueue = { showQueueSheet = true },
                                currentPositionMs = displayedPositionMs,
                                onSeekToPosition = { targetMs ->
                                    if (isSeekable) {
                                        controlsInteractionToken++
                                        HampVidPlaybackHost.performUserSeek(targetMs, fastKeyFrame = false)
                                    }
                                }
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
                                        isDisliked = isDisliked,
                                        isSaved = isSaved,
                                        isDownloaded = isDownloaded,
                                        onToggleLike = { viewModel.toggleLike() },
                                        onToggleDislike = { viewModel.toggleDislike() },
                                        onToggleSave = { viewModel.toggleSave() },
                                        onOpenPlaylistSheet = { showPlaylistSheet = true },
                                        onOpenDownload = downloadClick,
                                        onToggleAudioOnly = { viewModel.toggleAudioOnlyMode() }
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
                                        HampVidPlaybackHost.shouldAutoPlay = true
                                        exoPlayer?.playWhenReady = true
                                        viewModel.retryDetails()
                                    },
                                    onPlayOnline = {
                                        HampVidPlaybackHost.shouldAutoPlay = true
                                        HampVidPlaybackHost.pendingRestorePositionMs = 0L
                                        HampVidPlaybackHost.restorePending = false
                                        onPlayOnline()
                                    },
                                    onRetryComments = { viewModel.retryComments() },
                                    onLoadMoreComments = { viewModel.loadMoreComments() },
                                    onRetryRelated = { viewModel.retryRelated() },
                                    onOpenVideo = { rel ->
                                        HampVidPlaybackHost.shouldAutoPlay = true
                                        HampVidPlaybackHost.pendingRestorePositionMs = 0L
                                        HampVidPlaybackHost.restorePending = false
                                        onOpenVideo(rel)
                                    },
                                    onPrevious = { performPrevious() },
                                    onNext = { performNext() },
                                    onOpenQueue = { showQueueSheet = true },
                                    currentPositionMs = displayedPositionMs,
                                    onSeekToPosition = { targetMs ->
                                        if (isSeekable) {
                                            controlsInteractionToken++
                                            HampVidPlaybackHost.performUserSeek(targetMs, fastKeyFrame = false)
                                        }
                                    }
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
        showAudioTracksSheet = showAudioTracksSheet,
        onDismissAudioTracksSheet = { showAudioTracksSheet = false },
        onSelectAudioTrack = { trackId ->
            controlsInteractionToken++
            val pos = if (exoPlayer?.playbackState == Player.STATE_ENDED) {
                0L
            } else {
                exoPlayer?.currentPosition ?: -1L
            }
            if (pos >= 0L) {
                HampVidPlaybackHost.pendingRestorePositionMs = pos
                HampVidPlaybackHost.restorePending = true
            }
            viewModel.selectAudioTrack(trackId)
        },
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
                    HampVidPlaybackHost.pendingRestorePositionMs = pos
                    HampVidPlaybackHost.restorePending = true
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
            HampVidPlaybackHost.shouldAutoPlay = true
            HampVidPlaybackHost.pendingRestorePositionMs = 0L
            HampVidPlaybackHost.restorePending = false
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

    val containerModifier = if (!props.isInPipMode) {
        modifier.onGloballyPositioned { coords ->
            props.onVideoBoundsChanged(coords.boundsInWindow().toAndroidRectF().toRect())
        }
    } else {
        modifier
    }

    BoxWithConstraints(modifier = containerModifier) {
        val playerWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val playerHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val isCompactWidth = maxWidth < 430.dp
        val isCompactHeight = maxHeight < 270.dp
        val showNativeVideo = exoPlayer != null && activeSource != null && state.playbackError == null
        if (exoPlayer != null && state.playbackError == null) {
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
                            player = if (props.attachVideoSurface) exoPlayer else null
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        }
                    },
                    update = { view ->
                        val targetPlayer = if (props.attachVideoSurface) exoPlayer else null
                        if (view.player !== targetPlayer) {
                            view.player = targetPlayer
                        }
                        view.resizeMode = if (state.fillScreen && !props.isInPipMode) {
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

        if ((!showNativeVideo || props.posterVisible || state.audioOnlyMode) && state.thumbnail.isNotBlank()) {
            AsyncImage(
                model = state.thumbnail,
                contentDescription = state.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        if (state.audioOnlyMode && !props.isInPipMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.62f))
                    .testTag("player_audio_only_overlay"),
                contentAlignment = Alignment.Center
            ) {
                androidx.compose.foundation.layout.Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 16.dp)
                ) {
                    androidx.compose.material3.Icon(
                        imageVector = Icons.Filled.Headphones,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(30.dp)
                    )
                    Text(
                        text = stringResource(
                            if (state.audioOnlySavesData) {
                                R.string.player_audio_only_active_badge
                            } else {
                                R.string.player_audio_only_same_data_badge
                            }
                        ),
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }

        if (props.isInPipMode) {
            if (props.captionText.isNotBlank() && showNativeVideo) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.Black.copy(alpha = 0.78f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = props.captionText,
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall,
                        textAlign = TextAlign.Center
                    )
                }
            }
            return@BoxWithConstraints
        }

        // Gradient scrim
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Black.copy(alpha = 0.82f),
                            Color.Black.copy(alpha = 0.30f),
                            Color.Black.copy(alpha = 0.22f),
                            Color.Black.copy(alpha = 0.88f)
                        )
                    )
                )
        )

        // Software brightness overlay fallback when no window is attached
        if (props.activity == null && props.brightnessOverrideApplied && props.brightness < 1.0f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = (1.0f - props.brightness).coerceIn(0f, 0.9f)))
            )
        }

        // Unified edge-safe gesture overlay (tap / cumulative double-tap seek / horizontal scrub / brightness & volume)
        PlayerGestureSurface(
            playerWidthPx = playerWidthPx,
            playerHeightPx = playerHeightPx,
            durationMs = props.durationMs,
            showNativeVideo = showNativeVideo,
            isSeekable = props.isSeekable,
            isFullscreen = state.isFullscreen,
            controlsVisible = props.showControls,
            onToggleControls = props.onToggleControls,
            onSeekBy = props.onSeekBy,
            onHorizontalScrubStart = props.onHorizontalScrubStart,
            onHorizontalScrubBy = props.onHorizontalScrubBy,
            onHorizontalScrubFinish = props.onHorizontalScrubFinish,
            onHorizontalScrubCancel = props.onHorizontalScrubCancel,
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
