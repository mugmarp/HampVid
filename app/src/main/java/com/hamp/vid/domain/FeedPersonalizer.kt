package com.hamp.vid.domain

import com.hamp.vid.data.FeedMode
import com.hamp.vid.data.db.HistoryEntity
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.data.db.SubscriptionEntity
import java.util.Locale
import kotlin.math.exp

/**
 * Pure local interest profile derived from Room library signals (never leaves the device).
 */
data class FeedPersonalizationProfile(
    val channelScores: Map<String, Double> = emptyMap(),
    val keywordScores: Map<String, Double> = emptyMap(),
    val dislikedIds: Set<String> = emptySet(),
    val completedVideoIds: Set<String> = emptySet(),
    val topChannels: List<String> = emptyList(),
    val topKeywords: List<String> = emptyList(),
    val recentSearches: List<String> = emptyList(),
    val resetEpochMs: Long = 0L
) {
    val hasSignals: Boolean
        get() = topChannels.isNotEmpty() || topKeywords.isNotEmpty() || recentSearches.isNotEmpty()

    /** Compact stable signature used to differentiate discovery cache entries. */
    val cacheSignature: String
        get() {
            if (!hasSignals) return "empty:$resetEpochMs"
            val raw = buildString {
                append(resetEpochMs)
                append('|')
                append(topChannels.take(4).joinToString(","))
                append('|')
                append(topKeywords.take(4).joinToString(","))
                append('|')
                append(recentSearches.take(3).joinToString(","))
                append('|')
                append(dislikedIds.size)
            }
            return raw.hashCode().toUInt().toString(16)
        }
}

object FeedPersonalizer {
    private const val MS_PER_DAY = 86_400_000.0
    private val TOKEN_REGEX = Regex("[a-z0-9]{3,}")
    private val STOP_WORDS = setOf(
        "the", "and", "for", "with", "that", "this", "from", "your", "you", "are",
        "was", "were", "have", "has", "had", "not", "but", "what", "when", "where",
        "which", "who", "how", "why", "all", "can", "will", "just", "more", "out",
        "about", "into", "over", "after", "before", "new", "official", "video", "videos",
        "full", "part", "episode", "live", "short", "shorts", "watch", "best", "top",
        "music", "hd", "4k", "2024", "2025", "2026"
    )

    fun buildProfile(
        history: List<HistoryEntity>,
        likedIds: Collection<String>,
        savedIds: Collection<String>,
        subscriptions: List<SubscriptionEntity>,
        dislikedIds: Set<String>,
        catalog: Map<String, LocalVideoMetadata> = emptyMap(),
        recentSearches: List<String> = emptyList(),
        resetEpochMs: Long = 0L,
        nowMs: Long = System.currentTimeMillis()
    ): FeedPersonalizationProfile {
        val channelScores = mutableMapOf<String, Double>()
        val channelDisplayNames = mutableMapOf<String, String>()
        val keywordScores = mutableMapOf<String, Double>()
        val completedIds = mutableSetOf<String>()
        val historyById = history.associateBy { it.videoId }

        fun addChannel(name: String, delta: Double) {
            val trimmed = name.trim()
            if (trimmed.length < 2) return
            val key = trimmed.lowercase(Locale.US)
            channelScores[key] = (channelScores[key] ?: 0.0) + delta
            if (delta > 0.0 && !channelDisplayNames.containsKey(key)) {
                channelDisplayNames[key] = trimmed
            }
        }

        fun addKeywordsFromText(text: String, weight: Double) {
            if (text.isBlank() || weight <= 0.0) return
            val tokens = extractKeywords(text)
            tokens.forEach { token ->
                keywordScores[token] = (keywordScores[token] ?: 0.0) + weight
            }
        }

        // 1. Subscriptions (strong explicit interest signal)
        subscriptions.forEach { sub ->
            if (sub.subscribedAt >= resetEpochMs || resetEpochMs == 0L) {
                addChannel(sub.name, 5.0)
            }
        }

        // 2. Watch history with recency decay
        history.forEach { entry ->
            if (entry.lastWatchedAt < resetEpochMs) return@forEach
            if (entry.progress >= 0.90f) {
                completedIds.add(entry.videoId)
            }
            if (entry.videoId in dislikedIds) {
                addChannel(entry.channel, -3.0)
                return@forEach
            }
            val ageDays = ((nowMs - entry.lastWatchedAt).coerceAtLeast(0L)) / MS_PER_DAY
            val recencyWeight = (0.25 + 0.75 * exp(-ageDays / 10.0)).coerceIn(0.25, 1.0)
            val completionBoost = 0.5 + entry.progress.coerceIn(0f, 1f).toDouble()
            val weight = 2.0 * completionBoost * recencyWeight
            addChannel(entry.channel, weight)
            addKeywordsFromText(entry.title, weight * 0.65)
        }

        // 3. Likes (high intent; skip pre-reset entries because likes table has no timestamp)
        likedIds.forEach { vid ->
            if (vid in dislikedIds) return@forEach
            val watchEntry = historyById[vid]
            if (resetEpochMs > 0L && (watchEntry == null || watchEntry.lastWatchedAt < resetEpochMs)) {
                return@forEach
            }
            val meta = catalog[vid] ?: watchEntry?.let {
                LocalVideoMetadata(it.title, it.channel, it.thumbnail)
            }
            if (meta != null) {
                addChannel(meta.channel, 3.0)
                addKeywordsFromText(meta.title, 2.0)
            }
        }

        // 4. Saved / Watch later (explicit intent; skip pre-reset entries because saves table has no timestamp)
        savedIds.forEach { vid ->
            if (vid in dislikedIds) return@forEach
            val watchEntry = historyById[vid]
            if (resetEpochMs > 0L && (watchEntry == null || watchEntry.lastWatchedAt < resetEpochMs)) {
                return@forEach
            }
            val meta = catalog[vid] ?: watchEntry?.let {
                LocalVideoMetadata(it.title, it.channel, it.thumbnail)
            }
            if (meta != null) {
                addChannel(meta.channel, 2.5)
                addKeywordsFromText(meta.title, 1.6)
            }
        }

        // 5. Recent searches (strong immediate intent)
        val cleanSearches = recentSearches
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinctBy { it.lowercase(Locale.US) }
            .take(10)
        cleanSearches.forEachIndexed { idx, query ->
            val recency = (1.0 - idx * 0.08).coerceAtLeast(0.35)
            addKeywordsFromText(query, 3.5 * recency)
        }

        val topChannels = channelScores.entries
            .filter { it.value > 0.5 }
            .sortedByDescending { it.value }
            .mapNotNull { channelDisplayNames[it.key] }
            .take(6)

        val topKeywords = keywordScores.entries
            .filter { it.value >= 1.2 }
            .sortedByDescending { it.value }
            .map { it.key }
            .take(8)

        return FeedPersonalizationProfile(
            channelScores = channelScores.toMap(),
            keywordScores = keywordScores.toMap(),
            dislikedIds = dislikedIds.toSet(),
            completedVideoIds = completedIds.toSet(),
            topChannels = topChannels,
            topKeywords = topKeywords,
            recentSearches = cleanSearches,
            resetEpochMs = resetEpochMs
        )
    }

