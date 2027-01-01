package com.hamp.vid.ui.player

import android.app.Activity
import android.graphics.Rect
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAndroidRectF
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.toRect
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.hamp.vid.R
import com.hamp.vid.domain.PlaybackSource

@Immutable
internal data class VideoContainerProps(
    val state: PlayerUiState,
    val activeSource: PlaybackSource?,
    val exoPlayer: ExoPlayer?,
    val useCompatibilityRenderer: Boolean,
    val activity: Activity?,
    val isWideLandscape: Boolean = false,
    val isInPipMode: Boolean = false,
    val visualOffsetYPx: Float = 0f,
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
    val isScrubCancelActive: Boolean = false,
    val scrubOriginPositionMs: Long = 0L,
    val fineScrubScale: Float = 1f,
    val isHorizontalGestureScrubbing: Boolean = false,
    val isControlsLocked: Boolean = false,
    val isHoldSpeedActive: Boolean = false,
    val holdSpeedLabel: String = "2×",
    val brightness: Float,
    val brightnessOverrideApplied: Boolean,
    val captionText: String,
    val verticalGauge: VerticalGaugeHud?,
    val toastHud: ToastHud?,
    val seekBurst: SeekBurstState?,
    val autoAdvanceSecondsLeft: Int? = null,
    val onToggleControls: () -> Unit,
    val onUserControlInteraction: () -> Unit = {},
    val onToggleLock: () -> Unit = {},
    val onBackOrExitFullscreen: () -> Unit,
    val onToggleAspectRatio: () -> Unit,
    val isFullscreenPortrait: Boolean = false,
    val onToggleFullscreenOrientation: () -> Unit = {},
    val onPinchFillScreen: (Boolean) -> Unit = {},
    val onVerticalSwipeUp: () -> Unit = {},
    val onVerticalSwipeDown: () -> Unit = {},
    val onVerticalNavDragProgress: (Float) -> Unit = {},
    val onVerticalNavDragCancel: () -> Unit = {},
    val onDoubleTapPlayPause: () -> Unit = {},
    val onHoldSpeedStart: () -> Unit = {},
    val onHoldSpeedEnd: () -> Unit = {},
    val onVideoBoundsChanged: (Rect) -> Unit = {},
    val onToggleFullscreen: () -> Unit,
    val onOpenCaptions: () -> Unit,
    val onOpenAudioTracks: () -> Unit = {},
    val onOpenSpeed: () -> Unit,
    val onOpenQuality: () -> Unit,
    val onOpenQueue: () -> Unit = {},
    val onOpenChapters: () -> Unit = {},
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
    val onScrubCancelStateChanged: (Boolean) -> Unit = {},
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
    val onAdjustVolume: (Float) -> Unit,
    val showFullscreenSuggestions: Boolean = false,
    val onOpenFullscreenSuggestions: () -> Unit = {},
    val onDismissFullscreenSuggestions: () -> Unit = {},
    val onSelectSuggestionVideo: (com.hamp.vid.domain.LiveVideo) -> Unit = {},
    val onOpenSuggestionOptions: (com.hamp.vid.domain.LiveVideo) -> Unit = {},
    val onOpenSettings: () -> Unit = {}
)

@OptIn(UnstableApi::class)
@Composable
internal fun PlayerVideoContainer(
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
        Box(
            modifier = Modifier
                .fillMaxSize()
                .offset { IntOffset(0, props.visualOffsetYPx.roundToInt()) }
        ) {
        if (exoPlayer != null && state.playbackError == null) {
            key(props.useCompatibilityRenderer, exoPlayer) {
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
                        val activelyBuffering = props.isBuffering &&
                            exoPlayer.playWhenReady &&
                            !props.isEnded
                        view.keepScreenOn = (props.isPlaying || activelyBuffering) &&
                            !props.isInPipMode &&
                            !state.audioOnlyMode &&
                            props.attachVideoSurface
                    },
                    onRelease = { view ->
                        view.keepScreenOn = false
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
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 16.dp)
                ) {
                    Icon(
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
        }

        // Unified edge-safe gesture overlay (kept untranslated so local pointer deltas stay jitter-free)
        PlayerGestureSurface(
            playerWidthPx = playerWidthPx,
            playerHeightPx = playerHeightPx,
            durationMs = props.durationMs,
            showNativeVideo = showNativeVideo,
            isSeekable = props.isSeekable,
            isFullscreen = state.isFullscreen,
            isLocked = props.isControlsLocked,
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
            onAdjustVolume = props.onAdjustVolume,
            onHoldSpeedStart = props.onHoldSpeedStart,
            onHoldSpeedEnd = props.onHoldSpeedEnd,
            onPinchFillScreen = props.onPinchFillScreen,
            onVerticalSwipeUp = props.onVerticalSwipeUp,
            onVerticalSwipeDown = props.onVerticalSwipeDown,
            onVerticalNavDragProgress = props.onVerticalNavDragProgress,
            onVerticalNavDragCancel = props.onVerticalNavDragCancel,
            onDoubleTapPlayPause = props.onDoubleTapPlayPause,
            seekStepMs = state.seekIntervalSeconds * 1000L
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .offset { IntOffset(0, props.visualOffsetYPx.roundToInt()) }
        ) {
            // Directional seek ripple overlay on left/right zones (never overlaps center controls)
            PlayerSeekRippleOverlay(seekBurst = props.seekBurst)

            // Vertical brightness / volume gauges on opposite edges of the swipe thumb
            PlayerVerticalGaugeOverlay(
                gauge = props.verticalGauge,
                isCompactHeight = isCompactHeight,
                isFullscreen = state.isFullscreen
            )

            // Press-and-hold speed indicator pill
            PlayerHoldSpeedOverlay(
                visible = props.isHoldSpeedActive && !props.isControlsLocked,
                speedLabel = props.holdSpeedLabel,
                topPadding = if (props.showControls) (if (isCompactHeight) 46.dp else 56.dp) else 14.dp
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

            FullscreenSuggestionsOverlay(
                visible = state.isFullscreen && props.showFullscreenSuggestions,
                videos = state.relatedVideos,
                onDismiss = props.onDismissFullscreenSuggestions,
                onSelectVideo = props.onSelectSuggestionVideo,
                onOpenOptions = props.onOpenSuggestionOptions
            )
        }
    }
}
