package com.hamp.vid.playback

import com.hamp.vid.domain.PlaybackSource
import kotlinx.coroutines.flow.Flow
import okhttp3.Call

/**
 * Immutable snapshot of the playback inputs needed by [HampVidPlaybackHost] and
 * [PlaybackEngineController], keeping the playback service layer decoupled from `ui/`.
 */
data class PlaybackHostState(
    val videoId: String,
    val title: String,
    val channel: String,
    val thumbnail: String,
    val localUri: String?,
    val offlineOnly: Boolean,
    val playbackSessionNonce: Int,
    val candidateIndex: Int,
    val activeSource: PlaybackSource?,
    val isLiveStream: Boolean,
    val hasPrevious: Boolean,
    val hasNext: Boolean,
    val autoplayNextEnabled: Boolean,
    val audioOnlyMode: Boolean,
    val selectedQualityHeight: Int?,
    val autoMaxHeightCeiling: Int?,
    val maxAudioBitrateBps: Long,
    val initialBitrateEstimateBps: Long,
    val playbackSpeed: Float,
    val sleepTimerExpiredNonce: Int = 0
)

/**
 * Narrow contract implemented by the screen ViewModel so [HampVidPlaybackHost] never
 * depends directly on UI classes or Compose state types.
 */
interface PlaybackSessionController {
    val streamingCallFactory: Call.Factory
    val playbackStateFlow: Flow<PlaybackHostState>
    val currentPlaybackState: PlaybackHostState
    val savedPositionMs: Long
    val savedAutoPlay: Boolean

    fun savePlaybackSnapshot(positionMs: Long, autoPlay: Boolean)
    fun resolveHistoryResumePositionMs(durationMs: Long): Long?
    fun markHistoryResumed(positionMs: Long)
    fun recordProgress(positionMs: Long, durationMs: Long)
    fun flushProgress(positionMs: Long, durationMs: Long)
    fun playNext(): Boolean
    fun playPrevious(): Boolean
    fun onActiveVideoTrackChanged(height: Int?)
    fun onAvailableVideoTracksChanged(heights: List<Int>)
    fun switchToSafeAvcFallback(alreadyUsingCompatibilityRenderer: Boolean = false): Boolean
    fun onPlaybackStalled(): Boolean
    fun onPlaybackFailed(errorMessage: String?): Boolean
    fun retryDetails(force: Boolean = true, preserveQuality: Boolean = false)
    fun maybePrefetchNext(positionMs: Long, durationMs: Long)
    fun onPlaybackPositionForSponsorBlock(
        positionMs: Long,
        durationMs: Long,
        isScrubbing: Boolean,
        isPlaying: Boolean = true
    ): Long?
}