    /**
     * Builds targeted search queries to blend into the Home / Shorts discovery feed.
     * - [FeedMode.EXPLORE]: empty list (caller uses generic rotating discovery pools).
     * - [FeedMode.BALANCED]: up to 2 personal queries (caller adds 1 discovery topic).
     * - [FeedMode.FOR_YOU]: up to 3 personal queries rotated by [seed].
     */
    fun buildQueries(
        profile: FeedPersonalizationProfile,
        feedMode: FeedMode,
        seed: Int = 0,
        maxQueries: Int? = null
    ): List<String> {
        if (feedMode == FeedMode.EXPLORE || !profile.hasSignals) return emptyList()
        val limit = maxQueries ?: when (feedMode) {
            FeedMode.FOR_YOU -> 3
            FeedMode.BALANCED -> 2
            FeedMode.EXPLORE -> 0
        }
        if (limit <= 0) return emptyList()

        val candidates = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        fun addUnique(raw: String) {
            val trimmed = raw.trim()
            if (trimmed.length < 2) return
            val key = trimmed.lowercase(Locale.US)
            if (seen.add(key)) candidates.add(trimmed)
        }

        // Prioritize recent searches, top channels, and paired keywords.
        profile.recentSearches.take(3).forEach(::addUnique)
        profile.topChannels.take(4).forEach(::addUnique)
        val kw = profile.topKeywords
        if (kw.size >= 2) {
            addUnique("${kw[0]} ${kw[1]}")
        }
        kw.take(4).forEach(::addUnique)

        if (candidates.isEmpty()) return emptyList()
        val safeSeed = seed.coerceAtLeast(0)
        val start = safeSeed % candidates.size
        val rotated = candidates.drop(start) + candidates.take(start)
        return rotated.take(limit)
    }

    /**
     * Ranks and filters feed candidates based on [profile] and [feedMode].
     */
    fun rankAndFilter(
        candidates: List<LiveVideo>,
        profile: FeedPersonalizationProfile,
        feedMode: FeedMode
    ): List<LiveVideo> {
        if (candidates.isEmpty()) return emptyList()
        val withoutDisliked = candidates.filterNot { it.id in profile.dislikedIds }
        val pool = if (withoutDisliked.isNotEmpty()) withoutDisliked else candidates

        if (feedMode == FeedMode.EXPLORE || !profile.hasSignals) {
            return pool
        }

        val unwatched = pool.filterNot { it.id in profile.completedVideoIds }
        val effectivePool = if (unwatched.isNotEmpty()) unwatched else pool

        val scored = effectivePool.mapIndexed { index, video ->
            val channelKey = video.channel.trim().lowercase(Locale.US)
            val channelScore = (profile.channelScores[channelKey] ?: 0.0) * 1.5
            val titleTokens = extractKeywords(video.title)
            val keywordScore = titleTokens.sumOf { profile.keywordScores[it] ?: 0.0 }
            val total = channelScore + keywordScore
            Triple(video, total, index)
        }

        val modeWeight = if (feedMode == FeedMode.FOR_YOU) 1.0 else 0.7
        return scored
            .sortedWith(
                compareByDescending<Triple<LiveVideo, Double, Int>> { it.second * modeWeight }
                    .thenBy { it.third }
            )
            .map { it.first }
    }

    internal fun extractKeywords(text: String): List<String> =
        TOKEN_REGEX.findAll(text.lowercase(Locale.US))
            .map { it.value }
            .filterNot { it in STOP_WORDS }
            .distinct()
            .toList()
}
