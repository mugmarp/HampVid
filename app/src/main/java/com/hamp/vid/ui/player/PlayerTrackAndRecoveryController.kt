package com.hamp.vid.ui.player

import com.hamp.vid.data.PlaybackPreferences
import com.hamp.vid.domain.AudioTrackSupport
import com.hamp.vid.domain.ContentType
import com.hamp.vid.domain.LiveVideoDetails
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.domain.NetworkPlaybackProfile
import com.hamp.vid.domain.PlaybackSource
import com.hamp.vid.domain.QualityOption
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Manages adaptive quality selection, network tier transitions, video/audio track selection,
 * codec safety fallback, stall step-down, and expiry/error recovery.
 */
internal class PlayerTrackAndRecoveryController(
    initialNetworkProfile: NetworkPlaybackProfile,
    private val playbackPreferences: PlaybackPreferences,
    private val clockMs: () -> Long,
    private val uiState: MutableStateFlow<PlayerUiState>,
    private val activeLocalUriProvider: () -> String?,
    private val isOfflineOnlyProvider: () -> Boolean,
    private val latestPlaybackPosMsProvider: () -> Long,
    private val onRetryDetails: (force: Boolean, preserveQuality: Boolean, excludeClients: Set<String>) -> Unit
) {
    companion object {
        private const val AUTO_STEP_COOLDOWN_MS = 12_000L
        private const val MAX_CROSS_CLIENT_RETRIES = 4
    }

    var networkProfile: NetworkPlaybackProfile = initialNetworkProfile
        private set
    var preferSafeAvc: Boolean = MediaSelection.isRiskyVideoDecoder()
        private set

    private var lastExpiryRecoveryAt: Long = 0L
    private var stallLoweredCeiling: Int? = null
    private var stalledOffAdaptive: Boolean = false
    private var pendingManualQualityHeight: Int? = null
    private var manualCandidatePinActive: Boolean = false
    private var manualQualityLockStallCount: Int = 0
    private var lastStallStepAtMs: Long = Long.MIN_VALUE
    private val triedCandidateIndices = mutableSetOf<Int>()
    private val failedPlaybackClients = mutableSetOf<String>()

    fun initialAutoCeiling(): Int? {
        val decoderCap = if (preferSafeAvc) 720 else 1080
        val netCap = networkProfile.initialMaxVideoHeight
        val userMaxCap = playbackPreferences.maxAutoQualityHeight.value.takeIf { it > 0 }
        val dataSaverCap = if (playbackPreferences.dataSaverMode.value && networkProfile.isMetered) {
            PlaybackPreferences.DATA_SAVER_MAX_HEIGHT
        } else {
            null
        }
        return listOfNotNull(decoderCap, netCap, userMaxCap, dataSaverCap).minOrNull()
    }

    fun effectiveAutoCeiling(): Int? {
        val baseCap = initialAutoCeiling()
        val lowered = stallLoweredCeiling
        return when {
            lowered != null && baseCap != null -> minOf(lowered, baseCap)
            else -> baseCap ?: lowered
        }
    }

    fun resetSessionState(resetExpiryCooldown: Boolean = false) {
        if (resetExpiryCooldown) {
            lastExpiryRecoveryAt = 0L
            failedPlaybackClients.clear()
        }
        stallLoweredCeiling = null
        stalledOffAdaptive = false
        pendingManualQualityHeight = null
        manualCandidatePinActive = false
        manualQualityLockStallCount = 0
        lastStallStepAtMs = Long.MIN_VALUE
        triedCandidateIndices.clear()
    }

    fun prepareForRetry(force: Boolean, preserveQuality: Boolean): Int? {
        val preservedHeight = if (preserveQuality) {
            uiState.value.selectedQualityHeight ?: pendingManualQualityHeight
        } else {
            null
        }
        stallLoweredCeiling = null
        stalledOffAdaptive = false
        if (preserveQuality) {
            pendingManualQualityHeight = preservedHeight
        } else if (force) {
            pendingManualQualityHeight = null
        }
        manualCandidatePinActive = false
        manualQualityLockStallCount = 0
        lastStallStepAtMs = Long.MIN_VALUE
        triedCandidateIndices.clear()
        return preservedHeight
    }

    fun applyLoadedDetails(
        targetVideoId: String,
        details: LiveVideoDetails,
        candidates: List<PlaybackSource>
    ) {
        val combined = offlineCandidatesFor(activeLocalUriProvider()) + candidates
        val desiredHeight = pendingManualQualityHeight
        pendingManualQualityHeight = null
        val targetIdx = if (desiredHeight != null) {
            val adaptiveIdx = combined.indexOfFirst {
                it.contentType == ContentType.DASH || it.contentType == ContentType.HLS
            }
            if (adaptiveIdx >= 0) {
                adaptiveIdx
            } else {
                combined.indexOfFirst { it.height == desiredHeight }.takeIf { it >= 0 } ?: 0
            }
        } else {
            0
        }
        val active = combined.getOrNull(targetIdx) ?: combined.firstOrNull()
        val restoredSelectedHeight = if (
            desiredHeight != null &&
            (active?.contentType == ContentType.DASH || active?.contentType == ContentType.HLS)
        ) {
            desiredHeight
        } else {
            null
        }
        stallLoweredCeiling = null
        stalledOffAdaptive = false
        manualCandidatePinActive = desiredHeight != null && restoredSelectedHeight == null
        manualQualityLockStallCount = 0
        lastStallStepAtMs = Long.MIN_VALUE
        triedCandidateIndices.clear()
        val extractedAudioTracks = AudioTrackSupport.extractAudioTrackOptions(details.nativePlaybackCandidates)
        val initialAudioTrackId = extractedAudioTracks.firstOrNull { it.isOriginal }?.id
            ?: extractedAudioTracks.firstOrNull()?.id
        uiState.update { cur ->
            val updatedQueue = cur.queue.map { q ->
                if (q.videoId == targetVideoId) {
                    q.copy(
                        title = details.title.ifBlank { q.title },
                        channel = details.channel.ifBlank { q.channel },
                        thumbnail = details.thumbnail.ifBlank { q.thumbnail }
                    )
                } else q
            }
            val enrichedDetails = details.copy(
                description = details.description.ifBlank { cur.watchNextDescription },
                likes = details.likes.ifBlank { cur.watchNextLikes },
                publishedAt = details.publishedAt.ifBlank {
                    cur.watchNextRelativeDate.ifBlank { cur.watchNextDateText }
                },
                views = if (details.views.isBlank() || details.views == "0") {
                    cur.watchNextViews.ifBlank { details.views }
                } else {
                    details.views
                }
            )
            cur.copy(
                details = enrichedDetails,
                title = enrichedDetails.title,
                channel = enrichedDetails.channel,
                thumbnail = enrichedDetails.thumbnail,
                detailsLoading = false,
                detailsError = null,
                allCandidates = combined,
                candidateIndex = targetIdx,
                selectedQualityHeight = restoredSelectedHeight,
                autoMaxHeightCeiling = if (restoredSelectedHeight == null) initialAutoCeiling() else null,
                activeTrackHeight = active?.height,
                availableAdaptiveHeights = emptyList(),
                qualityOptions = MediaSelection.buildQualityOptions(
                    candidates = combined,
                    rawSources = details.nativePlaybackCandidates,
                    activeSource = active,
                    activeTrackHeight = active?.height,
                    preferSafeAvc = preferSafeAvc
                ),
                audioTracks = extractedAudioTracks,
                selectedAudioTrackId = initialAudioTrackId,
                captionTracks = details.captionTracks,
                playbackError = null,
                playbackErrorDetail = null,
                queue = updatedQueue
            )
        }
    }

    fun updateNetworkProfile(profile: NetworkPlaybackProfile) {
        val prevProfile = networkProfile
        if (profile == prevProfile) return
        networkProfile = profile

        val reconnectedFromOffline = prevProfile.isOffline && !profile.isOffline
        val transportUpgraded = (reconnectedFromOffline && !profile.isConstrained) ||
            (prevProfile.isMetered && !profile.isMetered) ||
            (prevProfile.isConstrained && !profile.isConstrained && prevProfile.transportLabel != profile.transportLabel) ||
            (!profile.isMetered && profile.initialMaxVideoHeight >= 720 && prevProfile.initialMaxVideoHeight <= 360)

        val transportDegraded = (!prevProfile.isMetered && profile.isMetered) ||
            (profile.initialMaxVideoHeight < prevProfile.initialMaxVideoHeight)

        if (transportUpgraded) {
            stallLoweredCeiling = null
            lastStallStepAtMs = Long.MIN_VALUE
            triedCandidateIndices.clear()
        }

        val effectiveCap = effectiveAutoCeiling()
        val shouldRestoreAdaptive = transportUpgraded && stalledOffAdaptive
        uiState.update { cur ->
            val adaptiveIdx = if (shouldRestoreAdaptive && cur.selectedQualityHeight == null) {
                cur.allCandidates.indexOfFirst { cand ->
                    (cand.contentType == ContentType.DASH || cand.contentType == ContentType.HLS) &&
                        (cur.offlineOnly || MediaSelection.isFreshRemoteSource(cand))
                }.takeIf { it >= 0 && it != cur.candidateIndex }
            } else {
                null
            }
            if (adaptiveIdx != null) {
                stalledOffAdaptive = false
                val restoredSource = cur.allCandidates[adaptiveIdx]
                cur.copy(
                    candidateIndex = adaptiveIdx,
                    selectedQualityHeight = null,
                    autoMaxHeightCeiling = effectiveCap,
                    maxAudioBitrateBps = profile.maxAudioBitrateBps,
                    initialBitrateEstimateBps = profile.estimatedBitrateBps,
                    availableAdaptiveHeights = emptyList(),
                    playbackError = null,
                    playbackErrorDetail = null,
                    feedbackMessage = "Connection improved: restoring adaptive quality",
                    feedbackError = null,
                    qualityOptions = MediaSelection.buildQualityOptions(
                        candidates = cur.allCandidates,
                        rawSources = cur.details?.nativePlaybackCandidates ?: cur.allCandidates,
                        activeSource = restoredSource,
                        activeTrackHeight = restoredSource.height,
                        preferSafeAvc = preferSafeAvc
                    )
                )
            } else {
                val updatedCeiling = when {
                    cur.selectedQualityHeight != null -> cur.autoMaxHeightCeiling
                    transportUpgraded -> effectiveCap
                    transportDegraded -> listOfNotNull(cur.autoMaxHeightCeiling, effectiveCap, profile.initialMaxVideoHeight).minOrNull()
                    else -> cur.autoMaxHeightCeiling
                }
                val updatedAudioCap = when {
                    transportUpgraded -> profile.maxAudioBitrateBps
                    transportDegraded && profile.initialMaxVideoHeight < prevProfile.initialMaxVideoHeight -> profile.maxAudioBitrateBps
                    else -> cur.maxAudioBitrateBps
                }
                cur.copy(
                    maxAudioBitrateBps = updatedAudioCap,
                    initialBitrateEstimateBps = profile.estimatedBitrateBps,
                    autoMaxHeightCeiling = updatedCeiling
                )
            }
        }
        if (reconnectedFromOffline && !isOfflineOnlyProvider()) {
            val curState = uiState.value
            if (curState.playbackError != null || curState.detailsError != null) {
                onRetryDetails(true, true, emptySet())
            }
        }
    }

    fun selectQualityOption(option: QualityOption) {
        val state = uiState.value
        val chosen = state.allCandidates.getOrNull(option.candidateIndex) ?: return
        if (!state.offlineOnly && !MediaSelection.isFreshRemoteSource(chosen)) {
            pendingManualQualityHeight = if (option.isAuto) null else option.targetHeight
            uiState.update {
                it.copy(feedbackMessage = "Refreshing stream URL for ${option.label}…", feedbackError = null)
            }
            onRetryDetails(false, false, emptySet())
            return
        }
        if (option.isAuto) {
            stallLoweredCeiling = null
            pendingManualQualityHeight = null
            manualCandidatePinActive = false
        } else {
            pendingManualQualityHeight = option.targetHeight
        }
        stalledOffAdaptive = false
        manualQualityLockStallCount = 0
        lastStallStepAtMs = Long.MIN_VALUE
        triedCandidateIndices.clear()

        val active = state.activeSource
        val stayOnAdaptiveContainer = (active?.contentType == ContentType.DASH || active?.contentType == ContentType.HLS) &&
            option.candidateIndex == state.candidateIndex
        val nextActiveSource = state.allCandidates.getOrNull(option.candidateIndex)
        val isNextAdaptive = nextActiveSource?.contentType == ContentType.DASH || nextActiveSource?.contentType == ContentType.HLS
        if (!option.isAuto) {
            manualCandidatePinActive = !stayOnAdaptiveContainer && !isNextAdaptive
        }
        uiState.update { cur ->
            val nextCandidates = cur.allCandidates
            val nextActive = nextCandidates.getOrNull(option.candidateIndex)
            val nextCeiling = if (option.isAuto) effectiveAutoCeiling() else null
            val nextAvailableHeights = if (stayOnAdaptiveContainer) cur.availableAdaptiveHeights else emptyList()
            val preservedManualHeight = when {
                option.isAuto -> null
                stayOnAdaptiveContainer || isNextAdaptive -> option.targetHeight
                else -> null
            }
            cur.copy(
                candidateIndex = option.candidateIndex,
                selectedQualityHeight = preservedManualHeight,
                autoMaxHeightCeiling = nextCeiling,
                audioOnlyMode = if (!option.isAuto && cur.audioOnlyOverrideSource != null) false else cur.audioOnlyMode,
                audioOnlyOverrideSource = null,
                maxAudioBitrateBps = networkProfile.maxAudioBitrateBps,
                availableAdaptiveHeights = nextAvailableHeights,
                playbackError = null,
                playbackErrorDetail = null,
                qualityOptions = MediaSelection.buildQualityOptions(
                    candidates = nextCandidates,
                    rawSources = cur.details?.nativePlaybackCandidates ?: nextCandidates,
                    activeSource = nextActive,
                    activeTrackHeight = if (stayOnAdaptiveContainer) cur.activeTrackHeight else nextActive?.height,
                    preferSafeAvc = preferSafeAvc,
                    availableTrackHeights = nextAvailableHeights
                )
            )
        }
    }

    fun selectCandidate(index: Int) {
        val candidates = uiState.value.allCandidates
        val chosen = candidates.getOrNull(index) ?: return
        if (!uiState.value.offlineOnly && !MediaSelection.isFreshRemoteSource(chosen)) {
            onRetryDetails(false, false, emptySet())
            return
        }
        resetSessionState(resetExpiryCooldown = false)
        uiState.update { cur ->
            val stay = index == cur.candidateIndex &&
                (chosen.contentType == ContentType.DASH || chosen.contentType == ContentType.HLS)
            val nextAvailable = if (stay) cur.availableAdaptiveHeights else emptyList()
            cur.copy(
                candidateIndex = index,
                selectedQualityHeight = null,
                audioOnlyOverrideSource = null,
                autoMaxHeightCeiling = if (chosen.contentType == ContentType.DASH || chosen.contentType == ContentType.HLS) initialAutoCeiling() else cur.autoMaxHeightCeiling,
                maxAudioBitrateBps = networkProfile.maxAudioBitrateBps,
                availableAdaptiveHeights = nextAvailable,
                playbackError = null,
                playbackErrorDetail = null,
                qualityOptions = MediaSelection.buildQualityOptions(
                    candidates = candidates,
                    rawSources = cur.details?.nativePlaybackCandidates ?: candidates,
                    activeSource = chosen,
                    activeTrackHeight = chosen.height,
                    preferSafeAvc = preferSafeAvc,
                    availableTrackHeights = nextAvailable
                )
            )
        }
    }

    fun onActiveVideoTrackChanged(height: Int?) {
        val validHeight = height?.takeIf { it > 0 }
        uiState.update { cur ->
            if (cur.activeTrackHeight == validHeight) return@update cur
            cur.copy(
                activeTrackHeight = validHeight,
                qualityOptions = MediaSelection.buildQualityOptions(
                    candidates = cur.allCandidates,
                    rawSources = cur.details?.nativePlaybackCandidates ?: cur.allCandidates,
                    activeSource = cur.activeSource,
                    activeTrackHeight = validHeight,
                    preferSafeAvc = preferSafeAvc,
                    availableTrackHeights = cur.availableAdaptiveHeights
                )
            )
        }
    }

    fun onAvailableVideoTracksChanged(heights: List<Int>) {
        val rawSources = uiState.value.details?.nativePlaybackCandidates.orEmpty()
        val sorted = heights.filter { it > 0 }.map { h ->
            val matched = rawSources.firstOrNull {
                it.height == h && it.width != null && it.width in 1 until h
            }
            MediaSelection.effectiveResolutionTier(matched?.width, h) ?: h
        }.distinct().sortedDescending()
        uiState.update { cur ->
            val selected = cur.selectedQualityHeight
            val wasAlreadyKnownSupported = selected != null && selected in cur.availableAdaptiveHeights
            val unsupportedSelected = selected != null &&
                sorted.isNotEmpty() &&
                selected !in sorted &&
                !wasAlreadyKnownSupported
            if (cur.availableAdaptiveHeights == sorted && !unsupportedSelected) return@update cur
            val nextSelected = if (unsupportedSelected) null else selected
            val nextCeiling = if (unsupportedSelected) effectiveAutoCeiling() else cur.autoMaxHeightCeiling
            val nextFeedback = if (unsupportedSelected) {
                "${selected}p unsupported on this stream; switched to Auto"
            } else {
                cur.feedbackMessage
            }
            if (unsupportedSelected) {
                pendingManualQualityHeight = null
                manualQualityLockStallCount = 0
            }
            cur.copy(
                availableAdaptiveHeights = sorted,
                selectedQualityHeight = nextSelected,
                autoMaxHeightCeiling = nextCeiling,
                feedbackMessage = nextFeedback,
                feedbackError = if (unsupportedSelected) null else cur.feedbackError,
                qualityOptions = MediaSelection.buildQualityOptions(
                    candidates = cur.allCandidates,
                    rawSources = cur.details?.nativePlaybackCandidates ?: cur.allCandidates,
                    activeSource = cur.activeSource,
                    activeTrackHeight = cur.activeTrackHeight,
                    preferSafeAvc = preferSafeAvc,
                    availableTrackHeights = sorted
                )
            )
        }
    }

    fun selectAudioTrack(trackId: String) {
        val current = uiState.value
        val rawSources = current.details?.nativePlaybackCandidates ?: return
        val matched = current.audioTracks.firstOrNull { it.id == trackId } ?: return
        if (current.selectedAudioTrackId == matched.id) return
        val rebuilt = MediaSelection.selectPlaybackCandidates(
            sources = rawSources,
            preferSafeAvc = preferSafeAvc,
            durationSeconds = current.details.durationSeconds,
            networkMaxVideoHeight = networkProfile.initialMaxVideoHeight,
            maxAudioBitrateBps = networkProfile.maxAudioBitrateBps,
            preferredAudioTrackKey = matched.id
        )
        if (rebuilt.isEmpty()) return
        val combined = offlineCandidatesFor(activeLocalUriProvider()) + rebuilt
        val preferredIdx = combined.indexOfFirst { it.contentType == ContentType.DASH }
            .takeIf { it >= 0 }
            ?: combined.indexOfFirst { it.contentType == ContentType.ADAPTIVE_VIDEO && !it.audioUri.isNullOrBlank() }
                .takeIf { it >= 0 }
            ?: combined.indexOfFirst { it.contentType == ContentType.PROGRESSIVE }
                .takeIf { it >= 0 }
            ?: 0
        val active = combined.getOrNull(preferredIdx)
        triedCandidateIndices.clear()
        manualCandidatePinActive = false
        uiState.update { cur ->
            cur.copy(
                allCandidates = combined,
                candidateIndex = preferredIdx,
                audioOnlyOverrideSource = null,
                selectedAudioTrackId = matched.id,
                feedbackMessage = "Audio: ${matched.label}",
                feedbackError = null,
                qualityOptions = MediaSelection.buildQualityOptions(
                    candidates = combined,
                    rawSources = rawSources,
                    activeSource = active,
                    activeTrackHeight = cur.activeTrackHeight,
                    preferSafeAvc = preferSafeAvc,
                    availableTrackHeights = cur.availableAdaptiveHeights
                )
            )
        }
    }

    fun switchToSafeAvcFallback(alreadyUsingCompatibilityRenderer: Boolean = false): Boolean {
        val state = uiState.value
        val active = state.activeSource
        val alreadySafeAvc = active != null &&
            active.contentType != ContentType.DASH &&
            (active.height ?: 0) in 1..720 &&
            (active.codecs.any { it.startsWith("avc1", ignoreCase = true) } ||
                (active.contentType == ContentType.PROGRESSIVE && active.codecs.isEmpty()))
        preferSafeAvc = true
        if (alreadySafeAvc) return false
        val details = state.details ?: return false
        val reranked = MediaSelection.selectPlaybackCandidates(
            sources = details.nativePlaybackCandidates,
            preferSafeAvc = true,
            durationSeconds = details.durationSeconds,
            networkMaxVideoHeight = minOf(720, initialAutoCeiling() ?: 720),
            maxAudioBitrateBps = networkProfile.maxAudioBitrateBps,
            preferredAudioTrackKey = state.selectedAudioTrackId
        )
        val firstReranked = reranked.firstOrNull() ?: return false
        val sameDash = active?.contentType == ContentType.DASH &&
            firstReranked.contentType == ContentType.DASH &&
            firstReranked.dashManifestXml == active.dashManifestXml
        val targetList = if (sameDash && alreadyUsingCompatibilityRenderer) {
            reranked.filterNot { it.contentType == ContentType.DASH }.ifEmpty { reranked }
        } else {
            reranked
        }
        val firstCandidate = targetList.firstOrNull() ?: return false
        val unchangedSource = active != null &&
            firstCandidate.uri == active.uri &&
            firstCandidate.audioUri == active.audioUri &&
            firstCandidate.dashManifestXml == active.dashManifestXml
        if (unchangedSource && (alreadyUsingCompatibilityRenderer || firstCandidate.contentType != ContentType.DASH)) {
            return false
        }
        val combined = offlineCandidatesFor(activeLocalUriProvider()) + targetList
        resetSessionState(resetExpiryCooldown = false)
        uiState.update {
            it.copy(
                allCandidates = combined,
                candidateIndex = 0,
                audioOnlyOverrideSource = null,
                selectedQualityHeight = null,
                autoMaxHeightCeiling = initialAutoCeiling(),
                maxAudioBitrateBps = networkProfile.maxAudioBitrateBps,
                availableAdaptiveHeights = emptyList(),
                playbackError = null,
                playbackErrorDetail = null,
                qualityOptions = MediaSelection.buildQualityOptions(
                    candidates = combined,
                    rawSources = details.nativePlaybackCandidates,
                    activeSource = combined.firstOrNull(),
                    activeTrackHeight = combined.firstOrNull()?.height,
                    preferSafeAvc = preferSafeAvc
                )
            )
        }
        return true
    }

    fun onPlaybackStalled(): Boolean {
        val state = uiState.value
        val active = state.activeSource ?: return false
        val now = clockMs()

        val manualHeight = state.selectedQualityHeight ?: if (manualCandidatePinActive) active.height else null
        val isManualLocked = state.selectedQualityHeight != null || manualCandidatePinActive
        if (isManualLocked) {
            if (manualQualityLockStallCount == 0 ||
                lastStallStepAtMs == Long.MIN_VALUE ||
                now - lastStallStepAtMs >= AUTO_STEP_COOLDOWN_MS
            ) {
                manualQualityLockStallCount++
                lastStallStepAtMs = now
                val qualityText = manualHeight?.let { "${it}p" } ?: active.qualityLabel.ifBlank { "Selected quality" }
                uiState.update { cur ->
                    cur.copy(
                        feedbackMessage = "$qualityText is buffering slowly — tap Quality to switch to Auto",
                        feedbackError = null
                    )
                }
            }
            return false
        }

        if (lastStallStepAtMs != Long.MIN_VALUE && now - lastStallStepAtMs < AUTO_STEP_COOLDOWN_MS) {
            return false
        }

        if (active.contentType == ContentType.DASH || active.contentType == ContentType.HLS) {
            val manifestHeights = if (active.contentType == ContentType.DASH) {
                MediaSelection.dashManifestHeights(active.dashManifestXml)
            } else {
                emptyList()
            }
            val optionHeights = state.qualityOptions
                .mapNotNull { it.targetHeight }
                .filter { it > 0 }
                .distinct()
                .sortedDescending()
            val rawSources = state.details?.nativePlaybackCandidates.orEmpty()
            val normalizedAvailableAdaptive = if (rawSources.isNotEmpty() && state.availableAdaptiveHeights.isNotEmpty()) {
                state.availableAdaptiveHeights.map { h ->
                    val matched = rawSources.firstOrNull {
                        it.height == h && it.width != null && it.width in 1 until h
                    }
                    MediaSelection.effectiveResolutionTier(matched?.width, h) ?: h
                }.distinct().sortedDescending()
            } else {
                state.availableAdaptiveHeights
            }
            val dashExplicitlyHasNoSupportedMatch = active.contentType == ContentType.DASH &&
                manifestHeights.isNotEmpty() &&
                normalizedAvailableAdaptive.isNotEmpty() &&
                manifestHeights.none { it in normalizedAvailableAdaptive }
            val rawHeights = if (active.contentType == ContentType.DASH && manifestHeights.isNotEmpty()) {
                if (normalizedAvailableAdaptive.isNotEmpty()) {
                    manifestHeights.filter { it in normalizedAvailableAdaptive }
                } else {
                    manifestHeights
                }
            } else {
                normalizedAvailableAdaptive.ifEmpty { optionHeights }
            }
            val availableHeights = if (rawSources.isNotEmpty() && rawHeights.isNotEmpty()) {
                rawHeights.map { h ->
                    val matched = rawSources.firstOrNull {
                        it.height == h && it.width != null && it.width > 0
                    }
                    MediaSelection.effectiveResolutionTier(matched?.width, h) ?: h
                }.distinct().sortedDescending()
            } else {
                rawHeights
            }
            val currentCeil = listOfNotNull(state.activeTrackHeight, state.autoMaxHeightCeiling).minOrNull()
                ?: availableHeights.firstOrNull()
                ?: 1080
            val nextCeil = when {
                dashExplicitlyHasNoSupportedMatch -> null
                availableHeights.isNotEmpty() -> {
                    val below = availableHeights.filter { it < currentCeil }
                    if (currentCeil > 480) {
                        below.firstOrNull { it in 361..480 } ?: below.firstOrNull()
                    } else {
                        below.firstOrNull()
                    }
                }
                else -> when {
                    currentCeil > 480 -> 480
                    currentCeil > 360 -> 360
                    currentCeil > 240 -> 240
                    else -> null
                }
            }
            if (nextCeil != null) {
                lastStallStepAtMs = now
                stallLoweredCeiling = nextCeil
                pendingManualQualityHeight = null
                uiState.update { cur ->
                    cur.copy(
                        selectedQualityHeight = null,
                        autoMaxHeightCeiling = nextCeil,
                        feedbackMessage = "Slow connection: adapting quality to ${nextCeil}p",
                        feedbackError = null
                    )
                }
                return true
            }
        }

        triedCandidateIndices.add(state.candidateIndex)
        val currentHeight = active.height ?: Int.MAX_VALUE
        val lowerIdx = state.allCandidates.withIndex()
            .filter { (idx, cand) ->
                idx != state.candidateIndex &&
                    idx !in triedCandidateIndices &&
                    (cand.uri.startsWith("file:///") || MediaSelection.isFreshRemoteSource(cand)) &&
                    cand.contentType != ContentType.DASH &&
                    ((cand.height ?: 0) in 1 until currentHeight || cand.contentType == ContentType.PROGRESSIVE)
            }
            .sortedWith(
                compareByDescending<IndexedValue<PlaybackSource>> {
                    it.value.contentType == ContentType.PROGRESSIVE && (it.value.height ?: 0) <= 360
                }.thenBy { it.value.height ?: Int.MAX_VALUE }
            )
            .firstOrNull()?.index

        if (lowerIdx != null) {
            val nextSource = state.allCandidates[lowerIdx]
            lastStallStepAtMs = now
            manualCandidatePinActive = false
            manualQualityLockStallCount = 0
            pendingManualQualityHeight = null
            if (active.contentType == ContentType.DASH || active.contentType == ContentType.HLS) {
                stalledOffAdaptive = true
            }
            stallLoweredCeiling = null
            uiState.update { cur ->
                cur.copy(
                    candidateIndex = lowerIdx,
                    selectedQualityHeight = null,
                    playbackError = null,
                    playbackErrorDetail = null,
                    feedbackMessage = "Slow connection: switching to ${nextSource.qualityLabel}",
                    feedbackError = null,
                    qualityOptions = MediaSelection.buildQualityOptions(
                        candidates = cur.allCandidates,
                        rawSources = cur.details?.nativePlaybackCandidates ?: cur.allCandidates,
                        activeSource = nextSource,
                        activeTrackHeight = nextSource.height,
                        preferSafeAvc = preferSafeAvc
                    )
                )
            }
            return true
        }
        return onPlaybackFailed("Stream stalled while buffering.")
    }

    fun onPlaybackFailed(errorMessage: String?): Boolean {
        val state = uiState.value
        val current = state.activeSource
        val now = clockMs()
        if (state.audioOnlyOverrideSource != null) {
            uiState.update { cur ->
                cur.copy(
                    audioOnlyOverrideSource = null,
                    audioOnlyMode = cur.allCandidates.getOrNull(cur.candidateIndex)?.let { src ->
                        src.contentType == ContentType.DASH ||
                            src.contentType == ContentType.HLS ||
                            !src.audioUri.isNullOrBlank()
                    } ?: false,
                    playbackError = null,
                    playbackErrorDetail = null,
                    feedbackMessage = "Audio-only stream unavailable — switched back to video",
                    feedbackError = null
                )
            }
            return true
        }
        val looksExpiredError = errorMessage?.contains("403") == true ||
            errorMessage?.contains("410") == true ||
            errorMessage?.contains("expired", ignoreCase = true) == true
        val currentClient = current?.clientName?.takeIf { it.isNotBlank() }
        val cooldownElapsed = now - lastExpiryRecoveryAt >= 30_000L
        val canAdvanceToNewClient = looksExpiredError &&
            currentClient != null &&
            currentClient !in failedPlaybackClients &&
            failedPlaybackClients.size < MAX_CROSS_CLIENT_RETRIES
        val shouldRefreshBeforeFallback = !state.offlineOnly &&
            current != null &&
            (cooldownElapsed || canAdvanceToNewClient) &&
            (!MediaSelection.isFreshRemoteSource(current, now) || (latestPlaybackPosMsProvider() > 15_000L && looksExpiredError))
        if (shouldRefreshBeforeFallback) {
            lastExpiryRecoveryAt = now
            if (looksExpiredError) {
                currentClient?.let { failedPlaybackClients.add(it) }
            }
            onRetryDetails(true, true, if (looksExpiredError) failedPlaybackClients.toSet() else emptySet())
            return true
        }
        triedCandidateIndices.add(state.candidateIndex)
        val failingHeight = state.activeSource?.height
        val nextIndex = state.allCandidates.withIndex()
            .filter { (idx, candidate) ->
                val freshOrLocal = candidate.uri.startsWith("file:///") || MediaSelection.isFreshRemoteSource(candidate, now)
                if (idx in triedCandidateIndices || !freshOrLocal) return@filter false
                if (failingHeight != null && failingHeight <= 480) {
                    val h = candidate.height
                    candidate.contentType == ContentType.PROGRESSIVE ||
                        candidate.contentType == ContentType.HLS ||
                        (h != null && h <= failingHeight)
                } else {
                    true
                }
            }
            .sortedWith(
                compareByDescending<IndexedValue<PlaybackSource>> { (_, cand) ->
                    cand.contentType == ContentType.PROGRESSIVE
                }
                    .thenByDescending { (_, cand) ->
                        cand.contentType == ContentType.HLS
                    }
                    .thenByDescending { (_, cand) ->
                        val maxH = failingHeight ?: Int.MAX_VALUE
                        (cand.height ?: 0) in 1..maxH
                    }
                    .thenBy { it.index }
            )
            .firstOrNull()?.index
        if (nextIndex != null) {
            val nextSource = state.allCandidates[nextIndex]
            val hadManualLock = state.selectedQualityHeight != null || manualCandidatePinActive
            val previousQualityLabel = state.selectedQualityHeight?.let { "${it}p" }
                ?: current?.qualityLabel?.takeIf { it.isNotBlank() }
                ?: "Selected quality"
            manualCandidatePinActive = false
            manualQualityLockStallCount = 0
            lastStallStepAtMs = Long.MIN_VALUE
            uiState.update { cur ->
                val isNextAdaptive = nextSource.contentType == ContentType.DASH || nextSource.contentType == ContentType.HLS
                val fallbackLabel = if (isNextAdaptive) "Auto" else nextSource.qualityLabel.ifBlank { "fallback quality" }
                cur.copy(
                    candidateIndex = nextIndex,
                    selectedQualityHeight = null,
                    playbackError = null,
                    playbackErrorDetail = null,
                    feedbackMessage = if (hadManualLock) {
                        "$previousQualityLabel unavailable — switched to $fallbackLabel"
                    } else {
                        cur.feedbackMessage
                    },
                    feedbackError = if (hadManualLock) null else cur.feedbackError,
                    qualityOptions = MediaSelection.buildQualityOptions(
                        candidates = cur.allCandidates,
                        rawSources = cur.details?.nativePlaybackCandidates ?: cur.allCandidates,
                        activeSource = nextSource,
                        activeTrackHeight = nextSource.height,
                        preferSafeAvc = preferSafeAvc
                    )
                )
            }
            return true
        }
        if (!state.offlineOnly && current != null && (cooldownElapsed || canAdvanceToNewClient)) {
            lastExpiryRecoveryAt = now
            if (looksExpiredError) {
                currentClient?.let { failedPlaybackClients.add(it) }
            }
            onRetryDetails(true, false, if (looksExpiredError) failedPlaybackClients.toSet() else emptySet())
            return true
        }
        uiState.update {
            val label = current?.qualityLabel?.takeIf { q -> q.isNotBlank() } ?: "stream"
            val detail = errorMessage?.takeIf { msg -> msg.isNotBlank() } ?: "Stream refused or unreachable."
            val raw = "Native playback failed ($label): $detail"
            val mapped = com.hamp.vid.data.AppErrorMapper.fromMessage(
                rawMessage = raw,
                context = com.hamp.vid.domain.ErrorContext.PLAYBACK
            )
            it.copy(
                playbackError = raw,
                playbackErrorDetail = mapped
            )
        }
        return false
    }
}
