package com.hamp.vid.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.hamp.vid.data.cache.MediaPlaybackCache
import com.hamp.vid.domain.ContentType
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.domain.PlaybackSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call

/**
 * Encapsulates ExoPlayer construction, adaptive track selection, MediaSource assembly,
 * and codec/renderer error classification for [HampVidPlaybackHost].
 */
@OptIn(UnstableApi::class)
internal object PlaybackEngineController {

    data class EngineBundle(
        val exoPlayer: ExoPlayer,
        val trackSelector: DefaultTrackSelector,
        val initialWakeMode: Int
    )

    data class TrackSelectorMemory(
        val hasAppliedOnce: Boolean = false,
        val lastNonce: Int = -1,
        val lastManualHeight: Int? = null,
        val lastAutoCeiling: Int? = null,
        val lastAudioOnly: Boolean = false
    )

    data class TrackSelectorUpdateResult(
        val memory: TrackSelectorMemory,
        val shouldFlushSeekAtMs: Long? = null
    )

    sealed interface MediaSourceBuildResult {
        data class Success(val mediaSource: MediaSource) : MediaSourceBuildResult
        data class Failure(val message: String) : MediaSourceBuildResult
    }

    fun createEngine(
        appCtx: Context,
        state: PlaybackHostState?,
        forceCompat: Boolean,
        shouldAutoPlay: Boolean
    ): EngineBundle {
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

        return EngineBundle(
            exoPlayer = player,
            trackSelector = selector,
            initialWakeMode = initialWakeMode
        )
    }

    fun buildSourceSignature(
        state: PlaybackHostState,
        source: PlaybackSource,
        compat: Boolean
    ): String {
        val manifestHash = source.dashManifestXml?.hashCode() ?: 0
        return "${state.videoId}#${state.playbackSessionNonce}#${state.candidateIndex}#${source.uri}#${source.audioUri.orEmpty()}#$manifestHash#${source.contentType}#$compat"
    }

    fun buildMetadata(state: PlaybackHostState): MediaMetadata {
        val artwork = state.thumbnail.takeIf { it.isNotBlank() }?.let { runCatching { it.toUri() }.getOrNull() }
        return MediaMetadata.Builder()
            .setTitle(state.title)
            .setArtist(state.channel.ifBlank { "YouTube" })
            .apply { artwork?.let(::setArtworkUri) }
            .build()
    }

    suspend fun buildMediaSource(
        appCtx: Context,
        callFactory: Call.Factory,
        state: PlaybackHostState,
        activeSource: PlaybackSource,
        isLiveStream: Boolean
    ): MediaSourceBuildResult {
        val okHttpFactory = OkHttpDataSource.Factory(callFactory)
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

        val metadata = buildMetadata(state)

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
            return if (dashSource != null) {
                MediaSourceBuildResult.Success(dashSource)
            } else {
                MediaSourceBuildResult.Failure("Adaptive DASH manifest could not be parsed.")
            }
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
                val audioHttp = OkHttpDataSource.Factory(callFactory)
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
        return MediaSourceBuildResult.Success(finalSource)
    }

    fun applyTrackSelectorParameters(
        player: ExoPlayer,
        selector: DefaultTrackSelector,
        state: PlaybackHostState,
        memory: TrackSelectorMemory
    ): TrackSelectorUpdateResult {
        val activeSource = state.activeSource
        if (activeSource?.contentType == ContentType.AUDIO) {
            return TrackSelectorUpdateResult(
                memory = memory.copy(
                    hasAppliedOnce = true,
                    lastNonce = state.playbackSessionNonce,
                    lastAudioOnly = true
                )
            )
        }
        val isAdaptive = activeSource?.contentType == ContentType.DASH || activeSource?.contentType == ContentType.HLS
        val hasSeparateAudioTrack = isAdaptive || !activeSource?.audioUri.isNullOrBlank()
        val audioOnly = state.audioOnlyMode

        if (!isAdaptive && !hasSeparateAudioTrack && !audioOnly && !memory.lastAudioOnly) {
            return TrackSelectorUpdateResult(memory = memory)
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
        val sameSession = memory.hasAppliedOnce && memory.lastNonce == state.playbackSessionNonce
        val prevManualHeight = memory.lastManualHeight
        val prevCeiling = memory.lastAutoCeiling
        val prevAudioOnly = memory.lastAudioOnly
        val qualitySelectionChanged = isAdaptive && sameSession && targetHeight != prevManualHeight
        val ceilingLowered = isAdaptive && sameSession &&
            targetHeight == null &&
            ceiling != null &&
            (prevCeiling == null || ceiling < prevCeiling)
        val audioOnlyTurnedOn = hasSeparateAudioTrack && sameSession && audioOnly && !prevAudioOnly
        val nextMemory = TrackSelectorMemory(
            hasAppliedOnce = true,
            lastNonce = state.playbackSessionNonce,
            lastManualHeight = targetHeight,
            lastAutoCeiling = ceiling,
            lastAudioOnly = audioOnly
        )

        var flushSeekPos: Long? = null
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
                if (switchingDownward || (audioOnlyTurnedOn && bufferedAheadMs > 4_000L) || bufferedAheadMs > 12_000L) {
                    flushSeekPos = curPos
                }
            }
        }
        return TrackSelectorUpdateResult(memory = nextMemory, shouldFlushSeekAtMs = flushSeekPos)
    }

    fun isVideoRendererOrCodecError(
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
}
