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
import android.view.WindowManager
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.animation.core.snap
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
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
import androidx.media3.ui.PlayerView
import com.hamp.vid.domain.ContentType
import com.hamp.vid.domain.LiveState
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.data.network.AndroidNetworkPolicy
import com.hamp.vid.playback.HampVidPlaybackHost
import com.hamp.vid.playback.HampVidPlaybackService
import com.hamp.vid.playback.isLikelyAudioOnlyUri
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    viewModel: PlayerViewModel,
    onBack: () -> Unit,
    onOpenVideo: (LiveVideo) -> Unit,
    onPlayOnline: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onDownloadVideo: ((LiveVideo) -> Unit)? = null,
    onOpenChannel: (String, String, String) -> Unit = { _, _, _ -> },
    manageLifecycleInternally: Boolean = true,
    externalInPipMode: Boolean? = null,
    onExternalVideoBoundsChanged: ((Rect) -> Unit)? = null,
    onExternalAnyModalOpenChanged: ((Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val runtime by HampVidPlaybackHost.runtimeState.collectAsStateWithLifecycle()
    val isLiked by viewModel.isLiked.collectAsStateWithLifecycle()
    val isDisliked by viewModel.isDisliked.collectAsStateWithLifecycle()
    val isSaved by viewModel.isSaved.collectAsStateWithLifecycle()
    val savedVideoIds by viewModel.savedVideoIds.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val subscriptions by viewModel.subscriptions.collectAsStateWithLifecycle()
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val allowMobileDataDownloads by viewModel.allowMobileDataDownloads.collectAsStateWithLifecycle()
    val downloadSpeedLimitKbps by viewModel.downloadSpeedLimitKbps.collectAsStateWithLifecycle()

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

    // Track visibility & release shared engine ONLY when manageLifecycleInternally is true (standalone mode).
    // When MainActivity manages lifecycle globally, auto-PiP stays armed across minimize -> FloatingMiniPlayer.
    DisposableEffect(viewModel, manageLifecycleInternally) {
        HampVidPlaybackHost.setPlayerScreenVisible(true)
        onDispose {
            HampVidPlaybackHost.setPlayerScreenVisible(false)
            HampVidPlaybackHost.clearUiHooks()
            if (activity?.isChangingConfigurations != true && manageLifecycleInternally) {
                if (componentActivity != null && pipSupported && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching {
                        componentActivity.setPictureInPictureParams(
                            PictureInPictureParams.Builder()
                                .setAutoEnterEnabled(false)
                                .build()
                        )
                    }
                }
                HampVidPlaybackHost.releaseIfOwner(viewModel)
                runCatching {
                    context.stopService(Intent(context, HampVidPlaybackService::class.java))
                }
            }
        }
    }

    var isScrubbing by remember { mutableStateOf(false) }
    var isScrubCancelActive by remember { mutableStateOf(false) }
    var isHorizontalGestureScrubbing by remember { mutableStateOf(false) }
    var scrubOriginPositionMs by remember { mutableLongStateOf(0L) }
    var scrubPositionMs by remember { mutableLongStateOf(0L) }
    var fineScrubScale by remember { mutableFloatStateOf(1f) }
    var lastLivePreviewSeekAtMs by remember { mutableLongStateOf(0L) }
    var horizontalScrubAccumFloatMs by remember { mutableFloatStateOf(0f) }
    var showControls by remember { mutableStateOf(true) }
    var isControlsLocked by remember(state.videoId) { mutableStateOf(false) }
    var isHoldSpeedActive by remember(state.videoId) { mutableStateOf(false) }
    var speedBeforeHold by remember(state.videoId) { mutableFloatStateOf(1.0f) }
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
    var descriptionExpanded by rememberSaveable { mutableStateOf(false) }
    var descriptionUsesModal by remember { mutableStateOf(false) }

    var showDownloadSheet by rememberSaveable { mutableStateOf(false) }
    var showPlayerSettingsSheet by rememberSaveable { mutableStateOf(false) }
    var showPlaylistSheet by rememberSaveable { mutableStateOf(false) }
    var showQueueSheet by rememberSaveable { mutableStateOf(false) }
    var showChaptersSheet by rememberSaveable { mutableStateOf(false) }
    var showCommentsSheet by rememberSaveable { mutableStateOf(false) }
    var showFullscreenSuggestions by rememberSaveable { mutableStateOf(false) }
    var optionsVideo by remember { mutableStateOf<LiveVideo?>(null) }
    var playlistTargetVideo by remember { mutableStateOf<LiveVideo?>(null) }
    var showNativeDiagnostics by remember { mutableStateOf(false) }
    var autoAdvanceDismissedForVideo by remember(state.videoId, state.playbackSessionNonce) { mutableStateOf(false) }
    var autoAdvanceSecondsLeft by remember(state.videoId, state.playbackSessionNonce) { mutableStateOf<Int?>(null) }

    LaunchedEffect(state.isFullscreen) {
        if (!state.isFullscreen) showFullscreenSuggestions = false
    }
    var seenSleepTimerNonce by remember { mutableIntStateOf(state.sleepTimerExpiredNonce) }
    LaunchedEffect(state.sleepTimerExpiredNonce) {
        if (state.sleepTimerExpiredNonce > seenSleepTimerNonce) {
            seenSleepTimerNonce = state.sleepTimerExpiredNonce
            hudToken++
            toastHud = ToastHud(Icons.Outlined.Bedtime, "Sleep timer ended — paused", hudToken)
        }
    }

    val localPipMode = if (externalInPipMode == null) {
        rememberPipModeState(componentActivity) { entering ->
            HampVidPlaybackHost.updatePipMode(entering, updateDismissPending = true)
            if (entering) {
                pipDismissedPendingStop = false
                showControls = false
                isControlsLocked = false
                if (isHoldSpeedActive) {
                    isHoldSpeedActive = false
                    exoPlayer?.setPlaybackSpeed(speedBeforeHold)
                }
                verticalGauge = null
                seekBurst = null
                toastHud = null
            } else {
                pipDismissedPendingStop = true
            }
        }
    } else {
        false
    }
    val isInPipMode = externalInPipMode ?: localPipMode

    LaunchedEffect(isInPipMode) {
        if (externalInPipMode == null) {
            HampVidPlaybackHost.updatePipMode(isInPipMode)
        }
        if (isInPipMode) {
            showControls = false
            isControlsLocked = false
            if (isHoldSpeedActive) {
                isHoldSpeedActive = false
                exoPlayer?.setPlaybackSpeed(speedBeforeHold)
            }
            verticalGauge = null
            seekBurst = null
            toastHud = null
        }
    }

    val latestHoldSpeedActive by rememberUpdatedState(isHoldSpeedActive)
    val latestSpeedBeforeHold by rememberUpdatedState(speedBeforeHold)
    DisposableEffect(exoPlayer, state.videoId) {
        onDispose {
            if (latestHoldSpeedActive) {
                exoPlayer?.setPlaybackSpeed(latestSpeedBeforeHold)
            }
        }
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
                showPlayerSettingsSheet = false
                showCommentsSheet = false
                showFullscreenSuggestions = false
                optionsVideo = null
                playlistTargetVideo = null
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

    val effectiveFullscreenOverride = state.transientFullscreenOrientation ?: state.fullscreenOrientationOverride
    val resolvedFullscreenPortraitLock = PlayerGestureMath.resolveFullscreenPortraitLock(
        overrideOrientation = effectiveFullscreenOverride,
        defaultOrientation = state.defaultOrientation,
        videoWidth = runtime.videoWidth,
        videoHeight = runtime.videoHeight,
        lastAutoLock = lastFullscreenPortraitLock
    )

    // Sync fullscreen & default screen orientation and system bars
    DisposableEffect(
        activity,
        state.isFullscreen,
        state.defaultOrientation,
        state.fullscreenOrientationOverride,
        state.transientFullscreenOrientation,
        isInPipMode,
        runtime.videoWidth,
        runtime.videoHeight
    ) {
        if (isInPipMode) return@DisposableEffect onDispose {}
        val window = activity?.window
        val insetsController = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        if (state.isFullscreen && activity != null && insetsController != null) {
            val effectiveMode = effectiveFullscreenOverride ?: state.defaultOrientation
            if (effectiveMode == com.hamp.vid.data.DefaultScreenOrientation.AUTO &&
                runtime.videoWidth > 0 && runtime.videoHeight > 0
            ) {
                lastFullscreenPortraitLock = resolvedFullscreenPortraitLock
            }
            activity.requestedOrientation = if (resolvedFullscreenPortraitLock) {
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
        showPlayerSettingsSheet ||
        showPlaylistSheet ||
        showQueueSheet ||
        showChaptersSheet ||
        showCommentsSheet ||
        showFullscreenSuggestions ||
        (descriptionExpanded && descriptionUsesModal) ||
        optionsVideo != null ||
        playlistTargetVideo != null

    val activeSource = state.activeSource
    val isLiveStream = state.details?.liveState == LiveState.LIVE || state.details?.livestream == true
    val isSeekable = exoPlayer != null && (!isLiveStream || runtime.durationMs > 0L)

    val hasVideoTrack = runtime.hasVideoTrack && !isLikelyAudioOnlyUri(state.localUri) && !state.audioOnlyMode

    BackHandler(
        enabled = (isControlsLocked || descriptionExpanded || showFullscreenSuggestions || (state.isFullscreen && !state.autoFullscreenEnabled)) && !isInPipMode
    ) {
        when {
            isControlsLocked -> {
                isControlsLocked = false
                showControls = true
                controlsInteractionToken++
            }
            descriptionExpanded -> {
                descriptionExpanded = false
            }
            showFullscreenSuggestions -> {
                showFullscreenSuggestions = false
                controlsInteractionToken++
            }
            else -> viewModel.setFullscreen(false)
        }
    }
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

    LaunchedEffect(anyModalOpen, onExternalAnyModalOpenChanged) {
        onExternalAnyModalOpenChanged?.invoke(anyModalOpen)
    }

    LaunchedEffect(canAutoEnterPip, manageLifecycleInternally) {
        if (manageLifecycleInternally) {
            HampVidPlaybackHost.setCanAutoEnterPip(canAutoEnterPip)
        }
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
        isSeekable,
        state.seekIntervalSeconds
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
            isSeekable = isSeekable,
            seekIntervalSeconds = state.seekIntervalSeconds
        )
    }
    val updatedPipParams by rememberUpdatedState(currentPipParams)

    // Keep system Picture-in-Picture parameters updated for API 31+ seamless/auto PiP (standalone mode only; MainActivity handles this globally)
    LaunchedEffect(componentActivity, pipSupported, currentPipParams, manageLifecycleInternally) {
        if (manageLifecycleInternally && componentActivity != null && pipSupported) {
            runCatching {
                componentActivity.setPictureInPictureParams(currentPipParams)
            }
        }
    }

    // Pre-Android 12 (API 26..30) auto-PiP on user leave hint (standalone mode only)
    DisposableEffect(componentActivity, pipSupported, manageLifecycleInternally) {
        if (!manageLifecycleInternally || componentActivity == null || !pipSupported || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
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
            val shouldPause = player.isPlaying ||
                (player.playWhenReady && player.playbackState != Player.STATE_ENDED)
            if (shouldPause) {
                HampVidPlaybackHost.setShouldAutoPlay(false)
                player.pause()
            } else {
                if (player.playbackState == Player.STATE_ENDED) {
                    autoAdvanceDismissedForVideo = false
                    player.seekTo(0L)
                }
                HampVidPlaybackHost.setShouldAutoPlay(true)
                player.play()
            }
        }
    }

    val performSeekBy = { deltaMs: Long ->
        val player = exoPlayer
        if (player != null && isSeekable) {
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
        HampVidPlaybackHost.prepareForFreshPlayback(autoPlay = true)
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
            HampVidPlaybackHost.prepareForFreshPlayback(autoPlay = true)
            if (viewModel.playPrevious()) {
                autoAdvanceSecondsLeft = null
            } else if (isSeekable) {
                viewModel.prepareExplicitRestart()
                HampVidPlaybackHost.performUserSeek(0L, fastKeyFrame = false)
            }
        }
    }

    PipControlBroadcastEffect(
        enabled = manageLifecycleInternally && isInPipMode,
        context = context,
        onPlayPause = performPlayPause,
        onNext = { performNext() },
        onPrevious = { performPrevious() },
        onRewind = { performSeekBy(-(state.seekIntervalSeconds * 1000L)) },
        onForward = { performSeekBy(state.seekIntervalSeconds * 1000L) }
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
        // While actively playing, HampVidPlaybackHost's 250ms loop drives SponsorBlock checks.
        // Keep this effect strictly for paused state (manual skip pill & settings updates).
        if (isLiveStream || runtime.durationMs <= 0L || runtime.isPlaying) return@LaunchedEffect
        val targetMs = viewModel.onPlaybackPositionForSponsorBlock(
            positionMs = runtime.positionMs,
            durationMs = runtime.durationMs,
            isScrubbing = isScrubbing || isHorizontalGestureScrubbing,
            isPlaying = false
        )
        if (targetMs != null) {
            HampVidPlaybackHost.performUserSeek(targetMs, fastKeyFrame = false)
        }
    }

    LaunchedEffect(runtime.isPlaying) {
        if (!runtime.isPlaying && isHoldSpeedActive) {
            isHoldSpeedActive = false
            exoPlayer?.setPlaybackSpeed(speedBeforeHold)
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
                    attachVideoSurface = true
                    serviceSessionActive = true
                    val src = currentActiveSource
                    if (!currentOfflineOnly && src != null && !MediaSelection.isFreshRemoteSource(src)) {
                        viewModel.retryDetails(force = false)
                    }
                    HampVidPlaybackHost.onHostStart(context, viewModel)
                }
                Lifecycle.Event.ON_RESUME -> {
                    pipDismissedPendingStop = false
                    attachVideoSurface = true
                    HampVidPlaybackHost.onHostResume()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    HampVidPlaybackHost.onHostPause(
                        isChangingConfigurations = activity?.isChangingConfigurations == true,
                        activityInPipMode = activity?.isInPictureInPictureMode == true || currentIsInPipMode,
                        backgroundEnabled = currentBackgroundEnabled,
                        viewModel = viewModel
                    )
                }
                Lifecycle.Event.ON_STOP -> {
                    if (activity?.isChangingConfigurations == true) return@LifecycleEventObserver
                    if (currentPipDismissedPendingStop) {
                        HampVidPlaybackHost.updatePipMode(currentIsInPipMode, updateDismissPending = true)
                    }
                    val stayAliveInBackground = HampVidPlaybackHost.onHostStop(
                        isChangingConfigurations = false,
                        isInteractive = powerManager?.isInteractive != false,
                        backgroundEnabled = currentBackgroundEnabled,
                        alwaysStopServiceOnSuspend = true,
                        onStopService = {
                            runCatching {
                                context.stopService(Intent(context, HampVidPlaybackService::class.java))
                            }
                        }
                    )
                    if (stayAliveInBackground) {
                        attachVideoSurface = false
                        serviceSessionActive = true
                    } else {
                        pipDismissedPendingStop = false
                        attachVideoSurface = false
                        serviceSessionActive = false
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
            val profileFlow = app?.networkMonitor?.profile ?: AndroidNetworkPolicy.observeNetworkProfile(context)
            profileFlow.collect { profile ->
                viewModel.updateNetworkProfile(profile)
            }
        }
    }

    // Auto-hide controls after configured timeout (disabled when accessibility player is enabled)
    LaunchedEffect(
        showControls,
        isControlsLocked,
        runtime.isPlaying,
        isScrubbing,
        isHorizontalGestureScrubbing,
        anyModalOpen,
        isInPipMode,
        controlsInteractionToken,
        state.accessibilityPlayerEnabled,
        state.controlsTimeoutSeconds
    ) {
        if (showControls && isControlsLocked && !isInPipMode) {
            delay(2400L)
            showControls = false
        } else if (
            showControls &&
            !state.accessibilityPlayerEnabled &&
            runtime.isPlaying &&
            !isScrubbing &&
            !isHorizontalGestureScrubbing &&
            !anyModalOpen &&
            !isInPipMode
        ) {
            delay(state.controlsTimeoutSeconds.coerceAtLeast(3) * 1000L)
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
        HampVidPlaybackHost.prepareForFreshPlayback(autoPlay = true)
        viewModel.playNext()
    }

    val errorSnackbarController = com.hamp.vid.ui.components.rememberErrorSnackbarController(snackbarHostState)
    LaunchedEffect(state.feedbackMessage, state.feedbackError) {
        val err = state.feedbackError
        val msg = state.feedbackMessage
        val coveredByModalWindow = showDownloadSheet ||
            showPlayerSettingsSheet ||
            showPlaylistSheet ||
            showQueueSheet ||
            showChaptersSheet ||
            showCommentsSheet ||
            (descriptionExpanded && descriptionUsesModal) ||
            optionsVideo != null ||
            playlistTargetVideo != null
        if (err != null) {
            viewModel.clearFeedback()
            if (coveredByModalWindow) {
                android.widget.Toast.makeText(context, err.message, android.widget.Toast.LENGTH_SHORT).show()
            }
            errorSnackbarController.show(err)
        } else if (msg != null) {
            viewModel.clearFeedback()
            if (coveredByModalWindow) {
                android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
            } else {
                snackbarHostState.showSnackbar(msg)
            }
        }
    }
    com.hamp.vid.ui.components.ErrorDetailsSheetHost(errorSnackbarController)

    val activeSeekBurst = seekBurst
    val displayedPositionMs = when {
        isScrubbing || isHorizontalGestureScrubbing -> scrubPositionMs
        activeSeekBurst != null -> activeSeekBurst.targetPositionMs
        else -> runtime.positionMs
    }
    val captionText = remember(displayedPositionMs, state.captionCues, state.selectedCaptionTrackId) {
        viewModel.captionAt(displayedPositionMs / 1000.0)
    }

    val isSubscribed = remember(subscriptions, state.details?.channelId, state.channel) {
        viewModel.isChannelSubscribed()
    }

    val downloadsForVideo = remember(downloads, state.videoId) {
        downloads.filter { it.videoId == state.videoId && it.status != "cancelled" }
    }
    val isDownloaded = remember(downloadsForVideo) {
        downloadsForVideo.any { it.status == "completed" }
    }

    val subscribeClick = {
        viewModel.toggleSubscription()
        Unit
    }
    val downloadClick = {
        showDownloadSheet = true
    }

    val isPortraitVideo = PlayerGestureMath.isPortraitVideo(runtime.videoWidth, runtime.videoHeight)

    val videoProps = VideoContainerProps(
        state = state,
        activeSource = activeSource,
        exoPlayer = exoPlayer,
        useCompatibilityRenderer = runtime.useCompatibilityRenderer,
        activity = activity,
        isInPipMode = isInPipMode,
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
        isScrubCancelActive = isScrubCancelActive,
        scrubOriginPositionMs = scrubOriginPositionMs,
        fineScrubScale = fineScrubScale,
        isHorizontalGestureScrubbing = isHorizontalGestureScrubbing,
        isControlsLocked = isControlsLocked,
        isHoldSpeedActive = isHoldSpeedActive,
        holdSpeedLabel = com.hamp.vid.data.PlaybackPreferences.formatHoldSpeedLabel(state.holdSpeed),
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
        onUserControlInteraction = {
            controlsInteractionToken++
        },
        onToggleLock = {
            val nextLocked = !isControlsLocked
            isControlsLocked = nextLocked
            if (nextLocked) {
                showControls = false
                if (isHoldSpeedActive) {
                    isHoldSpeedActive = false
                    exoPlayer?.setPlaybackSpeed(speedBeforeHold)
                }
                triggerToast(Icons.Outlined.Lock, "Screen locked")
            } else {
                showControls = true
                controlsInteractionToken++
            }
        },
        onBackOrExitFullscreen = {
            controlsInteractionToken++
            if (isHoldSpeedActive) {
                isHoldSpeedActive = false
                exoPlayer?.setPlaybackSpeed(speedBeforeHold)
            }
            if (state.isFullscreen && !state.autoFullscreenEnabled) {
                viewModel.setFullscreen(false)
            } else {
                viewModel.resetFullscreenForMinimize()
                onBack()
            }
        },
        onToggleAspectRatio = {
            controlsInteractionToken++
            val nextFill = viewModel.toggleFillScreen()
            triggerToast(
                Icons.Outlined.AspectRatio,
                if (nextFill) "Fill screen" else "Fit to screen"
            )
        },
        isFullscreenPortrait = resolvedFullscreenPortraitLock,
        onToggleFullscreenOrientation = {
            controlsInteractionToken++
            val nextPortrait = viewModel.toggleFullscreenOrientation(resolvedFullscreenPortraitLock)
            triggerToast(
                Icons.Outlined.ScreenRotation,
                if (nextPortrait) "Portrait fullscreen" else "Landscape fullscreen"
            )
        },
        onPinchFillScreen = { fill ->
            val changed = viewModel.setFillScreen(fill)
            if (changed) {
                triggerToast(
                    Icons.Outlined.AspectRatio,
                    if (fill) "Fill screen" else "Fit to screen"
                )
            }
        },
        onVerticalSwipeUp = {
            controlsInteractionToken++
            when (
                PlayerGestureMath.resolveVerticalSwipeUp(
                    isFullscreen = state.isFullscreen,
                    isFullscreenPortrait = resolvedFullscreenPortraitLock,
                    autoFullscreenEnabled = state.autoFullscreenEnabled,
                    canShowMoreVideos = state.showRelatedContent && !state.offlineOnly && state.relatedVideos.isNotEmpty(),
                    isPortraitVideo = isPortraitVideo
                )
            ) {
                PlayerVerticalSwipeAction.ENTER_PORTRAIT_FULLSCREEN -> viewModel.enterPortraitFullscreen()
                PlayerVerticalSwipeAction.ENTER_LANDSCAPE_FULLSCREEN -> viewModel.enterLandscapeFullscreen()
                PlayerVerticalSwipeAction.EXIT_FULLSCREEN -> viewModel.setFullscreen(false)
                PlayerVerticalSwipeAction.OPEN_MORE_VIDEOS -> showFullscreenSuggestions = true
                else -> Unit
            }
        },
        onVerticalSwipeDown = {
            controlsInteractionToken++
            if (isHoldSpeedActive) {
                isHoldSpeedActive = false
                exoPlayer?.setPlaybackSpeed(speedBeforeHold)
            }
            if (showFullscreenSuggestions) {
                showFullscreenSuggestions = false
            } else {
                when (
                    PlayerGestureMath.resolveVerticalSwipeDown(
                        isFullscreen = state.isFullscreen,
                        isFullscreenPortrait = resolvedFullscreenPortraitLock,
                        isWideLandscape = false,
                        autoFullscreenEnabled = state.autoFullscreenEnabled
                    )
                ) {
                    PlayerVerticalSwipeAction.ENTER_PORTRAIT_FULLSCREEN -> viewModel.enterPortraitFullscreen()
                    PlayerVerticalSwipeAction.EXIT_FULLSCREEN -> viewModel.setFullscreen(false)
                    else -> Unit
                }
            }
        },
        onHoldSpeedStart = {
            val player = exoPlayer
            if (player != null && player.isPlaying && !isHoldSpeedActive) {
                speedBeforeHold = state.playbackSpeed
                isHoldSpeedActive = true
                player.setPlaybackSpeed(state.holdSpeed)
            }
        },
        onHoldSpeedEnd = {
            if (isHoldSpeedActive) {
                isHoldSpeedActive = false
                exoPlayer?.setPlaybackSpeed(speedBeforeHold)
            }
        },
        onDoubleTapPlayPause = {
            val player = exoPlayer
            if (player != null) {
                val willPause = player.isPlaying ||
                    (player.playWhenReady && player.playbackState != Player.STATE_ENDED)
                performPlayPause()
                triggerToast(
                    if (willPause) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    if (willPause) "Paused" else "Playing"
                )
            }
        },
        onVideoBoundsChanged = { bounds ->
            if (bounds.width() > 0 && bounds.height() > 0 && bounds != videoBoundsHint) {
                videoBoundsHint = bounds
                onExternalVideoBoundsChanged?.invoke(bounds)
            }
        },
        onToggleFullscreen = {
            controlsInteractionToken++
            viewModel.toggleFullscreen()
        },
        onOpenCaptions = {
            controlsInteractionToken++
            showPlayerSettingsSheet = true
        },
        onOpenAudioTracks = {
            controlsInteractionToken++
            showPlayerSettingsSheet = true
        },
        onOpenSpeed = {
            controlsInteractionToken++
            if (isHoldSpeedActive) {
                isHoldSpeedActive = false
                exoPlayer?.setPlaybackSpeed(speedBeforeHold)
            }
            showPlayerSettingsSheet = true
        },
        onOpenQuality = {
            controlsInteractionToken++
            showPlayerSettingsSheet = true
        },
        onOpenQueue = {
            controlsInteractionToken++
            showQueueSheet = true
        },
        onOpenChapters = {
            controlsInteractionToken++
            showChaptersSheet = true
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
            HampVidPlaybackHost.prepareForFreshPlayback(autoPlay = true)
            onPlayOnline()
        },
        onRetryDetails = {
            controlsInteractionToken++
            HampVidPlaybackHost.retryPlayback(viewModel)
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
            val startingScrub = !isScrubbing
            if (startingScrub) {
                scrubOriginPositionMs = exoPlayer?.currentPosition?.coerceAtLeast(0L) ?: runtime.positionMs
                lastLivePreviewSeekAtMs = SystemClock.uptimeMillis()
                HampVidPlaybackHost.beginUserScrub(pauseForLivePreview = !hasStoryboard)
            }
            isScrubbing = true
            scrubPositionMs = target
            fineScrubScale = precisionScale
            if (!startingScrub && !hasStoryboard && isSeekable) {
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
            isScrubCancelActive = false
            if (isScrubbing) {
                HampVidPlaybackHost.finishUserScrub(scrubPositionMs)
            }
            isScrubbing = false
        },
        onScrubCancel = {
            fineScrubScale = 1f
            isScrubCancelActive = false
            if (isScrubbing) {
                HampVidPlaybackHost.finishUserScrub(scrubOriginPositionMs)
            }
            isScrubbing = false
        },
        onScrubCancelStateChanged = { cancelling ->
            isScrubCancelActive = cancelling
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
            if (isHorizontalGestureScrubbing) {
                HampVidPlaybackHost.finishUserScrub(scrubOriginPositionMs)
            }
            isHorizontalGestureScrubbing = false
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
        },
        showFullscreenSuggestions = showFullscreenSuggestions,
        onOpenFullscreenSuggestions = {
            controlsInteractionToken++
            showFullscreenSuggestions = true
        },
        onDismissFullscreenSuggestions = {
            controlsInteractionToken++
            showFullscreenSuggestions = false
        },
        onSelectSuggestionVideo = { rel ->
            showFullscreenSuggestions = false
            HampVidPlaybackHost.prepareForFreshPlayback(autoPlay = true)
            onOpenVideo(rel)
        },
        onOpenSuggestionOptions = { rel ->
            optionsVideo = rel
        },
        onOpenSettings = {
            controlsInteractionToken++
            if (isHoldSpeedActive) {
                isHoldSpeedActive = false
                exoPlayer?.setPlaybackSpeed(speedBeforeHold)
            }
            showPlayerSettingsSheet = true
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
            LaunchedEffect(isWideLandscape) {
                descriptionUsesModal = isWideLandscape
            }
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
                                    videoProps.copy(
                                        isWideLandscape = true,
                                        onVerticalSwipeDown = {
                                            controlsInteractionToken++
                                            if (isHoldSpeedActive) {
                                                isHoldSpeedActive = false
                                                exoPlayer?.setPlaybackSpeed(speedBeforeHold)
                                            }
                                            when (
                                                PlayerGestureMath.resolveVerticalSwipeDown(
                                                    isFullscreen = false,
                                                    isFullscreenPortrait = false,
                                                    isWideLandscape = true,
                                                    autoFullscreenEnabled = state.autoFullscreenEnabled
                                                )
                                            ) {
                                                PlayerVerticalSwipeAction.ENTER_PORTRAIT_FULLSCREEN -> viewModel.enterPortraitFullscreen()
                                                else -> Unit
                                            }
                                        }
                                    )
                                )
                            }
                            val landscapeScrollState = rememberScrollState()
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .windowInsetsPadding(
                                        WindowInsets.safeDrawing.only(
                                            WindowInsetsSides.Start + WindowInsetsSides.Bottom
                                        )
                                    )
                                    .verticalScroll(landscapeScrollState)
                            ) {
                                VideoInfoBlock(
                                    state = state,
                                    isSubscribed = isSubscribed,
                                    onToggleSubscribe = subscribeClick,
                                    onOpenDescription = { descriptionExpanded = true },
                                    onPullDownFullscreen = if (!state.autoFullscreenEnabled && !isControlsLocked) {
                                        { viewModel.enterPortraitFullscreen() }
                                    } else {
                                        null
                                    },
                                    onOpenChannel = {
                                        onOpenChannel(state.details?.channelId.orEmpty(), state.channel, "")
                                    },
                                    canPullDownFullscreen = { landscapeScrollState.value == 0 }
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
                                onRetryDetails = { viewModel.retryDetails() },
                                onRetryStreamError = {
                                    HampVidPlaybackHost.retryPlayback(viewModel)
                                },
                                onPlayOnline = {
                                    HampVidPlaybackHost.prepareForFreshPlayback(autoPlay = true)
                                    onPlayOnline()
                                },
                                onRetryComments = { viewModel.retryComments() },
                                onLoadMoreComments = { viewModel.loadMoreComments() },
                                onRetryRelated = { viewModel.retryRelated() },
                                onOpenVideo = { rel ->
                                    HampVidPlaybackHost.prepareForFreshPlayback(autoPlay = true)
                                    onOpenVideo(rel)
                                },
                                onPrevious = { performPrevious() },
                                onNext = { performNext() },
                                onOpenQueue = { showQueueSheet = true },
                                onOpenChapters = { showChaptersSheet = true },
                                onOpenVideoOptions = { rel -> optionsVideo = rel },
                                currentPositionMs = displayedPositionMs,
                                onSeekToPosition = { targetMs ->
                                    if (isSeekable) {
                                        controlsInteractionToken++
                                        HampVidPlaybackHost.performUserSeek(targetMs, fastKeyFrame = false)
                                    }
                                },
                                onOpenCommentsSheet = { showCommentsSheet = true }
                            )
                        }
                    }
                    if (descriptionExpanded) {
                        PlayerDescriptionModalSheet(
                            state = state,
                            onDismiss = { descriptionExpanded = false },
                            onOpenChannel = {
                                descriptionExpanded = false
                                onOpenChannel(state.details?.channelId.orEmpty(), state.channel, "")
                            },
                            onSeekToPosition = { targetMs ->
                                if (isSeekable) {
                                    controlsInteractionToken++
                                    HampVidPlaybackHost.performUserSeek(targetMs, fastKeyFrame = false)
                                }
                            },
                            onOpenChapters = { showChaptersSheet = true }
                        )
                    }
                }
                else -> {
                    val density = LocalDensity.current
                    val detailsListState = androidx.compose.foundation.lazy.rememberLazyListState()
                    val expandThresholdPx = remember(density) {
                        with(density) { PlayerGestureMath.VERTICAL_NAV_SWIPE_DP.dp.toPx() }
                    }
                    val maxHeightFraction = if (isPortraitVideo) 0.44f else 0.50f
                    val inlineVideoHeightDp = if (isPortraitVideo) {
                        (wideMaxHeight * maxHeightFraction).coerceAtLeast(210.dp)
                    } else {
                        (maxWidth.coerceAtMost(920.dp) * (9f / 16f))
                            .coerceAtMost((wideMaxHeight * maxHeightFraction).coerceAtLeast(180.dp))
                    }
                    val statusBarTopDp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
                    val centerOffsetPx = with(density) {
                        ((wideMaxHeight - inlineVideoHeightDp) * 0.5f - statusBarTopDp)
                            .coerceAtLeast(0.dp)
                            .toPx()
                    }
                    var portraitExpandDragPx by remember { mutableFloatStateOf(0f) }
                    var isDraggingPortraitExpand by remember { mutableStateOf(false) }
                    LaunchedEffect(state.isFullscreen) {
                        portraitExpandDragPx = 0f
                        isDraggingPortraitExpand = false
                    }
                    val animatedPortraitExpandDragPx by animateFloatAsState(
                        targetValue = portraitExpandDragPx,
                        animationSpec = if (isDraggingPortraitExpand) snap() else spring(stiffness = 500f),
                        label = "portrait_expand_drag"
                    )
                    val dragFraction = (animatedPortraitExpandDragPx / (expandThresholdPx * 1.35f).coerceAtLeast(1f))
                        .coerceIn(0f, 1f)
                    val videoDragTranslateYPx = animatedPortraitExpandDragPx.coerceIn(0f, centerOffsetPx)
                    val pullToPortraitFullscreenConnection = remember(
                        expandThresholdPx,
                        centerOffsetPx,
                        detailsListState,
                        isControlsLocked,
                        state.autoFullscreenEnabled
                    ) {
                        object : NestedScrollConnection {
                            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                                if (portraitExpandDragPx > 0f && available.y < 0f) {
                                    val consumedY = (-available.y).coerceAtMost(portraitExpandDragPx)
                                    val next = (portraitExpandDragPx - consumedY).coerceAtLeast(0f)
                                    portraitExpandDragPx = next
                                    isDraggingPortraitExpand = next > 0f
                                    return Offset(0f, -consumedY)
                                }
                                return Offset.Zero
                            }

                            override fun onPostScroll(
                                consumed: Offset,
                                available: Offset,
                                source: NestedScrollSource
                            ): Offset {
                                val atTop = detailsListState.firstVisibleItemIndex == 0 &&
                                    detailsListState.firstVisibleItemScrollOffset == 0
                                if (!state.autoFullscreenEnabled &&
                                    !isControlsLocked &&
                                    source == NestedScrollSource.UserInput &&
                                    atTop &&
                                    available.y > 0f
                                ) {
                                    isDraggingPortraitExpand = true
                                    portraitExpandDragPx = (portraitExpandDragPx + available.y)
                                        .coerceIn(0f, centerOffsetPx)
                                    return Offset(0f, available.y)
                                }
                                return Offset.Zero
                            }

                            override suspend fun onPreFling(available: Velocity): Velocity {
                                val flickingUp = available.y < -300f
                                val shouldEnterPortrait = !state.autoFullscreenEnabled &&
                                    !isControlsLocked &&
                                    !flickingUp &&
                                    (portraitExpandDragPx >= expandThresholdPx ||
                                        (portraitExpandDragPx > expandThresholdPx * 0.45f && available.y > 900f))
                                isDraggingPortraitExpand = false
                                portraitExpandDragPx = 0f
                                if (shouldEnterPortrait) {
                                    controlsInteractionToken++
                                    if (isHoldSpeedActive) {
                                        isHoldSpeedActive = false
                                        exoPlayer?.setPlaybackSpeed(speedBeforeHold)
                                    }
                                    viewModel.enterPortraitFullscreen()
                                    return available
                                }
                                return Velocity.Zero
                            }

                            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                                isDraggingPortraitExpand = false
                                portraitExpandDragPx = 0f
                                return Velocity.Zero
                            }
                        }
                    }
                    val inlineVideoProps = videoProps.copy(
                        visualOffsetYPx = videoDragTranslateYPx,
                        onVerticalNavDragProgress = { dy ->
                            if (!state.autoFullscreenEnabled && !isControlsLocked) {
                                isDraggingPortraitExpand = dy > 0f
                                portraitExpandDragPx = dy.coerceIn(0f, centerOffsetPx)
                            }
                        },
                        onVerticalNavDragCancel = {
                            isDraggingPortraitExpand = false
                            portraitExpandDragPx = 0f
                        },
                        onVerticalSwipeUp = {
                            isDraggingPortraitExpand = false
                            portraitExpandDragPx = 0f
                            videoProps.onVerticalSwipeUp()
                        },
                        onVerticalSwipeDown = {
                            isDraggingPortraitExpand = false
                            portraitExpandDragPx = 0f
                            controlsInteractionToken++
                            if (isHoldSpeedActive) {
                                isHoldSpeedActive = false
                                exoPlayer?.setPlaybackSpeed(speedBeforeHold)
                            }
                            if (showFullscreenSuggestions) {
                                showFullscreenSuggestions = false
                            } else {
                                when (
                                    PlayerGestureMath.resolveVerticalSwipeDown(
                                        isFullscreen = false,
                                        isFullscreenPortrait = false,
                                        isWideLandscape = false,
                                        autoFullscreenEnabled = state.autoFullscreenEnabled
                                    )
                                ) {
                                    PlayerVerticalSwipeAction.ENTER_PORTRAIT_FULLSCREEN -> viewModel.enterPortraitFullscreen()
                                    else -> Unit
                                }
                            }
                        }
                    )

                    Box(modifier = Modifier.fillMaxSize()) {
                        val expandBackdropAlpha = (dragFraction * 6f).coerceIn(0f, 1f)
                        if (expandBackdropAlpha > 0f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = expandBackdropAlpha))
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(bottom = innerPadding.calculateBottomPadding())
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Spacer(modifier = Modifier.statusBarsPadding().height(inlineVideoHeightDp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f)
                                        .graphicsLayer {
                                            translationY = videoDragTranslateYPx * 1.35f
                                            alpha = 1f - dragFraction * 0.72f
                                        }
                                        .nestedScroll(pullToPortraitFullscreenConnection),
                                    contentAlignment = Alignment.TopCenter
                                ) {
                                    LazyColumn(
                                        state = detailsListState,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .widthIn(max = 720.dp),
                                        contentPadding = PaddingValues(bottom = 36.dp)
                                    ) {
                                        item(key = "video_info") {
                                            VideoInfoBlock(
                                                state = state,
                                                isSubscribed = isSubscribed,
                                                onToggleSubscribe = subscribeClick,
                                                onOpenDescription = { descriptionExpanded = true },
                                                onPullDownFullscreen = null,
                                                onOpenChannel = {
                                                    onOpenChannel(state.details?.channelId.orEmpty(), state.channel, "")
                                                },
                                                canPullDownFullscreen = {
                                                    detailsListState.firstVisibleItemIndex == 0 &&
                                                        detailsListState.firstVisibleItemScrollOffset == 0
                                                }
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
                                            onRetryDetails = { viewModel.retryDetails() },
                                            onRetryStreamError = {
                                                HampVidPlaybackHost.retryPlayback(viewModel)
                                            },
                                            onPlayOnline = {
                                                HampVidPlaybackHost.prepareForFreshPlayback(autoPlay = true)
                                                onPlayOnline()
                                            },
                                            onRetryComments = { viewModel.retryComments() },
                                            onLoadMoreComments = { viewModel.loadMoreComments() },
                                            onRetryRelated = { viewModel.retryRelated() },
                                            onOpenVideo = { rel ->
                                                HampVidPlaybackHost.prepareForFreshPlayback(autoPlay = true)
                                                onOpenVideo(rel)
                                            },
                                            onPrevious = { performPrevious() },
                                            onNext = { performNext() },
                                            onOpenQueue = { showQueueSheet = true },
                                            onOpenChapters = { showChaptersSheet = true },
                                            onOpenVideoOptions = { rel -> optionsVideo = rel },
                                            currentPositionMs = displayedPositionMs,
                                            onSeekToPosition = { targetMs ->
                                                if (isSeekable) {
                                                    controlsInteractionToken++
                                                    HampVidPlaybackHost.performUserSeek(targetMs, fastKeyFrame = false)
                                                }
                                            },
                                            onOpenCommentsSheet = { showCommentsSheet = true }
                                        )
                                    }
                                }
                            }
                            PlayerDockedDescriptionSheet(
                                visible = descriptionExpanded,
                                state = state,
                                onDismiss = { descriptionExpanded = false },
                                onOpenChannel = {
                                    descriptionExpanded = false
                                    onOpenChannel(state.details?.channelId.orEmpty(), state.channel, "")
                                },
                                onSeekToPosition = { targetMs ->
                                    if (isSeekable) {
                                        controlsInteractionToken++
                                        HampVidPlaybackHost.performUserSeek(targetMs, fastKeyFrame = false)
                                    }
                                },
                                onOpenChapters = { showChaptersSheet = true },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .statusBarsPadding()
                                    .padding(top = inlineVideoHeightDp)
                            )
                            // Video box stays untranslated while visualOffsetYPx slides only the video/controls layer,
                            // so PlayerGestureSurface's local pointer deltas never fight the animation.
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .fillMaxWidth()
                                    .background(Color.Black)
                                    .statusBarsPadding(),
                                contentAlignment = Alignment.Center
                            ) {
                                val videoModifier = if (isPortraitVideo) {
                                    Modifier
                                        .fillMaxWidth()
                                        .widthIn(max = 920.dp)
                                        .height(inlineVideoHeightDp)
                                } else {
                                    Modifier
                                        .widthIn(max = 920.dp)
                                        .height(inlineVideoHeightDp)
                                        .aspectRatio(16f / 9f, matchHeightConstraintsFirst = true)
                                }
                                movableVideoSurface(
                                    videoModifier,
                                    inlineVideoProps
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
        downloadsForVideo = downloadsForVideo,
        allowMobileData = allowMobileDataDownloads,
        speedLimitKbps = downloadSpeedLimitKbps,
        showPlaylistSheet = showPlaylistSheet,
        onDismissPlaylistSheet = { showPlaylistSheet = false },
        isSaved = isSaved,
        onToggleSave = { viewModel.toggleSave() },
        showQueueSheet = showQueueSheet,
        onDismissQueueSheet = { showQueueSheet = false },
        showChaptersSheet = showChaptersSheet,
        onDismissChaptersSheet = { showChaptersSheet = false },
        currentPositionMs = displayedPositionMs,
        onSeekToPosition = { targetMs ->
            if (isSeekable) {
                controlsInteractionToken++
                HampVidPlaybackHost.performUserSeek(targetMs, fastKeyFrame = false)
            }
        },
        onSelectQueueIndex = { index ->
            HampVidPlaybackHost.prepareForFreshPlayback(autoPlay = true)
            viewModel.playQueueIndex(index)
        },
        onRemoveQueueIndex = { index -> viewModel.removeFromQueue(index) },
        onMoveQueueItem = { fromIdx, toIdx -> viewModel.moveQueueItem(fromIdx, toIdx) },
        onClearUpcomingQueue = { viewModel.clearUpcomingQueue() },
        onSaveQueueAsPlaylist = { name -> viewModel.saveQueueAsPlaylist(name) },
        onToggleAutoplayNext = { viewModel.toggleAutoplayNext() },
        onToggleLoopQueue = { viewModel.toggleLoopQueue() },
        onOpenPlaylists = onOpenPlaylists,
        viewModel = viewModel
    )

    optionsVideo?.let { target ->
        com.hamp.vid.ui.components.VideoOptionsSheet(
            video = target,
            isSaved = target.id in savedVideoIds,
            onDismiss = { optionsVideo = null },
            onAddToQueue = { viewModel.playLastInQueue(it) },
            onPlayNext = { viewModel.playNextInQueue(it) },
            onDownload = onDownloadVideo,
            onToggleSave = { viewModel.toggleSaveVideo(it) },
            onSaveToPlaylist = { playlistTargetVideo = it }
        )
    }

    playlistTargetVideo?.let { target ->
        com.hamp.vid.ui.components.SaveVideoToPlaylistSheet(
            video = target,
            isSaved = target.id in savedVideoIds,
            playlists = playlists,
            onDismiss = { playlistTargetVideo = null },
            onToggleSave = { viewModel.toggleSaveVideo(target) },
            onTogglePlaylist = { playlistId, playlistName, currentlyAdded ->
                viewModel.toggleVideoInPlaylist(target, playlistId, playlistName, currentlyAdded)
            },
            onOpenPlaylists = onOpenPlaylists
        )
    }

    if (showCommentsSheet) {
        CommentsBottomSheet(
            state = state,
            onDismiss = { showCommentsSheet = false },
            onSelectSort = { viewModel.selectCommentSort(it) },
            onToggleReplies = { viewModel.toggleCommentReplies(it) },
            onLoadMoreReplies = { viewModel.loadMoreCommentReplies(it) },
            onRetryComments = { viewModel.retryComments() },
            onLoadMoreComments = { viewModel.loadMoreComments() }
        )
    }

    if (showPlayerSettingsSheet) {
        PlayerSettingsSheet(
            state = state,
            showNativeVideo = exoPlayer != null && activeSource != null && state.playbackError == null,
            onDismiss = { showPlayerSettingsSheet = false },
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
                        HampVidPlaybackHost.requestRestoreAt(pos)
                    }
                }
                viewModel.selectQualityOption(option)
                triggerToast(Icons.Filled.Videocam, option.label)
            },
            onSelectSpeed = { selectedSpeed ->
                controlsInteractionToken++
                viewModel.setPlaybackSpeed(selectedSpeed)
                exoPlayer?.setPlaybackSpeed(selectedSpeed)
                triggerToast(Icons.Filled.FastForward, "${selectedSpeed}× Speed")
            },
            onSelectCaptionTrack = { trackId ->
                controlsInteractionToken++
                viewModel.selectCaptionTrack(trackId)
            },
            onRetryCaptions = { viewModel.retryCaptions() },
            onRefreshCaptionTracks = { viewModel.refreshCaptionTracks() },
            onSelectAudioTrack = { trackId ->
                controlsInteractionToken++
                val pos = if (exoPlayer?.playbackState == Player.STATE_ENDED) {
                    0L
                } else {
                    exoPlayer?.currentPosition ?: -1L
                }
                if (pos >= 0L) {
                    HampVidPlaybackHost.requestRestoreAt(pos)
                }
                viewModel.selectAudioTrack(trackId)
            },
            onSetSleepTimer = { mins ->
                controlsInteractionToken++
                viewModel.setSleepTimerMinutes(mins)
                if (mins == null) {
                    triggerToast(Icons.Outlined.Bedtime, "Sleep timer off")
                } else {
                    triggerToast(Icons.Outlined.Bedtime, "Sleep timer: ${mins} min")
                }
            },
            onSelectFullscreenOrientation = { orientation ->
                controlsInteractionToken++
                viewModel.setFullscreenOrientationOverride(orientation)
                val label = when (orientation) {
                    com.hamp.vid.data.DefaultScreenOrientation.PORTRAIT -> "Portrait fullscreen"
                    com.hamp.vid.data.DefaultScreenOrientation.LANDSCAPE -> "Landscape fullscreen"
                    com.hamp.vid.data.DefaultScreenOrientation.AUTO -> "Auto fullscreen orientation"
                    null -> "Using default orientation"
                }
                triggerToast(Icons.Outlined.ScreenRotation, label)
            },
            onToggleLock = {
                isControlsLocked = true
                showControls = false
                if (isHoldSpeedActive) {
                    isHoldSpeedActive = false
                    exoPlayer?.setPlaybackSpeed(speedBeforeHold)
                }
                triggerToast(Icons.Outlined.Lock, "Screen locked")
            }
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
