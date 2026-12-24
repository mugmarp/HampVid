package com.hamp.vid.ui.player

import com.hamp.vid.data.PlaybackPreferences
import com.hamp.vid.data.SponsorBlockApi
import com.hamp.vid.domain.SponsorBlockLogic
import com.hamp.vid.domain.SponsorSkipBehavior
import com.hamp.vid.domain.SponsorSkipUndoState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Coordinates SponsorBlock segment lookup, preference updates, auto-skipping,
 * manual skipping, and undo state for [PlayerViewModel].
 */
internal class PlayerSponsorBlockCoordinator(
    private val scope: CoroutineScope,
    private val sponsorBlockApi: SponsorBlockApi,
    private val playbackPreferences: PlaybackPreferences,
    private val uiState: MutableStateFlow<PlayerUiState>,
    private val activeVideoIdProvider: () -> String,
    private val isOfflineOnlyProvider: () -> Boolean,
    initialDetailsPending: Boolean
) {
    private var sponsorBlockJob: Job? = null
    private var initialPending: Boolean = initialDetailsPending
    private val skippedUuids = HashSet<String>()
    private val dismissedUuids = HashSet<String>()
    private var undoToken = 0

    fun resetForSession(offlineOnly: Boolean) {
        sponsorBlockJob?.cancel()
        initialPending = !offlineOnly
        skippedUuids.clear()
        dismissedUuids.clear()
    }

    fun onDetailsResolved(targetVideoId: String, isLivestream: Boolean) {
        initialPending = false
        if (isLivestream) {
            sponsorBlockJob?.cancel()
            uiState.update { cur ->
                if (cur.videoId != targetVideoId) cur else cur.copy(
                    sponsorSegments = emptyList(),
                    activeSponsorSegment = null,
                    sponsorSkipUndo = null
                )
            }
        } else if (!isOfflineOnlyProvider() && playbackPreferences.sponsorBlockEnabled.value) {
            loadSegments(targetVideoId)
        }
    }

    fun onDetailsFailed() {
        initialPending = false
    }

    fun onEnabledPreferenceChanged(enabled: Boolean, initialEmission: Boolean) {
        uiState.update { cur ->
            if (!enabled) {
                cur.copy(
                    sponsorBlockEnabled = false,
                    sponsorSegments = emptyList(),
                    activeSponsorSegment = null,
                    sponsorSkipUndo = null
                )
            } else {
                cur.copy(sponsorBlockEnabled = true)
            }
        }
        if (!enabled) {
            sponsorBlockJob?.cancel()
        } else if (!isOfflineOnlyProvider() && !(initialEmission && initialPending)) {
            loadSegments(activeVideoIdProvider())
        }
    }

    fun onBehaviorPreferenceChanged(behavior: SponsorSkipBehavior) {
        uiState.update { cur ->
            if (cur.sponsorBlockBehavior == behavior) {
                cur
            } else if (behavior == SponsorSkipBehavior.MARKERS_ONLY) {
                cur.copy(
                    sponsorBlockBehavior = behavior,
                    activeSponsorSegment = null,
                    sponsorSkipUndo = null
                )
            } else {
                cur.copy(sponsorBlockBehavior = behavior)
            }
        }
    }

    fun onCategoriesPreferenceChanged(categories: Set<com.hamp.vid.domain.SponsorCategory>) {
        val changed = uiState.value.sponsorBlockCategories != categories
        uiState.update { cur ->
            cur.copy(
                sponsorBlockCategories = categories,
                activeSponsorSegment = cur.activeSponsorSegment?.takeIf { it.category in categories }
            )
        }
        if (changed && playbackPreferences.sponsorBlockEnabled.value && !isOfflineOnlyProvider()) {
            loadSegments(activeVideoIdProvider())
        }
    }

    private fun loadSegments(targetVideoId: String) {
        sponsorBlockJob?.cancel()
        if (isOfflineOnlyProvider() || !playbackPreferences.sponsorBlockEnabled.value) return
        if (!YOUTUBE_VIDEO_ID_REGEX.matches(targetVideoId)) return
        if (uiState.value.details?.livestream == true) return
        val categories = playbackPreferences.sponsorBlockCategories.value
        if (categories.isEmpty()) {
            uiState.update { cur ->
                if (cur.videoId != targetVideoId) cur else cur.copy(
                    sponsorSegments = emptyList(),
                    activeSponsorSegment = null
                )
            }
            return
        }
        sponsorBlockJob = scope.launch {
            try {
                val segments = sponsorBlockApi.fetchSegments(targetVideoId, categories)
                if (targetVideoId != activeVideoIdProvider() || !playbackPreferences.sponsorBlockEnabled.value) return@launch
                uiState.update { cur ->
                    if (cur.videoId != targetVideoId) cur else cur.copy(
                        sponsorSegments = segments,
                        activeSponsorSegment = cur.activeSponsorSegment
                            ?.takeIf { active ->
                                segments.any { it.uuid == active.uuid } && active.category in cur.sponsorBlockCategories
                            }
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // SponsorBlock is optional; ignore transient lookup failures silently.
            }
        }
    }

    fun onPlaybackPosition(
        positionMs: Long,
        durationMs: Long,
        isScrubbing: Boolean,
        isPlaying: Boolean = true
    ): Long? {
        val cur = uiState.value
        if (!cur.sponsorBlockEnabled ||
            cur.sponsorSegments.isEmpty() ||
            cur.details?.livestream == true ||
            cur.sponsorBlockBehavior == SponsorSkipBehavior.MARKERS_ONLY
        ) {
            if (cur.activeSponsorSegment != null) {
                uiState.update { it.copy(activeSponsorSegment = null) }
            }
            return null
        }
        val active = SponsorBlockLogic.activeSegmentAt(
            segments = cur.sponsorSegments,
            positionMs = positionMs,
            enabledCategories = cur.sponsorBlockCategories,
            dismissedUuids = dismissedUuids
        )
        if (active == null) {
            if (cur.activeSponsorSegment != null) {
                uiState.update { it.copy(activeSponsorSegment = null) }
            }
            return null
        }
        if (SponsorBlockLogic.shouldAutoSkip(active, cur.sponsorBlockBehavior, isScrubbing, skippedUuids, isPlaying = isPlaying)) {
            val cluster = SponsorBlockLogic.resolveSkipCluster(
                segments = cur.sponsorSegments,
                seed = active,
                enabledCategories = cur.sponsorBlockCategories,
                dismissedUuids = dismissedUuids,
                durationMs = durationMs
            )
            skippedUuids.addAll(cluster.uuids)
            val nextToken = ++undoToken
            uiState.update {
                it.copy(
                    activeSponsorSegment = null,
                    sponsorSkipUndo = SponsorSkipUndoState(
                        segment = active,
                        resumePositionMs = positionMs.coerceAtLeast(0L),
                        token = nextToken,
                        skippedUuids = cluster.uuids
                    )
                )
            }
            return cluster.endMs
        }
        if (cur.sponsorBlockBehavior == SponsorSkipBehavior.MANUAL && active.uuid !in skippedUuids) {
            if (cur.activeSponsorSegment?.uuid != active.uuid) {
                uiState.update { it.copy(activeSponsorSegment = active) }
            }
        } else if (cur.activeSponsorSegment != null) {
            uiState.update { it.copy(activeSponsorSegment = null) }
        }
        return null
    }

    fun skipActiveSegment(currentPosMs: Long, durationMs: Long): Long? {
        val cur = uiState.value
        val active = cur.activeSponsorSegment ?: return null
        val cluster = SponsorBlockLogic.resolveSkipCluster(
            segments = cur.sponsorSegments,
            seed = active,
            enabledCategories = cur.sponsorBlockCategories,
            dismissedUuids = dismissedUuids,
            durationMs = durationMs
        )
        skippedUuids.addAll(cluster.uuids)
        val nextToken = ++undoToken
        uiState.update {
            it.copy(
                activeSponsorSegment = null,
                sponsorSkipUndo = SponsorSkipUndoState(
                    segment = active,
                    resumePositionMs = currentPosMs.coerceAtLeast(0L),
                    token = nextToken,
                    skippedUuids = cluster.uuids
                )
            )
        }
        return cluster.endMs
    }

    fun undoLastSkip(): Long? {
        val undo = uiState.value.sponsorSkipUndo ?: return null
        dismissedUuids.addAll(undo.skippedUuids)
        skippedUuids.addAll(undo.skippedUuids)
        uiState.update {
            it.copy(
                activeSponsorSegment = null,
                sponsorSkipUndo = null
            )
        }
        return undo.resumePositionMs
    }

    fun dismissUndo() {
        if (uiState.value.sponsorSkipUndo != null) {
            uiState.update { it.copy(sponsorSkipUndo = null) }
        }
    }
}
