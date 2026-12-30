package com.hamp.vid.ui.player

import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.FullscreenExit
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.hamp.vid.R
import com.hamp.vid.domain.LiveState
import com.hamp.vid.domain.MediaSelection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

@Composable
internal fun BoxScope.PlayerControlsLayer(
    props: VideoContainerProps,
    showNativeVideo: Boolean,
    isCompactWidth: Boolean,
    isCompactHeight: Boolean,
    isSeekable: Boolean
) {
    val context = LocalContext.current
    val state = props.state
    val activeSource = props.activeSource
    val controlsCutoutPadding = when {
        state.isFullscreen -> Modifier.displayCutoutPadding()
        props.isWideLandscape -> Modifier.windowInsetsPadding(
            WindowInsets.safeDrawing.only(WindowInsetsSides.Start)
        )
        else -> Modifier
    }
    val density = LocalDensity.current
    var bottomBarHeightPx by remember { mutableIntStateOf(0) }
    var showRemainingTime by rememberSaveable { mutableStateOf(false) }
    val measuredBottomBarDp = with(density) { bottomBarHeightPx.toDp() }
    val isLive = state.details?.liveState == LiveState.LIVE || state.details?.livestream == true
    val autoAdvanceSeconds = props.autoAdvanceSecondsLeft
    val upcomingItem = state.nextQueueItem
    val showingAutoAdvance = autoAdvanceSeconds != null && upcomingItem != null
    val isScrubActive = (props.isScrubbing || props.isHorizontalGestureScrubbing) && props.durationMs > 0L && !isLive

    // Per-video bounded sprite-sheet bitmap cache to eliminate blank flashes across sheet boundaries
    val sheetBitmapCache = remember(state.videoId) { mutableStateMapOf<String, ImageBitmap>() }
    val storyboardSpec = state.details?.storyboardSpec
    val activeScrubTargetMs = if (isScrubActive) {
        props.displayedPositionMs.coerceIn(0L, props.durationMs)
    } else {
        0L
    }

    LaunchedEffect(state.videoId, state.offlineOnly, storyboardSpec) {
        if (state.offlineOnly || storyboardSpec == null) return@LaunchedEffect
        val preloadUrls = storyboardSpec.initialPreloadUrls(maxSheets = 3)
        val loader = context.imageLoader
        preloadUrls.forEach { url ->
            if (!sheetBitmapCache.containsKey(url)) {
                val loaded = withContext(Dispatchers.IO) {
                    runCatching {
                        val req = ImageRequest.Builder(context)
                            .data(url)
                            .allowHardware(false)
                            .build()
                        val res = loader.execute(req) as? SuccessResult
                        (res?.drawable as? BitmapDrawable)?.bitmap?.asImageBitmap()
                    }.getOrNull()
                }
                if (loaded != null) {
                    if (sheetBitmapCache.size >= 16) {
                        sheetBitmapCache.keys.firstOrNull()?.let { oldest -> sheetBitmapCache.remove(oldest) }
                    }
                    sheetBitmapCache[url] = loaded
                }
            }
        }
    }

    val currentSheetUrl = if (isScrubActive) {
        storyboardSpec?.resolveFrameForPosition(activeScrubTargetMs)?.url
    } else {
        null
    }

    LaunchedEffect(isScrubActive, currentSheetUrl, storyboardSpec) {
        if (!isScrubActive || state.offlineOnly || storyboardSpec == null) return@LaunchedEffect
        val adjacentUrls = storyboardSpec.resolveAdjacentSheetUrls(activeScrubTargetMs)
        val loader = context.imageLoader
        adjacentUrls.forEach { url ->
            if (!sheetBitmapCache.containsKey(url)) {
                val loaded = withContext(Dispatchers.IO) {
                    runCatching {
                        val req = ImageRequest.Builder(context)
                            .data(url)
                            .allowHardware(false)
                            .build()
                        val res = loader.execute(req) as? SuccessResult
                        (res?.drawable as? BitmapDrawable)?.bitmap?.asImageBitmap()
                    }.getOrNull()
                }
                if (loaded != null) {
                    if (sheetBitmapCache.size >= 16) {
                        sheetBitmapCache.keys.firstOrNull()?.let { oldest -> sheetBitmapCache.remove(oldest) }
                    }
                    sheetBitmapCache[url] = loaded
                }
            }
        }
    }

    // WebVTT Caption Overlay cleanly clears the measured bottom seek bar & time row
    if (props.captionText.isNotBlank() && showNativeVideo && !isScrubActive) {
        val visibleOffset = (measuredBottomBarDp + 4.dp).coerceAtLeast(
            if (isCompactHeight) 82.dp else 98.dp
        )
        val captionBottom by animateDpAsState(
            targetValue = if (props.showControls) visibleOffset else 14.dp,
            animationSpec = tween(durationMillis = 150),
            label = "caption_bottom_padding"
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .widthIn(max = 560.dp)
                .padding(start = 16.dp, end = 16.dp, bottom = captionBottom)
                .clip(RoundedCornerShape(4.dp))
                .background(Color.Black.copy(alpha = 0.8f))
                .padding(horizontal = 8.dp, vertical = 3.dp)
        ) {
            Text(
                text = props.captionText,
                color = Color.White,
                style = if (isCompactHeight) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center
            )
        }
    }

    // Subtle passive buffering indicator even when controls are hidden
    if (showNativeVideo && props.isBuffering && !props.showControls && !isScrubActive) {
        CircularProgressIndicator(
            modifier = Modifier
                .align(Alignment.Center)
                .size(34.dp),
            strokeWidth = 3.dp,
            color = Color.White.copy(alpha = 0.9f)
        )
    }

    // When locked, hide all chrome and only show a tap-to-reveal Unlock pill
    if (props.isControlsLocked) {
        AnimatedVisibility(
            visible = props.showControls,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(180)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .then(controlsCutoutPadding)
                .padding(bottom = if (isCompactHeight) 18.dp else 28.dp)
        ) {
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.Black.copy(alpha = 0.86f))
                    .border(1.dp, Color.White.copy(alpha = 0.3f), RoundedCornerShape(24.dp))
                    .clickable(role = Role.Button, onClick = props.onToggleLock)
                    .padding(horizontal = 18.dp, vertical = 10.dp)
                    .testTag("player_unlock_button"),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.LockOpen,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Tap to unlock",
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
        }
        return
    }

    // Non-overlapping Vertical Chrome Stack: Top Bar + Flexible Middle Zone + Bottom Bar
    Column(modifier = Modifier.fillMaxSize()) {
        // Top Player Bar (auto-hides during active scrubbing so preview card has full headroom)
        AnimatedVisibility(
            visible = props.showControls && !isScrubActive && !props.isHorizontalGestureScrubbing,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(120))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(controlsCutoutPadding)
                    .padding(
                        horizontal = 6.dp,
                        vertical = if (isCompactHeight) 0.dp else 4.dp
                    ),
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
                        modifier = Modifier.size(if (isCompactHeight) 24.dp else 28.dp)
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 4.dp)
                ) {
                    Text(
                        text = state.title,
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (state.channel.isNotBlank() && !isCompactHeight) {
                        Text(
                            text = state.channel,
                            color = Color.White.copy(alpha = 0.72f),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                val showQueuePill = state.queue.size > 1 || state.playlistName != null
                if (showQueuePill) {
                    PlayerControlPill(
                        onClick = props.onOpenQueue,
                        testTag = "player_queue_button"
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.PlaylistPlay,
                                contentDescription = "Open playback queue",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "${state.queueIndex + 1}/${state.queue.size}",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                }

                if (props.pipSupported && showNativeVideo && !state.isFullscreen) {
                    PlayerControlPill(
                        onClick = props.onEnterPip,
                        testTag = "player_pip_button",
                        enabled = props.canEnterPipManually
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.PictureInPictureAlt,
                            contentDescription = stringResource(R.string.cd_pip_enter),
                            tint = if (props.canEnterPipManually) {
                                Color.White
                            } else {
                                Color.White.copy(alpha = 0.4f)
                            },
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                if (showNativeVideo && (!state.offlineOnly || state.queue.size > 1) && (!isCompactWidth || !showQueuePill)) {
                    val autoplayOn = state.autoplayNextEnabled
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(14.dp))
                            .semantics {
                                contentDescription = "Autoplay next"
                                stateDescription = if (autoplayOn) "On" else "Off"
                            }
                            .toggleable(
                                value = autoplayOn,
                                role = Role.Switch,
                                onValueChange = { props.onToggleAutoplayNext() }
                            )
                            .padding(horizontal = 2.dp, vertical = 4.dp)
                            .testTag("player_autoplay_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .width(34.dp)
                                .height(18.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(
                                    if (autoplayOn) Color.White.copy(alpha = 0.34f)
                                    else Color.White.copy(alpha = 0.14f)
                                )
                                .border(
                                    0.75.dp,
                                    Color.White.copy(alpha = if (autoplayOn) 0.55f else 0.25f),
                                    RoundedCornerShape(9.dp)
                                )
                                .padding(2.dp),
                            contentAlignment = if (autoplayOn) Alignment.CenterEnd else Alignment.CenterStart
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(14.dp)
                                    .clip(CircleShape)
                                    .background(if (autoplayOn) Color.White else Color.White.copy(alpha = 0.72f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (autoplayOn) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                                    contentDescription = null,
                                    tint = Color.Black.copy(alpha = 0.85f),
                                    modifier = Modifier.size(10.dp)
                                )
                            }
                        }
                    }
                }

                if (!state.offlineOnly && showNativeVideo && state.audioTracks.size > 1) {
                    val activeTrack = state.audioTracks.firstOrNull { it.id == state.selectedAudioTrackId }
                        ?: state.audioTracks.first()
                    val baseCode = activeTrack.languageCode?.substringBefore('-')?.uppercase() ?: "AUD"
                    val sharesLanguage = state.audioTracks.count {
                        it.languageCode?.substringBefore('-')?.uppercase() == baseCode
                    } > 1
                    val pillText = if (sharesLanguage) {
                        when (activeTrack.kind) {
                            com.hamp.vid.domain.AudioTrackKind.DESCRIPTIVE -> "$baseCode·AD"
                            com.hamp.vid.domain.AudioTrackKind.DUBBED -> "$baseCode·D"
                            else -> baseCode
                        }
                    } else {
                        baseCode
                    }
                    Box(
                        modifier = Modifier.semantics {
                            contentDescription = "Audio track: ${activeTrack.label}"
                        }
                    ) {
                        PlayerControlPill(
                            onClick = props.onOpenAudioTracks,
                            testTag = "player_audio_track_button"
                        ) {
                            Text(
                                text = pillText,
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                if (showNativeVideo && (!state.offlineOnly || state.captionTracks.isNotEmpty())) {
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
                                text = state.qualityBadgeLabel.ifBlank { activeSource.qualityLabel },
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        // Flexible Middle Zone: mathematically guarantees zero overlap between Top Bar and Bottom SeekBar/Controls
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            if (isScrubActive && (props.isHorizontalGestureScrubbing || !props.showControls)) {
                val targetPos = activeScrubTargetMs
                val frame = storyboardSpec?.resolveFrameForPosition(targetPos)
                val chapter = MediaSelection.chapterAt(state.details?.chapters.orEmpty(), targetPos)
                val scrubHud = HorizontalScrubHud(
                    originPositionMs = props.scrubOriginPositionMs,
                    targetPositionMs = targetPos,
                    deltaMs = targetPos - props.scrubOriginPositionMs,
                    chapterTitle = chapter?.title,
                    storyboardFrame = frame,
                    fineScrubScale = props.fineScrubScale,
                    isCancelSeek = props.isScrubCancelActive
                )
                StoryboardScrubPreviewCard(
                    hud = scrubHud,
                    durationMs = props.durationMs,
                    isCompactHeight = isCompactHeight,
                    showDeltaBadge = true,
                    sheetBitmapCache = sheetBitmapCache
                )
            } else {
                androidx.compose.animation.AnimatedVisibility(
                    visible = (props.showControls || showingAutoAdvance) && !isScrubActive,
                    enter = fadeIn(tween(150)),
                    exit = fadeOut(tween(140))
                ) {
                    if (showingAutoAdvance) {
                        UpNextCountdownOverlayCard(
                            nextItem = upcomingItem,
                            secondsLeft = autoAdvanceSeconds,
                            isCompactHeight = isCompactHeight,
                            onPlayNow = props.onPlayNextNow,
                            onCancel = props.onCancelAutoAdvance
                        )
                    } else if (!showNativeVideo) {
                        val hasAdjacent = state.hasAnyAdjacentTrack
                        val skipIconSize = if (isCompactHeight) 24.dp else 30.dp
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(if (isCompactHeight) 14.dp else 24.dp)
                        ) {
                            if (hasAdjacent) {
                                IconButton(
                                    onClick = props.onPrevious,
                                    enabled = state.hasPrevious,
                                    modifier = Modifier.testTag("player_previous_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.SkipPrevious,
                                        contentDescription = "Previous video",
                                        tint = if (state.hasPrevious) Color.White else Color.White.copy(alpha = 0.35f),
                                        modifier = Modifier.size(skipIconSize)
                                    )
                                }
                            }

                            if (state.detailsLoading) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    CircularProgressIndicator(
                                        color = Color.White,
                                        modifier = Modifier.size(if (isCompactHeight) 28.dp else 36.dp)
                                    )
                                    Text(
                                        text = "Loading video…",
                                        color = Color.White,
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                }
                            } else if (!state.offlineOnly && state.detailsError == null && state.playbackError == null) {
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

                            if (hasAdjacent) {
                                val hasNext = state.nextQueueItem != null
                                IconButton(
                                    onClick = props.onNext,
                                    enabled = hasNext,
                                    modifier = Modifier.testTag("player_next_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.SkipNext,
                                        contentDescription = "Next video",
                                        tint = if (hasNext) Color.White else Color.White.copy(alpha = 0.35f),
                                        modifier = Modifier.size(skipIconSize)
                                    )
                                }
                            }
                        }
                    } else {
                        val hasAdjacent = state.hasAnyAdjacentTrack
                        val centerButtonSize = if (isCompactHeight) 48.dp else 56.dp
                        val centerIconSize = if (isCompactHeight) 26.dp else 32.dp
                        val seekIconSize = if (isCompactHeight) 24.dp else 30.dp
                        val skipIconSize = if (isCompactHeight) 24.dp else 30.dp
                        val centerSpacing = if (isCompactHeight) 16.dp else 26.dp

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(centerSpacing)
                        ) {
                            if (hasAdjacent) {
                                val canRestartOrPrev = state.hasPrevious || (isSeekable && props.displayedPositionMs > 5_000L)
                                IconButton(
                                    onClick = props.onPrevious,
                                    enabled = canRestartOrPrev,
                                    modifier = Modifier.testTag("player_previous_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.SkipPrevious,
                                        contentDescription = if (isSeekable && props.displayedPositionMs > 5_000L) {
                                            "Restart video"
                                        } else {
                                            "Previous video"
                                        },
                                        tint = if (canRestartOrPrev) Color.White else Color.White.copy(alpha = 0.35f),
                                        modifier = Modifier.size(skipIconSize)
                                    )
                                }
                            } else {
                                IconButton(
                                    onClick = { props.onSeekBy(-(state.seekIntervalSeconds * 1000L)) },
                                    enabled = isSeekable,
                                    modifier = Modifier.testTag("player_rewind_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.FastRewind,
                                        contentDescription = "Rewind ${state.seekIntervalSeconds} seconds",
                                        tint = if (isSeekable) Color.White else Color.White.copy(alpha = 0.35f),
                                        modifier = Modifier.size(seekIconSize)
                                    )
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .size(centerButtonSize)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.16f))
                                    .border(1.5.dp, Color.White.copy(alpha = 0.35f), CircleShape)
                                    .clickable(role = Role.Button, onClick = props.onPlayPause)
                                    .testTag("player_play_pause_button"),
                                contentAlignment = Alignment.Center
                            ) {
                                if (props.isBuffering) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(if (isCompactHeight) 22.dp else 28.dp),
                                        strokeWidth = 2.5.dp,
                                        color = Color.White
                                    )
                                } else {
                                    Icon(
                                        imageVector = when {
                                            props.isPlaying -> Icons.Filled.Pause
                                            props.isEnded -> Icons.Filled.Replay
                                            else -> Icons.Filled.PlayArrow
                                        },
                                        contentDescription = when {
                                            props.isPlaying -> "Pause"
                                            props.isEnded -> "Replay"
                                            else -> "Play"
                                        },
                                        tint = Color.White,
                                        modifier = Modifier.size(centerIconSize)
                                    )
                                }
                            }

                            if (hasAdjacent) {
                                val hasNext = state.nextQueueItem != null
                                IconButton(
                                    onClick = props.onNext,
                                    enabled = hasNext,
                                    modifier = Modifier.testTag("player_next_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.SkipNext,
                                        contentDescription = "Next video",
                                        tint = if (hasNext) Color.White else Color.White.copy(alpha = 0.35f),
                                        modifier = Modifier.size(skipIconSize)
                                    )
                                }
                            } else {
                                IconButton(
                                    onClick = { props.onSeekBy(state.seekIntervalSeconds * 1000L) },
                                    enabled = isSeekable,
                                    modifier = Modifier.testTag("player_forward_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.FastForward,
                                        contentDescription = "Forward ${state.seekIntervalSeconds} seconds",
                                        tint = if (isSeekable) Color.White else Color.White.copy(alpha = 0.35f),
                                        modifier = Modifier.size(seekIconSize)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Bottom Seek Bar (with buffered progress + chapter ticks + fine scrub) & Controls Row
        AnimatedVisibility(
            visible = (props.showControls || props.isScrubbing) && !showingAutoAdvance && !props.isHorizontalGestureScrubbing,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(180))
        ) {
            val chapters = state.details?.chapters.orEmpty()
            val currentChapter = if (showNativeVideo && chapters.isNotEmpty() && !isLive) {
                MediaSelection.chapterAt(chapters, props.displayedPositionMs)
            } else {
                null
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { bottomBarHeightPx = it.height }
                    .then(controlsCutoutPadding)
                    .padding(horizontal = if (isCompactWidth) 6.dp else 10.dp)
            ) {
                if (showNativeVideo && (!isLive || props.durationMs > 0L)) {
                    PlayerSeekBar(
                        positionMs = props.displayedPositionMs,
                        bufferedPositionMs = props.bufferedPositionMs,
                        cachedRanges = props.cachedRanges,
                        isBuffering = props.isBuffering,
                        durationMs = props.durationMs,
                        chapters = chapters,
                        sponsorSegments = if (state.sponsorBlockEnabled && !isLive) state.sponsorSegments else emptyList(),
                        sponsorCategories = state.sponsorBlockCategories,
                        isScrubbing = props.isScrubbing,
                        isCompactHeight = isCompactHeight,
                        enabled = props.durationMs > 0L,
                        onScrubChange = props.onScrubChange,
                        onScrubFinish = props.onScrubFinish,
                        onScrubCancel = props.onScrubCancel,
                        originPositionMs = if (props.isScrubbing) props.scrubOriginPositionMs else props.displayedPositionMs,
                        onScrubCancelStateChanged = props.onScrubCancelStateChanged
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isLive) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 6.dp),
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
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                            Text(
                                text = if (props.durationMs > 0L) formatPlayerTime(props.durationMs) else "Streaming",
                                color = Color.White.copy(alpha = 0.85f),
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else if (showNativeVideo) {
                        val hasDuration = props.durationMs > 0L
                        val primaryTime = if (showRemainingTime && hasDuration) {
                            val remaining = (props.durationMs - props.displayedPositionMs).coerceAtLeast(0L)
                            "-${formatPlayerTime(remaining)}"
                        } else {
                            formatPlayerTime(props.displayedPositionMs)
                        }
                        val totalTime = if (hasDuration) formatPlayerTime(props.durationMs) else state.details?.duration ?: "--:--"
                        val timeLabel = "$primaryTime / $totalTime"
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable(
                                        enabled = hasDuration,
                                        role = Role.Button,
                                        onClickLabel = if (showRemainingTime) "Show elapsed time" else "Show remaining time"
                                    ) {
                                        props.onUserControlInteraction()
                                        showRemainingTime = !showRemainingTime
                                    }
                                    .padding(horizontal = 4.dp, vertical = 4.dp)
                                    .testTag("player_timestamp_toggle"),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Text(
                                    text = timeLabel,
                                    color = Color.White.copy(alpha = 0.90f),
                                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                            if (currentChapter != null && !(isCompactWidth && timeLabel.length >= 15)) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .minimumInteractiveComponentSize()
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable(
                                            role = Role.Button,
                                            onClickLabel = "Open chapters"
                                        ) {
                                            props.onOpenChapters()
                                        }
                                        .padding(horizontal = 4.dp, vertical = 4.dp)
                                        .testTag("player_chapter_label_button"),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    Text(
                                        text = "· ${currentChapter.title}",
                                        color = Color.White.copy(alpha = 0.78f),
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (showNativeVideo) {
                            PlayerControlPill(
                                onClick = props.onOpenSpeed,
                                testTag = "player_speed_button"
                            ) {
                                val speedLabel = if (state.playbackSpeed % 1f == 0f) {
                                    "${state.playbackSpeed.toInt()}×"
                                } else {
                                    "${state.playbackSpeed}×"
                                }
                                Text(
                                    text = speedLabel,
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }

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

                            PlayerControlPill(
                                onClick = props.onToggleLock,
                                testTag = "player_lock_button"
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Lock,
                                    contentDescription = "Lock screen",
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                            }

                        }

                        if (!state.autoFullscreenEnabled) {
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
    }

    // Track-aligned Storyboard Preview Card during SeekBar Drag (unobstructed headroom since Top/Center hide)
    if (isScrubActive && props.showControls && !props.isHorizontalGestureScrubbing) {
        val targetPos = activeScrubTargetMs
        val frame = storyboardSpec?.resolveFrameForPosition(targetPos)
        val chapter = MediaSelection.chapterAt(state.details?.chapters.orEmpty(), targetPos)
        val scrubHud = HorizontalScrubHud(
            originPositionMs = props.scrubOriginPositionMs,
            targetPositionMs = targetPos,
            deltaMs = targetPos - props.scrubOriginPositionMs,
            chapterTitle = chapter?.title,
            storyboardFrame = frame,
            fineScrubScale = props.fineScrubScale,
            isCancelSeek = props.isScrubCancelActive
        )
        val barOuterPadDp = if (isCompactWidth) 6.dp else 10.dp
        val previewBottomDp = if (isCompactHeight) {
            (measuredBottomBarDp - 8.dp).coerceAtLeast(70.dp)
        } else {
            measuredBottomBarDp.coerceAtLeast(94.dp) + 2.dp
        }
        BoxWithConstraints(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .then(controlsCutoutPadding)
                .padding(bottom = previewBottomDp)
        ) {
            val cardWidth = if (scrubHud.storyboardFrame != null) {
                if (isCompactHeight) 96.dp else 156.dp
            } else {
                if (isCompactHeight) 116.dp else 148.dp
            }
            val trackStartDp = barOuterPadDp + 14.dp
            val trackWidthDp = (maxWidth - trackStartDp * 2f).coerceAtLeast(1.dp)
            val fraction = (targetPos.toFloat() / props.durationMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
            val edgeMarginDp = if (isCompactWidth) 6.dp else 10.dp
            val maxOffsetDp = (maxWidth - cardWidth - edgeMarginDp).coerceAtLeast(edgeMarginDp)
            val thumbCenterDp = trackStartDp + (trackWidthDp * fraction)
            val targetX = (thumbCenterDp - (cardWidth / 2f)).coerceIn(edgeMarginDp, maxOffsetDp)
            Box(modifier = Modifier.offset(x = targetX)) {
                StoryboardScrubPreviewCard(
                    hud = scrubHud,
                    durationMs = props.durationMs,
                    isCompactHeight = isCompactHeight,
                    showDeltaBadge = abs(scrubHud.deltaMs) >= 1_000L,
                    sheetBitmapCache = sheetBitmapCache
                )
            }
        }
    }

    // Watch-history Auto-Resume notice pill ("Resumed from MM:SS · Start over") positioned safely without collision
    val activeSponsor = state.activeSponsorSegment
    val skipUndo = state.sponsorSkipUndo
    val showingSponsorSkip = activeSponsor != null && skipUndo == null && showNativeVideo && !showingAutoAdvance && !isScrubActive && !isLive
    val showingSponsorUndo = skipUndo != null && showNativeVideo && !showingAutoAdvance && !isScrubActive
    val showingSponsorOverlay = showingSponsorSkip || showingSponsorUndo
    val sponsorBottomPad = when {
        props.showControls && props.captionText.isNotBlank() -> measuredBottomBarDp.coerceAtLeast(72.dp) + 54.dp
        props.showControls -> measuredBottomBarDp.coerceAtLeast(72.dp) + 10.dp
        props.captionText.isNotBlank() -> 56.dp
        else -> 16.dp
    }

    val resumedMs = state.historyResumedFromMs
    AnimatedVisibility(
        visible = resumedMs != null && showNativeVideo && !showingAutoAdvance && !isScrubActive &&
            !showingSponsorOverlay &&
            !(isCompactHeight && props.showControls && props.toastHud != null),
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(220)),
        modifier = Modifier
            .align(if (isCompactHeight && props.showControls) Alignment.TopCenter else Alignment.BottomStart)
            .then(controlsCutoutPadding)
            .padding(
                start = 12.dp,
                end = 12.dp,
                top = if (isCompactHeight && props.showControls) 50.dp else 0.dp,
                bottom = when {
                    isCompactHeight && props.showControls -> 0.dp
                    props.showControls -> measuredBottomBarDp.coerceAtLeast(72.dp) + 8.dp
                    else -> 16.dp
                }
            )
    ) {
        resumedMs?.let { ms ->
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(20.dp))
                    .clickable(role = Role.Button, onClick = props.onRestartFromBeginning)
                    .testTag("player_resume_restart_button"),
                contentAlignment = Alignment.CenterStart
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.Black.copy(alpha = 0.84f))
                        .border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(20.dp))
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Replay,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Resumed from ${formatPlayerTime(ms)}",
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1
                    )
                    Text(
                        text = "Start over",
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }
        }
    }

    // Floating SponsorBlock Skip pill (MANUAL mode) anchored cleanly above the bottom bar & captions
    AnimatedVisibility(
        visible = showingSponsorSkip,
        enter = fadeIn(tween(150)),
        exit = fadeOut(tween(180)),
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .then(controlsCutoutPadding)
            .padding(
                end = 12.dp,
                bottom = sponsorBottomPad
            )
    ) {
        activeSponsor?.let { segment ->
            val segColor = Color(segment.category.colorHex)
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(22.dp))
                    .clickable(role = Role.Button, onClick = props.onSkipSponsor)
                    .testTag("player_skip_sponsor_button"),
                contentAlignment = Alignment.CenterEnd
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color.Black.copy(alpha = 0.88f))
                        .border(1.5.dp, segColor.copy(alpha = 0.85f), RoundedCornerShape(22.dp))
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(segColor)
                    )
                    Text(
                        text = "Skip ${segment.category.shortLabel}",
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    Icon(
                        imageVector = Icons.Filled.SkipNext,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }

    // Floating SponsorBlock Undo toast after auto/manual skip (takes priority over Skip pill)
    AnimatedVisibility(
        visible = showingSponsorUndo,
        enter = fadeIn(tween(150)),
        exit = fadeOut(tween(220)),
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .then(controlsCutoutPadding)
            .padding(
                start = 12.dp,
                end = 12.dp,
                bottom = sponsorBottomPad
            )
    ) {
        skipUndo?.let { undo ->
            val segColor = Color(undo.segment.category.colorHex)
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color.Black.copy(alpha = 0.88f))
                    .border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(22.dp))
                    .padding(start = 12.dp, end = 4.dp)
                    .testTag("player_sponsor_undo_toast"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(segColor)
                )
                Text(
                    text = "Skipped ${undo.segment.category.shortLabel}",
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(18.dp))
                        .clickable(role = Role.Button, onClick = props.onUndoSponsorSkip)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag("player_sponsor_undo_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Undo",
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }
        }
    }

    val firstRelated = state.relatedVideos.firstOrNull()
    val showMoreVideosPill = state.isFullscreen &&
        state.showRelatedContent &&
        !state.offlineOnly &&
        firstRelated != null &&
        props.showControls &&
        !props.showFullscreenSuggestions &&
        !props.showGestureTutorial &&
        !isScrubActive &&
        !showingAutoAdvance &&
        !showingSponsorOverlay &&
        !(isCompactWidth && resumedMs != null)
    AnimatedVisibility(
        visible = showMoreVideosPill,
        enter = fadeIn(tween(150)),
        exit = fadeOut(tween(150)),
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .then(controlsCutoutPadding)
            .padding(
                end = 12.dp,
                bottom = measuredBottomBarDp.coerceAtLeast(72.dp) + 8.dp
            )
    ) {
        firstRelated?.let { rel ->
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(20.dp))
                    .clickable(role = Role.Button, onClick = props.onOpenFullscreenSuggestions)
                    .testTag("player_more_videos_pill"),
                contentAlignment = Alignment.CenterEnd
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.Black.copy(alpha = 0.82f))
                        .border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(20.dp))
                        .padding(start = 4.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .width(38.dp)
                            .height(22.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color.White.copy(alpha = 0.14f))
                    ) {
                        if (rel.thumbnail.isNotBlank()) {
                            AsyncImage(
                                model = rel.thumbnail,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                    Text(
                        text = "More videos",
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

