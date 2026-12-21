package com.hamp.vid.domain

import java.security.MessageDigest
import java.util.Locale

enum class SponsorCategory(
    val key: String,
    val label: String,
    val shortLabel: String,
    val defaultEnabled: Boolean,
    val colorHex: Long
) {
    SPONSOR("sponsor", "Sponsor", "Sponsor", defaultEnabled = true, colorHex = 0xFF00D400L),
    SELF_PROMO("selfpromo", "Self-promotion", "Self-promo", defaultEnabled = true, colorHex = 0xFFFFFF00L),
    INTERACTION("interaction", "Interaction reminder", "Subscribe", defaultEnabled = true, colorHex = 0xFFCC00FFL),
    INTRO("intro", "Intro / Intermission", "Intro", defaultEnabled = false, colorHex = 0xFF00FFFFL),
    OUTRO("outro", "Outro / Endcards", "Outro", defaultEnabled = false, colorHex = 0xFF3B82F6L),
    PREVIEW("preview", "Preview / Recap", "Preview", defaultEnabled = false, colorHex = 0xFF008FD6L),
    MUSIC_OFFTOPIC("music_offtopic", "Non-music section", "Off-topic", defaultEnabled = false, colorHex = 0xFFFF9900L),
    FILLER("filler", "Filler / Tangent", "Filler", defaultEnabled = false, colorHex = 0xFF9B59FFL);

    companion object {
        val defaultCategories: Set<SponsorCategory> =
            entries.filter { it.defaultEnabled }.toSet()

        fun fromKey(key: String?): SponsorCategory? =
            entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) }

        fun parseKeySet(raw: String?): Set<SponsorCategory> {
            if (raw == null) return defaultCategories
            if (raw.isBlank()) return emptySet()
            return raw.split(',')
                .mapNotNull { fromKey(it) }
                .toSet()
        }

        fun serializeKeySet(categories: Set<SponsorCategory>): String =
            entries.filter { it in categories }.joinToString(",") { it.key }
    }
}

enum class SponsorSkipBehavior(
    val key: String,
    val label: String,
    val detail: String
) {
    AUTO_SKIP("auto", "Auto-skip", "Jump over segments automatically with an Undo toast"),
    MANUAL("manual", "Show skip button", "Display a tap-to-skip button during matching segments"),
    MARKERS_ONLY("markers", "Markers only", "Highlight segments on the seek bar without skipping");

    companion object {
        fun fromKey(key: String?): SponsorSkipBehavior =
            entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) } ?: AUTO_SKIP
    }
}

data class SponsorSegment(
    val uuid: String,
    val category: SponsorCategory,
    val startMs: Long,
    val endMs: Long,
    val videoDurationMs: Long = 0L
)

data class SponsorSkipUndoState(
    val segment: SponsorSegment,
    val resumePositionMs: Long,
    val token: Int,
    val skippedUuids: Set<String> = setOf(segment.uuid)
)

data class SponsorSkipCluster(
    val primarySegment: SponsorSegment,
    val uuids: Set<String>,
    val startMs: Long,
    val endMs: Long
)

object SponsorBlockLogic {
    const val HASH_PREFIX_LENGTH = 4
    private const val TAIL_GUARD_MS = 300L

    fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        val chars = CharArray(digest.size * 2)
        val hex = "0123456789abcdef"
        for (i in digest.indices) {
            val v = digest[i].toInt() and 0xFF
            chars[i * 2] = hex[v ushr 4]
            chars[i * 2 + 1] = hex[v and 0x0F]
        }
        return String(chars)
    }

    /**
     * Computes the privacy-preserving lowercase SHA-256 hex prefix sent to SponsorBlock.
     * The raw video ID is never transmitted over the network.
     */
    fun hashPrefix(videoId: String, length: Int = HASH_PREFIX_LENGTH): String {
        val safeLen = length.coerceIn(4, 12)
        return sha256Hex(videoId.trim()).take(safeLen).lowercase(Locale.US)
    }

    fun activeSegmentAt(
        segments: List<SponsorSegment>,
        positionMs: Long,
        enabledCategories: Set<SponsorCategory>,
        dismissedUuids: Set<String> = emptySet()
    ): SponsorSegment? {
        if (segments.isEmpty() || enabledCategories.isEmpty()) return null
        return segments
            .asSequence()
            .filter { it.category in enabledCategories }
            .filter { it.uuid !in dismissedUuids }
            .filter { it.endMs - it.startMs >= 500L }
            .filter { positionMs >= it.startMs && positionMs < (it.endMs - TAIL_GUARD_MS) }
            .minByOrNull { it.startMs }
    }

    /**
     * Chains overlapping or contiguous enabled segments starting from [seed] so a single
     * skip jumps past the entire cluster and Undo restores the user's true pre-skip position.
     */
    fun resolveSkipCluster(
        segments: List<SponsorSegment>,
        seed: SponsorSegment,
        enabledCategories: Set<SponsorCategory>,
        dismissedUuids: Set<String> = emptySet(),
        durationMs: Long = 0L
    ): SponsorSkipCluster {
        val eligible = segments
            .asSequence()
            .filter { it.category in enabledCategories }
            .filter { it.uuid !in dismissedUuids }
            .filter { it.endMs - it.startMs >= 500L }
            .sortedBy { it.startMs }
            .toList()

        val mergedUuids = linkedSetOf(seed.uuid)
        var clusterStart = seed.startMs
        var clusterEnd = seed.endMs
        var expanded = true
        while (expanded) {
            expanded = false
            for (seg in eligible) {
                if (seg.uuid in mergedUuids) continue
                if (seg.startMs <= clusterEnd && seg.endMs >= clusterStart) {
                    mergedUuids.add(seg.uuid)
                    if (seg.endMs > clusterEnd) {
                        clusterEnd = seg.endMs
                        expanded = true
                    }
                    if (seg.startMs < clusterStart) {
                        clusterStart = seg.startMs
                        expanded = true
                    }
                }
            }
        }
        val clampedEnd = if (durationMs > 0L) {
            clusterEnd.coerceIn(0L, (durationMs - 200L).coerceAtLeast(0L))
        } else {
            clusterEnd.coerceAtLeast(0L)
        }
        return SponsorSkipCluster(
            primarySegment = seed,
            uuids = mergedUuids,
            startMs = clusterStart,
            endMs = clampedEnd
        )
    }

    fun shouldAutoSkip(
        segment: SponsorSegment,
        behavior: SponsorSkipBehavior,
        isScrubbing: Boolean,
        alreadySkippedUuids: Set<String>,
        isPlaying: Boolean = true
    ): Boolean =
        behavior == SponsorSkipBehavior.AUTO_SKIP &&
            isPlaying &&
            !isScrubbing &&
            segment.uuid !in alreadySkippedUuids

    fun skipTargetPositionMs(segment: SponsorSegment, durationMs: Long): Long {
        if (durationMs <= 0L) return segment.endMs.coerceAtLeast(0L)
        return segment.endMs.coerceIn(0L, (durationMs - 200L).coerceAtLeast(0L))
    }
}
